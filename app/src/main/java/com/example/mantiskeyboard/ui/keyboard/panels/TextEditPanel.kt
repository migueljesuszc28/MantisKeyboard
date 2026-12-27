package com.example.mantiskeyboard.ui.keyboard.panels

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.keyboard.components.PanelHeader
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassBehindColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassButtonFallbackColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardStringResource
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import com.example.mantiskeyboard.viewmodel.TextEditCommand
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun TextEditPanel(
    onBack: () -> Unit,
    theme: KeyboardTheme,
    viewModel: KeyboardViewModel,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0
) {
    val context = LocalContext.current
    val glassConfig = LocalGlassEffectConfig.current
    val isGlassTheme = theme.id == "glass"
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    val preferredContentColor = if (isGlassTheme) {
        if (isDark) Color.White else Color(0xFF1C1C1E)
    } else {
        Color(theme.keyTextColor)
    }
    val behindColor = remember(theme) { keyboardGlassBehindColor(theme) }
    val contentColor = rememberAdaptiveGlassContentColor(
        preferredContentColor = preferredContentColor,
        tintColor = glassConfig.surfaceTintColor,
        config = glassConfig,
        behindColor = behindColor
    )
    val accentColor = Color(theme.individualKeyColors["ENTER"] ?: theme.keyBackgroundSpecialColor)
    val accentContentColor = if (accentColor.luminance() > 0.5f) Color(0xFF1C1C1E) else Color.White
    val fallbackBg = remember(theme, glassConfig) { keyboardGlassButtonFallbackColor(theme, glassConfig) }

    var isSelecting by remember { mutableStateOf(false) }

    fun send(cmd: TextEditCommand, haptic: FeedbackManager.HapticType = FeedbackManager.HapticType.KEY_CLICK) {
        FeedbackManager.triggerFeedback(context, haptic)
        viewModel.onTextEditCommand(cmd)
    }

    val bottomPadding = (bottomOffset + navBarBottomDp).coerceAtLeast(8).dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        PanelHeader(
            title = keyboardStringResource(R.string.panel_title_text_edit),
            theme = theme,
            onBack = onBack
        )

        // Zona principal: 3 columnas (Inicio/Fin/Todo | D-Pad 4 direcciones + Seleccionar | Copiar/Cortar/Pegar)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Columna Izquierda: Inicio, Fin, Seleccionar Todo
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextEditActionButton(
                    icon = Icons.Default.FirstPage,
                    label = keyboardStringResource(R.string.text_edit_home),
                    contentColor = contentColor,
                    fallbackColor = fallbackBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    onClick = { send(TextEditCommand.MoveLineEdge(toEnd = false, extendSelection = isSelecting)) }
                )
                TextEditActionButton(
                    icon = Icons.AutoMirrored.Filled.LastPage,
                    label = keyboardStringResource(R.string.text_edit_end),
                    contentColor = contentColor,
                    fallbackColor = fallbackBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    onClick = { send(TextEditCommand.MoveLineEdge(toEnd = true, extendSelection = isSelecting)) }
                )
                TextEditActionButton(
                    icon = Icons.Default.SelectAll,
                    label = keyboardStringResource(R.string.text_edit_select_all),
                    contentColor = contentColor,
                    fallbackColor = fallbackBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    onClick = { send(TextEditCommand.SelectAll) }
                )
            }

            // Columna Central: D-Pad + Botón Seleccionar
            Column(
                modifier = Modifier
                    .weight(1.65f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Arriba
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.Center
                ) {
                    RepeatableNavButton(
                        icon = Icons.Default.KeyboardArrowUp,
                        contentDescription = "Up",
                        contentColor = contentColor,
                        fallbackColor = fallbackBg,
                        modifier = Modifier
                            .fillMaxWidth(0.56f)
                            .fillMaxHeight(),
                        onRepeatTrigger = {
                            send(
                                TextEditCommand.MoveCursor(0, -1, isSelecting),
                                FeedbackManager.HapticType.TICK
                            )
                        }
                    )
                }

                // Izquierda | Seleccionar | Derecha
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1.1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RepeatableNavButton(
                        icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = "Left",
                        contentColor = contentColor,
                        fallbackColor = fallbackBg,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        onRepeatTrigger = {
                            send(
                                TextEditCommand.MoveCursor(-1, 0, isSelecting),
                                FeedbackManager.HapticType.TICK
                            )
                        }
                    )

                    LiquidGlassSurfaceBox(
                        onClick = {
                            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                            isSelecting = !isSelecting
                        },
                        modifier = Modifier
                            .weight(1.15f)
                            .fillMaxHeight(),
                        config = if (isSelecting) glassConfig.copy(surfaceTintColor = accentColor, surfaceOpacity = 0.85f) else glassConfig,
                        shape = RoundedCornerShape(14.dp),
                        highlightAlpha = 0.3f,
                        pressScaleDp = 3.dp,
                        fallbackColor = if (isSelecting) accentColor else fallbackBg
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.TextFields,
                                contentDescription = null,
                                tint = if (isSelecting) accentContentColor else contentColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = keyboardStringResource(R.string.text_edit_select),
                                color = if (isSelecting) accentContentColor else contentColor,
                                fontSize = 10.sp,
                                fontWeight = if (isSelecting) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    RepeatableNavButton(
                        icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Right",
                        contentColor = contentColor,
                        fallbackColor = fallbackBg,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        onRepeatTrigger = {
                            send(
                                TextEditCommand.MoveCursor(1, 0, isSelecting),
                                FeedbackManager.HapticType.TICK
                            )
                        }
                    )
                }

                // Abajo
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.Center
                ) {
                    RepeatableNavButton(
                        icon = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Down",
                        contentColor = contentColor,
                        fallbackColor = fallbackBg,
                        modifier = Modifier
                            .fillMaxWidth(0.56f)
                            .fillMaxHeight(),
                        onRepeatTrigger = {
                            send(
                                TextEditCommand.MoveCursor(0, 1, isSelecting),
                                FeedbackManager.HapticType.TICK
                            )
                        }
                    )
                }
            }

            // Columna Derecha: Copiar, Cortar, Pegar
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextEditActionButton(
                    icon = Icons.Default.ContentCopy,
                    label = keyboardStringResource(R.string.text_edit_copy),
                    contentColor = contentColor,
                    fallbackColor = fallbackBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    onClick = {
                        send(TextEditCommand.Copy)
                        isSelecting = false
                    }
                )
                TextEditActionButton(
                    icon = Icons.Default.ContentCut,
                    label = keyboardStringResource(R.string.text_edit_cut),
                    contentColor = contentColor,
                    fallbackColor = fallbackBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    onClick = {
                        send(TextEditCommand.Cut)
                        isSelecting = false
                    }
                )
                TextEditActionButton(
                    icon = Icons.Default.ContentPaste,
                    label = keyboardStringResource(R.string.text_edit_paste),
                    contentColor = contentColor,
                    fallbackColor = fallbackBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    onClick = {
                        send(TextEditCommand.Paste)
                        isSelecting = false
                    }
                )
            }
        }

        // Barra inferior: Deshacer | Rehacer | Borrar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextEditActionButton(
                icon = Icons.AutoMirrored.Rounded.Undo,
                label = keyboardStringResource(R.string.text_edit_undo),
                contentColor = contentColor,
                fallbackColor = fallbackBg,
                horizontal = true,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                onClick = { send(TextEditCommand.Undo) }
            )
            TextEditActionButton(
                icon = Icons.AutoMirrored.Rounded.Redo,
                label = keyboardStringResource(R.string.text_edit_redo),
                contentColor = contentColor,
                fallbackColor = fallbackBg,
                horizontal = true,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                onClick = { send(TextEditCommand.Redo) }
            )
            RepeatableNavButton(
                icon = Icons.AutoMirrored.Filled.Backspace,
                contentDescription = keyboardStringResource(R.string.delete),
                contentColor = contentColor,
                fallbackColor = fallbackBg,
                modifier = Modifier
                    .weight(0.8f)
                    .fillMaxHeight(),
                onRepeatTrigger = {
                    send(TextEditCommand.DeleteBackward, FeedbackManager.HapticType.DELETE)
                }
            )
        }
    }
}

