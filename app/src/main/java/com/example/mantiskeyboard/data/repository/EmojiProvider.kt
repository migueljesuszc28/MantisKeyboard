package com.example.mantiskeyboard.data.repository

import android.content.Context
import android.graphics.Paint
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import androidx.core.graphics.PaintCompat
import androidx.emoji2.text.EmojiCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.io.StringReader
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class EmojibaseItem(
    val unicode: String = "",
    val emoji: String = "",
    val text: String = "",
    val label: String = "",
    val hexcode: String? = null,
    val group: Int? = null,
    val subgroup: Int? = null,
    val order: Int? = null,
    val gender: Int? = null,
    val tags: List<String>? = null,
    val skins: List<EmojibaseItem>? = null,
    val emoticon: JsonEmoticon? = null
) {
    val resolvedUnicode: String
        get() = unicode.ifEmpty { emoji }.ifEmpty { text }
}

@Serializable(with = JsonEmoticonSerializer::class)
sealed class JsonEmoticon {
    @Serializable
    data class Single(val value: String) : JsonEmoticon()
    @Serializable
    data class Multiple(val values: List<String>) : JsonEmoticon()
}

object JsonEmoticonSerializer : KSerializer<JsonEmoticon> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor
    override fun serialize(encoder: Encoder, value: JsonEmoticon) {}
    override fun deserialize(decoder: Decoder): JsonEmoticon {
        val input = decoder as? JsonDecoder ?: return JsonEmoticon.Multiple(emptyList())
        val element = input.decodeJsonElement()
        return when (element) {
            is JsonArray -> JsonEmoticon.Multiple(
                element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
            )
            is JsonPrimitive -> JsonEmoticon.Single(element.contentOrNull.orEmpty())
            else -> JsonEmoticon.Multiple(emptyList())
        }
    }
}

object EmojiProvider {
    data class EmojiCategory(
        val name: String,
        val icon: String,
        val emojis: List<String>
    )

    data class EmojiFamily(
        val neutral: String? = null,
        val male: String? = null,
        val female: String? = null,
        val allVariations: List<String> = emptyList()
    )

    sealed class EmojiGridItem {
        data class Header(val name: String, val categoryIndex: Int) : EmojiGridItem()
        data class Emoji(
            val code: String,
            val category: String,
            val categoryIndex: Int,
            val canonical: String,
            val family: EmojiFamily
        ) : EmojiGridItem()
    }

    private data class EmojiSearchEntry(
        val unicode: String,
        val normalizedLabelEs: String,
        val normalizedLabelEn: String,
        val labelWordsEs: Set<String>,
        val labelWordsEn: Set<String>,
        val keywordsEs: Set<String>,
        val keywordsEn: Set<String>,
        val emoticons: Set<String>,
        val order: Int
    )

    @Volatile
    private var emojiToFamily: Map<String, EmojiFamily> = emptyMap()
    @Volatile
    private var skinVariantsMap: Map<String, List<String>> = emptyMap()
    @Volatile
    private var searchEntries: List<EmojiSearchEntry> = emptyList()
    @Volatile
    private var keywordExactIndexEs: Map<String, List<String>> = emptyMap()
    @Volatile
    private var keywordExactIndexEn: Map<String, List<String>> = emptyMap()
    @Volatile
    private var variationGridCache = ConcurrentHashMap<String, List<List<String>>>()
    private val skinToneRegex = "[\uD83C\uDFFB-\uD83C\uDFFF]".toRegex()
    private val diacriticRegex = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val nonAlphaNumRegex = Regex("[^a-z0-9ñ\\s]")
    private val whitespaceRegex = Regex("\\s+")
    private val genderSuffixRegex = Regex("-200D-264[02]")
    private val personPrefixRegex = Regex("(1F468|1F469|1F9D1)-200D-")

    @Volatile
    private var rawCategories: List<EmojiCategory> = emptyList()
    @Volatile
    private var supportCache = ConcurrentHashMap<String, Boolean>()
    @Volatile
    private var emojiSupportEvaluatorOverride: ((String) -> Boolean)? = null
    private val glyphCheckPaint = ThreadLocal.withInitial { Paint() }
    private val systemHasEmojiFont: Boolean by lazy {
        try {
            PaintCompat.hasGlyph(Paint(), "\uD83D\uDE00")
        } catch (_: Throwable) {
            false
        }
    }

    @Volatile
    var categories: List<EmojiCategory> = emptyList()
        private set

    @Volatile
    var flatGridItems: List<EmojiGridItem> = emptyList()
        private set

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _categoriesFlow = MutableStateFlow<List<EmojiCategory>>(emptyList())
    val categoriesFlow: StateFlow<List<EmojiCategory>> = _categoriesFlow.asStateFlow()

    private val _catalogVersion = MutableStateFlow(0)
    val catalogVersion: StateFlow<Int> = _catalogVersion.asStateFlow()

    private val _searchIndexVersion = MutableStateFlow(0)
    val searchIndexVersion: StateFlow<Int> = _searchIndexVersion.asStateFlow()

