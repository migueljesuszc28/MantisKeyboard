package com.example.mantiskeyboard.ui.component

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveGlassContentColorTest {

    @Test
    fun lightModeBlackTint_keepsWhiteTextAtHighOpacity_andSwitchesToTintAtLowOpacity() {
        val highOpacityConfig = GlassEffectConfig(globalEnabled = true, surfaceOpacity = 0.80f)
        val highResolved = resolveAdaptiveGlassContentColor(
            preferredContentColor = Color.White,
            tintColor = Color.Black,
            config = highOpacityConfig,
            behindColor = Color.White,
            isDarkAppearance = false,
            onSurfaceColor = Color(0xFF1C1B1F),
        )
        assertEquals(Color.White, highResolved)

        val lowOpacityConfig = GlassEffectConfig(globalEnabled = true, surfaceOpacity = 0.10f)
        val lowResolved = resolveAdaptiveGlassContentColor(
            preferredContentColor = Color.White,
            tintColor = Color.Black,
            config = lowOpacityConfig,
            behindColor = Color.White,
            isDarkAppearance = false,
            onSurfaceColor = Color(0xFF1C1B1F),
        )
        assertEquals(Color.Black, lowResolved)
    }

    @Test
    fun lightModeAccentBlue_keepsWhiteTextAtHighOpacity_andUsesBlueTintAtLowOpacity() {
        val bluePrimary = Color(0xFF1A73E8)
        val highResolved = resolveAdaptiveGlassContentColor(
            preferredContentColor = Color.White,
            tintColor = bluePrimary,
            config = GlassEffectConfig(globalEnabled = true, surfaceOpacity = 0.80f),
            behindColor = Color.White,
            isDarkAppearance = false,
            onSurfaceColor = Color(0xFF1C1B1F),
        )
        assertEquals(Color.White, highResolved)

        val lowResolved = resolveAdaptiveGlassContentColor(
            preferredContentColor = Color.White,
            tintColor = bluePrimary,
            config = GlassEffectConfig(globalEnabled = true, surfaceOpacity = 0.10f),
            behindColor = Color.White,
            isDarkAppearance = false,
            onSurfaceColor = Color(0xFF1C1B1F),
        )
        assertEquals(bluePrimary, lowResolved)
    }

    @Test
    fun lightModePastelTintWithLowTintContrast_fallsBackToOnSurfaceAtLowOpacity() {
        val brightMint = Color(0xFF80E5B0)
        val darkGreenOnPrimary = Color(0xFF003822)
        val onSurface = Color(0xFF1C1B1F)

        val lowResolved = resolveAdaptiveGlassContentColor(
            preferredContentColor = darkGreenOnPrimary,
            tintColor = brightMint,
            config = GlassEffectConfig(globalEnabled = true, surfaceOpacity = 0.10f),
            behindColor = Color.White,
            isDarkAppearance = false,
            onSurfaceColor = onSurface,
        )
        assertEquals(darkGreenOnPrimary, lowResolved)

        val pastelPrimaryLightText = resolveAdaptiveGlassContentColor(
            preferredContentColor = Color.White,
            tintColor = brightMint,
            config = GlassEffectConfig(globalEnabled = true, surfaceOpacity = 0.10f),
            behindColor = Color.White,
            isDarkAppearance = false,
            onSurfaceColor = onSurface,
        )
        assertEquals(onSurface, pastelPrimaryLightText)
    }

    @Test
    fun darkModeLightPurple_keepsDarkOnPrimaryAtHighOpacity_andSwitchesToLightPurpleAtLowOpacity() {
        val lightPurple = Color(0xFFD0BCFF)
        val darkOnPrimary = Color(0xFF381E72)
        val darkBg = Color(0xFF141218)

        val highResolved = resolveAdaptiveGlassContentColor(
            preferredContentColor = darkOnPrimary,
            tintColor = lightPurple,
            config = GlassEffectConfig(globalEnabled = true, surfaceOpacity = 0.80f),
            behindColor = darkBg,
            isDarkAppearance = true,
            onSurfaceColor = Color(0xFFE6E0E9),
        )
        assertEquals(darkOnPrimary, highResolved)

        val lowResolved = resolveAdaptiveGlassContentColor(
            preferredContentColor = darkOnPrimary,
            tintColor = lightPurple,
            config = GlassEffectConfig(globalEnabled = true, surfaceOpacity = 0.10f),
            behindColor = darkBg,
            isDarkAppearance = true,
            onSurfaceColor = Color(0xFFE6E0E9),
        )
        assertEquals(lightPurple, lowResolved)
    }

    @Test
    fun globalDisabled_alwaysPreservesPreferredContentColor() {
        val resolved = resolveAdaptiveGlassContentColor(
            preferredContentColor = Color.White,
            tintColor = Color.Black,
            config = GlassEffectConfig(globalEnabled = false, surfaceOpacity = 0.10f),
            behindColor = Color.White,
            isDarkAppearance = false,
            onSurfaceColor = Color(0xFF1C1B1F),
        )
        assertEquals(Color.White, resolved)
    }
}
