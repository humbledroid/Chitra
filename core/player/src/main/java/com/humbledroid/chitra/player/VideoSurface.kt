package com.humbledroid.chitra.player

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * A SurfaceView, not a TextureView: SurfaceView frames go to a hardware overlay plane
 * and never pass through the app's own GPU composition, which saves power on every frame.
 */
@Composable
fun VideoSurface(engine: PlayerEngine, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = engine.attachSurface(holder.surface)
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
                        engine.setSurfaceSize(width, height)
                    override fun surfaceDestroyed(holder: SurfaceHolder) = engine.detachSurface()
                })
            }
        },
    )
}
