package com.chessrating.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val ChessColors = darkColorScheme(
    primary = Color(0xFF8DAAFF),
    onPrimary = Color(0xFF101216),
    background = Color(0xFF101216),
    surface = Color(0xFF191D23),
    onSurface = Color.White
)

@Composable
fun ChessRatingTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ChessColors, content = content)
}
