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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.withFrameNanos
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
import com.trvl.app.data.ServiceCheck
import com.trvl.app.data.ServiceChecks
import com.trvl.app.debrid.Debrid
import com.trvl.app.usenet.ServerRole
import com.trvl.app.usenet.UsenetAccount
import com.trvl.app.nebula.ConfigImporter
import com.trvl.app.player.AudioDecoding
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
 * cards). Tablet and TV: tabs across the top, the cards from the rail to the right margin.
 */
@Composable
fun SettingsScreen(nav: Navigator, catalog: com.trvl.app.data.CatalogStore, addCatalog: MutableState<Boolean>) {
    val tv = isTv()
    val phone = isPhone()
    val bottom = if (phone) (if (isPhoneSideways()) 0.dp else Tokens.bottomBarHeight) + Tokens.s1 + LocalNavInset.current else Tokens.s1
    val pages = buildList {
        // On TV, typing the other fields with a remote is painful: offer the phone shortcut before anything else.
        if (tv) add(SettingsPage(stringResource(R.string.remote_configure)) { RemoteConfigSection() })
        add(SettingsPage(stringResource(R.string.catalog)) { CatalogSection(catalog, addCatalog) })
        add(SettingsPage(stringResource(R.string.content_providers)) {
            Debrid.entries.forEach { DebridSection(it) }
            UsenetSection()
        })
        add(SettingsPage(stringResource(R.string.tmdb)) { TmdbSection() })
        add(SettingsPage(stringResource(R.string.interface_title)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) LanguageSection()
            InterfaceSection()
        })
        add(SettingsPage(stringResource(R.string.playback)) { PlaybackSection() })
        add(SettingsPage(stringResource(R.string.subtitles)) { SubtitleSection() })
        add(SettingsPage(stringResource(R.string.settings_about)) { AboutSection() })
    }
    val shown = remember { mutableStateOf<Int?>(null) }
    if (addCatalog.value) LaunchedEffect(Unit) { shown.value = if (tv) 1 else 0 } // the catalog's place in the list above
    if (phone) PagedSettings(pages, bottom, shown) else TabbedSettings(pages, bottom, shown)
}

