package com.thundershot.state

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.thundershot.camera.CameraCapabilities
import com.thundershot.camera.CameraEngine
import com.thundershot.camera.CaptureMode
import com.thundershot.camera.CaptureSettings
import com.thundershot.camera.EngineEvent
import com.thundershot.camera.ShotRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SessionShot(
    val record: ShotRecord,
    val thumbnail: Bitmap?,
)

data class UiState(
    val cameras: List<CameraCapabilities> = emptyList(),
    val camera: CameraCapabilities? = null,
    val settings: CaptureSettings = CaptureSettings(),
    val watching: Boolean = false,
    val luma: Float = 0f,
    val frames: Long = 0,
    val shots: List<SessionShot> = emptyList(),
    val message: String? = null,
    val startedAtMs: Long = 0,
    val blackout: Boolean = false,
    val batteryPct: Int = 100,
    val freeMb: Long = 0,
) {
    val nightAvailable: Boolean get() = camera?.supportsNightMode == true
    val rawAvailable: Boolean get() = camera?.rawCapable == true
}

class ThunderViewModel(app: Application) : AndroidViewModel(app) {

    private val engine = CameraEngine(app)
    private val store = SettingsStore(app)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        val cameras = CameraCapabilities.query(app)
        val chosen = CameraCapabilities.pickDefault(cameras)
        var settings = store.load()
        // Un capteur sans pose manuelle ne peut pas tenir le mode Nuit : on bascule sans le dire deux fois.
        if (chosen?.supportsNightMode != true && settings.mode == CaptureMode.NIGHT) {
            settings = settings.copy(mode = CaptureMode.DAY)
        }
        if (chosen?.rawCapable != true) settings = settings.copy(saveRaw = false)
        if (chosen != null) settings = clampToCamera(settings, chosen)

        _state.update { it.copy(cameras = cameras, camera = chosen, settings = settings) }

        viewModelScope.launch {
            engine.events.collect { event -> onEngineEvent(event) }
        }
        viewModelScope.launch {
            while (true) {
                refreshResources()
                delay(30_000)
            }
        }
    }

    private suspend fun onEngineEvent(event: EngineEvent) {
        when (event) {
            is EngineEvent.Level -> _state.update {
                it.copy(luma = event.luma, frames = event.frames)
            }

            is EngineEvent.Captured -> {
                val thumb = withContext(Dispatchers.Default) { decodeThumb(event.shot) }
                _state.update {
                    it.copy(shots = (listOf(SessionShot(event.shot, thumb)) + it.shots).take(60))
                }
            }

            is EngineEvent.Info -> _state.update { it.copy(message = event.message) }

            is EngineEvent.Failure -> {
                _state.update { it.copy(message = event.message) }
                if (event.fatal) _state.update { it.copy(watching = false) }
            }
        }
    }

    private fun decodeThumb(shot: ShotRecord): Bitmap? {
        val bytes = shot.thumbnailJpeg ?: return null
        val options = BitmapFactory.Options().apply { inSampleSize = 16 }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }.getOrNull()
    }

    private var surface: Surface? = null
    private var served: Surface? = null
    private var rotation = 0

    fun attachSurface(newSurface: Surface?, rotationDegrees: Int) {
        // surfaceChanged se déclenche plusieurs fois d'affilée (setFixedSize, rotation). Comparer à
        // la surface déjà servie, et non à l'état du moteur : pendant l'ouverture, running est encore
        // faux et deux openCamera concurrents déconnectent la caméra.
        val same = newSurface != null && newSurface === served
        surface = newSurface
        rotation = rotationDegrees
        engine.onRotationChanged(rotationDegrees)
        if (newSurface == null) {
            served = null
            engine.stop()
            return
        }
        if (!same && !_state.value.watching) showPreview()
    }

    private fun showPreview() {
        val target = surface?.takeIf { it.isValid } ?: return
        val camera = _state.value.camera ?: return
        served = target
        engine.startPreview(target, camera, _state.value.settings, rotation)
    }

    fun start() {
        val target = surface?.takeIf { it.isValid } ?: run {
            _state.update { it.copy(message = "Aperçu pas encore prêt") }
            return
        }
        val s = _state.value
        val camera = s.camera ?: return
        engine.start(target, camera, s.settings, rotation)
        _state.update {
            it.copy(watching = true, startedAtMs = System.currentTimeMillis(), message = null)
        }
    }

    fun stop() {
        engine.stop()
        _state.update { it.copy(watching = false, blackout = false) }
        showPreview()
    }

    fun updateSettings(transform: (CaptureSettings) -> CaptureSettings) {
        val updated = transform(_state.value.settings)
        store.save(updated)
        _state.update { it.copy(settings = updated) }
        engine.updateSettings(updated)
    }

    fun selectCamera(camera: CameraCapabilities) {
        val settings = clampToCamera(_state.value.settings, camera)
        store.save(settings)
        _state.update { it.copy(camera = camera, settings = settings) }
        if (_state.value.watching) stop() else showPreview()
    }

    /** Un réglage hors des plages du capteur ferait sortir les curseurs de leur domaine. */
    private fun clampToCamera(settings: CaptureSettings, camera: CameraCapabilities): CaptureSettings {
        val exposure = if (camera.maxExposureSec > 0) {
            settings.exposureSec.coerceIn(camera.minExposureSec, camera.maxExposureSec)
        } else {
            settings.exposureSec
        }
        val iso = camera.isoRange?.let { settings.iso.coerceIn(it.lower, it.upper) } ?: settings.iso
        return settings.copy(exposureSec = exposure, iso = iso)
    }

    fun setBlackout(on: Boolean) = _state.update { it.copy(blackout = on) }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun notify(text: String) = _state.update { it.copy(message = text) }

    fun onRotationChanged(rotationDegrees: Int) = engine.onRotationChanged(rotationDegrees)

    private fun refreshResources() {
        val app = getApplication<Application>()
        val battery = (app.getSystemService(Application.BATTERY_SERVICE) as? BatteryManager)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
        val stat = runCatching {
            StatFs(Environment.getExternalStorageDirectory().path)
        }.getOrNull()
        val freeMb = stat?.let { it.availableBytes / (1024 * 1024) } ?: 0

        _state.update { it.copy(batteryPct = battery, freeMb = freeMb) }

        val s = _state.value
        if (!s.watching) return
        if (battery <= s.settings.stopBelowBatteryPct) {
            stop()
            _state.update { it.copy(message = "Veille arrêtée : batterie à $battery %") }
        } else if (freeMb in 1 until s.settings.stopBelowFreeMb.toLong()) {
            stop()
            _state.update { it.copy(message = "Veille arrêtée : $freeMb Mo restants") }
        }
    }

    override fun onCleared() {
        engine.release()
        super.onCleared()
    }
}
