package com.thundershot.detect

import android.graphics.Bitmap
import android.media.Image

/** Une image réduite à une grille de luminances moyennes, seule matière première du détecteur. */
class LumaSample(
    val cells: FloatArray,
    val mean: Float,
    val timestampNs: Long,
) {
    val peakIndex: Int get() = cells.indices.maxByOrNull { cells[it] } ?: 0
}

object LumaGrid {
    const val COLS = 24
    const val ROWS = 18
    const val CELL_COUNT = COLS * ROWS

    /** Lit le plan Y sans copier l'image : un pixel sur [step] suffit pour une moyenne de cellule. */
    fun fromYuv(image: Image, timestampNs: Long, step: Int = 3): LumaSample {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val width = image.width
        val height = image.height

        val sums = FloatArray(CELL_COUNT)
        val counts = IntArray(CELL_COUNT)

        var y = 0
        while (y < height) {
            val rowBase = y * rowStride
            val cellRow = y * ROWS / height
            var x = 0
            while (x < width) {
                val v = buffer.get(rowBase + x * pixelStride).toInt() and 0xFF
                val idx = cellRow * COLS + (x * COLS / width)
                sums[idx] += v.toFloat()
                counts[idx]++
                x += step
            }
            y += step
        }

        return finish(sums, counts, timestampNs)
    }

    /** Variante pour le mode Nuit, où la matière est une vignette JPEG déjà décodée. */
    fun fromBitmap(bitmap: Bitmap, timestampNs: Long): LumaSample {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val sums = FloatArray(CELL_COUNT)
        val counts = IntArray(CELL_COUNT)

        for (y in 0 until height) {
            val cellRow = y * ROWS / height
            for (x in 0 until width) {
                val p = pixels[y * width + x]
                val luma = (((p shr 16) and 0xFF) * 77 +
                    ((p shr 8) and 0xFF) * 150 +
                    (p and 0xFF) * 29) shr 8
                val idx = cellRow * COLS + (x * COLS / width)
                sums[idx] += luma.toFloat()
                counts[idx]++
            }
        }

        return finish(sums, counts, timestampNs)
    }

    private fun finish(sums: FloatArray, counts: IntArray, timestampNs: Long): LumaSample {
        var total = 0f
        var filled = 0
        val cells = FloatArray(CELL_COUNT)
        for (i in 0 until CELL_COUNT) {
            if (counts[i] > 0) {
                cells[i] = sums[i] / counts[i]
                total += cells[i]
                filled++
            }
        }
        return LumaSample(cells, if (filled > 0) total / filled else 0f, timestampNs)
    }
}
