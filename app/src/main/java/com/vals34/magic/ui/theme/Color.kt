package com.vals34.magic.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

enum class Register {
    Gallery, Operator, Dim
}

@Immutable
data class StatusColors(
    val ok: Color,
    val warning: Color,
    val danger: Color,
    val info: Color,
    val neutral: Color
)

object MagicColors {
    val videoBlack = Color(0xFF000000)

    val galleryStatus = StatusColors(
        ok = Color(0xFF8FD69B),
        warning = Color(0xFFF5C36B),
        danger = Color(0xFFFFB4AB),
        info = Color(0xFFA8C7FA),
        neutral = Color(0xFFC4C7C5)
    )

    val operatorStatus = StatusColors(
        ok = Color(0xFF83D8A1),
        warning = Color(0xFFF1C477),
        danger = Color(0xFFFFB4AB),
        info = Color(0xFF91C9F7),
        neutral = Color(0xFFB8C2C0)
    )

    val dimStatus = StatusColors(
        ok = Color(0xFF789A81),
        warning = Color(0xFFA58D68),
        danger = Color(0xFFAA817D),
        info = Color(0xFF8195A5),
        neutral = Color(0xFF828282)
    )

    val dimRedSuit = Color(0xFFB18383)
    val dimBlackSuit = Color(0xFF969A9E)
}

val GalleryStatus: StatusColors get() = MagicColors.galleryStatus
val OperatorStatus: StatusColors get() = MagicColors.operatorStatus
val DimStatus: StatusColors get() = MagicColors.dimStatus

val GalleryColors = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF084282),
    onPrimaryContainer = Color(0xFFD3E3FD),

    secondary = Color(0xFFC2C7CF),
    onSecondary = Color(0xFF2B3038),
    secondaryContainer = Color(0xFF414751),
    onSecondaryContainer = Color(0xFFDEE3EB),

    tertiary = Color(0xFFD6BDE4),
    onTertiary = Color(0xFF3B2948),
    tertiaryContainer = Color(0xFF523F60),
    onTertiaryContainer = Color(0xFFF2DAFF),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),

    background = Color(0xFF121212),
    onBackground = Color(0xFFE6E6E6),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFE6E6E6),
    surfaceVariant = Color(0xFF444746),
    onSurfaceVariant = Color(0xFFC4C7C5),

    surfaceDim = Color(0xFF121212),
    surfaceBright = Color(0xFF383838),
    surfaceContainerLowest = Color(0xFF0D0D0D),
    surfaceContainerLow = Color(0xFF1A1A1A),
    surfaceContainer = Color(0xFF202124),
    surfaceContainerHigh = Color(0xFF2B2C2F),
    surfaceContainerHighest = Color(0xFF35363A),

    outline = Color(0xFF919491),
    outlineVariant = Color(0xFF444746),
    scrim = Color(0xFF000000),
    surfaceTint = Color(0xFFA8C7FA),

    inverseSurface = Color(0xFFE6E6E6),
    inverseOnSurface = Color(0xFF303030),
    inversePrimary = Color(0xFF0B57D0)
)

val OperatorColors = darkColorScheme(
    primary = Color(0xFF79D6CC),
    onPrimary = Color(0xFF003732),
    primaryContainer = Color(0xFF124E49),
    onPrimaryContainer = Color(0xFFA2F2E8),

    secondary = Color(0xFFB2CCC8),
    onSecondary = Color(0xFF1D3532),
    secondaryContainer = Color(0xFF334B48),
    onSecondaryContainer = Color(0xFFCDE8E4),

    tertiary = Color(0xFFB6C9EE),
    onTertiary = Color(0xFF1E304D),
    tertiaryContainer = Color(0xFF354764),
    onTertiaryContainer = Color(0xFFD7E3FF),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF7D191B),
    onErrorContainer = Color(0xFFFFDAD6),

    background = Color(0xFF101010),
    onBackground = Color(0xFFF0F0F0),
    surface = Color(0xFF101010),
    onSurface = Color(0xFFF0F0F0),
    surfaceVariant = Color(0xFF34413F),
    onSurfaceVariant = Color(0xFFB8C2C0),

    surfaceDim = Color(0xFF101010),
    surfaceBright = Color(0xFF343A39),
    surfaceContainerLowest = Color(0xFF0B0C0C),
    surfaceContainerLow = Color(0xFF151817),
    surfaceContainer = Color(0xFF1B201F),
    surfaceContainerHigh = Color(0xFF232A29),
    surfaceContainerHighest = Color(0xFF2D3534),

    outline = Color(0xFF889390),
    outlineVariant = Color(0xFF3B4745),
    scrim = Color(0xFF000000),
    surfaceTint = Color(0xFF79D6CC),

    inverseSurface = Color(0xFFE0E3E1),
    inverseOnSurface = Color(0xFF202423),
    inversePrimary = Color(0xFF006B63)
)

val DimColors = darkColorScheme(
    primary = Color(0xFF909090),
    onPrimary = Color(0xFF080808),
    primaryContainer = Color(0xFF202020),
    onPrimaryContainer = Color(0xFF929292),

    secondary = Color(0xFF888888),
    onSecondary = Color(0xFF080808),
    secondaryContainer = Color(0xFF191919),
    onSecondaryContainer = Color(0xFF8D8D8D),

    tertiary = Color(0xFF8195A5),
    onTertiary = Color(0xFF080808),
    tertiaryContainer = Color(0xFF141C22),
    onTertiaryContainer = Color(0xFF91A3B1),

    error = Color(0xFFAA817D),
    onError = Color(0xFF100605),
    errorContainer = Color(0xFF241515),
    onErrorContainer = Color(0xFFB58C86),

    background = Color(0xFF050505),
    onBackground = Color(0xFF888888),
    surface = Color(0xFF050505),
    onSurface = Color(0xFF888888),
    surfaceVariant = Color(0xFF181818),
    onSurfaceVariant = Color(0xFF828282),

    surfaceDim = Color(0xFF050505),
    surfaceBright = Color(0xFF202020),
    surfaceContainerLowest = Color(0xFF030303),
    surfaceContainerLow = Color(0xFF090909),
    surfaceContainer = Color(0xFF101010),
    surfaceContainerHigh = Color(0xFF151515),
    surfaceContainerHighest = Color(0xFF181818),

    outline = Color(0xFF686868),
    outlineVariant = Color(0xFF303030),
    scrim = Color(0xFF000000),
    surfaceTint = Color(0xFF909090),

    inverseSurface = Color(0xFF202020),
    inverseOnSurface = Color(0xFF929292),
    inversePrimary = Color(0xFF9A9A9A)
)