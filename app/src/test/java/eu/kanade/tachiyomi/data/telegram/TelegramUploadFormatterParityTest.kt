package eu.kanade.tachiyomi.data.telegram

import org.json.JSONArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class TelegramUploadFormatterParityTest {

    @Test
    fun sharedGoldenFixturesMatchAndroidFormatterExactly() {
        val candidates = listOf(
            File("../shared/telegram_upload_format_fixtures.json"),
            File("shared/telegram_upload_format_fixtures.json"),
        )
        val fixtureFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate shared/telegram_upload_format_fixtures.json from ${File(".").absolutePath}")
        val arr = JSONArray(fixtureFile.readText(Charsets.UTF_8))
        assertTrue(arr.length() >= 15, "Expected >=15 golden fixtures")

        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val id = obj.getString("id")
            val media = TelegramCloudMediaType.fromRaw(obj.getString("mediaType"))
            val workTitle = obj.getString("workTitle")
            val rawItem = obj.getString("rawItem")
            val ext = obj.getString("ext")
            val isTranslated = obj.getBoolean("isTranslated")

            val topic = TelegramUploadFormatter.workTopicTitle(workTitle)
            val homTopic = TelegramUploadFormatter.homonymousTopicTitle(media, workTitle)
            val cap = TelegramUploadFormatter.formatCaption(media, workTitle, rawItem, isTranslated)
            val fname = TelegramUploadFormatter.formatFilename(media, workTitle, rawItem, ext, isTranslated)

            assertEquals(obj.getString("expectedTopic"), topic, "[$id] topic mismatch")
            assertEquals(obj.getString("expectedHomonymousTopic"), homTopic, "[$id] homonymous topic mismatch")
            assertEquals(obj.getString("expectedCaption"), cap.text, "[$id] caption mismatch")
            assertEquals(obj.getInt("expectedBoldUtf16Len"), cap.boldLengthUtf16, "[$id] bold UTF-16 length mismatch")
            assertEquals(obj.getString("expectedFilename"), fname, "[$id] filename mismatch")
        }
    }
}
