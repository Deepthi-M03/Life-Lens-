package com.lifelens.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Brand blue carried over from the Expo prototype (frontend/src/screens/permission).
private val LifeLensBlue = Color(0xFF2563EB)

private val LightColors = lightColorScheme(primary = LifeLensBlue)
private val DarkColors = darkColorScheme(primary = Color(0xFF8AB4FF))

@Composable
fun LifeLensTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
