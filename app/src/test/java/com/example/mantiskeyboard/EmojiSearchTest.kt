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

    @Test
    fun testUnicode18DataJsonLoadedAndFlexibleSchemas() {
        assertTrue("Debe cargar todas las categorías desde emojis.json (10 incluyendo Recientes)", EmojiProvider.categories.size == 10)
        assertTrue("flatGridItems no debe estar vacío", EmojiProvider.flatGridItems.isNotEmpty())
        assertTrue("isLoaded debe quedar en true", EmojiProvider.isLoaded.value)

        // Búsqueda de emojis nuevos (Unicode 16/17/18) presentes en el nuevo emojis.json
        val orca = EmojiProvider.searchEmojis("orca", locale = "es")
        assertTrue("Debe encontrar 'orca' (1FACD)", orca.contains("\uD83E\uDECD"))

        val mariposa = EmojiProvider.searchEmojis("mariposa monarca", locale = "es")
        assertTrue("Debe encontrar 'mariposa monarca' (1FACC)", mariposa.contains("\uD83E\uDECC"))

        val pepinillo = EmojiProvider.searchEmojis("pepinillo", locale = "es")
        assertTrue("Debe encontrar 'pepinillo' (1FADD)", pepinillo.contains("\uD83E\uDEDD"))

        // Verificación de compatibilidad de decodeEmojiDataset con ambos formatos (compact + data + objeto envolvente)
        val compactItems = EmojiProvider.decodeEmojiDataset(
            """[{"hexcode":"1F600","label":"cara sonriendo","unicode":"😀","group":0,"order":1}]"""
        )
        assertEquals("😀", compactItems.single().resolvedUnicode)

        val dataItems = EmojiProvider.decodeEmojiDataset(
            """[{"hexcode":"1FAEB","label":"cara resquebrajándose","emoji":"🫨","text":"","type":1,"group":0,"order":2}]"""
        )
        assertEquals("🫨", dataItems.single().resolvedUnicode)

        val wrappedItems = EmojiProvider.decodeEmojiDataset(
            """{"version":"18.0","emojis":[{"hexcode":"1F44B","label":"mano saludando","emoji":"👋","group":1,"order":1}]}"""
        )
        assertEquals("👋", wrappedItems.single().resolvedUnicode)
    }

    @Test
    fun testUnsupportedEmojiFilteringAndDynamicUnlock() {
        val pepinillo = "\uD83E\uDEDD" // 🫝 Unicode 18.0
        val initialVersion = EmojiProvider.catalogVersion.value
        try {
            // Simula que ni el sistema ni emoji2 soportan Unicode 18 todavía
            EmojiProvider.setEmojiSupportEvaluatorForTest { emoji -> emoji != pepinillo }

            assertFalse("Pepinillo debe filtrarse si ni sistema ni emoji2 lo soportan", EmojiProvider.isEmojiSupported(pepinillo))
            assertFalse(
                "El grid no debe contener emojis no soportados",
                EmojiProvider.flatGridItems.any { it is EmojiProvider.EmojiGridItem.Emoji && it.code == pepinillo }
            )
            assertFalse(
                "La búsqueda no debe devolver emojis no soportados",
                EmojiProvider.searchEmojis("pepinillo", locale = "es").contains(pepinillo)
            )
            assertFalse(
                "La búsqueda contextual no debe devolver emojis no soportados",
                EmojiProvider.searchContextualEmojis("pepinillo", locale = "es", limit = 3).contains(pepinillo)
            )
            assertTrue("catalogVersion debe incrementarse al reconstruir catálogo", EmojiProvider.catalogVersion.value > initialVersion)

            // Simula que emoji2 descarga una fuente con soporte para Unicode 18
            EmojiProvider.setEmojiSupportEvaluatorForTest { true }

            assertTrue("Pepinillo debe desbloquearse cuando emoji2 lo soporta", EmojiProvider.isEmojiSupported(pepinillo))
            assertTrue(
                "El grid debe mostrar pepinillo al desbloquearse",
                EmojiProvider.flatGridItems.any { it is EmojiProvider.EmojiGridItem.Emoji && it.code == pepinillo }
            )
            assertTrue(
                "La búsqueda debe devolver pepinillo al desbloquearse",
                EmojiProvider.searchEmojis("pepinillo", locale = "es").contains(pepinillo)
            )
        } finally {
            EmojiProvider.setEmojiSupportEvaluatorForTest(null)
        }
    }

    @Test
    fun testContextualEmojiRespectsStickyVariantAndFallsBackIfUnsupported() {
        val basePolice = EmojiProvider.searchContextualEmojis("policia", locale = "es", limit = 1).single()
        val canonical = EmojiProvider.getCanonicalEmoji(basePolice)
        val malePolice = EmojiProvider.getGenderedVariant(canonical, genderIndex = 1)
        val darkMalePolice = EmojiProvider.applySkinTone(malePolice, "\uD83C\uDFFE")

        assertNotEquals("Debe existir una variante masculina con tono de piel distinto al base", basePolice, darkMalePolice)

        val stickyMap = mapOf(canonical to darkMalePolice)
        val resolved = EmojiProvider.searchContextualEmojis(
            query = "policia",
            locale = "es",
            limit = 1,
            stickyVariants = stickyMap
        )
        assertEquals(listOf(darkMalePolice), resolved)

        // También debe resolver cuando se consulta desde cualquier miembro de la familia
        assertEquals(darkMalePolice, EmojiProvider.resolvePreferredVariant(malePolice, stickyMap))
        assertEquals(basePolice, EmojiProvider.resolvePreferredVariant(basePolice, emptyMap()))

        // Si el dispositivo no soporta la variante combinada guardada, debe hacer fallback seguro al emoji base
        try {
            EmojiProvider.setEmojiSupportEvaluatorForTest { emoji -> emoji != darkMalePolice }
            val fallback = EmojiProvider.searchContextualEmojis(
                query = "policia",
                locale = "es",
                limit = 1,
                stickyVariants = stickyMap
            )
            assertEquals(listOf(basePolice), fallback)
        } finally {
            EmojiProvider.setEmojiSupportEvaluatorForTest(null)
        }
    }

    @Test
    fun testMoyaiPresentInObjetosCategoryAndSearchable() {
        val moyai = "\uD83D\uDDFF" // 🗿
        val objetosCategory = EmojiProvider.categories.firstOrNull { it.name == "Objetos" }
        assertNotNull("Debe existir la categoría Objetos", objetosCategory)
        assertTrue("El emoji 🗿 debe estar incluido en la categoría Objetos", objetosCategory!!.emojis.contains(moyai))
        assertTrue(
            "El emoji 🗿 debe aparecer en flatGridItems bajo Objetos",
            EmojiProvider.flatGridItems.any { it is EmojiProvider.EmojiGridItem.Emoji && it.code == moyai && it.category == "Objetos" }
        )
        assertTrue("Buscar 'moyai' debe encontrar 🗿", EmojiProvider.searchEmojis("moyai", locale = "es").contains(moyai))
        assertTrue("Buscar 'cara de piedra' debe encontrar 🗿", EmojiProvider.searchEmojis("cara de piedra", locale = "es").contains(moyai))
    }
}
