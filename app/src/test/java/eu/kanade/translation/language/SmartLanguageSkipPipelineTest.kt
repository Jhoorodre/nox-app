package eu.kanade.translation.language

import eu.kanade.translation.AutoTranslateDecisionReason
import eu.kanade.translation.AutoTranslateDownloadPolicy
import eu.kanade.translation.TranslationRequestOrigin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Simulates a mixed-language queue (PT, EN, JA, KO, ZH) with output=PT-BR and compares
 * BEFORE (v0.4.0 blind policy) vs AFTER (v0.4.1 smart language detection + sample triage).
 */
class SmartLanguageSkipPipelineTest {

    data class SimulatedChapter(
        val name: String,
        val sourceLang: String,
        val totalPages: Int,
        val sampleLines: List<String>,
    )

    @Test
    fun `mixed PT EN JA KO ZH queue skips Portuguese and reduces OCR and translator calls`() {
        val queue = listOf(
            SimulatedChapter(
                name = "Cap 01",
                sourceLang = "all",
                totalPages = 20,
                sampleLines = listOf(
                    "Você não deveria ter voltado para esta cidade depois de tudo que aconteceu.",
                    "Eu sei dos riscos, mas não vou deixar minha família para trás.",
                ),
            ),
            SimulatedChapter(
                name = "Cap 02",
                sourceLang = "all",
                totalPages = 20,
                sampleLines = listOf(
                    "You should never have come back to this city after everything that happened.",
                    "I know the risks, but I will not leave my family behind.",
                ),
            ),
            SimulatedChapter(
                name = "Cap 03",
                sourceLang = "all",
                totalPages = 20,
                sampleLines = listOf("もうここには戻らないと言ったはずだ！", "それでも私は諦めることはできない。"),
            ),
            SimulatedChapter(
                name = "Cap 04",
                sourceLang = "all",
                totalPages = 20,
                sampleLines = listOf("다시는 이곳에 돌아오지 말라고 했잖아!", "그래도 나는 절대 포기할 수 없어."),
            ),
            SimulatedChapter(
                name = "Cap 05",
                sourceLang = "all",
                totalPages = 20,
                sampleLines = listOf("我不是说过不要再回到这里了吗！", "即便如此，我也绝对不会放弃。"),
            ),
        )

        // BEFORE (v0.4.0): every chapter runs OCR + translator on all 20 pages
        val beforeOcrPages = queue.sumOf { it.totalPages }
        val beforeTranslatorCalls = queue.size

        // AFTER (v0.4.1): progressive triage samples <=3 internal pages, skips PT, reuses samples on EN/JA/KO/ZH
        var afterOcrPages = 0
        var afterTranslatorCalls = 0
        val skippedNames = mutableListOf<String>()
        val detectedByChapter = mutableMapOf<String, String>()

        for (ch in queue) {
            val sampleIdx = ChapterLanguageDetector.selectSamplePageIndices(ch.totalPages, maxSamples = 3)
            afterOcrPages += sampleIdx.size
            val verdict = ChapterLanguageDetector.classifySampledBlocks(ch.sampleLines, targetLangRaw = "pt-BR")
            detectedByChapter[ch.name] = verdict.detectedLangCode
            if (verdict.kind == ChapterLanguageVerdictKind.ALREADY_IN_TARGET) {
                skippedNames += ch.name
            } else {
                afterOcrPages += (ch.totalPages - sampleIdx.size)
                afterTranslatorCalls++
            }
        }

        assertEquals(listOf("Cap 01"), skippedNames)
        assertEquals("pt", detectedByChapter["Cap 01"])
        assertEquals("en", detectedByChapter["Cap 02"])
        assertEquals("ja", detectedByChapter["Cap 03"])
        assertEquals("ko", detectedByChapter["Cap 04"])
        assertEquals("zh", detectedByChapter["Cap 05"])

        // Measured reduction on 5-chapter queue (20% PT): 100 -> 83 OCR pages, 5 -> 4 translator chapter calls
        assertEquals(100, beforeOcrPages)
        assertEquals(83, afterOcrPages)
        assertEquals(5, beforeTranslatorCalls)
        assertEquals(4, afterTranslatorCalls)
        assertTrue(afterOcrPages < beforeOcrPages)
        assertTrue(afterTranslatorCalls < beforeTranslatorCalls)

        // Monolingual PT source skips 100% of OCR (20 -> 0 pages!)
        val monoDecision = AutoTranslateDownloadPolicy.evaluate(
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
        assertEquals(AutoTranslateDecisionReason.SAME_LANGUAGE_SKIPPED, monoDecision.reason)
    }

    @Test
    fun `sample page indices avoid cover and credit page when chapter has enough pages`() {
        val indices = ChapterLanguageDetector.selectSamplePageIndices(totalPages = 20, maxSamples = 3)
        assertEquals(3, indices.size)
        assertTrue(indices.all { it in 1..18 })
        assertEquals(listOf(0, 1), ChapterLanguageDetector.selectSamplePageIndices(totalPages = 2, maxSamples = 3))
    }
}
