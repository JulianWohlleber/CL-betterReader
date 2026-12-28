package com.julianwohlleber.betterreader.eink.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import com.julianwohlleber.betterreader.eink.Keys

val LocalKeys = staticCompositionLocalOf { Keys() }

/**
 * Claim the hardware keys for the screen that calls this, and give them back
 * when it leaves.
 *
 * `rememberUpdatedState` is what makes it safe to register once: the handler
 * stays on the stack across recompositions while the lambdas it calls are
 * always the current ones. Re-registering whenever a lambda changed would pop
 * and push on every page turn, and a pop arriving after the next screen's push
 * would hand the keys to a screen that has already gone.
 */
@Composable
fun OwnsKeys(enabled: Boolean = true, onKey: (Int) -> Boolean) {
    val current by rememberUpdatedState(onKey)
    val keys = LocalKeys.current
    DisposableEffect(keys, enabled) {
        if (!enabled) return@DisposableEffect onDispose { }
        val handler = Keys.Handler { code -> current(code) }
        keys.push(handler)
        onDispose { keys.pop(handler) }
    }
}
