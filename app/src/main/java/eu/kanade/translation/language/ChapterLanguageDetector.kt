package eu.kanade.translation.language

import eu.kanade.translation.model.TranslationRecoveryPolicy
import eu.kanade.translation.recognizer.TextRecognizerLanguage
import java.util.Locale

enum class ChapterLanguageVerdictKind {
    ALREADY_IN_TARGET,
    NEEDS_TRANSLATION,
    INCONCLUSIVE,
}

data class LanguageDetectionResult(
    val langCode: String,
    val confidence: Float,
    val sampleBlocks: Int,
    val wordCount: Int,
    val scriptDominance: Float,
    val isInconclusive: Boolean,
)

data class ChapterLanguageVerdict(
    val kind: ChapterLanguageVerdictKind,
    val detectedLangCode: String,
    val confidence: Float,
    val targetLangCode: String,
    val metadataHint: String?,
    val reason: String,
)

/**
 * Zero-network local language classifier shared by Manga OCR, Live Translate, Download Auto-Translate,
 * Novel translation, and Telegram Cloud policies.
 *
 * Designed to avoid false positives on covers, credits, SFX/onomatopoeia, proper nouns, URLs, and
 * isolated foreign words while accurately identifying already-translated chapters and mismatched
 * source languages (e.g., input=EN, output=PT, real=KO).
 */
object ChapterLanguageDetector {

    const val DETECTOR_VERSION = 1
    private const val MAX_SAMPLE_CHARS = 2_400
    private const val MIN_CONFIDENCE_SKIP_CHAPTER = 0.62f
    private const val MIN_CONFIDENCE_SWITCH_SOURCE = 0.68f
    private const val MIN_LATIN_WORDS_FOR_CHAPTER = 6
    private const val MIN_LATIN_LETTERS_FOR_BLOCK = 10

    private val HTML_STRIP_SCRIPT_STYLE = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
    private val HTML_TAG = Regex("<[^>]+>")
    private val IMAGE_TOKEN = Regex("""\[\[IMG:[^\]]+\]\]""")
    private val URL_REGEX = Regex("""(?i)\b(?:https?://|www\.)\S+|\b[a-z0-9-]+\.(?:com|net|org|io|gg|xyz|me|info|br|tv|co)\b""")
    private val WORD_SPLIT = Regex("""[^\p{L}]+""")

    private val COMMON_SFX_OR_FILLER = setOf(
        "ha", "haha", "hahaha", "he", "hehe", "hm", "hmm", "uh", "ah", "oh", "eh", "ow", "ouch",
        "ugh", "arg", "aargh", "grr", "grrr", "shh", "psst", "phew", "sigh", "gasp", "tsk",
        "boom", "bang", "pow", "wham", "slam", "crash", "thud", "crack", "snap", "click", "clack",
        "swoosh", "whoosh", "zip", "zap", "bzzt", "ring", "ding", "dong", "knock", "tap", "drip",
        "splash", "splat", "thump", "bump", "roar", "screech", "rustle", "step", "creak", "pant",
        "cough", "sneeze", "yawn", "snore", "sob", "sniff", "wow", "yay", "ok", "okay", "hey",
        "kya", "kyaa", "ara", "eek", "oof", "pff", "pfft", "puff", "fwip", "fwoosh", "kaboom",
        "rs", "rsrs", "kkk", "kkkk", "zzt", "vroom", "honk", "beep", "boop", "tic", "toc",
    )

    private val METADATA_BRACKET_TAG_REGEX = Regex(
        """(?i)[\[\(\{]\s*(pt[\s_-]*br|pt[\s_-]*pt|portugu[eê]s|portuguese|en(?:g|[\s_-]*us|[\s_-]*gb)?|english|ingl[eê]s|es(?:p|[\s_-]*la|[\s_-]*es)?|espa[ñn]ol|spanish|jp|jpn|ja|japanese|japon[eê]s|kr|kor|ko|korean|coreano|cn|zh(?:[\s_-]*(?:hans|hant|cn|tw))?|chinese|chin[eê]s|fr|french|franc[eê]s|de|german|alem[aã]o|it|italian|italiano|ru|russian|russo|uk|ukrainian|id|indonesian|vi|vietnamese|th|thai|tr|turkish|pl|polish|nl|dutch|ar|arabic|[áa]rabe|fa|persian|farsi)\s*[\]\)\}]""",
    )

