package com.offlinelink.app

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class ThemeChoice(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

internal data class AccentColors(val fill: Color, val onFill: Color, val text: Color, val soft: Color, val onSoft: Color)

internal data class AccentSpec(val dark: AccentColors, val light: AccentColors)

// Each accent keeps text on its fill at 4.5:1 or better in both modes.
internal enum class AccentChoice(val label: String, val spec: AccentSpec) {
    AURA(
        "Aura Orange",
        AccentSpec(
            dark = AccentColors(Color(0xFFFFBA84), Color(0xFF2C190D), Color(0xFFFFBA84), Color(0xFF3A2B1F), Color(0xFFF5F1E8)),
            light = AccentColors(Color(0xFF8A3D16), Color(0xFFFFFCF7), Color(0xFF8A3D16), Color(0xFFFFD6B5), Color(0xFF2C190D))
        )
    ),
    SAGE(
        "Sage",
        AccentSpec(
            dark = AccentColors(Color(0xFFB5D6BE), Color(0xFF13261C), Color(0xFFB5D6BE), Color(0xFF22362B), Color(0xFFF5F1E8)),
            light = AccentColors(Color(0xFF3E6B53), Color(0xFFFFFCF7), Color(0xFF2F5A44), Color(0xFFCFE3D5), Color(0xFF17251D))
        )
    ),
    AMBER(
        "Amber",
        AccentSpec(
            dark = AccentColors(Color(0xFFFFC857), Color(0xFF2B1D00), Color(0xFFFFC857), Color(0xFF3A3220), Color(0xFFF5F1E8)),
            light = AccentColors(Color(0xFF7A5300), Color(0xFFFFFCF7), Color(0xFF7A5300), Color(0xFFFFE3A3), Color(0xFF2B1D00))
        )
    )
}

internal data class Appearance(val theme: ThemeChoice = ThemeChoice.SYSTEM, val accent: AccentChoice = AccentChoice.AURA)

/** Semantic tokens. Screens read these instead of hard-coded colors. */
@Immutable
internal data class OLColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val divider: Color,
    val outline: Color,
    val accentFill: Color,
    val onAccentFill: Color,
    val accentText: Color,
    val accentSoft: Color,
    val onAccentSoft: Color,
    val focus: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val glassEdge: Color,
    val shadow: Color,
    val glow: Color
)

internal fun olPalette(dark: Boolean, accent: AccentChoice): OLColors {
    val a = if (dark) accent.spec.dark else accent.spec.light
    return if (dark) {
        OLColors(
            isDark = true,
            background = Color(0xFF101A15),
            surface = Color(0xFF19271F),
            surfaceRaised = Color(0xFF223329),
            textPrimary = Color(0xFFF5F1E8),
            textSecondary = Color(0xFFBBC8BF),
            divider = Color(0xFF2C3D33),
            outline = Color(0xFF6B8175),
            accentFill = a.fill,
            onAccentFill = a.onFill,
            accentText = a.text,
            accentSoft = a.soft,
            onAccentSoft = a.onSoft,
            focus = a.fill,
            success = Color(0xFF8FD3A6),
            warning = Color(0xFFFFC857),
            error = Color(0xFFFF9B8E),
            glassEdge = Color(0x1FFFFFFF),
            shadow = Color(0x80000000),
            glow = a.fill.copy(alpha = 0.35f)
        )
    } else {
        OLColors(
            isDark = false,
            background = Color(0xFFFFF8F1),
            surface = Color(0xFFFFFCF7),
            surfaceRaised = Color(0xFFEBF1E8),
            textPrimary = Color(0xFF17251D),
            textSecondary = Color(0xFF45574A),
            divider = Color(0xFFDDE5DB),
            outline = Color(0xFF7A8C80),
            accentFill = a.fill,
            onAccentFill = a.onFill,
            accentText = a.text,
            accentSoft = a.soft,
            onAccentSoft = a.onSoft,
            focus = a.fill,
            success = Color(0xFF1E6B3E),
            warning = Color(0xFF7A5300),
            error = Color(0xFFA3302A),
            glassEdge = Color(0xCCFFFFFF),
            shadow = Color(0x262C3B30),
            glow = a.fill.copy(alpha = 0.18f)
        )
    }
}

