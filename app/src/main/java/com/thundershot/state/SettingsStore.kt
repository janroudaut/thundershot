package com.thundershot.state

import android.content.Context
import com.thundershot.camera.CaptureMode
import com.thundershot.camera.CaptureSettings
import com.thundershot.camera.FocusSetting

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("thundershot", Context.MODE_PRIVATE)

    fun load(): CaptureSettings {
        val d = CaptureSettings()
        return CaptureSettings(
            mode = runCatching {
                CaptureMode.valueOf(prefs.getString(KEY_MODE, d.mode.name)!!)
            }.getOrDefault(d.mode),
            sensitivity = prefs.getInt(KEY_SENSITIVITY, d.sensitivity),
            exposureSec = prefs.getFloat(KEY_EXPOSURE, d.exposureSec.toFloat()).toDouble(),
            iso = prefs.getInt(KEY_ISO, d.iso),
            focus = when (prefs.getString(KEY_FOCUS_MODE, "infinity")) {
                "auto" -> FocusSetting.Auto
                "manual" -> FocusSetting.Manual(prefs.getFloat(KEY_FOCUS_VALUE, 0f))
                else -> FocusSetting.Infinity
            },
            saveRaw = prefs.getBoolean(KEY_RAW, d.saveRaw),
            saveBufferedFrame = prefs.getBoolean(KEY_BUFFERED, d.saveBufferedFrame),
        )
    }

    fun save(settings: CaptureSettings) {
        prefs.edit().apply {
            putString(KEY_MODE, settings.mode.name)
            putInt(KEY_SENSITIVITY, settings.sensitivity)
            putFloat(KEY_EXPOSURE, settings.exposureSec.toFloat())
            putInt(KEY_ISO, settings.iso)
            when (val f = settings.focus) {
                FocusSetting.Auto -> putString(KEY_FOCUS_MODE, "auto")
                FocusSetting.Infinity -> putString(KEY_FOCUS_MODE, "infinity")
                is FocusSetting.Manual -> {
                    putString(KEY_FOCUS_MODE, "manual")
                    putFloat(KEY_FOCUS_VALUE, f.diopters)
                }
            }
            putBoolean(KEY_RAW, settings.saveRaw)
            putBoolean(KEY_BUFFERED, settings.saveBufferedFrame)
        }.apply()
    }

    private companion object {
        const val KEY_MODE = "mode"
        const val KEY_SENSITIVITY = "sensitivity"
        const val KEY_EXPOSURE = "exposure"
        const val KEY_ISO = "iso"
        const val KEY_FOCUS_MODE = "focus_mode"
        const val KEY_FOCUS_VALUE = "focus_value"
        const val KEY_RAW = "raw"
        const val KEY_BUFFERED = "buffered"
    }
}