    private val STOPWORDS: Map<String, Set<String>> = mapOf(
        "pt" to setOf(
            "os", "as", "um", "uma", "uns", "umas", "em", "no", "na", "nos", "nas", "do", "da",
            "dos", "das", "ao", "aos", "que", "não", "nao", "para", "pra", "com", "como", "mais",
            "mas", "por", "pelo", "pela", "seu", "sua", "seus", "suas", "foi", "era", "eram",
            "havia", "ele", "ela", "eles", "elas", "isso", "isto", "aquilo", "esta", "está",
            "estão", "estao", "estou", "estava", "você", "voce", "vocês", "voces", "muito",
            "quando", "sobre", "entre", "ainda", "então", "entao", "também", "tambem", "são",
            "sao", "daquela", "daquele", "disse", "tudo", "porque", "aqui", "agora", "vai",
            "vou", "vamos", "pode", "posso", "tem", "tenho", "ter", "fazer", "feito", "sem",
            "mesmo", "nossa", "nosso", "meu", "minha", "seu", "onde", "qual", "quem", "ser",
            "sou", "somos", "só", "ate", "até", "já", "ja", "bem", "tão", "tao", "depois",
            "antes", "nunca", "sempre", "olá", "ola", "obrigado", "obrigada", "desculpa",
        ),
        "es" to setOf(
            "el", "la", "lo", "los", "las", "un", "una", "unos", "unas", "en", "al", "del",
            "es", "son", "que", "para", "con", "sin", "como", "más", "mas", "pero", "por",
            "sus", "fue", "era", "él", "ella", "ellos", "ellas", "esto", "esta", "está",
            "están", "estoy", "estaba", "muy", "cuando", "mientras", "entre", "sobre", "había",
            "habia", "también", "tambien", "donde", "entonces", "todo", "todos", "aunque",
            "quien", "dijo", "qué", "cómo", "pero", "hola", "gracias", "perdón", "ahora",
            "aquí", "aqui", "tengo", "tiene", "hacer", "puede", "puedo", "nosotros", "usted",
            "mi", "tu", "su", "nos", "te", "me", "se", "hay", "porque", "después", "antes",
        ),
        "en" to setOf(
            "the", "and", "that", "have", "has", "had", "for", "not", "with", "you", "your",
            "this", "these", "those", "but", "his", "her", "from", "they", "them", "their",
            "she", "him", "which", "would", "could", "should", "there", "here", "what", "when",
            "where", "who", "why", "how", "about", "were", "was", "are", "been", "being",
            "said", "into", "only", "just", "will", "shall", "don", "dont", "didn", "can",
            "cant", "won", "wont", "isn", "aren", "wasn", "weren", "very", "more", "some",
            "know", "think", "come", "going", "want", "like", "before", "after", "never",
            "always", "yes", "yeah", "wait", "please", "thank", "thanks", "sorry", "hello",
            "because", "while", "through", "something", "nothing", "anything", "everything",
        ),
        "fr" to setOf(
            "le", "la", "les", "des", "une", "un", "que", "qui", "est", "sont", "pour", "dans",
            "pas", "sur", "avec", "plus", "mais", "elle", "ils", "elles", "nous", "vous", "tout",
            "tous", "comme", "était", "etait", "aussi", "cette", "cet", "ces", "fait", "leurs",
            "entre", "sans", "donc", "être", "avoir", "suis", "chez", "même", "très", "bien",
            "merci", "bonjour", "salut", "pardon", "pourquoi", "quand", "où", "mon", "ton", "son",
            "aux", "par", "ce", "ne", "je", "tu", "il", "ça", "peux", "veux", "vais",
        ),
        "de" to setOf(
            "der", "die", "das", "den", "dem", "des", "und", "von", "zu", "zum", "zur", "mit",
            "sich", "auf", "für", "ist", "sind", "war", "waren", "nicht", "kein", "keine", "ein",
            "eine", "einen", "einem", "einer", "als", "auch", "nach", "wie", "bei", "aus", "noch",
            "aber", "wenn", "man", "werden", "wird", "ich", "du", "er", "sie", "wir", "ihr",
            "haben", "hat", "kann", "will", "hier", "jetzt", "danke", "bitte", "hallo", "warum",
            "schon", "nur", "sehr", "oder", "über", "unter", "durch", "was", "wer", "wo",
        ),
        "it" to setOf(
            "il", "lo", "la", "gli", "le", "un", "una", "che", "non", "per", "con", "sono",
            "sei", "siamo", "della", "dello", "delle", "degli", "nella", "nello", "nel", "come",
            "più", "piu", "anche", "questo", "questa", "questi", "queste", "stato", "stata",
            "era", "erano", "loro", "quando", "tutto", "tutti", "sempre", "quello", "quella",
            "dove", "perché", "ciao", "grazie", "scusa", "adesso", "qui", "molto", "ma", "di",
            "da", "in", "su", "fare", "può", "posso", "voglio", "cosa", "chi", "niente",
        ),
        "id" to setOf(
            "yang", "dan", "tidak", "itu", "ini", "aku", "kamu", "dia", "kita", "kami", "mereka",
            "dengan", "untuk", "dari", "pada", "juga", "sudah", "belum", "bisa", "akan", "ada",
            "tapi", "karena", "kalau", "saja", "apa", "siapa", "bagaimana", "kenapa", "dimana",
            "seperti", "lebih", "sangat", "semua", "orang", "hari", "bukan", "harus", "ingin",
            "bahkan", "masih", "lagi", "sampai", "setelah", "sebelum", "terima", "kasih", "maaf",
        ),
        "vi" to setOf(
            "không", "khong", "là", "của", "và", "có", "trong", "được", "này", "đó", "những",
            "các", "một", "người", "cho", "với", "tôi", "bạn", "anh", "em", "họ", "chúng",
            "nếu", "thì", "nhưng", "vì", "đã", "sẽ", "đang", "rất", "cũng", "chỉ", "lại",
            "về", "ra", "vào", "lên", "xuống", "gì", "sao", "đâu", "khi", "để", "nên", "mà",
        ),
        "tr" to setOf(
            "ve", "bir", "bu", "için", "ile", "ama", "değil", "var", "yok", "ben", "sen", "biz",
            "siz", "onlar", "gibi", "daha", "çok", "ne", "kim", "nasıl", "neden", "nerede",
            "kadar", "sonra", "önce", "şimdi", "burada", "çünkü", "eğer", "olarak", "olan",
            "bunu", "şunu", "bana", "sana", "evet", "hayır", "lütfen", "teşekkür", "özür",
        ),
        "pl" to setOf(
            "nie", "się", "jest", "że", "to", "na", "do", "w", "z", "i", "oraz", "ale", "jak",
            "co", "kto", "gdzie", "kiedy", "dlaczego", "ja", "ty", "on", "ona", "my", "wy", "oni",
            "dla", "przez", "przy", "już", "jeszcze", "bardzo", "tylko", "może", "muszę", "chcę",
            "będzie", "był", "była", "tak", "dziękuję", "proszę", "przepraszam", "tutaj", "teraz",
        ),
        "nl" to setOf(
            "de", "het", "een", "en", "van", "in", "is", "op", "te", "dat", "die", "niet", "voor",
            "met", "zijn", "was", "aan", "er", "maar", "om", "ook", "als", "bij", "nog", "wel",
            "ik", "jij", "je", "hij", "zij", "wij", "we", "jullie", "wat", "wie", "waar", "wanneer",
            "waarom", "hoe", "hier", "nu", "hebben", "kan", "wil", "zeer", "al", "uit", "naar",
        ),
    )

