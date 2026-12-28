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

    @Test
    fun frostedStyle_usesRealBackdropWhenSupportedAndPreservesContrast() {
        assertEquals(false, shouldUseTranslucentGlassFallback(GlassStyle.FROSTED, renderEffectSupported = true))
        assertEquals(true, shouldUseTranslucentGlassFallback(GlassStyle.FROSTED, renderEffectSupported = false))
        assertEquals(true, shouldUseTranslucentGlassFallback(GlassStyle.TRANSPARENT, renderEffectSupported = true))

        val resolved = resolveAdaptiveGlassContentColor(
            preferredContentColor = Color.White,
            tintColor = Color(0xFFFAFAFA),
            config = GlassEffectConfig(
                globalEnabled = true,
                style = GlassStyle.FROSTED,
                surfaceOpacity = 0.25f,
            ),
            behindColor = Color.White,
            isDarkAppearance = false,
            onSurfaceColor = Color(0xFF1C1B1F),
        )
        assertEquals(Color(0xFF1C1B1F), resolved)
    }

    @Test
    fun glassTiltDeltaDegrees_isZeroAtNeutralAndSymmetricAcrossLeftRightAndClamped() {
        val neutral = computeGlassTiltDeltaDegrees(gx = 0f, gy = 7.0f, baselineX = 0f, baselineY = 7.0f, isLandscape = false)
        assertEquals(0f, neutral, 0.01f)

        val flatOnDeskNeutral = computeGlassTiltDeltaDegrees(gx = 0f, gy = 0f, baselineX = 0f, baselineY = 0f, isLandscape = false)
        assertEquals(0f, flatOnDeskNeutral, 0.01f)

        val tiltLeft = computeGlassTiltDeltaDegrees(gx = 3.0f, gy = 7.0f, baselineX = 0f, baselineY = 7.0f, isLandscape = false)
        val tiltRight = computeGlassTiltDeltaDegrees(gx = -3.0f, gy = 7.0f, baselineX = 0f, baselineY = 7.0f, isLandscape = false)
        assertEquals(-tiltRight, tiltLeft, 0.01f)

        val extremePositive = computeGlassTiltDeltaDegrees(gx = 20f, gy = 20f, isLandscape = false)
        val extremeNegative = computeGlassTiltDeltaDegrees(gx = -20f, gy = -20f, isLandscape = false)
        assertEquals(135f, extremePositive, 0.01f)
        assertEquals(-135f, extremeNegative, 0.01f)

        val landscapeNeutral = computeGlassTiltDeltaDegrees(gx = 7.0f, gy = 0f, baselineX = 0f, baselineY = 7.0f, isLandscape = true)
        assertEquals(0f, landscapeNeutral, 0.01f)
    }
}