internal fun OLColors.toScheme(): ColorScheme =
    (if (isDark) darkColorScheme() else lightColorScheme()).copy(
        primary = accentFill,
        onPrimary = onAccentFill,
        primaryContainer = accentSoft,
        onPrimaryContainer = onAccentSoft,
        secondary = accentText,
        onSecondary = onAccentFill,
        secondaryContainer = surfaceRaised,
        onSecondaryContainer = textPrimary,
        tertiary = success,
        onTertiary = background,
        background = background,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = surfaceRaised,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = surface,
        surfaceContainerLow = surface,
        surfaceContainer = surfaceRaised,
        surfaceContainerHigh = surfaceRaised,
        surfaceContainerHighest = surfaceRaised,
        outline = outline,
        outlineVariant = divider,
        error = error,
        onError = background,
        errorContainer = surfaceRaised,
        onErrorContainer = error
    )

internal val LocalOLColors = staticCompositionLocalOf { olPalette(false, AccentChoice.AURA) }

@Composable
@ReadOnlyComposable
internal fun olColors(): OLColors = LocalOLColors.current

@Composable
internal fun animationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
}

/** Saves Appearance choices on this phone and exposes them as state. */
internal class AppearancePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val flow = MutableStateFlow(
        Appearance(
            theme = ThemeChoice.entries.firstOrNull { it.name == prefs.getString("theme", null) } ?: ThemeChoice.SYSTEM,
            accent = AccentChoice.entries.firstOrNull { it.name == prefs.getString("accent", null) } ?: AccentChoice.AURA
        )
    )
    val state: StateFlow<Appearance> = flow.asStateFlow()

    fun setTheme(theme: ThemeChoice) {
        prefs.edit().putString("theme", theme.name).apply()
        flow.value = flow.value.copy(theme = theme)
    }

    fun setAccent(accent: AccentChoice) {
        prefs.edit().putString("accent", accent.name).apply()
        flow.value = flow.value.copy(accent = accent)
    }
}

@Composable
internal fun OfflineLinkTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val systemDark = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val dark = when (appearance.theme) {
        ThemeChoice.SYSTEM -> systemDark
        ThemeChoice.LIGHT -> false
        ThemeChoice.DARK -> true
    }
    val palette = animatedPalette(olPalette(dark, appearance.accent), animationsEnabled())
    CompositionLocalProvider(LocalOLColors provides palette) {
        MaterialTheme(colorScheme = palette.toScheme(), content = content)
    }
}

// Colors cross-fade over a short time, so the screen tree and its state stay in place.
@Composable
private fun animatedPalette(target: OLColors, animate: Boolean): OLColors {
    val ms = if (animate) 220 else 0
    return OLColors(
        isDark = target.isDark,
        background = fade(target.background, ms),
        surface = fade(target.surface, ms),
        surfaceRaised = fade(target.surfaceRaised, ms),
        textPrimary = fade(target.textPrimary, ms),
        textSecondary = fade(target.textSecondary, ms),
        divider = fade(target.divider, ms),
        outline = fade(target.outline, ms),
        accentFill = fade(target.accentFill, ms),
        onAccentFill = fade(target.onAccentFill, ms),
        accentText = fade(target.accentText, ms),
        accentSoft = fade(target.accentSoft, ms),
        onAccentSoft = fade(target.onAccentSoft, ms),
        focus = fade(target.focus, ms),
        success = fade(target.success, ms),
        warning = fade(target.warning, ms),
        error = fade(target.error, ms),
        glassEdge = fade(target.glassEdge, ms),
        shadow = fade(target.shadow, ms),
        glow = fade(target.glow, ms)
    )
}

@Composable
private fun fade(value: Color, durationMillis: Int): Color =
    animateColorAsState(targetValue = value, animationSpec = tween(durationMillis = durationMillis), label = "theme").value
