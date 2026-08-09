package com.thundershot.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.util.Range
import android.util.Rational
import android.util.Size
import kotlin.math.abs

/** Ce que le capteur sait faire, une fois interrogé. Détermine les modes réellement proposés. */
data class CameraCapabilities(
    val cameraId: String,
    val facingBack: Boolean,
    val hardwareLevel: Int,
    val manualSensor: Boolean,
    val rawCapable: Boolean,
    val exposureRangeNs: Range<Long>?,
    val isoRange: Range<Int>?,
    val minFocusDistance: Float,
    val aeCompensationRange: Range<Int>,
    val aeCompensationStep: Rational,
    val jpegSizes: List<Size>,
    val yuvSizes: List<Size>,
    val rawSize: Size?,
    val pixelArraySize: Size?,
    val sensorOrientation: Int,
    val maxAnalysisFps: Int,
) {
    val maxExposureSec: Double
        get() = (exposureRangeNs?.upper ?: 0L) / 1_000_000_000.0

    val minExposureSec: Double
        get() = (exposureRangeNs?.lower ?: 0L) / 1_000_000_000.0

    /** Focus fixe : pas de moteur AF, la scène lointaine est déjà nette. */
    val fixedFocus: Boolean get() = minFocusDistance == 0f

    /**
     * La plus grande taille JPEG *au format du capteur*. Beaucoup d'appareils proposent un 16:9 plus
     * défini, mais rogné en haut et en bas : sur un orage, le ciel perdu coûte plus cher que les
     * pixels gagnés. On ne renonce au cadre complet que s'il fait moins de 60 % de la définition.
     */
    val largestJpeg: Size?
        get() {
            val biggest = jpegSizes.maxByOrNull { it.width.toLong() * it.height } ?: return null
            val aspect = pixelArraySize?.let { it.width.toDouble() / it.height } ?: return biggest
            val fullFrame = jpegSizes
                .filter { abs(it.width.toDouble() / it.height - aspect) < 0.02 }
                .maxByOrNull { it.width.toLong() * it.height }
                ?: return biggest
            val enough = fullFrame.width.toLong() * fullFrame.height >=
                biggest.width.toLong() * biggest.height * 0.6
            return if (enough) fullFrame else biggest
        }

    val megapixels: Double
        get() = largestJpeg?.let { it.width.toLong() * it.height / 1_000_000.0 } ?: 0.0

    /** Le mode Nuit exige des poses manuelles d'au moins une demi-seconde. */
    val supportsNightMode: Boolean
        get() = manualSensor && maxExposureSec >= 0.5

    val hardwareLevelName: String
        get() = when (hardwareLevel) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "INCONNU"
        }

    /** Taille d'analyse : assez fine pour localiser l'éclair, assez petite pour tenir la cadence. */
    fun analysisSize(): Size {
        val target = 1_280 * 720
        return yuvSizes
            .filter { it.width.toLong() * it.height <= target * 1.2 }
            .maxByOrNull { it.width.toLong() * it.height }
            ?: yuvSizes.minByOrNull { it.width.toLong() * it.height }
            ?: Size(640, 480)
    }

    /** Surface de preview : on reste sous le 1080p, inutile de charger le GPU pour rien. */
    fun previewSize(): Size {
        val cap = 1_920 * 1_080
        return yuvSizes
            .filter { it.width.toLong() * it.height <= cap }
            .maxByOrNull { it.width.toLong() * it.height }
            ?: Size(1_280, 720)
    }

    companion object {
        fun query(context: Context): List<CameraCapabilities> {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            return manager.cameraIdList.mapNotNull { id ->
                runCatching { read(manager, id) }.getOrNull()
            }
        }

        /** La caméra retenue par défaut : arrière, capteur le plus défini. */
        fun pickDefault(all: List<CameraCapabilities>): CameraCapabilities? =
            all.filter { it.facingBack }.maxByOrNull { it.megapixels } ?: all.firstOrNull()

        private fun read(manager: CameraManager, id: String): CameraCapabilities {
            val c = manager.getCameraCharacteristics(id)
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

            val jpeg = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
            val yuv = map?.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
            val raw = map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull {
                it.width.toLong() * it.height
            }

            val analysis = yuv.filter { it.width.toLong() * it.height <= 1_280L * 720 * 1.2 }
                .maxByOrNull { it.width.toLong() * it.height }
            val minDurationNs = analysis?.let {
                map?.getOutputMinFrameDuration(ImageFormat.YUV_420_888, it)
            } ?: 0L
            val fps = if (minDurationNs > 0) (1_000_000_000.0 / minDurationNs).toInt() else 30

            return CameraCapabilities(
                cameraId = id,
                facingBack = c.get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK,
                hardwareLevel = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                    ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY,
                manualSensor = caps.contains(
                    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
                ),
                rawCapable = caps.contains(
                    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW
                ) && raw != null,
                exposureRangeNs = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE),
                isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE),
                minFocusDistance = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
                aeCompensationRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                    ?: Range(0, 0),
                aeCompensationStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
                    ?: Rational(1, 3),
                jpegSizes = jpeg,
                yuvSizes = yuv,
                rawSize = raw,
                pixelArraySize = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE),
                sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
                maxAnalysisFps = fps.coerceIn(1, 240),
            )
        }
    }
}
