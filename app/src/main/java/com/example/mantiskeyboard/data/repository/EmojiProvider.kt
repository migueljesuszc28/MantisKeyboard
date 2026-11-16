package com.example.mantiskeyboard.data.repository

import android.content.Context
import android.util.Log
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.text.Normalizer

@Serializable
data class EmojibaseItem(
    val unicode: String,
    val label: String,
    val hexcode: String? = null,
    val group: Int? = null,
    val subgroup: Int? = null,
    val order: Int? = null,
    val gender: Int? = null,
    val tags: List<String>? = null,
    val skins: List<EmojibaseItem>? = null,
    val emoticon: JsonEmoticon? = null
)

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
        val input = decoder as? JsonDecoder ?: throw Exception("Solo JSON")
        val element = input.decodeJsonElement()
        return if (element is JsonArray) {
            JsonEmoticon.Multiple(element.map { it.toString().replace("\"", "") })
        } else {
            JsonEmoticon.Single(element.toString().replace("\"", ""))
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
        val keywordsEs: Set<String>,
        val keywordsEn: Set<String>,
        val emoticons: Set<String>,
        val order: Int
    )

    private val emojiToFamily = mutableMapOf<String, EmojiFamily>()
    private var skinVariantsMap: Map<String, List<String>> = emptyMap()
    @Volatile
    private var searchEntries: List<EmojiSearchEntry> = emptyList()
    @Volatile
    private var keywordExactIndexEs: Map<String, List<String>> = emptyMap()
    @Volatile
    private var keywordExactIndexEn: Map<String, List<String>> = emptyMap()
    private val skinToneRegex = "[\uD83C\uDFFB-\uD83C\uDFFF]".toRegex()
    private val diacriticRegex = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val nonAlphaNumRegex = Regex("[^a-z0-9ñ\\s]")
    private val whitespaceRegex = Regex("\\s+")
    private val genderSuffixRegex = Regex("-200D-264[02]")
    private val personPrefixRegex = Regex("(1F468|1F469|1F9D1)-200D-")

    var categories: List<EmojiCategory> = emptyList()
        private set

    var flatGridItems: List<EmojiGridItem> = emptyList()
        private set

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
        "🤔" to listOf("pensar", "duda", "hmm")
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
        "🤔" to listOf("think", "hmm", "wonder")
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
        val temp = Normalizer.normalize(text, Normalizer.Form.NFD)
        val noDiacritics = temp.replace(diacriticRegex, "")
        return noDiacritics.lowercase()
            .replace(nonAlphaNumRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
    }

    private fun extractEmoticons(item: EmojibaseItem?): List<String> {
        return when (val emo = item?.emoticon) {
            is JsonEmoticon.Single -> listOf(emo.value.trim().lowercase()).filter { it.isNotEmpty() }
            is JsonEmoticon.Multiple -> emo.values.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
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

    private fun readAssetOrFile(context: Context, assetName: String): String? {
        return try {
            context.assets.open(assetName).bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            val file = File("src/main/assets/$assetName").takeIf { it.exists() }
                ?: File("app/src/main/assets/$assetName").takeIf { it.exists() }
            file?.readText()
        }
    }

    @Volatile
    private var isInitializing = false

    fun initialize(context: Context) {
        if (categories.isNotEmpty() || isInitializing) return

        synchronized(this) {
            if (categories.isNotEmpty() || isInitializing) return
            isInitializing = true
        }

        try {
            val json = Json { ignoreUnknownKeys = true }
            val jsonStringEs = readAssetOrFile(context, "emojis.json")
                ?: throw IllegalStateException("emojis.json not found")
            val loadedEmojis = json.decodeFromString<List<EmojibaseItem>>(jsonStringEs)

            val loadedEmojisEn = readAssetOrFile(context, "emojis_en.json")?.let { enStr ->
                try {
                    json.decodeFromString<List<EmojibaseItem>>(enStr)
                } catch (e: Exception) {
                    Log.w("EmojiProvider", "Error parsing emojis_en.json: ${e.message}")
                    emptyList()
                }
            } ?: emptyList()

            val enEmojiMap = HashMap<String, EmojibaseItem>(loadedEmojisEn.size)
            for (enItem in loadedEmojisEn) {
                enEmojiMap[enItem.unicode] = enItem
                enItem.skins?.forEach { skin -> enEmojiMap[skin.unicode] = skin }
            }

            skinVariantsMap = loadedEmojis.mapNotNull { item ->
                val skins = item.skins?.map { it.unicode }?.takeIf { it.isNotEmpty() }
                if (skins != null) item.unicode to skins else null
            }.toMap()

            // FASE 1: Identificación estricta de variaciones (Skins)
            val variationUnicodes = mutableSetOf<String>()
            loadedEmojis.forEach { item ->
                item.skins?.forEach { skin ->
                    variationUnicodes.add(skin.unicode)
                }
            }

            // FASE 2: Agrupación por Concepto (Familias)
            val baseEmojis = loadedEmojis.filter { !variationUnicodes.contains(it.unicode) }

            val familiesMap = baseEmojis.groupBy { item ->
                val hex = item.hexcode ?: ""
                val isSocialGroup = item.subgroup in listOf(15, 16, 17)
                val hasMultiplePeople = hex.split("-").count { it.startsWith("1F46") || it.startsWith("1F9D") } > 1

                if (isSocialGroup || hasMultiplePeople) {
                    "social_${item.unicode}"
                } else {
                    val isProfession = hex.contains("200D") && (hex.startsWith("1F468") || hex.startsWith("1F469") || hex.startsWith("1F9D1"))
                    val conceptHex = hex.replace("-FE0F", "")
                        .replace(genderSuffixRegex, "")
                        .replace(personPrefixRegex, "")

                    if (isProfession) "profession_$conceptHex" else "family_$conceptHex"
                }
            }

            emojiToFamily.clear()
            val rootsToInclude = mutableSetOf<String>()
            val rootToMembers = HashMap<String, List<EmojibaseItem>>(familiesMap.size)

            familiesMap.forEach { (_, members) ->
                var neutral: String? = null
                var male: String? = null
                var female: String? = null

                members.forEach { m ->
                    val hex = m.hexcode ?: ""
                    when {
                        hex.contains("2642") || hex.startsWith("1F468") -> male = m.unicode
                        hex.contains("2640") || hex.startsWith("1F469") -> female = m.unicode
                        else -> neutral = m.unicode
                    }
                }

                val root = neutral ?: male ?: female ?: members.first().unicode
                rootsToInclude.add(root)
                rootToMembers[root] = members

                val allVars = members.flatMap { m ->
                    listOf(m.unicode) + (m.skins?.map { it.unicode } ?: emptyList())
                }.distinct()

                val family = EmojiFamily(neutral, male, female, allVars)

                members.forEach { m ->
                    emojiToFamily[m.unicode] = family
                    m.skins?.forEach { skin -> emojiToFamily[skin.unicode] = family }
                }
            }

            // FASE 3: Construcción de Categorías
            val categoryList = mutableListOf<EmojiCategory>()
            categoryList.add(EmojiCategory("Recientes", "🕒", emptyList()))

            groupNames.forEach { (groupId, name) ->
                val emojisInGroup = loadedEmojis.filter { it.group == groupId }
                val filteredUnicodes = emojisInGroup
                    .filter { rootsToInclude.contains(it.unicode) }
                    .sortedWith(compareBy({ it.subgroup ?: 0 }, { it.order ?: 0 }))
                    .map { it.unicode }

                if (filteredUnicodes.isNotEmpty()) {
                    categoryList.add(EmojiCategory(name, categoryIcons[name] ?: "❓", filteredUnicodes))
                }
            }

            // FASE 4: Índice de Búsqueda Bilingüe (ES + EN + Emoticonos) por concepto/raíz
            val newSearchEntries = ArrayList<EmojiSearchEntry>(rootsToInclude.size)

            rootToMembers.forEach { (rootUnicode, members) ->
                val primaryEs = members.firstOrNull { it.unicode == rootUnicode } ?: members.first()
                val primaryEn = enEmojiMap[rootUnicode] ?: members.firstNotNullOfOrNull { enEmojiMap[it.unicode] }

                val normLabelEs = normalizeText(primaryEs.label)
                val normLabelEn = normalizeText(primaryEn?.label ?: "")

                val keywordsEs = mutableSetOf<String>()
                val keywordsEn = mutableSetOf<String>()
                val emoticons = mutableSetOf<String>()

                for (member in members) {
                    val mLabelEs = normalizeText(member.label)
                    mLabelEs.split(" ").filter { it.isNotEmpty() }.forEach { keywordsEs.add(it) }

                    member.tags?.forEach { tag ->
                        val normTag = normalizeText(tag)
                        normTag.split(" ").filter { it.isNotEmpty() }.forEach { keywordsEs.add(it) }

                        val upperTag = tag.uppercase()
                        countryAliases[upperTag]?.forEach { alias ->
                            val normAlias = normalizeText(alias)
                            normAlias.split(" ").filter { it.isNotEmpty() }.forEach {
                                keywordsEs.add(it)
                                keywordsEn.add(it)
                            }
                        }
                    }

                    if (mLabelEs.startsWith("bandera")) {
                        keywordsEs.add("bandera")
                        keywordsEs.add("banderas")
                        keywordsEs.add("pais")
                        keywordsEs.add("paises")
                        val countryPart = mLabelEs.removePrefix("bandera").trim()
                        if (countryPart.isNotEmpty()) {
                            countryPart.split(" ").filter { it.isNotEmpty() }.forEach { keywordsEs.add(it) }
                        }
                    }

                    emoticons.addAll(extractEmoticons(member))

                    val enMember = enEmojiMap[member.unicode]
                    if (enMember != null) {
                        val mLabelEn = normalizeText(enMember.label)
                        mLabelEn.split(" ").filter { it.isNotEmpty() }.forEach { keywordsEn.add(it) }

                        enMember.tags?.forEach { tag ->
                            val normTag = normalizeText(tag)
                            normTag.split(" ").filter { it.isNotEmpty() }.forEach { keywordsEn.add(it) }
                        }

                        if (mLabelEn.startsWith("flag")) {
                            keywordsEn.add("flag")
                            keywordsEn.add("flags")
                            keywordsEn.add("country")
                            keywordsEn.add("countries")
                            val countryPart = mLabelEn.removePrefix("flag").trim()
                            if (countryPart.isNotEmpty()) {
                                countryPart.split(" ").filter { it.isNotEmpty() }.forEach { keywordsEn.add(it) }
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
                        keywordsEs = keywordsEs,
                        keywordsEn = keywordsEn,
                        emoticons = emoticons,
                        order = primaryEs.order ?: 9999
                    )
                )
            }

            val rawIndexEs = mutableMapOf<String, MutableList<EmojiSearchEntry>>()
            val rawIndexEn = mutableMapOf<String, MutableList<EmojiSearchEntry>>()
            for (entry in newSearchEntries) {
                for (kw in entry.keywordsEs) {
                    if (kw.length >= 2) {
                        rawIndexEs.getOrPut(kw) { mutableListOf() }.add(entry)
                    }
                }
                for (kw in entry.keywordsEn) {
                    if (kw.length >= 2) {
                        rawIndexEn.getOrPut(kw) { mutableListOf() }.add(entry)
                    }
                }
            }
            keywordExactIndexEs = rawIndexEs.mapValues { (kw, list) ->
                list.sortedWith(
                    compareBy<EmojiSearchEntry> {
                        when {
                            it.normalizedLabelEs == kw -> 0
                            it.normalizedLabelEs.split(" ").contains(kw) -> 1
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
                            it.normalizedLabelEn.split(" ").contains(kw) -> 1
                            else -> 2
                        }
                    }.thenBy { it.order }
                ).map { it.unicode }.distinct()
            }

            searchEntries = newSearchEntries
            categories = categoryList

            // Pre-calcular lista plana para el grid
            val flatItems = mutableListOf<EmojiGridItem>()
            categoryList.forEachIndexed { index, category ->
                if (category.name != "Recientes") {
                    flatItems.add(EmojiGridItem.Header(category.name, index))
                    category.emojis.forEach { code ->
                        val canonical = getCanonicalEmoji(code)
                        val family = getEmojiFamily(canonical)
                        flatItems.add(EmojiGridItem.Emoji(code, category.name, index, canonical, family))
                    }
                }
            }
            flatGridItems = flatItems
        } catch (e: Exception) {
            Log.e("EmojiProvider", "Error cargando emojis: ${e.message}", e)
            categories = listOf(EmojiCategory("Recientes", "🕒", emptyList()))
        } finally {
            synchronized(this) {
                isInitializing = false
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
        val family = getEmojiFamily(emoji)
        val roots = listOfNotNull(family.neutral, family.male, family.female).distinct()

        val grid = roots.map { root ->
            skinToneModifiers.map { modifier ->
                applySkinTone(root, modifier)
            }.distinct()
        }.filter { it.isNotEmpty() }

        if (grid.size == 1 && grid[0].size == 1) return emptyList()

        return grid
    }

    fun hasVariations(emoji: String): Boolean {
        val grid = getEmojiVariationGrid(emoji)
        if (grid.isEmpty()) return false
        val uniqueCount = grid.flatten().distinct().size
        return uniqueCount > 1
    }

    fun getEmojiVariations(emoji: String): List<String> = getEmojiFamily(emoji).allVariations

    fun supportsSkinTone(emoji: String): Boolean {
        val family = emojiToFamily[emoji]
        if (family != null) {
            return family.allVariations.any { variant -> !skinVariantsMap[variant].isNullOrEmpty() }
        }
        return !skinVariantsMap[emoji.replace(skinToneRegex, "")].isNullOrEmpty()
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

    fun searchContextualEmojis(
        query: String,
        locale: String = "es",
        limit: Int = 2
    ): List<String> {
        val normQuery = normalizeText(query)
        if (normQuery.length < 2) return emptyList()
        val index = if (locale.startsWith("en", ignoreCase = true)) keywordExactIndexEn else keywordExactIndexEs
        for (variant in singularizeToken(normQuery)) {
            if (variant.length < 2) continue
            val exactHits = index[variant]
            if (!exactHits.isNullOrEmpty()) {
                return if (exactHits.size <= limit) exactHits else exactHits.take(limit)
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
        val trimmedRaw = query.trim().lowercase()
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
