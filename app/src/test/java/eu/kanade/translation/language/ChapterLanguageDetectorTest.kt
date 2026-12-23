package eu.kanade.translation.language

import eu.kanade.translation.AutoTranslateDecisionReason
import eu.kanade.translation.AutoTranslateDownloadPolicy
import eu.kanade.translation.TranslationRequestOrigin
import eu.kanade.translation.recognizer.TextRecognizerLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ChapterLanguageDetectorTest {

    @Test
    fun `skips translation when real language matches target even with explicit EN-to-PT pair`() {
        val decision = AutoTranslateDownloadPolicy.evaluate(
            origin = TranslationRequestOrigin.DOWNLOAD_COMPLETION,
            sourceLangRaw = "pt-BR",
            targetLangRaw = "PORTUGUESE",
            globalEnabled = true,
            allowedSourceLanguages = setOf("en", "ja", "ko", "zh"),
            perSourceRule = AutoTranslateDownloadPolicy.RULE_GLOBAL,
            perMangaRule = AutoTranslateDownloadPolicy.RULE_GLOBAL,
            legacyPerMangaEnabled = false,
            onlyWifi = false,
            onlyCharging = false,
            isWifiConnected = true,
            isCharging = true,
            explicitSourceLangRaw = "ENGLISH",
        )
        assertFalse(decision.shouldTranslate)
        assertEquals(AutoTranslateDecisionReason.SAME_LANGUAGE_SKIPPED, decision.reason)
    }

    @Test
    fun `chapter tag overrides multi source and skips PT-BR chapter`() {
        val decision = AutoTranslateDownloadPolicy.evaluate(
            origin = TranslationRequestOrigin.DOWNLOAD_COMPLETION,
            sourceLangRaw = "all",
            targetLangRaw = "pt-BR",
            globalEnabled = true,
            allowedSourceLanguages = setOf("en", "ja", "ko", "zh", "pt"),
            perSourceRule = AutoTranslateDownloadPolicy.RULE_GLOBAL,
            perMangaRule = AutoTranslateDownloadPolicy.RULE_GLOBAL,
            legacyPerMangaEnabled = false,
            onlyWifi = false,
            onlyCharging = false,
            isWifiConnected = true,
            isCharging = true,
            explicitSourceLangRaw = "ENGLISH",
            chapterName = "Capítulo 12 [PT-BR]",
        )
        assertFalse(decision.shouldTranslate)
        assertEquals(AutoTranslateDecisionReason.SAME_LANGUAGE_SKIPPED, decision.reason)
    }

    @Test
    fun `manual force override always translates even when same language`() {
        val decision = AutoTranslateDownloadPolicy.evaluate(
            origin = TranslationRequestOrigin.USER_ACTION_FORCE,
            sourceLangRaw = "pt-BR",
            targetLangRaw = "PORTUGUESE",
            globalEnabled = false,
            allowedSourceLanguages = emptySet(),
            perSourceRule = AutoTranslateDownloadPolicy.RULE_NEVER,
            perMangaRule = AutoTranslateDownloadPolicy.RULE_NEVER,
            legacyPerMangaEnabled = false,
            onlyWifi = true,
            onlyCharging = true,
            isWifiConnected = false,
            isCharging = false,
            forceTranslate = true,
        )
        assertTrue(decision.shouldTranslate)
        assertEquals(AutoTranslateDecisionReason.USER_FORCED, decision.reason)
    }

    @Test
    fun `classifies PT, EN, JA, KO, ZH, ES, RU, AR accurately and handles regional variants`() {
        val ptBr = ChapterLanguageDetector.classifySampledBlocks(
            listOf(
                "Você não pode fazer isso agora, nós precisamos sair daqui antes que eles cheguem.",
                "Eu não sei o que está acontecendo, mas vou proteger todo mundo até o final.",
            ),
            targetLangRaw = "pt-BR",
        )
        assertEquals(ChapterLanguageVerdictKind.ALREADY_IN_TARGET, ptBr.kind)
        assertEquals("pt", ptBr.detectedLangCode)

        val ptEu = ChapterLanguageDetector.classifySampledBlocks(
            listOf(
                "Tu não podes ficar aqui sozinho, vamos embora antes que a tempestade chegue.",
                "Ele disse que a nossa equipa já está à espera na entrada da cidade.",
            ),
            targetLangRaw = "pt-BR",
        )
        assertEquals(ChapterLanguageVerdictKind.ALREADY_IN_TARGET, ptEu.kind)

        val en = ChapterLanguageDetector.classifySampledBlocks(
            listOf(
                "You cannot stay here any longer, we have to leave before they find the gate.",
                "I don't know what is happening, but I will protect everyone until the end.",
            ),
            targetLangRaw = "pt-BR",
        )
        assertEquals(ChapterLanguageVerdictKind.NEEDS_TRANSLATION, en.kind)
        assertEquals("en", en.detectedLangCode)

        val ko = ChapterLanguageDetector.classifySampledBlocks(
            listOf("지금 여기서 나갈 수 없어. 빨리 도망쳐야 해!", "우리가 반드시 모두를 지켜낼 거야."),
            targetLangRaw = "pt-BR",
        )
        assertEquals(ChapterLanguageVerdictKind.NEEDS_TRANSLATION, ko.kind)
        assertEquals("ko", ko.detectedLangCode)
        assertEquals(TextRecognizerLanguage.KOREAN, ChapterLanguageDetector.mapToRecognizerLanguage(ko.detectedLangCode))
        assertTrue(ChapterLanguageDetector.requiresDifferentOcrScript(TextRecognizerLanguage.ENGLISH, ko.detectedLangCode))

        val ja = ChapterLanguageDetector.classifySampledBlocks(
            listOf("ここにはもういられない。早く逃げないと！", "絶対にみんなを守ってみせるから。"),
            targetLangRaw = "pt-BR",
        )
        assertEquals(ChapterLanguageVerdictKind.NEEDS_TRANSLATION, ja.kind)
        assertEquals("ja", ja.detectedLangCode)

        val zh = ChapterLanguageDetector.classifySampledBlocks(
            listOf("我们不能再待在这里了，必须马上离开！", "无论发生什么事，我都会保护大家。"),
            targetLangRaw = "pt-BR",
        )
        assertEquals(ChapterLanguageVerdictKind.NEEDS_TRANSLATION, zh.kind)
        assertEquals("zh", zh.detectedLangCode)

        val es = ChapterLanguageDetector.classifySampledBlocks(
            listOf("¿Dónde está el mapa que encontramos ayer por la mañana?", "No podemos rendirnos ahora, tenemos que continuar."),
            targetLangRaw = "es",
        )
        assertEquals(ChapterLanguageVerdictKind.ALREADY_IN_TARGET, es.kind)

        val ru = ChapterLanguageDetector.classifySampledBlocks(
            listOf("Мы не можем оставаться здесь дольше, нужно уходить прямо сейчас."),
            targetLangRaw = "pt-BR",
        )
        assertEquals(ChapterLanguageVerdictKind.NEEDS_TRANSLATION, ru.kind)
        assertEquals("ru", ru.detectedLangCode)

        val ar = ChapterLanguageDetector.classifySampledBlocks(
            listOf("لا يمكننا البقاء هنا بعد الآن، يجب أن نغادر فوراً قبل وصولهم."),
            targetLangRaw = "ar",
        )
        assertEquals(ChapterLanguageVerdictKind.ALREADY_IN_TARGET, ar.kind)
    }

    @Test
    fun `ignores covers, SFX, proper nouns, URLs, and short credits as inconclusive`() {
        val noiseOnly = listOf(
            "BOOM!",
            "AARGH",
            "HAHAHA",
            "Kurosaki",
            "https://example.com/credits",
            "12345",
            "...",
        )
        val verdict = ChapterLanguageDetector.classifySampledBlocks(noiseOnly, targetLangRaw = "pt-BR")
        assertEquals(ChapterLanguageVerdictKind.INCONCLUSIVE, verdict.kind)
    }

    @Test
    fun `mixed bilingual page preserves target-language blocks while keeping foreign blocks translatable`() {
        assertTrue(
            ChapterLanguageDetector.isBlockAlreadyInTargetLanguage(
                "Não se preocupe, eu vou ficar bem e proteger todos vocês.",
                targetLangRaw = "pt-BR",
            ),
        )
        assertFalse(
            ChapterLanguageDetector.isBlockAlreadyInTargetLanguage(
                "Do not worry, I will be fine and protect all of you.",
                targetLangRaw = "pt-BR",
            ),
        )
        assertFalse(
            ChapterLanguageDetector.isBlockAlreadyInTargetLanguage(
                "지금 여기서 나갈 수 없어!",
                targetLangRaw = "pt-BR",
            ),
        )
    }

    @Test
    fun `cache store persists decision by fingerprint and supports force override and reset`(@TempDir tmpDir: File) {
        val store = ChapterLanguageCacheStore(File(tmpDir, "lang_cache.json"))
        store.put(
            ChapterLanguageCacheEntry(
                chapterId = 42L,
                contentFingerprint = "20:01.jpg:20.jpg:1024",
                targetLangCode = "pt-BR",
                detectedLangCode = "pt",
                confidence = 0.94f,
                decision = ChapterLanguageCacheDecision.SKIPPED_SAME_LANGUAGE,
            ),
        )
        assertTrue(store.isSkippedSameLanguage(42L, "pt"))
        assertEquals(
            ChapterLanguageCacheDecision.SKIPPED_SAME_LANGUAGE,
            store.get(42L, "20:01.jpg:20.jpg:1024", "pt")?.decision,
        )
        // Changed content fingerprint invalidates cache entry cleanly
        assertEquals(null, store.get(42L, "22:01.jpg:22.jpg:2048", "pt"))

        store.markForceTranslate(42L, "pt")
        assertFalse(store.isSkippedSameLanguage(42L, "pt"))
        assertTrue(store.isForcedOverride(42L, "pt"))

        store.resetChapter(42L)
        assertEquals(null, store.getLatestForChapter(42L, "pt"))
    }
}
