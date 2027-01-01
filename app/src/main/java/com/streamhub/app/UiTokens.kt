package com.streamhub.app

import androidx.compose.ui.graphics.Color

internal val ColorBackground: Color get() = themed(0xFF0F0F0F, 0xFF000000, 0xFFFFFFFF)
internal val ColorSurface: Color get() = themed(0xFF1A1A1A, 0xFF0D0D0D, 0xFFF4F4F5)
internal val ColorSurfaceVariant: Color get() = themed(0xFF262626, 0xFF1A1A1A, 0xFFE8E8EA)
internal val ColorAccent = Color(0xFFFF3341)
internal val ColorTextPrimary: Color get() = themed(0xFFF1F1F1, 0xFFF1F1F1, 0xFF18181B)
internal val ColorMuted: Color get() = themed(0xFFAAAAAA, 0xFFAAAAAA, 0xFF5F5F66)
internal val ColorDivider: Color get() = themed(0xFF2A2A2A, 0xFF1F1F1F, 0xFFDADADD)

private fun themed(dark: Long, amoled: Long, light: Long): Color = Color(
    when (AppSettings.theme) {
        "AMOLED" -> amoled
        "Terang" -> light
        else -> dark
    },
)
