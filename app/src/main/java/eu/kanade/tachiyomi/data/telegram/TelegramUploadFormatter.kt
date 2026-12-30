package eu.kanade.tachiyomi.data.telegram

import java.util.Locale

data class FormattedTelegramCaption(
    val text: String,
    val boldLengthUtf16: Int,
)

/**
 * Single cross-platform formatting contract for Telegram Cloud uploads (Android, Linux, Windows).
 * Mirrors `desktop/src-tauri/src/telegram_cloud.rs` and `shared/telegram_upload_format_fixtures.json`.
 *
 * Rules:
 * - Zero hashtags (#NoxAnime, #NoxManga, #NoxNovel, #Yomotsu*), zero bracket prefixes ([Anime], [Mangá], [Light Novel]),
 *   zero decorative emojis, zero redundant labels ("Obra:", "Anime:", "Tópico:").
 * - Caption: line 1 = bold clean work title (via native UTF-16 entity), line 2 = standardized unit (+ optional subtitle + " • Traduzido").
 * - Topic: clean work title only; homonymous disambiguation uses "(Mangá)", "(Anime)", "(Light Novel)" ONLY on real collision.
 * - Filename: readable, filesystem-safe, Unicode/accent preserving, extension preserved, never mutating the local source file.
 */
object TelegramUploadFormatter {

    private const val MAX_CAPTION_CHARS = 1024
    private const val MAX_TOPIC_CHARS = 128
    private const val MAX_FILENAME_CHARS = 180
    private const val MAX_NAMED_UNIT_CHARS = 64

    private val HASHTAG_REGEX = Regex("""(?i)#(?:nox|yomotsu)[a-z0-9_]*""")
    private val BRACKET_PREFIX_REGEX = Regex("""(?i)^\s*\[(?:mang[aá]|anime|light\s*novel|novel|traduzido)\]\s*""")
    private val BRACKET_ANY_MEDIA_REGEX = Regex("""(?i)\[(?:mang[aá]|anime|light\s*novel|novel)\]""")
    private val TOPIC_TAIL_REGEX = Regex("""(?i)\bt[oó]pico\s*:\s*.*$""")
    private val LEADING_LABEL_REGEX = Regex("""(?i)^\s*(?:obra|anime|mang[aá]|light\s*novel|novel|t[oó]pico|t[ií]tulo)\s*:\s*""")
    private val LEADING_ITEM_LABEL_REGEX = Regex("""(?i)^\s*(?:epis[oó]dio|episode|cap[ií]tulo|chapter|obra|anime|mang[aá]|light\s*novel|novel|t[oó]pico)\s*:\s*""")
    private val TRANSLATED_TAG_REGEX = Regex("""(?i)(?:\s*(?:\[traduzido\]|\(traduzido\)|[•\-—–]\s*traduzido))\s*""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val FS_INVALID_REGEX = Regex("""[\u0000-\u001F\u007F<>:"/\\|?*]""")

    private val SEASON_EP_COMPACT = Regex("""(?i)^s(\d+)[\s._-]*e(\d+(?:\.\d+)?)(.*)$""")
    private val SEASON_EP_LONG = Regex(
        """(?i)^(?:temporada|temp\.?|season|t)\s*(\d+)\s*(?:[-—–:•|,]|\s)*\s*(?:(?:epis[oó]dio|episode|ep\.?|e)\s*)+(\d+(?:\.\d+)?)(.*)$""",
    )
    private val VOL_CHAP_LONG = Regex(
        """(?i)^(?:volume|vol\.?|v)\s*(\d+(?:\.\d+)?)\s*(?:[-—–:•|,]|\s)*\s*(?:(?:cap[ií]tulo|chapter|cap\.?|ch\.?)\s*)+(\d+(?:\.\d+)?)(.*)$""",
    )
    private val SINGLE_EP = Regex("""(?i)^(?:(?:epis[oó]dio|episode|ep\.?)\s*)+(\d+(?:\.\d+)?)(.*)$""")
    private val SINGLE_CHAP = Regex("""(?i)^(?:(?:cap[ií]tulo|chapter|cap\.?|ch\.?)\s*)+(\d+(?:\.\d+)?)(.*)$""")
    private val SINGLE_VOL = Regex("""(?i)^(?:(?:volume|vol\.?)\s*)+(\d+(?:\.\d+)?)(.*)$""")
    private val BARE_NUM = Regex("""^(\d+(?:\.\d+)?)(?:\s*(?:[-—–:|])\s*(.+))?$""")

    private fun stripDecorativeEmojis(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val step = Character.charCount(cp)
            val skip = (cp in 0x1F000..0x1FAFF) ||
                (cp in 0x2600..0x27BF) ||
                (cp in 0xFE00..0xFE0F) ||
                cp == 0x200D
            if (!skip) {
                sb.appendCodePoint(cp)
            }
            i += step
        }
        return sb.toString()
    }

