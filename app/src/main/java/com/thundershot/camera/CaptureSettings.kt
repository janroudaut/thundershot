package com.thundershot.camera

enum class CaptureMode { NIGHT, DAY }

sealed interface FocusSetting {
    data object Infinity : FocusSetting
    data object Auto : FocusSetting
    /** Dioptries : 0 = infini, valeur croissante = plus près. */
    data class Manual(val diopters: Float) : FocusSetting
}

data class CaptureSettings(
    val mode: CaptureMode = CaptureMode.NIGHT,
    val sensitivity: Int = 5,
    val exposureSec: Double = 1.0,
    val iso: Int = 200,
    val focus: FocusSetting = FocusSetting.Infinity,
    val saveRaw: Boolean = true,
    val saveBufferedFrame: Boolean = true,
    val jpegQuality: Int = 97,
    val stopBelowBatteryPct: Int = 10,
    val stopBelowFreeMb: Int = 500,
) {
    val exposureNs: Long get() = (exposureSec * 1_000_000_000.0).toLong()
}
