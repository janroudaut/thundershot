package com.thundershot.capture

import android.media.Image

class BufferedFrame(
    val nv21: ByteArray,
    var width: Int = 0,
    var height: Int = 0,
    var timestampNs: Long = 0,
    var luma: Float = 0f,
    var used: Boolean = false,
)

/**
 * Garde les dernières images d'analyse pour pouvoir sauver l'éclair lui-même.
 *
 * Une capture pleine résolution demande plusieurs dizaines de millisecondes : l'éclair est souvent
 * éteint quand elle aboutit. La frame déjà en mémoire, elle, le contient à coup sûr. Les tampons
 * sont pré-alloués une fois pour toutes, l'analyse tourne à 30 images par seconde.
 */
class FrameRingBuffer(
    private val capacity: Int,
    width: Int,
    height: Int,
) {
    private val slots = Array(capacity) { BufferedFrame(ByteArray(YuvConverter.nv21Size(width, height))) }
    private var next = 0
    private val lock = Any()

    fun record(image: Image, timestampNs: Long, luma: Float) {
        synchronized(lock) {
            val slot = slots[next]
            if (slot.nv21.size < YuvConverter.nv21Size(image.width, image.height)) return
            YuvConverter.toNv21(image, slot.nv21)
            slot.width = image.width
            slot.height = image.height
            slot.timestampNs = timestampNs
            slot.luma = luma
            slot.used = true
            next = (next + 1) % capacity
        }
    }

    /** Copie de l'image la plus lumineuse retenue : c'est presque toujours celle de l'éclair. */
    fun brightestCopy(): BufferedFrame? = synchronized(lock) {
        val best = slots.filter { it.used }.maxByOrNull { it.luma } ?: return null
        BufferedFrame(
            nv21 = best.nv21.copyOf(),
            width = best.width,
            height = best.height,
            timestampNs = best.timestampNs,
            luma = best.luma,
            used = true,
        )
    }

    fun clear() = synchronized(lock) {
        slots.forEach { it.used = false }
        next = 0
    }
}
