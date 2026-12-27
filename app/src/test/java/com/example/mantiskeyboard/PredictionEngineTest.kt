package com.example.mantiskeyboard

import android.content.Context
import android.graphics.PointF
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.logic.engine.PatternLearningManager
import com.example.mantiskeyboard.logic.engine.PredictionEngine
import com.example.mantiskeyboard.logic.engine.TouchPoint
import com.example.mantiskeyboard.logic.engine.WordSanitizer
import java.io.File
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

    @Test
    fun testDamerauLevenshteinOmissionInsertionAndTransposition() {
        // Omisión: "hla" -> "hola"
        val suggOmission = predictionEngine.getSuggestions("hla", limit = 5).map { it.text.lowercase() }
        assertTrue("Debe sugerir 'hola' para omisión 'hla': $suggOmission", suggOmission.contains("hola"))

        // Inserción: "hoola" -> "hola"
        val suggInsertion = predictionEngine.getSuggestions("hoola", limit = 5).map { it.text.lowercase() }
        assertTrue("Debe sugerir 'hola' para inserción 'hoola': $suggInsertion", suggInsertion.contains("hola"))

        // Transposición: "hloa" y "hoal" -> "hola"
        val suggTrans1 = predictionEngine.getSuggestions("hloa", limit = 5).map { it.text.lowercase() }
        assertTrue("Debe sugerir 'hola' para transposición 'hloa': $suggTrans1", suggTrans1.contains("hola"))

        val suggTrans2 = predictionEngine.getSuggestions("hoal", limit = 5).map { it.text.lowercase() }
        assertTrue("Debe sugerir 'hola' para transposición 'hoal': $suggTrans2", suggTrans2.contains("hola"))
    }

    @Test
    fun testEnglishModeDoesNotApplySpanishDiacritics() = runBlocking {
        predictionEngine.initialize("en")
        val corrMas = predictionEngine.getAutocorrection("mas")
        assertNull("En modo inglés no debe autocorregir 'mas' a 'más'", corrMas)

        val suggMas = predictionEngine.getSuggestions("mas", limit = 3).map { it.text.lowercase() }
        assertFalse("En modo inglés no debe forzar 'más' en sugerencias: $suggMas", suggMas.contains("más"))

        // Restaurar español para no afectar otros tests si comparten estado en disco
        predictionEngine.initialize("es")
    }

    @Test
    fun testContractionsLearnedInEnglish() = runBlocking {
        predictionEngine.initialize("en")
        repeat(3) {
            predictionEngine.learnFromInput("don't", prev1 = "i", boostImmediate = false)
        }
        val nextAfterI = predictionEngine.getSuggestions("", previousWord = "i", limit = 5).map { it.text.lowercase() }
        assertTrue("Debe aprender y sugerir contracciones como 'don't': $nextAfterI", nextAfterI.contains("don't"))
        predictionEngine.initialize("es")
    }

    @Test
    fun testBeamSearchAutocorrectMarginWorksWithTouchPoints() {
        val keyCenters = mapOf(
            'h' to PointF(100f, 100f),
            'o' to PointF(200f, 100f),
            'l' to PointF(300f, 100f),
            'a' to PointF(400f, 100f),
            'k' to PointF(200f, 180f)
        )
        predictionEngine.updateKeyCenters(keyCenters)

        // Usuario toca cerca de 'o' pero registra 'k' ("hkla")
        val touchPoints = listOf(
            TouchPoint('h', 100f, 100f),
            TouchPoint('k', 200f, 110f),
            TouchPoint('l', 300f, 100f),
            TouchPoint('a', 400f, 100f)
        )
        val correction = predictionEngine.getAutocorrection("hkla", touchPoints = touchPoints)
        assertNotNull("Con BeamSearch espacial debe mantener margen suficiente para autocorregir 'hkla'", correction)
        assertEquals("hola", correction?.text?.lowercase())
    }

    @Test
    fun testIsLearnedWordDistinguishesBaseAndEmojiFromUserWords() {
        assertFalse("Palabra base 'casa' no debe marcarse como palabra aprendida eliminable", predictionEngine.isLearnedWord("casa"))
        assertFalse("Emoji no debe marcarse como palabra aprendida eliminable", predictionEngine.isLearnedWord("😀"))

        val custom = "palabrapersonalxyz"
        predictionEngine.learnFromInput(custom, boostImmediate = true)
        assertTrue("Palabra personalizada debe marcarse como palabra aprendida", predictionEngine.isLearnedWord(custom))
        predictionEngine.removeLearnedWord(custom)
        assertFalse(predictionEngine.isLearnedWord(custom))
    }

    @Test
    fun testBinaryBigramsBeatGenericFallbacks() {
        val binaryBigrams = predictionEngine.getBinaryBigramPredictions("de", limit = 3).map { it.first.lowercase() }
        if (binaryBigrams.isNotEmpty()) {
            val nextWords = predictionEngine.getSuggestions("", previousWord = "de", limit = 3).map { it.text.lowercase() }
            assertTrue("Las predicciones tras 'de' deben incluir bigramas reales del diccionario ($binaryBigrams) en vez de solo fallbacks: $nextWords",
                nextWords.any { it in binaryBigrams })
        }
    }

    @Test
    fun testGestureSuggestionsWithContext() {
        val keyMap = listOf(
            PredictionEngine.CharPoint('h', 100f, 100f),
            PredictionEngine.CharPoint('o', 200f, 100f),
            PredictionEngine.CharPoint('l', 300f, 100f),
            PredictionEngine.CharPoint('a', 400f, 100f)
        )
        val points = listOf(
            PointF(100f, 100f),
            PointF(200f, 100f),
            PointF(300f, 100f),
            PointF(400f, 100f)
        )
        val suggestions = predictionEngine.getGestureSuggestions(points, keyMap, limit = 3, previousWord = "buenos")
        assertTrue("El decodificador de gestos debe devolver sugerencias válidas", suggestions.isNotEmpty())
        assertTrue("El gesto lineal h-o-l-a debe contener 'hola'", suggestions.any { it.text.equals("hola", ignoreCase = true) })
    }

    @Test
    fun testWordSanitizerLeadingAndInvertedPunctuation() {
        val sanitized = WordSanitizer.sanitizeToken("¿cancion?")
        assertEquals("¿", sanitized.leadingPunctuation)
        assertEquals("cancion", sanitized.cleanWord)
        assertEquals("?", sanitized.trailingPunctuation)
        assertFalse(WordSanitizer.isAutocorrectImmune("¿cancion?", sanitized.cleanWord))

        val correction = predictionEngine.getAutocorrection("¿cancion?")
        assertNotNull("Debe autocorregir '¿cancion?'", correction)
        assertEquals("canción", correction?.text)
    }

    @Test
    fun testCacheDoesNotTruncateLargerLimitRequests() {
        val small = predictionEngine.getSuggestions("ca", limit = 2)
        val larger = predictionEngine.getSuggestions("ca", limit = 8)
        assertEquals(2, small.size)
        assertTrue("Solicitar limit=8 tras limit=2 debe devolver más de 2 resultados: ${larger.size}", larger.size > 2)
    }

    @Test
    fun testBilingualSentenceLanguageDetection() = runBlocking {
        predictionEngine.initialize("es", secondaryLangs = listOf("en"))

        val corrEnglishCtx = predictionEngine.getAutocorrection("mas", previousWord = "me", prev2 = "tell")
        assertNull("En contexto inglés ('tell me mas') no debe forzar 'más'", corrEnglishCtx)

        val corrSpanishCtx = predictionEngine.getAutocorrection("mas", previousWord = "quiero", prev2 = "yo")
        assertEquals("En contexto español ('yo quiero mas') debe corregir a 'más'", "más", corrSpanishCtx?.text?.lowercase())

        predictionEngine.initialize("es")
    }

    @Test
    fun testEnglishPronounAndContractionAutocorrect() = runBlocking {
        predictionEngine.initialize("en")

        assertEquals("I", predictionEngine.getAutocorrection("i")?.text)
        assertEquals("I'm", predictionEngine.getAutocorrection("i'm")?.text)
        assertEquals("I'll", predictionEngine.getAutocorrection("i'll")?.text)

        predictionEngine.initialize("es")
    }

    @Test
    fun testMissingSpaceSplitRecovery() {
        val suggestions = predictionEngine.getSuggestions("holacomo", limit = 5).map { it.text.lowercase() }
        assertTrue("Debe recuperar espacio omitido en 'holacomo': $suggestions", suggestions.contains("hola como"))
    }

    @Test
    fun testGestureEnyeFallbackAndDoubleLetterDwell() {
        val keyMap = listOf(
            PredictionEngine.CharPoint('n', 300f, 300f),
            PredictionEngine.CharPoint('i', 400f, 100f),
            PredictionEngine.CharPoint('o', 500f, 100f),
            PredictionEngine.CharPoint('p', 600f, 100f),
            PredictionEngine.CharPoint('e', 200f, 100f),
            PredictionEngine.CharPoint('r', 250f, 100f)
        )
        // Gesto n -> i -> n -> o (sin tecla 'ñ' dedicada en el mapa) debe poder encontrar "niño"
        val enyePoints = listOf(
            PointF(300f, 300f),
            PointF(400f, 100f),
            PointF(300f, 300f),
            PointF(500f, 100f)
        )
        val enyeSuggestions = predictionEngine.getGestureSuggestions(enyePoints, keyMap, limit = 5).map { it.text.lowercase() }
        assertTrue("El gesto n-i-n-o sin tecla ñ debe encontrar 'niño': $enyeSuggestions", enyeSuggestions.contains("niño"))

        // Gesto p -> e -> r -> r -> o con pausa (dwell) en 'r'
        val perroPoints = listOf(
            PointF(600f, 100f),
            PointF(200f, 100f),
            PointF(250f, 100f),
            PointF(252f, 101f),
            PointF(500f, 100f)
        )
        val perroTimestamps = listOf(0L, 40L, 80L, 260L, 320L)
        val perroSuggestions = predictionEngine.getGestureSuggestions(perroPoints, keyMap, limit = 5, timestamps = perroTimestamps).map { it.text.lowercase() }
        assertTrue("El gesto p-e-r(dwell)-o debe incluir 'perro': $perroSuggestions", perroSuggestions.contains("perro"))
    }

    @Test
    fun testFloatingAndDockedTouchCalibrationIsolation() {
        val centers = mapOf(
            'c' to PointF(100f, 100f),
            'a' to PointF(200f, 100f),
            's' to PointF(300f, 100f)
        )
        predictionEngine.updateKeyCenters(centers)

        predictionEngine.setFloatingMode(false)
        predictionEngine.resetCalibration()
        repeat(6) {
            predictionEngine.registerConfirmedWordTouch(
                listOf(
                    TouchPoint('c', 110f, 100f),
                    TouchPoint('a', 210f, 100f),
                    TouchPoint('s', 310f, 100f),
                    TouchPoint('a', 210f, 100f)
                ),
                "casa"
            )
        }
        val dockedOffsetBefore = predictionEngine.getCalibrationOffset()
        assertTrue("El perfil anclado debe registrar un sesgo X positivo", dockedOffsetBefore.first > 0f)

        // Cambiar a flotante, aprender otro sesgo y resetear en flotante NO debe borrar el perfil anclado
        predictionEngine.setFloatingMode(true)
        repeat(6) {
            predictionEngine.registerConfirmedWordTouch(
                listOf(
                    TouchPoint('c', 90f, 100f),
                    TouchPoint('a', 190f, 100f),
                    TouchPoint('s', 290f, 100f),
                    TouchPoint('a', 190f, 100f)
                ),
                "casa"
            )
        }
        assertTrue("El perfil flotante debe registrar su propio sesgo X negativo", predictionEngine.getCalibrationOffset().first < 0f)

        predictionEngine.resetCalibration()
        val floatingOffsetAfterReset = predictionEngine.getCalibrationOffset()
        assertEquals(0f, floatingOffsetAfterReset.first, 0.001f)
        assertEquals(0f, floatingOffsetAfterReset.second, 0.001f)

        predictionEngine.setFloatingMode(false)
        val dockedOffsetAfter = predictionEngine.getCalibrationOffset()
        assertEquals(dockedOffsetBefore.first, dockedOffsetAfter.first, 0.001f)
        assertEquals(dockedOffsetBefore.second, dockedOffsetAfter.second, 0.001f)

        val suggestions = predictionEngine.getSuggestions(
            "casa",
            touchPoints = listOf(
                TouchPoint('c', 110f, 100f),
                TouchPoint('a', 210f, 100f),
                TouchPoint('s', 310f, 100f),
                TouchPoint('a', 210f, 100f)
            ),
            limit = 3
        )
        assertTrue(suggestions.any { it.text.equals("casa", ignoreCase = true) })
    }

    @Test
    fun testEnglishPrimaryWithSpanishSecondarySentenceStart() = runBlocking {
        predictionEngine.initialize("en", secondaryLangs = listOf("es"))

        // Al inicio de oración (previousWord = null) o contexto neutro debe respetar inglés ("en")
        assertEquals("I", predictionEngine.getAutocorrection("i")?.text)
        assertEquals("I'm", predictionEngine.getAutocorrection("i'm")?.text)
        assertNull("En modo inglés primario con contexto neutro no debe forzar 'más'", predictionEngine.getAutocorrection("mas"))

        // Pero si el contexto previo es claramente español, sí aplica reglas del español
        assertEquals("más", predictionEngine.getAutocorrection("mas", previousWord = "quiero", prev2 = "yo")?.text?.lowercase())

        predictionEngine.initialize("es")
    }

    @Test
    fun testMissingSpaceSplitRecoveryWithTouchPoints() {
        val centers = mapOf(
            'h' to PointF(100f, 100f),
            'o' to PointF(200f, 100f),
            'l' to PointF(300f, 100f),
            'a' to PointF(400f, 100f),
            'c' to PointF(150f, 200f),
            'm' to PointF(350f, 200f)
        )
        predictionEngine.updateKeyCenters(centers)

        val touchPoints = listOf(
            TouchPoint('h', 100f, 100f),
            TouchPoint('o', 200f, 100f),
            TouchPoint('l', 300f, 100f),
            TouchPoint('a', 400f, 100f),
            TouchPoint('c', 150f, 200f),
            TouchPoint('o', 200f, 100f),
            TouchPoint('m', 350f, 200f),
            TouchPoint('o', 200f, 100f)
        )
        val suggestions = predictionEngine.getSuggestions("holacomo", touchPoints = touchPoints, limit = 5)
            .map { it.text.lowercase() }
        assertTrue("Con touchPoints reales debe conservar 'hola como': $suggestions", suggestions.contains("hola como"))
    }

    @Test
    fun testPatternLearningLanguageSwitchDefaults() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ngramsFile = File(context.filesDir, "learned_ngrams.json")
        if (ngramsFile.exists()) ngramsFile.delete()

        val manager = PatternLearningManager(context)
        Thread.sleep(150)
        manager.setActiveLanguages(listOf("en"))

        val enNext = manager.predictNextWords(null, "thank", limit = 3, language = "en", includeFallbacks = false)
            .map { it.first.lowercase() }
        assertTrue("Al cambiar a inglés debe cargar defaults en inglés ('thank you'): $enNext", enNext.contains("you"))

        val esLeftover = manager.predictNextWords(null, "buenos", limit = 3, language = "en", includeFallbacks = false)
            .map { it.first.lowercase() }
        assertFalse("Al cambiar a inglés no debe retener defaults en español ('buenos días'): $esLeftover", esLeftover.contains("días"))
    }

    @Test
    fun testGestureFinalDwellAndNoAlphabeticalStarvation() {
        val keyMap = listOf(
            PredictionEngine.CharPoint('z', 100f, 100f),
            PredictionEngine.CharPoint('a', 180f, 100f),
            PredictionEngine.CharPoint('p', 300f, 100f),
            PredictionEngine.CharPoint('t', 300f, 250f),
            PredictionEngine.CharPoint('o', 450f, 250f),
            PredictionEngine.CharPoint('b', 100f, 250f),
            PredictionEngine.CharPoint('s', 450f, 100f)
        )

        // Gesto con pausa (dwell) en el último par de puntos para palabra con doble letra al final ("bass")
        predictionEngine.addUserWord("bass")
        val bassPoints = listOf(
            PointF(100f, 250f),
            PointF(180f, 100f),
            PointF(450f, 100f),
            PointF(451f, 100f)
        )
        val bassTimestamps = listOf(0L, 40L, 80L, 250L)
        val bassSuggestions = predictionEngine.getGestureSuggestions(bassPoints, keyMap, limit = 5, timestamps = bassTimestamps)
            .map { it.text.lowercase() }
        assertTrue("El dwell en el segmento final debe permitir sugerir 'bass': $bassSuggestions", bassSuggestions.contains("bass"))
        predictionEngine.removeUserWord("bass")

        // 'a' y 'z' están ambos dentro de startChars, pero el diccionario binario base tiene miles de palabras con 'a' antes que 'z'.
        // El decodificador debe priorizar la cercanía al punto inicial ('z') y repartir presupuesto sin inanición alfabética.
        val zapatoPoints = listOf(
            PointF(100f, 100f),
            PointF(180f, 100f),
            PointF(300f, 100f),
            PointF(180f, 100f),
            PointF(300f, 250f),
            PointF(450f, 250f)
        )
        val zapatoSuggestions = predictionEngine.getGestureSuggestions(zapatoPoints, keyMap, limit = 5)
            .map { it.text.lowercase() }
        assertTrue("Las palabras tardías ('zapato') en el diccionario binario no deben quedar excluidas por orden alfabético: $zapatoSuggestions", zapatoSuggestions.contains("zapato"))
    }

    @Test
    fun testDominantAccentedNounsAndContextualOverrides() {
        assertEquals("mamá", predictionEngine.getAutocorrection("mama")?.text?.lowercase())
        assertEquals("mamá", predictionEngine.getAutocorrection("mama", previousWord = "mi")?.text?.lowercase())

        assertEquals("papá", predictionEngine.getAutocorrection("papa")?.text?.lowercase())
        assertEquals("papá", predictionEngine.getAutocorrection("papa", previousWord = "mi")?.text?.lowercase())
        assertNull("En 'la papa' debe conservar 'papa' sin tilde", predictionEngine.getAutocorrection("papa", previousWord = "la"))
        assertNull("En 'una papa' debe conservar 'papa' sin tilde", predictionEngine.getAutocorrection("papa", previousWord = "una"))

        assertEquals("bebé", predictionEngine.getAutocorrection("bebe")?.text?.lowercase())
        assertEquals("bebé", predictionEngine.getAutocorrection("bebe", previousWord = "el")?.text?.lowercase())
        assertNull("En 'él bebe' debe conservar 'bebe' sin tilde", predictionEngine.getAutocorrection("bebe", previousWord = "él"))
        assertNull("En 'se bebe' debe conservar 'bebe' sin tilde", predictionEngine.getAutocorrection("bebe", previousWord = "se"))

        assertEquals("café", predictionEngine.getAutocorrection("cafe")?.text?.lowercase())
        assertEquals("sofá", predictionEngine.getAutocorrection("sofa")?.text?.lowercase())
        assertEquals("inglés", predictionEngine.getAutocorrection("ingles")?.text?.lowercase())
    }

    @Test
    fun testInterrogativesAndYoPreteriteAccents() {
        assertEquals("qué", predictionEngine.getAutocorrection("¿que")?.text?.lowercase())
        assertEquals("cómo", predictionEngine.getAutocorrection("¿como")?.text?.lowercase())
        assertEquals("dónde", predictionEngine.getAutocorrection("¿donde")?.text?.lowercase())
        assertEquals("quién", predictionEngine.getAutocorrection("¿quien")?.text?.lowercase())

        assertEquals("qué", predictionEngine.getSuggestions("¿que", limit = 3).first().text.lowercase())
        assertEquals("hablé", predictionEngine.getAutocorrection("hable", previousWord = "yo")?.text?.lowercase())
        assertEquals("pasé", predictionEngine.getAutocorrection("pase", previousWord = "yo")?.text?.lowercase())
        assertNull("En 'yo hablo' debe conservar presente sin tilde", predictionEngine.getAutocorrection("hablo", previousWord = "yo"))
    }

    @Test
    fun testShortWordAutocorrectionsAndPrefixSafety() {
        val qwertyCenters = mapOf(
            'y' to PointF(550f, 100f),
            'o' to PointF(850f, 100f),
            'p' to PointF(950f, 100f),
            'a' to PointF(100f, 200f),
            'q' to PointF(50f, 100f),
            'e' to PointF(250f, 100f),
            'u' to PointF(650f, 100f),
            'h' to PointF(550f, 200f),
            'k' to PointF(750f, 200f),
            'l' to PointF(850f, 200f)
        )
        predictionEngine.updateKeyCenters(qwertyCenters)

        assertEquals("yo", predictionEngine.getAutocorrection("yp")?.text?.lowercase())
        assertEquals("que", predictionEngine.getAutocorrection("qeu")?.text?.lowercase())
        assertEquals("hola", predictionEngine.getAutocorrection("hkla")?.text?.lowercase())

        assertNull("Prefijo incompleto 'ho' no debe autocorregirse", predictionEngine.getAutocorrection("ho"))
        assertNull("Prefijo incompleto 'hol' no debe autocorregirse", predictionEngine.getAutocorrection("hol"))
        assertNull("Prefijo válido 'oy' (de 'oye') no debe autocorregirse", predictionEngine.getAutocorrection("oy"))
    }

    @Test
    fun testEnyeTypingFallback() {
        assertEquals("niño", predictionEngine.getAutocorrection("nino")?.text?.lowercase())
        assertEquals("mañana", predictionEngine.getAutocorrection("manana")?.text?.lowercase())
        assertEquals("España", predictionEngine.getAutocorrection("espana")?.text)
        assertNull("Palabra exacta 'ano' no debe cambiarse por 'año'", predictionEngine.getAutocorrection("ano"))

        val keyCentersWithoutEnye = mapOf(
            'n' to PointF(300f, 300f),
            'i' to PointF(400f, 100f),
            'o' to PointF(500f, 100f)
        )
        predictionEngine.updateKeyCenters(keyCentersWithoutEnye)
        val touchPoints = listOf(
            TouchPoint('n', 300f, 300f),
            TouchPoint('i', 400f, 100f),
            TouchPoint('n', 301f, 299f),
            TouchPoint('o', 500f, 100f)
        )
        assertEquals("niño", predictionEngine.getAutocorrection("nino", touchPoints = touchPoints)?.text?.lowercase())
    }

    @Test
    fun testBilingualSingleLoanwordAndSymbolIsolation() = runBlocking {
        predictionEngine.initialize("es", secondaryLangs = listOf("en"))
        // Un préstamo en inglés ("link") tras una palabra claramente española ("quiero") no debe desactivar el español
        val corrMas = predictionEngine.getAutocorrection("mas", previousWord = "link", prev2 = "quiero")
        assertEquals("más", corrMas?.text?.lowercase())
        predictionEngine.initialize("es")

        val emojiSanitized = WordSanitizer.sanitizeToken("😀hola!")
        assertEquals("😀", emojiSanitized.leadingPunctuation)
        assertEquals("hola", emojiSanitized.cleanWord)
        assertEquals("!", emojiSanitized.trailingPunctuation)

        val boundary1 = WordSanitizer.extractPreviousContext("Hola. Paso", hasActiveCurrentToken = true)
        assertEquals(Pair("", ""), boundary1)
        val boundary2 = WordSanitizer.extractPreviousContext("Hola. Paso por", hasActiveCurrentToken = true)
        assertEquals(Pair("Paso", ""), boundary2)
    }

    @Test
    fun testBigramIndexWarmupAndSelectiveCacheInvalidation() = runBlocking {
        predictionEngine.initialize("es", secondaryLangs = listOf("en"))
        predictionEngine.warmBigramIndices()

        val sampleWords = listOf(
            "de", "la", "que", "en", "el", "para", "con", "por", "una", "como",
            "tengo", "quiero", "estoy", "buenos", "muchas", "hola", "the", "thank", "good", "see"
        )
        for (word in sampleWords) {
            val nextWords = predictionEngine.getSuggestions("", previousWord = word, limit = 3)
            assertEquals("Debe devolver 3 predicciones tras '$word'", 3, nextWords.size)
            assertTrue("Las predicciones tras '$word' deben marcarse como isNextWord", nextWords.all { it.isNextWord })
        }

        // Aprender una nueva secuencia debe invalidar selectivamente el contexto afectado
        repeat(3) {
            predictionEngine.learnFromInput("mantis", prev1 = "teclado", prev2 = "mi")
        }
        val afterLearn = predictionEngine.getSuggestions("", previousWord = "teclado", prev2 = "mi", limit = 3)
            .map { it.text.lowercase() }
        assertTrue("La nueva palabra aprendida en contexto debe aparecer tras pulsar espacio: $afterLearn", afterLearn.contains("mantis"))

        predictionEngine.removeLearnedWord("mantis")
        predictionEngine.initialize("es")
    }

    @Test
    fun testSingleAccidentalLocalBigramDoesNotBeatStrongBinaryBigram() {
        predictionEngine.learnFromInput("zapatilla", prev1 = "de")
        val nextAfterDe = predictionEngine.getSuggestions("", previousWord = "de", limit = 3)
            .map { it.text.lowercase() }
        assertFalse("Un bigrama accidental único no debe desplazar al primer lugar los bigramas fuertes de 'de': $nextAfterDe", nextAfterDe.firstOrNull() == "zapatilla")
        predictionEngine.removeLearnedWord("zapatilla")
    }

    @Test
    fun testGestureRepeatedNonAdjacentLetters() {
        val keyMap = listOf(
            PredictionEngine.CharPoint('b', 500f, 300f),
            PredictionEngine.CharPoint('a', 100f, 200f),
            PredictionEngine.CharPoint('n', 600f, 300f)
        )
        val bananaPoints = listOf(
            PointF(500f, 300f), // b
            PointF(100f, 200f), // a
            PointF(350f, 250f),
            PointF(600f, 300f), // n
            PointF(350f, 250f),
            PointF(100f, 200f), // a
            PointF(350f, 250f),
            PointF(600f, 300f), // n
            PointF(350f, 250f),
            PointF(100f, 200f)  // a
        )
        val suggestions = predictionEngine.getGestureSuggestions(bananaPoints, keyMap, limit = 5)
            .map { it.text.lowercase() }
        assertTrue("El gesto b-a-n-a-n-a con letras repetidas no adyacentes debe incluir 'banana': $suggestions", suggestions.contains("banana"))
    }

    @Test
    fun testBilingualSentenceStartEnglishWordDetection() = runBlocking {
        predictionEngine.initialize("es", secondaryLangs = listOf("en"))
        // Al inicio de oración en modo bilingüe es+en, una palabra inequívocamente inglesa no debe recibir corrección española
        assertNull("Palabra inglesa 'thanks' al inicio en modo bilingüe es+en debe respetarse", predictionEngine.getAutocorrection("thanks"))
        predictionEngine.initialize("es")
    }

    @Test
    fun testTouchCalibrationOrientationIsolation() {
        val centers = mapOf(
            'c' to PointF(100f, 100f),
            'a' to PointF(200f, 100f),
            's' to PointF(300f, 100f)
        )
        predictionEngine.updateKeyCenters(centers)
        predictionEngine.setFloatingMode(false)
        predictionEngine.setLandscapeMode(false)
        predictionEngine.resetCalibration()

        repeat(4) {
            predictionEngine.registerConfirmedWordTouch(
                listOf(
                    TouchPoint('c', 110f, 100f),
                    TouchPoint('a', 210f, 100f),
                    TouchPoint('s', 310f, 100f),
                    TouchPoint('a', 210f, 100f)
                ),
                "casa"
            )
        }
        val portraitOffset = predictionEngine.getCalibrationOffset()
        assertTrue("Vertical debe tener sesgo X positivo", portraitOffset.first > 0f)

        predictionEngine.setLandscapeMode(true)
        assertEquals("Horizontal debe iniciar aislado sin sesgo", 0f, predictionEngine.getCalibrationOffset().first, 0.001f)
        predictionEngine.setLandscapeMode(false)
        predictionEngine.resetCalibration()
    }

    @Test
    fun testGestureDecoderAllocateBranchBudgetDoesNotThrowOnSmallBudget() {
        val decoder = com.example.mantiskeyboard.logic.engine.GestureDecoder { PredictionEngine.stripAccentsStatic(it) }
        // Caso exacto del crash reportado en logcat (maxAllowed=6 < min=15 cuando remainingBudget=106, branchesLeft=5..7)
        for (remaining in 0..200) {
            for (branches in 1..20) {
                val allocated = decoder.allocateBranchBudget(remaining, branches)
                if (remaining <= 0) {
                    assertEquals(0, allocated)
                } else {
                    assertTrue("El presupuesto asignado ($allocated) debe ser positivo para remaining=$remaining, branches=$branches", allocated >= 1)
                    assertTrue("El presupuesto asignado ($allocated) no debe exceder remaining=$remaining", allocated <= remaining)
                }
            }
        }

        // Además verificar end-to-end con muchos caracteres cercanos al punto inicial del gesto
        val denseKeyMap = listOf(
            PredictionEngine.CharPoint('q', 50f, 100f),
            PredictionEngine.CharPoint('w', 100f, 100f),
            PredictionEngine.CharPoint('e', 150f, 100f),
            PredictionEngine.CharPoint('r', 200f, 100f),
            PredictionEngine.CharPoint('t', 250f, 100f),
            PredictionEngine.CharPoint('a', 75f, 150f),
            PredictionEngine.CharPoint('s', 125f, 150f),
            PredictionEngine.CharPoint('d', 175f, 150f),
            PredictionEngine.CharPoint('f', 225f, 150f),
            PredictionEngine.CharPoint('o', 400f, 100f),
            PredictionEngine.CharPoint('l', 400f, 150f),
            PredictionEngine.CharPoint('h', 300f, 150f)
        )
        val gesturePoints = listOf(
            PointF(145f, 125f),
            PointF(200f, 125f),
            PointF(300f, 140f),
            PointF(400f, 100f)
        )
        val suggestions = predictionEngine.getGestureSuggestions(gesturePoints, denseKeyMap, limit = 5)
        assertNotNull(suggestions)
    }

    @Test
    fun testShortWordAutocorrectionsWithRealTouchPointsAndVerticalNeighbors() {
        // Simula geometría QWERTY completa de teléfono (alto de fila > ancho de tecla)
        val qwertyCenters = mapOf(
            'q' to PointF(54f, 100f), 'w' to PointF(162f, 100f), 'e' to PointF(270f, 100f),
            'r' to PointF(378f, 100f), 't' to PointF(486f, 100f), 'y' to PointF(594f, 100f),
            'u' to PointF(702f, 100f), 'i' to PointF(810f, 100f), 'o' to PointF(918f, 100f),
            'p' to PointF(1026f, 100f),
            'a' to PointF(54f, 250f), 's' to PointF(162f, 250f), 'd' to PointF(270f, 250f),
            'f' to PointF(378f, 250f), 'g' to PointF(486f, 250f), 'h' to PointF(594f, 250f),
            'j' to PointF(702f, 250f), 'k' to PointF(810f, 250f), 'l' to PointF(918f, 250f),
            'z' to PointF(162f, 400f), 'x' to PointF(270f, 400f), 'c' to PointF(378f, 400f),
            'v' to PointF(486f, 400f), 'b' to PointF(594f, 400f), 'n' to PointF(702f, 400f),
            'm' to PointF(810f, 400f)
        )
        predictionEngine.updateKeyCenters(qwertyCenters)

        fun touchesFor(word: String): List<TouchPoint> =
            word.mapNotNull { ch -> qwertyCenters[ch]?.let { TouchPoint(ch, it.x, it.y) } }

        // Vecino horizontal en el centro exacto de la tecla vecina: "yp" -> "yo"
        assertEquals(
            "yo",
            predictionEngine.getAutocorrection("yp", touchPoints = touchesFor("yp"))?.text?.lowercase()
        )
        // Vecinos verticales/diagonales (antes bloqueados por fuzzyMaxDist=0.85 y BeamSearch):
        assertEquals(
            "yo",
            predictionEngine.getAutocorrection("yl", touchPoints = touchesFor("yl"))?.text?.lowercase()
        )
        assertEquals(
            "no",
            predictionEngine.getAutocorrection("nl", touchPoints = touchesFor("nl"))?.text?.lowercase()
        )
        assertEquals(
            "te",
            predictionEngine.getAutocorrection("td", touchPoints = touchesFor("td"))?.text?.lowercase()
        )
        assertEquals(
            "de",
            predictionEngine.getAutocorrection("dw", touchPoints = touchesFor("dw"))?.text?.lowercase()
        )
        assertEquals(
            "la",
            predictionEngine.getAutocorrection("lq", touchPoints = touchesFor("lq"))?.text?.lowercase()
        )
        // Toque ligeramente alto en 'k' (hacia 'i') debe preferir "mi" sobre la abreviatura "km"
        val mkTouchesNearI = listOf(
            TouchPoint('m', 810f, 400f),
            TouchPoint('k', 810f, 195f)
        )
        assertEquals(
            "mi",
            predictionEngine.getAutocorrection("mk", touchPoints = mkTouchesNearI)?.text?.lowercase()
        )
        // Omisión y transposición en palabras de 2-3 letras con touchPoints reales:
        assertEquals(
            "que",
            predictionEngine.getAutocorrection("qe", touchPoints = touchesFor("qe"))?.text?.lowercase()
        )
        assertEquals(
            "que",
            predictionEngine.getAutocorrection("qeu", touchPoints = touchesFor("qeu"))?.text?.lowercase()
        )
        assertEquals(
            "hola",
            predictionEngine.getAutocorrection("hoal", touchPoints = touchesFor("hoal"))?.text?.lowercase()
        )
        assertEquals(
            "hola",
            predictionEngine.getAutocorrection("holaa", touchPoints = touchesFor("holaa"))?.text?.lowercase()
        )
        // Palabra de 4 letras con 2 errores adyacentes: "jpla" -> "hola", y "hoks" -> "hola" o "hoja"
        assertEquals(
            "hola",
            predictionEngine.getAutocorrection("jpla", touchPoints = touchesFor("jpla"))?.text?.lowercase()
        )
        val hoksCorr = predictionEngine.getAutocorrection("hoks", touchPoints = touchesFor("hoks"))?.text?.lowercase()
        assertTrue("Se esperaba 'hola' u 'hoja' para 'hoks', fue: $hoksCorr", hoksCorr == "hola" || hoksCorr == "hoja")
        // Desambiguación diacrítica sobre corrección corta: "dime qeu" -> "qué"
        assertEquals(
            "qué",
            predictionEngine.getAutocorrection("qeu", previousWord = "dime", touchPoints = touchesFor("qeu"))?.text?.lowercase()
        )

        // Prefijos válidos siguen protegidos incluso con touchPoints reales
        assertNull(predictionEngine.getAutocorrection("ho", touchPoints = touchesFor("ho")))
        assertNull(predictionEngine.getAutocorrection("hol", touchPoints = touchesFor("hol")))
        assertNull(predictionEngine.getAutocorrection("oy", touchPoints = touchesFor("oy")))
    }

    @Test
    fun testGestureLivePreviewReturnsSuggestionsQuickly() {
        val keyMap = listOf(
            PredictionEngine.CharPoint('q', 54f, 100f),
            PredictionEngine.CharPoint('w', 162f, 100f),
            PredictionEngine.CharPoint('e', 270f, 100f),
            PredictionEngine.CharPoint('r', 378f, 100f),
            PredictionEngine.CharPoint('t', 486f, 100f),
            PredictionEngine.CharPoint('y', 594f, 100f),
            PredictionEngine.CharPoint('u', 702f, 100f),
            PredictionEngine.CharPoint('i', 810f, 100f),
            PredictionEngine.CharPoint('o', 918f, 100f),
            PredictionEngine.CharPoint('p', 1026f, 100f),
            PredictionEngine.CharPoint('a', 54f, 250f),
            PredictionEngine.CharPoint('s', 162f, 250f),
            PredictionEngine.CharPoint('d', 270f, 250f),
            PredictionEngine.CharPoint('f', 378f, 250f),
            PredictionEngine.CharPoint('g', 486f, 250f),
            PredictionEngine.CharPoint('h', 594f, 250f),
            PredictionEngine.CharPoint('j', 702f, 250f),
            PredictionEngine.CharPoint('k', 810f, 250f),
            PredictionEngine.CharPoint('l', 918f, 250f),
            PredictionEngine.CharPoint('z', 162f, 400f),
            PredictionEngine.CharPoint('x', 270f, 400f),
            PredictionEngine.CharPoint('c', 378f, 400f),
            PredictionEngine.CharPoint('v', 486f, 400f),
            PredictionEngine.CharPoint('b', 594f, 400f),
            PredictionEngine.CharPoint('n', 702f, 400f),
            PredictionEngine.CharPoint('m', 810f, 400f)
        )
        val fullHolaPoints = listOf(
            PointF(594f, 250f), // h
            PointF(750f, 175f),
            PointF(918f, 100f), // o
            PointF(918f, 250f), // l
            PointF(486f, 250f),
            PointF(54f, 250f)   // a
        )
        val liveResults = predictionEngine.getGestureSuggestions(
            points = fullHolaPoints,
            keyMap = keyMap,
            limit = 4,
            livePreview = true
        )
        assertTrue("El modo livePreview debe devolver sugerencias", liveResults.isNotEmpty())
        assertTrue("El gesto h-o-l-a en livePreview debe incluir 'hola': ${liveResults.map { it.text }}",
            liveResults.any { it.text.equals("hola", ignoreCase = true) })
    }

    private fun fullSpanishQwertyKeyMap(): List<PredictionEngine.CharPoint> = listOf(
        PredictionEngine.CharPoint('q', 54f, 100f),
        PredictionEngine.CharPoint('w', 162f, 100f),
        PredictionEngine.CharPoint('e', 270f, 100f),
        PredictionEngine.CharPoint('r', 378f, 100f),
        PredictionEngine.CharPoint('t', 486f, 100f),
        PredictionEngine.CharPoint('y', 594f, 100f),
        PredictionEngine.CharPoint('u', 702f, 100f),
        PredictionEngine.CharPoint('i', 810f, 100f),
        PredictionEngine.CharPoint('o', 918f, 100f),
        PredictionEngine.CharPoint('p', 1026f, 100f),
        PredictionEngine.CharPoint('a', 54f, 250f),
        PredictionEngine.CharPoint('s', 162f, 250f),
        PredictionEngine.CharPoint('d', 270f, 250f),
        PredictionEngine.CharPoint('f', 378f, 250f),
        PredictionEngine.CharPoint('g', 486f, 250f),
        PredictionEngine.CharPoint('h', 594f, 250f),
        PredictionEngine.CharPoint('j', 702f, 250f),
        PredictionEngine.CharPoint('k', 810f, 250f),
        PredictionEngine.CharPoint('l', 918f, 250f),
        PredictionEngine.CharPoint('ñ', 1026f, 250f),
        PredictionEngine.CharPoint('z', 162f, 400f),
        PredictionEngine.CharPoint('x', 270f, 400f),
        PredictionEngine.CharPoint('c', 378f, 400f),
        PredictionEngine.CharPoint('v', 486f, 400f),
        PredictionEngine.CharPoint('b', 594f, 400f),
        PredictionEngine.CharPoint('n', 702f, 400f),
        PredictionEngine.CharPoint('m', 810f, 400f)
    )

    private fun buildSwipeTrace(
        word: String,
        keyMap: List<PredictionEngine.CharPoint>,
        stepsPerSegment: Int = 4
    ): Pair<List<PointF>, List<Long>> {
        val byChar = keyMap.associateBy { it.char }
        val pts = mutableListOf<PointF>()
        val times = mutableListOf<Long>()
        var now = 0L
        var prevPt: PredictionEngine.CharPoint? = null
        var prevChar: Char? = null

        for (ch in word) {
            val cp = byChar[ch] ?: continue
            if (prevPt == null) {
                pts.add(PointF(cp.x, cp.y))
                times.add(now)
            } else if (prevChar == ch) {
                // Pausa (dwell) para letra doble
                now += 110L
                pts.add(PointF(cp.x + 2f, cp.y + 1f))
                times.add(now)
            } else {
                for (step in 1..stepsPerSegment) {
                    val f = step.toFloat() / stepsPerSegment
                    now += 14L
                    pts.add(
                        PointF(
                            prevPt.x + (cp.x - prevPt.x) * f,
                            prevPt.y + (cp.y - prevPt.y) * f
                        )
                    )
                    times.add(now)
                }
            }
            prevPt = cp
            prevChar = ch
        }
        return pts to times
    }

    @Test
    fun testGestureAccuracyOnFullQwertyIncludingLateAlphabetReturnAndShortWords() {
        val keyMap = fullSpanishQwertyKeyMap()

        // Palabras comunes + prefijos tardíos (co/cu/po/pu/to/mu/nu) + cortas (2 letras) + retorno/bucle (oso/ese/somos)
        val expectedTopWords = listOf(
            "hola", "casa", "como", "cuando", "por", "porque", "todo", "punto",
            "mundo", "nunca", "nuevo", "tiempo", "bueno", "perro", "oso", "ese",
            "somos", "no", "yo", "de", "la"
        )
        for (target in expectedTopWords) {
            val (pts, ts) = buildSwipeTrace(target, keyMap)
            val results = predictionEngine.getGestureSuggestions(pts, keyMap, limit = 5, timestamps = ts)
            assertTrue("Debe devolver resultados para '$target'", results.isNotEmpty())
            val topText = PredictionEngine.stripAccentsStatic(results.first().text.lowercase())
            assertEquals(
                "Para el trazo '$target', el #1 debe ser '$target' pero fue ${results.map { "${it.text}(${"%.2f".format(it.confidence)})" }}",
                target,
                topText
            )
            assertTrue(
                "Confianza del trazo limpio '$target' debe superar el umbral de commit (${results.first().confidence})",
                results.first().confidence >= 0.30f
            )
        }

        // En QWERTY español CON tecla 'ñ', deslizar n-i-n-o también debe encontrar "niño"
        val (ninoPts, ninoTs) = buildSwipeTrace("nino", keyMap)
        val ninoResults = predictionEngine.getGestureSuggestions(ninoPts, keyMap, limit = 5, timestamps = ninoTs)
        assertEquals(
            "Deslizar n-i-n-o en QWERTY español debe resolver 'niño': ${ninoResults.map { it.text }}",
            "niño",
            ninoResults.firstOrNull()?.text?.lowercase()
        )

        // Contexto de bigrama binario: "buenos" + trazo "dias" -> "días"
        val (diasPts, diasTs) = buildSwipeTrace("dias", keyMap)
        val diasResults = predictionEngine.getGestureSuggestions(diasPts, keyMap, limit = 5, previousWord = "buenos", timestamps = diasTs)
        assertEquals(
            "Con contexto 'buenos', el trazo 'dias' debe priorizar 'días': ${diasResults.map { it.text }}",
            "días",
            diasResults.firstOrNull()?.text?.lowercase()
        )
    }

    @Test
    fun testGestureEnglishContractionsAndGarbageRejection() = runBlocking {
        val keyMap = fullSpanishQwertyKeyMap()

        // Garabato absurdo sin palabra válida no debe producir alta confianza
        val (scribblePts, scribbleTs) = buildSwipeTrace("qmzpqxp", keyMap)
        val scribbleResults = predictionEngine.getGestureSuggestions(scribblePts, keyMap, limit = 3, timestamps = scribbleTs)
        assertTrue(
            "Un garabato inválido no debe superar el umbral de commit: ${scribbleResults.map { "${it.text}(${it.confidence})" }}",
            scribbleResults.isEmpty() || scribbleResults.first().confidence < 0.08f
        )

        // Contracciones en inglés (apóstrofo ignorado espacialmente)
        predictionEngine.initialize("en")
        val (dontPts, dontTs) = buildSwipeTrace("dont", keyMap)
        val dontResults = predictionEngine.getGestureSuggestions(dontPts, keyMap, limit = 5, timestamps = dontTs)
            .map { it.text.lowercase() }
        assertTrue("El trazo 'dont' en inglés debe incluir \"don't\": $dontResults", dontResults.contains("don't"))
        predictionEngine.initialize("es")
    }

    @Test
    fun testProximityMapsQwertyAndHexagonalConsistency() = runBlocking {
        val engine = com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine()

        // 1. QWERTY con fila numérica: las letras deben calcular proximidad sin distorsión de dígitos
        engine.layoutType = "qwerty"
        engine.language = "es"
        engine.showNumberRow = true
        val qwertyKeys = engine.buildLayout(1080f, com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine.LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val qwertyLetterCenters = qwertyKeys
            .filter { it.type == com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine.KeyType.CHAR && it.value.length == 1 && it.value[0].isLetter() }
            .associate { it.value[0].lowercaseChar() to PointF(it.cx, it.cy) }
        assertTrue("QWERTY español debe tener 27 letras (a-z + ñ)", qwertyLetterCenters.size == 27)
        predictionEngine.setLayoutType("qwerty")
        predictionEngine.updateKeyCenters(qwertyLetterCenters)

        // En QWERTY, 's' es adyacente a 'a', por lo que "hosa" debe corregir a "hola" o "casa" / "cawa" -> "casa"
        val qwertyTypo = predictionEngine.getSuggestions("hols", limit = 5).map { it.text.lowercase() }
        assertTrue("En QWERTY 'hols' (s junto a a) debe sugerir 'hola': $qwertyTypo", qwertyTypo.contains("hola"))

        // 2. Cambiar a Hexagonal (sin tecla 'ñ' dedicada): debe limpiar lexicalCache y aplicar proximidad hexagonal + fallback de 'ñ'->'n'
        engine.layoutType = "default"
        val hexKeys = engine.buildLayout(1080f, com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine.LayoutMode.ALPHA, "basic", 0, shifted = false, capsLock = false)
        val hexLetterCenters = hexKeys
            .filter { it.type == com.example.mantiskeyboard.ui.keyboard.components.KeyboardLayoutEngine.KeyType.CHAR && it.value.length == 1 && it.value[0].isLetter() }
            .associate { it.value[0].lowercaseChar() to PointF(it.cx, it.cy) }
        assertTrue("Hexagonal debe tener 26 letras (a-z)", hexLetterCenters.size == 26)
        predictionEngine.setLayoutType("default")
        predictionEngine.updateKeyCenters(hexLetterCenters)

        // En Hexagonal, 'n' está junto a 't' y 'l'; escribir "nino" debe seguir sugiriendo "niño" gracias al fallback de 'ñ'->'n'
        val hexEnye = predictionEngine.getSuggestions("nino", limit = 5).map { it.text.lowercase() }
        assertTrue("En Hexagonal 'nino' debe sugerir 'niño': $hexEnye", hexEnye.contains("niño"))
    }

    @Test
    fun testEmailSuggestionsAreNotPrematureAndRespectFieldContext() {
        val email = "miguel98@gmail.com"
        predictionEngine.addUserWord(email)
        try {
            // En campo normal: 1, 2 y 3 caracteres NO deben sugerir el correo
            assertFalse(
                "No debe sugerir correo con 1 letra en campo normal",
                predictionEngine.getSuggestions("m", limit = 10, isEmailField = false).any { it.text.equals(email, ignoreCase = true) }
            )
            assertFalse(
                "No debe sugerir correo con 2 letras en campo normal",
                predictionEngine.getSuggestions("mi", limit = 10, isEmailField = false).any { it.text.equals(email, ignoreCase = true) }
            )
            assertFalse(
                "No debe sugerir correo con 3 letras en campo normal",
                predictionEngine.getSuggestions("mig", limit = 10, isEmailField = false).any { it.text.equals(email, ignoreCase = true) }
            )

            // En campo normal: con 4+ letras o con '@' SÍ debe sugerirse y sin capitalizar
            val normalFourChars = predictionEngine.getSuggestions("Migu", limit = 10, isEmailField = false)
            assertTrue(
                "Debe sugerir correo a partir de 4 caracteres en campo normal: ${normalFourChars.map { it.text }}",
                normalFourChars.any { it.text == email }
            )
            val normalWithAt = predictionEngine.getSuggestions("miguel98@", limit = 10, isEmailField = false)
            assertTrue(
                "Debe sugerir correo al escribir '@': ${normalWithAt.map { it.text }}",
                normalWithAt.any { it.text == email }
            )

            // En campo de tipo email: 1 y 2 letras no, pero 3 letras SÍ
            assertFalse(
                "No debe sugerir correo con 1 letra incluso en campo email",
                predictionEngine.getSuggestions("m", limit = 10, isEmailField = true).any { it.text.equals(email, ignoreCase = true) }
            )
            assertFalse(
                "No debe sugerir correo con 2 letras incluso en campo email",
                predictionEngine.getSuggestions("mi", limit = 10, isEmailField = true).any { it.text.equals(email, ignoreCase = true) }
            )
            val emailFieldThreeChars = predictionEngine.getSuggestions("Mig", limit = 10, isEmailField = true)
            assertTrue(
                "Debe sugerir correo a partir de 3 caracteres en campo email sin capitalizar: ${emailFieldThreeChars.map { it.text }}",
                emailFieldThreeChars.any { it.text == email }
            )
        } finally {
            predictionEngine.removeUserWord(email)
        }
    }

    @Test
    fun testLearnFromInputRejectsNumbersAndDigitTokens() {
        val forbiddenTokens = listOf("2026", "100", "10:30", "1.500", "12/05/2026", "555-1234", "5pm", "100km", "abc123")
        for (token in forbiddenTokens) {
            repeat(3) {
                predictionEngine.learnFromInput(token, prev1 = "hola")
            }
            predictionEngine.learnFromInput(token, prev1 = "hola", boostImmediate = true)
            assertFalse(
                "learnFromInput no debe guardar '$token' en el diccionario personal",
                predictionEngine.getUserWords().any { it.equals(token, ignoreCase = true) }
            )
        }
    }
}
