package com.fitbittrack.pulse.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.core.graphics.drawable.toDrawable

/**
 * Status and navigation bar icons and the window background follow the app's own theme, not just the
 * phone's, so they stay readable when the user forces Light or Dark.
 */
@Composable
fun ComponentActivity.MatchSystemBars(mode: ThemeMode) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    DisposableEffect(dark) {
        val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
        else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        window.setBackgroundDrawable((if (dark) 0xFF0B1018.toInt() else 0xFFF4F6FA.toInt()).toDrawable())
        onDispose {}
    }
}
