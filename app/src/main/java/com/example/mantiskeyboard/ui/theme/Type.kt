package com.example.mantiskeyboard.ui.theme

import android.graphics.Typeface
import androidx.compose.material3.Typography
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.mantiskeyboard.data.repository.ThemeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import com.example.mantiskeyboard.R
import java.io.File

// Definimos la familia de fuentes usando el recurso XML
val NunitoFontFamily = FontFamily(
    Font(R.font.nunito)
)

// Función para obtener la tipografía dinámica
@Composable
fun getTypography(): Typography {
    val context = LocalContext.current
    val dataStore = ThemeUtils.getDataStore(context)

    val fontPathFlow = remember { dataStore.data.map { it[ThemeUtils.CUSTOM_FONT_PATH] ?: "system" } }
    val fontPath by fontPathFlow.collectAsState("system")

    val customTypeface by produceState<Typeface?>(initialValue = null, key1 = fontPath) {
        value = if (fontPath == "nunito" || fontPath == "system") {
            null
        } else {
            withContext(Dispatchers.IO) {
                try {
                    val file = File(fontPath)
                    if (file.exists() && file.length() > 0) {
                        Typeface.createFromFile(file)
                    } else {
                        null
                    }
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    val family = remember(fontPath, customTypeface) {
        when (fontPath) {
            "nunito" -> NunitoFontFamily
            "system" -> FontFamily.Default
            else -> customTypeface?.let { FontFamily(it) } ?: FontFamily.Default
        }
    }

    return remember(family) {
        Typography(
            displayLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 57.sp),
            displayMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 45.sp),
            displaySmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 36.sp),
            headlineLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 32.sp),
            headlineMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 28.sp),
            headlineSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 24.sp),
            titleLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 22.sp),
            titleMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 16.sp),
            titleSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 14.sp),
            bodyLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.5.sp),
            bodyMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 14.sp),
            bodySmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 12.sp),
            labelLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 14.sp),
            labelMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 12.sp),
            labelSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 11.sp)
        )
    }
}