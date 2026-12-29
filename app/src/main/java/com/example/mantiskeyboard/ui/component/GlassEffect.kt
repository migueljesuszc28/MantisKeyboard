package com.example.mantiskeyboard.ui.component

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.BlurMaskFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RuntimeShader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorMatrixColorFilter
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.core.graphics.withClip
import androidx.core.graphics.withSave
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.isRenderEffectSupported
import com.kyant.backdrop.shadow.InnerShadow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * User-configurable parameters of the liquid glass effect, sourced from DataStore
 * preferences and distributed through [LocalGlassEffectConfig].
 */
@Stable
data class GlassEffectConfig(
    val globalEnabled: Boolean = true,
    val vibrancy: Float = 1.4f,
    /** Blur in dp applied to glass pills. */
    val blurRadius: Float = 3f,
    /** 0..1, mapped to 0..[LENS_MAX_DP] dp of lens refraction height. 0.38 = 38%. */
    val lensHeight: Float = 0.38f,
    /** 0..1, mapped to 0..[LENS_MAX_DP] dp of lens refraction amount. 0.55 = 55%. */
    val lensAmount: Float = 0.55f,
    val chromaticAberration: Boolean = false,
    val depthEffect: Boolean = false,
    /** When true, glass bevels & edge highlights react smoothly to device tilt (gyroscope/gravity). */
    val gyroscopeHighlightEnabled: Boolean = true,
    /** When true (and [gyroscopeHighlightEnabled] is true), adds a direct gliding light reflection across the glass face. */
    val gyroscopeSurfaceSheenEnabled: Boolean = false,
    /** [Color.Unspecified] means adaptive: dark grey on dark. */
    val surfaceTintColor: Color = Color.Unspecified,
    /** Specular rim ("pluck") colour. [Color.Unspecified] keeps the default white. */
    val highlightColor: Color = Color.Unspecified,
    /** Specular rim opacity, 0..1. */
    val highlightOpacity: Float = EdgeHighlightAlpha,
    /** Which rendering style every glass surface uses. */
    val style: GlassStyle = GlassStyle.LIQUID,
    val surfaceOpacity: Float = 0.80f,
    val textColor: Color = Color.White,
)

/**
 * How a glass surface is rendered.
 */
enum class GlassStyle {
    /** Blur + saturation + lens refraction + specular rim. The default. */
    LIQUID,

    /** 3D frosted glass with creamy blur diffusion, pronounced bevel rim, inner depth shadow & elevation. */
    FROSTED,

    /** Translucent tinted fill at the configured opacity. */
    TRANSPARENT,
}

/**
 * True when [Modifier.liquidGlass] should take its cheap translucent-tint path.
 */
fun shouldUseTranslucentGlassFallback(style: GlassStyle, renderEffectSupported: Boolean): Boolean =
    style == GlassStyle.TRANSPARENT || !renderEffectSupported

/**
 * Maximum lens refraction in dp when the 0..1 preference sliders are at 1.
 */
internal const val LENS_MAX_DP = 48f

/**
 * Lowest resolution fraction glass surfaces are rendered at (heavy blur hides it).
 */
internal const val MIN_GLASS_RESOLUTION_SCALE = 0.30f

/** Blur radius (dp) at or above which the minimum resolution scale is safe to use. */
internal const val FULL_QUALITY_BLUR_DP = 16f

/** Blur radius (dp) below which native RenderEffect blur is cheaper than allocating a scaled GraphicsLayer. */
internal const val SCALED_LAYER_MIN_BLUR_DP = 8.0f

/**
 * Resolution fraction at which a glass surface records and processes its backdrop.
 */
fun glassResolutionScale(blurRadiusDp: Float): Float {
    if (blurRadiusDp <= SCALED_LAYER_MIN_BLUR_DP) return 1f
    val span = (FULL_QUALITY_BLUR_DP - SCALED_LAYER_MIN_BLUR_DP).coerceAtLeast(0.001f)
    val t = ((blurRadiusDp - SCALED_LAYER_MIN_BLUR_DP) / span).coerceIn(0f, 1f)
    return 1f - t * (1f - MIN_GLASS_RESOLUTION_SCALE)
}

/**
 * The backdrop blur pipeline requires [android.graphics.RenderEffect] on a
 * [android.graphics.RenderNode], which is available from Android 12 (API 31).
 */
fun isGlassSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

/**
 * Devices Android flags as low-RAM ([ActivityManager.isLowRamDevice]) skip glass
 * in favor of flat fallback.
 */
@Composable
fun isLowRamDevice(): Boolean {
    val context = LocalContext.current
    return remember {
        context.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: false
    }
}

/** Combines the API-level check with the low-RAM device check; use this to gate glass. */
@Composable
fun isGlassAllowed(): Boolean = isGlassSupported() && !isLowRamDevice()

/**
 * Returns true only when glass surfaces will actually sample a recorded backdrop layer
 * (i.e. global glass is enabled, device supports RenderEffect and isn't low-RAM, and style != TRANSPARENT).
 */
@Composable
fun canRecordGlassBackdrop(config: GlassEffectConfig = LocalGlassEffectConfig.current): Boolean =
    config.globalEnabled && isGlassAllowed() && !shouldUseTranslucentGlassFallback(config.style, isRenderEffectSupported())

/**
 * Optional override for glass appearance polarity (e.g. KeyboardScreen providing active KeyboardTheme
 * polarity instead of the Settings app/system MaterialTheme surface).
 */
val LocalGlassDarkAppearance = androidx.compose.runtime.compositionLocalOf<Boolean?> { null }

/**
 * Returns true if the current theme appears dark based on active glass appearance or surface luminance.
 */
@Composable
fun glassUsesDarkAppearance(): Boolean =
    LocalGlassDarkAppearance.current ?: (MaterialTheme.colorScheme.surface.luminance() <= 0.5f)

/**
 * Resolves configured or adaptive text color for glass chrome.
 */
@Composable
fun GlassEffectConfig.resolvedTextColor(
    activeTint: Color = Color.Unspecified,
): Color {
    if (textColor.isSpecified) return textColor
    val isDark = glassUsesDarkAppearance()
    val effectiveColor = if (activeTint.isSpecified) activeTint else if (isDark) Color(0xFF1E1E22) else Color(0xFFFAFAFA)
    return if (effectiveColor.luminance() > 0.5f) Color(0xFF1A1A1A) else Color.White
}

/**
 * Maps the user-facing vibrancy preference (0..2, default 1) to a saturation multiplier.
 */
fun glassSaturation(vibrancy: Float): Float = 1f + 0.5f * vibrancy.coerceIn(0f, 2f)

/**
 * A content colour guaranteed to read against the glass it sits on.
 */
fun glassContentColorFor(behind: Color, tint: Color, opacity: Float): Color {
    val effective = if (tint.isSpecified) {
        lerp(behind, tint, opacity.coerceIn(0f, 1f))
    } else {
        behind
    }
    return if (effective.luminance() > 0.5f) Color(0xFF1A1A1A) else Color.White
}

private const val EdgeHighlightAlpha = 0.55f

private const val LiquidBaseHighlightAngle = 45f
private const val FrostedBaseHighlightAngle = 75f

/** Length of the light-to-dark glass crossfade in ms. */
private const val GlassThemeFadeMillis = 280

