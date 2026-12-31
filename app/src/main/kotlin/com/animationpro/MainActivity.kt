package com.animationpro

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.ViewModelProvider
import org.blender.blender.BlenderActivity

/**
 * Fallback/standalone Compose Activity hosting the Animation Pro 11" tablet studio shell.
 *
 * When launched via [BlenderActivity] (the manifest `LAUNCHER` activity hosting real
 * `libblender.so`), call [attachToBlenderActivity] to mount the exact same
 * [TabletStudioScreen] over Blender's Vulkan `ANativeWindow` with touch pass-through.
 */
class MainActivity : ComponentActivity() {

    private val studioViewModel: StudioViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TabletStudioScreen(
                viewModel = studioViewModel,
                hasNativeViewport = false,
            )
        }
    }

    companion object {
        /**
         * Attach the Compose tablet studio HUD overlay directly onto a running
         * [BlenderActivity] instance using its `setOverlayView(...)` slot.
         */
        @JvmStatic
        fun attachToBlenderActivity(activity: BlenderActivity) {
            val factory = ViewModelProvider.AndroidViewModelFactory.getInstance(
                activity.application as Application,
            )
            val vm = ViewModelProvider(activity, factory)[StudioViewModel::class.java]
            val composeView = ComposeView(activity).apply {
                setContent {
                    TabletStudioScreen(
                        viewModel = vm,
                        hasNativeViewport = activity.isNativeLoaded,
                    )
                }
            }
            activity.setOverlayView(composeView)
        }
    }
}
