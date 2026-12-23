package com.trvl.app.data

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import com.trvl.app.debrid.Debrid
import com.trvl.app.usenet.UsenetAccount
import com.trvl.app.usenet.parseAccounts
import com.trvl.app.usenet.toJson
import org.json.JSONArray
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Account secrets (debrid API keys, one per [Debrid] provider), stored encrypted with an AES-GCM key that never leaves the Android
 * Keystore. Write-only from the UI: it can tell whether a key is set, never show it. Same scheme as Replayer.
 */
/** What a Nebula provider brings to play its links, set by adding it (ConfigImporter). Sealed; never shown. */
enum class ProviderField(val pref: String) {
    URL("provider_url"), SECRET("provider_secret"),
}

class Secrets(private val prefs: SharedPreferences) {
    private val catalogSettings = mutableStateOf(prefs.getString("catalogSettings", "{}") ?: "{}")
    val nebulaEnabled get() = org.json.JSONObject(catalogSettings.value).optBoolean("nebula", true)
    val rebornUrl get() = org.json.JSONObject(catalogSettings.value).optString("url")
    val rebornEnabled get() = org.json.JSONObject(catalogSettings.value).optBoolean("enabled")
    fun hasRebornKey() = prefs.contains("rebornKey")
    internal fun reborn(): com.trvl.app.reborn.Reborn? = if (rebornEnabled) savedReborn() else null

    /** Also when switched off, to check it. */
    internal fun savedReborn(): com.trvl.app.reborn.Reborn? {
        return runCatching { com.trvl.app.reborn.Reborn(rebornUrl, decrypt(prefs.getString("rebornKey", null)!!)) }.getOrNull()
    }

    fun validCatalogs(url: String, key: String, enabled: Boolean): Boolean =
        (url.isEmpty() || com.trvl.app.reborn.validBase(url)) &&
            key.length <= 512 && key.all { it in '!'..'~' } &&
            (!enabled || url.isNotEmpty() && (key.isNotEmpty() || url == rebornUrl && hasRebornKey()))

    @Synchronized fun setCatalogs(url: String, key: String, enabled: Boolean, nebula: Boolean) {
        require(validCatalogs(url, key, enabled))
        val data = org.json.JSONObject().put("url", url).put("enabled", enabled).put("nebula", nebula).toString()
        prefs.edit {
            if (key.isNotEmpty()) putString("rebornKey", encrypt(key)) else if (url != rebornUrl || url.isEmpty()) remove("rebornKey")
            putString("catalogSettings", data)
        }
        catalogSettings.value = data
    }

    private val limit = mutableStateOf(prefs.getInt("usenetLimit", 16))
    val usenetLimit get() = limit.value

    fun setUsenetLimit(value: Int) {
        require(value in 1..UsenetAccount.MAX_CONNECTIONS)
        prefs.edit { putInt("usenetLimit", value) }
        limit.value = value
    }

    private val accounts = mutableStateOf(
        prefs.getString("usenet", null)?.let { runCatching { parseAccounts(JSONArray(decrypt(it))) }.getOrNull() }.orEmpty(),
    )
    val usenetAccounts: List<UsenetAccount> get() = accounts.value

    @Synchronized fun setUsenetAccounts(value: List<UsenetAccount>) {
        require(value.size <= UsenetAccount.MAX_CONNECTIONS && value.all { it.isComplete })
        val encoded = JSONArray(value.map { it.toJson(includePassword = true) })
        prefs.edit { if (value.isEmpty()) remove("usenet") else putString("usenet", encrypt(encoded.toString())) }
        accounts.value = value.toList()
    }

    private val configured = Debrid.entries.associateWith { mutableStateOf(prefs.contains(it.pref)) }
    private val tmdbConfigured = mutableStateOf(prefs.contains(TMDB_PREF))

    /** Observable: whether [d] has a key stored. */
    fun has(d: Debrid): Boolean = configured.getValue(d).value

    /** The key, or null. A key the Keystore can no longer open (cleared app data, restored backup) counts as none.
     *  Cleaned here too: versions before 0.6.5 saved what was pasted as it came. */
    fun key(d: Debrid): String? = prefs.getString(d.pref, null)?.let { runCatching { cleanKey(decrypt(it)) }.getOrNull() }

    /** Observable: whether the user has set their own TMDB API key. */
    fun hasTmdbKey(): Boolean = tmdbConfigured.value

    /** The user's TMDB key (v3 API key or v4 Bearer token), else null. Write-only in the UI. */
    fun tmdbKey(): String? = prefs.getString(TMDB_PREF, null)?.let { runCatching { cleanKey(decrypt(it)) }.getOrNull() }

    fun setTmdbKey(key: String?) {
        val k = cleanKey(key)
        prefs.edit { if (k.isEmpty()) remove(TMDB_PREF) else putString(TMDB_PREF, encrypt(k)) }
        tmdbConfigured.value = k.isNotEmpty()
    }

    fun provider(f: ProviderField): String? = prefs.getString(f.pref, null)?.let { runCatching { decrypt(it) }.getOrNull() }?.takeIf { it.isNotBlank() }

    fun setProvider(f: ProviderField, value: String?) {
        val v = value?.trim().orEmpty()
        prefs.edit { if (v.isEmpty()) remove(f.pref) else putString(f.pref, encrypt(v)) }
    }

    /** Saves [key]; null or blank removes it. */
    fun setKey(d: Debrid, key: String?) {
        val k = cleanKey(key)
        prefs.edit { if (k.isEmpty()) remove(d.pref) else putString(d.pref, encrypt(k)) }
        configured.getValue(d).value = k.isNotEmpty()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val sealed = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12))
        return String(cipher.doFinal(sealed, 12, sealed.size - 12))
    }

    private companion object {
        const val KEY_ALIAS = "trvl-secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TMDB_PREF = "tmdb_api_key"
    }
}

/**
 * A pasted API key without spaces, line breaks or invisible characters, wherever they are: no service has them in its
 * keys, and a line break inside can't go in a header, so every request failed before leaving the device.
 */
internal fun cleanKey(key: String?): String =
    key.orEmpty().filterNot { it.isWhitespace() || it.isISOControl() || it.category == CharCategory.FORMAT }
