package com.example.mantiskeyboard.ui.keyboard.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.engine.QuickMathEvaluator
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.component.GlassEffectConfig
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.liquidGlassSurface
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.component.wcagContrastRatio
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassBehindColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassButtonFallbackColor
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyBorderStroke
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyboardPanelIconColor
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

private enum class CalcKeyStyle { DIGIT, OPERATOR, FUNCTION, CLEAR, ACCENT, DELETE }

@Immutable
private data class CalcKeySpec(
    val label: String,
    val style: CalcKeyStyle,
    val contentDescription: String? = null,
    val enabled: Boolean = true,
    val onPress: () -> Unit = {},
)

@Immutable
private data class CalculatorKeyPalette(
    val digitGlassConfig: GlassEffectConfig,
    val operatorGlassConfig: GlassEffectConfig,
    val functionGlassConfig: GlassEffectConfig,
    val clearGlassConfig: GlassEffectConfig,
    val accentGlassConfig: GlassEffectConfig,
    val digitBg: Color,
    val operatorBg: Color,
    val functionBg: Color,
    val clearBg: Color,
    val accentBg: Color,
    val digitTextColor: Color,
    val operatorTextColor: Color,
    val functionTextColor: Color,
    val clearTextColor: Color,
    val accentContentColor: Color,
    val deletePressedIconColor: Color,
)

private val CALC_KEY_SHAPE = RoundedCornerShape(14.dp)
private val IOS_GLASS_ACCENT = Color(0xFFFF9500)

private fun isAchromaticColor(color: Color): Boolean {
    val maxC = maxOf(color.red, color.green, color.blue)
    val minC = minOf(color.red, color.green, color.blue)
    return (maxC - minC) < 0.12f
}

private fun pickReadableTint(
    preferred: Color,
    surface: Color,
    behind: Color,
    fallbackDark: Color = Color(0xFF1A1A1A),
    fallbackLight: Color = Color.White,
): Color {
    val effectiveSurface = surface.compositeOver(behind.copy(alpha = 1f))
    if (wcagContrastRatio(preferred, effectiveSurface) >= 3.2f) return preferred
    val lifted = if (effectiveSurface.luminance() < 0.5f) {
        lerp(preferred, Color.White, 0.45f)
    } else {
        lerp(preferred, Color.Black, 0.35f)
    }
    if (wcagContrastRatio(lifted, effectiveSurface) >= 3.5f) return lifted
    return if (wcagContrastRatio(fallbackLight, effectiveSurface) >= wcagContrastRatio(fallbackDark, effectiveSurface)) {
        fallbackLight
    } else {
        fallbackDark
    }
}