private val IosLiquidRimWidth = 0.85.dp
private val IosFrostedRimWidth = 0.75.dp
private val IosLiquidShadowBlur = 4.dp
private val IosLiquidShadowOffsetY = 1.5.dp
private val IosFrostedShadowBlur = 6.dp
private val IosFrostedShadowOffsetY = 2.2.dp
private val IosFrostedContactShadowBlur = 2.dp
private val IosFrostedContactShadowOffsetY = 0.8.dp
private val FrostedBevelStrokeWidth = 0.85.dp
private val FrostedInnerBevelInset = 1.35.dp
private const val FrostedMinBlurDp = 9.0f
private const val FrostedBlurMultiplier = 1.75f
internal const val FrostedBaseAlphaDark = 0.24f
internal const val FrostedBaseAlphaLight = 0.30f
private val FrostedMaxEdgeLensHeightDp = 5.dp
private val FrostedMaxEdgeLensAmountDp = 6.dp
private const val GyroUpdateMinIntervalMs = 20L
private const val GyroDeadbandDegrees = 0.45f
private const val GyroMaxTiltDeltaDegrees = 135f
private val ReactiveSweepPositions = floatArrayOf(
    0.00f, 0.08f, 0.16f, 0.25f, 0.34f, 0.42f, 0.50f, 0.58f, 0.66f, 0.75f, 0.84f, 0.92f, 1.00f
)
private val LightModeRefractiveInk = Color(0xFF1A2230)
private val DarkModeRefractiveShade = Color(0xFF0A0D14)

/**
 * Process-wide 64×64 tileable micro-frost sandblasted noise texture (bipolar white/slate speckles).
 * Generated once deterministically (~16 KB total) and shared across all frosted surfaces as a
 * repeating [android.graphics.BitmapShader] with zero per-frame allocations.
 */
private object FrostedGrainCache {
    private const val TILE_SIZE = 64

    @Volatile
    private var cachedShader: android.graphics.BitmapShader? = null

    fun getShader(): android.graphics.BitmapShader? {
        cachedShader?.let { return it }
        return synchronized(this) {
            cachedShader?.let { return@synchronized it }
            runCatching {
                val pixels = IntArray(TILE_SIZE * TILE_SIZE)
                var state = 0x5A17C3E9
                for (idx in pixels.indices) {
                    state = state xor (state shl 13)
                    state = state xor (state ushr 17)
                    state = state xor (state shl 5)
                    val v = state and 0xFF
                    pixels[idx] = when {
                        v >= 136 -> {
                            val a = 48 + ((v - 136) * 160) / 119
                            (a shl 24) or 0x00FFFFFF
                        }
                        v < 88 -> {
                            val a = 32 + ((87 - v) * 116) / 87
                            (a shl 24) or 0x001A2230
                        }
                        else -> 0
                    }
                }
                val bitmap = android.graphics.Bitmap.createBitmap(
                    pixels,
                    TILE_SIZE,
                    TILE_SIZE,
                    android.graphics.Bitmap.Config.ARGB_8888,
                )
                android.graphics.BitmapShader(
                    bitmap,
                    android.graphics.Shader.TileMode.REPEAT,
                    android.graphics.Shader.TileMode.REPEAT,
                ).also { cachedShader = it }
            }.getOrNull()
        }
    }
}

/**
 * AGSL shader (API 33+) that computes the exact outward contour normal of a rounded rectangle
 * (`gradSdRoundedRect`) so specular glass rims stay razor-even across wide pills and circles
 * without SweepGradient stretching. Outputs premultiplied RGBA.
 */
private const val IosGlassRimShaderString = """
uniform float2 size;
uniform float4 cornerRadii;
uniform float angle;
uniform float falloff;
uniform float ambientAlpha;
uniform float peakAlpha;
uniform float shadowAlpha;
uniform float3 highlightRgb;
uniform float3 shadowRgb;

half2 roundedRectNormal(float2 coord) {
    half2 halfSize = half2(size) * 0.5;
    half2 p = half2(coord) - halfSize;
    half r = (p.x >= 0.0)
        ? ((p.y < 0.0) ? half(cornerRadii.y) : half(cornerRadii.z))
        : ((p.y < 0.0) ? half(cornerRadii.x) : half(cornerRadii.w));
    r = clamp(r, 0.0, min(halfSize.x, halfSize.y));
    half2 q = abs(p) - (halfSize - half2(r));
    half2 nQuad = (max(q.x, q.y) > 0.0)
        ? normalize(max(q, half2(0.0)) + half2(1e-5))
        : ((q.x > q.y) ? half2(1.0, 0.0) : half2(0.0, 1.0));
    half2 s = half2(p.x >= 0.0 ? 1.0 : -1.0, p.y >= 0.0 ? 1.0 : -1.0);
    return nQuad * s;
}

half4 main(float2 coord) {
    half2 normal = roundedRectNormal(coord);
    half2 lightDir = half2(-cos(angle), -sin(angle));
    half d = dot(normal, lightDir);

    half posSpec = pow(max(d, 0.0), half(falloff));
    half negSpec = pow(max(-d, 0.0), half(falloff));
    half perp = 1.0 - abs(d);

    half baseAmbient = (shadowAlpha > 0.0)
        ? half(ambientAlpha) * (1.0 - 0.55 * perp)
        : half(ambientAlpha);
    half hiAlpha = clamp(baseAmbient + half(peakAlpha) * (posSpec + 0.78 * negSpec), 0.0, 1.0);

    if (shadowAlpha <= 0.0) {
        return half4(half3(highlightRgb) * hiAlpha, hiAlpha);
    }

    half shAlpha = clamp(half(shadowAlpha) * (perp * perp), 0.0, 1.0);
    half outA = hiAlpha + shAlpha * (1.0 - hiAlpha);
    half3 outRgb = half3(highlightRgb) * hiAlpha + half3(shadowRgb) * shAlpha * (1.0 - hiAlpha);
    return half4(outRgb, outA);
}
"""

/**
 * Ping-pong holder for two pre-allocated [RuntimeShader] instances (API 33+).
 * Alternating shader references on each draw prevents Android HWUI from serving stale
 * cached uniform values when the tilt angle changes frame-to-frame, with zero allocations.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class IosGlassRimShaderHolder {
    private val shaders = arrayOf(
        RuntimeShader(IosGlassRimShaderString),
        RuntimeShader(IosGlassRimShaderString),
    )
    private var slot = 0

    fun acquireConfigured(
        width: Float,
        height: Float,
        topLeft: Float,
        topRight: Float,
        bottomRight: Float,
        bottomLeft: Float,
        angleRad: Float,
        falloff: Float,
        ambientAlpha: Float,
        peakAlpha: Float,
        shadowAlpha: Float,
        highlightColor: Color,
        shadowColor: Color,
    ): RuntimeShader {
        slot = slot xor 1
        val shader = shaders[slot]
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("cornerRadii", topLeft, topRight, bottomRight, bottomLeft)
        shader.setFloatUniform("angle", angleRad)
        shader.setFloatUniform("falloff", falloff)
        shader.setFloatUniform("ambientAlpha", ambientAlpha)
        shader.setFloatUniform("peakAlpha", peakAlpha)
        shader.setFloatUniform("shadowAlpha", shadowAlpha)
        shader.setFloatUniform("highlightRgb", highlightColor.red, highlightColor.green, highlightColor.blue)
        shader.setFloatUniform("shadowRgb", shadowColor.red, shadowColor.green, shadowColor.blue)
        return shader
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun applyRimBlendModeApi29(paint: android.graphics.Paint, additive: Boolean) {
    paint.blendMode = if (additive) android.graphics.BlendMode.PLUS else android.graphics.BlendMode.SRC_OVER
}

private val AdditivePorterDuffXfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)

private fun applyRimBlendMode(paint: android.graphics.Paint, additive: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        applyRimBlendModeApi29(paint, additive)
    } else {
        paint.xfermode = if (additive) AdditivePorterDuffXfermode else null
    }
}

val LocalGlassEffectConfig = staticCompositionLocalOf { GlassEffectConfig() }

/** The backdrop content (app UI) that glass surfaces sample from. */
val LocalAppBackdrop = staticCompositionLocalOf<Backdrop> { emptyBackdrop() }

