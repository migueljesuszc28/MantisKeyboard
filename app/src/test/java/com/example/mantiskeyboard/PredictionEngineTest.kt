package com.example.mantiskeyboard

import android.content.Context
import android.graphics.PointF
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.logic.engine.TouchPoint
import com.example.mantiskeyboard.logic.engine.WordSanitizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class PredictionEngineTest {

    private lateinit var predictionEngine: PredictionEngine

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        predictionEngine = PredictionEngine(context)
        predictionEngine.initialize("es")
    }

    @Test
    fun testWordSanitizerTrailingPunctuationNotImmune() {
        val sanitized = WordSanitizer.sanitizeToken("cancion.")
        assertEquals("cancion", sanitized.cleanWord)
        assertEquals(".", sanitized.trailingPunctuation)

        val isImmune = WordSanitizer.isAutocorrectImmune("cancion.", sanitized.cleanWord)
        assertFalse("La palabra 'cancion.' no debe ser inmune solo por tener un punto final", isImmune)
    }

    @Test
    fun testAutocorrectAccents() {
        val correctionCancion = predictionEngine.getAutocorrection("cancion")
        assertNotNull("Debe ofrecer autocorrección para 'cancion'", correctionCancion)
        assertEquals("canción", correctionCancion?.text)

        val correctionTambien = predictionEngine.getAutocorrection("tambien")
        assertNotNull("Debe ofrecer autocorrección para 'tambien'", correctionTambien)
        assertEquals("también", correctionTambien?.text)

        val correctionPagina = predictionEngine.getAutocorrection("pagina")
        assertNotNull("Debe ofrecer autocorrección para 'pagina'", correctionPagina)
        assertEquals("página", correctionPagina?.text)
    }

    @Test
    fun testAlreadyAccentedWordIsNotDegraded() {
        val correctionCancionAccented = predictionEngine.getAutocorrection("canción")
        assertNull("No debe corregir una palabra que ya posee tilde ('canción')", correctionCancionAccented)

        val correctionCancionWithDot = predictionEngine.getAutocorrection("canción.")
        assertNull("No debe corregir una palabra con punto que ya posee tilde ('canción.')", correctionCancionWithDot)

        val correctionTambienAccented = predictionEngine.getAutocorrection("también")
        assertNull("No debe corregir una palabra que ya posee tilde ('también')", correctionTambienAccented)
    }

    @Test
    fun testLearnFromInputDoesNotPolluteWithUnaccentedWord() {
        predictionEngine.learnFromInput("cancion")
        predictionEngine.learnFromInput("cancion")
        predictionEngine.learnFromInput("cancion")

        val correction = predictionEngine.getAutocorrection("cancion")
        assertNotNull("Autocorrección para 'cancion' debe seguir funcionando", correction)
        assertEquals("canción", correction?.text)
    }

    @Test
    fun testIncompletePrefixNotAutoCorrected() {
        // Un prefijo incompleto como 'hol' NO debe ser reemplazado por autocorrección
        val correction = predictionEngine.getAutocorrection("hol")
        assertNull("Prefijo incompleto 'hol' no debe ser sustituido por autocorrección", correction)
    }

    @Test
    fun testUserDictionaryPersistenceAndRetrieval() = runBlocking {
        predictionEngine.addUserWord("mantiskeyboardtest")
        assertTrue("La palabra agregada debe ser reconocida como conocida", predictionEngine.isKnownWord("mantiskeyboardtest"))

        // Re-inicializar para simular reinicio de sesión y carga desde disco
        predictionEngine.initialize("es", forceUserDictReload = true)
        assertTrue("La palabra persistida debe ser recuperada tras reiniciar", predictionEngine.isKnownWord("mantiskeyboardtest"))
        
        predictionEngine.removeUserWord("mantiskeyboardtest")
        assertFalse("La palabra eliminada no debe estar presente", predictionEngine.isKnownWord("mantiskeyboardtest"))
    }

    @Test
    fun testBeamSearchSpatialReranking() {
        val keyCenters = mapOf(
            'h' to PointF(100f, 100f),
            'o' to PointF(200f, 100f),
            'l' to PointF(300f, 100f),
            'a' to PointF(400f, 100f)
        )
        predictionEngine.updateKeyCenters(keyCenters)

        val touchPoints = listOf(
            TouchPoint('h', 101f, 99f),
            TouchPoint('o', 202f, 101f),
            TouchPoint('l', 298f, 100f),
            TouchPoint('a', 401f, 99f)
        )

        val suggestions = predictionEngine.getSuggestions("hola", touchPoints = touchPoints, limit = 5)
        assertTrue("Debe retornar sugerencias con re-ranking", suggestions.isNotEmpty())
        assertEquals("hola", suggestions.first().text.lowercase())
    }

    @Test
    fun testBinaryBigramPredictions() {
        val bigrams = predictionEngine.getBinaryBigramPredictions("de", limit = 5)
        assertNotNull("La lista de predicciones de bigramas no debe ser nula", bigrams)
    }

    @Test
    fun testNextWordPredictionAfterSpaceDoesNotShutOff() {
        val nextWordsHola = predictionEngine.getSuggestions("", previousWord = "hola", limit = 3)
        assertTrue("El motor de predicción no debe apagarse tras presionar espacio", nextWordsHola.isNotEmpty())
        assertTrue("Las predicciones deben marcarse como isNextWord", nextWordsHola.first().isNextWord)

        val nextWordsBuenos = predictionEngine.getSuggestions("", previousWord = "buenos", limit = 3)
        assertTrue("Debe predecir la siguiente palabra para 'buenos'", nextWordsBuenos.isNotEmpty())
        assertEquals("días", nextWordsBuenos.first().text.lowercase())
    }

    @Test
    fun testNextWordPredictionForArbitraryWordReturnsFallbackWords() {
        // Para cualquier palabra incluso no aprendida previamente, no debe devolver lista vacía estilo Gboard
        val nextWordsArbitrary = predictionEngine.getSuggestions("", previousWord = "computadora", limit = 3)
        assertTrue("Debe proveer sugerencias de fallback de alta frecuencia", nextWordsArbitrary.isNotEmpty())
        assertEquals("Debe rellenar las 3 posiciones solicitadas", 3, nextWordsArbitrary.size)
    }

    @Test
    fun testEmptyPrefixWithoutPreviousWordReturnsEmpty() {
        val emptyResult = predictionEngine.getSuggestions("", previousWord = null, limit = 3)
        assertTrue("Cuando no hay palabra previa ni prefijo (caja vacía), las sugerencias deben estar vacías para mostrar atajos", emptyResult.isEmpty())
    }

    @Test
    fun testTouchCalibrationRegistration() {
        val keyCenters = mapOf(
            'h' to PointF(100f, 100f),
            'o' to PointF(200f, 100f),
            'l' to PointF(300f, 100f),
            'a' to PointF(400f, 100f)
        )
        predictionEngine.updateKeyCenters(keyCenters)

        val touchPoints = listOf(
            TouchPoint('h', 105f, 102f),
            TouchPoint('o', 205f, 103f),
            TouchPoint('l', 304f, 102f),
            TouchPoint('a', 406f, 103f)
        )
        predictionEngine.registerConfirmedWordTouch(touchPoints, "hola")
        // La calibración debe haberse actualizado sin excepciones
        val suggestions = predictionEngine.getSuggestions("hola", touchPoints = touchPoints, limit = 3)
        assertTrue("Debe obtener sugerencias usando la calibración aprendida", suggestions.isNotEmpty())
    }

    @Test
    fun testUnconditionalAccentsAndInitialAccentWords() {
        // Palabras con tilde en la primera letra o intermedia donde la forma sin tilde NO existe
        val corrArbol = predictionEngine.getAutocorrection("arbol")
        assertEquals("árbol", corrArbol?.text?.lowercase())

        val corrFacil = predictionEngine.getAutocorrection("facil")
        assertEquals("fácil", corrFacil?.text?.lowercase())

        val corrTelefono = predictionEngine.getAutocorrection("telefono")
        assertEquals("teléfono", corrTelefono?.text?.lowercase())

        // También deben aparecer como primera sugerencia en la barra mientras se escribe
        val suggArbol = predictionEngine.getSuggestions("arbol", limit = 3)
        assertTrue(suggArbol.isNotEmpty())
        assertEquals("árbol", suggArbol.first().text.lowercase())
    }

    @Test
    fun testContextualDiacriticsEstaVsEsta() {
        // "en esta" -> demostrativo (sin tilde)
        val corrEnEsta = predictionEngine.getAutocorrection("esta", previousWord = "en")
        assertNull("En 'en esta' no debe autocorregir a 'está'", corrEnEsta)
        val suggEnEsta = predictionEngine.getSuggestions("esta", previousWord = "en", limit = 3)
        assertEquals("esta", suggEnEsta.first().text.lowercase())

        // "ya está" -> verbo (con tilde)
        val corrYaEsta = predictionEngine.getAutocorrection("esta", previousWord = "ya")
        assertNotNull("En 'ya esta' debe autocorregir a 'está'", corrYaEsta)
        assertEquals("está", corrYaEsta?.text?.lowercase())
        val suggYaEsta = predictionEngine.getSuggestions("esta", previousWord = "ya", limit = 3)
        assertEquals("está", suggYaEsta.first().text.lowercase())
    }

    @Test
    fun testContextualDiacriticsMonosyllables() {
        // "para mí" vs "mi casa"
        val corrParaMi = predictionEngine.getAutocorrection("mi", previousWord = "para")
        assertEquals("mí", corrParaMi?.text?.lowercase())
        val corrEnMi = predictionEngine.getAutocorrection("mi", previousWord = "en")
        assertNull("En 'en mi' (ej. 'en mi casa') no debe forzar 'mí'", corrEnMi)

        // "no sé" vs "se fue"
        val corrNoSe = predictionEngine.getAutocorrection("se", previousWord = "no")
        assertEquals("sé", corrNoSe?.text?.lowercase())
        val corrQueSe = predictionEngine.getAutocorrection("se", previousWord = "que")
        assertNull("En 'que se' no debe forzar 'sé'", corrQueSe)

        // "dijo que" vs "dime qué"
        val corrDijoQue = predictionEngine.getAutocorrection("que", previousWord = "dijo")
        assertNull("En 'dijo que' no debe poner tilde a 'que'", corrDijoQue)
        val corrDimeQue = predictionEngine.getAutocorrection("que", previousWord = "dime")
        assertEquals("qué", corrDimeQue?.text?.lowercase())
    }

    @Test
    fun testContextualHomographsPasoAndHablo() {
        // "el paso" -> sustantivo sin tilde
        val corrElPaso = predictionEngine.getAutocorrection("paso", previousWord = "el")
        assertNull("En 'el paso' no debe corregir a 'pasó'", corrElPaso)
        val suggElPaso = predictionEngine.getSuggestions("paso", previousWord = "el", limit = 3)
        assertEquals("paso", suggElPaso.first().text.lowercase())

        // "qué pasó" -> verbo pasado con tilde
        val corrQuePaso = predictionEngine.getAutocorrection("paso", previousWord = "qué")
        assertEquals("pasó", corrQuePaso?.text?.lowercase())

        // "yo hablo" -> presente sin tilde
        val corrYoHablo = predictionEngine.getAutocorrection("hablo", previousWord = "yo")
        assertNull("En 'yo hablo' no debe corregir a 'habló'", corrYoHablo)

        // "él habló" -> pasado con tilde
        val corrElHablo = predictionEngine.getAutocorrection("hablo", previousWord = "él")
        assertEquals("habló", corrElHablo?.text?.lowercase())
    }

    @Test
    fun testLearnFromInputDoesNotForceAccentsOnValidUnaccentedWords() {
        // Aprender repetidamente "en esta" no debe contaminar el motor con "en está"
        repeat(4) {
            predictionEngine.learnFromInput("esta", prev1 = "en", prev2 = "estoy")
        }
        val corrEnEsta = predictionEngine.getAutocorrection("esta", previousWord = "en", prev2 = "estoy")
        assertNull("Aprender 'esta' sin tilde no debe registrarla como 'está'", corrEnEsta)
        val suggEnEsta = predictionEngine.getSuggestions("esta", previousWord = "en", prev2 = "estoy", limit = 3)
        assertEquals("esta", suggEnEsta.first().text.lowercase())
    }

    @Test
    fun testCachePreservesCorrectCasingAcrossHits() {
        val upperSuggestions = predictionEngine.getSuggestions("ARBOL", limit = 3)
        assertEquals("ÁRBOL", upperSuggestions.first().text)

        val titleSuggestions = predictionEngine.getSuggestions("Arbol", limit = 3)
        assertEquals("Árbol", titleSuggestions.first().text)

        val lowerSuggestions = predictionEngine.getSuggestions("arbol", limit = 3)
        assertEquals("árbol", lowerSuggestions.first().text)
    }

    @Test
    fun testDiacriticRulesForSiAunAndInterrogativeSe() {
        // "por si" -> sin tilde; "claro que sí" / "dijo que sí" -> con tilde
        assertNull("En 'por si' no debe forzar 'sí'", predictionEngine.getAutocorrection("si", previousWord = "por"))
        assertEquals("sí", predictionEngine.getAutocorrection("si", previousWord = "que", prev2 = "claro")?.text?.lowercase())
        assertEquals("sí", predictionEngine.getAutocorrection("si", previousWord = "que", prev2 = "dijo")?.text?.lowercase())

        // "llegado aún" / "más aún" -> con tilde; "ni aun" -> sin tilde
        assertEquals("aún", predictionEngine.getAutocorrection("aun", previousWord = "llegado")?.text?.lowercase())
        assertEquals("aún", predictionEngine.getAutocorrection("aun", previousWord = "más")?.text?.lowercase())
        assertNull("En 'ni aun' debe mantenerse sin tilde", predictionEngine.getAutocorrection("aun", previousWord = "ni"))

        // "yo sé que" -> sin tilde; "no sé qué" -> con tilde
        assertNull("En 'yo sé que' no debe poner tilde a 'que'", predictionEngine.getAutocorrection("que", previousWord = "sé", prev2 = "yo"))
        assertEquals("qué", predictionEngine.getAutocorrection("que", previousWord = "sé", prev2 = "no")?.text?.lowercase())
    }

    @Test
    fun testTouchPointsCoherenceAndDiacriticPreservation() {
        val keyCenters = mapOf(
            'e' to PointF(100f, 100f),
            's' to PointF(200f, 100f),
            't' to PointF(300f, 100f),
            'a' to PointF(400f, 100f)
        )
        predictionEngine.updateKeyCenters(keyCenters)

        val matchingTouchPoints = listOf(
            TouchPoint('e', 100f, 100f),
            TouchPoint('s', 200f, 100f),
            TouchPoint('t', 300f, 100f),
            TouchPoint('a', 400f, 100f)
        )
        val suggestionsWithTouches = predictionEngine.getSuggestions("esta", previousWord = "ya", touchPoints = matchingTouchPoints, limit = 3)
        val topTwoTexts = suggestionsWithTouches.take(2).map { it.text.lowercase() }
        assertTrue("Debe preservar tanto 'está' como 'esta' al usar touchPoints", topTwoTexts.contains("está") && topTwoTexts.contains("esta"))
        assertEquals("está", suggestionsWithTouches.first().text.lowercase())

        // Si touchPoints está desincronizado (ej. 1 solo toque para una palabra de 5 letras tras borrar espacio), no debe degradar sugerencias
        val mismatchedTouchPoints = listOf(TouchPoint('l', 900f, 900f))
        val suggArbol = predictionEngine.getSuggestions("arbol", touchPoints = mismatchedTouchPoints, limit = 3)
        assertEquals("árbol", suggArbol.first().text.lowercase())
    }

    @Test
    fun testImmediateLearningOnExplicitTap() {
        val unknownWord = "kakaroto"
        // Inicialmente no está aprendida
        assertFalse(predictionEngine.getUserWords().contains(unknownWord))

        // Al tocar la opción literal (boostImmediate = true), se aprende de inmediato con 1 solo toque
        predictionEngine.learnFromInput(unknownWord, boostImmediate = true)
        assertTrue("La palabra debe aprenderse inmediatamente al pulsar la opción literal",
            predictionEngine.getUserWords().any { it.equals(unknownWord, ignoreCase = true) })
    }

    @Test
    fun testDictionaryWordNotAddedToUserDictionaryOnLiteralTap() {
        val dictWord = "casa"
        assertTrue("La palabra 'casa' debe estar en el diccionario base del teclado",
            predictionEngine.isBaseDictionaryWord(dictWord))

        // Al tocar la opción literal / cápsula izquierda (boostImmediate = true)
        predictionEngine.learnFromInput(dictWord, boostImmediate = true)

        // NO debe guardarse en el diccionario personal
        assertFalse("Palabras que ya están en el diccionario del teclado no deben guardarse en el diccionario personal",
            predictionEngine.getUserWords().any { it.equals(dictWord, ignoreCase = true) })
    }

    @Test
    fun testSmartUnlearningAndOriginalWordReinforcement() {
        val originalWord = "miapodo"
        val wrongCorrection = "apodo"

        // Simular que se autocorrige a 'apodo'
        predictionEngine.learnFromInput(wrongCorrection, prev1 = "el")

        // El usuario deshace la autocorrección con Backspace: desaprende 'apodo' y aprende 'miapodo'
        predictionEngine.unlearnCorrection(wrongCorrection, prev1 = "el")
        predictionEngine.learnFromInput(originalWord, prev1 = "el", boostImmediate = true)

        assertTrue(predictionEngine.getUserWords().any { it.equals(originalWord, ignoreCase = true) })
    }

    @Test
    fun testCasingPreservedForLearnedWords() {
        predictionEngine.learnFromInput("MantisApp", boostImmediate = true)
        val entries = predictionEngine.getUserWords()
        assertTrue("Debe preservar la capitalización original 'MantisApp'", entries.contains("MantisApp"))

        val suggestions = predictionEngine.getSuggestions("mantis", limit = 3)
        assertTrue("La sugerencia debe preservar el casing original", suggestions.any { it.text == "MantisApp" })
    }

    @Test
    fun testRemoveLearnedWord() {
        val word = "palabraeliminable"
        predictionEngine.learnFromInput(word, boostImmediate = true)
        assertTrue(predictionEngine.getUserWords().contains(word))

        // Eliminar palabra aprendida (como tras pulsación larga en la barra de sugerencias)
        predictionEngine.removeLearnedWord(word)
        assertFalse("La palabra eliminada no debe estar en el diccionario de usuario",
            predictionEngine.getUserWords().contains(word))
    }
}