    fun normalizeCode(raw: String?): String {
        val clean = raw?.trim().orEmpty().lowercase(Locale.ROOT).replace('_', '-')
        if (clean.isEmpty() || clean == "all" || clean == "multi" || clean == "other" || clean == "auto" || clean == "local") {
            return ""
        }
        return when {
            clean == "portuguese" || clean == "português" || clean.startsWith("pt") -> "pt"
            clean == "english" || clean == "inglês" || clean == "ingles" || clean.startsWith("en") -> "en"
            clean == "japanese" || clean == "japonês" || clean == "japones" || clean.startsWith("ja") || clean == "jp" || clean == "jpn" -> "ja"
            clean == "korean" || clean == "coreano" || clean.startsWith("ko") || clean == "kr" || clean == "kor" -> "ko"
            clean == "chinese" || clean == "chinês" || clean == "chines" || clean.startsWith("zh") || clean == "cn" -> "zh"
            clean == "spanish" || clean == "español" || clean == "espanhol" || clean.startsWith("es") -> "es"
            clean == "french" || clean == "francês" || clean == "frances" || clean.startsWith("fr") -> "fr"
            clean == "german" || clean == "alemão" || clean == "alemao" || clean.startsWith("de") -> "de"
            clean == "italian" || clean == "italiano" || clean.startsWith("it") -> "it"
            clean == "russian" || clean == "russo" || clean.startsWith("ru") -> "ru"
            clean == "ukrainian" || clean == "ucraniano" || clean.startsWith("uk") -> "uk"
            clean == "indonesian" || clean.startsWith("id") || clean == "in" -> "id"
            clean == "vietnamese" || clean.startsWith("vi") -> "vi"
            clean == "thai" || clean.startsWith("th") -> "th"
            clean == "turkish" || clean.startsWith("tr") -> "tr"
            clean == "polish" || clean.startsWith("pl") -> "pl"
            clean == "dutch" || clean.startsWith("nl") -> "nl"
            clean == "hindi" || clean.startsWith("hi") -> "hi"
            clean == "arabic" || clean == "árabe" || clean == "arabe" || clean.startsWith("ar") -> "ar"
            clean == "persian" || clean == "farsi" || clean.startsWith("fa") -> "fa"
            clean == "hebrew" || clean.startsWith("he") || clean == "iw" -> "he"
            clean == "greek" || clean.startsWith("el") -> "el"
            else -> clean.substringBefore('-')
        }
    }

