package com.thundershot.capture

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.ExifInterface
import android.media.Image
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    /**
     * Le JPEG issu du tampon d'analyse est comprimé par [android.graphics.YuvImage], qui ne produit
     * aucune métadonnée : sans cette passe, l'image de secours n'a ni date, ni orientation, ni
     * paramètres de prise de vue, contrairement aux captures du capteur.
     */
    fun writeBufferedJpeg(
        bytes: ByteArray,
        baseName: String,
        suffix: String,
        orientationDegrees: Int,
        exposureNs: Long?,
        iso: Int?,
    ): SavedShot? {
        val saved = writeJpeg(bytes, baseName, suffix) ?: return null
        val uri = saved.uri ?: return saved
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { fd ->
                ExifInterface(fd.fileDescriptor).apply {
                    setAttribute(
                        ExifInterface.TAG_ORIENTATION,
                        exifOrientation(orientationDegrees).toString(),
                    )
                    setAttribute(ExifInterface.TAG_DATETIME, exifClock.format(Date()))
                    setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, exifClock.format(Date()))
                    setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
                    setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
                    setAttribute(ExifInterface.TAG_SOFTWARE, "ThunderShot")
                    exposureNs?.let {
                        setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (it / 1e9).toString())
                    }
                    @Suppress("DEPRECATION")
                    iso?.let { setAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS, it.toString()) }
                    saveAttributes()
                }
            }
        }.onFailure { Log.w(TAG, "EXIF non écrit sur ${saved.displayName}", it) }
        return saved
    }

    fun writeDng(
        characteristics: CameraCharacteristics,
        result: TotalCaptureResult,
        image: Image,
        baseName: String,
        orientationDegrees: Int,
    ): SavedShot? {
        val name = "$baseName.dng"
        var written = 0L
        val uri = DngCreator(characteristics, result).use { creator ->
            // Sans cet appel le DNG sort avec une orientation indéfinie et s'ouvre couché.
            creator.setOrientation(exifOrientation(orientationDegrees))
            write(name, MIME_DNG) { out ->
                creator.writeImage(out, image)
                written = image.width.toLong() * image.height * 2
            }
        } ?: return null
        return SavedShot(uri, name, raw = true, sizeBytes = written)
    }

    private fun exifOrientation(degrees: Int) = when ((degrees % 360 + 360) % 360) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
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
        private val exifClock = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
        const val ALBUM = "ThunderShot"
        private const val MIME_JPEG = "image/jpeg"
        private const val MIME_DNG = "image/x-adobe-dng"
        private const val TAG = "ShotWriter"
    }
}
