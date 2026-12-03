package com.coppertrace.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable

/**
 * The app chrome follows the canvas.
 *
 * The canvas is drawn by the renderer, not by Compose, so it used to be that only
 * the canvas changed with the Light canvas switch while the bar, buttons and text
 * stayed dark. On the light canvas that left near-black buttons floating on
 * near-white board, which is exactly the combination where a control reads as a
 * hole in the drawing rather than something you can press. Both schemes below are
 * keyed to the matching [com.coppertrace.viewer.render.BoardPalette] so the chrome
 * and the board always agree about what "light" means.
 *
 * The canvas switch, not the system setting, decides: the two have to match each
 * other, and a chrome that follows the OS while the board follows the switch is
 * how you end up with dark buttons on a dark board.
 */
@Composable
fun CopperTraceTheme(lightCanvas: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (lightCanvas) LightChrome else DarkChrome,
        content = content,
    )
}

/**
 * Paints the window itself - the background behind the canvas and the system bars -
 * to match the canvas.
 *
 * The XML theme has to pick one colour and it is applied before Compose runs, so
 * without this a light board opens over a near-black window: one dark flash, and on
 * a light canvas the gesture bar is a dark notch down the side of the drawing.
 * Called from [MainActivity] before the first frame and again whenever the canvas
 * switch moves.
 */
fun applyWindowColours(context: Context, lightCanvas: Boolean) {
    val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
        .firstOrNull { it is Activity } as? Activity ?: return
    val background = if (lightCanvas) WindowLight else WindowDark
    activity.window.setBackgroundDrawable(ColorDrawable(background))
    activity.window.statusBarColor = background
    activity.window.navigationBarColor = background
}

private val AccentLight = Color(0xFF0A84C4)
private val AccentDark = Color(0xFF35C2FF)

/** BoardPalette.Light.background, as an android.graphics.Color for the window. */
private val WindowLight = android.graphics.Color.parseColor("#F2F3F5")

/** BoardPalette.Dark.background. */
private val WindowDark = android.graphics.Color.parseColor("#07090A")

/** Matches BoardPalette.Light: near-white canvas, dark pads, near-black labels. */
private val LightChrome: ColorScheme = lightColorScheme(
    primary = AccentLight,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3EBFA),
    onPrimaryContainer = Color(0xFF00334D),
    secondary = Color(0xFF4A6472),
    onSecondary = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF12171C),
    surfaceVariant = Color(0xFFDFE3E8),
    onSurfaceVariant = Color(0xFF44484E),
    outline = Color(0xFF73777E),
    outlineVariant = Color(0xFFC2C6CC),
    error = Color(0xFFD1221F),
    onError = Color(0xFFFFFFFF),
)

/** Matches BoardPalette.Dark: near-black canvas, glowing copper. */
private val DarkChrome: ColorScheme = darkColorScheme(
    primary = AccentDark,
    onPrimary = Color(0xFF00344D),
    primaryContainer = Color(0xFF004C6E),
    onPrimaryContainer = Color(0xFFB9E5FF),
    secondary = Color(0xFFA9C9DC),
    onSecondary = Color(0xFF13212A),
    surface = Color(0xFF1A1D21),
    onSurface = Color(0xFFE3E7EB),
    surfaceVariant = Color(0xFF41464C),
    onSurfaceVariant = Color(0xFFC2C8CF),
    outline = Color(0xFF8C929A),
    outlineVariant = Color(0xFF42474D),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)