private val StaticGlassTiltDeltaState: State<Float> = mutableFloatStateOf(0f)

/**
 * Shared reactive tilt offset (in degrees, centered at 0°) for glass edge highlights & 3D bevels.
 * Must be read only inside draw lambdas so tilt changes cause ZERO recompositions and ZERO
 * backdrop blur/lens re-recordings.
 */
val LocalGlassTiltDeltaState = staticCompositionLocalOf<State<Float>> { StaticGlassTiltDeltaState }

/**
 * Pure tilt-to-angle mapping for reactive glass edge highlights.
 * Auto-calibrates pitch around [baselineY] and softly anchors roll around [baselineX],
 * returning a responsive signed angle sweep within [-GyroMaxTiltDeltaDegrees, +GyroMaxTiltDeltaDegrees].
 */
internal fun computeGlassTiltDeltaDegrees(
    gx: Float,
    gy: Float,
    baselineX: Float = 0f,
    baselineY: Float = 7.0f,
    isLandscape: Boolean = false,
): Float {
    val lateral = if (isLandscape) -gy else gx
    val vertical = if (isLandscape) gx else gy
    val relLateral = lateral - baselineX * 0.5f
    val relVertical = vertical - baselineY
    val rollNorm = (relLateral / 5.0f).coerceIn(-1.25f, 1.25f)
    val pitchNorm = (relVertical / 4.0f).coerceIn(-1f, 1f)
    return (rollNorm * 95f + pitchNorm * 35f).coerceIn(-GyroMaxTiltDeltaDegrees, GyroMaxTiltDeltaDegrees)
}

/**
 * Registers a single low-power gravity/accelerometer listener tied to the current [Lifecycle]
 * (active only while resumed and not in Battery Saver) and exposes a smoothed tilt offset [State].
 *
 * Auto-calibrates to the user's current holding posture on resume, responds immediately to wrist
 * tilt (~50 Hz), and uses a fine deadband so stationary devices incur 0 redraws.
 */
@Composable
fun rememberGlassTiltDeltaState(enabled: Boolean): State<Float> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val tiltState = remember { mutableFloatStateOf(0f) }

    DisposableEffect(context, lifecycleOwner, enabled, isLandscape) {
        if (!enabled) {
            if (tiltState.floatValue != 0f) tiltState.floatValue = 0f
            return@DisposableEffect onDispose {}
        }

        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val sensor = gravitySensor ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        if (sensorManager == null || sensor == null) {
            if (tiltState.floatValue != 0f) tiltState.floatValue = 0f
            return@DisposableEffect onDispose {}
        }

        val smoothingAlpha = if (gravitySensor != null) 0.34f else 0.22f
        val baselineAdaptAlpha = 0.0025f
        var isRegistered = false
        var hasBaseline = false
        var baselineX = 0f
        var baselineY = 7.0f
        var filteredDelta = 0f
        var lastCommittedDelta = tiltState.floatValue
        var lastCommitUptimeMs = 0L

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val values = event.values
                if (values.size < 2) return
                val gx = values[0]
                val gy = values[1]
                val lateral = if (isLandscape) -gy else gx
                val vertical = if (isLandscape) gx else gy

                if (!hasBaseline) {
                    hasBaseline = true
                    baselineX = lateral
                    baselineY = vertical
                    filteredDelta = 0f
                    return
                }

                // Auto-adaptación muy lenta a cambios prolongados de postura (p. ej. recostarse o apoyar el teléfono)
                baselineX += baselineAdaptAlpha * (lateral - baselineX)
                baselineY += baselineAdaptAlpha * (vertical - baselineY)

                val rawTarget = computeGlassTiltDeltaDegrees(
                    gx = gx,
                    gy = gy,
                    baselineX = baselineX,
                    baselineY = baselineY,
                    isLandscape = isLandscape,
                )
                filteredDelta += smoothingAlpha * (rawTarget - filteredDelta)

                val now = SystemClock.uptimeMillis()
                if (now - lastCommitUptimeMs < GyroUpdateMinIntervalMs) return
                if (abs(filteredDelta - lastCommittedDelta) < GyroDeadbandDegrees) return

                lastCommitUptimeMs = now
                lastCommittedDelta = filteredDelta
                tiltState.floatValue = filteredDelta
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        fun registerIfAllowed() {
            if (isRegistered) return
            if (powerManager?.isPowerSaveMode == true) {
                if (tiltState.floatValue != 0f) tiltState.floatValue = 0f
                return
            }
            hasBaseline = false
            isRegistered = sensorManager.registerListener(
                listener,
                sensor,
                SensorManager.SENSOR_DELAY_UI,
            )
        }

        fun unregisterIfNeeded() {
            if (!isRegistered) return
            sensorManager.unregisterListener(listener)
            isRegistered = false
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> registerIfAllowed()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> unregisterIfNeeded()
                else -> Unit
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            registerIfAllowed()
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregisterIfNeeded()
        }
    }

    return tiltState
}

/**
 * Draws a tight, contour-exact ambient outer shadow strictly outside [shape] using
 * `Canvas.clipOutPath` (API 26+) + analytic `drawRoundRect` blur on GPU, avoiding offscreen
 * `GraphicsLayer` allocations and preventing square container clipping on circular buttons.
 */