    private fun collapseSpaces(raw: String): String =
        MULTI_SPACE_REGEX.replace(raw.trim(), " ").trim()

    fun pad2(numStr: String): String {
        val clean = numStr.trim()
        val dot = clean.indexOf('.')
        val intPart = if (dot >= 0) clean.substring(0, dot) else clean
        val fracPart = if (dot >= 0) clean.substring(dot) else ""
        val parsed = intPart.toIntOrNull()
        val padded = if (parsed != null && parsed in 0..9) {
            "0$parsed"
        } else if (parsed != null && parsed >= 10) {
            parsed.toString()
        } else {
            intPart
        }
        return padded + fracPart
    }

    fun cleanWorkTitle(raw: String): String {
        var s = stripDecorativeEmojis(raw)
        s = HASHTAG_REGEX.replace(s, " ")
        s = BRACKET_ANY_MEDIA_REGEX.replace(s, " ")
        s = TOPIC_TAIL_REGEX.replace(s, " ")
        s = collapseSpaces(s)
        var prev: String
        do {
            prev = s
            s = BRACKET_PREFIX_REGEX.replace(s, "")
            s = LEADING_LABEL_REGEX.replace(s, "")
            s = s.trim()
        } while (s != prev)
        return collapseSpaces(s).ifBlank { "Obra" }
    }

    fun workTopicTitle(workTitle: String): String {
        return cleanWorkTitle(workTitle).take(MAX_TOPIC_CHARS).trim().ifBlank { "Obra" }
    }

    fun homonymousTopicTitle(mediaType: TelegramCloudMediaType, workTitle: String): String {
        val clean = cleanWorkTitle(workTitle)
        val suffix = when (mediaType) {
            TelegramCloudMediaType.MANGA -> " (Mangá)"
            TelegramCloudMediaType.ANIME -> " (Anime)"
            TelegramCloudMediaType.NOVEL -> " (Light Novel)"
            TelegramCloudMediaType.STREAMING -> " (Streaming)"
        }
        val baseMax = (MAX_TOPIC_CHARS - suffix.length).coerceAtLeast(16)
        return clean.take(baseMax).trimEnd() + suffix
    }

    private data class ParsedItem(
        val captionUnit: String,
        val fileUnit: String,
        val subtitle: String,
        val effectiveTranslated: Boolean,
    )

    private fun cleanSubtitle(raw: String, cleanTitle: String, captionUnit: String): String {
        var s = raw.trim().trimStart('-', '—', '–', ':', '|', '•', ' ').trimEnd('-', '—', '–', ':', '|', '•', ' ')
        s = collapseSpaces(s)
        if (s.isBlank()) return ""
        if (s.equals(cleanTitle, ignoreCase = true) || s.equals(captionUnit, ignoreCase = true)) return ""
        return s
    }

    private fun stripLeadingWorkTitle(raw: String, cleanTitle: String): String {
        var s = raw.trim()
        if (cleanTitle.isBlank()) return s
        val seps = listOf(" - ", " — ", " – ", ": ")
        for (sep in seps) {
            val prefix = cleanTitle + sep
            if (s.length > prefix.length && s.startsWith(prefix, ignoreCase = true)) {
                s = s.substring(prefix.length).trim()
                break
            }
        }
        return s
    }