    private fun resolveReadyEmojiCompat(): EmojiCompat? {
        return try {
            if (EmojiCompat.isConfigured()) {
                val compat = EmojiCompat.get()
                if (compat.loadState == EmojiCompat.LOAD_STATE_SUCCEEDED) compat else null
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun isEmojiSupported(emoji: String): Boolean {
        if (emoji.isBlank()) return false
        emojiSupportEvaluatorOverride?.let { return it(emoji) }
        supportCache[emoji]?.let { return it }

        val supported = computeEmojiSupport(emoji, resolveReadyEmojiCompat(), glyphCheckPaint.get() ?: Paint())
        supportCache[emoji] = supported
        return supported
    }

    private fun isEmojiSupportedFast(emoji: String, emojiCompat: EmojiCompat?, paint: Paint): Boolean {
        if (emoji.isBlank()) return false
        emojiSupportEvaluatorOverride?.let { return it(emoji) }
        supportCache[emoji]?.let { return it }

        val supported = computeEmojiSupport(emoji, emojiCompat, paint)
        supportCache[emoji] = supported
        return supported
    }

    private fun computeEmojiSupport(emoji: String, emojiCompat: EmojiCompat?, paint: Paint): Boolean {
        if (emojiCompat != null) {
            val match = try {
                emojiCompat.getEmojiMatch(emoji, Int.MAX_VALUE)
            } catch (_: Throwable) {
                EmojiCompat.EMOJI_UNSUPPORTED
            }
            if (match == EmojiCompat.EMOJI_SUPPORTED) {
                return true
            }
        }

        if (!systemHasEmojiFont) {
            // En entornos JVM/Robolectric sin fuente del sistema no filtramos el catálogo
            return emojiCompat == null
        }

        return try {
            PaintCompat.hasGlyph(paint, emoji)
        } catch (_: Throwable) {
            false
        }
    }

    private val catalogLock = Any()

    fun onEmojiCompatInitialized() {
        if (emojiSupportEvaluatorOverride == null && resolveReadyEmojiCompat() == null) {
            return
        }
        synchronized(catalogLock) {
            supportCache = ConcurrentHashMap()
            variationGridCache = ConcurrentHashMap()
            if (rawCategories.isNotEmpty()) {
                rebuildVisibleCatalog()
            } else {
                _catalogVersion.value = _catalogVersion.value + 1
            }
        }
    }

    internal fun setEmojiSupportEvaluatorForTest(evaluator: ((String) -> Boolean)?) {
        synchronized(catalogLock) {
            emojiSupportEvaluatorOverride = evaluator
            supportCache = ConcurrentHashMap()
            variationGridCache = ConcurrentHashMap()
            if (rawCategories.isNotEmpty()) {
                rebuildVisibleCatalog()
            }
        }
    }

    private fun rebuildVisibleCatalog() {
        synchronized(catalogLock) {
            val source = rawCategories
            if (source.isEmpty()) return
            variationGridCache = ConcurrentHashMap()

            val emojiCompat = resolveReadyEmojiCompat()
            val paint = glyphCheckPaint.get() ?: Paint()
            val familyLookup = emojiToFamily

            val filteredCategories = ArrayList<EmojiCategory>(source.size)
            for (cat in source) {
                if (cat.name == "Recientes") {
                    filteredCategories.add(cat)
                } else {
                    val supportedList = ArrayList<String>(cat.emojis.size)
                    for (code in cat.emojis) {
                        if (isEmojiSupportedFast(code, emojiCompat, paint)) {
                            supportedList.add(code)
                        }
                    }
                    if (supportedList.isNotEmpty()) {
                        filteredCategories.add(cat.copy(emojis = supportedList))
                    }
                }
            }

            val flatItems = ArrayList<EmojiGridItem>(2048)
            filteredCategories.forEachIndexed { index, category ->
                if (category.name != "Recientes") {
                    flatItems.add(EmojiGridItem.Header(category.name, index))
                    category.emojis.forEach { code ->
                        val family = familyLookup[code] ?: EmojiFamily(neutral = code, allVariations = listOf(code))
                        val canonical = family.neutral ?: code
                        flatItems.add(EmojiGridItem.Emoji(code, category.name, index, canonical, family))
                    }
                }
            }

            categories = filteredCategories
            flatGridItems = flatItems
            _categoriesFlow.value = filteredCategories
            _isLoaded.value = true
            _catalogVersion.value = _catalogVersion.value + 1
        }
    }

    val skinToneModifiers = listOf(
        "", "\uD83C\uDFFB", "\uD83C\uDFFC", "\uD83C\uDFFD", "\uD83C\uDFFE", "\uD83C\uDFFF"
    )

    private val groupNames = mapOf(
        0 to "Principales", 1 to "Personas", 3 to "Animales", 4 to "Comida",
        5 to "Lugares", 6 to "Actividades", 7 to "Objetos", 8 to "Símbolos", 9 to "Banderas"
    )

    private val categoryIcons = mapOf(
        "Principales" to "😀", "Personas" to "👋", "Animales" to "🐱",
        "Comida" to "🍏", "Actividades" to "⚽", "Lugares" to "🚗",
        "Objetos" to "💡", "Símbolos" to "🔣", "Banderas" to "🏳️"
    )

    private val countryAliases = mapOf(
        "US" to listOf("eeuu", "usa", "estados unidos", "united states", "america"),
        "ES" to listOf("espana", "españa", "spain"),
        "MX" to listOf("mexico", "méxico"),
        "AR" to listOf("argentina"),
        "CO" to listOf("colombia"),
        "CL" to listOf("chile"),
        "PE" to listOf("peru", "perú"),
        "VE" to listOf("venezuela"),
        "BR" to listOf("brasil", "brazil"),
        "EC" to listOf("ecuador"),
        "GT" to listOf("guatemala"),
        "CU" to listOf("cuba"),
        "PR" to listOf("puerto rico"),
        "UY" to listOf("uruguay"),
        "BO" to listOf("bolivia"),
        "PY" to listOf("paraguay"),
        "CR" to listOf("costa rica"),
        "PA" to listOf("panama", "panamá"),
        "DO" to listOf("dominicana", "republica dominicana", "república dominicana", "dominican republic"),
        "HN" to listOf("honduras"),
        "NI" to listOf("nicaragua"),
        "SV" to listOf("el salvador", "salvador"),
        "CA" to listOf("canada", "canadá"),
        "FR" to listOf("francia", "france"),
        "DE" to listOf("alemania", "germany"),
        "IT" to listOf("italia", "italy"),
        "JP" to listOf("japon", "japón", "japan"),
        "CN" to listOf("china"),
        "GB" to listOf("inglaterra", "england", "reino unido", "united kingdom", "uk", "gran bretaña", "great britain"),
        "RU" to listOf("rusia", "russia"),
        "KR" to listOf("corea", "corea del sur", "korea", "south korea"),
        "KP" to listOf("corea del norte", "north korea"),
        "UA" to listOf("ucrania", "ukraine"),
        "PT" to listOf("portugal"),
        "NL" to listOf("paises bajos", "países bajos", "holanda", "netherlands", "holland"),
        "BE" to listOf("belgica", "bélgica", "belgium"),
        "CH" to listOf("suiza", "switzerland"),
        "AT" to listOf("austria"),
        "GR" to listOf("grecia", "greece"),
        "TR" to listOf("turquia", "turquía", "turkey"),
        "MA" to listOf("marruecos", "morocco"),
        "EG" to listOf("egipto", "egypt"),
        "ZA" to listOf("sudafrica", "sudáfrica", "south africa"),
        "AU" to listOf("australia"),
        "NZ" to listOf("nueva zelanda", "new zealand"),
        "PL" to listOf("polonia", "poland"),
        "SE" to listOf("suecia", "sweden"),
        "NO" to listOf("noruega", "norway"),
        "DK" to listOf("dinamarca", "denmark"),
        "FI" to listOf("finlandia", "finland"),
        "IE" to listOf("irlanda", "ireland")
    )

    private val slangKeywordsEs = mapOf(
        "😂" to listOf("jaja", "jajaja", "risa", "gracioso", "chiste"),
        "🤣" to listOf("jaja", "jajaja", "risa", "carcajada", "gracioso"),
        "❤️" to listOf("amor", "te amo", "te quiero", "corazon"),
        "😍" to listOf("amor", "enamorado", "encanta"),
        "🔥" to listOf("fuego", "brutal", "genial", "top"),
        "👍" to listOf("ok", "bien", "listo", "vale", "acuerdo", "perfecto"),
        "👌" to listOf("ok", "perfecto", "genial"),
        "😭" to listOf("llorar", "triste", "pena"),
        "😢" to listOf("triste", "pena", "llorar"),
        "🙏" to listOf("gracias", "por favor", "amen", "rezar"),
        "🎉" to listOf("fiesta", "celebrar", "felicidades", "cumple"),
        "🥳" to listOf("fiesta", "cumple", "cumpleaños", "celebrar"),
        "💰" to listOf("dinero", "plata", "efectivo"),
        "😴" to listOf("sueño", "dormir", "cansado"),
        "🤔" to listOf("pensar", "duda", "hmm"),
        "🗿" to listOf("moyai", "moai", "piedra", "cara de piedra")
    )

    private val slangKeywordsEn = mapOf(
        "😂" to listOf("lol", "lmao", "haha", "funny", "laugh"),
        "🤣" to listOf("lol", "lmao", "rofl", "haha", "funny", "laugh"),
        "❤️" to listOf("love", "heart", "ily"),
        "😍" to listOf("love", "crush", "heart"),
        "🔥" to listOf("fire", "lit", "hot", "awesome"),
        "👍" to listOf("ok", "yes", "good", "nice", "thumbs", "agree"),
        "👌" to listOf("ok", "okay", "perfect", "nice"),
        "😭" to listOf("cry", "crying", "sad", "sob"),
        "😢" to listOf("sad", "cry", "tear"),
        "🙏" to listOf("thanks", "thank", "please", "pray"),
        "🎉" to listOf("party", "congrats", "celebrate", "birthday"),
        "🥳" to listOf("party", "birthday", "celebrate"),
        "💰" to listOf("money", "cash", "rich"),
        "😴" to listOf("sleep", "sleepy", "tired"),
        "🤔" to listOf("think", "hmm", "wonder"),
        "🗿" to listOf("moyai", "moai", "stone face")
    )

    private val stopWordsEs = setOf(
        "de", "del", "la", "el", "los", "las", "un", "una", "unos", "unas", "con", "en", "y", "o", "para", "por", "mi", "su"
    )

    private val stopWordsEn = setOf(
        "the", "of", "and", "with", "a", "an", "in", "on", "for", "to", "at", "by", "or"
    )

    private val allStopWords = stopWordsEs + stopWordsEn

    fun normalizeText(text: String): String {
        if (text.isEmpty()) return ""
        var needsFallback = false
        for (i in 0 until text.length) {
            if (text[i] >= '\u0100') {
                needsFallback = true
                break
            }
        }
        if (needsFallback) {
            val temp = Normalizer.normalize(text, Normalizer.Form.NFD)
            val noDiacritics = temp.replace(diacriticRegex, "")
            return noDiacritics.lowercase(java.util.Locale.ROOT)
                .replace(nonAlphaNumRegex, " ")
                .replace(whitespaceRegex, " ")
                .trim()
        }

        val sb = StringBuilder(text.length)
        var lastWasSpace = true
        for (i in 0 until text.length) {
            val c = text[i]
            val mapped = when (c) {
                in 'a'..'z', in '0'..'9' -> c
                in 'A'..'Z' -> (c.code + 32).toChar()
                'ñ', 'Ñ' -> 'n'
                'á', 'à', 'â', 'ä', 'ã', 'å', 'Á', 'À', 'Â', 'Ä', 'Ã', 'Å' -> 'a'
                'é', 'è', 'ê', 'ë', 'É', 'È', 'Ê', 'Ë' -> 'e'
                'í', 'ì', 'î', 'ï', 'Í', 'Ì', 'Î', 'Ï' -> 'i'
                'ó', 'ò', 'ô', 'ö', 'õ', 'Ó', 'Ò', 'Ô', 'Ö', 'Õ' -> 'o'
                'ú', 'ù', 'û', 'ü', 'Ú', 'Ù', 'Û', 'Ü' -> 'u'
                'ç', 'Ç' -> 'c'
                'ý', 'ÿ', 'Ý', 'Ÿ' -> 'y'
                else -> ' '
            }
            if (mapped == ' ') {
                if (!lastWasSpace) {
                    sb.append(' ')
                    lastWasSpace = true
                }
            } else {
                sb.append(mapped)
                lastWasSpace = false
            }
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
            sb.setLength(sb.length - 1)
        }
        return sb.toString()
    }

    private fun addNormalizedWords(normalized: String, out: MutableSet<String>) {
        if (normalized.isEmpty()) return
        var start = 0
        val len = normalized.length
        while (start < len) {
            val spaceIdx = normalized.indexOf(' ', start)
            if (spaceIdx < 0) {
                if (start < len) out.add(normalized.substring(start))
                break
            }
            if (spaceIdx > start) {
                out.add(normalized.substring(start, spaceIdx))
            }
            start = spaceIdx + 1
        }
    }

    private fun extractEmoticons(item: EmojibaseItem?): List<String> {
        return when (val emo = item?.emoticon) {
            is JsonEmoticon.Single -> listOf(emo.value.trim().lowercase(java.util.Locale.ROOT)).filter { it.isNotEmpty() }
            is JsonEmoticon.Multiple -> emo.values.map { it.trim().lowercase(java.util.Locale.ROOT) }.filter { it.isNotEmpty() }
            null -> emptyList()
        }
    }

    private fun singularizeToken(token: String): List<String> {
        if (token.length <= 3) return listOf(token)
        val variants = mutableListOf(token)
        if (token.endsWith("ces") && token.length > 4) {
            variants.add(token.dropLast(3) + "z")
        }
        if (token.endsWith("ies") && token.length > 4) {
            variants.add(token.dropLast(3) + "y")
        }
        if (token.endsWith("es") && token.length > 4) {
            variants.add(token.dropLast(2))
        }
        if (token.endsWith("s") && !token.endsWith("ss")) {
            variants.add(token.dropLast(1))
        }
        return variants.distinct()
    }

    private fun openAssetOrFile(context: Context, assetName: String): InputStream? {
        return try {
            context.assets.open(assetName)
        } catch (_: Exception) {
            val file = File("src/main/assets/$assetName").takeIf { it.exists() }
                ?: File("app/src/main/assets/$assetName").takeIf { it.exists() }
            file?.inputStream()
        }
    }

    @Volatile
    private var isCatalogInitialized = false
    @Volatile
    private var isInitialized = false
    @Volatile
    private var pendingRootToMembers: Map<String, List<EmojibaseItem>>? = null
    private val catalogInitLock = Any()
    private val searchInitLock = Any()

    internal fun decodeEmojiDataset(rawJson: String): List<EmojibaseItem> {
        return StringReader(rawJson).use { decodeEmojiDataset(it) }
    }

    private fun decodeEmojiDataset(reader: Reader): List<EmojibaseItem> {
        JsonReader(reader).use { jr ->
            jr.isLenient = true
            return when (jr.peek()) {
                JsonToken.BEGIN_ARRAY -> readEmojibaseArray(jr)
                JsonToken.BEGIN_OBJECT -> {
                    var result: List<EmojibaseItem> = emptyList()
                    jr.beginObject()
                    while (jr.hasNext()) {
                        val name = jr.nextName()
                        if ((name == "emojis" || name == "data" || name == "items") && jr.peek() == JsonToken.BEGIN_ARRAY) {
                            result = readEmojibaseArray(jr)
                        } else {
                            jr.skipValue()
                        }
                    }
                    jr.endObject()
                    result
                }
                else -> emptyList()
            }
        }
    }

    private fun readEmojibaseArray(jr: JsonReader): List<EmojibaseItem> {
        val list = ArrayList<EmojibaseItem>(2048)
        jr.beginArray()
        while (jr.hasNext()) {
            if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                val item = readEmojibaseItem(jr)
                if (item.unicode.isNotBlank()) {
                    list.add(item)
                }
            } else {
                jr.skipValue()
            }
        }
        jr.endArray()
        return list
    }

    private fun readEmojibaseItem(jr: JsonReader): EmojibaseItem {
        var unicode = ""
        var emoji = ""
        var text = ""
        var label = ""
        var hexcode: String? = null
        var group: Int? = null
        var subgroup: Int? = null
        var order: Int? = null
        var gender: Int? = null
        var tags: List<String>? = null
        var skins: List<EmojibaseItem>? = null
        var emoticon: JsonEmoticon? = null

        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "unicode" -> if (jr.peek() != JsonToken.NULL) unicode = jr.nextString() else jr.nextNull()
                "emoji" -> if (jr.peek() != JsonToken.NULL) emoji = jr.nextString() else jr.nextNull()
                "text" -> if (jr.peek() != JsonToken.NULL) text = jr.nextString() else jr.nextNull()
                "label" -> if (jr.peek() != JsonToken.NULL) label = jr.nextString() else jr.nextNull()
                "hexcode" -> if (jr.peek() != JsonToken.NULL) hexcode = jr.nextString() else jr.nextNull()
                "group" -> if (jr.peek() == JsonToken.NUMBER) group = jr.nextInt() else jr.skipValue()
                "subgroup" -> if (jr.peek() == JsonToken.NUMBER) subgroup = jr.nextInt() else jr.skipValue()
                "order" -> if (jr.peek() == JsonToken.NUMBER) order = jr.nextInt() else jr.skipValue()
                "gender" -> if (jr.peek() == JsonToken.NUMBER) gender = jr.nextInt() else jr.skipValue()
                "tags" -> {
                    if (jr.peek() == JsonToken.BEGIN_ARRAY) {
                        val tagList = ArrayList<String>(4)
                        jr.beginArray()
                        while (jr.hasNext()) {
                            if (jr.peek() == JsonToken.STRING) tagList.add(jr.nextString()) else jr.skipValue()
                        }
                        jr.endArray()
                        tags = tagList
                    } else {
                        jr.skipValue()
                    }
                }
                "skins" -> {
                    if (jr.peek() == JsonToken.BEGIN_ARRAY) {
                        val skinList = ArrayList<EmojibaseItem>(5)
                        jr.beginArray()
                        while (jr.hasNext()) {
                            if (jr.peek() == JsonToken.BEGIN_OBJECT) {
                                val skin = readEmojibaseItem(jr)
                                if (skin.unicode.isNotBlank()) skinList.add(skin)
                            } else {
                                jr.skipValue()
                            }
                        }
                        jr.endArray()
                        skins = skinList
                    } else {
                        jr.skipValue()
                    }
                }
                "emoticon" -> {
                    emoticon = when (jr.peek()) {
                        JsonToken.STRING -> JsonEmoticon.Single(jr.nextString())
                        JsonToken.BEGIN_ARRAY -> {
                            val emoList = ArrayList<String>(2)
                            jr.beginArray()
                            while (jr.hasNext()) {
                                if (jr.peek() == JsonToken.STRING) {
                                    val s = jr.nextString()
                                    if (s.isNotBlank()) emoList.add(s)
                                } else {
                                    jr.skipValue()
                                }
                            }
                            jr.endArray()
                            JsonEmoticon.Multiple(emoList)
                        }
                        else -> {
                            jr.skipValue()
                            null
                        }
                    }
                }
                else -> jr.skipValue()
            }
        }
        jr.endObject()

        val resolved = unicode.ifEmpty { emoji }.ifEmpty { text }
        return EmojibaseItem(
            unicode = resolved,
            emoji = emoji,
            text = text,
            label = label,
            hexcode = hexcode,
            group = group,
            subgroup = subgroup,
            order = order,
            gender = gender,
            tags = tags,
            skins = skins,
            emoticon = emoticon
        )
    }