@Composable
fun CalculatorPanel(
    onInsertText: (String) -> Unit,
    onBack: () -> Unit,
    theme: KeyboardTheme,
    viewModel: KeyboardViewModel? = null,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0,
) {
    val localeFlow = remember(viewModel) { viewModel?.currentLocale ?: MutableStateFlow("es") }
    val currentLocale by localeFlow.collectAsState()

    val isGlassTheme = theme.id == "glass"
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    val baseGlassConfig = LocalGlassEffectConfig.current
    val glassConfig = remember(theme, baseGlassConfig, isGlassTheme, isDark) {
        val glassTint = if (theme.id == "m3_dynamic") {
            Color(theme.backgroundColor)
        } else if (isGlassTheme) {
            if (isDark) Color(0xFF2C2C2E) else Color(0xFFFAFAFA)
        } else {
            Color(theme.keyBackgroundColor)
        }
        val targetOpacity = if (isGlassTheme) {
            if (isDark) 0.28f else 0.40f
        } else {
            baseGlassConfig.surfaceOpacity
        }
        baseGlassConfig.copy(
            surfaceTintColor = glassTint,
            surfaceOpacity = targetOpacity,
            textColor = Color(theme.keyboardIconTint),
        )
    }

    val parentBackdrop = LocalAppBackdrop.current
    val behindColor = remember(theme) { keyboardGlassBehindColor(theme) }
    val borderStroke = rememberKeyBorderStroke(theme)

    val rawThemeAccent = remember(theme) {
        val raw = theme.individualKeyColors["ENTER"]
            ?: theme.keyShiftActiveColor
            ?: theme.keyBackgroundSpecialColor
        Color(raw).copy(alpha = 1f)
    }
    val semanticAccent = remember(rawThemeAccent, isGlassTheme) {
        if (isGlassTheme || isAchromaticColor(rawThemeAccent)) IOS_GLASS_ACCENT else rawThemeAccent
    }
    val accentBg = remember(rawThemeAccent, semanticAccent, isGlassTheme) {
        if (isGlassTheme) semanticAccent else rawThemeAccent
    }
    val accentContentColor = remember(accentBg) {
        if (wcagContrastRatio(Color.White, accentBg) >= 3.0f) Color.White else Color(0xFF1A1A1A)
    }

    val digitBg = remember(theme.keyBackgroundColor, theme.keysOpacity) {
        val c = Color(theme.keyBackgroundColor)
        if (c.alpha == 0f || c == Color.Transparent) Color.Transparent
        else c.copy(alpha = (c.alpha * theme.keysOpacity).coerceIn(0f, 1f))
    }
    val rawSpecialBg = remember(theme.keyBackgroundSpecialColor, theme.keysOpacity) {
        val c = Color(theme.keyBackgroundSpecialColor)
        if (c.alpha == 0f || c == Color.Transparent) Color.Transparent
        else c.copy(alpha = (c.alpha * theme.keysOpacity).coerceIn(0f, 1f))
    }
    val functionBg = remember(rawSpecialBg, digitBg, isDark) {
        if (rawSpecialBg == digitBg && rawSpecialBg != Color.Transparent) {
            lerp(rawSpecialBg, if (isDark) Color.White else Color.Black, 0.08f)
        } else {
            rawSpecialBg
        }
    }
    val operatorBg = remember(functionBg, semanticAccent, isDark) {
        val base = if (functionBg == Color.Transparent) {
            if (isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
        } else {
            functionBg
        }
        lerp(base, semanticAccent, if (isDark) 0.28f else 0.20f)
    }
    val deletePressedIconColor = remember(theme.deletePressedIconColor) {
        theme.deletePressedIconColor?.let { Color(it) } ?: Color(0xFFE53935)
    }
    val clearBg = remember(functionBg, deletePressedIconColor, isDark) {
        val base = if (functionBg == Color.Transparent) {
            if (isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
        } else {
            functionBg
        }
        lerp(base, deletePressedIconColor, if (isDark) 0.24f else 0.16f)
    }

    val digitTextColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = Color(theme.keyTextColor),
        tintColor = glassConfig.surfaceTintColor,
        config = glassConfig,
        behindColor = behindColor
    )
    val functionTextColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = Color(theme.keyboardIconTint),
        tintColor = if (isGlassTheme) {
            if (isDark) Color(0xFF48484A) else Color(0xFFE5E5EA)
        } else {
            Color(theme.keyBackgroundSpecialColor)
        },
        config = glassConfig,
        behindColor = behindColor
    )

    val digitGlassConfig = remember(glassConfig, isGlassTheme, theme.keyBackgroundColor) {
        if (isGlassTheme) glassConfig else glassConfig.copy(surfaceTintColor = Color(theme.keyBackgroundColor))
    }
    val functionGlassConfig = remember(glassConfig, isGlassTheme, isDark, functionBg) {
        if (isGlassTheme) {
            glassConfig.copy(
                surfaceTintColor = if (isDark) Color(0xFF4A4A4E) else Color(0xFFE2E2E7),
                surfaceOpacity = if (isDark) 0.42f else 0.54f
            )
        } else {
            glassConfig.copy(surfaceTintColor = functionBg)
        }
    }
    val operatorGlassConfig = remember(glassConfig, isGlassTheme, isDark, semanticAccent, operatorBg) {
        if (isGlassTheme) {
            glassConfig.copy(
                surfaceTintColor = semanticAccent,
                surfaceOpacity = if (isDark) 0.34f else 0.34f
            )
        } else {
            glassConfig.copy(surfaceTintColor = operatorBg)
        }
    }
    val clearGlassConfig = remember(glassConfig, isGlassTheme, deletePressedIconColor, clearBg) {
        if (isGlassTheme) {
            glassConfig.copy(
                surfaceTintColor = deletePressedIconColor,
                surfaceOpacity = 0.28f
            )
        } else {
            glassConfig.copy(surfaceTintColor = clearBg)
        }
    }
    val accentGlassConfig = remember(functionGlassConfig, accentBg) {
        functionGlassConfig.copy(surfaceTintColor = accentBg, surfaceOpacity = 0.92f)
    }

    val operatorTextColor = remember(semanticAccent, operatorBg, operatorGlassConfig, behindColor, glassConfig.globalEnabled) {
        val surface = if (glassConfig.globalEnabled) {
            operatorGlassConfig.surfaceTintColor.copy(alpha = operatorGlassConfig.surfaceOpacity)
        } else {
            operatorBg
        }
        pickReadableTint(preferred = semanticAccent, surface = surface, behind = behindColor)
    }
    val clearTextColor = remember(deletePressedIconColor, clearBg, clearGlassConfig, behindColor, glassConfig.globalEnabled) {
        val surface = if (glassConfig.globalEnabled) {
            clearGlassConfig.surfaceTintColor.copy(alpha = clearGlassConfig.surfaceOpacity)
        } else {
            clearBg
        }
        pickReadableTint(preferred = deletePressedIconColor, surface = surface, behind = behindColor)
    }

    val keyPalette = remember(
        digitGlassConfig, operatorGlassConfig, functionGlassConfig, clearGlassConfig, accentGlassConfig,
        digitBg, operatorBg, functionBg, clearBg, accentBg,
        digitTextColor, operatorTextColor, functionTextColor, clearTextColor, accentContentColor, deletePressedIconColor
    ) {
        CalculatorKeyPalette(
            digitGlassConfig = digitGlassConfig,
            operatorGlassConfig = operatorGlassConfig,
            functionGlassConfig = functionGlassConfig,
            clearGlassConfig = clearGlassConfig,
            accentGlassConfig = accentGlassConfig,
            digitBg = digitBg,
            operatorBg = operatorBg,
            functionBg = functionBg,
            clearBg = clearBg,
            accentBg = accentBg,
            digitTextColor = digitTextColor,
            operatorTextColor = operatorTextColor,
            functionTextColor = functionTextColor,
            clearTextColor = clearTextColor,
            accentContentColor = accentContentColor,
            deletePressedIconColor = deletePressedIconColor,
        )
    }

    CompositionLocalProvider(LocalGlassEffectConfig provides glassConfig) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .padding(
                    start = 8.dp,
                    end = 8.dp,
                    top = 4.dp,
                    bottom = (bottomOffset + navBarBottomDp + 6).dp
                )
        ) {
            CalculatorTopDisplayBar(
                viewModel = viewModel,
                currentLocale = currentLocale,
                theme = theme,
                glassConfig = glassConfig,
                backdrop = parentBackdrop,
                borderStroke = borderStroke,
                digitTextColor = digitTextColor,
                operatorTextColor = functionTextColor,
                accentBg = accentBg,
                accentContentColor = accentContentColor,
                onBack = onBack,
                onInsertText = onInsertText,
            )

            Spacer(modifier = Modifier.height(8.dp))

            CalculatorKeypadGrid(
                viewModel = viewModel,
                currentLocale = currentLocale,
                palette = keyPalette,
                borderStroke = borderStroke,
                backdrop = parentBackdrop,
                onInsertText = onInsertText,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CalculatorTopDisplayBar(
    viewModel: KeyboardViewModel?,
    currentLocale: String,
    theme: KeyboardTheme,
    glassConfig: GlassEffectConfig,
    backdrop: Backdrop,
    borderStroke: BorderStroke?,
    digitTextColor: Color,
    operatorTextColor: Color,
    accentBg: Color,
    accentContentColor: Color,
    onBack: () -> Unit,
    onInsertText: (String) -> Unit,
) {
    val context = LocalContext.current

    val exprFlow = remember(viewModel) { viewModel?.calculatorExpression ?: MutableStateFlow("") }
    val expression by exprFlow.collectAsState()

    val sciFlow = remember(viewModel) { viewModel?.calculatorIsScientific ?: MutableStateFlow(false) }
    val isScientific by sciFlow.collectAsState()

    val angleFlow = remember(viewModel) {
        viewModel?.calculatorAngleUnit ?: MutableStateFlow(QuickMathEvaluator.AngleUnit.DEG)
    }
    val angleUnit by angleFlow.collectAsState()

    val liveEvaluation = remember(expression, angleUnit) {
        QuickMathEvaluator.evaluatePanel(
            expression = expression,
            angleUnit = angleUnit,
            allowSingleConstantOrNumber = false
        )
    }
    val plainNumericValue = remember(expression, angleUnit) {
        if (expression.isNotEmpty() && liveEvaluation == null) {
            QuickMathEvaluator.evaluatePanel(
                expression = expression,
                angleUnit = angleUnit,
                allowSingleConstantOrNumber = true
            )?.formattedResult
        } else {
            null
        }
    }
    val insertableResult = liveEvaluation?.formattedResult ?: plainNumericValue

    val exprScrollState = rememberScrollState()
    LaunchedEffect(expression) {
        exprScrollState.scrollTo(exprScrollState.maxValue)
    }

    val buttonFallbackColor = remember(theme, glassConfig) {
        keyboardGlassButtonFallbackColor(theme, glassConfig)
    }
    val backIconColor = rememberKeyboardPanelIconColor(theme = theme, glassConfig = glassConfig)
    val sciToggleGlassConfig = remember(glassConfig, accentBg, isScientific) {
        if (isScientific) glassConfig.copy(surfaceTintColor = accentBg, surfaceOpacity = 0.92f) else glassConfig
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Botón Atrás idéntico al del resto de paneles (PanelHeader / TextEditHeaderBar)
        LiquidGlassSurfaceBox(
            onClick = {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                onBack()
            },
            modifier = Modifier.size(38.dp),
            config = glassConfig,
            shape = CircleShape,
            highlightAlpha = 0.30f,
            pressScaleDp = 3.5.dp,
            fallbackColor = buttonFallbackColor,
            backdrop = backdrop
        ) {
            Icon(
                imageVector = Icons.Default.Keyboard,
                contentDescription = context.getKeyboardString(R.string.btn_back, currentLocale),
                tint = backIconColor,
                modifier = Modifier.size(20.dp)
            )
        }

        // Visor de expresión + chip clicable de resultado
        Surface(
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .liquidGlassSurface(
                    config = glassConfig,
                    shape = CircleShape,
                    highlightAlpha = 0.25f,
                    outerShadow = false,
                    backdrop = backdrop,
                    fallbackColor = buttonFallbackColor,
                )
                .then(
                    if (!glassConfig.globalEnabled && borderStroke != null) {
                        Modifier.border(borderStroke, CircleShape)
                    } else {
                        Modifier
                    }
                ),
            color = Color.Transparent,
            shape = CircleShape,
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(exprScrollState),
                    contentAlignment = Alignment.CenterStart
                ) {
                    val displayExpr = expression.ifEmpty {
                        context.getKeyboardString(R.string.calc_placeholder, currentLocale)
                    }
                    Text(
                        text = displayExpr,
                        color = if (expression.isEmpty()) {
                            digitTextColor.copy(alpha = 0.45f)
                        } else {
                            digitTextColor
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                AnimatedVisibility(
                    visible = insertableResult != null,
                    enter = fadeIn(tween(90)) + scaleIn(tween(100), initialScale = 0.92f),
                    exit = fadeOut(tween(80)) + scaleOut(tween(80), targetScale = 0.92f)
                ) {
                    val resultText = insertableResult.orEmpty()
                    val chipLabel = if (liveEvaluation != null) "= $resultText" else resultText
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .height(30.dp)
                            .clip(CircleShape)
                            .background(accentBg)
                            .combinedClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = {
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                    onInsertText(resultText)
                                },
                                onLongClick = {
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.LONG_PRESS)
                                    val fullText = if (liveEvaluation != null && expression.isNotBlank()) {
                                        "$expression = $resultText"
                                    } else {
                                        resultText
                                    }
                                    onInsertText(fullText)
                                }
                            )
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = chipLabel,
                            color = accentContentColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Botón toggle Básico / Científico (respuesta inmediata en ACTION_DOWN)
        CalculatorCircleActionButton(
            contentDescription = context.getKeyboardString(
                if (isScientific) R.string.calc_mode_basic else R.string.calc_mode_scientific,
                currentLocale
            ),
            glassConfig = sciToggleGlassConfig,
            fallbackColor = if (isScientific) accentBg else buttonFallbackColor,
            backdrop = backdrop,
            onPress = {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                viewModel?.onCalculatorToggleScientific()
            }
        ) {
            Text(
                text = if (isScientific) "123" else "fx",
                color = if (isScientific) accentContentColor else operatorTextColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun CalculatorCircleActionButton(
    contentDescription: String,
    glassConfig: GlassEffectConfig,
    fallbackColor: Color,
    backdrop: Backdrop,
    onPress: () -> Unit,
    content: @Composable () -> Unit,
) {
    val currentOnPress by rememberUpdatedState(onPress)

    LiquidGlassSurfaceBox(
        onClick = {},
        handlePointerClick = false,
        backdrop = backdrop,
        config = glassConfig,
        shape = CircleShape,
        highlightAlpha = 0.30f,
        pressScaleDp = 3.dp,
        outerShadow = false,
        fallbackColor = fallbackColor,
        modifier = Modifier
            .size(38.dp)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
                this.onClick {
                    currentOnPress()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    currentOnPress()
                    val pointerId = down.id
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) break
                    }
                }
            },
    ) {
        content()
    }
}

/**
 * Cuadrícula persistente de 5×4:
 * Las 20 celdas y sus capas de Liquid Glass permanecen montadas en todo momento;
 * al alternar Básico ↔ Científico solo cambia el texto/acción de cada celda (0 nuevas capas GPU,
 * 0 asignaciones de shaders, cambio de pestaña instantáneo).
 */
@Composable
private fun CalculatorKeypadGrid(
    viewModel: KeyboardViewModel?,
    currentLocale: String,
    palette: CalculatorKeyPalette,
    borderStroke: BorderStroke?,
    backdrop: Backdrop,
    onInsertText: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnInsertText by rememberUpdatedState(onInsertText)

    val sciFlow = remember(viewModel) { viewModel?.calculatorIsScientific ?: MutableStateFlow(false) }
    val isScientific by sciFlow.collectAsState()

    val angleFlow = remember(viewModel) {
        viewModel?.calculatorAngleUnit ?: MutableStateFlow(QuickMathEvaluator.AngleUnit.DEG)
    }
    val angleUnit by angleFlow.collectAsState()

    val lastAnsFlow = remember(viewModel) { viewModel?.calculatorLastAnswer ?: MutableStateFlow("") }
    val lastAnswer by lastAnsFlow.collectAsState()
    val hasLastAnswer = lastAnswer.isNotEmpty()

    val backspaceDesc = remember(currentLocale) {
        context.getKeyboardString(R.string.calc_backspace, currentLocale)
    }
    val clearDesc = remember(currentLocale) {
        context.getKeyboardString(R.string.calc_clear, currentLocale)
    }

    val basicRows = remember(viewModel, backspaceDesc, clearDesc) {
        listOf(
            listOf(
                CalcKeySpec("7", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("7") },
                CalcKeySpec("8", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("8") },
                CalcKeySpec("9", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("9") },
                CalcKeySpec("÷", CalcKeyStyle.OPERATOR) { viewModel?.onCalculatorAppend("÷") },
                CalcKeySpec("⌫", CalcKeyStyle.DELETE, contentDescription = backspaceDesc),
            ),
            listOf(
                CalcKeySpec("4", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("4") },
                CalcKeySpec("5", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("5") },
                CalcKeySpec("6", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("6") },
                CalcKeySpec("×", CalcKeyStyle.OPERATOR) { viewModel?.onCalculatorAppend("×") },
                CalcKeySpec("C", CalcKeyStyle.CLEAR, contentDescription = clearDesc) {
                    viewModel?.onCalculatorClear()
                },
            ),
            listOf(
                CalcKeySpec("1", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("1") },
                CalcKeySpec("2", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("2") },
                CalcKeySpec("3", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("3") },
                CalcKeySpec("−", CalcKeyStyle.OPERATOR) { viewModel?.onCalculatorAppend("-") },
                CalcKeySpec("( )", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorSmartParenthesis() },
            ),
            listOf(
                CalcKeySpec("0", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("0") },
                CalcKeySpec(".", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend(".") },
                CalcKeySpec("%", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("%") },
                CalcKeySpec("+", CalcKeyStyle.OPERATOR) { viewModel?.onCalculatorAppend("+") },
                CalcKeySpec("=", CalcKeyStyle.ACCENT) {
                    viewModel?.onCalculatorEqualsOrInsert()?.let { currentOnInsertText(it) }
                },
            ),
        )
    }

    val scientificRows = remember(viewModel, angleUnit, hasLastAnswer, backspaceDesc, clearDesc) {
        listOf(
            listOf(
                CalcKeySpec("sin", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("sin(") },
                CalcKeySpec("cos", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("cos(") },
                CalcKeySpec("tan", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("tan(") },
                CalcKeySpec(
                    label = if (angleUnit == QuickMathEvaluator.AngleUnit.DEG) "DEG" else "RAD",
                    style = CalcKeyStyle.OPERATOR
                ) { viewModel?.onCalculatorToggleAngleUnit() },
                CalcKeySpec("⌫", CalcKeyStyle.DELETE, contentDescription = backspaceDesc),
            ),
            listOf(
                CalcKeySpec("√", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("√(") },
                CalcKeySpec("x²", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("²") },
                CalcKeySpec("xʸ", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("^") },
                CalcKeySpec("π", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("π") },
                CalcKeySpec("C", CalcKeyStyle.CLEAR, contentDescription = clearDesc) {
                    viewModel?.onCalculatorClear()
                },
            ),
            listOf(
                CalcKeySpec("ln", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("ln(") },
                CalcKeySpec("log", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("log(") },
                CalcKeySpec("!", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("!") },
                CalcKeySpec("e", CalcKeyStyle.DIGIT) { viewModel?.onCalculatorAppend("e") },
                CalcKeySpec("( )", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorSmartParenthesis() },
            ),
            listOf(
                CalcKeySpec("1/x", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("1÷") },
                CalcKeySpec("±", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorToggleSign() },
                CalcKeySpec("Ans", CalcKeyStyle.OPERATOR, enabled = hasLastAnswer) {
                    viewModel?.onCalculatorInsertAnswer()
                },
                CalcKeySpec("abs", CalcKeyStyle.FUNCTION) { viewModel?.onCalculatorAppend("abs(") },
                CalcKeySpec("=", CalcKeyStyle.ACCENT) {
                    viewModel?.onCalculatorEqualsOrInsert()?.let { currentOnInsertText(it) }
                },
            ),
        )
    }

    val activeRows = if (isScientific) scientificRows else basicRows

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (r in 0 until 4) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (c in 0 until 5) {
                    val spec = activeRows[r][c]
                    if (r == 0 && c == 4) {
                        CalculatorDeleteButton(
                            contentDescription = spec.contentDescription ?: spec.label,
                            restIconColor = palette.functionTextColor,
                            pressedIconColor = palette.deletePressedIconColor,
                            glassConfig = palette.functionGlassConfig,
                            fallbackColor = palette.functionBg,
                            borderStroke = borderStroke,
                            backdrop = backdrop,
                            onDeleteStep = { viewModel?.onCalculatorBackspace() == true },
                            onSwipeClear = { viewModel?.onCalculatorClear() },
                            onSwipeRestore = { viewModel?.onCalculatorRestoreExpression(it) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    } else {
                        CalculatorKeyButton(
                            spec = spec,
                            palette = palette,
                            borderStroke = borderStroke,
                            backdrop = backdrop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                }
            }
        }
    }
}

/**
 * Botón de calculadora con LiquidGlassSurfaceBox (animación táctil + InteractiveHighlight),
 * celdas persistentes entre pestañas y disparo inmediato en ACTION_DOWN (latencia 0 ms).
 */
@Composable
private fun CalculatorKeyButton(
    spec: CalcKeySpec,
    palette: CalculatorKeyPalette,
    borderStroke: BorderStroke?,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnPress by rememberUpdatedState(spec.onPress)
    val currentEnabled by rememberUpdatedState(spec.enabled)

    val (keyGlassConfig, fallbackBg, contentColor) = when (spec.style) {
        CalcKeyStyle.DIGIT -> Triple(palette.digitGlassConfig, palette.digitBg, palette.digitTextColor)
        CalcKeyStyle.OPERATOR -> Triple(palette.operatorGlassConfig, palette.operatorBg, palette.operatorTextColor)
        CalcKeyStyle.FUNCTION, CalcKeyStyle.DELETE ->
            Triple(palette.functionGlassConfig, palette.functionBg, palette.functionTextColor)
        CalcKeyStyle.CLEAR -> Triple(palette.clearGlassConfig, palette.clearBg, palette.clearTextColor)
        CalcKeyStyle.ACCENT -> Triple(palette.accentGlassConfig, palette.accentBg, palette.accentContentColor)
    }

    val fontSize = when {
        spec.style == CalcKeyStyle.DIGIT && spec.label.length == 1 -> 19.sp
        spec.style == CalcKeyStyle.OPERATOR && spec.label.length == 1 -> 20.sp
        spec.label.length >= 3 -> 13.sp
        else -> 17.sp
    }

    LiquidGlassSurfaceBox(
        onClick = {},
        handlePointerClick = false,
        enabled = spec.enabled,
        backdrop = backdrop,
        config = keyGlassConfig,
        shape = CALC_KEY_SHAPE,
        highlightAlpha = 0.28f,
        pressScaleDp = 2.5.dp,
        outerShadow = false,
        fallbackColor = fallbackBg,
        modifier = modifier
            .semantics {
                this.contentDescription = spec.contentDescription ?: spec.label
                this.role = Role.Button
                this.onClick {
                    if (!currentEnabled) return@onClick false
                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                    currentOnPress()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEnabled) return@awaitEachGesture
                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                    currentOnPress()
                    val pointerId = down.id
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) break
                    }
                }
            }
            .then(
                if (!keyGlassConfig.globalEnabled && spec.style != CalcKeyStyle.ACCENT && borderStroke != null) {
                    Modifier.border(borderStroke, CALC_KEY_SHAPE)
                } else {
                    Modifier
                }
            )
    ) {
        Text(
            text = spec.label,
            color = contentColor,
            fontSize = fontSize,
            fontWeight = if (
                spec.style == CalcKeyStyle.ACCENT ||
                spec.style == CalcKeyStyle.DIGIT ||
                spec.style == CalcKeyStyle.OPERATOR ||
                spec.style == CalcKeyStyle.CLEAR
            ) {
                FontWeight.SemiBold
            } else {
                FontWeight.Medium
            },
            maxLines = 1
        )
    }
}

/**
 * Botón Delete de la calculadora con el mismo comportamiento y estilo del teclado principal:
 * - Icono outlined en reposo; al presionar/repetir/deslizar pasa a relleno en rojo.
 * - Conserva LiquidGlassSurfaceBox (animación táctil + InteractiveHighlight).
 * - Borrado inmediato al pulsar (ACTION_DOWN) + repetición acelerada (400 ms; 80 / 60 / 45 ms).
 * - Solo suena y vibra si realmente borró contenido (silencio total cuando no queda nada por borrar).
 * - Deslizar a la izquierda limpia toda la expresión; deslizar de vuelta a la derecha la restaura.
 */
@Composable
private fun CalculatorDeleteButton(
    contentDescription: String,
    restIconColor: Color,
    pressedIconColor: Color,
    glassConfig: GlassEffectConfig,
    fallbackColor: Color,
    borderStroke: BorderStroke?,
    backdrop: Backdrop,
    onDeleteStep: () -> Boolean,
    onSwipeClear: () -> String?,
    onSwipeRestore: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val triggerDistPx = remember(density) { with(density) { 38.dp.toPx() } }

    val currentOnDeleteStep by rememberUpdatedState(onDeleteStep)
    val currentOnSwipeClear by rememberUpdatedState(onSwipeClear)
    val currentOnSwipeRestore by rememberUpdatedState(onSwipeRestore)
    val coroutineScope = rememberCoroutineScope()

    var isPressed by remember { mutableStateOf(false) }

    LiquidGlassSurfaceBox(
        onClick = {},
        handlePointerClick = false,
        backdrop = backdrop,
        config = glassConfig,
        shape = CALC_KEY_SHAPE,
        highlightAlpha = 0.28f,
        pressScaleDp = 3.dp,
        outerShadow = false,
        fallbackColor = fallbackColor,
        modifier = modifier
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
                this.onClick {
                    if (currentOnDeleteStep()) {
                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.DELETE)
                    }
                    true
                }
            }
            .pointerInput(triggerDistPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    val startX = down.position.x
                    val startY = down.position.y
                    var isSwipeCleared = false
                    var clearedBackup: String? = null
                    isPressed = true

                    val deletedInitial = currentOnDeleteStep()
                    if (deletedInitial) {
                        FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.DELETE)
                    }

                    var repeatJob: Job? = if (deletedInitial) {
                        coroutineScope.launch {
                            delay(400.milliseconds)
                            var count = 0
                            while (true) {
                                val deleted = currentOnDeleteStep()
                                if (!deleted) break
                                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.DELETE)
                                count++
                                val nextDelay = when {
                                    count < 5 -> 80L
                                    count < 15 -> 60L
                                    else -> 45L
                                }
                                delay(nextDelay.milliseconds)
                            }
                        }
                    } else {
                        null
                    }

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) break

                            val currentX = change.position.x
                            val dxFromStart = currentX - startX
                            val dyFromStart = change.position.y - startY

                            if (!isSwipeCleared &&
                                dxFromStart < -triggerDistPx &&
                                abs(dxFromStart) > abs(dyFromStart) * 1.3f
                            ) {
                                repeatJob?.cancel()
                                repeatJob = null
                                change.consume()
                                val backup = currentOnSwipeClear()
                                if (!backup.isNullOrEmpty()) {
                                    isSwipeCleared = true
                                    clearedBackup = backup
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.DELETE)
                                }
                            } else if (isSwipeCleared && dxFromStart > -triggerDistPx * 0.35f) {
                                change.consume()
                                clearedBackup?.let { saved ->
                                    currentOnSwipeRestore(saved)
                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                }
                                isSwipeCleared = false
                                clearedBackup = null
                            }
                        }
                    } finally {
                        repeatJob?.cancel()
                        isPressed = false
                    }
                }
            }
            .then(
                if (!glassConfig.globalEnabled && borderStroke != null) {
                    Modifier.border(borderStroke, CALC_KEY_SHAPE)
                } else {
                    Modifier
                }
            )
    ) {
        Icon(
            imageVector = if (isPressed) {
                Icons.AutoMirrored.Filled.Backspace
            } else {
                Icons.AutoMirrored.Outlined.Backspace
            },
            contentDescription = null,
            tint = if (isPressed) pressedIconColor else restIconColor,
            modifier = Modifier.size(22.dp)
        )
    }
}
