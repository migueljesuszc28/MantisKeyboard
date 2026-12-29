package com.example.mantiskeyboard.ui.keyboard.panels

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.example.mantiskeyboard.R
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.data.repository.ThemeUtils.getKeyboardString
import com.example.mantiskeyboard.logic.managers.ClipboardHistoryManager
import com.example.mantiskeyboard.logic.managers.ClipboardItem
import com.example.mantiskeyboard.logic.managers.FeedbackManager
import com.example.mantiskeyboard.ui.component.LocalAppBackdrop
import com.example.mantiskeyboard.ui.component.LocalGlassEffectConfig
import com.example.mantiskeyboard.ui.keyboard.components.PanelHeader
import com.example.mantiskeyboard.ui.keyboard.components.bounceClick
import com.example.mantiskeyboard.ui.keyboard.components.rememberKeyBorderStroke
import com.example.mantiskeyboard.viewmodel.ClipboardMenuAnchor
import com.example.mantiskeyboard.viewmodel.KeyboardViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private class ClipboardCoordsRef {
    var coords: LayoutCoordinates? = null
}

@Composable
fun ClipboardPanel(
    history: List<ClipboardItem>, 
    onItemSelected: (ClipboardItem) -> Unit, 
    onLongPress: (ClipboardItem) -> Unit,
    onLongPressWithAnchor: ((ClipboardItem, ClipboardMenuAnchor) -> Unit)? = null,
    onBack: () -> Unit, 
    theme: KeyboardTheme,
    viewModel: KeyboardViewModel? = null,
    bottomOffset: Int = 0,
    navBarBottomDp: Int = 0,
    isInlineSlot: Boolean = false
) {
    val context = LocalContext.current
    val currentLocaleFlow = remember(viewModel) { viewModel?.currentLocale ?: MutableStateFlow("es") }
    val currentLocale by currentLocaleFlow.collectAsState("es")
    val editingClipboardItemFlow = remember(viewModel) { viewModel?.editingClipboardItem ?: MutableStateFlow(null) }
    val clipboardEditTextFlow = remember(viewModel) { viewModel?.clipboardEditText ?: MutableStateFlow("") }
    val clipboardEditCursorFlow = remember(viewModel) { viewModel?.clipboardEditCursor ?: MutableStateFlow(0) }
    val editingClipboardItem by editingClipboardItemFlow.collectAsState()
    val clipboardEditText by clipboardEditTextFlow.collectAsState()
    val clipboardEditCursor by clipboardEditCursorFlow.collectAsState()

    val lastInlineRef = remember {
        object {
            var text: String = clipboardEditText
            var cursor: Int = clipboardEditCursor
        }
    }
    if (editingClipboardItem != null) {
        lastInlineRef.text = clipboardEditText
        lastInlineRef.cursor = clipboardEditCursor
    }
    val lastInlineText = lastInlineRef.text
    val lastInlineCursor = lastInlineRef.cursor

    LaunchedEffect(Unit) {
        val pruned = withContext(Dispatchers.IO) {
            ClipboardHistoryManager.cleanUpExpiredItems(context)
        }
        if (pruned) {
            (context as? com.example.mantiskeyboard.service.KeyboardService)
                ?.refreshClipboardHistory(triggerSuggestionsUpdate = false)
        }
    }

    val parentBackdrop = LocalAppBackdrop.current
    val scrollBackdrop = rememberLayerBackdrop()
    val combinedBackdrop = rememberCombinedBackdrop(parentBackdrop, scrollBackdrop)
    val baseGlassConfig = LocalGlassEffectConfig.current
    val isGlassTheme = theme.id == "glass"
    val isDark = Color(theme.keyTextColor).luminance() > 0.5f
    val glassConfig = remember(theme, baseGlassConfig) {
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
            textColor = Color(theme.keyboardIconTint)
        )
    }

    val baseThemeColor = remember(theme) {
        val bg = Color(theme.backgroundColor)
        if (bg != Color.Transparent && bg.alpha > 0.05f) {
            bg
        } else {
            if (isDark) Color(0xFF101216) else Color(0xFFF2F2F7)
        }
    }
    val topShadowMaskBrush = remember(baseThemeColor) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to baseThemeColor.copy(alpha = 0.15f),
                0.6f to baseThemeColor.copy(alpha = 0.05f),
                1.0f to Color.Transparent
            )
        )
    }
    val bottomShadowMaskBrush = remember(baseThemeColor) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Transparent,
                0.4f to baseThemeColor.copy(alpha = 0.05f),
                1.0f to baseThemeColor.copy(alpha = 0.15f)
            )
        )
    }

    val borderStroke = rememberKeyBorderStroke(theme)
    val baseColor = Color(theme.keyBackgroundColor)
    val cardColor = if (baseColor.alpha == 0f || baseColor == Color.Transparent) {
        Color.Transparent
    } else {
        baseColor.copy(alpha = (baseColor.alpha * theme.keysOpacity).coerceIn(0f, 1f))
    }
    val cardElevation = if (cardColor == Color.Transparent || theme.id == "glass") 0.dp else 2.dp

    val topPadding = 52.dp
    val bottomPadding = (70 + bottomOffset + navBarBottomDp).dp

    CompositionLocalProvider(
        LocalGlassEffectConfig provides glassConfig
    ) {
        AnimatedContent(
            targetState = (editingClipboardItem != null || isInlineSlot) && viewModel != null,
            transitionSpec = {
                val springSpec = spring<Float>(dampingRatio = 0.85f, stiffness = 540f)
                val offsetSpring = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.86f, stiffness = 540f)
                if (targetState) {
                    (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.94f, animationSpec = springSpec) +
                        slideInVertically(initialOffsetY = { -it / 10 }, animationSpec = offsetSpring))
                        .togetherWith(fadeOut(tween(120)))
                } else {
                    fadeIn(tween(180, easing = FastOutSlowInEasing))
                        .togetherWith(
                            fadeOut(tween(130)) +
                                scaleOut(targetScale = 0.95f, animationSpec = tween(130))
                        )
                }
            },
            label = "clipboard_inline_editor_transition"
        ) { isEditingInline ->
            if (isEditingInline && viewModel != null) {
                ClipboardInlineEditor(
                    text = if (editingClipboardItem != null) clipboardEditText else lastInlineText,
                    cursorOffset = if (editingClipboardItem != null) clipboardEditCursor else lastInlineCursor,
                    locale = currentLocale,
                    theme = theme,
                    cardColor = cardColor,
                    borderStroke = borderStroke,
                    cardElevation = cardElevation,
                    onCursorPositionChange = { offset -> viewModel.setClipboardEditCursor(offset) }
                )
            } else {
                CompositionLocalProvider(
                    LocalAppBackdrop provides if (glassConfig.globalEnabled) combinedBackdrop else parentBackdrop
                ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Transparent)
                ) {
                    // Capa del Backdrop registrada para capturar y difuminar dinámicamente las tarjetas al hacer scroll
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (com.example.mantiskeyboard.ui.component.canRecordGlassBackdrop(glassConfig)) {
                                    Modifier.layerBackdrop(scrollBackdrop)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                    AnimatedContent(
                        targetState = history.isEmpty(),
                        transitionSpec = {
                            fadeIn(tween(180, easing = FastOutSlowInEasing))
                                .togetherWith(fadeOut(tween(130)))
                        },
                        label = "clipboard_empty_or_grid"
                    ) { isEmpty ->
                        if (isEmpty) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = topPadding, bottom = bottomPadding),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = context.getKeyboardString(R.string.clip_empty, currentLocale),
                                    color = Color(theme.keyTextColor).copy(alpha = 0.7f),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        } else {
                            val sortedHistory = remember(history) {
                                history.sortedWith(
                                    compareByDescending<ClipboardItem> { it.isPinned }
                                        .thenByDescending { it.timestamp }
                                )
                            }
                            val gridCoordsRef = remember { ClipboardCoordsRef() }
                            LazyVerticalStaggeredGrid(
                                columns = StaggeredGridCells.Fixed(2),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { gridCoordsRef.coords = it },
                                contentPadding = PaddingValues(
                                    start = 12.dp,
                                    end = 12.dp,
                                    top = topPadding,
                                    bottom = bottomPadding
                                ),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalItemSpacing = 8.dp
                            ) {
                                items(
                                    items = sortedHistory,
                                    key = { "${it.timestamp}_${it.imageUri.orEmpty()}_${it.text.hashCode()}_${it.text.length}" },
                                    contentType = { if (it.isImage) "image" else "text" }
                                ) { item ->
                                    val cardShape = remember { RoundedCornerShape(16.dp) }
                                    val itemCoordsRef = remember { ClipboardCoordsRef() }
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .wrapContentHeight()
                                            .onGloballyPositioned { itemCoordsRef.coords = it }
                                            .animateItem(
                                                placementSpec = spring(
                                                    dampingRatio = 0.80f,
                                                    stiffness = 500f
                                                )
                                            )
                                            .bounceClick(
                                                onClick = {
                                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.KEY_CLICK)
                                                    onItemSelected(item)
                                                },
                                                onLongClick = {
                                                    FeedbackManager.triggerFeedback(context, FeedbackManager.HapticType.LONG_PRESS)
                                                    val itemBounds = itemCoordsRef.coords
                                                        ?.takeIf { it.isAttached }
                                                        ?.boundsInRoot()
                                                    val gridBounds = gridCoordsRef.coords
                                                        ?.takeIf { it.isAttached }
                                                        ?.boundsInRoot()
                                                    val isOnRight = if (itemBounds != null && gridBounds != null) {
                                                        itemBounds.center.x >= gridBounds.center.x
                                                    } else {
                                                        true
                                                    }
                                                    val callback = onLongPressWithAnchor
                                                    if (callback != null) {
                                                        callback(item, ClipboardMenuAnchor(itemBounds, isOnRight))
                                                    } else {
                                                        onLongPress(item)
                                                    }
                                                }
                                            ),
                                    color = cardColor,
                                    shape = cardShape,
                                    border = borderStroke,
                                    tonalElevation = cardElevation
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp)
                                    ) {
                                        if (item.isImage && !item.imageUri.isNullOrEmpty()) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                ClipboardImageThumbnail(
                                                    imageUriString = item.imageUri,
                                                    modifier = Modifier.clip(RoundedCornerShape(10.dp))
                                                )
                                                if (item.text.isNotBlank()) {
                                                    Spacer(Modifier.height(6.dp))
                                                    Text(
                                                        text = item.text,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                        color = Color(theme.keyTextColor),
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                }
                                            }
                                        } else {
                                            Text(
                                                text = item.text,
                                                maxLines = 6,
                                                overflow = TextOverflow.Ellipsis,
                                                color = Color(theme.keyTextColor),
                                                style = MaterialTheme.typography.bodyMedium,
                                                modifier = Modifier.padding(end = if (item.isPinned) 16.dp else 0.dp)
                                            )
                                        }

                                        if (item.isPinned) {
                                            Icon(
                                                Icons.Default.PushPin,
                                                contentDescription = null,
                                                tint = Color(theme.keyboardIconTint),
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .align(Alignment.TopEnd)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }

                val totalBottomHazeHeight = (bottomOffset + navBarBottomDp + 16).dp
                if (totalBottomHazeHeight > 0.dp) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(totalBottomHazeHeight)
                            .background(bottomShadowMaskBrush)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { /* Absorbe toques */ }
                    )
                }

                // Máscara de Sombra discreta superior para suavizar el scroll debajo del encabezado flotante
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(58.dp)
                        .background(topShadowMaskBrush)
                )

                // Encabezado flotante con botón Atrás y título "Portapapeles"
                PanelHeader(
                    title = context.getKeyboardString(R.string.panel_title_clipboard, currentLocale),
                    theme = theme,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(start = 8.dp, end = 8.dp, top = 4.dp),
                    glassConfig = glassConfig,
                    onBack = onBack
                )
            }
        }
        }
    }
}
}