@Composable
private fun Modifier.iosGlassDropShadow(
    shape: Shape,
    isFrosted: Boolean,
    isLightSurface: Boolean,
): Modifier {
    val shadowPath = remember { Path() }
    val shadowOutlineCache = remember {
        object {
            var width: Float = -1f
            var height: Float = -1f
            var layoutDir: LayoutDirection? = null
            var shapeRef: Shape? = null
            var outline: Outline? = null
        }
    }
    val shadowPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
    }
    val density = LocalDensity.current
    val blurPx = with(density) { (if (isFrosted) IosFrostedShadowBlur else IosLiquidShadowBlur).toPx() }
    val offsetYPx = with(density) { (if (isFrosted) IosFrostedShadowOffsetY else IosLiquidShadowOffsetY).toPx() }
    val contactBlurPx = with(density) { IosFrostedContactShadowBlur.toPx() }
    val contactOffsetYPx = with(density) { IosFrostedContactShadowOffsetY.toPx() }
    val blurMask = remember(blurPx) {
        if (blurPx > 0.5f) BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL) else null
    }
    val contactBlurMask = remember(isFrosted, contactBlurPx) {
        if (isFrosted && contactBlurPx > 0.5f) BlurMaskFilter(contactBlurPx, BlurMaskFilter.Blur.NORMAL) else null
    }
    val shadowBaseColor = if (isFrosted && isLightSurface) LightModeRefractiveInk else Color.Black
    val shadowAlpha = if (isFrosted) {
        if (isLightSurface) 0.14f else 0.28f
    } else {
        if (isLightSurface) 0.11f else 0.22f
    }
    val shadowArgb = remember(shadowBaseColor, shadowAlpha) {
        shadowBaseColor.copy(alpha = shadowAlpha).toArgb()
    }
    val contactShadowArgb = remember(shadowBaseColor, shadowAlpha, isFrosted) {
        if (isFrosted) shadowBaseColor.copy(alpha = shadowAlpha * 0.55f).toArgb() else 0
    }

    return this.drawWithContent {
        if (size.width > 1f && size.height > 1f) {
            val outline = if (
                shadowOutlineCache.outline != null &&
                shadowOutlineCache.width == size.width &&
                shadowOutlineCache.height == size.height &&
                shadowOutlineCache.layoutDir == layoutDirection &&
                shadowOutlineCache.shapeRef === shape
            ) {
                shadowOutlineCache.outline!!
            } else {
                val created = shape.createOutline(size, layoutDirection, this)
                shadowOutlineCache.width = size.width
                shadowOutlineCache.height = size.height
                shadowOutlineCache.layoutDir = layoutDirection
                shadowOutlineCache.shapeRef = shape
                shadowOutlineCache.outline = created
                shadowPath.rewind()
                shadowPath.addOutline(created)
                created
            }
            val androidPath = shadowPath.asAndroidPath()
            val uniformRoundRect = (outline as? Outline.Rounded)?.roundRect?.takeIf { rr ->
                val rx = rr.topLeftCornerRadius.x
                val ry = rr.topLeftCornerRadius.y
                rx == rr.topRightCornerRadius.x &&
                    rx == rr.bottomRightCornerRadius.x &&
                    rx == rr.bottomLeftCornerRadius.x &&
                    ry == rr.topRightCornerRadius.y &&
                    ry == rr.bottomRightCornerRadius.y &&
                    ry == rr.bottomLeftCornerRadius.y
            }

            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.withSave {
                    clipOutPath(androidPath)

                    // 1) Ambient elevation shadow
                    shadowPaint.color = shadowArgb
                    shadowPaint.maskFilter = blurMask
                    withSave {
                        translate(0f, offsetYPx)
                        if (uniformRoundRect != null) {
                            drawRoundRect(
                                uniformRoundRect.left,
                                uniformRoundRect.top,
                                uniformRoundRect.right,
                                uniformRoundRect.bottom,
                                uniformRoundRect.topLeftCornerRadius.x,
                                uniformRoundRect.topLeftCornerRadius.y,
                                shadowPaint,
                            )
                        } else {
                            drawPath(androidPath, shadowPaint)
                        }
                    }

                    // 2) Tight contact shadow for 3D Frosted grounding
                    if (isFrosted && contactShadowArgb != 0) {
                        shadowPaint.color = contactShadowArgb
                        shadowPaint.maskFilter = contactBlurMask
                        withSave {
                            translate(0f, contactOffsetYPx)
                            if (uniformRoundRect != null) {
                                drawRoundRect(
                                    uniformRoundRect.left,
                                    uniformRoundRect.top,
                                    uniformRoundRect.right,
                                    uniformRoundRect.bottom,
                                    uniformRoundRect.topLeftCornerRadius.x,
                                    uniformRoundRect.topLeftCornerRadius.y,
                                    shadowPaint,
                                )
                            } else {
                                drawPath(androidPath, shadowPaint)
                            }
                        }
                    }
                }
            }
        }
        drawContent()
    }
}

/**
 * Renders the 3D frosted surface lighting & physically inset chamfered inner bevel for
 * [GlassStyle.FROSTED], strictly in the GPU draw phase AFTER [drawBackdrop] (so 50 Hz
 * gyroscope updates never re-compose or re-record the backdrop blur):
 * - Pre-content: subtle tilt-reactive 3D surface volume gradient behind labels/icons.
 * - Post-content: concentric inset chamfered lip (`~1.35dp` inward from the outer AGSL rim)
 *   so outer specular edge and inner glass thickness never collide.
 */
