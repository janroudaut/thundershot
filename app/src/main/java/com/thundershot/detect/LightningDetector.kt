package com.thundershot.detect

import kotlin.math.max

sealed interface Detection {
    /** Rien à signaler ; la scène de référence a été mise à jour. */
    data object Idle : Detection

    /** Un éclair : [strength] est le dépassement en niveaux de luminance sur 255. */
    data class Flash(
        val strength: Float,
        val globalDelta: Float,
        val localDelta: Float,
        val peakIndex: Int,
    ) : Detection

    /** Éclair encore en cours ou trop proche du précédent : on ne redéclenche pas. */
    data object Suppressed : Detection
}

/**
 * Compare chaque image à une référence glissante de la scène.
 *
 * Deux conditions doivent tomber ensemble : un écart net vis-à-vis de la référence *et* une montée
 * brutale par rapport à l'image précédente. La seconde est ce qui distingue un éclair d'une dérive
 * lente (lever du jour, nuage qui s'éclaircit, phares qui approchent).
 */
class LightningDetector(
    sensitivity: Int = 5,
    private val cooldownMs: Long = 250,
) {
    private var baseline: FloatArray? = null
    private var baselineMean = 0f
    private var previousMean = Float.NaN
    private var warmupLeft = WARMUP_FRAMES
    private var lastFlashNs = 0L
    private var inFlash = false

    var sensitivity: Int = sensitivity.coerceIn(1, 10)
        set(value) {
            field = value.coerceIn(1, 10)
        }

    private val globalThreshold: Float
        get() = lerp(14f, 1.5f, (sensitivity - 1) / 9f)

    private val localThreshold: Float
        get() = lerp(45f, 6f, (sensitivity - 1) / 9f)

    fun reset() {
        baseline = null
        previousMean = Float.NaN
        warmupLeft = WARMUP_FRAMES
        lastFlashNs = 0L
        inFlash = false
    }

    fun accept(sample: LumaSample): Detection {
        val base = baseline
        if (base == null) {
            baseline = sample.cells.copyOf()
            baselineMean = sample.mean
            previousMean = sample.mean
            return Detection.Idle
        }

        val globalDelta = sample.mean - baselineMean
        var localDelta = 0f
        var peakIndex = 0
        for (i in sample.cells.indices) {
            val d = sample.cells[i] - base[i]
            if (d > localDelta) {
                localDelta = d
                peakIndex = i
            }
        }
        val frameDelta = if (previousMean.isNaN()) 0f else sample.mean - previousMean
        previousMean = sample.mean

        if (warmupLeft > 0) {
            warmupLeft--
            absorb(sample, FAST_ALPHA)
            return Detection.Idle
        }

        // Seuil plancher relatif : sous un ciel déjà clair, un écart absolu faible ne veut rien dire.
        val globalNeeded = max(globalThreshold, baselineMean * RELATIVE_FLOOR)
        val localNeeded = max(localThreshold, baselineMean * RELATIVE_FLOOR * 2f)
        val bright = globalDelta > globalNeeded || localDelta > localNeeded
        val sudden = frameDelta > globalNeeded * SUDDENNESS || localDelta > localNeeded

        if (bright && sudden) {
            val now = sample.timestampNs
            val recent = lastFlashNs != 0L &&
                (now - lastFlashNs) / 1_000_000 < cooldownMs
            if (inFlash || recent) return Detection.Suppressed

            inFlash = true
            lastFlashNs = now
            // La référence n'absorbe pas l'éclair : elle doit rester celle du ciel au repos.
            return Detection.Flash(
                strength = max(globalDelta, localDelta),
                globalDelta = globalDelta,
                localDelta = localDelta,
                peakIndex = peakIndex,
            )
        }

        if (inFlash) {
            // On attend le retour au calme avant de réarmer.
            if (globalDelta < globalNeeded * 0.4f && localDelta < localNeeded * 0.4f) inFlash = false
            return Detection.Suppressed
        }

        absorb(sample, SLOW_ALPHA)
        return Detection.Idle
    }

    private fun absorb(sample: LumaSample, alpha: Float) {
        val base = baseline ?: return
        for (i in base.indices) {
            base[i] += alpha * (sample.cells[i] - base[i])
        }
        baselineMean += alpha * (sample.mean - baselineMean)
    }

    private fun lerp(from: Float, to: Float, t: Float) = from + (to - from) * t

    private companion object {
        const val WARMUP_FRAMES = 12
        const val FAST_ALPHA = 0.35f
        const val SLOW_ALPHA = 0.04f
        const val RELATIVE_FLOOR = 0.05f
        const val SUDDENNESS = 0.5f
    }
}