@Composable
private fun ClipboardInlineEditor(
    text: String,
    cursorOffset: Int,
    locale: String,
    theme: KeyboardTheme,
    cardColor: Color,
    borderStroke: BorderStroke?,
    cardElevation: Dp,
    onCursorPositionChange: (Int) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    val textColor = Color(theme.keyTextColor)
    val cursorColor = Color(theme.keyboardIconTint).let {
        if (it.alpha < 0.1f) textColor else it
    }
    val effectiveBorder = borderStroke ?: BorderStroke(1.dp, textColor.copy(alpha = 0.16f))

    val cursorAlpha = remember { Animatable(1f) }
    LaunchedEffect(text, cursorOffset) {
        while (isActive) {
            cursorAlpha.snapTo(1f)
            delay(530L)
            cursorAlpha.snapTo(0f)
            delay(530L)
        }
    }

    LaunchedEffect(text, cursorOffset, textLayoutResult) {
        val layout = textLayoutResult ?: return@LaunchedEffect
        val safeOffset = cursorOffset.coerceIn(0, text.length)
        val cursorRect = layout.getCursorRect(safeOffset)
        val viewportHeight = scrollState.viewportSize
        if (viewportHeight > 0) {
            val marginPx = with(density) { 8.dp.toPx() }
            val topTarget = (cursorRect.top - marginPx).toInt().coerceAtLeast(0)
            val bottomTarget = (cursorRect.bottom + marginPx - viewportHeight).toInt().coerceAtLeast(0)
            if (cursorRect.top - marginPx < scrollState.value) {
                scrollState.animateScrollTo(topTarget)
            } else if (cursorRect.bottom + marginPx > scrollState.value + viewportHeight) {
                scrollState.animateScrollTo(bottomTarget)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = cardColor,
            shape = RoundedCornerShape(18.dp),
            border = effectiveBorder,
            tonalElevation = cardElevation
        ) {
            val currentOnCursorPositionChange by rememberUpdatedState(onCursorPositionChange)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .pointerInput(Unit) {
                        detectTapGestures { pos ->
                            val layout = textLayoutResult ?: return@detectTapGestures
                            val offset = layout.getOffsetForPosition(pos)
                            currentOnCursorPositionChange(offset)
                        }
                    }
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = context.getKeyboardString(R.string.menu_edit, locale),
                        color = textColor.copy(alpha = 0.45f),
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 15.sp,
                        lineHeight = 21.sp
                    )
                }
                Text(
                    text = text,
                    color = textColor,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    onTextLayout = { textLayoutResult = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 96.dp)
                        .drawWithContent {
                            drawContent()
                            if (cursorAlpha.value > 0.5f) {
                                val layout = textLayoutResult
                                val safeOffset = cursorOffset.coerceIn(0, text.length)
                                val rect = layout?.getCursorRect(safeOffset)
                                if (rect != null) {
                                    val strokeWidth = 2.dp.toPx()
                                    val maxX = (size.width - strokeWidth / 2f).coerceAtLeast(strokeWidth / 2f)
                                    val x = rect.left.coerceIn(strokeWidth / 2f, maxX)
                                    drawLine(
                                        color = cursorColor,
                                        start = Offset(x, rect.top),
                                        end = Offset(x, rect.bottom),
                                        strokeWidth = strokeWidth
                                    )
                                }
                            }
                        }
                )
            }
        }
    }
}

