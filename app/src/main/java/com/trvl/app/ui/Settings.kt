package com.trvl.app.ui

import android.app.LocaleManager
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.trvl.app.R
import com.trvl.app.catalog.Quality
import com.trvl.app.data.Playback
import com.trvl.app.data.ProviderField
import com.trvl.app.debrid.Debrid
import com.trvl.app.usenet.ServerRole
import com.trvl.app.usenet.UsenetAccount
import com.trvl.app.nebula.ConfigImporter
import com.trvl.app.player.EngineKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One Settings section: its tab/button label and its content, built once per [SettingsScreen] composition. */
private class SettingsPage(val title: String, val content: @Composable () -> Unit)

/**
 * Settings: catalog setup first (what to fill in before anything plays), then preferences, then about.
 * Phone: a list of buttons opening one section at a time (not enough width for tabs or a long scroll of
 * cards). Tablet and TV: tabs across the top, capped at 720 dp and left-aligned beside the rail.
 */
@Composable
fun SettingsScreen(nav: Navigator, catalog: com.trvl.app.data.CatalogStore) {
    val tv = isTv()
    val phone = !tv && LocalConfiguration.current.screenWidthDp < 600
    val bottom = if (phone) Tokens.bottomBarHeight + Tokens.s1 + LocalNavInset.current else Tokens.s1
    val pages = buildList {
        // On TV, typing the other fields with a remote is painful: offer the phone shortcut before anything else.
        if (tv) add(SettingsPage(stringResource(R.string.remote_configure)) { RemoteConfigSection() })
        // One tab: where the catalog comes from and what plays its links are set up together.
        add(SettingsPage(stringResource(R.string.catalog)) { CatalogSection(catalog); CatalogSources(catalog); ProviderSection() })
        add(SettingsPage(stringResource(R.string.content_providers)) {
            Debrid.entries.forEach { DebridSection(it) }
            UsenetSection()
        })
        add(SettingsPage(stringResource(R.string.tmdb)) { TmdbSection() })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(SettingsPage(stringResource(R.string.language)) { LanguageSection() })
        add(SettingsPage(stringResource(R.string.playback)) { PlaybackSection() })
        add(SettingsPage(stringResource(R.string.subtitles)) { SubtitleSection() })
        add(SettingsPage(stringResource(R.string.settings_about)) { AboutSection() })
    }
    if (phone) PagedSettings(pages, bottom) else TabbedSettings(pages, bottom)
}

/** Phone: a button per section; tapping one opens it alone, with a back button to return to the list. */
@Composable
private fun PagedSettings(pages: List<SettingsPage>, bottom: androidx.compose.ui.unit.Dp) {
    var open by remember { mutableStateOf<Int?>(null) }
    androidx.activity.compose.BackHandler(enabled = open != null) { open = null }
    val page = open
    if (page == null) {
        Column(
            Modifier.fillMaxHeight().fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(top = LocalStatusInset.current).padding(horizontal = Tokens.s2).padding(bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(Tokens.s1),
        ) {
            Text(
                stringResource(R.string.nav_settings), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = Tokens.s2),
            )
            pages.forEachIndexed { i, p -> SettingsNavRow(p.title) { open = i } }
        }
    } else {
        Column(Modifier.fillMaxHeight().fillMaxWidth().padding(top = LocalStatusInset.current)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Tokens.s1, vertical = Tokens.s2), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { open = null }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                }
                Text(pages[page].title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = Tokens.s2).padding(bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(Tokens.s3),
            ) { pages[page].content() }
        }
    }
}

/** One row of the phone's section list: label, chevron, tappable. */
@Composable
private fun SettingsNavRow(title: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Tokens.radius)).background(Tokens.surface)
            .clickable(onClick = onClick).padding(Tokens.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Tokens.textSecondary)
    }
}

