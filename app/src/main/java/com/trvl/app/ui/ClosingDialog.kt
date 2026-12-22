package com.trvl.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trvl.app.BuildConfig
import com.trvl.app.R
import com.trvl.app.data.Closing
import com.trvl.app.data.ClosingReason
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

/** On opening trvl after it closed by itself: why, made for a photo or a paste to whoever can help. Nothing is sent. */
@Composable
fun ClosingDialog(closing: Closing, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val details = rememberScrollState()
    var copied by remember { mutableStateOf(false) }
    val time = remember(closing) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(closing.atMs)) }
    val reason = stringResource(
        when (closing.reason) {
            ClosingReason.ERROR -> R.string.closing_error
            ClosingReason.NATIVE -> R.string.closing_native
            ClosingReason.FROZEN -> R.string.closing_frozen
            ClosingReason.MEMORY -> R.string.closing_memory
            ClosingReason.SYSTEM -> R.string.closing_system
        },
    )
    val text = "trvl ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n$time\n${closing.detail}"
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        CompositionLocalProvider(LocalDensity provides density) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().tvOverscan().padding(Tokens.s2), contentAlignment = Alignment.Center) {
                Surface(Modifier.widthIn(max = Tokens.titleColumnMaxWide), RoundedCornerShape(Tokens.radius), Tokens.surface, Tokens.textPrimary) {
                    // As in UpdateDialog: the buttons are one row, so up and down move the text.
                    val scroll = Modifier.onPreviewKeyEvent { e ->
                        val step = when (e.key) { Key.DirectionDown -> 1; Key.DirectionUp -> -1; else -> return@onPreviewKeyEvent false }
                        if (e.type == KeyEventType.KeyDown) scope.launch { details.animateScrollBy(step * details.viewportSize / 2f) }
                        true
                    }
                    Column(scroll.padding(Tokens.s3), verticalArrangement = Arrangement.spacedBy(Tokens.s2)) {
                        Text(stringResource(R.string.closing_title), style = MaterialTheme.typography.titleLarge)
                        Text(reason)
                        Text(stringResource(R.string.closing_help), style = MaterialTheme.typography.bodySmall, color = Tokens.textSecondary)
                        Text(
                            text, Modifier.weight(1f, fill = false).verticalScroll(details),
                            Tokens.textSecondary, style = MaterialTheme.typography.bodySmall,
                        )
                        val first = remember { FocusRequester() }
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) {
                            TvButton(onClose, Modifier.focusRequester(first)) { Text(stringResource(R.string.close)) }
                            TvOutlinedButton({
                                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("trvl", text))
                                copied = true
                            }) { Text(stringResource(if (copied) R.string.closing_copied else R.string.closing_copy)) }
                        }
                        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
                    }
                }
            }
        }
    }
}
