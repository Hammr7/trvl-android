package com.trvl.app.remote

import com.trvl.app.data.LogoKind
import com.trvl.app.data.Playback
import com.trvl.app.data.ServiceCheck
import com.trvl.app.data.ServiceChecks
import com.trvl.app.player.AudioDecoding
import com.trvl.app.player.EngineKind
import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import android.util.Log
import com.trvl.app.catalog.Quality
import com.trvl.app.catalog.SourceInfo
import com.trvl.app.catalog.TrackCombo
import com.trvl.app.data.CatalogState
import com.trvl.app.data.SubtitleStyle
import com.trvl.app.debrid.Debrid
import com.trvl.app.usenet.parseAccounts
import com.trvl.app.usenet.toJson
import com.trvl.app.nebula.ConfigImporter
import com.trvl.app.player.BOOST_LEVELS
import com.trvl.app.ui.isTv
import com.trvl.app.ui.InterfaceMode
import com.trvl.app.ui.Themes
import com.trvl.app.ui.importedThemes
import com.trvl.app.themes.ThemeFile
import com.trvl.app.themes.ThemeRefused
import com.trvl.app.ui.interfaceMode
import com.trvl.app.ui.themeOf
import com.trvl.app.ui.languageChoiceName
import com.trvl.app.work.CatalogWork
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigInteger
import java.net.NetworkInterface
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import java.util.Locale
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/** Why a request was refused, told to the page; never what was sent. */
internal class SettingsRejected(message: String) : Exception(message)

/** What a service said about a key ([ServiceChecks]), for the page to put into words. */
internal class Checked(val service: String, val result: ServiceCheck) {
    fun toJson(): JSONObject = JSONObject().put("service", service).put("result", result.name)
}

/** The service refused a new key: nothing is saved. */
internal class KeyRefused(val checked: Checked) : Exception()

/** The whole form is a few KB; a theme file (ThemeFile.MAX_CHARS) can nearly double as a JSON string. */
internal const val MAX_BODY_BYTES = 128 * 1024

/** A request must say its size, and it must fit. */
internal fun bodySizeOk(contentLength: String?): Boolean = contentLength?.trim()?.toLongOrNull()?.let { it in 0..MAX_BODY_BYTES } == true

private val SECTIONS = setOf("catalog", "reborn", "debrid", "tmdb", "playback", "subtitles", "language", "interface", "app", "check")

/** The request as JSON, its sections objects. */
internal fun parseSettings(body: String?): JSONObject {
    // Not the parser's own message: it quotes the text, which may be a key.
    val doc = try { JSONObject(body ?: "") } catch (_: JSONException) { throw SettingsRejected("the request is not valid JSON") }
    for (name in SECTIONS) if (doc.has(name) && doc.opt(name) !is JSONObject) throw SettingsRejected("$name must be an object")
    return doc
}

/**
 * The phone-config server (docs/remote-config.md): open only while Settings shows its QR code, on a random
 * port, answering only requests that carry [key] (fresh each start) as a Bearer token. Same model as Replayer:
 * self-signed HTTPS, the key lives in the URL fragment (never sent to the server), the page reads/writes the
 * same fields as every Settings section (catalog providers, debrid, TMDB, language, playback, subtitles, updates) through a
 * small JSON API, so a TV never needs the remote's keyboard.
 */