    fun isSameLanguage(first: String?, second: String?): Boolean {
        val a = normalizeCode(first)
        val b = normalizeCode(second)
        return a.isNotEmpty() && b.isNotEmpty() && a == b
    }

    fun isMultiOrUnknownSourceLang(raw: String?): Boolean {
        val clean = raw?.trim().orEmpty().lowercase(Locale.ROOT)
        return clean.isEmpty() || clean == "all" || clean == "multi" || clean == "other" || clean == "auto" || clean == "local"
    }

    /**
     * Extracts explicit language hints from chapter title/scanlator tags (e.g. `[PT-BR]`, `(ESP)`)
     * or falls back to the extension language if it is monolingual.
     */
    fun extractMetadataLanguageHint(
        chapterName: String? = null,
        chapterScanlator: String? = null,
        sourceLang: String? = null,
    ): String? {
        val combined = listOfNotNull(chapterName, chapterScanlator).joinToString(" ")
        if (combined.isNotBlank()) {
            val match = METADATA_BRACKET_TAG_REGEX.find(combined)
            if (match != null) {
                val normalized = normalizeCode(match.groupValues[1])
                if (normalized.isNotEmpty()) return normalized
            }
        }
        val normSrc = normalizeCode(sourceLang)
        return normSrc.takeIf { it.isNotEmpty() }
    }

    /**
     * Picks up to 3 internal representative page indices avoiding cover (0) and end credits (N-1)
     * whenever the chapter is long enough.
     */
    fun selectSamplePageIndices(totalPages: Int, maxSamples: Int = 3): List<Int> {
        if (totalPages <= 0 || maxSamples <= 0) return emptyList()
        if (totalPages <= maxSamples) return (0 until totalPages).toList()
        if (totalPages == 4) return listOf(1, 2, 3).take(maxSamples)
        if (totalPages == 5) return listOf(1, 2, 3).take(maxSamples)
        val candidates = linkedSetOf<Int>()
        candidates.add((totalPages * 0.25f).toInt().coerceIn(1, totalPages - 2))
        candidates.add((totalPages * 0.50f).toInt().coerceIn(1, totalPages - 2))
        candidates.add((totalPages * 0.75f).toInt().coerceIn(1, totalPages - 2))
        var fill = 1
        while (candidates.size < maxSamples && fill < totalPages - 1) {
            candidates.add(fill++)
        }
        return candidates.sorted().take(maxSamples)
    }

    /**
     * Filters out watermarks, credits, URLs, digits, punctuation, and isolated SFX/onomatopoeia
     * so covers and credit pages never skew language classification.
     */
    fun filterSubstantiveBlocks(rawBlocks: Iterable<String>): List<String> {
        return rawBlocks.mapNotNull { raw ->
            val cleaned = cleanTextSample(raw)
            if (cleaned.isEmpty()) return@mapNotNull null
            if (TranslationRecoveryPolicy.isWatermarkOrCredit(cleaned)) return@mapNotNull null
            if (cleaned.none(Char::isLetter)) return@mapNotNull null
            val hasNonLatin = cleaned.any(::isNonLatinScriptChar)
            if (!hasNonLatin) {
                val words = WORD_SPLIT.split(cleaned.lowercase(Locale.ROOT)).filter { it.isNotBlank() }
                if (words.isEmpty()) return@mapNotNull null
                if (words.all { it in COMMON_SFX_OR_FILLER || it.length <= 1 }) return@mapNotNull null
                if (words.size == 1 && words.first().length < 6) return@mapNotNull null
            }
            cleaned
        }
    }