/** Tablet and TV: a chip per section in one scrollable row, like the filter bars elsewhere, the selected one's content below. */
@Composable
private fun TabbedSettings(pages: List<SettingsPage>, bottom: androidx.compose.ui.unit.Dp) {
    var selected by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxHeight().fillMaxWidth().padding(bottom = bottom)) {
        LazyRow(
            Modifier.fillMaxWidth().padding(bottom = Tokens.s2),
            // The content's own `s1`: with `contentStartTv` it makes the rail margin, as in the poster grids.
            contentPadding = PaddingValues(horizontal = Tokens.s1),
            horizontalArrangement = Arrangement.spacedBy(Tokens.s1),
        ) {
            itemsIndexed(pages) { i, p -> SelectChip(p.title, selected == i, { selected = i }) }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Tokens.s1),
            verticalArrangement = Arrangement.spacedBy(Tokens.s3),
        ) { Box(Modifier.widthIn(max = 720.dp)) { Column(verticalArrangement = Arrangement.spacedBy(Tokens.s3)) { pages[selected].content() } } }
    }
}

/** A section: its title and help above a card holding the rows. */
@Composable
private fun SettingsSection(title: String, help: String? = null, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
        Column(Modifier.padding(horizontal = Tokens.s1)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (help != null) Text(help, style = MaterialTheme.typography.bodyMedium, color = Tokens.textSecondary)
        }
        Column(
            Modifier.fillMaxWidth().border(1.dp, Tokens.outline, RoundedCornerShape(Tokens.radius)).padding(Tokens.s2),
            verticalArrangement = Arrangement.spacedBy(Tokens.s2),
            content = content,
        )
    }
}

/** A setting: the label (and its help) on the left, the control on the right; stacked when the width is short. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingRow(label: String, help: String? = null, control: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val text: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                Text(label, style = MaterialTheme.typography.titleMedium)
                if (help != null) Text(help, style = MaterialTheme.typography.bodySmall, color = Tokens.textSecondary)
            }
        }
        if (maxWidth >= 560.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.s2)) {
                text(Modifier.weight(1f))
                control()
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
                text(Modifier)
                control()
            }
        }
    }
}

/** The chips of a [SettingRow]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.s1), verticalArrangement = Arrangement.spacedBy(Tokens.s1)) { content() }
}

/** Which file the Play button picks: language, a quality ceiling, Atmos and remux. */
@Composable
private fun PlaybackSection() {
    val prefs = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    SettingsSection(stringResource(R.string.playback), stringResource(R.string.playback_help)) {
        SettingRow(stringResource(R.string.audio_language)) {
            Chips {
                SelectChip(stringResource(R.string.lang_es), prefs.audioLanguage == "es", { prefs.audioLanguage = "es" })
                SelectChip(stringResource(R.string.lang_en), prefs.audioLanguage == "en", { prefs.audioLanguage = "en" })
            }
        }
        SettingRow(stringResource(R.string.max_quality)) {
            Chips {
                SelectChip(stringResource(R.string.quality_device), prefs.maxQuality == null, { prefs.maxQuality = null })
                SelectChip("1080p", prefs.maxQuality == Quality.FHD, { prefs.maxQuality = Quality.FHD })
                SelectChip("4K", prefs.maxQuality == Quality.UHD, { prefs.maxQuality = Quality.UHD })
            }
        }
        SettingRow(stringResource(R.string.prefer)) {
            Chips {
                SelectChip("Atmos", prefs.preferAtmos, { prefs.preferAtmos = !prefs.preferAtmos })
                SelectChip("Remux", prefs.preferRemux, { prefs.preferRemux = !prefs.preferRemux })
            }
        }
        if (com.trvl.app.player.mpvAvailable) SettingRow(stringResource(R.string.player_engine), stringResource(R.string.player_engine_help)) {
            Chips {
                SelectChip("ExoPlayer", prefs.playerEngine == EngineKind.EXO, { prefs.playerEngine = EngineKind.EXO })
                SelectChip(stringResource(R.string.engine_mpv), prefs.playerEngine == EngineKind.MPV, { prefs.playerEngine = EngineKind.MPV })
            }
        }
        SettingRow(stringResource(R.string.volume_boost), stringResource(R.string.volume_boost_help)) {
            Chips {
                com.trvl.app.player.BOOST_LEVELS.forEach { l ->
                    SelectChip("$l %", prefs.volumeBoost == l, { prefs.volumeBoost = l })
                }
            }
        }
        SettingRow(stringResource(R.string.dv_profile7)) {
            Chips {
                SelectChip(stringResource(R.string.dv_convert), prefs.dolbyVisionConvert, { prefs.dolbyVisionConvert = !prefs.dolbyVisionConvert })
            }
        }
        if (isTv()) SettingRow(stringResource(R.string.match_frame_rate), stringResource(R.string.match_frame_rate_help)) {
            Chips {
                SelectChip(stringResource(R.string.match_frame_rate_on), prefs.matchFrameRate, { prefs.matchFrameRate = !prefs.matchFrameRate })
            }
        }
    }
}

