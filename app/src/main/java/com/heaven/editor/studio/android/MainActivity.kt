package com.heaven.editor.studio.android

import android.content.ComponentCallbacks2
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.heaven.editor.studio.android.data.local.Canvas2DCompositionRenderer
import com.heaven.editor.studio.android.diagnostics.PerformanceDiagnostics
import com.heaven.editor.studio.android.ui.HeavenStudioApp

object MemoryTrimDispatcher {
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun register(listener: (Boolean) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun dispatch(aggressive: Boolean) {
        listeners.forEach { listener -> runCatching { listener(aggressive) } }
    }
}

class MainActivity : ComponentActivity() {
    private var immersiveReapplyPending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        PerformanceDiagnostics.installDebugStrictMode()
        super.onCreate(savedInstanceState)
        PerformanceDiagnostics.prewarmAppInBackground(applicationContext)
        enableEdgeToEdge()
        installImmersiveInsetsGuard()
        applyImmersiveFullscreen()

        setContent {
            HeavenStudioApp()
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveFullscreen()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveFullscreen()
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            val aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
            Canvas2DCompositionRenderer.trimMemory(aggressive)
            MemoryTrimDispatcher.dispatch(aggressive)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        Canvas2DCompositionRenderer.trimMemory(aggressive = true)
        MemoryTrimDispatcher.dispatch(aggressive = true)
    }

    private fun installImmersiveInsetsGuard() {
        runCatching {
            val decor = window.decorView
            ViewCompat.setOnApplyWindowInsetsListener(decor) { v, insets ->
                val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
                val navOrStatusVisible =
                    insets.isVisible(WindowInsetsCompat.Type.navigationBars()) ||
                        insets.isVisible(WindowInsetsCompat.Type.statusBars())
                if (!imeVisible && navOrStatusVisible && !immersiveReapplyPending) {
                    immersiveReapplyPending = true
                    v.post {
                        immersiveReapplyPending = false
                        applyImmersiveFullscreen()
                    }
                }
                ViewCompat.onApplyWindowInsets(v, insets)
            }
        }
    }

    private fun applyImmersiveFullscreen() {
        runCatching {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                    )
            }
        }
    }
}