    fun detectFromText(rawText: String, sourceHint: String? = null): LanguageDetectionResult {
        val sample = cleanTextSample(rawText).take(MAX_SAMPLE_CHARS)
        val fallbackHint = normalizeCode(sourceHint)
        if (sample.isEmpty()) {
            return LanguageDetectionResult(
                langCode = fallbackHint,
                confidence = 0f,
                sampleBlocks = 0,
                wordCount = 0,
                scriptDominance = 0f,
                isInconclusive = true,
            )
        }
        return classifyCleanSample(listOf(sample), fallbackHint)
    }

    fun detectFromBlocks(rawBlocks: Iterable<String>, sourceHint: String? = null): LanguageDetectionResult {
        val substantive = filterSubstantiveBlocks(rawBlocks)
        val fallbackHint = normalizeCode(sourceHint)
        if (substantive.isEmpty()) {
            return LanguageDetectionResult(
                langCode = fallbackHint,
                confidence = 0f,
                sampleBlocks = 0,
                wordCount = 0,
                scriptDominance = 0f,
                isInconclusive = true,
            )
        }
        return classifyCleanSample(substantive, fallbackHint)
    }

    /**
     * Evaluates sampled OCR blocks against [targetLangCode] to decide whether a chapter should
     * skip translation, switch source recognizer language, or proceed normally.
     */
    fun classifySampledBlocks(
        rawBlocks: Iterable<String>,
        targetLangRaw: String?,
        metadataHint: String? = null,
    ): ChapterLanguageVerdict {
        val targetCode = normalizeCode(targetLangRaw)
        val hintCode = normalizeCode(metadataHint).takeIf { it.isNotEmpty() }
        val result = detectFromBlocks(rawBlocks, hintCode)
        if (targetCode.isEmpty()) {
            return ChapterLanguageVerdict(
                kind = ChapterLanguageVerdictKind.INCONCLUSIVE,
                detectedLangCode = result.langCode,
                confidence = result.confidence,
                targetLangCode = "",
                metadataHint = hintCode,
                reason = "target_lang_unknown",
            )
        }
        if (result.isInconclusive || result.langCode.isEmpty()) {
            return ChapterLanguageVerdict(
                kind = ChapterLanguageVerdictKind.INCONCLUSIVE,
                detectedLangCode = result.langCode,
                confidence = result.confidence,
                targetLangCode = targetCode,
                metadataHint = hintCode,
                reason = "insufficient_text_or_confidence",
            )
        }
        if (isSameLanguage(result.langCode, targetCode) && result.confidence >= MIN_CONFIDENCE_SKIP_CHAPTER) {
            return ChapterLanguageVerdict(
                kind = ChapterLanguageVerdictKind.ALREADY_IN_TARGET,
                detectedLangCode = result.langCode,
                confidence = result.confidence,
                targetLangCode = targetCode,
                metadataHint = hintCode,
                reason = "sampled_content_matches_target",
            )
        }
        if (!isSameLanguage(result.langCode, targetCode) && result.confidence >= MIN_CONFIDENCE_SWITCH_SOURCE) {
            return ChapterLanguageVerdict(
                kind = ChapterLanguageVerdictKind.NEEDS_TRANSLATION,
                detectedLangCode = result.langCode,
                confidence = result.confidence,
                targetLangCode = targetCode,
                metadataHint = hintCode,
                reason = "detected_source_${result.langCode}",
            )
        }
        return ChapterLanguageVerdict(
            kind = ChapterLanguageVerdictKind.NEEDS_TRANSLATION,
            detectedLangCode = result.langCode,
            confidence = result.confidence,
            targetLangCode = targetCode,
            metadataHint = hintCode,
            reason = "low_confidence_default_translate",
        )
    }

