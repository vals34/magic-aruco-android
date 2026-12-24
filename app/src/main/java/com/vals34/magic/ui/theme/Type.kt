package com.vals34.magic.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun magicTextStyle(
    size: Int,
    lineHeight: Int,
    spacing: Float = 0f,
    weight: FontWeight = FontWeight.Normal
) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = spacing.sp
)

val MagicTypography = Typography(
    displayLarge = magicTextStyle(57, 64, -0.25f),
    displayMedium = magicTextStyle(45, 52),
    displaySmall = magicTextStyle(36, 44),

    headlineLarge = magicTextStyle(32, 40),
    headlineMedium = magicTextStyle(28, 36),
    headlineSmall = magicTextStyle(24, 32),

    titleLarge = magicTextStyle(22, 28),
    titleMedium = magicTextStyle(
        16, 24, 0.15f, FontWeight.Medium
    ),
    titleSmall = magicTextStyle(
        14, 20, 0.1f, FontWeight.Medium
    ),

    bodyLarge = magicTextStyle(16, 24, 0.5f),
    bodyMedium = magicTextStyle(14, 20, 0.25f),
    bodySmall = magicTextStyle(12, 16, 0.4f),

    labelLarge = magicTextStyle(
        14, 20, 0.1f, FontWeight.Medium
    ),
    labelMedium = magicTextStyle(
        12, 16, 0.5f, FontWeight.Medium
    ),
    labelSmall = magicTextStyle(
        11, 16, 0.5f, FontWeight.Medium
    )
)

object MagicTextStyles {
    val stateDigits = MagicTypography.headlineMedium.copy(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        letterSpacing = 1.sp
    )

    val button = MagicTypography.labelLarge.copy(
        fontWeight = FontWeight.SemiBold
    )

    val sendButton = MagicTypography.titleMedium.copy(
        fontWeight = FontWeight.SemiBold
    )

    val pairingCode = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 36.sp,
        lineHeight = 44.sp,
        letterSpacing = 4.sp
    )

    val keypadDigit = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = 0.sp
    )

    val cardRank = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp
    )
}