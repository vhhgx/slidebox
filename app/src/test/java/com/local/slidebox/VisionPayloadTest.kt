package com.local.slidebox

import com.local.slidebox.data.screenshots.ScreenshotConfig
import com.local.slidebox.data.screenshots.VisionPayload
import org.junit.Assert.*
import org.junit.Test

class VisionPayloadTest {
    @Test fun requestContainsOnlyModelRulesAndPreview() {
        val config = ScreenshotConfig(model = "my-model", instructions = "收据保留", encryptedKey = "not-for-model",
            accountId = "private-account", remoteDirectory = "/private-target")
        val body = VisionPayload.request(config, "aGVsbG8=")
        assertEquals("my-model", body.getString("model"))
        val parts = body.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
        assertEquals(config.instructions, parts.getJSONObject(0).getString("text"))
        assertEquals("data:image/jpeg;base64,aGVsbG8=", parts.getJSONObject(1).getJSONObject("image_url").getString("url"))
        listOf(config.encryptedKey, config.remoteDirectory, config.accountId).forEach {
            assertFalse(body.toString().contains(it))
        }
    }

    @Test fun invalidOrAmbiguousResultsDoNotAuthorizeAnArchive() {
        fun reply(answer: String) = """{"choices":[{"message":{"content":"$answer"}}]}"""
        assertTrue(VisionPayload.archive(reply("ARCHIVE")))
        assertFalse(VisionPayload.archive(reply("KEEP")))
        for (raw in listOf(reply("ARCHIVE?"), reply(""), "{}", """{"choices":[]}""", "ARCHIVE")) {
            assertTrue(runCatching { VisionPayload.archive(raw) }.isFailure)
        }
    }
}
