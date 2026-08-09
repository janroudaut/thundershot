package com.thundershot.capture

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import java.io.ByteArrayOutputStream

/** YUV_420_888 → NV21, seul format que [YuvImage] sait comprimer en JPEG. */
object YuvConverter {

    fun nv21Size(width: Int, height: Int) = width * height * 3 / 2

    fun toNv21(image: Image, out: ByteArray) {
        val width = image.width
        val height = image.height
        var pos = 0

        val yPlane = image.planes[0]
        val yBuf = yPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        if (yPixStride == 1) {
            for (row in 0 until height) {
                yBuf.position(row * yRowStride)
                yBuf.get(out, pos, width)
                pos += width
            }
        } else {
            for (row in 0 until height) {
                val base = row * yRowStride
                for (col in 0 until width) {
                    out[pos++] = yBuf.get(base + col * yPixStride)
                }
            }
        }

        // NV21 attend V puis U entrelacés, d'où l'ordre inversé par rapport aux plans 1 et 2.
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val chromaWidth = width / 2
        val chromaHeight = height / 2
        for (row in 0 until chromaHeight) {
            var uIdx = row * uPlane.rowStride
            var vIdx = row * vPlane.rowStride
            for (col in 0 until chromaWidth) {
                out[pos++] = vBuf.get(vIdx)
                out[pos++] = uBuf.get(uIdx)
                uIdx += uPlane.pixelStride
                vIdx += vPlane.pixelStride
            }
        }
    }

    fun nv21ToJpeg(nv21: ByteArray, width: Int, height: Int, quality: Int = 95): ByteArray {
        val out = ByteArrayOutputStream(width * height / 2)
        YuvImage(nv21, ImageFormat.NV21, width, height, null)
            .compressToJpeg(Rect(0, 0, width, height), quality, out)
        return out.toByteArray()
    }
}
