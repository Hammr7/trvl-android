package com.trvl.app.ui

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.trvl.app.R

/** Settings → Interface: every theme as a sample of itself. It changes at once. */
@Composable
internal fun ThemeSection() {
    val prefs = LocalPrefs.current
    SettingsSection(stringResource(R.string.theme), stringResource(R.string.theme_help)) {
        Chips { Themes.forEach { t -> ThemeSample(t, chosenTheme.value === t) { prefs.theme = t.id; chosenTheme.value = t } } }
    }
}

@Composable
private fun ThemeSample(t: AppTheme, chosen: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = t.corners.shapeM
    // The ring has its own room, so nothing moves with focus and it shows on a sample of any colour.
    Box(
        Modifier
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
                Text(stringResource(t.label), color = t.palette.text, style = MaterialTheme.typography.labelLarge.copy(fontFamily = t.font), fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.sHalf)) {
                Box(Modifier.size(Specs.ThemeSample.bar, Specs.ThemeSample.dot).background(t.palette.accentFill, t.corners.pill))
                listOf(t.palette.surfaceHigh, t.palette.accentText, t.palette.focus).forEach { Box(Modifier.size(Specs.ThemeSample.dot).background(it, CircleShape)) }
            }
        }
    }
}
