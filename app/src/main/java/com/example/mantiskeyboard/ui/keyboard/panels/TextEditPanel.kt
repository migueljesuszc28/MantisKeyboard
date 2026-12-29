package com.example.mantiskeyboard.ui.keyboard.panels

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.component.LiquidGlassSurfaceBox
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.component.rememberAdaptiveGlassContentColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassBehindColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardGlassButtonFallbackColor
import com.example.mantiskeyboard.ui.keyboard.components.keyboardStringResource
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyboardPanelIconColor
import com.example.mantiskeyboard.ui.theme.MantisKeyboardTheme
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import com.example.mantiskeyboard.viewmodel.TextEditCommand
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun TextEditPanel(
    onBack: () -> Unit,
    theme: KeyboardTheme,
    viewModel: KeyboardViewModel,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0
) {
    val context = LocalContext.current
    val hasTextSelection by viewModel.hasTextSelection.collectAsState()
    val undoDeletedText by viewModel.undoDeletedText.collectAsState()

    var isSelecting by remember { mutableStateOf(false) }

    fun send(cmd: TextEditCommand, haptic: FeedbackManager.HapticType = FeedbackManager.HapticType.KEY_CLICK) {
        FeedbackManager.triggerFeedback(context, haptic)
        viewModel.onTextEditCommand(cmd)
    }

    TextEditPanelContent(
        theme = theme,
        isSelecting = isSelecting,
        hasTextSelection = hasTextSelection,
        undoDeletedText = undoDeletedText,
        bottomOffset = bottomOffset,
        navBarBottomDp = navBarBottomDp,
        onBack = onBack,
        onToggleSelect = {
            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
            isSelecting = !isSelecting
        },
        onMoveCursor = { dx, dy ->
            viewModel.onTextEditCommand(TextEditCommand.MoveCursor(dx, dy, isSelecting))
        },
        onMoveLineEdge = { toEnd ->
            send(TextEditCommand.MoveLineEdge(toEnd = toEnd, extendSelection = isSelecting))
        },
        onSelectAll = {
            send(TextEditCommand.SelectAll)
        },
        onCut = {
            send(TextEditCommand.Cut)
            isSelecting = false
        },
        onCopy = {
            send(TextEditCommand.Copy)
            isSelecting = false
        },
        onPaste = {
            send(TextEditCommand.Paste)
            isSelecting = false
        },
        onUndo = {
            send(TextEditCommand.Undo)
            isSelecting = false
        },
        onRedo = {
            send(TextEditCommand.Redo)
            isSelecting = false
        },
        onRestoreDeletedText = {
            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
            viewModel.restoreUndoDeletedText()
        },
        onDismissUndoDeletedText = {
            FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
            viewModel.clearUndoDeletedText()
        },
        onDelete = {
            isSelecting = false
            viewModel.onDelete()
        },
        onDeleteWord = {
            isSelecting = false
            viewModel.onDeleteWord()
        },
        onDeleteSwipeStart = {
            isSelecting = false
            viewModel.onDeleteSwipeStart()
        },
        onDeleteSwipeUndoStep = {
            viewModel.onDeleteSwipeUndoStep()
        },
        onDeleteSwipeEnd = {
            viewModel.onDeleteSwipeEnd()
        }
    )
}

