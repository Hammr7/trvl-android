package com.trvl.app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {
    private fun release(
        tag: String = "v0.4.0", name: String = "trvl-0.4.0.apk", digest: String = "sha256:" + "a".repeat(64), size: Long = 5,
        url: String = "https://github.com/${AppRelease.REPO}/releases/download/v0.4.0/trvl-0.4.0.apk",
    ) = JSONObject().put("tag_name", tag).put("body", "**Novedades**\r\n- Una\r\n\r\n**Instalación**\r\nDescarga").put(
        "assets", JSONArray(listOf(JSONObject().put("name", name).put("digest", digest).put("size", size).put("browser_download_url", url))),
    )

    @Test fun aReleaseIsReadAndStored() {
        val r = AppRelease.parse(release())!!
        assertEquals("Novedades\n• Una", r.notes)
        assertEquals(r, AppRelease.stored(JSONObject(r.toJson().toString())))
    }

    @Test fun anythingUnexpectedIsRefused() {
        for (bad in listOf(
            release(tag = "nightly"), release(name = "other.apk"), release(digest = ""), release(digest = "sha256:xyz"), release(size = 0),
            release(size = AppRelease.MAX_APK_BYTES + 1), release(url = "https://example.com/trvl-0.4.0.apk"),
            release().put("prerelease", true), release().put("draft", true), JSONObject(),
        )) assertNull(bad.toString(), AppRelease.parse(bad))
    }

    @Test fun versionsAreComparedAsNumbers() {
        val r = AppRelease.parse(release())!!
        for (older in listOf("0.3.9", "0.3.10")) assertTrue(r.newerThan(older))
        for (same in listOf("0.4.0", "0.10.0", "1.0.0")) assertFalse(r.newerThan(same))
    }
}