/** Phone: a button per section; tapping one opens it alone, with a back button to return to the list. */
@Composable
private fun PagedSettings(pages: List<SettingsPage>, bottom: androidx.compose.ui.unit.Dp, shown: MutableState<Int?>) {
    var open by shown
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
                // Above the keyboard, so the field being typed in and the buttons below it can be scrolled to.
                Modifier.fillMaxWidth().weight(1f).imePadding().verticalScroll(rememberScrollState())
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
private fun TabbedSettings(pages: List<SettingsPage>, bottom: androidx.compose.ui.unit.Dp, shown: MutableState<Int?>) {
    val selected = shown.value ?: 0
    Column(Modifier.fillMaxHeight().fillMaxWidth().padding(bottom = bottom)) {
        LazyRow(
            Modifier.fillMaxWidth().padding(bottom = Tokens.s2),
            // The content's own `s1`: with `contentStartTv` it makes the rail margin, as in the poster grids.
            contentPadding = PaddingValues(horizontal = Tokens.s1),
            horizontalArrangement = Arrangement.spacedBy(Tokens.s1),
        ) {
            itemsIndexed(pages) { i, p -> SelectChip(p.title, selected == i, { shown.value = i }) }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Tokens.s1),
            verticalArrangement = Arrangement.spacedBy(Tokens.s3),
        ) { pages[selected].content() }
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
internal fun SettingRow(label: String, help: String? = null, control: @Composable () -> Unit) {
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
internal fun Chips(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.s1), verticalArrangement = Arrangement.spacedBy(Tokens.s1)) { content() }
}

/** Which file the Play button picks: language, a quality ceiling, Atmos and remux. */
@Composable
private fun PlaybackSection() {
    val prefs = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    SettingsSection(stringResource(R.string.playback), stringResource(R.string.playback_help)) {
        TrackCombos(prefs.trackCombos) { prefs.trackCombos = it }
        SettingRow(stringResource(R.string.forced_subtitles), stringResource(R.string.forced_subtitles_help)) {
            Chips { SelectChip(stringResource(R.string.forced_subtitles_on), prefs.forcedSubtitles, { prefs.forcedSubtitles = !prefs.forcedSubtitles }) }
        }
        SettingRow(stringResource(R.string.max_quality)) {
            Chips {
                SelectChip(stringResource(if (isTv()) R.string.quality_device else R.string.quality_device_here), prefs.maxQuality == null, { prefs.maxQuality = null })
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
        SettingRow(stringResource(R.string.audio_decoding), stringResource(R.string.audio_decoding_help)) {
            Chips {
                SelectChip(stringResource(R.string.audio_decoding_auto), prefs.audioDecoding == AudioDecoding.AUTO, { prefs.audioDecoding = AudioDecoding.AUTO })
                SelectChip(stringResource(R.string.audio_decoding_device), prefs.audioDecoding == AudioDecoding.DEVICE, { prefs.audioDecoding = AudioDecoding.DEVICE })
                SelectChip(stringResource(R.string.audio_decoding_software), prefs.audioDecoding == AudioDecoding.SOFTWARE, { prefs.audioDecoding = AudioDecoding.SOFTWARE })
            }
        }
        SettingRow(stringResource(R.string.volume_boost), stringResource(R.string.volume_boost_help)) {
            Chips {
                com.trvl.app.player.BOOST_LEVELS.forEach { l ->
                    SelectChip("$l %", prefs.volumeBoost == l, { prefs.volumeBoost = l })
                }
            }
        }
        SettingRow(stringResource(R.string.dv_profile7), stringResource(R.string.dv_profile7_help)) {
            Chips {
                SelectChip(stringResource(R.string.dv_convert), prefs.dolbyVisionConvert, { prefs.dolbyVisionConvert = !prefs.dolbyVisionConvert })
            }
        }
        if (isTv()) SettingRow(stringResource(R.string.match_frame_rate), stringResource(R.string.match_frame_rate_help)) {
            Chips {
                SelectChip(stringResource(R.string.match_frame_rate_on), prefs.matchFrameRate, { prefs.matchFrameRate = !prefs.matchFrameRate })
            }
        }
        if (isTv()) SettingRow(stringResource(R.string.match_resolution), stringResource(R.string.match_resolution_help)) {
            Chips {
                SelectChip(stringResource(R.string.match_frame_rate_on), prefs.matchResolution, { prefs.matchResolution = !prefs.matchResolution })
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
    val phone = rememberPhoneConfig()
    SettingsSection(stringResource(R.string.remote_configure), stringResource(R.string.remote_configure_help)) {
        if (phone.denied) Text(stringResource(R.string.remote_permission), color = MaterialTheme.colorScheme.error)
        TvButton(phone.open) { Text(stringResource(R.string.remote_configure)) }
    }
}

/** [open] shows the QR code, asking first for what Android needs; [denied]: the user refused it. */
class PhoneConfig(val denied: Boolean, val open: () -> Unit)

/** Holds [RemoteConfigDialog]: the page works for as long as the caller stays on screen. */
@Composable
fun rememberPhoneConfig(): PhoneConfig {
    var open by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> open = granted; denied = !granted }
    if (open) RemoteConfigDialog(onDismiss = { open = false })
    return PhoneConfig(denied) {
        // Android 17 lets nobody on the network reach the page without it.
        if (Build.VERSION.SDK_INT < 37 || context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) open = true
        else ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }
}

/** The catalogs a provider can bring; the app shows all the enabled ones as one. */
private enum class ProviderType(val label: String) { NEBULA("Nebula"), REBORN("Reborn") }

/** The catalog providers added so far, each a row of chips, and a button that opens the form to add one. */
@Composable
private fun CatalogSection(catalog: com.trvl.app.data.CatalogStore, addCatalog: MutableState<Boolean>) {
    val busy = catalog.syncing.value != null
    val secrets = Playback.secrets
    val prefs = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    val context = LocalContext.current
    val boot = prefs.catalogBoot
    val rebornUrl = secrets.rebornUrl
    val rebornCheck = rememberServiceCheck(ProviderType.REBORN.label)
    var adding by remember { mutableStateOf(false) }
    if (addCatalog.value) LaunchedEffect(Unit) { adding = true; addCatalog.value = false }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    // What had the focus goes away when a row is removed or the form closes: it moves to the button, not to nowhere.
    val add = remember { FocusRequester() }
    var focusAdd by remember { mutableStateOf(false) }
    SettingsSection(stringResource(R.string.catalog), stringResource(R.string.catalog_help)) {
        if (boot == null && rebornUrl.isEmpty()) Text(stringResource(R.string.provider_none), color = Tokens.textSecondary)
        if (boot != null) SettingRow(ProviderType.NEBULA.label, stringResource(R.string.provider_nebula_stored)) {
            Chips {
                SelectChip(stringResource(R.string.provider_enabled), secrets.nebulaEnabled, {
                    secrets.setCatalogs(rebornUrl, "", secrets.rebornEnabled, !secrets.nebulaEnabled)
                    catalog.reload()
                })
                SelectChip(stringResource(if (busy) R.string.catalog_updating else R.string.catalog_update), false, { if (!busy) catalog.refresh(boot) })
                SelectChip(stringResource(R.string.remove), false, {
                    if (!busy) {
                        ConfigImporter.remove(prefs)
                        catalog.reload()
                        focusAdd = true
                    }
                })
            }
        }
        if (rebornUrl.isNotEmpty()) SettingRow(ProviderType.REBORN.label, rebornUrl.removePrefix("https://")) {
            Chips {
                SelectChip(stringResource(R.string.provider_enabled), secrets.rebornEnabled, {
                    if (secrets.validCatalogs(rebornUrl, "", !secrets.rebornEnabled)) {
                        secrets.setCatalogs(rebornUrl, "", !secrets.rebornEnabled, secrets.nebulaEnabled)
                        catalog.reload()
                    }
                })
                SelectChip(stringResource(R.string.service_check), false, {
                    rebornCheck.run({ secrets.savedReborn()?.let(ServiceChecks::reborn) ?: ServiceCheck.REFUSED })
                })
                SelectChip(stringResource(R.string.remove), false, {
                    secrets.setCatalogs("", "", false, secrets.nebulaEnabled)
                    catalog.reload()
                    rebornCheck.clear()
                    focusAdd = true
                })
            }
        }
        rebornCheck.Line()
        if (boot != null) SettingRow(stringResource(R.string.catalog_background), stringResource(R.string.catalog_background_help)) {
            Chips {
                SelectChip(stringResource(R.string.catalog_background_on), prefs.backgroundSync, {
                    prefs.backgroundSync = !prefs.backgroundSync
                    com.trvl.app.work.CatalogWork.apply(context, prefs.backgroundSync)
                })
            }
        }
        if (adding) {
            AddProviderForm(catalog) { text, error ->
                adding = false
                message = text
                failed = error
                focusAdd = true
            }
        } else {
            TvOutlinedButton(onClick = { adding = true; message = null }, modifier = Modifier.focusRequester(add)) {
                Text(stringResource(R.string.provider_add))
            }
            message?.let { Text(it, color = if (failed) MaterialTheme.colorScheme.error else Tokens.textSecondary) }
            if (focusAdd) LaunchedEffect(Unit) {
                runCatching { add.requestFocus() }
                focusAdd = false
            }
        }
    }
}

/**
 * One form for every type of provider: its address, and a write-only key where the type has one. [onClose] gets what to
 * say once it is added (and whether that is a problem), or null if cancelled; a refused address stays here to be fixed.
 */
@Composable
private fun AddProviderForm(catalog: com.trvl.app.data.CatalogStore, onClose: (String?, Boolean) -> Unit) {
    val syncing = catalog.syncing.value != null
    val secrets = Playback.secrets
    val prefs = LocalPrefs.current
    val scope = rememberCoroutineScope()
    val doneText = stringResource(R.string.provider_added)
    val syncFailedText = stringResource(R.string.provider_added_sync_failed)
    val failedTemplate = stringResource(R.string.provider_add_failed)
    var type by remember { mutableStateOf(ProviderType.NEBULA) }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val base = url.trim().trimEnd('/')
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    fun addNebula() = scope.launch {
        busy = true
        error = null
        try {
            val imported = withContext(Dispatchers.IO) { ConfigImporter.download(url) }
            ConfigImporter.install(imported, prefs)
            val synced = catalog.refresh(imported.boot).await()
            onClose(if (synced) doneText else syncFailedText, !synced)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = String.format(failedTemplate, e.message ?: e.javaClass.simpleName)
        } finally {
            busy = false
        }
    }

    fun add() {
        when (type) {
            ProviderType.NEBULA -> addNebula()
            ProviderType.REBORN -> {
                secrets.setCatalogs(base, key.trim(), true, secrets.nebulaEnabled)
                catalog.reload()
                onClose(doneText, false)
            }
        }
    }
    var notice by remember { mutableStateOf(false) }
    if (notice) CatalogNotice(onAccept = { notice = false; prefs.catalogNotice = true; add() }, onDismiss = { notice = false })

    SettingRow(stringResource(R.string.provider_add), stringResource(R.string.provider_add_help)) {
        Chips {
            ProviderType.entries.forEach { t ->
                SelectChip(t.label, type == t, { if (!busy) { type = t; error = null } }, if (t == ProviderType.NEBULA) Modifier.focusRequester(first) else Modifier)
            }
        }
    }
    TextInput(url, { url = it; error = null }, stringResource(R.string.provider_url), Modifier.fillMaxWidth().showItself(below = FORM_IN_SIGHT),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
    if (type == ProviderType.REBORN) TextInput(
        key, { key = it }, stringResource(R.string.provider_key), Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation(),
    )
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val canAdd = when (type) {
        ProviderType.NEBULA -> !busy && !syncing && url.isNotBlank()
        ProviderType.REBORN -> secrets.validCatalogs(base, key.trim(), true)
    }
    val confirm = remember { FocusRequester() }
    // Down from a field as wide as the card would land on Cancel, the button nearest to its middle.
    Box(Modifier.focusProperties { onEnter = { if (canAdd) confirm.requestFocus() } }.focusGroup()) { Chips {
        TvButton(
            onClick = { if (prefs.catalogNotice) add() else notice = true },
            modifier = Modifier.focusRequester(confirm),
            enabled = canAdd,
        ) { Text(stringResource(if (busy) R.string.provider_adding else R.string.provider_add_confirm)) }
        TvOutlinedButton(onClick = { onClose(null, false) }, enabled = !busy) { Text(stringResource(R.string.cancel)) }
    } }
}

/** Before the first catalog is added, once: whose they are and what may be watched. The phone page asks the same. */
@Composable
private fun CatalogNotice(onAccept: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.catalog_notice_title)) },
        text = { Text(stringResource(R.string.catalog_notice)) },
        confirmButton = { TvTextButton(onAccept, Modifier.focusRequester(first)) { Text(stringResource(R.string.catalog_notice_accept)) } },
        dismissButton = { TvTextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        containerColor = Tokens.surface,
    )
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

/** For the TV boxes (or tablets) that [isTv] takes for something else. */
@Composable
private fun InterfaceSection() {
    val prefs = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    SettingsSection(stringResource(R.string.interface_title)) {
        SettingRow(stringResource(R.string.interface_mode), stringResource(R.string.interface_help)) {
            Chips {
                listOf(InterfaceMode.AUTO to R.string.interface_auto, InterfaceMode.TV to R.string.interface_tv, InterfaceMode.TOUCH to R.string.interface_touch).forEach { (m, label) ->
                    SelectChip(stringResource(label), prefs.interfaceMode == m, {
                        prefs.interfaceMode = m
                        interfaceMode.value = m
                    })
                }
            }
        }
    }
}

/** The user's own TMDB key, used for title logos ([com.trvl.app.data.TmdbLogos]). */
@Composable
private fun TmdbSection() {
    val secrets = Playback.secrets
    KeySection(
        stringResource(R.string.tmdb), stringResource(R.string.tmdb_help), stringResource(R.string.tmdb_key),
        saved = secrets.hasTmdbKey(), stored = secrets::tmdbKey, save = secrets::setTmdbKey, ask = ServiceChecks::tmdb,
    )
    val prefs = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    SettingsSection(stringResource(R.string.logo_order), stringResource(R.string.logo_order_help)) {
        OrderRows(prefs.logoOrder, { stringResource(it.label) }, { prefs.logoOrder = it })
    }
}

/** One debrid account. */
@Composable
private fun DebridSection(d: Debrid) {
    val secrets = Playback.secrets
    KeySection(
        d.label, stringResource(R.string.debrid_help, d.keyPage), stringResource(R.string.debrid_key),
        saved = secrets.has(d), stored = { secrets.key(d) }, save = { secrets.setKey(d, it) }, ask = { ServiceChecks.debrid(d, it) },
    )
}

/**
 * A service with one API key. Write-only: once saved the key is never shown again, only checked or removed. Saving asks
 * the service first ([ask], off the main thread): a key it refuses is not saved and stays in the field to be fixed; without
 * a clear answer it is saved, so an outage doesn't stop anyone from setting trvl up.
 */
@Composable
private fun KeySection(
    name: String, help: String, label: String, saved: Boolean, stored: () -> String?, save: (String?) -> Unit, ask: (String) -> ServiceCheck,
) {
    val check = rememberServiceCheck(name)
    val again = remember { FocusRequester() }
    var focusAgain by remember { mutableStateOf(false) }
    SettingsSection(name, help) {
        if (saved) {
            SettingRow(stringResource(R.string.key_saved)) {
                Chips {
                    TvOutlinedButton(onClick = { check.run({ stored()?.let(ask) ?: ServiceCheck.REFUSED }) }, modifier = Modifier.focusRequester(again)) {
                        Text(stringResource(R.string.service_check))
                    }
                    TvOutlinedButton(onClick = { save(null); check.clear() }) { Text(stringResource(R.string.remove)) }
                }
            }
            // The Save button that had the focus is gone.
            if (focusAgain) LaunchedEffect(Unit) { runCatching { again.requestFocus() }; focusAgain = false }
        } else {
            var key by remember { mutableStateOf("") }
            TextInput(
                key, { key = it; check.clear() }, label, Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
            )
            TvButton(onClick = {
                val typed = key
                check.run({ ask(typed) }, saving = true) { if (it != ServiceCheck.REFUSED) { save(typed); focusAgain = true } }
            }, enabled = key.isNotBlank()) { Text(stringResource(R.string.save)) }
        }
        check.Line()
    }
}

/** Asks a service in the background and says what it answered; one question at a time. */
private class ServiceCheckState(private val name: String, private val scope: kotlinx.coroutines.CoroutineScope) {
    private var job: kotlinx.coroutines.Job? by mutableStateOf(null)
    private var result by mutableStateOf<ServiceCheck?>(null)
    private var saving = false

    fun run(ask: () -> ServiceCheck, saving: Boolean = false, done: (ServiceCheck) -> Unit = {}) {
        if (job != null) return
        result = null
        this.saving = saving
        job = scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { ask() }
                result = r
                done(r)
            } finally {
                // A cancelled request still ends in its own time, when another may be under way.
                if (job === coroutineContext[kotlinx.coroutines.Job]) job = null
            }
        }
    }

    /** What was asked about has changed: the answer, given or on its way, no longer holds. */
    fun clear() { job?.cancel(); job = null; result = null }

    @Composable
    fun Line() {
        val r = result
        val text = when {
            job != null -> R.string.service_checking
            r == null -> return
            r == ServiceCheck.OK -> R.string.service_ok
            r == ServiceCheck.NOT_PREMIUM -> R.string.service_not_premium
            r == ServiceCheck.REFUSED -> if (saving) R.string.service_refused_unsaved else R.string.service_refused
            else -> if (saving) R.string.service_unknown_saved else R.string.service_unknown
        }
        val bad = job == null && r != ServiceCheck.OK
        Text(stringResource(text, name), Modifier.showItself(text), color = if (bad) MaterialTheme.colorScheme.error else Tokens.textSecondary)
    }
}

@Composable
private fun rememberServiceCheck(name: String): ServiceCheckState {
    val scope = rememberCoroutineScope()
    return remember(name) { ServiceCheckState(name, scope) }
}

/** The version line. */
@Composable
private fun AboutSection() {
    Text(
        stringResource(R.string.version_line, com.trvl.app.BuildConfig.VERSION_NAME),
        style = MaterialTheme.typography.bodySmall, color = Tokens.textSecondary, modifier = Modifier.padding(horizontal = Tokens.s1),
    )
    if (com.trvl.app.data.AppUpdates.enabled) UpdateSection()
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
private fun UpdateSection() {
    val prefs = LocalPrefs.current
    @Suppress("UNUSED_VARIABLE") val rev = prefs.revision.intValue
    val updates = (LocalContext.current.applicationContext as com.trvl.app.TrvlApp).updates
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val latestText = stringResource(R.string.update_latest)
    val failedTemplate = stringResource(R.string.update_check_failed)
    SettingsSection(stringResource(R.string.update_section)) {
        SettingRow(stringResource(R.string.update_check), message ?: stringResource(R.string.update_check_help)) {
            Chips {
                SelectChip(stringResource(R.string.update_check_on), prefs.updateCheck, { prefs.updateCheck = !prefs.updateCheck })
                SelectChip(stringResource(if (checking) R.string.update_checking else R.string.update_check_now), false, {
                    if (!checking) scope.launch {
                        checking = true
                        message = try {
                            updates.offered.value = updates.check()
                            latestText.takeIf { updates.offered.value == null }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            String.format(failedTemplate, e.message ?: e.javaClass.simpleName)
                        } finally {
                            checking = false
                        }
                    }
                })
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
            val check = rememberServiceCheck(draft.name.ifEmpty { "Usenet" })
            TextInput(name, { name = it }, stringResource(R.string.usenet_name), Modifier.fillMaxWidth().showItself(below = FORM_IN_SIGHT))
            TextInput(host, { host = it }, stringResource(R.string.usenet_host), Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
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
                // What is typed, saved or not.
                TvOutlinedButton(onClick = { check.run({ ServiceChecks.usenet(draft) }) }, enabled = draft.isComplete) { Text(stringResource(R.string.service_check)) }
                TvOutlinedButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) }
                if (existing) TvOutlinedButton(onClick = {
                    secrets.setUsenetAccounts(accounts.filterNot { it.id == original.id })
                    editing = null
                }) { Text(stringResource(R.string.remove)) }
            }
            LaunchedEffect(draft.host, draft.port, draft.user, draft.password) { check.clear() }
            check.Line()
        }
    }
}

/** How much of a form below its first field is brought into sight when it opens. */
private val FORM_IN_SIGHT = 160.dp
