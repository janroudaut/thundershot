package com.thundershot.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Deux icônes dessinées ici plutôt qu'importées : material-icons-extended pèse des dizaines de Mo. */

val BoltIcon: ImageVector by lazy {
    icon("bolt") {
        moveTo(13f, 2f)
        lineTo(4.5f, 13.5f)
        horizontalLineTo(10f)
        lineTo(9f, 22f)
        lineTo(19.5f, 10f)
        horizontalLineTo(13.5f)
        close()
    }
}

val MoonIcon: ImageVector by lazy {
    icon("moon") {
        moveTo(12.3f, 3.2f)
        curveTo(8.2f, 3.8f, 5f, 7.4f, 5f, 11.7f)
        curveTo(5f, 16.4f, 8.8f, 20.2f, 13.5f, 20.2f)
        curveTo(17f, 20.2f, 20f, 18.1f, 21.2f, 15.1f)
        curveTo(20.7f, 15.2f, 20.2f, 15.3f, 19.7f, 15.3f)
        curveTo(15.6f, 15.3f, 12.3f, 12f, 12.3f, 7.9f)
        curveTo(12.3f, 6.3f, 12.8f, 4.7f, 13.7f, 3.4f)
        close()
    }
}

private fun icon(
    name: String,
    pathBuilder: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(fill = SolidColor(Color.White), pathBuilder = pathBuilder)
}.build()
