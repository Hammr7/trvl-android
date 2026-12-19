package com.trvl.app.nebula

import com.trvl.app.net.httpGet
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.zip.ZipInputStream

data class ImportedNebulaConfig(
    val boot: Boot,
    val resolverUrl: String,
    val resolverSecret: String?,
)

/** Reads only the public sync configuration from a Kodi addon ZIP; it never extracts or executes addon files. */
object ConfigImporter {
    private const val CONFIG_PATH = "plugin.video.nebula/resources/sync.json"
    private const val MAX_URL_LENGTH = 2_048
    private const val MAX_ARCHIVE_BYTES = 8L * 1024 * 1024
    private const val MAX_EXPANDED_BYTES = 16L * 1024 * 1024
    private const val MAX_CONFIG_BYTES = 64 * 1024
    private const val MAX_ENTRIES = 256

    /** Blocking: call off the main thread. */
    fun download(url: String): ImportedNebulaConfig {
        val source = validatePackageUrl(url)
        val response = httpGet(source, MAX_ARCHIVE_BYTES)
        if (response.status !in 200..299) throw IOException("HTTP ${response.status} downloading package")
        return parseZip(response.body)
    }

    /**
     * Saves an imported package: its catalog location, and the provider with trvl's own identity (never the
     * addon's). Shared by Settings and the phone page so both import the same way.
     */
    fun install(config: ImportedNebulaConfig, prefs: com.trvl.app.data.UserPrefs) {
        val secrets = com.trvl.app.data.Playback.secrets
        val version = com.trvl.app.BuildConfig.VERSION_NAME
        prefs.catalogBoot = config.boot
        secrets.setProvider(com.trvl.app.data.ProviderField.URL, config.resolverUrl)
        secrets.setProvider(com.trvl.app.data.ProviderField.USER_AGENT, "trvl-android/$version")
        secrets.setProvider(com.trvl.app.data.ProviderField.CLIENT, "trvl")
        secrets.setProvider(com.trvl.app.data.ProviderField.VERSION, version)
        secrets.setProvider(com.trvl.app.data.ProviderField.SECRET, config.resolverSecret)
    }

    fun parseZip(archive: ByteArray): ImportedNebulaConfig {
        if (archive.size > MAX_ARCHIVE_BYTES) throw IOException("package exceeds size limit")
        var config: ByteArray? = null
        var expanded = 0L
        var entries = 0
        ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                if (entries > MAX_ENTRIES) throw IOException("package has too many entries")
                if (entry.name.length > 512) throw IOException("package entry name is too long")
                val isConfig = entry.name == CONFIG_PATH && !entry.isDirectory
                if (isConfig && config != null) throw IOException("package contains duplicate sync configuration")
                val out = if (isConfig) ByteArrayOutputStream() else null
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    expanded += count
                    if (expanded > MAX_EXPANDED_BYTES) throw IOException("package expands beyond size limit")
                    if (out != null) {
                        if (out.size() + count > MAX_CONFIG_BYTES) throw IOException("sync configuration exceeds size limit")
                        out.write(buffer, 0, count)
                    }
                }
                if (out != null) config = out.toByteArray()
                zip.closeEntry()
            }
        }
        val jsonBytes = config ?: throw IOException("package does not contain $CONFIG_PATH")
        val json = try {
            JSONObject(jsonBytes.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            throw IOException("sync configuration is not valid JSON", e)
        }
        val boot = Boot.parse(json)
        val resolverUrl = json.optString("r").trim()
        validateResolverUrl(resolverUrl)
        val secret = if (!json.has("rs") || json.isNull("rs")) {
            null
        } else {
            val value = json.opt("rs")
            if (value !is String) throw IOException("resolver secret must be a string")
            value.trim().takeIf { it.isNotEmpty() }
                ?.also { if (it.length > 4_096) throw IOException("resolver secret is too long") }
        }
        return ImportedNebulaConfig(boot, resolverUrl, secret)
    }

    private fun validatePackageUrl(value: String): String {
        val url = value.trim()
        if (url.length > MAX_URL_LENGTH) throw IOException("package URL is too long")
        val uri = try {
            URI(url)
        } catch (e: Exception) {
            throw IOException("package URL is invalid", e)
        }
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || uri.rawFragment != null
        ) {
            throw IOException("package URL must be an HTTPS URL without credentials or fragment")
        }
        return url
    }

    private fun validateResolverUrl(value: String) {
        val uri = try {
            URI(value)
        } catch (e: Exception) {
            throw IOException("resolver URL is invalid", e)
        }
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null
        ) {
            throw IOException("sync configuration needs an HTTPS resolver URL in \"r\"")
        }
    }
}