/** Subtitle style (ui/SubtitleStyleEditor.kt), applied in the player; SSA/ASS keep their own unless told otherwise. */
@Composable
private fun SubtitleSection() {
    val prefs = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    SettingsSection(stringResource(R.string.subtitles), stringResource(R.string.subtitles_help)) {
        SubtitleStyleSettings()
        SettingRow(stringResource(R.string.subtitles_ass), stringResource(R.string.subtitles_ass_help)) {
            Chips {
                SelectChip(stringResource(R.string.subtitles_ass_file_style), prefs.assFileStyle, { prefs.assFileStyle = !prefs.assFileStyle })
            }
        }
    }
}

/** Opens [RemoteConfigDialog]: TV-only, first in the list since typing keys with a remote is the main pain point here. */
@Composable
private fun RemoteConfigSection() {
    var open by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> open = granted; denied = !granted }
    SettingsSection(stringResource(R.string.remote_configure), stringResource(R.string.remote_configure_help)) {
        if (denied) Text(stringResource(R.string.remote_permission), color = MaterialTheme.colorScheme.error)
        TvButton(onClick = {
            // Android 17 lets nobody on the network reach the page without it.
            if (Build.VERSION.SDK_INT < 37 || context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) open = true
            else ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }) { Text(stringResource(R.string.remote_configure)) }
    }
    if (open) RemoteConfigDialog(onDismiss = { open = false })
}

