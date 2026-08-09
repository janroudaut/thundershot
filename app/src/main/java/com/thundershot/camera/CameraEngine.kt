package com.thundershot.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.thundershot.capture.FrameRingBuffer
import com.thundershot.capture.SavedShot
import com.thundershot.capture.ShotWriter
import com.thundershot.capture.YuvConverter
import com.thundershot.detect.Detection
import com.thundershot.detect.LightningDetector
import com.thundershot.detect.LumaGrid
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

data class ShotRecord(
    val id: Long,
    val takenAtMs: Long,
    val strength: Float,
    val files: List<SavedShot>,
    val fromBuffer: Boolean,
    val thumbnailJpeg: ByteArray?,
)

sealed interface EngineEvent {
    /** Luminance courante et écart au repos : de quoi animer la jauge de l'écran de capture. */
    data class Level(val luma: Float, val frames: Long, val armed: Boolean) : EngineEvent
    data class Captured(val shot: ShotRecord) : EngineEvent
    data class Info(val message: String) : EngineEvent
    data class Failure(val message: String, val fatal: Boolean) : EngineEvent
}

/**
 * Pilote Camera2 pour les deux modes de guet.
 *
 * Nuit : poses manuelles enchaînées ; chaque image est jugée après coup, seules celles qui
 * contiennent un éclair sont écrites. Rien ne peut être manqué puisque le capteur est ouvert en
 * permanence.
 *
 * Jour : flux d'analyse continu ; à la détection, l'image déjà en mémoire est sauvée immédiatement
 * (elle contient l'éclair) et une capture pleine résolution est lancée dans la foulée.
 */
class CameraEngine(private val context: Context) {

    private val _events = MutableSharedFlow<EngineEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<EngineEvent> = _events

    private val cameraThread = HandlerThread("thundershot-camera").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val analysisThread = HandlerThread("thundershot-analysis").apply { start() }
    private val analysisHandler = Handler(analysisThread.looper)
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val sessionExecutor = Executors.newSingleThreadExecutor()

    private val writer = ShotWriter(context)
    private val detector = LightningDetector()
    private val shotIds = AtomicLong(0)

    /** Une surface recréée (rotation, retour d'arrière-plan) enchaîne deux ouvertures ; les
     *  callbacks de la précédente arrivent après et ne doivent plus rien piloter. */
    private val generation = java.util.concurrent.atomic.AtomicInteger(0)

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var analysisReader: ImageReader? = null
    private var jpegReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    private var ringBuffer: FrameRingBuffer? = null

    private var characteristics: CameraCharacteristics? = null
    private var caps: CameraCapabilities? = null
    private var settings: CaptureSettings = CaptureSettings()
    private var previewSurface: Surface? = null
    private var deviceRotation = 0

    @Volatile private var running = false
    @Volatile private var nightLoopActive = false
    @Volatile private var previewOnly = false
    private var frameCount = 0L
    private var nightExposures = 0

    private val pending = HashMap<Long, PendingCapture>()

    private class PendingCapture(val expectRaw: Boolean) {
        var jpeg: ByteArray? = null
        var raw: Image? = null
        var result: TotalCaptureResult? = null
        var strength: Float = 0f
        var decided = false

        fun complete(): Boolean = jpeg != null && (!expectRaw || (raw != null && result != null))
        fun release() {
            raw?.close()
            raw = null
        }
    }

    val isRunning: Boolean get() = running

    /** Aperçu seul, veille à l'arrêt : sans image on ne peut pas viser l'orage avant de poser. */
    fun startPreview(
        surface: Surface,
        capabilities: CameraCapabilities,
        captureSettings: CaptureSettings,
        rotationDegrees: Int,
    ) = open(surface, capabilities, captureSettings, rotationDegrees, preview = true)

    fun start(
        surface: Surface,
        capabilities: CameraCapabilities,
        captureSettings: CaptureSettings,
        rotationDegrees: Int,
    ) = open(surface, capabilities, captureSettings, rotationDegrees, preview = false)

    @SuppressLint("MissingPermission")
    private fun open(
        surface: Surface,
        capabilities: CameraCapabilities,
        captureSettings: CaptureSettings,
        rotationDegrees: Int,
        preview: Boolean,
    ) {
        if (running) stop()
        previewOnly = preview
        previewSurface = surface
        caps = capabilities
        settings = captureSettings
        deviceRotation = rotationDegrees
        detector.sensitivity = captureSettings.sensitivity
        detector.reset()
        frameCount = 0

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        characteristics = manager.getCameraCharacteristics(capabilities.cameraId)

        val gen = generation.incrementAndGet()
        runCatching {
            manager.openCamera(capabilities.cameraId, deviceCallback(gen), cameraHandler)
        }.onFailure {
            if (stale(gen)) return@onFailure
            emit(EngineEvent.Failure("Ouverture de la caméra impossible : ${it.message}", fatal = true))
        }
    }

