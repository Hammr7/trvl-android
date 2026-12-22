package com.trvl.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.trvl.app.R
import com.trvl.app.catalog.SourceInfo
import com.trvl.app.catalog.TrackCombo
import java.util.Locale

/** "Español (España)", "Inglés": the region only where [SourceInfo.CHOICES] tells two of them apart. */
fun languageChoiceName(code: String, locale: Locale = Locale.getDefault()): String =
    Locale.forLanguageTag(if (code == "es") "es-ES" else code).getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }

@Composable
private fun audioName(code: String) = if (code == TrackCombo.ORIGINAL) stringResource(R.string.combo_original) else languageChoiceName(code)

/** "Japonés (solo si es el original) · Subtítulos: Español (España)". */
@Composable
private fun comboName(c: TrackCombo): String = audioName(c.audio) +
    (if (c.onlyOriginal) " (" + stringResource(R.string.combo_only_original_short) + ")" else "") + " · " +
    (c.subtitles?.let { stringResource(R.string.subtitles) + ": " + languageChoiceName(it) } ?: stringResource(R.string.combo_no_subtitles))

/** The combinations of audio and subtitles in order of preference: a row each, to move or remove, and a form to add one. */
@Composable
internal fun TrackCombos(combos: List<TrackCombo>, onChange: (List<TrackCombo>) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    // The button pressed may be gone or elsewhere after the change: focus is sent to where it makes sense.
    var focus by remember { mutableStateOf<Any?>(null) }
    val requesters = remember { HashMap<Any, FocusRequester>() }
    fun target(id: Any) = Modifier.focusRequester(requesters.getOrPut(id) { FocusRequester() })
    LaunchedEffect(focus) {
        val id = focus ?: return@LaunchedEffect
        withFrameNanos { }
        runCatching { requesters.getValue(id).requestFocus() }
        focus = null
    }
    fun move(from: Int, to: Int) {
        val next = combos.toMutableList().apply { add(to, removeAt(from)) }
        val up = to < from
        focus = combos[from] to (if (up) to > 0 else to == next.lastIndex)
        onChange(next)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
        // On the right, like every other control: a remote's Down goes straight past a button on the left.
        SettingRow(stringResource(R.string.combos), stringResource(R.string.combos_help)) {
            SelectChip(stringResource(if (adding) R.string.cancel else R.string.combo_new), false, { adding = !adding; if (adding) focus = "first" }, target("add"))
        }
        if (adding) ComboForm(target("first")) { adding = false; focus = "add"; if (it !in combos) onChange(combos + it) }
        val up = stringResource(R.string.combo_move_up)
        val down = stringResource(R.string.combo_move_down)
        combos.forEachIndexed { i, c ->
            key(c) {
                SettingRow("${i + 1}. ${comboName(c)}") {
                    Chips {
                        if (i > 0) SelectChip("↑", false, { move(i, i - 1) }, target(c to true).semantics { contentDescription = up })
                        if (i < combos.lastIndex) SelectChip("↓", false, { move(i, i + 1) }, target(c to false).semantics { contentDescription = down })
                        SelectChip(stringResource(R.string.remove), false, { focus = "add"; onChange(combos - c) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ComboForm(first: Modifier, onAdd: (TrackCombo) -> Unit) {
    var audio by remember { mutableStateOf(TrackCombo.ORIGINAL) }
    var only by remember { mutableStateOf(false) }
    var subtitles by remember { mutableStateOf<String?>(null) }
    Text(stringResource(R.string.combo_audio), style = MaterialTheme.typography.bodySmall, color = Tokens.textSecondary)
    Chips {
        (listOf(TrackCombo.ORIGINAL) + SourceInfo.CHOICES).forEachIndexed { i, c -> SelectChip(audioName(c), audio == c, { audio = c }, if (i == 0) first else Modifier) }
    }
    if (audio != TrackCombo.ORIGINAL) SelectChip(stringResource(R.string.combo_only_original), only, { only = !only })
    Text(stringResource(R.string.subtitles), style = MaterialTheme.typography.bodySmall, color = Tokens.textSecondary)
    Chips {
        SelectChip(stringResource(R.string.combo_no_subtitles), subtitles == null, { subtitles = null })
        SourceInfo.CHOICES.forEach { c -> SelectChip(languageChoiceName(c), subtitles == c, { subtitles = c }) }
    }
    TvButton({ onAdd(TrackCombo(audio, only && audio != TrackCombo.ORIGINAL, subtitles)) }) { Text(stringResource(R.string.combo_add)) }
}
