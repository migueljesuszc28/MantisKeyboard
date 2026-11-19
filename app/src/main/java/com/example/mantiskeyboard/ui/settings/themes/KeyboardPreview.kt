package com.example.mantiskeyboard.ui.settings.themes

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.mantiskeyboard.data.repository.ThemeUtils
import android.view.ViewGroup
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.datastore.preferences.core.emptyPreferences
import com.example.mantiskeyboard.data.repository.KeyboardTheme
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardView
import com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
@Composable
fun KeyboardPreview(
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
    onKeyClick: ((KeyboardLayoutEngine.Key) -> Unit)? = null
) {
    val context = LocalContext.current
    val prefs by ThemeUtils.getDataStore(context).data.collectAsState(initial = emptyPreferences())
    val layoutType = ThemeUtils.getLayoutType(prefs)
    val numberRowMode = ThemeUtils.getNumberRowMode(prefs)
    val showNumberRow = (numberRowMode == ThemeUtils.NUMBER_ROW_ALWAYS)
    val bottomOffset = prefs[ThemeUtils.KEYBOARD_BOTTOM_OFFSET] ?: 0
    val animatedBgColor by animateColorAsState(
        targetValue = androidx.compose.ui.graphics.Color(theme.backgroundColor),
        animationSpec = tween(180),
        label = "keyboard_preview_bg"
    )
    val animatedTextColor by animateColorAsState(
        targetValue = androidx.compose.ui.graphics.Color(theme.keyTextColor).copy(alpha = 0.6f),
        animationSpec = tween(180),
        label = "keyboard_preview_label"
    )

    var backgroundImage by remember(theme.backgroundImageUri) { mutableStateOf<Bitmap?>(null) }
    var backgroundBlurImage by remember(theme.backgroundImageUri, theme.backgroundBlur) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(theme.backgroundImageUri, theme.backgroundBlur) {
        if (theme.backgroundImageUri != null) {
            withContext(Dispatchers.IO) {
                try {
                    val uri = Uri.parse(theme.backgroundImageUri)
                    val inputStream = context.contentResolver.openInputStream(uri)
                    val original = BitmapFactory.decodeStream(inputStream)
                    backgroundImage = original
                    backgroundBlurImage = if (theme.backgroundBlur > 0) ThemeUtils.blurBitmap(original, theme.backgroundBlur) else null
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        } else {
            backgroundImage = null
            backgroundBlurImage = null
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(animatedBgColor)
    ) {
        // Continuous Background Image Layer (GBoard style)
        val img = backgroundBlurImage ?: backgroundImage
        if (img != null) {
            Image(
                bitmap = img.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .matchParentSize()
                    .alpha(theme.backgroundOpacity),
                contentScale = ContentScale.Crop
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            // Mock Suggestions Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Mantis", color = animatedTextColor)
                    Text("Keyboard", color = animatedTextColor)
                    Text("Preview", color = animatedTextColor)
                }
            }

            // Keyboard Keys
            AndroidView(
                factory = { ctx ->
                    KeyboardView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                        this.layoutType = layoutType
                        this.showNumberRow = showNumberRow
                        listener = object : KeyboardView.Listener {
                            override fun onChar(text: String) {}
                            override fun onDelete() {}
                            override fun onEnter() {}
                            override fun onLongPressSelect(char: String) {}
                            override fun onSymbolPageChange(page: String) {}
                            override fun onKeyClick(key: KeyboardLayoutEngine.Key) {
                                onKeyClick?.invoke(key)
                            }
                        }
                    }
                },
                update = { view ->
                    if (view.keyboardTheme?.copy(name = theme.name) != theme) {
                        view.keyboardTheme = theme
                        view.drawBackground = false
                    }
                    if (view.layoutType != layoutType) {
                        view.layoutType = layoutType
                    }
                    if (view.showNumberRow != showNumberRow) {
                        view.showNumberRow = showNumberRow
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            
            if (bottomOffset > 0) {
                Spacer(modifier = Modifier.height(bottomOffset.dp))
            }
        }
    }
}
