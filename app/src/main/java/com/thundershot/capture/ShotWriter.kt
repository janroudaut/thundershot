package com.thundershot.capture

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.OutputStream

data class SavedShot(
    val uri: Uri?,
    val displayName: String,
    val raw: Boolean,
    val sizeBytes: Long,
)

/** Écrit dans Pictures/ThunderShot, visible immédiatement dans la galerie. */
class ShotWriter(private val context: Context) {

    fun writeJpeg(bytes: ByteArray, baseName: String, suffix: String = ""): SavedShot? {
        val name = "$baseName$suffix.jpg"
        return write(name, MIME_JPEG) { it.write(bytes) }
            ?.let { SavedShot(it, name, raw = false, sizeBytes = bytes.size.toLong()) }
    }

    fun writeDng(
        characteristics: CameraCharacteristics,
        result: TotalCaptureResult,
        image: Image,
        baseName: String,
    ): SavedShot? {
        val name = "$baseName.dng"
        var written = 0L
        val uri = DngCreator(characteristics, result).use { creator ->
            write(name, MIME_DNG) { out ->
                creator.writeImage(out, image)
                written = image.width.toLong() * image.height * 2
            }
        } ?: return null
        return SavedShot(uri, name, raw = true, sizeBytes = written)
    }

    private fun write(name: String, mime: String, body: (OutputStream) -> Unit): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val uri = runCatching {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull()

        if (uri != null) {
            val ok = runCatching {
                resolver.openOutputStream(uri)?.use(body) ?: error("flux indisponible")
            }.onFailure { Log.w(TAG, "écriture MediaStore impossible pour $name", it) }.isSuccess

            if (ok) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return uri
            }
            runCatching { resolver.delete(uri, null, null) }
        }

        // Repli : dossier privé de l'app, l'orage n'attend pas qu'on répare MediaStore.
        return runCatching {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), ALBUM)
            dir.mkdirs()
            val file = File(dir, name)
            file.outputStream().use(body)
            Uri.fromFile(file)
        }.onFailure { Log.e(TAG, "écriture de secours impossible pour $name", it) }.getOrNull()
    }

    companion object {
        const val ALBUM = "ThunderShot"
        private const val MIME_JPEG = "image/jpeg"
        private const val MIME_DNG = "image/x-adobe-dng"
        private const val TAG = "ShotWriter"
    }
}
