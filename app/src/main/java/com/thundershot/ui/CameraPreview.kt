package com.thundershot.ui

import android.util.Size
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * La taille du tampon doit être une taille annoncée par la caméra, sinon la session est refusée :
 * d'où le setFixedSize plutôt qu'un dimensionnement laissé à la vue.
 */
@Composable
fun CameraPreview(
    bufferSize: Size?,
    modifier: Modifier = Modifier,
    onSurface: (Surface?) -> Unit,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = onSurface(holder.surface)

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int,
                    ) = onSurface(holder.surface)

                    override fun surfaceDestroyed(holder: SurfaceHolder) = onSurface(null)
                })
            }
        },
        update = { view ->
            bufferSize?.let { view.holder.setFixedSize(it.width, it.height) }
        },
    )
}
