package com.example.mantiskeyboard

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.emoji2.text.DefaultEmojiCompatConfig
import androidx.emoji2.text.EmojiCompat
import com.example.mantiskeyboard.data.repository.EmojiProvider
import com.example.mantiskeyboard.data.repository.ThemeUtils
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltAndroidApp
class MantisKeyboardApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()

        initEmojiCompat()

        // Inicialización asíncrona de EmojiProvider y aplicación del idioma de la app
        applicationScope.launch(Dispatchers.IO) {
            if (EmojiCompat.isConfigured()) {
                runCatching { EmojiCompat.get().load() }
            }
            EmojiProvider.initialize(this@MantisKeyboardApplication)
            val appLang = ThemeUtils.getDataStore(this@MantisKeyboardApplication).data.first()[ThemeUtils.APP_LANGUAGE] ?: "es"
            ThemeUtils.cachedAppLanguage = appLang
            if (appLang.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(appLang))
                }
            }
        }
    }

    private fun initEmojiCompat() {
        if (EmojiCompat.isConfigured()) return
        val config = try {
            DefaultEmojiCompatConfig.create(this)
        } catch (_: Throwable) {
            null
        } ?: return

        config
            .setMetadataLoadStrategy(EmojiCompat.LOAD_STRATEGY_MANUAL)
            .setUseAfterUpdatableSystemFonts(true)

        val compat = EmojiCompat.init(config)
        compat.registerInitCallback(object : EmojiCompat.InitCallback() {
            override fun onInitialized() {
                applicationScope.launch(Dispatchers.Default) {
                    EmojiProvider.onEmojiCompatInitialized()
                }
            }
        })
    }
}