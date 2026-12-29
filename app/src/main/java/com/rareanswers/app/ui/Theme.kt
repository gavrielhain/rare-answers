package com.rareanswers.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

private val colors = lightColorScheme(
    primary = Color(0xFF4A3580),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7DEFF),
    onPrimaryContainer = Color(0xFF1F0E4B),
    secondary = Color(0xFF8A5A00),
    background = Color(0xFFF7F5FA),
    surface = Color.White,
    surfaceVariant = Color(0xFFECE8F2),
)

/** The whole app is in Hebrew, so right-to-left is forced whatever the phone language is. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)
    }
}

/** The seven rarity levels, drawn as the seven belts. Index 0 is level 1. */
data class Belt(val name: String, val color: Color, val onColor: Color, val rarity: String)

val belts = listOf(
    Belt("לבנה", Color(0xFFFFFFFF), Color(0xFF222222), "נפוצה מאוד"),
    Belt("צהובה", Color(0xFFFFD54F), Color(0xFF222222), "נפוצה"),
    Belt("כתומה", Color(0xFFFB8C00), Color(0xFF222222), "די נפוצה"),
    Belt("ירוקה", Color(0xFF2E7D32), Color.White, "בינונית"),
    Belt("כחולה", Color(0xFF1565C0), Color.White, "נדירה"),
    Belt("חומה", Color(0xFF6D4C41), Color.White, "נדירה מאוד"),
    Belt("שחורה", Color(0xFF111111), Color.White, "הכי נדירה"),
)