@Composable
private fun Modifier.frosted3DBevelRim(
    shape: Shape,
    isLightSurface: Boolean,
    intensity: Float,
    tiltDeltaState: State<Float>,
    reactive: Boolean,
    reactiveSurface: Boolean,
): Modifier {
    val outerPath = remember { Path() }
    val innerBevelPath = remember { Path() }
    val shaderMatrix = remember { android.graphics.Matrix() }
    val volumePaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
    }
    val bevelPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
    }
    val density = LocalDensity.current
    val strokeWidthPx = with(density) { FrostedBevelStrokeWidth.toPx() }
    val insetPx = with(density) { FrostedInnerBevelInset.toPx() }

    val volumeShader = remember(isLightSurface) {
        if (isLightSurface) {
            android.graphics.LinearGradient(
                0f, -1f, 0f, 1f,
                intArrayOf(
                    Color.White.copy(alpha = 0.28f).toArgb(),
                    Color.White.copy(alpha = 0.09f).toArgb(),
                    0,
                    LightModeRefractiveInk.copy(alpha = 0.035f).toArgb(),
                    LightModeRefractiveInk.copy(alpha = 0.075f).toArgb(),
                ),
                floatArrayOf(0.00f, 0.26f, 0.58f, 0.85f, 1.00f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        } else {
            android.graphics.LinearGradient(
                0f, -1f, 0f, 1f,
                intArrayOf(
                    Color.White.copy(alpha = 0.16f).toArgb(),
                    Color.White.copy(alpha = 0.045f).toArgb(),
                    0,
                    DarkModeRefractiveShade.copy(alpha = 0.08f).toArgb(),
                    DarkModeRefractiveShade.copy(alpha = 0.17f).toArgb(),
                ),
                floatArrayOf(0.00f, 0.24f, 0.60f, 0.86f, 1.00f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
    }

    val topAlpha = ((if (isLightSurface) 0.34f else 0.24f) * intensity).coerceIn(0f, 0.46f)
    val midAlpha = ((if (isLightSurface) 0.09f else 0.06f) * intensity).coerceIn(0f, 0.18f)
    val bottomAlpha = ((if (isLightSurface) 0.16f else 0.20f) * intensity).coerceIn(0f, 0.30f)
    val bevelShadowColor = if (isLightSurface) LightModeRefractiveInk else DarkModeRefractiveShade
    val bevelShader = remember(topAlpha, midAlpha, bottomAlpha, isLightSurface) {
        android.graphics.LinearGradient(
            0f, -1f, 0f, 1f,
            intArrayOf(
                Color.White.copy(alpha = topAlpha).toArgb(),
                Color.White.copy(alpha = midAlpha).toArgb(),
                bevelShadowColor.copy(alpha = bottomAlpha * 0.34f).toArgb(),
                bevelShadowColor.copy(alpha = bottomAlpha).toArgb(),
            ),
            floatArrayOf(0.0f, 0.26f, 0.64f, 1.0f),
            android.graphics.Shader.TileMode.CLAMP,
        )
    }
    val outlineCache = remember {
        object {
            var width: Float = -1f
            var height: Float = -1f
            var layoutDir: LayoutDirection? = null
            var shapeRef: Shape? = null
            var hasInsetBevel: Boolean = false
            var valid: Boolean = false
        }
    }

    return this.drawWithContent {
        if (size.height <= 1f || size.width <= 1f) {
            drawContent()
            return@drawWithContent
        }
        if (
            !outlineCache.valid ||
            outlineCache.width != size.width ||
            outlineCache.height != size.height ||
            outlineCache.layoutDir != layoutDirection ||
            outlineCache.shapeRef !== shape
        ) {
            val outline = shape.createOutline(size, layoutDirection, this)
            outerPath.rewind()
            outerPath.addOutline(outline)
            innerBevelPath.rewind()
            var builtInset = false
            if (size.width > insetPx * 4f && size.height > insetPx * 4f) {
                when (outline) {
                    is Outline.Rounded -> {
                        val rr = outline.roundRect
                        val l = rr.left + insetPx
                        val t = rr.top + insetPx
                        val r = rr.right - insetPx
                        val b = rr.bottom - insetPx
                        if (r > l && b > t) {
                            innerBevelPath.addRoundRect(
                                RoundRect(
                                    left = l,
                                    top = t,
                                    right = r,
                                    bottom = b,
                                    topLeftCornerRadius = CornerRadius(
                                        (rr.topLeftCornerRadius.x - insetPx).coerceAtLeast(0f),
                                        (rr.topLeftCornerRadius.y - insetPx).coerceAtLeast(0f),
                                    ),
                                    topRightCornerRadius = CornerRadius(
                                        (rr.topRightCornerRadius.x - insetPx).coerceAtLeast(0f),
                                        (rr.topRightCornerRadius.y - insetPx).coerceAtLeast(0f),
                                    ),
                                    bottomRightCornerRadius = CornerRadius(
                                        (rr.bottomRightCornerRadius.x - insetPx).coerceAtLeast(0f),
                                        (rr.bottomRightCornerRadius.y - insetPx).coerceAtLeast(0f),
                                    ),
                                    bottomLeftCornerRadius = CornerRadius(
                                        (rr.bottomLeftCornerRadius.x - insetPx).coerceAtLeast(0f),
                                        (rr.bottomLeftCornerRadius.y - insetPx).coerceAtLeast(0f),
                                    ),
                                )
                            )
                            builtInset = true
                        }
                    }
                    is Outline.Rectangle -> {
                        val rc = outline.rect
                        val l = rc.left + insetPx
                        val t = rc.top + insetPx
                        val r = rc.right - insetPx
                        val b = rc.bottom - insetPx
                        if (r > l && b > t) {
                            innerBevelPath.addRect(Rect(l, t, r, b))
                            builtInset = true
                        }
                    }
                    is Outline.Generic -> {
                        innerBevelPath.addOutline(outline)
                        builtInset = true
                    }
                }
            }
            outlineCache.width = size.width
            outlineCache.height = size.height
            outlineCache.layoutDir = layoutDirection
            outlineCache.shapeRef = shape
            outlineCache.hasInsetBevel = builtInset
            outlineCache.valid = true
        }

        val tiltDeg = if (reactive) tiltDeltaState.value * 0.65f else 0f
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val halfDiag = maxOf(size.height, size.width * 0.45f) * 0.5f
        val androidOuterPath = outerPath.asAndroidPath()

        // 1) 3D frosted surface volume (drawn BEHIND labels/icons).
        //    Solo rota con el giroscopio si el usuario activó la luz directa en superficie;
        //    de lo contrario mantiene un relieve vertical estático y solo giran los biseles.
        shaderMatrix.reset()
        if (reactiveSurface && tiltDeg != 0f) {
            shaderMatrix.postScale(halfDiag, halfDiag)
            shaderMatrix.postRotate(-tiltDeg)
            shaderMatrix.postTranslate(cx, cy)
        } else {
            shaderMatrix.postScale(1f, cy)
            shaderMatrix.postTranslate(cx, cy)
        }
        volumeShader.setLocalMatrix(shaderMatrix)
        volumePaint.shader = volumeShader
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.withClip(androidOuterPath) {
                drawRect(0f, 0f, size.width, size.height, volumePaint)
            }
        }

        drawContent()

        // 2) Physically inset chamfered inner bevel (drawn cleanly inside the outer AGSL rim)
        if (intensity > 0f && outlineCache.hasInsetBevel) {
            shaderMatrix.reset()
            shaderMatrix.postScale(halfDiag, halfDiag)
            if (tiltDeg != 0f) shaderMatrix.postRotate(-tiltDeg)
            shaderMatrix.postTranslate(cx, cy)
            bevelShader.setLocalMatrix(shaderMatrix)
            bevelPaint.strokeWidth = strokeWidthPx
            bevelPaint.shader = bevelShader
            val androidInnerPath = innerBevelPath.asAndroidPath()
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.withClip(androidOuterPath) {
                    drawPath(androidInnerPath, bevelPaint)
                }
            }
        }
    }
}

/**
 * Unified iOS 26 specular rim & optional direct surface sheen rendered strictly in the GPU
 * draw phase AFTER [drawBackdrop] (so tilt updates never trigger recomposition or backdrop
 * blur/lens re-recordings, and no redundant offscreen Highlight GraphicsLayer is allocated):
 *
 * - API 33+: Uses a ping-pong AGSL [RuntimeShader] driven by the true rounded-rectangle outward
 *   normal (`gradSdRoundedRect`), keeping specular glints razor-even on wide pills and circles.
 * - API 31–32 (or shader fallback): Uses a rotated [android.graphics.SweepGradient] clipped to
 *   the contour.
 * - Dark surfaces use additive blending (`BlendMode.PLUS`) for luminous glass speculars; light
 *   surfaces use `SRC_OVER` pairing crisp white peaks with subtle perpendicular cool-slate edges.
 */
@Composable
private fun Modifier.iosGlassRimAndSheen(
    shape: Shape,
    isFrosted: Boolean,
    isLightSurface: Boolean,
    rimColorState: State<Color>,
    rimIntensity: Float,
    tiltDeltaState: State<Float>,
    reactive: Boolean,
    surfaceSheenEnabled: Boolean,
): Modifier {
    val clipPath = remember { Path() }
    val shaderMatrix = remember { android.graphics.Matrix() }
    val outlineCache = remember {
        object {
            var width: Float = -1f
            var height: Float = -1f
            var layoutDir: LayoutDirection? = null
            var shapeRef: Shape? = null
            var outline: Outline? = null
            var sweepShader: android.graphics.SweepGradient? = null
            var sweepCx: Float = -1f
            var sweepCy: Float = -1f
            var sweepColorArgb: Int = 0
            var sweepIsLight: Boolean = false
            var sweepAmbientAlpha: Float = -1f
            var sweepPeakAlpha: Float = -1f
            var sweepShadowAlpha: Float = -1f
            var sheenShader: android.graphics.LinearGradient? = null
            var sheenColorArgb: Int = 0
            var sheenIsLight: Boolean = false
            var sheenPeakAlpha: Float = -1f
        }
    }
    val rimPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
    }
    val sheenPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
    }
    val shaderHolder = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { IosGlassRimShaderHolder() }.getOrNull()
        } else {
            null
        }
    }

    val density = LocalDensity.current
    val rimWidthDp = if (isFrosted) IosFrostedRimWidth else IosLiquidRimWidth
    val rimWidthPx = with(density) { rimWidthDp.toPx() }
    val rimBlurMask: BlurMaskFilter? = null

    val falloff = if (isFrosted) 2.0f else 2.4f
    val baseAmbientAlpha = if (isFrosted) {
        if (isLightSurface) 0.13f else 0.08f
    } else {
        if (isLightSurface) 0.14f else 0.08f
    }
    val basePeakAlpha = if (isFrosted) {
        if (isLightSurface) 0.52f else 0.42f
    } else {
        if (isLightSurface) 0.58f else 0.46f
    }
    val baseShadowAlpha = if (!isLightSurface) {
        0f
    } else if (isFrosted) {
        0.16f
    } else {
        0.19f
    }
    val ambientAlpha = (baseAmbientAlpha * rimIntensity).coerceIn(0f, 0.32f)
    val peakAlpha = (basePeakAlpha * rimIntensity).coerceIn(0f, 0.85f)
    val shadowAlpha = (baseShadowAlpha * rimIntensity).coerceIn(0f, 0.30f)

    val sheenPeakAlpha = remember(isFrosted, isLightSurface) {
        if (isFrosted) {
            if (isLightSurface) 0.26f else 0.11f
        } else {
            if (isLightSurface) 0.24f else 0.10f
        }
    }
    val baseAngle = if (isFrosted) FrostedBaseHighlightAngle else LiquidBaseHighlightAngle
    val useAdditiveRim = !isLightSurface

    return this.drawWithContent {
        if (size.width <= 1f || size.height <= 1f) {
            drawContent()
            return@drawWithContent
        }

        val tiltDeg = if (reactive) tiltDeltaState.value else 0f
        val outline = if (
            outlineCache.outline != null &&
            outlineCache.width == size.width &&
            outlineCache.height == size.height &&
            outlineCache.layoutDir == layoutDirection &&
            outlineCache.shapeRef === shape
        ) {
            outlineCache.outline!!
        } else {
            val created = shape.createOutline(size, layoutDirection, this)
            outlineCache.width = size.width
            outlineCache.height = size.height
            outlineCache.layoutDir = layoutDirection
            outlineCache.shapeRef = shape
            outlineCache.outline = created
            clipPath.rewind()
            clipPath.addOutline(created)
            created
        }
        val rimColor = rimColorState.value
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f

        if (reactive && surfaceSheenEnabled) {
            // 1) Luz directa opcional deslizándose suavemente sobre la superficie del cristal
            //    (LinearGradient en espacio unitario [-1, 1] + Matrix mutable = 0 asignaciones a 50 Hz)
            val normShift = (tiltDeg / GyroMaxTiltDeltaDegrees).coerceIn(-1f, 1f)
            val bandShiftX = normShift * size.width * 0.36f
            val bandShiftY = normShift * size.height * 0.22f
            val sheenHalfSpanX = (size.width * 0.42f).coerceAtLeast(1f)
            val sheenHalfSpanY = (size.height * 0.55f).coerceAtLeast(1f)
            val sheenColorArgb = rimColor.toArgb()
            val cachedSheen = if (
                outlineCache.sheenShader != null &&
                outlineCache.sheenColorArgb == sheenColorArgb &&
                outlineCache.sheenIsLight == isLightSurface &&
                outlineCache.sheenPeakAlpha == sheenPeakAlpha
            ) {
                outlineCache.sheenShader!!
            } else {
                val created = if (isLightSurface) {
                    val inkSoft = LightModeRefractiveInk.copy(alpha = 0.04f).toArgb()
                    val shoulder = rimColor.copy(alpha = sheenPeakAlpha * 0.68f).toArgb()
                    val peak = rimColor.copy(alpha = sheenPeakAlpha).toArgb()
                    android.graphics.LinearGradient(
                        -1f, -1f, 1f, 1f,
                        intArrayOf(0, inkSoft, shoulder, peak, shoulder, inkSoft, 0),
                        floatArrayOf(0.00f, 0.28f, 0.43f, 0.50f, 0.57f, 0.72f, 1.00f),
                        android.graphics.Shader.TileMode.CLAMP,
                    )
                } else {
                    val shoulder = rimColor.copy(alpha = sheenPeakAlpha * 0.40f).toArgb()
                    val peak = rimColor.copy(alpha = sheenPeakAlpha).toArgb()
                    android.graphics.LinearGradient(
                        -1f, -1f, 1f, 1f,
                        intArrayOf(0, shoulder, peak, shoulder, 0),
                        floatArrayOf(0.00f, 0.36f, 0.50f, 0.64f, 1.00f),
                        android.graphics.Shader.TileMode.CLAMP,
                    )
                }
                outlineCache.sheenShader = created
                outlineCache.sheenColorArgb = sheenColorArgb
                outlineCache.sheenIsLight = isLightSurface
                outlineCache.sheenPeakAlpha = sheenPeakAlpha
                created
            }

            shaderMatrix.reset()
            shaderMatrix.setScale(sheenHalfSpanX, sheenHalfSpanY)
            shaderMatrix.postTranslate(cx + bandShiftX, cy + bandShiftY)
            cachedSheen.setLocalMatrix(shaderMatrix)
            sheenPaint.shader = cachedSheen

            val androidClip = clipPath.asAndroidPath()
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                nc.save()
                nc.clipPath(androidClip)
                nc.drawRect(0f, 0f, size.width, size.height, sheenPaint)
                nc.restore()
            }
        }

        drawContent()

        if (rimIntensity <= 0.001f) return@drawWithContent

        // 2) Bisel especular único tipo iOS 26 recortado estrictamente al contorno interior
        val angleDeg = baseAngle + tiltDeg
        val androidPath = clipPath.asAndroidPath()

        rimPaint.strokeWidth = rimWidthPx * 2f
        rimPaint.maskFilter = rimBlurMask
        applyRimBlendMode(rimPaint, additive = useAdditiveRim)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shaderHolder != null) {
            val tl: Float
            val tr: Float
            val br: Float
            val bl: Float
            if (outline is Outline.Rounded) {
                val rr = outline.roundRect
                tl = maxOf(rr.topLeftCornerRadius.x, rr.topLeftCornerRadius.y)
                tr = maxOf(rr.topRightCornerRadius.x, rr.topRightCornerRadius.y)
                br = maxOf(rr.bottomRightCornerRadius.x, rr.bottomRightCornerRadius.y)
                bl = maxOf(rr.bottomLeftCornerRadius.x, rr.bottomLeftCornerRadius.y)
            } else {
                tl = 0f
                tr = 0f
                br = 0f
                bl = 0f
            }
            rimPaint.shader = shaderHolder.acquireConfigured(
                width = size.width,
                height = size.height,
                topLeft = tl,
                topRight = tr,
                bottomRight = br,
                bottomLeft = bl,
                angleRad = (angleDeg * (PI / 180.0)).toFloat(),
                falloff = falloff,
                ambientAlpha = ambientAlpha,
                peakAlpha = peakAlpha,
                shadowAlpha = shadowAlpha,
                highlightColor = rimColor,
                shadowColor = LightModeRefractiveInk,
            )
        } else {
            val rimColorArgb = rimColor.toArgb()
            val sweepShader = if (
                outlineCache.sweepShader != null &&
                outlineCache.sweepCx == cx &&
                outlineCache.sweepCy == cy &&
                outlineCache.sweepColorArgb == rimColorArgb &&
                outlineCache.sweepIsLight == isLightSurface &&
                outlineCache.sweepAmbientAlpha == ambientAlpha &&
                outlineCache.sweepPeakAlpha == peakAlpha &&
                outlineCache.sweepShadowAlpha == shadowAlpha
            ) {
                outlineCache.sweepShader!!
            } else {
                val peak1 = rimColor.copy(alpha = (ambientAlpha + peakAlpha).coerceIn(0f, 1f)).toArgb()
                val shoulder1 = rimColor.copy(alpha = (ambientAlpha + peakAlpha * 0.28f).coerceIn(0f, 1f)).toArgb()
                val peak2 = rimColor.copy(alpha = (ambientAlpha + peakAlpha * 0.78f).coerceIn(0f, 1f)).toArgb()
                val shoulder2 = rimColor.copy(alpha = (ambientAlpha + peakAlpha * 0.22f).coerceIn(0f, 1f)).toArgb()
                val sweepColors = if (isLightSurface) {
                    val darkPeak = LightModeRefractiveInk.copy(alpha = shadowAlpha).toArgb()
                    val darkShoulder = LightModeRefractiveInk.copy(alpha = shadowAlpha * 0.34f).toArgb()
                    intArrayOf(
                        peak1, shoulder1, darkShoulder, darkPeak, darkShoulder,
                        shoulder2, peak2, shoulder2,
                        darkShoulder, darkPeak, darkShoulder, shoulder1, peak1
                    )
                } else {
                    val ambient = rimColor.copy(alpha = ambientAlpha).toArgb()
                    intArrayOf(
                        peak1, shoulder1, ambient, ambient, ambient,
                        shoulder2, peak2, shoulder2,
                        ambient, ambient, ambient, shoulder1, peak1
                    )
                }
                android.graphics.SweepGradient(cx, cy, sweepColors, ReactiveSweepPositions).also {
                    outlineCache.sweepShader = it
                    outlineCache.sweepCx = cx
                    outlineCache.sweepCy = cy
                    outlineCache.sweepColorArgb = rimColorArgb
                    outlineCache.sweepIsLight = isLightSurface
                    outlineCache.sweepAmbientAlpha = ambientAlpha
                    outlineCache.sweepPeakAlpha = peakAlpha
                    outlineCache.sweepShadowAlpha = shadowAlpha
                }
            }
            shaderMatrix.reset()
            shaderMatrix.setRotate(angleDeg, cx, cy)
            sweepShader.setLocalMatrix(shaderMatrix)
            rimPaint.shader = sweepShader
        }

        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.withClip(androidPath) {
                drawPath(androidPath, rimPaint)
            }
        }
    }
}