    private fun parseItem(
        mediaType: TelegramCloudMediaType,
        cleanTitle: String,
        rawItem: String,
        isTranslated: Boolean,
    ): ParsedItem {
        var s = stripDecorativeEmojis(rawItem)
        s = HASHTAG_REGEX.replace(s, " ")
        s = BRACKET_ANY_MEDIA_REGEX.replace(s, " ")
        s = TOPIC_TAIL_REGEX.replace(s, " ")
        var hadTranslated = false
        val trMatch = TRANSLATED_TAG_REGEX.find(s)
        if (trMatch != null) {
            hadTranslated = true
            s = TRANSLATED_TAG_REGEX.replace(s, " ")
        }
        s = collapseSpaces(s)
        var prev: String
        do {
            prev = s
            s = BRACKET_PREFIX_REGEX.replace(s, "")
            s = LEADING_ITEM_LABEL_REGEX.replace(s, "")
            s = stripLeadingWorkTitle(s, cleanTitle)
            s = s.trim()
        } while (s != prev)
        s = collapseSpaces(s)
        val effTranslated = (isTranslated || hadTranslated) &&
            mediaType != TelegramCloudMediaType.ANIME &&
            mediaType != TelegramCloudMediaType.STREAMING

        // 1. Season + Episode
        SEASON_EP_COMPACT.matchEntire(s)?.let { m ->
            val sn = pad2(m.groupValues[1])
            val en = pad2(m.groupValues[2])
            val cu = "Temporada $sn — Episódio $en"
            val fu = "Temporada $sn - Episódio $en"
            return ParsedItem(cu, fu, cleanSubtitle(m.groupValues[3], cleanTitle, cu), effTranslated)
        }
        SEASON_EP_LONG.matchEntire(s)?.let { m ->
            val sn = pad2(m.groupValues[1])
            val en = pad2(m.groupValues[2])
            val cu = "Temporada $sn — Episódio $en"
            val fu = "Temporada $sn - Episódio $en"
            return ParsedItem(cu, fu, cleanSubtitle(m.groupValues[3], cleanTitle, cu), effTranslated)
        }

        // 2. Volume + Chapter
        VOL_CHAP_LONG.matchEntire(s)?.let { m ->
            val vn = pad2(m.groupValues[1])
            val cn = pad2(m.groupValues[2])
            val cu = "Volume $vn — Capítulo $cn"
            val fu = "Volume $vn - Capítulo $cn"
            return ParsedItem(cu, fu, cleanSubtitle(m.groupValues[3], cleanTitle, cu), effTranslated)
        }

        // 3. Single Episode
        SINGLE_EP.matchEntire(s)?.let { m ->
            val en = pad2(m.groupValues[1])
            val unit = "Episódio $en"
            return ParsedItem(unit, unit, cleanSubtitle(m.groupValues[2], cleanTitle, unit), effTranslated)
        }

        // 4. Single Chapter
        SINGLE_CHAP.matchEntire(s)?.let { m ->
            val cn = pad2(m.groupValues[1])
            val unit = "Capítulo $cn"
            return ParsedItem(unit, unit, cleanSubtitle(m.groupValues[2], cleanTitle, unit), effTranslated)
        }

        // 5. Single Volume
        SINGLE_VOL.matchEntire(s)?.let { m ->
            val vn = pad2(m.groupValues[1])
            val unit = "Volume $vn"
            return ParsedItem(unit, unit, cleanSubtitle(m.groupValues[2], cleanTitle, unit), effTranslated)
        }

        // 6. Bare number
        BARE_NUM.matchEntire(s)?.let { m ->
            val num = pad2(m.groupValues[1])
            val unit = if (mediaType == TelegramCloudMediaType.ANIME || mediaType == TelegramCloudMediaType.STREAMING) "Episódio $num" else "Capítulo $num"
            val rem = m.groupValues[2]
            return ParsedItem(unit, unit, cleanSubtitle(rem, cleanTitle, unit), effTranslated)
        }

        // 7. Named / unnumbered item (e.g. Prólogo - ..., Epílogo, OVA)
        val fallback = if (mediaType == TelegramCloudMediaType.ANIME || mediaType == TelegramCloudMediaType.STREAMING) "Episódio" else "Capítulo"
        val named = s.ifBlank { fallback }
        val capNamed = collapseSpaces(named.replace(" - ", " — ").replace(" – ", " — "))
        var fileNamed = collapseSpaces(named.replace(" — ", " - ").replace(" – ", " - "))
        if (fileNamed.length > MAX_NAMED_UNIT_CHARS) {
            val cut = fileNamed.take(MAX_NAMED_UNIT_CHARS)
            val lastSpace = cut.lastIndexOf(' ')
            fileNamed = (if (lastSpace > 24) cut.substring(0, lastSpace) else cut).trimEnd('-', '.', ' ')
        }
        return ParsedItem(capNamed, fileNamed, "", effTranslated)
    }

