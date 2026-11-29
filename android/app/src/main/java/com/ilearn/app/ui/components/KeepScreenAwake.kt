package com.ilearn.app.ui.components

import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.ilearn.app.ui.util.findActivity
import java.util.WeakHashMap

internal fun shouldKeepScreenAwake(
    isPlaying: Boolean,
    isBuffering: Boolean = false,
    hasError: Boolean = false
): Boolean = !hasError && (isPlaying || isBuffering)

internal class KeepScreenTokenTracker<K>(
    private val mapFactory: () -> MutableMap<K, MutableSet<Any>> = { mutableMapOf() },
    private val onWindowKeepScreenChange: (K, Boolean) -> Unit
) {
    private val lock = Any()
    private val activeTokensByKey: MutableMap<K, MutableSet<Any>> = mapFactory()

    fun acquire(key: K?, token: Any) {
        if (key == null) return
        val becameActive = synchronized(lock) {
            val tokens = activeTokensByKey.getOrPut(key) { mutableSetOf() }
            val wasEmpty = tokens.isEmpty()
            tokens.add(token)
            wasEmpty
        }
        if (becameActive) {
            onWindowKeepScreenChange(key, true)
        }
    }

    fun release(key: K?, token: Any) {
        if (key == null) return
        val becameIdle = synchronized(lock) {
            val tokens = activeTokensByKey[key] ?: return@synchronized false
            val removed = tokens.remove(token)
            if (removed && tokens.isEmpty()) {
                activeTokensByKey.remove(key)
                true
            } else {
                false
            }
        }
        if (becameIdle) {
            onWindowKeepScreenChange(key, false)
        }
    }
}

internal object KeepScreenOnRegistry {
    private val tracker = KeepScreenTokenTracker<Window>(
        mapFactory = { WeakHashMap() },
        onWindowKeepScreenChange = { window, keepOn ->
            if (keepOn) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    )

    fun acquire(window: Window?, token: Any) = tracker.acquire(window, token)
    fun release(window: Window?, token: Any) = tracker.release(window, token)
}

/**
 * Keeps the host window awake while active lesson playback is running and releases
 * [WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON] only when no active player remains.
 */
@Composable
fun KeepScreenAwake(enabled: Boolean) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val window = activity?.window
    val token = remember { Any() }

    DisposableEffect(window, enabled) {
        if (enabled) {
            KeepScreenOnRegistry.acquire(window, token)
        } else {
            KeepScreenOnRegistry.release(window, token)
        }
        onDispose {
            KeepScreenOnRegistry.release(window, token)
        }
    }
}
