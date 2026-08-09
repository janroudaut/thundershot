package com.thundershot.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thundershot.BuildConfig
import com.thundershot.camera.CameraCapabilities
import com.thundershot.state.UiState
import com.thundershot.ui.theme.Alert
import com.thundershot.ui.theme.Amber
import java.util.Locale

@Composable
fun DiagnosticsScreen(
    state: UiState,
    onSelectCamera: (CameraCapabilities) -> Unit,
    onBack: () -> Unit,
) {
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
                "Capacités du téléphone",
                fontSize = 18.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        state.cameras.forEach { camera ->
            val selected = camera.cameraId == state.camera?.cameraId
            Card(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clickable { onSelectCamera(camera) },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.surfaceVariant
                    else MaterialTheme.colorScheme.surface
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Caméra ${camera.cameraId} · " +
                                if (camera.facingBack) "arrière" else "avant",
                            color = Amber,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        if (selected) {
                            Text(
                                "utilisée",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    Line("Niveau Camera2", camera.hardwareLevelName)
                    Line(
                        "Capteur",
                        camera.pixelArraySize?.let { "${it.width} × ${it.height}" } ?: "—",
                    )
                    Line(
                        "JPEG enregistré",
                        camera.largestJpeg?.let {
                            String.format(
                                Locale.FRANCE, "%d × %d (%.1f Mpx)",
                                it.width, it.height, camera.megapixels
                            )
                        } ?: "—",
                    )
                    Line(
                        "RAW enregistré",
                        camera.rawSize?.let { "${it.width} × ${it.height}" } ?: "—",
                    )
                    Verdict("Pose manuelle", camera.manualSensor)
                    Line(
                        "Pose la plus longue",
                        camera.exposureRangeNs?.let {
                            String.format(Locale.FRANCE, "%.2f s", it.upper / 1e9)
                        } ?: "—",
                    )
                    Line(
                        "Plage ISO",
                        camera.isoRange?.let { "${it.lower} – ${it.upper}" } ?: "—",
                    )
                    Verdict("RAW / DNG", camera.rawCapable)
                    Line("Cadence d'analyse", "${camera.maxAnalysisFps} img/s")
                    Line(
                        "Mise au point",
                        if (camera.fixedFocus) "fixe (infini)"
                        else String.format(Locale.FRANCE, "réglable, min %.2f m", 1f / camera.minFocusDistance),
                    )

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (camera.supportsNightMode) {
                            "Mode Nuit disponible : poses jusqu'à " +
                                String.format(Locale.FRANCE, "%.1f s", camera.maxExposureSec) + "."
                        } else {
                            "Mode Nuit indisponible sur cette caméra : pas de pose manuelle assez " +
                                "longue. Le mode Jour reste pleinement utilisable, y compris de nuit."
                        },
                        fontSize = 11.sp,
                        color = if (camera.supportsNightMode) MaterialTheme.colorScheme.onSurfaceVariant
                        else Alert,
                    )
                }
            }
        }

        Text(
            text = "Toucher une caméra pour l'utiliser. Sur un téléphone à plusieurs objectifs, " +
                "le grand-angle principal donne les meilleurs résultats sur un orage : il embrasse " +
                "plus de ciel et ouvre davantage.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )

        val context = LocalContext.current
        Text(
            text = "ThunderShot $versionName · code source sur GitHub",
            fontSize = 11.sp,
            color = Amber,
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .clickable {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)))
                    }
                },
        )
    }
}

private const val REPO_URL = "https://github.com/janroudaut/thundershot"

private val versionName: String get() = BuildConfig.VERSION_NAME

@Composable
private fun Line(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun Verdict(label: String, ok: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = if (ok) "oui" else "non",
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = if (ok) Amber else Alert,
        )
    }
}