private fun buildFrostedColorMatrix(
    saturation: Float,
    brightness: Float,
    contrast: Float,
): ColorMatrix {
    val invSat = 1f - saturation
    val r = 0.213f * invSat
    val g = 0.715f * invSat
    val b = 0.072f * invSat
    val c = contrast
    val t = (0.5f - c * 0.5f + brightness) * 255f
    val cr = c * r
    val cg = c * g
    val cb = c * b
    val cs = c * saturation
    return ColorMatrix(
        floatArrayOf(
            cr + cs, cg, cb, 0f, t,
            cr, cg + cs, cb, 0f, t,
            cr, cg, cb + cs, 0f, t,
            0f, 0f, 0f, 1f, 0f,
        )
    )
}

/**
 * Renders this composable as a liquid or 3D frosted glass surface sampling [LocalAppBackdrop].
 */
@Composable
fun Modifier.liquidGlass(
    config: GlassEffectConfig,
    shape: CornerBasedShape = RoundedCornerShape(0.dp),
    applyEdgeEffects: Boolean = true,
    blurRadiusDp: Float = config.blurRadius,
    highlightAlpha: Float = EdgeHighlightAlpha,
    backdropScale: Float = glassResolutionScale(blurRadiusDp),
    outerShadow: Boolean = true,
    backdrop: Backdrop? = null,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
): Modifier {
    val glassAllowed = isGlassAllowed()
    val resolvedBackdrop = backdrop ?: if (glassAllowed) LocalAppBackdrop.current else null
    val density = LocalDensity.current
    val isFrosted = config.style == GlassStyle.FROSTED
    val effectiveBlurRadiusDp = if (isFrosted) {
        maxOf(blurRadiusDp * FrostedBlurMultiplier, FrostedMinBlurDp)
    } else {
        blurRadiusDp
    }
    val effectiveBackdropScale = if (isFrosted) {
        minOf(backdropScale, glassResolutionScale(effectiveBlurRadiusDp))
    } else {
        backdropScale
    }
    val resolutionScale = effectiveBackdropScale.coerceIn(0.05f, 1f)
    val useScaledLayer = resolutionScale < 0.999f
    val blurPx = with(density) { effectiveBlurRadiusDp.dp.toPx() } * resolutionScale
    val saturation = glassSaturation(config.vibrancy)
    val effectiveSaturation = if (isFrosted) 1f + (saturation - 1f) * 0.72f else saturation
    val lensHeightPx = with(density) { (config.lensHeight * LENS_MAX_DP).dp.toPx() }
    val lensAmountPx = with(density) { (config.lensAmount * LENS_MAX_DP).dp.toPx() }
    val maxFrostedLensHeightPx = with(density) { FrostedMaxEdgeLensHeightDp.toPx() }
    val maxFrostedLensAmountPx = with(density) { FrostedMaxEdgeLensAmountDp.toPx() }

    val isDark = glassUsesDarkAppearance()
    val baseSurfaceColor = if (isDark) Color(0xFF1E1E22) else Color(0xFFFAFAFA)
    val surfaceTintColor = if (config.surfaceTintColor.isSpecified) {
        config.surfaceTintColor
    } else if (isDark) {
        Color(0xFF4A4A4E)
    } else {
        Color(0xFFFAFAFA)
    }

    if (!glassAllowed || shouldUseTranslucentGlassFallback(config.style, isRenderEffectSupported()) || resolvedBackdrop == null) {
        val fallbackColor = if (config.surfaceTintColor.isSpecified) config.surfaceTintColor else baseSurfaceColor
        return this
            .then(if (layerBlock != null) Modifier.graphicsLayer(layerBlock) else Modifier)
            .clip(shape)
            .background(fallbackColor.copy(alpha = config.surfaceOpacity.coerceIn(0.1f, 1f)))
    }

    val frostedBrightness = if (isDark) 0.045f else 0.075f
    val frostedContrast = if (isDark) 0.88f else 0.86f

    val glassFade = tween<Color>(GlassThemeFadeMillis)
    val baseAlpha = if (isFrosted) {
        if (isDark) FrostedBaseAlphaDark else FrostedBaseAlphaLight
    } else {
        if (isDark) 0.10f else 0.14f
    }
    val animBaseColor = animateColorAsState(baseSurfaceColor.copy(alpha = baseAlpha), glassFade, label = "glassBase")
    val animTintColor = animateColorAsState(surfaceTintColor.copy(alpha = config.surfaceOpacity.coerceIn(0f, 1f)), glassFade, label = "glassTint")

    val shapeBlock: () -> Shape = remember(shape) { { shape } }

    val scaledLayer = if (useScaledLayer) rememberGraphicsLayer() else null
    val scaledBlurEffect = remember(useScaledLayer, blurPx) {
        if (useScaledLayer && blurPx > 0f) {
            BlurEffect(
                renderEffect = null,
                radiusX = blurPx,
                radiusY = blurPx,
                edgeTreatment = TileMode.Clamp,
            )
        } else {
            null
        }
    }
    val scaledColorFilter = remember(useScaledLayer, isFrosted, effectiveSaturation, frostedBrightness, frostedContrast) {
        if (!useScaledLayer) {
            null
        } else if (isFrosted) {
            ColorMatrixColorFilter(
                buildFrostedColorMatrix(
                    saturation = effectiveSaturation,
                    brightness = frostedBrightness,
                    contrast = frostedContrast,
                )
            )
        } else if (effectiveSaturation != 1f) {
            ColorMatrixColorFilter(ColorMatrix().apply { setToSaturation(effectiveSaturation) })
        } else {
            null
        }
    }

    val onDrawBackdropBlock: DrawScope.(DrawScope.() -> Unit) -> Unit = remember(
        scaledLayer,
        resolutionScale,
        scaledBlurEffect,
        scaledColorFilter,
    ) {
        if (scaledLayer != null) {
            { drawBackdropContent ->
                val scaledSize = IntSize(
                    width = (size.width * resolutionScale).toInt().coerceAtLeast(1),
                    height = (size.height * resolutionScale).toInt().coerceAtLeast(1),
                )
                if (scaledLayer.renderEffect != scaledBlurEffect) {
                    scaledLayer.renderEffect = scaledBlurEffect
                }
                if (scaledLayer.colorFilter != scaledColorFilter) {
                    scaledLayer.colorFilter = scaledColorFilter
                }
                scaledLayer.record(scaledSize) {
                    scale(resolutionScale, resolutionScale, pivot = Offset.Zero) {
                        drawBackdropContent()
                    }
                }
                scale(1f / resolutionScale, 1f / resolutionScale, pivot = Offset.Zero) {
                    drawLayer(scaledLayer)
                }
            }
        } else {
            { drawBackdropContent -> drawBackdropContent() }
        }
    }

    val effectsBlock: BackdropEffectScope.() -> Unit = remember(
        useScaledLayer,
        isFrosted,
        effectiveSaturation,
        frostedBrightness,
        frostedContrast,
        blurPx,
        applyEdgeEffects,
        lensHeightPx,
        lensAmountPx,
        maxFrostedLensHeightPx,
        maxFrostedLensAmountPx,
        config.depthEffect,
        config.chromaticAberration,
    ) {
        {
            if (!useScaledLayer) {
                if (isFrosted) {
                    colorControls(
                        brightness = frostedBrightness,
                        contrast = frostedContrast,
                        saturation = effectiveSaturation,
                    )
                } else if (effectiveSaturation != 1f) {
                    colorControls(saturation = effectiveSaturation)
                }
                if (blurPx > 0f) {
                    blur(blurPx)
                }
            }
            if (applyEdgeEffects &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (lensHeightPx > 0f || lensAmountPx > 0f)
            ) {
                if (isFrosted) {
                    // Micro-refracción sutil contenida al perímetro (sin aberración cromática)
                    val edgeHeight = (lensHeightPx * 0.28f).coerceAtMost(maxFrostedLensHeightPx)
                    val edgeAmount = (lensAmountPx * 0.22f).coerceAtMost(maxFrostedLensAmountPx)
                    if (edgeHeight > 0.5f && edgeAmount > 0.5f) {
                        lens(
                            refractionHeight = edgeHeight,
                            refractionAmount = edgeAmount,
                            depthEffect = false,
                            chromaticAberration = false,
                        )
                    }
                } else {
                    lens(
                        refractionHeight = lensHeightPx,
                        refractionAmount = lensAmountPx,
                        depthEffect = config.depthEffect,
                        chromaticAberration = config.chromaticAberration,
                    )
                }
            }
        }
    }

    val tiltDeltaState = LocalGlassTiltDeltaState.current
    val reactiveBevel = config.gyroscopeHighlightEnabled
    val rimColor = if (config.highlightColor.isSpecified) config.highlightColor else Color.White
    val animRimColor = animateColorAsState(rimColor, glassFade, label = "glassRim")

    // Evaluar el brillo real de la superficie del botón (no solo el tema global):
    // en modo claro un botón blanco necesita arcos refractivos grafito y sombras suaves,
    // mientras que un botón oscuro/negro sigue usando destellos blancos aditivos puros.
    val isLightSurface = remember(isDark, surfaceTintColor, baseSurfaceColor, config.surfaceTintColor, config.surfaceOpacity) {
        val sampleColor = if (config.surfaceTintColor.isSpecified && config.surfaceOpacity >= 0.25f) {
            surfaceTintColor
        } else {
            baseSurfaceColor
        }
        sampleColor.luminance() > 0.52f
    }

    val innerShadowBlock: (() -> InnerShadow?)? = remember(applyEdgeEffects, isFrosted, isLightSurface) {
        if (!applyEdgeEffects) {
            null
        } else if (isFrosted) {
            {
                InnerShadow(
                    radius = 8.dp,
                    offset = DpOffset(0.dp, (-2.5).dp),
                    color = if (isLightSurface) {
                        LightModeRefractiveInk.copy(alpha = 0.11f)
                    } else {
                        DarkModeRefractiveShade.copy(alpha = 0.22f)
                    },
                )
            }
        } else {
            // Sutil brillo cáustico interior en el labio superior, característico de Liquid Glass iOS 26
            {
                InnerShadow(
                    radius = 4.dp,
                    offset = DpOffset(0.dp, 1.5.dp),
                    color = Color.White.copy(alpha = if (isLightSurface) 0.28f else 0.11f),
                )
            }
        }
    }

    val callerHighlightScale = if (highlightAlpha <= 0f) {
        0f
    } else {
        (highlightAlpha / 0.30f).coerceIn(0.65f, 1.25f)
    }
    val rimIntensity = (callerHighlightScale * (config.highlightOpacity / EdgeHighlightAlpha)).coerceIn(0f, 1.35f)
    val bevelIntensity = (config.highlightOpacity / EdgeHighlightAlpha).coerceIn(0.30f, 1.15f)

    val grainPaint = remember(isFrosted, isLightSurface) {
        if (!isFrosted) {
            null
        } else {
            FrostedGrainCache.getShader()?.let { shader ->
                android.graphics.Paint().apply {
                    this.shader = shader
                    this.alpha = if (isLightSurface) 16 else 22
                }
            }
        }
    }
    val surfaceBlock: DrawScope.() -> Unit = remember(animBaseColor, animTintColor, grainPaint) {
        {
            if (animBaseColor.value.alpha > 0f) {
                drawRect(color = animBaseColor.value, size = size)
            }
            if (animTintColor.value.alpha > 0f) {
                drawRect(color = animTintColor.value, size = size)
            }
            if (grainPaint != null && size.width > 0f && size.height > 0f) {
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, grainPaint)
                }
            }
        }
    }

    // highlight = null y shadow = null evitan asignar GraphicsLayers offscreen extra y eliminan
    // tanto bordes apilados como sombras recortadas en cuadrado: iosGlassDropShadow dibuja la sombra
    // ajustada al contorno real con clipOutPath y iosGlassRimAndSheen dibuja el bisel AGSL en fase GPU.
    return this
        .then(
            if (applyEdgeEffects && outerShadow) {
                Modifier.iosGlassDropShadow(
                    shape = shape,
                    isFrosted = isFrosted,
                    isLightSurface = isLightSurface,
                )
            } else {
                Modifier
            }
        )
        .drawBackdrop(
            backdrop = resolvedBackdrop,
            shape = shapeBlock,
            effects = effectsBlock,
            highlight = null,
            shadow = null,
            innerShadow = innerShadowBlock,
            layerBlock = layerBlock,
            onDrawBackdrop = onDrawBackdropBlock,
            onDrawSurface = surfaceBlock,
        ).then(
        if (applyEdgeEffects && isFrosted) {
            Modifier.frosted3DBevelRim(
                shape = shape,
                isLightSurface = isLightSurface,
                intensity = bevelIntensity,
                tiltDeltaState = tiltDeltaState,
                reactive = reactiveBevel,
                reactiveSurface = reactiveBevel && config.gyroscopeSurfaceSheenEnabled,
            )
        } else {
            Modifier
        }
    ).then(
        if (applyEdgeEffects) {
            Modifier.iosGlassRimAndSheen(
                shape = shape,
                isFrosted = isFrosted,
                isLightSurface = isLightSurface,
                rimColorState = animRimColor,
                rimIntensity = rimIntensity,
                tiltDeltaState = tiltDeltaState,
                reactive = reactiveBevel,
                surfaceSheenEnabled = config.gyroscopeSurfaceSheenEnabled,
            )
        } else {
            Modifier
        }
    )
}