    private fun normalizeHexcode(hex: String?): String {
        return hex?.uppercase(java.util.Locale.ROOT)?.replace("-FE0F", "")?.trim().orEmpty()
    }

    /**
     * Inicializa únicamente el catálogo visible de emojis (Fases 1–3) para abrir el panel sin esperar
     * al índice bilingüe de búsqueda (Fase 4). Seguro ante concurrencia con [initialize].
     */
    fun ensureCatalogReady(context: Context) {
        if (isCatalogInitialized) return
        synchronized(catalogInitLock) {
            if (isCatalogInitialized) return
            try {
                val loadedEmojis = openAssetOrFile(context, "emojis.json")?.use { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 32 * 1024).use { reader ->
                        decodeEmojiDataset(reader)
                    }
                } ?: throw IllegalStateException("emojis.json not found")

                // FASE 1: Identificación estricta de variaciones (Skins)
                val newSkinVariantsMap = HashMap<String, List<String>>(loadedEmojis.size / 4)
                val variationUnicodes = HashSet<String>(loadedEmojis.size)
                for (item in loadedEmojis) {
                    val skins = item.skins
                    if (!skins.isNullOrEmpty()) {
                        val baseChar = item.resolvedUnicode
                        val skinChars = ArrayList<String>(skins.size)
                        for (skin in skins) {
                            val skinChar = skin.resolvedUnicode
                            if (skinChar.isNotEmpty()) {
                                skinChars.add(skinChar)
                                variationUnicodes.add(skinChar)
                            }
                        }
                        if (baseChar.isNotEmpty() && skinChars.isNotEmpty()) {
                            newSkinVariantsMap[baseChar] = skinChars
                        }
                    }
                }
                skinVariantsMap = newSkinVariantsMap

                // FASE 2: Agrupación por Concepto (Familias)
                val baseEmojis = loadedEmojis.filter { !variationUnicodes.contains(it.resolvedUnicode) }

                val familiesMap = baseEmojis.groupBy { item ->
                    val hex = item.hexcode ?: ""
                    val isSocialGroup = item.subgroup == 30
                    val hasMultiplePeople = hex.split("-").count { it.startsWith("1F46") || it.startsWith("1F9D") } > 1

                    if (isSocialGroup || hasMultiplePeople) {
                        "social_${item.resolvedUnicode}"
                    } else {
                        val isProfession = hex.contains("200D") && (hex.startsWith("1F468") || hex.startsWith("1F469") || hex.startsWith("1F9D1"))
                        val conceptHex = hex.replace("-FE0F", "")
                            .replace(genderSuffixRegex, "")
                            .replace(personPrefixRegex, "")

                        if (isProfession) "profession_$conceptHex" else "family_$conceptHex"
                    }
                }

                val builtEmojiToFamily = HashMap<String, EmojiFamily>(familiesMap.size * 6)
                val rootsToInclude = HashSet<String>(familiesMap.size * 2)
                val rootToMembers = HashMap<String, List<EmojibaseItem>>(familiesMap.size * 2)

                familiesMap.forEach { (_, members) ->
                    var neutral: String? = null
                    var male: String? = null
                    var female: String? = null

                    members.forEach { m ->
                        val hex = m.hexcode ?: ""
                        val char = m.resolvedUnicode
                        when {
                            hex.contains("2642") || hex.startsWith("1F468") -> male = char
                            hex.contains("2640") || hex.startsWith("1F469") -> female = char
                            else -> neutral = char
                        }
                    }

                    val root = neutral ?: male ?: female ?: members.first().resolvedUnicode
                    rootsToInclude.add(root)
                    rootToMembers[root] = members

                    val allVars = members.flatMap { m ->
                        listOf(m.resolvedUnicode) + (m.skins?.map { it.resolvedUnicode }?.filter { it.isNotEmpty() } ?: emptyList())
                    }.distinct()

                    val family = EmojiFamily(neutral, male, female, allVars)

                    members.forEach { m ->
                        builtEmojiToFamily[m.resolvedUnicode] = family
                        m.skins?.forEach { skin ->
                            val skinChar = skin.resolvedUnicode
                            if (skinChar.isNotEmpty()) builtEmojiToFamily[skinChar] = family
                        }
                    }
                }
                emojiToFamily = builtEmojiToFamily

                // FASE 3: Construcción de Categorías en una sola pasada O(N) y publicación inmediata para la UI
                val rootItemsByGroup = HashMap<Int, MutableList<EmojibaseItem>>(groupNames.size * 2)
                for (item in baseEmojis) {
                    val g = item.group ?: continue
                    if (rootsToInclude.contains(item.resolvedUnicode)) {
                        rootItemsByGroup.getOrPut(g) { ArrayList() }.add(item)
                    }
                }

                val categoryList = ArrayList<EmojiCategory>(groupNames.size + 1)
                categoryList.add(EmojiCategory("Recientes", "🕒", emptyList()))

                groupNames.forEach { (groupId, name) ->
                    val itemsInGroup = rootItemsByGroup[groupId]
                    if (!itemsInGroup.isNullOrEmpty()) {
                        itemsInGroup.sortWith(compareBy({ it.subgroup ?: 0 }, { it.order ?: 0 }))
                        val filteredUnicodes = itemsInGroup.map { it.resolvedUnicode }
                        categoryList.add(EmojiCategory(name, categoryIcons[name] ?: "❓", filteredUnicodes))
                    }
                }

                pendingRootToMembers = rootToMembers
                rawCategories = categoryList
                rebuildVisibleCatalog()
                isCatalogInitialized = true
            } catch (e: Exception) {
                Log.e("EmojiProvider", "Error cargando catálogo de emojis: ${e.message}", e)
                synchronized(catalogLock) {
                    val fallback = listOf(EmojiCategory("Recientes", "🕒", emptyList()))
                    rawCategories = fallback
                    categories = fallback
                    _categoriesFlow.value = fallback
                    _catalogVersion.value = _catalogVersion.value + 1
                }
            }
        }
    }

    fun initialize(context: Context) {
        if (isInitialized) return
        ensureCatalogReady(context)
        if (!isCatalogInitialized) return

        synchronized(searchInitLock) {
            if (isInitialized) return
            val rootToMembers = pendingRootToMembers ?: return
            try {
            // FASE 4: Carga de inglés e Índice de Búsqueda Bilingüe (ES + EN + Emoticonos)
            val loadedEmojisEn = openAssetOrFile(context, "emojis_en.json")?.use { stream ->
                try {
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 32 * 1024).use { reader ->
                        decodeEmojiDataset(reader)
                    }
                } catch (e: Exception) {
                    Log.w("EmojiProvider", "Error parsing emojis_en.json: ${e.message}")
                    emptyList()
                }
            } ?: emptyList()

            val enEmojiMap = HashMap<String, EmojibaseItem>(loadedEmojisEn.size * 2)
            val enHexMap = HashMap<String, EmojibaseItem>(loadedEmojisEn.size * 2)
            for (enItem in loadedEmojisEn) {
                val enChar = enItem.resolvedUnicode
                if (enChar.isNotEmpty()) enEmojiMap[enChar] = enItem
                val normHex = normalizeHexcode(enItem.hexcode)
                if (normHex.isNotEmpty()) enHexMap[normHex] = enItem
                enItem.skins?.forEach { skin ->
                    val skinChar = skin.resolvedUnicode
                    if (skinChar.isNotEmpty()) enEmojiMap[skinChar] = skin
                    val skinHex = normalizeHexcode(skin.hexcode)
                    if (skinHex.isNotEmpty()) enHexMap[skinHex] = skin
                }
            }

            val newSearchEntries = ArrayList<EmojiSearchEntry>(rootToMembers.size)

            rootToMembers.forEach { (rootUnicode, members) ->
                val primaryEs = members.firstOrNull { it.resolvedUnicode == rootUnicode } ?: members.first()
                val primaryEn = enEmojiMap[rootUnicode]
                    ?: enHexMap[normalizeHexcode(primaryEs.hexcode)]
                    ?: members.firstNotNullOfOrNull {
                        enEmojiMap[it.resolvedUnicode] ?: enHexMap[normalizeHexcode(it.hexcode)]
                    }

                val normLabelEs = normalizeText(primaryEs.label)
                val normLabelEn = normalizeText(primaryEn?.label ?: "")

                val labelWordsEs = HashSet<String>(4)
                addNormalizedWords(normLabelEs, labelWordsEs)
                val labelWordsEn = HashSet<String>(4)
                addNormalizedWords(normLabelEn, labelWordsEn)

                val keywordsEs = HashSet<String>(8)
                val keywordsEn = HashSet<String>(8)
                val emoticons = HashSet<String>(2)

                for (member in members) {
                    val mLabelEs = normalizeText(member.label)
                    addNormalizedWords(mLabelEs, keywordsEs)

                    member.tags?.forEach { tag ->
                        val normTag = normalizeText(tag)
                        addNormalizedWords(normTag, keywordsEs)

                        val upperTag = tag.uppercase(java.util.Locale.ROOT)
                        countryAliases[upperTag]?.forEach { alias ->
                            val normAlias = normalizeText(alias)
                            addNormalizedWords(normAlias, keywordsEs)
                            addNormalizedWords(normAlias, keywordsEn)
                        }
                    }

                    if (mLabelEs.startsWith("bandera")) {
                        keywordsEs.add("bandera")
                        keywordsEs.add("banderas")
                        keywordsEs.add("pais")
                        keywordsEs.add("paises")
                        val countryPart = mLabelEs.removePrefix("bandera").trim()
                        if (countryPart.isNotEmpty()) {
                            addNormalizedWords(countryPart, keywordsEs)
                        }
                    }

                    emoticons.addAll(extractEmoticons(member))

                    val enMember = enEmojiMap[member.resolvedUnicode] ?: enHexMap[normalizeHexcode(member.hexcode)]
                    if (enMember != null) {
                        val mLabelEn = normalizeText(enMember.label)
                        addNormalizedWords(mLabelEn, keywordsEn)

                        enMember.tags?.forEach { tag ->
                            val normTag = normalizeText(tag)
                            addNormalizedWords(normTag, keywordsEn)
                        }

                        if (mLabelEn.startsWith("flag")) {
                            keywordsEn.add("flag")
                            keywordsEn.add("flags")
                            keywordsEn.add("country")
                            keywordsEn.add("countries")
                            val countryPart = mLabelEn.removePrefix("flag").trim()
                            if (countryPart.isNotEmpty()) {
                                addNormalizedWords(countryPart, keywordsEn)
                            }
                        }

                        emoticons.addAll(extractEmoticons(enMember))
                    }
                }

                slangKeywordsEs[rootUnicode]?.forEach { slang ->
                    val words = normalizeText(slang).split(" ").filter { it.isNotEmpty() }
                    if (words.size == 1) keywordsEs.add(words[0])
                    else words.filter { !stopWordsEs.contains(it) }.forEach { keywordsEs.add(it) }
                }
                slangKeywordsEn[rootUnicode]?.forEach { slang ->
                    val words = normalizeText(slang).split(" ").filter { it.isNotEmpty() }
                    if (words.size == 1) keywordsEn.add(words[0])
                    else words.filter { !stopWordsEn.contains(it) }.forEach { keywordsEn.add(it) }
                }

                newSearchEntries.add(
                    EmojiSearchEntry(
                        unicode = rootUnicode,
                        normalizedLabelEs = normLabelEs,
                        normalizedLabelEn = normLabelEn,
                        labelWordsEs = labelWordsEs,
                        labelWordsEn = labelWordsEn,
                        keywordsEs = keywordsEs,
                        keywordsEn = keywordsEn,
                        emoticons = emoticons,
                        order = primaryEs.order ?: 9999
                    )
                )
            }

            val rawIndexEs = HashMap<String, MutableList<EmojiSearchEntry>>(2048)
            val rawIndexEn = HashMap<String, MutableList<EmojiSearchEntry>>(2048)
            for (entry in newSearchEntries) {
                for (kw in entry.keywordsEs) {
                    if (kw.length >= 2) {
                        rawIndexEs.getOrPut(kw) { ArrayList(4) }.add(entry)
                    }
                }
                for (kw in entry.keywordsEn) {
                    if (kw.length >= 2) {
                        rawIndexEn.getOrPut(kw) { ArrayList(4) }.add(entry)
                    }
                }
            }
            keywordExactIndexEs = rawIndexEs.mapValues { (kw, list) ->
                list.sortedWith(
                    compareBy<EmojiSearchEntry> {
                        when {
                            it.normalizedLabelEs == kw -> 0
                            it.labelWordsEs.contains(kw) -> 1
                            else -> 2
                        }
                    }.thenBy { it.order }
                ).map { it.unicode }.distinct()
            }
            keywordExactIndexEn = rawIndexEn.mapValues { (kw, list) ->
                list.sortedWith(
                    compareBy<EmojiSearchEntry> {
                        when {
                            it.normalizedLabelEn == kw -> 0
                            it.labelWordsEn.contains(kw) -> 1
                            else -> 2
                        }
                    }.thenBy { it.order }
                ).map { it.unicode }.distinct()
            }

            searchEntries = newSearchEntries
            pendingRootToMembers = null
            isInitialized = true
            _searchIndexVersion.value = _searchIndexVersion.value + 1
        } catch (e: Exception) {
            Log.e("EmojiProvider", "Error construyendo índice de búsqueda de emojis: ${e.message}", e)
        }
        }
    }

    fun getEmojiFamily(emoji: String): EmojiFamily = emojiToFamily[emoji] ?: EmojiFamily(neutral = emoji, allVariations = listOf(emoji))

    fun getCanonicalEmoji(emoji: String): String {
        return getEmojiFamily(emoji.replace(skinToneRegex, "")).neutral ?: emoji.replace(skinToneRegex, "")
    }

    fun getGenderedVariant(emoji: String, genderIndex: Int): String {
        val family = getEmojiFamily(emoji.replace(skinToneRegex, ""))
        return when (genderIndex) {
            1 -> family.male ?: family.neutral ?: family.female
            2 -> family.female ?: family.neutral ?: family.male
            else -> family.neutral ?: family.male ?: family.female
        } ?: emoji
    }

    fun getEmojiVariationGrid(emoji: String): List<List<String>> {
        variationGridCache[emoji]?.let { return it }
        val family = getEmojiFamily(emoji)
        if (family.allVariations.size <= 1) {
            variationGridCache[emoji] = emptyList()
            return emptyList()
        }
        val roots = listOfNotNull(family.neutral, family.male, family.female).distinct()
        val emojiCompat = resolveReadyEmojiCompat()
        val paint = glyphCheckPaint.get() ?: Paint()

        val grid = roots.map { root ->
            skinToneModifiers.map { modifier ->
                applySkinTone(root, modifier)
            }.distinct().filter { isEmojiSupportedFast(it, emojiCompat, paint) }
        }.filter { it.isNotEmpty() }

        val result = if (grid.isEmpty() || (grid.size == 1 && grid[0].size <= 1)) emptyList() else grid
        variationGridCache[emoji] = result
        return result
    }

    fun applySkinTone(emoji: String, modifier: String): String {
        val baseEmoji = emoji.replace(skinToneRegex, "")
        if (modifier.isEmpty()) return baseEmoji

        val skinList = skinVariantsMap[baseEmoji]
        if (skinList != null) {
            val skinEmoji = skinList.find { it.contains(modifier) }
            if (skinEmoji != null) return skinEmoji
        }

        val family = emojiToFamily[baseEmoji]
        if (family != null) {
            for (variant in family.allVariations) {
                if (variant.contains(modifier) && variant.replace(skinToneRegex, "") == baseEmoji) return variant
            }
        }
        return emoji
    }

    fun resolvePreferredVariant(
        emoji: String,
        stickyVariants: Map<String, String>
    ): String {
        if (emoji.isBlank() || stickyVariants.isEmpty()) return emoji
        val canonical = getCanonicalEmoji(emoji)
        val preferred = stickyVariants[canonical] ?: stickyVariants[emoji] ?: return emoji
        if (preferred.isBlank()) return emoji
        return if (isEmojiSupported(preferred)) preferred else emoji
    }

    fun searchContextualEmojis(
        query: String,
        locale: String = "es",
        limit: Int = 2,
        stickyVariants: Map<String, String> = emptyMap()
    ): List<String> {
        val normQuery = normalizeText(query)
        if (normQuery.length < 2) return emptyList()
        val index = if (locale.startsWith("en", ignoreCase = true)) keywordExactIndexEn else keywordExactIndexEs
        for (variant in singularizeToken(normQuery)) {
            if (variant.length < 2) continue
            val exactHits = index[variant]
            if (!exactHits.isNullOrEmpty()) {
                val supportedHits = exactHits.filter { isEmojiSupported(it) }
                if (supportedHits.isNotEmpty()) {
                    val resolvedHits = if (stickyVariants.isEmpty()) {
                        supportedHits
                    } else {
                        supportedHits.map { resolvePreferredVariant(it, stickyVariants) }.distinct()
                    }
                    return if (resolvedHits.size <= limit) resolvedHits else resolvedHits.take(limit)
                }
            }
        }
        return emptyList()
    }

    private fun bestKeywordScore(
        keywords: Set<String>,
        tokenVariants: List<String>,
        exactScore: Int,
        prefixScore: Int,
        containsScore: Int
    ): Int {
        var best = 0
        for (kw in keywords) {
            for (variant in tokenVariants) {
                val candidate = when {
                    kw == variant -> exactScore
                    kw.startsWith(variant) -> prefixScore
                    kw.contains(variant) -> containsScore
                    else -> 0
                }
                if (candidate > best) {
                    best = candidate
                    if (best == exactScore) return best
                }
            }
        }
        return best
    }

    fun searchEmojis(query: String, locale: String = "es"): List<String> {
        val trimmedRaw = query.trim().lowercase(java.util.Locale.ROOT)
        if (trimmedRaw.isEmpty()) return emptyList()

        val normQuery = normalizeText(query)
        val allTokens = normQuery.split(" ").filter { it.isNotEmpty() }
        val tokens = if (allTokens.size > 1) {
            val filtered = allTokens.filter { !allStopWords.contains(it) }
            if (filtered.isNotEmpty()) filtered else allTokens
        } else {
            allTokens
        }

        val preferEnglish = locale.startsWith("en", ignoreCase = true)
        val tokenVariantsList = tokens.map { singularizeToken(it) }

        data class ScoredEmoji(val unicode: String, val score: Int, val order: Int)
        val scoredResults = mutableListOf<ScoredEmoji>()

        for (entry in searchEntries) {
            if (!isEmojiSupported(entry.unicode)) continue
            var score = 0

            // 1. Coincidencia directa con emoticonos ASCII (p. ej. ":)", "<3", ":D")
            if (entry.emoticons.isNotEmpty() && trimmedRaw.length >= 2) {
                var bestEmoScore = 0
                for (emo in entry.emoticons) {
                    val s = when {
                        emo == trimmedRaw -> 320
                        emo.startsWith(trimmedRaw) -> 180
                        else -> 0
                    }
                    if (s > bestEmoScore) bestEmoScore = s
                }
                score += bestEmoScore
            }

            if (normQuery.isNotEmpty()) {
                val primaryLabel = if (preferEnglish) entry.normalizedLabelEn else entry.normalizedLabelEs
                val secondaryLabel = if (preferEnglish) entry.normalizedLabelEs else entry.normalizedLabelEn

                if (primaryLabel.isNotEmpty()) {
                    score += when {
                        primaryLabel == normQuery -> 320
                        primaryLabel.startsWith(normQuery) -> 210
                        primaryLabel.contains(normQuery) -> 130
                        else -> 0
                    }
                }
                if (secondaryLabel.isNotEmpty()) {
                    score += when {
                        secondaryLabel == normQuery -> 260
                        secondaryLabel.startsWith(normQuery) -> 170
                        secondaryLabel.contains(normQuery) -> 100
                        else -> 0
                    }
                }

                val primaryKeywords = if (preferEnglish) entry.keywordsEn else entry.keywordsEs
                val secondaryKeywords = if (preferEnglish) entry.keywordsEs else entry.keywordsEn

                var matchedTokenCount = 0
                for (variants in tokenVariantsList) {
                    val primaryScore = bestKeywordScore(
                        keywords = primaryKeywords,
                        tokenVariants = variants,
                        exactScore = 90,
                        prefixScore = 55,
                        containsScore = 25
                    )
                    val secondaryScore = bestKeywordScore(
                        keywords = secondaryKeywords,
                        tokenVariants = variants,
                        exactScore = 70,
                        prefixScore = 42,
                        containsScore = 18
                    )
                    val tokenScore = maxOf(primaryScore, secondaryScore)
                    if (tokenScore > 0) {
                        score += tokenScore
                        matchedTokenCount++
                    }
                }

                if (tokenVariantsList.isNotEmpty() && matchedTokenCount == tokenVariantsList.size) {
                    score += 100
                }
            }

            if (score > 0) {
                scoredResults.add(ScoredEmoji(entry.unicode, score, entry.order))
            }
        }

        return scoredResults
            .sortedWith(compareByDescending<ScoredEmoji> { it.score }.thenBy { it.order })
            .map { it.unicode }
            .distinct()
    }
}