    /**
     * High-precision per-block check for bilingual/mixed pages so already-translated speech
     * bubbles are preserved verbatim while foreign bubbles on the same page are still translated.
     */
    fun isBlockAlreadyInTargetLanguage(text: String, targetLangRaw: String?): Boolean {
        val targetCode = normalizeCode(targetLangRaw)
        if (targetCode.isEmpty()) return false
        val cleaned = cleanTextSample(text)
        if (cleaned.isEmpty() || cleaned.none(Char::isLetter)) return true
        if (TranslationRecoveryPolicy.isWatermarkOrCredit(cleaned)) return false

        val letterCount = cleaned.count(Char::isLetter)
        val nonLatinTarget = targetCode in NON_LATIN_TARGETS
        if (!nonLatinTarget && letterCount < MIN_LATIN_LETTERS_FOR_BLOCK) {
            return false
        }
        val words = WORD_SPLIT.split(cleaned.lowercase(Locale.ROOT)).filter { it.length >= 2 }
        if (!nonLatinTarget && words.size < 2) {
            return false
        }

        val det = classifyCleanSample(listOf(cleaned), fallbackHint = "", isSingleBlock = true)
        return !det.isInconclusive && isSameLanguage(det.langCode, targetCode) && det.confidence >= 0.72f
    }

    /**
     * Returns true when [detectedCode] uses a distinct writing script that requires a dedicated
     * OCR recognizer pass (e.g., Hangul/Kana/Han vs Latin).
     */
    fun requiresDifferentOcrScript(currentFrom: TextRecognizerLanguage, detectedCode: String): Boolean {
        val normDet = normalizeCode(detectedCode)
        val normCur = normalizeCode(currentFrom.code)
        if (normDet.isEmpty() || normDet == normCur) return false
        return scriptFamily(normDet) != scriptFamily(normCur)
    }

    fun mapToRecognizerLanguage(langCode: String?): TextRecognizerLanguage? {
        return when (normalizeCode(langCode)) {
            "pt" -> TextRecognizerLanguage.PORTUGUESE
            "en" -> TextRecognizerLanguage.ENGLISH
            "es" -> TextRecognizerLanguage.SPANISH
            "fr" -> TextRecognizerLanguage.FRENCH
            "de" -> TextRecognizerLanguage.GERMAN
            "it" -> TextRecognizerLanguage.ITALIAN
            "ja" -> TextRecognizerLanguage.JAPANESE
            "ko" -> TextRecognizerLanguage.KOREAN
            "zh" -> TextRecognizerLanguage.CHINESE
            "ru" -> TextRecognizerLanguage.RUSSIAN
            "uk" -> TextRecognizerLanguage.UKRAINIAN
            "ar" -> TextRecognizerLanguage.ARABIC
            "fa" -> TextRecognizerLanguage.PERSIAN
            "id" -> TextRecognizerLanguage.INDONESIAN
            "vi" -> TextRecognizerLanguage.VIETNAMESE
            "tr" -> TextRecognizerLanguage.TURKISH
            "pl" -> TextRecognizerLanguage.POLISH
            "nl" -> TextRecognizerLanguage.DUTCH
            else -> null
        }
    }

    private fun scriptFamily(normCode: String): String = when (normCode) {
        "ja" -> "ja"
        "ko" -> "ko"
        "zh" -> "zh"
        "ru", "uk", "bg" -> "cyrillic"
        "ar", "fa", "ur" -> "arabic"
        "he" -> "hebrew"
        "el" -> "greek"
        "th" -> "thai"
        "hi" -> "devanagari"
        else -> "latin"
    }

    private fun isNonLatinScriptChar(ch: Char): Boolean {
        return ch in '\u3040'..'\u30FF' ||
            ch in '\uAC00'..'\uD7AF' || ch in '\u1100'..'\u11FF' ||
            ch in '\u4E00'..'\u9FFF' ||
            ch in '\u0400'..'\u04FF' ||
            ch in '\u0600'..'\u06FF' ||
            ch in '\u0590'..'\u05FF' ||
            ch in '\u0370'..'\u03FF' ||
            ch in '\u0E00'..'\u0E7F' ||
            ch in '\u0900'..'\u097F'
    }

    private fun cleanTextSample(raw: String): String {
        val noScripts = HTML_STRIP_SCRIPT_STYLE.replace(raw, " ")
        val noTags = HTML_TAG.replace(noScripts, " ")
        val noImgs = IMAGE_TOKEN.replace(noTags, " ")
        val noUrls = URL_REGEX.replace(noImgs, " ")
        return noUrls.replace(Regex("\\s+"), " ").trim()
    }

