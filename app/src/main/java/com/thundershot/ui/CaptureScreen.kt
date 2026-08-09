package com.thundershot.ui

import android.util.Size
import android.view.Surface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import com.thundershot.ui.theme.BoltIcon
import com.thundershot.ui.theme.MoonIcon
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thundershot.camera.CaptureMode
import com.thundershot.state.SessionShot
import com.thundershot.state.UiState
import com.thundershot.ui.theme.Alert
import com.thundershot.ui.theme.Amber
import com.thundershot.ui.theme.StormBlue
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min

@Composable
fun CaptureScreen(
    state: UiState,
    onSurface: (Surface?) -> Unit,
    onToggleWatch: () -> Unit,
    onBlackout: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onDismissMessage: () -> Unit,
) {
    val previewSize = state.camera?.previewSize()?.let { Size(it.width, it.height) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Étirer l'aperçu au format de l'écran déformerait la scène — un disque deviendrait ovale —
        // et fausserait le cadrage : on montre le champ réellement capturé, bandes noires comprises.
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val longSide = max(previewSize?.width ?: 16, previewSize?.height ?: 9).toFloat()
            val shortSide = min(previewSize?.width ?: 16, previewSize?.height ?: 9).toFloat()
            val portrait = maxHeight > maxWidth
            val frameRatio = if (portrait) shortSide / longSide else longSide / shortSide
            val screenRatio = maxWidth / maxHeight

            CameraPreview(
                bufferSize = previewSize,
                modifier = if (frameRatio > screenRatio) {
                    Modifier.fillMaxWidth().aspectRatio(frameRatio)
                } else {
                    Modifier.fillMaxHeight().aspectRatio(frameRatio)
                },
                onSurface = onSurface,
            )
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.75f),
                        0.25f to Color.Transparent,
                        0.68f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.88f),
                    )
                )
        )

        StatusBar(
            state,
            Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        )

        LightMeter(
            luma = state.luma,
            active = state.watching,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 14.dp)
                .height(200.dp)
                .width(6.dp),
        )

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(state.message != null) {
                Text(
                    text = state.message.orEmpty(),
                    color = Alert,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(bottom = 12.dp)
                        .clickable { onDismissMessage() },
                )
            }

            if (state.shots.isNotEmpty()) {
                ShotStrip(state.shots, Modifier.padding(bottom = 16.dp))
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, "Réglages", tint = Color.White)
                }

                WatchButton(watching = state.watching, onClick = onToggleWatch)

                IconButton(
                    onClick = { if (state.watching) onBlackout(true) else onOpenDiagnostics() }
                ) {
                    Icon(
                        imageVector = if (state.watching) MoonIcon else Icons.Filled.Info,
                        contentDescription = if (state.watching) "Écran noir" else "Diagnostic",
                        tint = Color.White,
                    )
                }
            }
        }

        if (state.blackout && state.watching) {
            BlackoutVeil(state) { onBlackout(false) }
        }
    }
}

@Composable
private fun StatusBar(state: UiState, modifier: Modifier = Modifier) {
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.watching, state.startedAtMs) {
        while (state.watching) {
            elapsed = System.currentTimeMillis() - state.startedAtMs
            delay(1_000)
        }
        if (!state.watching) elapsed = 0
    }

    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = if (state.settings.mode == CaptureMode.NIGHT) "MODE NUIT" else "MODE JOUR",
                color = Amber,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = if (state.watching) "en veille · ${formatDuration(elapsed)}" else "à l'arrêt",
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                BoltIcon,
                contentDescription = null,
                tint = Amber,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "${state.shots.size}",
                color = Color.White,
                fontSize = 20.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(start = 4.dp, end = 14.dp),
            )
            Text(
                text = "${state.batteryPct}%",
                color = if (state.batteryPct <= 15) Alert else Color.White.copy(alpha = 0.75f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

/** Jauge de luminance : elle bouge à chaque image analysée, c'est le signe que la veille tourne. */
@Composable
private fun LightMeter(luma: Float, active: Boolean, modifier: Modifier = Modifier) {
    val level by animateFloatAsState(
        targetValue = (luma / 255f).coerceIn(0f, 1f),
        label = "luma",
    )
    Canvas(modifier) {
        drawRoundRect(
            color = Color.White.copy(alpha = 0.15f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width / 2),
        )
        if (!active) return@Canvas
        val h = size.height * level
        drawRoundRect(
            brush = Brush.verticalGradient(
                listOf(Amber, StormBlue),
                startY = size.height - h,
                endY = size.height,
            ),
            topLeft = Offset(0f, size.height - h),
            size = androidx.compose.ui.geometry.Size(size.width, h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width / 2),
        )
    }
}

@Composable
private fun WatchButton(watching: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (watching) Alert else Amber,
            contentColor = Color(0xFF14100A),
        ),
        modifier = Modifier.height(58.dp).width(190.dp),
    ) {
        Text(
            text = if (watching) "ARRÊTER" else "DÉMARRER",
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
            letterSpacing = 2.sp,
        )
    }
}

@Composable
private fun ShotStrip(shots: List<SessionShot>, modifier: Modifier = Modifier) {
    LazyRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(shots, key = { it.record.id }) { shot ->
            Box(
                Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = shot.thumbnail
                if (bitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(BoltIcon, null, tint = Amber, modifier = Modifier.size(20.dp))
                }
                if (shot.record.files.any { it.raw }) {
                    Text(
                        "RAW",
                        color = Amber,
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .background(Color.Black.copy(alpha = 0.6f))
                            .padding(horizontal = 3.dp),
                    )
                }
            }
        }
    }
}

/** Veille écran noir : la session caméra continue, l'écran ne consomme plus et n'éblouit personne. */
@Composable
private fun BlackoutVeil(state: UiState, onExit: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(onClick = onExit),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${state.shots.size}",
                color = Color(0xFF6E1F14),
                fontSize = 44.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "veille en cours · toucher pour revenir",
                color = Color(0xFF4A1610),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

private fun formatDuration(ms: Long): String {
    val total = ms / 1000
    return "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
}
