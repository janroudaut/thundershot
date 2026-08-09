package com.thundershot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thundershot.camera.CaptureMode
import com.thundershot.camera.CaptureSettings
import com.thundershot.camera.FocusSetting
import com.thundershot.state.UiState
import com.thundershot.ui.theme.Amber
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: UiState,
    onChange: ((CaptureSettings) -> CaptureSettings) -> Unit,
    onBack: () -> Unit,
) {
    val s = state.settings
    val camera = state.camera

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 40.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    "Retour",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Text(
                "Réglages",
                fontSize = 20.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        Section("Mode de guet") {
            Row(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = s.mode == CaptureMode.NIGHT,
                    onClick = { onChange { it.copy(mode = CaptureMode.NIGHT) } },
                    enabled = state.nightAvailable,
                    label = { Text("Nuit — poses longues") },
                )
                FilterChip(
                    selected = s.mode == CaptureMode.DAY,
                    onClick = { onChange { it.copy(mode = CaptureMode.DAY) } },
                    label = { Text("Jour — détection") },
                )
            }
            Hint(
                if (state.nightAvailable) {
                    "Nuit : le capteur reste ouvert en poses enchaînées, aucun éclair ne peut passer entre deux images. Jour : l'app surveille l'aperçu et déclenche au flash."
                } else {
                    "Ce capteur n'accepte pas la pose manuelle : seul le mode Jour est disponible."
                }
            )
        }

        Section("Sensibilité de détection") {
            ValueRow("Niveau", "${s.sensitivity} / 10")
            Slider(
                value = s.sensitivity.toFloat(),
                onValueChange = { v -> onChange { it.copy(sensitivity = v.roundToInt()) } },
                valueRange = 1f..10f,
                steps = 8,
            )
            Hint(
                "Plus haut = éclairs lointains et faibles captés, mais plus de fausses alertes " +
                    "(phares, nuages qui s'éclairent). 5 convient à un orage à quelques kilomètres."
            )
        }

        if (s.mode == CaptureMode.NIGHT && state.nightAvailable) {
            Section("Pose") {
                val maxExposure = (camera?.maxExposureSec ?: 2.0).coerceIn(0.05, 8.0)
                val minExposure = (camera?.minExposureSec ?: 0.05)
                    .coerceAtLeast(0.02).coerceAtMost(maxExposure / 2)
                ValueRow("Durée", String.format(Locale.FRANCE, "%.2f s", s.exposureSec))
                Slider(
                    value = s.exposureSec.toFloat().coerceIn(minExposure.toFloat(), maxExposure.toFloat()),
                    onValueChange = { v -> onChange { it.copy(exposureSec = v.toDouble()) } },
                    valueRange = minExposure.toFloat()..maxExposure.toFloat(),
                )
                ValueRow("Sensibilité ISO", "${s.iso}")
                val isoLow = camera?.isoRange?.lower?.toFloat() ?: 50f
                val isoHigh = (camera?.isoRange?.upper?.toFloat() ?: 800f)
                    .coerceAtMost(1600f).coerceAtLeast(isoLow + 1f)
                Slider(
                    value = s.iso.toFloat().coerceIn(isoLow, isoHigh),
                    onValueChange = { v -> onChange { it.copy(iso = v.roundToInt()) } },
                    valueRange = isoLow..isoHigh,
                )
                Hint(
                    "Un éclair est très lumineux : ISO bas et pose la plus longue que le capteur " +
                        "accepte donnent le meilleur rendu, ciel propre et éclair non brûlé."
                )
            }
        }

        Section("Mise au point") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = s.focus is FocusSetting.Infinity,
                    onClick = { onChange { it.copy(focus = FocusSetting.Infinity) } },
                    label = { Text("Infini") },
                )
                FilterChip(
                    selected = s.focus is FocusSetting.Auto,
                    onClick = { onChange { it.copy(focus = FocusSetting.Auto) } },
                    label = { Text("Auto") },
                )
                FilterChip(
                    selected = s.focus is FocusSetting.Manual,
                    onClick = { onChange { it.copy(focus = FocusSetting.Manual(0.2f)) } },
                    label = { Text("Manuelle") },
                )
            }
            val manual = s.focus as? FocusSetting.Manual
            if (manual != null) {
                Slider(
                    value = manual.diopters,
                    onValueChange = { v -> onChange { it.copy(focus = FocusSetting.Manual(v)) } },
                    valueRange = 0f..(camera?.minFocusDistance ?: 10f),
                )
            }
            if (camera?.fixedFocus == true) {
                Hint("Objectif à focus fixe : la mise au point est déjà sur l'infini.")
            }
        }

        Section("Enregistrement") {
            ToggleRow(
                title = "RAW (DNG) en plus du JPEG",
                checked = s.saveRaw && state.rawAvailable,
                enabled = state.rawAvailable,
                onCheckedChange = { v -> onChange { it.copy(saveRaw = v) } },
            )
            if (!state.rawAvailable) {
                Hint("Ce capteur n'expose pas de flux RAW : les photos seront en JPEG.")
            }
            ToggleRow(
                title = "Image de secours immédiate (mode Jour)",
                checked = s.saveBufferedFrame,
                onCheckedChange = { v -> onChange { it.copy(saveBufferedFrame = v) } },
            )
            Hint(
                "En mode Jour, l'image déjà en mémoire au moment du flash est écrite tout de suite. " +
                    "Elle est moins définie que la photo pleine résolution, mais elle contient " +
                    "l'éclair à coup sûr."
            )
        }

        Section("Arrêt automatique") {
            ValueRow("Batterie minimale", "${s.stopBelowBatteryPct} %")
            Slider(
                value = s.stopBelowBatteryPct.toFloat(),
                onValueChange = { v -> onChange { it.copy(stopBelowBatteryPct = v.roundToInt()) } },
                valueRange = 0f..50f,
            )
            ValueRow("Espace libre minimal", "${s.stopBelowFreeMb} Mo")
            Slider(
                value = s.stopBelowFreeMb.toFloat(),
                onValueChange = { v -> onChange { it.copy(stopBelowFreeMb = v.roundToInt()) } },
                valueRange = 100f..5_000f,
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                title.uppercase(Locale.FRANCE),
                color = Amber,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun ValueRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp)
        Text(value, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = Amber)
    }
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(0.75f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}