    private fun classifyCleanSample(
        blocks: List<String>,
        fallbackHint: String,
        isSingleBlock: Boolean = false,
    ): LanguageDetectionResult {
        val combined = blocks.joinToString(" ").take(MAX_SAMPLE_CHARS)
        val words = WORD_SPLIT.split(combined.lowercase(Locale.ROOT)).filter { it.length >= 2 }

        var jaKana = 0
        var koHangul = 0
        var cjkIdeographs = 0
        var cyrillic = 0
        var ukSpecific = 0
        var arabic = 0
        var faSpecific = 0
        var hebrew = 0
        var greek = 0
        var thai = 0
        var devanagari = 0
        var latin = 0

        for (ch in combined) {
            when {
                ch in '\u3040'..'\u30FF' -> jaKana++
                ch in '\uAC00'..'\uD7AF' || ch in '\u1100'..'\u11FF' -> koHangul++
                ch in '\u4E00'..'\u9FFF' -> cjkIdeographs++
                ch in '\u0400'..'\u04FF' -> {
                    cyrillic++
                    if (ch in "їієґЇІЄҐ") ukSpecific++
                }
                ch in '\u0600'..'\u06FF' -> {
                    arabic++
                    if (ch in "پچژگیكی") {
                        if (ch in "پچژگ") faSpecific++
                    }
                }
                ch in '\u0590'..'\u05FF' -> hebrew++
                ch in '\u0370'..'\u03FF' -> greek++
                ch in '\u0E00'..'\u0E7F' -> thai++
                ch in '\u0900'..'\u097F' -> devanagari++
                ch in 'A'..'Z' || ch in 'a'..'z' || ch in '\u00C0'..'\u024F' || ch in '\u1E00'..'\u1EFF' -> latin++
            }
        }

        val totalLetters = (jaKana + koHangul + cjkIdeographs + cyrillic + arabic + hebrew + greek + thai + devanagari + latin).coerceAtLeast(1)
        val minNonLatin = if (isSingleBlock) 2 else 4

        if ((jaKana >= minNonLatin || (jaKana >= 2 && cjkIdeographs > 0)) && (jaKana + cjkIdeographs) * 2 >= latin) {
            val dom = (jaKana + cjkIdeographs).toFloat() / totalLetters
            return LanguageDetectionResult("ja", (0.75f + dom * 0.24f).coerceAtMost(0.99f), blocks.size, words.size, dom, false)
        }
        if (koHangul >= minNonLatin && koHangul >= latin) {
            val dom = koHangul.toFloat() / totalLetters
            return LanguageDetectionResult("ko", (0.76f + dom * 0.23f).coerceAtMost(0.99f), blocks.size, words.size, dom, false)
        }
        if (cjkIdeographs >= (if (isSingleBlock) 3 else 6) && jaKana == 0 && koHangul == 0 && cjkIdeographs * 2 >= latin) {
            val dom = cjkIdeographs.toFloat() / totalLetters
            return LanguageDetectionResult("zh", (0.74f + dom * 0.24f).coerceAtMost(0.98f), blocks.size, words.size, dom, false)
        }
        if (cyrillic >= minNonLatin && cyrillic >= latin) {
            val dom = cyrillic.toFloat() / totalLetters
            val code = if (ukSpecific >= 1) "uk" else "ru"
            return LanguageDetectionResult(code, (0.74f + dom * 0.22f).coerceAtMost(0.97f), blocks.size, words.size, dom, false)
        }
        if (arabic >= minNonLatin && arabic >= latin) {
            val dom = arabic.toFloat() / totalLetters
            val code = if (faSpecific >= 1) "fa" else "ar"
            return LanguageDetectionResult(code, (0.74f + dom * 0.22f).coerceAtMost(0.97f), blocks.size, words.size, dom, false)
        }
        if (hebrew >= minNonLatin && hebrew >= latin) {
            val dom = hebrew.toFloat() / totalLetters
            return LanguageDetectionResult("he", (0.74f + dom * 0.22f).coerceAtMost(0.97f), blocks.size, words.size, dom, false)
        }
        if (greek >= minNonLatin && greek >= latin) {
            val dom = greek.toFloat() / totalLetters
            return LanguageDetectionResult("el", (0.74f + dom * 0.22f).coerceAtMost(0.97f), blocks.size, words.size, dom, false)
        }
        if (thai >= minNonLatin && thai >= latin) {
            val dom = thai.toFloat() / totalLetters
            return LanguageDetectionResult("th", (0.74f + dom * 0.22f).coerceAtMost(0.97f), blocks.size, words.size, dom, false)
        }
        if (devanagari >= minNonLatin && devanagari >= latin) {
            val dom = devanagari.toFloat() / totalLetters
            return LanguageDetectionResult("hi", (0.74f + dom * 0.22f).coerceAtMost(0.97f), blocks.size, words.size, dom, false)
        }

        // Latin script classification
        val minWords = if (isSingleBlock) 2 else MIN_LATIN_WORDS_FOR_CHAPTER
        if (words.size < minWords) {
            return LanguageDetectionResult(
                langCode = fallbackHint,
                confidence = if (fallbackHint.isNotEmpty()) 0.35f else 0f,
                sampleBlocks = blocks.size,
                wordCount = words.size,
                scriptDominance = latin.toFloat() / totalLetters,
                isInconclusive = true,
            )
        }

        val scores = HashMap<String, Float>(STOPWORDS.size)
        for ((lang, sw) in STOPWORDS) {
            var s = 0f
            for (w in words) {
                if (w in sw) s += 3f
            }
            scores[lang] = s
        }

        // High-signal diacritic and punctuation fingerprints for Latin scripts
        for (ch in combined) {
            when (ch) {
                'ã', 'õ', 'Ã', 'Õ', 'ê', 'Ê' -> scores["pt"] = (scores["pt"] ?: 0f) + 4f
                'á', 'é', 'í', 'ó', 'ú' -> {
                    scores["pt"] = (scores["pt"] ?: 0f) + 0.5f
                    scores["es"] = (scores["es"] ?: 0f) + 0.5f
                }
                'ç', 'Ç' -> {
                    scores["pt"] = (scores["pt"] ?: 0f) + 2f
                    scores["fr"] = (scores["fr"] ?: 0f) + 2f
                    scores["tr"] = (scores["tr"] ?: 0f) + 1.5f
                }
                'ñ', 'Ñ', '¿', '¡' -> scores["es"] = (scores["es"] ?: 0f) + 5f
                'ß', 'ä', 'ö', 'ü', 'Ä', 'Ö', 'Ü' -> scores["de"] = (scores["de"] ?: 0f) + 4f
                'è', 'à', 'ù', 'œ', 'î' -> scores["fr"] = (scores["fr"] ?: 0f) + 2f
                'ì', 'ò' -> scores["it"] = (scores["it"] ?: 0f) + 2f
                'ă', 'â', 'đ', 'ơ', 'ư', 'ệ', 'ộ', 'ả', 'ở' -> scores["vi"] = (scores["vi"] ?: 0f) + 4f
                'ğ', 'ş', 'ı', 'İ' -> scores["tr"] = (scores["tr"] ?: 0f) + 4f
                'ą', 'ć', 'ę', 'ł', 'ń', 'ś', 'ź', 'ż' -> scores["pl"] = (scores["pl"] ?: 0f) + 4f
            }
        }

        val ranked = scores.entries.sortedByDescending { it.value }
        val top = ranked.firstOrNull()
        val second = ranked.getOrNull(1)
        val topScore = top?.value ?: 0f
        val secondScore = second?.value ?: 0f

        val minScore = if (isSingleBlock) 6f else 9f
        if (top == null || topScore < minScore) {
            return LanguageDetectionResult(
                langCode = fallbackHint,
                confidence = if (fallbackHint.isNotEmpty()) 0.35f else 0f,
                sampleBlocks = blocks.size,
                wordCount = words.size,
                scriptDominance = latin.toFloat() / totalLetters,
                isInconclusive = true,
            )
        }

        val margin = ((topScore - secondScore) / topScore.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val hitDensity = (topScore / (words.size * 3f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val chosenCode = if (second != null && topScore - secondScore <= 2f && topScore < 14f &&
            (fallbackHint == top.key || fallbackHint == second.key)
        ) {
            fallbackHint
        } else {
            top.key
        }

        val confidence = (0.45f + margin * 0.35f + hitDensity * 0.25f).coerceIn(0f, 0.98f)
        val inconclusive = confidence < (if (isSingleBlock) 0.68f else 0.55f)
        return LanguageDetectionResult(
            langCode = chosenCode,
            confidence = confidence,
            sampleBlocks = blocks.size,
            wordCount = words.size,
            scriptDominance = latin.toFloat() / totalLetters,
            isInconclusive = inconclusive,
        )
    }

    private val NON_LATIN_TARGETS = setOf("ja", "ko", "zh", "ru", "uk", "ar", "fa", "he", "el", "th", "hi")
}
