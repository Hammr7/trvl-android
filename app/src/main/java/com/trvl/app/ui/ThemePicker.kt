package com.trvl.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.trvl.app.R
import com.trvl.app.themes.ThemeFile
import com.trvl.app.themes.ThemeRefused
import com.trvl.app.themes.ThemeStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Interface: every theme as a sample of itself. It changes at once. */
@Composable
internal fun ThemeSection() {
    val context = LocalContext.current
    val store = remember { (context.applicationContext as? com.trvl.app.TrvlApp)?.themes }
    val prefs = LocalPrefs.current
    val first = remember { FocusRequester() }
    SettingsSection(stringResource(R.string.theme), stringResource(R.string.theme_help)) {
        Chips {
            (Themes + importedThemes.value).forEachIndexed { i, t ->
                ThemeSample(t, chosenTheme.value.id == t.id, if (i == 0) Modifier.focusRequester(first) else Modifier) { prefs.theme = t.id; chosenTheme.value = t }
            }
        }
        if (store != null) ThemeFiles(store) { first.requestFocus() }
    }
}

/** Bringing a theme in and taking one out as a file. A TV has nothing to choose files with: there the phone page does it. */
@Composable
private fun ThemeFiles(store: ThemeStore, onRemoved: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val tv = isTv()
    val chosen = chosenTheme.value
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    fun run(done: suspend () -> String) {
        scope.launch {
            message = try { done().also { failed = false } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                failed = true
                if (e is ThemeRefused) store.explain(e) else resources.getString(R.string.theme_error_file)
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ThemeFile.MIME)) { uri ->
        if (uri != null) run {
            withContext(Dispatchers.IO) {
                val text = store.export(chosenTheme.value.id)
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) }
            }
            resources.getString(R.string.theme_exported)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run {
            val (text, name) = withContext(Dispatchers.IO) { readThemeFile(context, uri) }
            resources.getString(R.string.theme_imported, store.import(text, name).name)
        }
    }
    fun pick(launch: () -> Unit) = try { launch() } catch (_: ActivityNotFoundException) { failed = true; message = resources.getString(R.string.theme_no_picker) }
    // The buttons start where the samples do, not at the row's end: the remote's Down has to find them.
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
        Column {
            Text(stringResource(R.string.theme_file), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(if (tv) R.string.theme_file_help_tv else R.string.theme_file_help), style = MaterialTheme.typography.bodySmall, color = Tokens.textSecondary)
        }
        Chips {
            if (!tv) {
                ActionChip(stringResource(R.string.theme_export), { pick { save.launch(store.fileName(chosen.id)) } })
                // Files that end in .tokens have no type of their own on Android, so none is left out.
                ActionChip(stringResource(R.string.theme_import), { pick { open.launch(arrayOf(ThemeFile.MIME, "application/json", "*/*")) } })
            }
            if (chosen.name != null) ActionChip(stringResource(R.string.theme_remove), {
                // The button goes with the theme: focus moves first.
                onRemoved(); message = null
                scope.launch { store.remove(chosen.id) }
            })
        }
    }
    message?.let { Text(it, color = if (failed) Tokens.danger else Tokens.success, style = MaterialTheme.typography.bodyMedium) }
}

/** The file's text and name. Read no further than a theme can be. */
private fun readThemeFile(context: Context, uri: Uri): Pair<String, String?> {
    val limit = ThemeFile.MAX_CHARS * 4
    val bytes = checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() <= limit) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
        out.toByteArray()
    }
    if (bytes.size > limit) throw ThemeRefused(ThemeRefused.Fault.TOO_BIG)
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    return bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF") to name
}

@Composable
private fun ThemeSample(t: AppTheme, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = t.corners.shapeM
    // The ring has its own room, so nothing moves with focus and it shows on a sample of any colour.
    Box(
        modifier
            .then(if (focused) Modifier.border(Tokens.focusRingWidth, Tokens.focus, shape) else if (chosen) Modifier.border(Tokens.focusRingWidth, Tokens.accentFill, shape) else Modifier)
            .padding(Specs.ThemeSample.ring)
            .background(t.palette.background, shape)
            .border(Tokens.hairline, t.palette.outline, shape)
            .clickable(source, null, role = Role.RadioButton, onClick = onClick)
            .semantics { selected = chosen }
            .padding(Tokens.sMid),
    ) {
        Column(Modifier.widthIn(min = Specs.ThemeSample.width), verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.sHalf)) {
                if (chosen) Icon(Icons.Rounded.Check, null, Modifier.size(Specs.Chip.icon), t.palette.accentText)
                Text(t.name ?: stringResource(t.label), color = t.palette.text, style = MaterialTheme.typography.labelLarge.copy(fontFamily = t.font), fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.sHalf)) {
                Box(Modifier.size(Specs.ThemeSample.bar, Specs.ThemeSample.dot).background(t.palette.accentFill, t.corners.pill))
                listOf(t.palette.surfaceHigh, t.palette.accentText, t.palette.focus).forEach { Box(Modifier.size(Specs.ThemeSample.dot).background(it, CircleShape)) }
            }
        }
    }
}