/** The local catalog: check for a newer one now instead of waiting for the next start, and the daily background update. */
@Composable
private fun CatalogSection(catalog: com.trvl.app.data.CatalogStore) {
    val busy = catalog.syncing.value != null
    val prefs = LocalPrefs.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importDoneText = stringResource(R.string.catalog_import_done)
    val importSyncFailedText = stringResource(R.string.catalog_import_sync_failed)
    val importFailedTemplate = stringResource(R.string.catalog_import_failed)
    var packageUrl by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    var importFailed by remember { mutableStateOf(false) }
    SettingsSection(stringResource(R.string.catalog), stringResource(R.string.catalog_help)) {
        Text(stringResource(R.string.catalog_import_help), color = Tokens.textSecondary)
        TextInput(
            packageUrl,
            { packageUrl = it; importMessage = null },
            stringResource(R.string.catalog_import_url),
            Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        TvButton(
            onClick = {
                scope.launch {
                    importing = true
                    importMessage = null
                    try {
                        val imported = withContext(Dispatchers.IO) { ConfigImporter.download(packageUrl) }
                        ConfigImporter.install(imported, prefs)
                        val synced = catalog.refresh(imported.boot).await()
                        importFailed = !synced
                        importMessage = if (synced) importDoneText else importSyncFailedText
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        importFailed = true
                        importMessage = String.format(importFailedTemplate, e.message ?: e.javaClass.simpleName)
                    } finally {
                        importing = false
                    }
                }
            },
            enabled = !importing && !busy && packageUrl.isNotBlank(),
        ) {
            Text(stringResource(if (importing) R.string.catalog_importing else R.string.catalog_import_button))
        }
        importMessage?.let { Text(it, color = if (importFailed) MaterialTheme.colorScheme.error else Tokens.textSecondary) }
        val boot = prefs.catalogBoot
        TvButton(onClick = { boot?.let { catalog.refresh(it) } }, enabled = !busy && boot != null) {
            Text(stringResource(if (busy) R.string.catalog_updating else R.string.catalog_update))
        }
        SettingRow(stringResource(R.string.catalog_background), stringResource(R.string.catalog_background_help)) {
            Chips {
                SelectChip(stringResource(R.string.catalog_background_on), prefs.backgroundSync, {
                    prefs.backgroundSync = !prefs.backgroundSync
                    com.trvl.app.work.CatalogWork.apply(context, prefs.backgroundSync)
                })
            }
        }
    }
}

/**
 * The app's language: automatic (the device's) or a fixed one, through Android's per-app language
 * (13+), the same setting the system shows under Apps. The screen changes in place (the manifest's configChanges).
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun LanguageSection() {
    val locales = LocalContext.current.getSystemService(LocaleManager::class.java)
    // Read again when it changes elsewhere: from the phone page, or in Android's settings.
    var tag by remember(LocalConfiguration.current) { mutableStateOf(locales.applicationLocales.toLanguageTags()) }
    SettingsSection(stringResource(R.string.language)) {
        SettingRow(stringResource(R.string.language_help)) {
            Chips {
                listOf("" to R.string.language_auto, "es" to R.string.language_es, "en" to R.string.language_en).forEach { (t, label) ->
                    SelectChip(stringResource(label), tag.substringBefore('-') == t, {
                        tag = t
                        locales.applicationLocales = LocaleList.forLanguageTags(t)
                    })
                }
            }
        }
    }
}

/**
 * The catalog provider (the Nebula API that turns catalog links into files): address and the identity it expects. Saved
 * values sit sealed by the Keystore and win over the build's own; the secret is write-only. https only: TLS stays on.
 */
@Composable
private fun ProviderSection() {
    val secrets = Playback.secrets
    @Suppress("UNUSED_VARIABLE") val rev = secrets.providerRevision.intValue
    val current = Playback.resolverConfig()
    var url by remember(rev) { mutableStateOf(current.baseUrl) }
    var agent by remember(rev) { mutableStateOf(current.userAgent) }
    var client by remember(rev) { mutableStateOf(current.client) }
    var version by remember(rev) { mutableStateOf(current.version) }
    var secret by remember(rev) { mutableStateOf("") }
    val secretSet = current.secret.isNotBlank()
    SettingsSection(stringResource(R.string.provider), stringResource(R.string.provider_help)) {
        Text(
            stringResource(if (current.isConfigured) R.string.provider_configured else R.string.provider_missing),
            color = Tokens.textSecondary,
        )
        TextInput(url, { url = it }, stringResource(R.string.provider_url), Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        val urlOk = url.isBlank() || url.trim().startsWith("https://")
        if (!urlOk) Text(stringResource(R.string.provider_https), color = MaterialTheme.colorScheme.error)
        TextInput(agent, { agent = it }, stringResource(R.string.provider_user_agent), Modifier.fillMaxWidth())
        TextInput(client, { client = it }, stringResource(R.string.provider_client), Modifier.fillMaxWidth())
        TextInput(version, { version = it }, stringResource(R.string.provider_version), Modifier.fillMaxWidth())
        if (secretSet && secret.isEmpty()) Text(stringResource(R.string.provider_secret_saved), color = Tokens.textSecondary)
        TextInput(
            secret, { secret = it }, stringResource(R.string.provider_secret), Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.s2)) {
            TvButton(onClick = {
                secrets.setProvider(ProviderField.URL, url); secrets.setProvider(ProviderField.USER_AGENT, agent)
                secrets.setProvider(ProviderField.CLIENT, client); secrets.setProvider(ProviderField.VERSION, version)
                if (secret.isNotBlank()) secrets.setProvider(ProviderField.SECRET, secret)
            }, enabled = urlOk) { Text(stringResource(R.string.save)) }
            TvOutlinedButton(onClick = { ProviderField.entries.forEach { secrets.setProvider(it, null) } }) { Text(stringResource(R.string.provider_reset)) }
        }
    }
}

/** Which catalogs are on, and Reborn's address and write-only key. */
@Composable
private fun CatalogSources(catalog: com.trvl.app.data.CatalogStore) {
    val s = Playback.secrets
    var url by remember(s.rebornUrl) { mutableStateOf(s.rebornUrl) }
    var key by remember { mutableStateOf("") }
    var enabled by remember(s.rebornEnabled) { mutableStateOf(s.rebornEnabled) }
    var nebula by remember(s.nebulaEnabled) { mutableStateOf(s.nebulaEnabled) }
    val base = url.trim().trimEnd('/')
    SettingsSection("Reborn", stringResource(R.string.reborn_help)) {
        Chips {
            SelectChip("Nebula", nebula, { nebula = !nebula })
            SelectChip("Reborn", enabled, { enabled = !enabled })
        }
        TextInput(url, { url = it }, stringResource(R.string.reborn_url), Modifier.fillMaxWidth())
        TextInput(key, { key = it }, if (s.hasRebornKey() && base == s.rebornUrl) stringResource(R.string.reborn_key_keep) else stringResource(R.string.reborn_key),
            Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation())
        TvButton(onClick = { s.setCatalogs(base, key, enabled, nebula); key = ""; catalog.reload() },
            enabled = s.validCatalogs(base, key, enabled)) { Text(stringResource(R.string.save)) }
    }
}

/**
 * The user's own TMDB key, used for title logos ([com.trvl.app.data.TmdbLogos]); write-only like the debrid keys.
 */
@Composable
private fun TmdbSection() {
    val secrets = Playback.secrets
    SettingsSection(stringResource(R.string.tmdb), stringResource(R.string.tmdb_help)) {
        if (secrets.hasTmdbKey()) {
            SettingRow(stringResource(R.string.tmdb_saved)) {
                TvOutlinedButton(onClick = { secrets.setTmdbKey(null) }) { Text(stringResource(R.string.remove)) }
            }
        } else {
            var key by remember { mutableStateOf("") }
            TextInput(
                key, { key = it }, stringResource(R.string.tmdb_key), Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
            )
            TvButton(onClick = { secrets.setTmdbKey(key); key = "" }, enabled = key.isNotBlank()) { Text(stringResource(R.string.save)) }
        }
    }
}

/** One debrid account. Write-only: once saved the key is never shown again, only removed (then re-entered). */
@Composable
private fun DebridSection(d: Debrid) {
    val secrets = Playback.secrets
    SettingsSection(d.label, stringResource(R.string.debrid_help, d.keyPage)) {
        if (secrets.has(d)) {
            SettingRow(stringResource(R.string.debrid_saved)) {
                TvOutlinedButton(onClick = { secrets.setKey(d, null) }) { Text(stringResource(R.string.remove)) }
            }
        } else {
            var key by remember { mutableStateOf("") }
            TextInput(
                key, { key = it }, stringResource(R.string.debrid_key), Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
            )
            TvButton(onClick = { secrets.setKey(d, key); key = "" }, enabled = key.isNotBlank()) { Text(stringResource(R.string.save)) }
        }
    }
}

/** The version line. */
@Composable
private fun AboutSection() {
    Text(
        stringResource(R.string.version_line, com.trvl.app.BuildConfig.VERSION_NAME),
        style = MaterialTheme.typography.bodySmall, color = Tokens.textSecondary, modifier = Modifier.padding(horizontal = Tokens.s1),
    )
    // Third-party notices (GPL-3.0 obligations included): plain text, so a TV remote never needs to open a link.
    SettingsSection(stringResource(R.string.licences), stringResource(R.string.licences_help)) {
        NOTICES.forEach { n ->
            Column {
                Text(n.name, style = MaterialTheme.typography.bodyMedium)
                Text("${n.licence} · ${n.source}", style = MaterialTheme.typography.bodySmall, color = Tokens.textSecondary)
            }
        }
    }
}

@Composable
private fun UsenetSection() {
    val secrets = Playback.secrets
    val accounts = secrets.usenetAccounts
    var editing by remember(accounts) { mutableStateOf<UsenetAccount?>(null) }
    SettingsSection("Usenet", stringResource(R.string.usenet_help)) {
        var limit by remember(secrets.usenetLimit) { mutableStateOf(secrets.usenetLimit.toString()) }
        val value = limit.toIntOrNull() ?: 0
        TextInput(limit, { limit = it }, stringResource(R.string.usenet_total), Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        TvButton(onClick = { secrets.setUsenetLimit(value) },
            enabled = value in 1..UsenetAccount.MAX_CONNECTIONS && value != secrets.usenetLimit) {
            Text(stringResource(R.string.save))
        }
        for (account in accounts) {
            val label = when {
                !account.enabled -> R.string.usenet_disabled
                account.role == ServerRole.BACKUP -> R.string.usenet_backup
                else -> R.string.usenet_parallel
            }
            TvOutlinedButton(onClick = { editing = account }) { Text(account.name + " · " + stringResource(label)) }
        }
        TvButton(
            onClick = { editing = UsenetAccount(host = "", user = "", password = "") },
            enabled = accounts.size < UsenetAccount.MAX_CONNECTIONS,
        ) { Text(stringResource(R.string.usenet_add)) }
        val original = editing ?: return@SettingsSection
        androidx.compose.runtime.key(original.id) {
            val existing = accounts.any { it.id == original.id }
            var name by remember { mutableStateOf(original.name) }
            var host by remember { mutableStateOf(original.host) }
            var port by remember { mutableStateOf(original.port.toString()) }
            var user by remember { mutableStateOf(original.user) }
            var password by remember { mutableStateOf("") }
            var connections by remember { mutableStateOf(original.connections.toString()) }
            var role by remember { mutableStateOf(original.role) }
            var enabled by remember { mutableStateOf(original.enabled) }
            val unchanged = existing && host.trim() == original.host && port.toIntOrNull() == original.port && user.trim() == original.user
            val draft = original.copy(
                name = name.trim().ifEmpty { host.trim() }, host = host.trim(), port = port.toIntOrNull() ?: 0,
                user = user.trim(), password = if (password.isEmpty() && unchanged) original.password else password,
                connections = connections.toIntOrNull() ?: 0, role = role, enabled = enabled,
            )
            TextInput(name, { name = it }, stringResource(R.string.usenet_name), Modifier.fillMaxWidth())
            TextInput(host, { host = it }, stringResource(R.string.usenet_host), Modifier.fillMaxWidth())
            val numeric = KeyboardOptions(keyboardType = KeyboardType.Number)
            TextInput(port, { port = it }, stringResource(R.string.usenet_port), Modifier.fillMaxWidth(), keyboardOptions = numeric)
            TextInput(user, { user = it }, stringResource(R.string.usenet_user), Modifier.fillMaxWidth())
            TextInput(
                password, { password = it }, stringResource(if (unchanged) R.string.usenet_keep else R.string.usenet_password),
                Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
            )
            TextInput(connections, { connections = it }, stringResource(R.string.usenet_connections), Modifier.fillMaxWidth(), keyboardOptions = numeric)
            Chips {
                SelectChip(stringResource(R.string.usenet_parallel), role == ServerRole.PARALLEL, { role = ServerRole.PARALLEL })
                SelectChip(stringResource(R.string.usenet_backup), role == ServerRole.BACKUP, { role = ServerRole.BACKUP })
                SelectChip(stringResource(R.string.usenet_enabled), enabled, { enabled = !enabled })
            }
            Chips {
                TvButton(onClick = {
                    secrets.setUsenetAccounts(if (existing) accounts.map { if (it.id == draft.id) draft else it } else accounts + draft)
                    editing = null
                }, enabled = draft.isComplete) { Text(stringResource(R.string.save)) }
                TvOutlinedButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) }
                if (existing) TvOutlinedButton(onClick = {
                    secrets.setUsenetAccounts(accounts.filterNot { it.id == original.id })
                    editing = null
                }) { Text(stringResource(R.string.remove)) }
            }
        }
    }
}