    fun formatCaption(
        mediaType: TelegramCloudMediaType,
        workTitle: String,
        rawItem: String,
        isTranslated: Boolean = false,
    ): FormattedTelegramCaption {
        val cleanTitle = cleanWorkTitle(workTitle)
        val parsed = parseItem(mediaType, cleanTitle, rawItem, isTranslated)
        val line2Builder = StringBuilder(parsed.captionUnit)
        if (parsed.subtitle.isNotBlank()) {
            line2Builder.append(" — ").append(parsed.subtitle)
        }
        if (parsed.effectiveTranslated) {
            line2Builder.append(" • Traduzido")
        }
        val line2 = line2Builder.toString().trim()
        val combined = "$cleanTitle\n$line2"
        val clipped = if (combined.length > MAX_CAPTION_CHARS) {
            combined.take(MAX_CAPTION_CHARS).trimEnd()
        } else {
            combined
        }
        // Kotlin String.length is UTF-16 code unit count, matching Telegram/TDLib entity offsets.
        val boldLen = cleanTitle.length.coerceAtMost(clipped.length)
        return FormattedTelegramCaption(text = clipped, boldLengthUtf16 = boldLen)
    }

    fun fsSafe(raw: String): String {
        var s = raw.replace("..", " ")
        s = FS_INVALID_REGEX.replace(s, " ")
        s = collapseSpaces(s).trim('.', '-', ' ')
        return s
    }

    fun formatFilename(
        mediaType: TelegramCloudMediaType,
        workTitle: String,
        rawItem: String,
        ext: String,
        isTranslated: Boolean = false,
    ): String {
        val cleanTitle = cleanWorkTitle(workTitle)
        val parsed = parseItem(mediaType, cleanTitle, rawItem, isTranslated)
        val defaultExt = when (mediaType) {
            TelegramCloudMediaType.ANIME, TelegramCloudMediaType.STREAMING -> "mp4"
            TelegramCloudMediaType.NOVEL -> "html"
            TelegramCloudMediaType.MANGA -> "cbz"
        }
        val cleanExt = ext.trim().trimStart('.').lowercase(Locale.ROOT)
            .takeIf { it.length in 2..6 && it.all { c -> c.isLetterOrDigit() } }
            ?: defaultExt
        val safeTitle = fsSafe(cleanTitle).ifBlank { "Obra" }
        val safeUnit = fsSafe(parsed.fileUnit).ifBlank {
            if (mediaType == TelegramCloudMediaType.ANIME || mediaType == TelegramCloudMediaType.STREAMING) "Episódio" else "Capítulo"
        }
        val trSuffix = if (parsed.effectiveTranslated) " - Traduzido" else ""
        val stemRaw = "$safeTitle - $safeUnit$trSuffix"
        val maxStem = (MAX_FILENAME_CHARS - cleanExt.length - 1).coerceAtLeast(16)
        val finalStem = if (stemRaw.length <= maxStem) {
            stemRaw
        } else {
            stemRaw.take(maxStem).trimEnd('.', '-', ' ')
        }
        return "$finalStem.$cleanExt"
    }
}