object ClipboardThumbnailCache {
    private const val MAX_CACHE_BYTES = 4 * 1024 * 1024 // 4 MiB
    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.allocationByteCount.coerceAtLeast(1)
        }
    }

    fun get(key: String): Bitmap? = cache.get(key)?.takeUnless { it.isRecycled }

    fun put(key: String, bitmap: Bitmap) {
        if (!bitmap.isRecycled) {
            cache.put(key, bitmap)
        }
    }

    fun clear() {
        cache.evictAll()
    }
}

internal fun loadOrDecodeClipboardThumbnail(
    context: Context,
    imageUriString: String,
    targetMaxDim: Int = 360,
    cacheKeyPrefix: String = "",
    bitmapConfig: Bitmap.Config = Bitmap.Config.RGB_565,
    minSampleSize: Int = 2
): Bitmap? {
    val cacheKey = if (cacheKeyPrefix.isEmpty()) imageUriString else "$cacheKeyPrefix$imageUriString"
    ClipboardThumbnailCache.get(cacheKey)?.let { return it }

    val decoded = try {
        val uri = imageUriString.toUri()
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        context.contentResolver.openInputStream(uri)?.use { inputStream ->
            BitmapFactory.decodeStream(inputStream, null, boundsOptions)
        }

        var sampleSize = 1
        val w = boundsOptions.outWidth
        val h = boundsOptions.outHeight
        if (w > targetMaxDim || h > targetMaxDim) {
            val halfW = w / 2
            val halfH = h / 2
            while ((halfW / sampleSize) >= targetMaxDim || (halfH / sampleSize) >= targetMaxDim) {
                sampleSize *= 2
            }
        }

        context.contentResolver.openInputStream(uri)?.use { inputStream ->
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize.coerceAtLeast(minSampleSize)
                inPreferredConfig = bitmapConfig
            }
            BitmapFactory.decodeStream(inputStream, null, decodeOptions)
        }
    } catch (_: Exception) {
        null
    }

    if (decoded != null) {
        ClipboardThumbnailCache.put(cacheKey, decoded)
    }
    return decoded
}