@Composable
internal fun TextEditPanelContent(
    theme: KeyboardTheme,
    isSelecting: Boolean,
    hasTextSelection: Boolean,
    undoDeletedText: String?,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0,
    onBack: () -> Unit,
    onToggleSelect: () -> Unit,
    onMoveCursor: (dx: Int, dy: Int) -> Unit,
    onMoveLineEdge: (toEnd: Boolean) -> Unit,
    onSelectAll: () -> Unit,
    onCut: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onRestoreDeletedText: () -> Unit,
    onDismissUndoDeletedText: () -> Unit,
    onDelete: () -> Unit,
    onDeleteWord: () -> Unit,
    onDeleteSwipeStart: () -> Unit,
    onDeleteSwipeUndoStep: () -> Unit,
    onDeleteSwipeEnd: () -> Unit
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
    val accentColor = Color(
        theme.individualKeyColors["ENTER"]
            ?: theme.keyShiftActiveColor
            ?: theme.keyBackgroundSpecialColor
    )
    val accentContentColor = if (accentColor.luminance() > 0.42f) Color(0xFF1C1C1E) else Color.White
    val fallbackBg = remember(theme, glassConfig) { keyboardGlassButtonFallbackColor(theme, glassConfig) }
    val panelIconColor = rememberKeyboardPanelIconColor(theme = theme, glassConfig = glassConfig)
    val deleteRestIconColor = remember(panelIconColor, fallbackBg, behindColor, glassConfig.globalEnabled) {
        if (glassConfig.globalEnabled) {
            panelIconColor
        } else {
            val effectiveButtonSurface = fallbackBg.compositeOver(behindColor.copy(alpha = 1f))
            val l1 = maxOf(panelIconColor.luminance(), effectiveButtonSurface.luminance())
            val l2 = minOf(panelIconColor.luminance(), effectiveButtonSurface.luminance())
            val contrast = (l1 + 0.05f) / (l2 + 0.05f)
            if (contrast >= 3.0f) {
                panelIconColor
            } else if (effectiveButtonSurface.luminance() > 0.5f) {
                Color(0xFF1A1A1A)
            } else {
                Color.White
            }
        }
    }
    val deletePressedIconColor = remember(theme.deletePressedIconColor) {
        theme.deletePressedIconColor?.let { Color(it) } ?: Color.Red
    }

    val bottomPadding = (bottomOffset + navBarBottomDp).coerceAtLeast(8).dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TextEditHeaderBar(
            theme = theme,
            undoDeletedText = undoDeletedText,
            contentColor = contentColor,
            fallbackColor = fallbackBg,
            onBack = {
                FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                onBack()
            },
            onUndo = onUndo,
            onRedo = onRedo,
            onRestoreDeletedText = onRestoreDeletedText,
            onDismissUndoDeletedText = onDismissUndoDeletedText
        )

        // Distribución Gboard: 4 filas alineadas
        // Izquierda (1.85f): D-Pad (◀ alto | ▲ / Seleccionar / ▼ | ▶ alto) + fila inferior (|< | >|)
        // Derecha   (1.05f): Seleccionar todo (o Cortar con selección) / Copiar / Pegar / ⌫ (Delete completo)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val rowSpacing = 6.dp
            val colSpacing = 8.dp
            val innerSpacing = 6.dp
            val rowHeight = ((maxHeight - rowSpacing * 3) / 4f).coerceAtLeast(36.dp)
            val topBlockHeight = rowHeight * 3 + rowSpacing * 2

            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(rowSpacing)
            ) {
                // Filas 1-3: D-Pad a la izquierda + Acciones de portapapeles a la derecha
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topBlockHeight),
                    horizontalArrangement = Arrangement.spacedBy(colSpacing)
                ) {
                    // D-Pad estilo Gboard: ◀ (3 filas) | ▲ / Seleccionar / ▼ | ▶ (3 filas)
                    Row(
                        modifier = Modifier
                            .weight(1.85f)
                            .fillMaxHeight(),
                        horizontalArrangement = Arrangement.spacedBy(innerSpacing)
                    ) {
                        RepeatableNavButton(
                            icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Left",
                            contentColor = contentColor,
                            fallbackColor = fallbackBg,
                            modifier = Modifier
                                .weight(0.90f)
                                .fillMaxHeight(),
                            onRepeatTrigger = { onMoveCursor(-1, 0) }
                        )

                        Column(
                            modifier = Modifier
                                .weight(1.40f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(rowSpacing)
                        ) {
                            RepeatableNavButton(
                                icon = Icons.Default.KeyboardArrowUp,
                                contentDescription = "Up",
                                contentColor = contentColor,
                                fallbackColor = fallbackBg,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                onRepeatTrigger = { onMoveCursor(0, -1) }
                            )

                            LiquidGlassSurfaceBox(
                                onClick = onToggleSelect,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                config = if (isSelecting) {
                                    glassConfig.copy(surfaceTintColor = accentColor, surfaceOpacity = 0.85f)
                                } else {
                                    glassConfig
                                },
                                shape = RoundedCornerShape(14.dp),
                                highlightAlpha = 0.30f,
                                pressScaleDp = 3.dp,
                                fallbackColor = if (isSelecting) accentColor else fallbackBg
                            ) {
                                Text(
                                    text = keyboardStringResource(R.string.text_edit_select),
                                    color = if (isSelecting) accentContentColor else contentColor,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelecting) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }

                            RepeatableNavButton(
                                icon = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Down",
                                contentColor = contentColor,
                                fallbackColor = fallbackBg,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                onRepeatTrigger = { onMoveCursor(0, 1) }
                            )
                        }

                        RepeatableNavButton(
                            icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Right",
                            contentColor = contentColor,
                            fallbackColor = fallbackBg,
                            modifier = Modifier
                                .weight(0.90f)
                                .fillMaxHeight(),
                            onRepeatTrigger = { onMoveCursor(1, 0) }
                        )
                    }

                    // Columna Derecha (filas 1-3): Seleccionar todo / Cortar, Copiar, Pegar
                    Column(
                        modifier = Modifier
                            .weight(1.05f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(rowSpacing)
                    ) {
                        AnimatedContent(
                            targetState = hasTextSelection,
                            transitionSpec = {
                                fadeIn(tween(110)).togetherWith(fadeOut(tween(90)))
                            },
                            label = "select_all_or_cut",
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) { selectionActive ->
                            if (selectionActive) {
                                TextEditActionButton(
                                    icon = Icons.Default.ContentCut,
                                    label = keyboardStringResource(R.string.text_edit_cut),
                                    contentColor = contentColor,
                                    fallbackColor = fallbackBg,
                                    modifier = Modifier.fillMaxSize(),
                                    onClick = onCut
                                )
                            } else {
                                TextEditActionButton(
                                    icon = Icons.Default.SelectAll,
                                    label = keyboardStringResource(R.string.text_edit_select_all),
                                    contentColor = contentColor,
                                    fallbackColor = fallbackBg,
                                    modifier = Modifier.fillMaxSize(),
                                    onClick = onSelectAll
                                )
                            }
                        }

                        TextEditActionButton(
                            icon = Icons.Default.ContentCopy,
                            label = keyboardStringResource(R.string.text_edit_copy),
                            contentColor = contentColor,
                            fallbackColor = fallbackBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            onClick = onCopy
                        )

                        TextEditActionButton(
                            icon = Icons.Default.ContentPaste,
                            label = keyboardStringResource(R.string.text_edit_paste),
                            contentColor = contentColor,
                            fallbackColor = fallbackBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            onClick = onPaste
                        )
                    }
                }

                // Fila 4: Inicio (|<) | Fin (>|) a la izquierda, Delete (⌫) en la esquina inferior derecha
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeight),
                    horizontalArrangement = Arrangement.spacedBy(colSpacing)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1.85f)
                            .fillMaxHeight(),
                        horizontalArrangement = Arrangement.spacedBy(innerSpacing)
                    ) {
                        TextEditEdgeButton(
                            icon = Icons.Default.FirstPage,
                            contentDescription = keyboardStringResource(R.string.text_edit_home),
                            contentColor = contentColor,
                            fallbackColor = fallbackBg,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            onClick = { onMoveLineEdge(false) }
                        )
                        TextEditEdgeButton(
                            icon = Icons.AutoMirrored.Filled.LastPage,
                            contentDescription = keyboardStringResource(R.string.text_edit_end),
                            contentColor = contentColor,
                            fallbackColor = fallbackBg,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            onClick = { onMoveLineEdge(true) }
                        )
                    }

                    TextEditDeleteButton(
                        contentDescription = keyboardStringResource(R.string.a11y_key_delete),
                        restIconColor = deleteRestIconColor,
                        pressedIconColor = deletePressedIconColor,
                        fallbackColor = fallbackBg,
                        modifier = Modifier
                            .weight(1.05f)
                            .fillMaxHeight(),
                        onDelete = onDelete,
                        onDeleteWord = onDeleteWord,
                        onDeleteSwipeStart = onDeleteSwipeStart,
                        onDeleteSwipeUndoStep = onDeleteSwipeUndoStep,
                        onDeleteSwipeEnd = onDeleteSwipeEnd
                    )
                }
            }
        }
    }
}

