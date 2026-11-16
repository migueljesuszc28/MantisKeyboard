package com.example.mantiskeyboard

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.data.repository.EmojiProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class EmojiSearchTest {

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        EmojiProvider.initialize(context)
    }

    @Test
    fun testNormalizeText() {
        println("Categories count: ${EmojiProvider.categories.size}")
        assertEquals("mexico", EmojiProvider.normalizeText("México"))
        assertEquals("espana", EmojiProvider.normalizeText("España"))
        assertEquals("peru", EmojiProvider.normalizeText("Perú"))
        assertEquals("bandera espana", EmojiProvider.normalizeText("Bandera: España"))
    }

    @Test
    fun testSearchGorila() {
        val results = EmojiProvider.searchEmojis("gorila")
        assertTrue("Debe encontrar el emoji de gorila", results.contains("🦍"))
    }

    @Test
    @Ignore("Omitido por solicitud del usuario")
    fun testSearchFlagsByCountryName() {
        val mexicoResults = EmojiProvider.searchEmojis("mexico")
        assertTrue("Búsqueda 'mexico' debe retornar la bandera de México 🇲🇽", mexicoResults.contains("🇲🇽"))
    }

    @Test
    fun testSearchGeneralTerms() {
        val corazonResults = EmojiProvider.searchEmojis("corazon")
        assertTrue("Búsqueda 'corazon' sin tilde debe retornar corazón", corazonResults.any { it.contains("❤") || it.contains("💖") || it.contains("♥") })

        val perroResults = EmojiProvider.searchEmojis("perro")
        assertTrue("Búsqueda 'perro' debe retornar emoji de perro 🐶", perroResults.contains("🐶"))

        val gatoResults = EmojiProvider.searchEmojis("gato")
        assertTrue("Búsqueda 'gato' debe retornar emoji de gato 🐱", gatoResults.contains("🐱"))

        val pizzaResults = EmojiProvider.searchEmojis("pizza")
        assertTrue("Búsqueda 'pizza' debe retornar emoji de pizza 🍕", pizzaResults.contains("🍕"))
    }

    @Test
    fun testSearchContextualEmojis() {
        val perroContextual = EmojiProvider.searchContextualEmojis("perro", locale = "es", limit = 2)
        assertTrue("Búsqueda contextual O(1) para 'perro' debe contener 🐶", perroContextual.contains("🐶"))

        val corazonContextual = EmojiProvider.searchContextualEmojis("corazon", locale = "es", limit = 1)
        assertTrue("Búsqueda contextual O(1) para 'corazon' sin tilde debe retornar un corazón", corazonContextual.isNotEmpty())

        assertTrue("Query muy corto debe retornar vacío", EmojiProvider.searchContextualEmojis("a").isEmpty())
    }

    @Test
    fun testSearchEnglishAndBilingualFallback() {
        val dogEn = EmojiProvider.searchEmojis("dog", locale = "en")
        assertTrue("Búsqueda en inglés 'dog' debe retornar 🐶", dogEn.contains("🐶"))

        val coffeeFallback = EmojiProvider.searchEmojis("coffee", locale = "es")
        assertTrue("Búsqueda en inglés 'coffee' con locale 'es' debe encontrar ☕ por fallback bilingüe", coffeeFallback.any { it.startsWith("☕") })

        val spanishFallbackInEn = EmojiProvider.searchEmojis("perro", locale = "en")
        assertTrue("Búsqueda en español 'perro' con locale 'en' debe encontrar 🐶 por fallback bilingüe", spanishFallbackInEn.contains("🐶"))
    }

    @Test
    fun testSearchPlurals() {
        val perros = EmojiProvider.searchEmojis("perros", locale = "es")
        assertTrue("Plural 'perros' debe encontrar 🐶", perros.contains("🐶"))

        val flores = EmojiProvider.searchEmojis("flores", locale = "es")
        assertTrue("Plural 'flores' debe encontrar 🌸 o 🌹", flores.any { it == "🌸" || it == "🌹" || it == "💐" || it == "🌻" })

        val dogs = EmojiProvider.searchEmojis("dogs", locale = "en")
        assertTrue("Plural 'dogs' debe encontrar 🐶", dogs.contains("🐶"))

        val parties = EmojiProvider.searchEmojis("parties", locale = "en")
        assertTrue("Plural 'parties' debe encontrar 🎉", parties.contains("🎉"))
    }

    @Test
    fun testSearchEmoticons() {
        val heartEmoticon = EmojiProvider.searchEmojis("<3", locale = "es")
        assertTrue("Emoticono '<3' debe encontrar algún corazón", heartEmoticon.any { it.contains("❤") || it.contains("💖") || it.contains("♥") })

        val smileEmoticon = EmojiProvider.searchEmojis(":)", locale = "es")
        assertTrue("Emoticono ':)' debe retornar caras sonrientes", smileEmoticon.isNotEmpty())
    }

    @Test
    fun testSearchSlang() {
        val jaja = EmojiProvider.searchEmojis("jaja", locale = "es")
        assertTrue("Slang 'jaja' debe encontrar 😂 o 🤣", jaja.contains("😂") || jaja.contains("🤣"))

        val lol = EmojiProvider.searchEmojis("lol", locale = "en")
        assertTrue("Slang 'lol' debe encontrar 😂 o 🤣", lol.contains("😂") || lol.contains("🤣"))
    }

    @Test
    fun testSearchContextualIsolationAndEn() {
        val dogEn = EmojiProvider.searchContextualEmojis("dog", locale = "en", limit = 2)
        assertTrue("Búsqueda contextual en inglés 'dog' debe contener 🐶", dogEn.contains("🐶"))

        val sonEs = EmojiProvider.searchContextualEmojis("son", locale = "es", limit = 3)
        assertFalse(
            "La palabra española 'son' no debe sugerir el emoji inglés 'son' (👦) cuando locale es 'es'",
            sonEs.contains("👦")
        )
    }
}