    fun updateSettings(newSettings: CaptureSettings) {
        val modeChanged = newSettings.mode != settings.mode
        val rawChanged = newSettings.saveRaw != settings.saveRaw
        settings = newSettings
        detector.sensitivity = newSettings.sensitivity
        if (!running) return
        if (previewOnly) return
        if (modeChanged || rawChanged) {
            val surface = previewSurface ?: return
            val capabilities = caps ?: return
            restart(surface, capabilities, newSettings)
        } else if (newSettings.mode == CaptureMode.DAY) {
            startDayPreview()
        }
    }

    private fun restart(surface: Surface, capabilities: CameraCapabilities, s: CaptureSettings) {
        val rotation = deviceRotation
        stop()
        start(surface, capabilities, s, rotation)
    }

    fun stop() {
        running = false
        nightLoopActive = false
        runCatching { session?.stopRepeating() }
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        listOf(analysisReader, jpegReader, rawReader).forEach { runCatching { it?.close() } }
        analysisReader = null
        jpegReader = null
        rawReader = null
        ringBuffer?.clear()
        ringBuffer = null
        synchronized(pending) {
            pending.values.forEach { it.release() }
            pending.clear()
        }
    }

    fun release() {
        stop()
        cameraThread.quitSafely()
        analysisThread.quitSafely()
        ioExecutor.shutdown()
        sessionExecutor.shutdown()
    }

    // --- Cycle de vie caméra -------------------------------------------------------------

    private fun stale(gen: Int) = gen != generation.get()

