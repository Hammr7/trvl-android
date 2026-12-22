package com.trvl.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import java.util.Locale

/** "Español (España)", "Inglés": the region only where [SourceInfo.CHOICES] tells two of them apart. */
fun languageChoiceName(code: String, locale: Locale = Locale.getDefault()): String =
    Locale.forLanguageTag(if (code == "es") "es-ES" else code).getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }

/** Languages in order of preference: a row each, to move or remove, and a button that shows the ones left to add. */
@Composable
internal fun LanguageOrder(title: String, help: String, chosen: List<String>, onChange: (List<String>) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    // The button pressed may be gone or elsewhere after the change: focus is sent to where it makes sense.
    var focus by remember { mutableStateOf<String?>(null) }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun target(id: String) = Modifier.focusRequester(requesters.getOrPut(id) { FocusRequester() })
    LaunchedEffect(focus) {
        val id = focus ?: return@LaunchedEffect
        withFrameNanos { }
        runCatching { requesters.getValue(id).requestFocus() }
        focus = null
    }
    fun move(from: Int, to: Int) {
        val next = chosen.toMutableList().apply { add(to, removeAt(from)) }
        val up = to < from
        focus = chosen[from] + if (up && to > 0 || !up && to == next.lastIndex) "up" else "down"
        onChange(next)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.s1)) {
        // On the right, like every other control: a remote's Down goes straight past a button on the left.
        SettingRow(title, help) {
            SelectChip(stringResource(if (adding) R.string.cancel else R.string.language_add), false, { adding = !adding; if (adding) focus = "first" }, target("add"))
        }
        if (adding) Chips {
            (SourceInfo.CHOICES - chosen.toSet()).forEachIndexed { i, code ->
                SelectChip(languageChoiceName(code), false, { adding = false; focus = "add"; onChange(chosen + code) }, if (i == 0) target("first") else Modifier)
            }
        }
        val up = stringResource(R.string.language_move_up)
        val down = stringResource(R.string.language_move_down)
        chosen.forEachIndexed { i, code ->
            key(code) {
                SettingRow("${i + 1}. ${languageChoiceName(code)}") {
                    Chips {
                        if (i > 0) SelectChip("↑", false, { move(i, i - 1) }, target(code + "up").semantics { contentDescription = up })
                        if (i < chosen.lastIndex) SelectChip("↓", false, { move(i, i + 1) }, target(code + "down").semantics { contentDescription = down })
                        SelectChip(stringResource(R.string.remove), false, { focus = "add"; onChange(chosen - code) })
                    }
                }
            }
        }
    }
}