@Composable
private fun TextEditActionButton(
    icon: ImageVector,
    label: String,
    contentColor: Color,
    fallbackColor: Color,
    modifier: Modifier = Modifier,
    horizontal: Boolean = false,
    onClick: () -> Unit
) {
    val glassConfig = LocalGlassEffectConfig.current
    LiquidGlassSurfaceBox(
        onClick = onClick,
        modifier = modifier,
        config = glassConfig,
        shape = RoundedCornerShape(14.dp),
        highlightAlpha = 0.28f,
        pressScaleDp = 3.dp,
        fallbackColor = fallbackColor
    ) {
        if (horizontal) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Icon(icon, contentDescription = label, tint = contentColor, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = label,
                    color = contentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Icon(icon, contentDescription = label, tint = contentColor, modifier = Modifier.size(18.dp))
                Spacer(Modifier.height(2.dp))
                Text(
                    text = label,
                    color = contentColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun RepeatableNavButton(
    icon: ImageVector,
    contentDescription: String,
    contentColor: Color,
    fallbackColor: Color,
    modifier: Modifier = Modifier,
    onRepeatTrigger: () -> Unit
) {
    val glassConfig = LocalGlassEffectConfig.current
    val currentTrigger by rememberUpdatedState(onRepeatTrigger)
    val coroutineScope = rememberCoroutineScope()

    LiquidGlassSurfaceBox(
        onClick = {},
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                val job = coroutineScope.launch {
                    currentTrigger()
                    delay(340L)
                    while (true) {
                        currentTrigger()
                        delay(65L)
                    }
                }
                waitForUpOrCancellation()
                job.cancel()
            }
        },
        config = glassConfig,
        shape = RoundedCornerShape(14.dp),
        highlightAlpha = 0.28f,
        pressScaleDp = 3.dp,
        fallbackColor = fallbackColor
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(24.dp)
        )
    }
}