@Composable
private fun TextEditHeaderBar(
    theme: KeyboardTheme,
    undoDeletedText: String?,
    contentColor: Color,
    fallbackColor: Color,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onRestoreDeletedText: () -> Unit,
    onDismissUndoDeletedText: () -> Unit
) {
    val glassConfig = LocalGlassEffectConfig.current
    val textColor = Color(theme.keyTextColor)
    val iconColor = rememberKeyboardPanelIconColor(theme = theme, glassConfig = glassConfig)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LiquidGlassSurfaceBox(
            onClick = onBack,
            modifier = Modifier.size(38.dp),
            config = glassConfig,
            shape = CircleShape,
            highlightAlpha = 0.30f,
            pressScaleDp = 3.5.dp,
            fallbackColor = fallbackColor
        ) {
            Icon(
                imageVector = Icons.Default.Keyboard,
                contentDescription = keyboardStringResource(R.string.btn_back),
                tint = iconColor,
                modifier = Modifier.size(20.dp)
            )
        }

        if (!undoDeletedText.isNullOrEmpty()) {
            val preview = undoDeletedText.trim().replace('\n', ' ')
            val undoLabel = keyboardStringResource(R.string.undo_delete_action)
            val chipText = if (preview.isNotEmpty()) "$undoLabel: \"$preview\"" else undoLabel

            LiquidGlassSurfaceBox(
                onClick = onRestoreDeletedText,
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp),
                config = glassConfig,
                shape = CircleShape,
                highlightAlpha = 0.30f,
                pressScaleDp = 3.dp,
                fallbackColor = fallbackColor
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = undoLabel,
                        tint = contentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = chipText,
                        color = contentColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            LiquidGlassSurfaceBox(
                onClick = onDismissUndoDeletedText,
                modifier = Modifier.size(36.dp),
                config = glassConfig,
                shape = CircleShape,
                highlightAlpha = 0.28f,
                pressScaleDp = 3.dp,
                fallbackColor = fallbackColor
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = keyboardStringResource(R.string.dismiss_clipboard_suggestion),
                    tint = iconColor,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            Text(
                text = keyboardStringResource(R.string.panel_title_text_edit),
                color = textColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp)
            )

            LiquidGlassSurfaceBox(
                onClick = onUndo,
                modifier = Modifier.size(36.dp),
                config = glassConfig,
                shape = CircleShape,
                highlightAlpha = 0.28f,
                pressScaleDp = 3.dp,
                fallbackColor = fallbackColor
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = keyboardStringResource(R.string.text_edit_undo),
                    tint = iconColor,
                    modifier = Modifier.size(19.dp)
                )
            }

            LiquidGlassSurfaceBox(
                onClick = onRedo,
                modifier = Modifier.size(36.dp),
                config = glassConfig,
                shape = CircleShape,
                highlightAlpha = 0.28f,
                pressScaleDp = 3.dp,
                fallbackColor = fallbackColor
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Redo,
                    contentDescription = keyboardStringResource(R.string.text_edit_redo),
                    tint = iconColor,
                    modifier = Modifier.size(19.dp)
                )
            }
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                color = contentColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TextEditEdgeButton(
    icon: ImageVector,
    contentDescription: String,
    contentColor: Color,
    fallbackColor: Color,
    modifier: Modifier = Modifier,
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
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(22.dp)
        )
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
        handlePointerClick = false,
        modifier = modifier
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
                this.onClick {
                    currentTrigger()
                    true
                }
            }
            .pointerInput(Unit) {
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
                try {
                    waitForUpOrCancellation()
                } finally {
                    job.cancel()
                }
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

/**
 * Botón Delete con las mismas funciones y estilo del teclado principal y el panel de emojis:
 * - Icono outlined en reposo adaptado al brillo/color del fondo y del botón.
 * - Al presionar (y durante repetición o deslizamiento), el icono pasa a relleno y se tinta en rojo.
 * - Borrado inmediato al presionar (carácter/grafema, selección o deshacer autocorrección/swipe).
 * - Repetición acelerada al mantener pulsado (400 ms inicial; 80 ms / 60 ms / 45 ms).
 * - Deslizar a la izquierda para borrar palabras paso a paso y de vuelta a la derecha para restaurarlas.
 * - Al soltar tras deslizar, publica el texto borrado en la barra superior para restaurarlo con un toque.
 */
@Composable
private fun TextEditDeleteButton(
    contentDescription: String,
    restIconColor: Color,
    pressedIconColor: Color,
    fallbackColor: Color,
    modifier: Modifier = Modifier,
    onDelete: () -> Unit,
    onDeleteWord: () -> Unit,
    onDeleteSwipeStart: () -> Unit,
    onDeleteSwipeUndoStep: () -> Unit,
    onDeleteSwipeEnd: () -> Unit
) {
    val glassConfig = LocalGlassEffectConfig.current
    val density = LocalDensity.current
    val triggerDistPx = remember(density) { with(density) { 38.dp.toPx() } }
    val stepDistPx = remember(density) { with(density) { 34.dp.toPx() } }

    val currentOnDelete by rememberUpdatedState(onDelete)
    val currentOnDeleteWord by rememberUpdatedState(onDeleteWord)
    val currentOnDeleteSwipeStart by rememberUpdatedState(onDeleteSwipeStart)
    val currentOnDeleteSwipeUndoStep by rememberUpdatedState(onDeleteSwipeUndoStep)
    val currentOnDeleteSwipeEnd by rememberUpdatedState(onDeleteSwipeEnd)
    val coroutineScope = rememberCoroutineScope()

    var isPressed by remember { mutableStateOf(false) }

    LiquidGlassSurfaceBox(
        onClick = {},
        handlePointerClick = false,
        modifier = modifier
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
                this.onClick {
                    currentOnDelete()
                    true
                }
            }
            .pointerInput(triggerDistPx, stepDistPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    val startX = down.position.x
                    val startY = down.position.y
                    var isSwipeDeletingWord = false
                    var lastDeleteSwipeX = startX
                    isPressed = true

                    currentOnDelete()

                    var repeatJob: Job? = coroutineScope.launch {
                        delay(400L)
                        var count = 0
                        while (true) {
                            count++
                            currentOnDelete()
                            val nextDelay = when {
                                count < 5 -> 80L
                                count < 15 -> 60L
                                else -> 45L
                            }
                            delay(nextDelay)
                        }
                    }

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) break

                            val currentX = change.position.x
                            val dxFromStart = currentX - startX
                            val dyFromStart = change.position.y - startY

                            if (!isSwipeDeletingWord &&
                                dxFromStart < -triggerDistPx &&
                                abs(dxFromStart) > abs(dyFromStart) * 1.3f
                            ) {
                                isSwipeDeletingWord = true
                                repeatJob?.cancel()
                                repeatJob = null
                                lastDeleteSwipeX = currentX
                                change.consume()
                                currentOnDeleteSwipeStart()
                                currentOnDeleteWord()
                            } else if (isSwipeDeletingWord) {
                                change.consume()
                                if (lastDeleteSwipeX - currentX >= stepDistPx) {
                                    lastDeleteSwipeX = currentX
                                    currentOnDeleteWord()
                                } else if (currentX - lastDeleteSwipeX >= stepDistPx) {
                                    lastDeleteSwipeX = currentX
                                    currentOnDeleteSwipeUndoStep()
                                }
                            }
                        }
                    } finally {
                        repeatJob?.cancel()
                        isPressed = false
                        if (isSwipeDeletingWord) {
                            currentOnDeleteSwipeEnd()
                        }
                    }
                }
            },
        config = glassConfig,
        shape = RoundedCornerShape(14.dp),
        highlightAlpha = 0.28f,
        pressScaleDp = 3.dp,
        fallbackColor = fallbackColor
    ) {
        Icon(
            imageVector = if (isPressed) {
                Icons.AutoMirrored.Filled.Backspace
            } else {
                Icons.AutoMirrored.Outlined.Backspace
            },
            contentDescription = null,
            tint = if (isPressed) pressedIconColor else restIconColor,
            modifier = Modifier.size(23.dp)
        )
    }
}

