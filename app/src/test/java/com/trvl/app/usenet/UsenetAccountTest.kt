package com.trvl.app.usenet

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class UsenetAccountTest {
    private val saved = UsenetAccount("news.example.org", "user", "fixture")
    private fun edited(change: org.json.JSONObject.() -> Unit = {}) = JSONArray().put(saved.toJson().apply(change))

    @Test fun passwordsAreNeverInTheListForThePhone() {
        assertFalse(saved.toJson().has("password"))
        assertFalse(saved.toString().contains("fixture"))
    }

    @Test fun keepsThePasswordOnlyForTheSameLogin() {
        assertEquals("fixture", parseAccounts(edited { put("name", "Other") }, listOf(saved)).single().password)
        for ((key, value) in listOf("host" to "evil.example.org", "port" to 564, "user" to "someone")) {
            assertThrows(IllegalArgumentException::class.java) { parseAccounts(edited { put(key, value) }, listOf(saved)) }
        }
    }

    @Test fun storageRoundTrip() {
        assertEquals(listOf(saved), parseAccounts(JSONArray().put(saved.toJson(includePassword = true))))
    }
}