class RemoteConfigServer private constructor(
    private val app: com.trvl.app.TrvlApp,
    private val key: String,
    port: Int,
    private val secure: Boolean,
) : NanoHTTPD(port) {

    /**
     * One URL per non-loopback IPv4 address, key included; the first is the one the QR encodes.
     * Built lazily, not at construction: [listeningPort] is only assigned once [start] has bound
     * the socket, which [Companion.start] does after creating this instance.
     */
    val urls: List<String> by lazy {
        val scheme = if (secure) "https" else "http"
        NetworkInterface.getNetworkInterfaces().asSequence()
            .flatMap { it.inetAddresses.asSequence() }
            .filter { !it.isLoopbackAddress && it.hostAddress?.contains(':') == false }
            .map { "$scheme://${it.hostAddress}:${this.listeningPort}/#$key" }
            .toList()
    }

    companion object {
        /** 128 random bits, hex-encoded. */
        private fun randomKey(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun start(app: com.trvl.app.TrvlApp, secure: Boolean): RemoteConfigServer {
            val server = RemoteConfigServer(app, randomKey(), 0, secure)
            if (secure) server.makeSecure(sslServerSocketFactory(), null)
            server.start(SOCKET_READ_TIMEOUT, false)
            return server
        }

        /** A fresh self-signed RSA certificate, one per server start (never persisted: the server is this short-lived). */
        private fun sslServerSocketFactory(): javax.net.ssl.SSLServerSocketFactory {
            val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val now = Date()
            val notAfter = Date(now.time + 1000L * 60 * 60) // an hour is far more than this dialog is ever open
            val name = X500Name("CN=trvl")
            val builder: X509v3CertificateBuilder = JcaX509v3CertificateBuilder(
                name, BigInteger.valueOf(SecureRandom().nextLong()), now, notAfter, name, keyPair.public,
            )
            val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
            val cert: X509Certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))
            val keyStore = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("trvl", keyPair.private, CharArray(0), arrayOf(cert))
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, CharArray(0)) }
            val context = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, SecureRandom()) }
            return context.serverSocketFactory
        }
    }

    private fun authorized(session: IHTTPSession): Boolean {
        val header = session.headers["authorization"] ?: return false
        if (!header.startsWith("Bearer ")) return false
        return constantTimeEquals(header.removePrefix("Bearer "), key)
    }

    /** The time taken doesn't reveal how much of a guess matched. */
    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }

    override fun serve(session: IHTTPSession): Response {
        val path = session.uri
        if (session.method == Method.GET && path == "/") {
            return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", RemotePage.html)
        }
        if (path != "/api/settings") return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")
        if (!authorized(session)) return newFixedLengthResponse(Response.Status.UNAUTHORIZED, MIME_PLAINTEXT, "")
        return try {
            when (session.method) {
                Method.GET -> newFixedLengthResponse(Response.Status.OK, "application/json", settingsDocument().toString())
                Method.POST -> {
                    // NanoHTTPD reads as much as the request announces, to disk and memory: checked before it starts.
                    if (!bodySizeOk(session.headers["content-length"])) return rejected("request too large").apply { closeConnection(true) }
                    val body = HashMap<String, String>()
                    session.parseBody(body)
                    val doc = parseSettings(body["postData"])
                    val checked = if (doc.has("check")) listOf(checkService(doc.getJSONObject("check"))) else applySettings(doc)
                    val answer = settingsDocument().put("checked", JSONArray(checked.map { it.toJson() }))
                    newFixedLengthResponse(Response.Status.OK, "application/json", answer.toString())
                }
                else -> newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "")
            }
        } catch (e: SettingsRejected) {
            rejected(e.message)
        } catch (e: KeyRefused) {
            val answer = JSONObject().put("error", "key refused by ${e.checked.service}").put("checked", JSONArray(listOf(e.checked.toJson())))
            newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", answer.toString())
        } catch (e: Exception) {
            // Left to NanoHTTPD it would be logged with its message, which can hold what was sent (a key).
            Log.w("trvl.remote", "settings request failed: ${e.javaClass.simpleName}")
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", JSONObject().put("error", "internal error").toString())
        }
    }

    private fun rejected(message: String?): Response =
        newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", JSONObject().put("error", message).toString())

    /** Asks one service about what is saved, or about a Usenet server as typed in the page. Saves nothing. */
    private fun checkService(c: JSONObject): Checked {
        val secrets = Playback.secrets
        val service = c.optString("service")
        Debrid.entries.firstOrNull { it.name == service }?.let { d ->
            return Checked(d.label, secrets.key(d)?.let { ServiceChecks.debrid(d, it) } ?: throw SettingsRejected("no key saved"))
        }
        return when (service) {
            "TMDB" -> Checked("TMDB", secrets.tmdbKey()?.let(ServiceChecks::tmdb) ?: throw SettingsRejected("no key saved"))
            "REBORN" -> Checked("Reborn", secrets.savedReborn()?.let(ServiceChecks::reborn) ?: throw SettingsRejected("no provider saved"))
            "USENET" -> {
                val account = runCatching { parseAccounts(JSONArray().put(c.getJSONObject("server")), secrets.usenetAccounts).single() }
                    .getOrElse { throw SettingsRejected("Invalid Usenet account. Enter a password for new or changed logins.") }
                Checked(account.name, ServiceChecks.usenet(account))
            }
            else -> throw SettingsRejected("check.service is not known")
        }
    }

    /** Settings as the phone page sees them: secrets never leave the TV, only whether they're set. */
    private fun settingsDocument(): JSONObject {
        val secrets = Playback.secrets
        val prefs = app.userPrefs
        val sub = prefs.subtitleStyle
        return JSONObject()
            .put("reborn", JSONObject().put("url", secrets.rebornUrl).put("enabled", secrets.rebornEnabled)
                .put("hasKey", secrets.hasRebornKey()).put("nebula", secrets.nebulaEnabled))
            .put("usenetLimit", secrets.usenetLimit)
            .put("usenet", JSONArray(secrets.usenetAccounts.map { it.toJson() }))
            .put("usenetDefaultConnections", com.trvl.app.usenet.UsenetAccount.DEFAULT_CONNECTIONS)
            .put(
                "catalog",
                JSONObject().put("backgroundSync", prefs.backgroundSync).put("syncing", app.catalog.syncing.value != null)
                    .put("failed", app.catalog.state.value is CatalogState.Failed).put("nebula", prefs.catalogBoot != null)
                    .put("noticeAccepted", prefs.catalogNotice),
            )
            .put(
                "debrid",
                JSONArray(Debrid.entries.map { d ->
                    JSONObject().put("id", d.name).put("label", d.label).put("keyPage", d.keyPage).put("hasKey", secrets.has(d))
                }),
            )
            // The page is in Spanish whatever the app's language.
            .put("languageChoices", JSONArray(SourceInfo.CHOICES.map { JSONArray(listOf(it, languageChoiceName(it, Locale.forLanguageTag("es")))) }))
            .put("tmdb", JSONObject().put("hasKey", secrets.hasTmdbKey()).put("logos", JSONArray(prefs.logoOrder.map { it.name })))
            .put(
                "playback",
                JSONObject().put("combos", JSONArray(prefs.trackCombos.map { it.toJson() })).put("forcedSubtitles", prefs.forcedSubtitles).put("maxQuality", prefs.maxQuality?.name ?: "")
                    .put("preferAtmos", prefs.preferAtmos).put("preferRemux", prefs.preferRemux)
                    .put("engine", prefs.playerEngine.name.takeIf { com.trvl.app.player.mpvAvailable })
                    .put("audioDecoding", prefs.audioDecoding.name)
                    .put("volumeBoost", prefs.volumeBoost).put("volumeBoostOptions", JSONArray(BOOST_LEVELS))
                    .put("dolbyVisionConvert", prefs.dolbyVisionConvert)
                    // TVs only: absent elsewhere, so the page doesn't show it.
                    .apply { if (isTv(app)) put("matchFrameRate", prefs.matchFrameRate).put("matchResolution", prefs.matchResolution) },
            )
            .put(
                "subtitles",
                JSONObject().put("size", sub.size).put("text", sub.text).put("textOpacity", sub.textOpacity)
                    .put("background", sub.background).put("backgroundOpacity", sub.backgroundOpacity).put("font", sub.font)
                    .put("assFileStyle", prefs.assFileStyle)
                    .put(
                        "options",
                        JSONObject().put("size", JSONArray(SubtitleStyle.SIZES)).put("colour", JSONArray(SubtitleStyle.COLOURS.keys))
                            .put("textOpacity", JSONArray(SubtitleStyle.TEXT_OPACITIES))
                            .put("backgroundOpacity", JSONArray(SubtitleStyle.BACKGROUND_OPACITIES))
                            .put("font", JSONArray(SubtitleStyle.FONTS.keys)),
                    ),
            )
            .apply { if (com.trvl.app.data.AppUpdates.enabled) put("app", JSONObject().put("updateCheck", prefs.updateCheck)) }
            .put("interface", JSONObject().put("mode", prefs.interfaceMode.name))
            .put("theme", themeDocument())
            .apply { languageTag()?.let { put("language", JSONObject().put("tag", it)) } }
    }

    /** The one in use comes whole, as the file the page saves. */
    private fun themeDocument(): JSONObject {
        val theme = themeOf(app.userPrefs.theme)
        return JSONObject().put("id", theme.id).put("imported", theme.name != null)
            .put("choices", JSONArray((Themes + importedThemes.value).map { JSONArray(listOf(it.id, app.themes.nameOf(it, "es"))) }))
            .put("css", JSONObject(pageTheme(theme))).put("fileName", app.themes.fileName(theme.id)).put("file", app.themes.export(theme.id))
    }

    /** The per-app language ("" = automatic), or null where Android has none (before 13). */
    private fun languageTag(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags().substringBefore('-')
        } else null

    /**
     * Validates the whole document first, collecting what to save; nothing is saved if any part is invalid.
     * New keys are then shown to their service, which can refuse them, and the addon import downloads (it can fail on
     * the network); only then is everything saved. Returns what the services said.
     */
    private fun applySettings(doc: JSONObject): List<Checked> {
        val asks = mutableListOf<() -> Checked>()
        val secrets = Playback.secrets
        val prefs = app.userPrefs
        val saves = mutableListOf<() -> Unit>()
        val accepts = doc.optJSONObject("catalog")?.let { it.has("acceptNotice") && bool(it, "acceptNotice", "catalog") } == true
        if (accepts) saves += { prefs.catalogNotice = true }
        fun requireNotice() {
            if (!accepts && !prefs.catalogNotice) throw SettingsRejected("catalog.acceptNotice is needed before adding a catalog")
        }
        if (doc.has("reborn")) {
            val r = doc.optJSONObject("reborn") ?: throw SettingsRejected("Invalid catalog settings")
            val url = (r.opt("url") as? String)?.trim()?.trimEnd('/') ?: throw SettingsRejected("Invalid Reborn URL")
            val key = if (r.has("key")) r.opt("key") as? String ?: throw SettingsRejected("Invalid Reborn key") else ""
            val enabled = bool(r, "enabled", "reborn")
            val nebula = bool(r, "nebula", "reborn")
            if (!secrets.validCatalogs(url, key, enabled)) throw SettingsRejected("Check HTTPS URL and enter the key for a new server")
            if (url.isNotEmpty() && url != secrets.rebornUrl) requireNotice()
            saves += { secrets.setCatalogs(url, key, enabled, nebula); app.catalog.reload() }
        }
        if (doc.has("usenetLimit")) {
            val limit = doc.opt("usenetLimit")
            if (limit !is Int || limit !in 1..com.trvl.app.usenet.UsenetAccount.MAX_CONNECTIONS)
                throw SettingsRejected("Invalid total Usenet connection limit")
            saves += { secrets.setUsenetLimit(limit) }
        }
        if (doc.has("usenet")) {
            val accounts = runCatching { parseAccounts(doc.getJSONArray("usenet"), secrets.usenetAccounts) }
                .getOrElse { throw SettingsRejected("Invalid Usenet account. Enter a password for new or changed logins.") }
            saves += { secrets.setUsenetAccounts(accounts) }
        }
        doc.optJSONObject("debrid")?.let { d ->
            for (entry in Debrid.entries) {
                if (d.has(entry.name)) {
                    val k = d.optString(entry.name, "").takeIf { it.isNotBlank() }
                    if (k != null) asks += { Checked(entry.label, ServiceChecks.debrid(entry, k)) }
                    saves += { secrets.setKey(entry, k) }
                }
            }
        }
        doc.optJSONObject("tmdb")?.let { t ->
            if (t.has("logos")) {
                val names = t.optJSONArray("logos")?.let { a -> List(a.length()) { a.optString(it) } }
                val order = names?.let(LogoKind::parse) ?: throw SettingsRejected("tmdb.logos must be all of ${LogoKind.entries.map { it.name }}, in any order")
                saves += { prefs.logoOrder = order }
            }
            if (t.has("key")) {
                val k = t.optString("key", "").takeIf { it.isNotBlank() }
                if (k != null) asks += { Checked("TMDB", ServiceChecks.tmdb(k)) }
                saves += { secrets.setTmdbKey(k) }
            }
        }
        doc.optJSONObject("playback")?.let { p ->
            if (p.has("combos")) {
                val v = (p.opt("combos") as? JSONArray)?.let(TrackCombo::parse)
                    ?: throw SettingsRejected("playback.combos must be a list of different {audio, onlyOriginal, subtitles}, with ${SourceInfo.CHOICES}; audio can also be ${TrackCombo.ORIGINAL}, and subtitles \"\"")
                saves += { prefs.trackCombos = v }
            }
            if (p.has("forcedSubtitles")) { val v = bool(p, "forcedSubtitles", "playback"); saves += { prefs.forcedSubtitles = v } }
            if (p.has("maxQuality")) {
                val v = p.optString("maxQuality")
                val q = if (v.isEmpty()) null else Options.MAX_QUALITIES.firstOrNull { it.name == v }
                    ?: throw SettingsRejected("playback.maxQuality must be \"\" or one of ${Options.MAX_QUALITIES.map { it.name }}")
                saves += { prefs.maxQuality = q }
            }
            if (p.has("preferAtmos")) { val v = bool(p, "preferAtmos", "playback"); saves += { prefs.preferAtmos = v } }
            if (p.has("preferRemux")) { val v = bool(p, "preferRemux", "playback"); saves += { prefs.preferRemux = v } }
            if (p.has("engine")) {
                if (!com.trvl.app.player.mpvAvailable) throw SettingsRejected("playback.engine unavailable")
                val v = p.optString("engine")
                val e = EngineKind.entries.firstOrNull { it.name == v }
                    ?: throw SettingsRejected("playback.engine must be one of ${EngineKind.entries.map { it.name }}")
                saves += { prefs.playerEngine = e }
            }
            if (p.has("audioDecoding")) {
                val v = AudioDecoding.entries.firstOrNull { it.name == p.optString("audioDecoding") }
                    ?: throw SettingsRejected("playback.audioDecoding must be one of ${AudioDecoding.entries.map { it.name }}")
                saves += { prefs.audioDecoding = v }
            }
            if (p.has("volumeBoost")) {
                val v = p.opt("volumeBoost") as? Int
                if (v !in BOOST_LEVELS) throw SettingsRejected("playback.volumeBoost must be one of $BOOST_LEVELS")
                saves += { prefs.volumeBoost = v!! }
            }
            if (p.has("dolbyVisionConvert")) {
                val v = bool(p, "dolbyVisionConvert", "playback"); saves += { prefs.dolbyVisionConvert = v }
            }
            if (p.has("matchResolution")) {
                if (!isTv(app)) throw SettingsRejected("playback.matchResolution is only for TVs")
                val v = bool(p, "matchResolution", "playback"); saves += { prefs.matchResolution = v }
            }
            if (p.has("matchFrameRate")) {
                if (!isTv(app)) throw SettingsRejected("playback.matchFrameRate is only for TVs")
                val v = bool(p, "matchFrameRate", "playback"); saves += { prefs.matchFrameRate = v }
            }
        }
        doc.optJSONObject("subtitles")?.let { s ->
            val c = prefs.subtitleStyle
            fun int(name: String, allowed: List<Int>, current: Int): Int {
                if (!s.has(name)) return current
                val v = s.opt(name) as? Int ?: throw SettingsRejected("subtitles.$name must be a number")
                if (v !in allowed) throw SettingsRejected("subtitles.$name must be one of $allowed")
                return v
            }
            fun str(name: String, allowed: Collection<String>, current: String): String {
                if (!s.has(name)) return current
                val v = s.optString(name)
                if (v !in allowed) throw SettingsRejected("subtitles.$name must be one of $allowed")
                return v
            }
            val style = SubtitleStyle(
                size = int("size", SubtitleStyle.SIZES, c.size),
                text = str("text", SubtitleStyle.COLOURS.keys, c.text),
                textOpacity = int("textOpacity", SubtitleStyle.TEXT_OPACITIES, c.textOpacity),
                background = str("background", SubtitleStyle.COLOURS.keys, c.background),
                backgroundOpacity = int("backgroundOpacity", SubtitleStyle.BACKGROUND_OPACITIES, c.backgroundOpacity),
                font = str("font", SubtitleStyle.FONTS.keys, c.font),
            )
            saves += { prefs.subtitleStyle = style }
            if (s.has("assFileStyle")) { val v = bool(s, "assFileStyle", "subtitles"); saves += { prefs.assFileStyle = v } }
        }
        doc.optJSONObject("interface")?.let { i ->
            val v = InterfaceMode.entries.firstOrNull { it.name == i.optString("mode") }
                ?: throw SettingsRejected("interface.mode must be one of ${InterfaceMode.entries.map { it.name }}")
            saves += {
                prefs.interfaceMode = v
                // It redraws the app, which closes this page's server: once the answer has gone out.
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ interfaceMode.value = v }, 1_000)
            }
        }
        doc.optJSONObject("theme")?.let { t ->
            if (t.has("import")) {
                val text = t.opt("import") as? String ?: throw SettingsRejected("theme.import must be a string")
                try { ThemeFile.read(text, "") } catch (e: ThemeRefused) { throw SettingsRejected(app.themes.explain(e, "es")) }
                saves += {
                    try { runBlocking { app.themes.import(text, t.optString("fileName")) } }
                    catch (e: ThemeRefused) { throw SettingsRejected(app.themes.explain(e, "es")) }
                }
            } else {
                val ids = (Themes + importedThemes.value).associateBy { it.id }
                val v = ids[t.optString(if (t.has("remove")) "remove" else "id")] ?: throw SettingsRejected("theme.id must be one of ${ids.keys}")
                if (t.has("remove") && v.name == null) throw SettingsRejected("theme.remove must be an imported theme")
                saves += { if (t.has("remove")) runBlocking { app.themes.remove(v.id) } else app.themes.choose(v) }
            }
        }
        doc.optJSONObject("language")?.let { l ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) throw SettingsRejected("language needs Android 13 or newer")
            val tag = l.optString("tag")
            if (tag !in Options.APP_LANGUAGES) throw SettingsRejected("language.tag must be one of ${Options.APP_LANGUAGES}")
            saves += { app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag) }
        }
        doc.optJSONObject("app")?.let { a ->
            if (a.has("updateCheck")) { val v = bool(a, "updateCheck", "app"); saves += { prefs.updateCheck = v } }
        }
        val checked = asks.map { ask -> ask().also { if (it.result == ServiceCheck.REFUSED) throw KeyRefused(it) } }
        var refresh = false
        doc.optJSONObject("catalog")?.let { c ->
            if (c.has("backgroundSync")) {
                val v = bool(c, "backgroundSync", "catalog")
                saves += { prefs.backgroundSync = v; CatalogWork.apply(app, v) }
            }
            val importUrl = c.optString("importUrl", "").trim()
            refresh = importUrl.isNotEmpty() || c.optBoolean("refresh", false)
            if (importUrl.isEmpty() && refresh && prefs.catalogBoot == null) throw SettingsRejected("no Nebula provider yet: add it first")
            val remove = c.has("removeNebula") && bool(c, "removeNebula", "catalog")
            if (remove && refresh) throw SettingsRejected("catalog.removeNebula cannot go with an import or an update")
            if ((refresh || remove) && app.catalog.syncing.value != null) throw SettingsRejected("the catalog is already updating; try again when it finishes")
            if (remove) saves += { ConfigImporter.remove(prefs); app.catalog.reload() }
            if (importUrl.isNotEmpty()) {
                requireNotice()
                // Last check, as it costs a download: everything else in the document is already known to be valid.
                val imported = try {
                    ConfigImporter.download(importUrl)
                } catch (e: Exception) {
                    throw SettingsRejected("import failed: ${e.message ?: e.javaClass.simpleName}")
                }
                saves += { ConfigImporter.install(imported, prefs) }
            }
        }
        saves.forEach { it() }
        // The sync runs on its own (it can take minutes); the page sees catalog.syncing until it ends.
        if (refresh) prefs.catalogBoot?.let { app.catalog.refresh(it) }
        return checked
    }

    private fun bool(o: JSONObject, name: String, section: String): Boolean =
        o.opt(name) as? Boolean ?: throw SettingsRejected("$section.$name must be true or false")

    private object Options {
        /** Same choices as Settings → Playback and Language. */
        val MAX_QUALITIES = listOf(Quality.FHD, Quality.UHD)
        val APP_LANGUAGES = listOf("", "es", "en")
    }
}