@Preview(name = "Text Edit Panel - Light", widthDp = 390, heightDp = 290, showBackground = true)
@Preview(name = "Text Edit Panel - Dark", widthDp = 390, heightDp = 290, showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewTextEditPanel() {
    val isDark = isSystemInDarkTheme()
    val theme = if (isDark) {
        KeyboardTheme(
            id = "dark",
            backgroundColor = "#121212".toColorInt(),
            keyBackgroundSpecialColor = "#252930".toColorInt(),
            keyBackgroundColor = "#2C2C2C".toColorInt(),
            keyTextColor = android.graphics.Color.WHITE,
            keyboardIconTint = "#E8EAED".toColorInt(),
            keyShiftActiveColor = "#8AB4F8".toColorInt()
        )
    } else {
        KeyboardTheme(
            id = "light",
            backgroundColor = "#F0F2F5".toColorInt(),
            keyBackgroundSpecialColor = "#DCE2EC".toColorInt(),
            keyBackgroundColor = android.graphics.Color.WHITE,
            keyTextColor = android.graphics.Color.BLACK,
            keyboardIconTint = "#5F6368".toColorInt(),
            keyShiftActiveColor = "#1A73E8".toColorInt()
        )
    }

    MantisKeyboardTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(theme.backgroundColor))
        ) {
            TextEditPanelContent(
                theme = theme,
                isSelecting = false,
                hasTextSelection = false,
                undoDeletedText = null,
                onBack = {},
                onToggleSelect = {},
                onMoveCursor = { _, _ -> },
                onMoveLineEdge = {},
                onSelectAll = {},
                onCut = {},
                onCopy = {},
                onPaste = {},
                onUndo = {},
                onRedo = {},
                onRestoreDeletedText = {},
                onDismissUndoDeletedText = {},
                onDelete = {},
                onDeleteWord = {},
                onDeleteSwipeStart = {},
                onDeleteSwipeUndoStep = {},
                onDeleteSwipeEnd = {}
            )
        }
    }
}