@Composable
fun rememberClipboardThumbnailBitmap(
    imageUriString: String,
    targetMaxDim: Int = 360,
    cacheKeyPrefix: String = "",
    bitmapConfig: Bitmap.Config = Bitmap.Config.RGB_565,
    minSampleSize: Int = 2
): Bitmap? {
    val context = LocalContext.current
    val cacheKey = if (cacheKeyPrefix.isEmpty()) imageUriString else "$cacheKeyPrefix$imageUriString"
    var bitmap by remember(cacheKey) { mutableStateOf(ClipboardThumbnailCache.get(cacheKey)) }

    LaunchedEffect(cacheKey, targetMaxDim, bitmapConfig, minSampleSize) {
        val cached = ClipboardThumbnailCache.get(cacheKey)
        if (cached != null) {
            bitmap = cached
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            loadOrDecodeClipboardThumbnail(
                context = context,
                imageUriString = imageUriString,
                targetMaxDim = targetMaxDim,
                cacheKeyPrefix = cacheKeyPrefix,
                bitmapConfig = bitmapConfig,
                minSampleSize = minSampleSize
            )
        }
        if (decoded != null) {
            bitmap = decoded
        }
    }

    return bitmap
}

@Composable
fun ClipboardImageThumbnail(imageUriString: String, modifier: Modifier = Modifier) {
    val bitmap = rememberClipboardThumbnailBitmap(imageUriString = imageUriString)

    Crossfade(
        targetState = bitmap,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "clipboard_thumbnail_crossfade"
    ) { loadedBitmap ->
        val imageBitmap = remember(loadedBitmap) {
            if (loadedBitmap != null && !loadedBitmap.isRecycled) loadedBitmap.asImageBitmap() else null
        }
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier
                    .fillMaxWidth()
                    .height(90.dp)
            )
        } else {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .height(90.dp)
                    .background(Color.Gray.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Image, contentDescription = null, tint = Color.Gray)
            }
        }
    }
}