    private fun deviceCallback(gen: Int) = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            if (stale(gen)) {
                runCatching { camera.close() }
                return
            }
            device = camera
            configureSession(camera, gen)
        }

        override fun onDisconnected(camera: CameraDevice) {
            runCatching { camera.close() }
            if (stale(gen)) return
            emit(EngineEvent.Failure("Caméra déconnectée", fatal = true))
            stop()
        }

        override fun onError(camera: CameraDevice, error: Int) {
            runCatching { camera.close() }
            if (stale(gen)) return
            emit(EngineEvent.Failure("Erreur caméra ($error)", fatal = true))
            stop()
        }
    }

    private fun configureSession(camera: CameraDevice, gen: Int) {
        val capabilities = caps ?: return
        val preview = previewSurface ?: return

        if (previewOnly) {
            configurePreviewOnly(camera, preview, gen)
            return
        }

        val jpegSize = capabilities.largestJpeg ?: run {
            emit(EngineEvent.Failure("Aucune taille JPEG exploitable", fatal = true))
            return
        }
        jpegReader = ImageReader.newInstance(
            jpegSize.width, jpegSize.height, ImageFormat.JPEG, 3
        ).apply { setOnImageAvailableListener(jpegListener, analysisHandler) }

        val wantRaw = settings.saveRaw && capabilities.rawCapable && capabilities.rawSize != null
        if (wantRaw) {
            val rawSize = capabilities.rawSize!!
            rawReader = ImageReader.newInstance(
                rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2
            ).apply { setOnImageAvailableListener(rawListener, analysisHandler) }
        }

        val surfaces = mutableListOf(preview, jpegReader!!.surface)

        if (settings.mode == CaptureMode.DAY) {
            val analysisSize = capabilities.analysisSize()
            analysisReader = ImageReader.newInstance(
                analysisSize.width, analysisSize.height, ImageFormat.YUV_420_888, 4
            ).apply { setOnImageAvailableListener(analysisListener, analysisHandler) }
            ringBuffer = FrameRingBuffer(RING_CAPACITY, analysisSize.width, analysisSize.height)
            surfaces.add(analysisReader!!.surface)
        } else if (wantRaw) {
            surfaces.add(rawReader!!.surface)
        }

        // De jour, le RAW ferait une quatrième surface que peu d'appareils acceptent : on s'abstient.
        if (settings.mode == CaptureMode.DAY && wantRaw) {
            rawReader?.close()
            rawReader = null
        }

        val config = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            surfaces.map { OutputConfiguration(it) },
            sessionExecutor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    if (stale(gen)) {
                        runCatching { configured.close() }
                        return
                    }
                    session = configured
                    running = true
                    when (settings.mode) {
                        CaptureMode.NIGHT -> startNightLoop()
                        CaptureMode.DAY -> startDayPreview()
                    }
                }

                override fun onConfigureFailed(configured: CameraCaptureSession) {
                    if (stale(gen)) return
                    emit(
                        EngineEvent.Failure(
                            "Configuration de session refusée par la caméra", fatal = true
                        )
                    )
                }
            },
        )

        runCatching { camera.createCaptureSession(config) }.onFailure {
            if (stale(gen)) return@onFailure
            emit(EngineEvent.Failure("Session impossible : ${it.message}", fatal = true))
        }
    }

    private fun configurePreviewOnly(camera: CameraDevice, preview: Surface, gen: Int) {
        val config = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            listOf(OutputConfiguration(preview)),
            sessionExecutor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    if (stale(gen)) {
                        runCatching { configured.close() }
                        return
                    }
                    session = configured
                    running = true
                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(preview)
                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        applyFocus(this)
                    }.build()
                    runCatching { configured.setRepeatingRequest(request, null, cameraHandler) }
                }

                override fun onConfigureFailed(configured: CameraCaptureSession) {
                    if (stale(gen)) return
                    emit(EngineEvent.Failure("Aperçu impossible à configurer", fatal = false))
                }
            },
        )
        runCatching { camera.createCaptureSession(config) }.onFailure {
            if (stale(gen)) return@onFailure
            emit(EngineEvent.Failure("Aperçu impossible : ${it.message}", fatal = false))
        }
    }

    // --- Mode Jour -----------------------------------------------------------------------

    private fun startDayPreview() {
        val camera = device ?: return
        val activeSession = session ?: return
        val preview = previewSurface ?: return
        val analysis = analysisReader?.surface ?: return

        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(preview)
            addTarget(analysis)
            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            // L'anti-scintillement ferait varier l'exposition d'une image à l'autre et brouillerait
            // la comparaison au repos sur laquelle repose toute la détection.
            set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_OFF)
            applyFocus(this)
        }.build()

        runCatching {
            activeSession.setRepeatingRequest(request, null, cameraHandler)
        }.onFailure {
            emit(EngineEvent.Failure("Aperçu impossible : ${it.message}", fatal = true))
        }
    }

    private val analysisListener = ImageReader.OnImageAvailableListener { reader ->
        val image = reader.acquireLatestImage() ?: return@OnImageAvailableListener
        try {
            if (!running) return@OnImageAvailableListener
            val sample = LumaGrid.fromYuv(image, image.timestamp)
            frameCount++
            ringBuffer?.record(image, image.timestamp, sample.mean)

            when (val verdict = detector.accept(sample)) {
                is Detection.Flash -> onDayFlash(verdict)
                else -> Unit
            }
            if (frameCount % LEVEL_EVERY == 0L) {
                emit(EngineEvent.Level(sample.mean, frameCount, armed = true))
            }
        } catch (t: Throwable) {
            Log.w(TAG, "analyse d'image en échec", t)
        } finally {
            image.close()
        }
    }

    private fun onDayFlash(flash: Detection.Flash) {
        val baseName = fileBaseName()
        val id = shotIds.incrementAndGet()

        if (settings.saveBufferedFrame) {
            val frame = ringBuffer?.brightestCopy()
            if (frame != null) {
                ioExecutor.execute {
                    val jpeg = runCatching {
                        YuvConverter.nv21ToJpeg(frame.nv21, frame.width, frame.height, settings.jpegQuality)
                    }.getOrNull() ?: return@execute
                    val saved = writer.writeBufferedJpeg(
                        bytes = jpeg,
                        baseName = baseName,
                        suffix = "_instant",
                        orientationDegrees = jpegOrientation(),
                        exposureNs = null,
                        iso = null,
                    )
                    emit(
                        EngineEvent.Captured(
                            ShotRecord(
                                id = id,
                                takenAtMs = System.currentTimeMillis(),
                                strength = flash.strength,
                                files = listOfNotNull(saved),
                                fromBuffer = true,
                                thumbnailJpeg = jpeg,
                            )
                        )
                    )
                }
            }
        }

        triggerStillCapture(flash.strength)
    }

    private fun triggerStillCapture(strength: Float) {
        val camera = device ?: return
        val activeSession = session ?: return
        val jpeg = jpegReader?.surface ?: return

        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(jpeg)
            set(CaptureRequest.JPEG_QUALITY, settings.jpegQuality.toByte())
            set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
            applyFocus(this)
        }.build()

        runCatching {
            activeSession.capture(request, stillCallback(strength, expectRaw = false), cameraHandler)
        }.onFailure { Log.w(TAG, "capture pleine résolution refusée", it) }
    }

    // --- Mode Nuit -----------------------------------------------------------------------

    private fun startNightLoop() {
        nightLoopActive = true
        nightExposures = 0
        emit(
            EngineEvent.Info(
                if (caps?.manualSensor == true) {
                    "Poses de %.1f s à ISO %d".format(Locale.FRANCE, settings.exposureSec, settings.iso)
                } else {
                    "Exposition automatique : le capteur ne permet pas la pose manuelle"
                }
            )
        )
        submitNightExposure()
    }

    private fun submitNightExposure() {
        if (!nightLoopActive || !running) return
        val camera = device ?: return
        val activeSession = session ?: return
        val jpeg = jpegReader?.surface ?: return
        val preview = previewSurface ?: return
        val capabilities = caps ?: return

        val expectRaw = rawReader != null
        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(preview)
            addTarget(jpeg)
            rawReader?.let { addTarget(it.surface) }
            set(CaptureRequest.JPEG_QUALITY, settings.jpegQuality.toByte())
            set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
            set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)

            if (capabilities.manualSensor) {
                val exposure = settings.exposureNs.coerceIn(
                    capabilities.exposureRangeNs?.lower ?: settings.exposureNs,
                    capabilities.exposureRangeNs?.upper ?: settings.exposureNs,
                )
                val iso = settings.iso.coerceIn(
                    capabilities.isoRange?.lower ?: settings.iso,
                    capabilities.isoRange?.upper ?: settings.iso,
                )
                // CONTROL_MODE_OFF couperait aussi la balance des blancs et le rendu couleur :
                // seule l'exposition doit passer en manuel, d'où AUTO + AE_MODE_OFF.
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                // Une fois la teinte du ciel établie, on la fige : un éclair ne doit pas faire
                // basculer la balance des blancs d'une pose à l'autre.
                set(CaptureRequest.CONTROL_AWB_LOCK, nightExposures >= AWB_SETTLE_FRAMES)
                set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
                set(CaptureRequest.SENSOR_SENSITIVITY, iso)
                // Sans cadence forcée, le pilote peut rallonger l'intervalle entre deux poses et
                // ouvrir un trou pendant lequel un éclair passerait inaperçu.
                set(CaptureRequest.SENSOR_FRAME_DURATION, exposure)
            } else {
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(
                    CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                    capabilities.aeCompensationRange.upper,
                )
                set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_NIGHT)
            }
            applyFocus(this)
        }.build()

        nightExposures++
        runCatching {
            activeSession.capture(request, stillCallback(strength = 0f, expectRaw = expectRaw), cameraHandler)
        }.onFailure {
            Log.w(TAG, "pose refusée", it)
            cameraHandler.postDelayed({ submitNightExposure() }, 500)
        }
    }

    // --- Résultats de capture ------------------------------------------------------------

    private fun stillCallback(strength: Float, expectRaw: Boolean) =
        object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                s: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                val timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
                synchronized(pending) {
                    val slot = pending.getOrPut(timestamp) { PendingCapture(expectRaw) }
                    slot.result = result
                    slot.strength = strength
                }
                tryAssemble(timestamp)
                if (settings.mode == CaptureMode.NIGHT) submitNightExposure()
            }

            override fun onCaptureFailed(
                s: CameraCaptureSession,
                request: CaptureRequest,
                failure: CaptureFailure,
            ) {
                Log.w(TAG, "capture échouée (raison ${failure.reason})")
                if (settings.mode == CaptureMode.NIGHT) submitNightExposure()
            }
        }

    private val jpegListener = ImageReader.OnImageAvailableListener { reader ->
        val image = reader.acquireNextImage() ?: return@OnImageAvailableListener
        val timestamp = image.timestamp
        val bytes = try {
            val buffer = image.planes[0].buffer
            ByteArray(buffer.remaining()).also { buffer.get(it) }
        } finally {
            image.close()
        }
        synchronized(pending) {
            pending.getOrPut(timestamp) { PendingCapture(rawReader != null) }.jpeg = bytes
        }
        tryAssemble(timestamp)
    }

    private val rawListener = ImageReader.OnImageAvailableListener { reader ->
        val image = reader.acquireNextImage() ?: return@OnImageAvailableListener
        synchronized(pending) {
            val slot = pending.getOrPut(image.timestamp) { PendingCapture(true) }
            slot.raw?.close()
            slot.raw = image
        }
        tryAssemble(image.timestamp)
    }

    private fun tryAssemble(timestamp: Long) {
        val slot = synchronized(pending) {
            val s = pending[timestamp] ?: return
            if (!s.complete() || s.decided) return
            s.decided = true
            pending.remove(timestamp)
            purgeStale()
            s
        }
        ioExecutor.execute { finish(slot) }
    }

    /** Un RAW sans JPEG (ou l'inverse) ne se complétera jamais : on ne garde pas les orphelins. */
    private fun purgeStale() {
        if (pending.size <= MAX_PENDING) return
        val doomed = pending.keys.sorted().take(pending.size - MAX_PENDING)
        doomed.forEach { pending.remove(it)?.release() }
    }

    private fun finish(slot: PendingCapture) {
        val jpegBytes = slot.jpeg ?: run { slot.release(); return }

        val keep: Boolean
        val strength: Float
        if (settings.mode == CaptureMode.NIGHT) {
            val sample = decodeThumbnail(jpegBytes)
            if (sample == null) {
                slot.release()
                return
            }
            when (val verdict = detector.accept(sample)) {
                is Detection.Flash -> {
                    keep = true
                    strength = verdict.strength
                }
                else -> {
                    keep = false
                    strength = 0f
                }
            }
            frameCount++
            emit(EngineEvent.Level(sample.mean, frameCount, armed = true))
        } else {
            keep = true
            strength = slot.strength
        }

        if (!keep) {
            slot.release()
            return
        }

        val baseName = fileBaseName()
        val files = mutableListOf<SavedShot>()
        writer.writeJpeg(jpegBytes, baseName)?.let(files::add)

        val raw = slot.raw
        val result = slot.result
        val chars = characteristics
        if (raw != null && result != null && chars != null) {
            runCatching { writer.writeDng(chars, result, raw, baseName, jpegOrientation()) }
                .onFailure { Log.w(TAG, "écriture DNG en échec", it) }
                .getOrNull()?.let(files::add)
        }
        slot.release()

        if (files.isEmpty()) return
        emit(
            EngineEvent.Captured(
                ShotRecord(
                    id = shotIds.incrementAndGet(),
                    takenAtMs = System.currentTimeMillis(),
                    strength = strength,
                    files = files,
                    fromBuffer = false,
                    thumbnailJpeg = jpegBytes.takeIf { it.size < THUMB_LIMIT },
                )
            )
        )
    }

    private fun decodeThumbnail(jpeg: ByteArray) = runCatching {
        val options = BitmapFactory.Options().apply {
            inSampleSize = 8
            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
        }
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: return@runCatching null
        LumaGrid.fromBitmap(bitmap, System.nanoTime()).also { bitmap.recycle() }
    }.getOrNull()

    // --- Utilitaires ---------------------------------------------------------------------

    private fun applyFocus(builder: CaptureRequest.Builder) {
        val capabilities = caps ?: return
        if (capabilities.fixedFocus) return
        when (val focus = settings.focus) {
            FocusSetting.Auto -> builder.set(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
            )
            FocusSetting.Infinity -> {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, 0f)
            }
            is FocusSetting.Manual -> {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                builder.set(
                    CaptureRequest.LENS_FOCUS_DISTANCE,
                    focus.diopters.coerceIn(0f, capabilities.minFocusDistance),
                )
            }
        }
    }

    private fun jpegOrientation(): Int {
        val capabilities = caps ?: return 0
        val deviceOrientation = (360 - deviceRotation) % 360
        val signed = if (capabilities.facingBack) deviceOrientation else -deviceOrientation
        return (capabilities.sensorOrientation + signed + 360) % 360
    }

    fun onRotationChanged(rotationDegrees: Int) {
        deviceRotation = rotationDegrees
    }

    private fun fileBaseName(): String =
        "ThunderShot_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    private fun emit(event: EngineEvent) {
        _events.tryEmit(event)
    }

    private companion object {
        const val TAG = "CameraEngine"
        const val RING_CAPACITY = 6
        const val LEVEL_EVERY = 5L
        const val MAX_PENDING = 8
        const val AWB_SETTLE_FRAMES = 3
        const val THUMB_LIMIT = 12 * 1024 * 1024
    }
}