@Preview(name = "Text Edit Panel - Selection Active", widthDp = 390, heightDp = 290, showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewTextEditPanelSelecting() {
    val theme = KeyboardTheme(
        id = "dark",
        backgroundColor = "#121212".toColorInt(),
        keyBackgroundSpecialColor = "#252930".toColorInt(),
        keyBackgroundColor = "#2C2C2C".toColorInt(),
        keyTextColor = android.graphics.Color.WHITE,
        keyboardIconTint = "#E8EAED".toColorInt(),
        keyShiftActiveColor = "#8AB4F8".toColorInt()
    )

    MantisKeyboardTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(theme.backgroundColor))
        ) {
            TextEditPanelContent(
                theme = theme,
                isSelecting = true,
                hasTextSelection = true,
                undoDeletedText = null,
                onBack = {},
                onToggleSelect = {},
                onMoveCursor = { _, _ -> },
                onMoveLineEdge = {},
                onSelectAll = {},
                onCut = {},
                onCopy = {},
                onPaste = {},
                onUndo = {},
                onRedo = {},
                onRestoreDeletedText = {},
                onDismissUndoDeletedText = {},
                onDelete = {},
                onDeleteWord = {},
                onDeleteSwipeStart = {},
                onDeleteSwipeUndoStep = {},
                onDeleteSwipeEnd = {}
            )
        }
    }
}
