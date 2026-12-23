package com.trvl.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import com.trvl.app.BuildConfig
import com.trvl.app.R
import com.trvl.app.data.AppRelease
import com.trvl.app.data.AppUpdates
import com.trvl.app.data.UpdateDeclined
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A new version: what it brings, and Update. It stays open until Android takes over; closing it cancels the download. */
@Composable
fun UpdateDialog(updates: AppUpdates, release: AppRelease) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    val notes = rememberScrollState()
    var error by remember { mutableStateOf<String?>(null) }
    val close = {
        job?.cancel()
        updates.decline(release)
    }
    fun update() {
        error = null
        progress = 0f
        job = scope.launch {
            try {
                updates.install(release) { progress = it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: UpdateDeclined) {
                // Back to the two buttons.
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
            job = null
        }
    }
    WindowDialog(close) {
        // The buttons are one row, so up and down are free to move the text.
        Column(Modifier.keysScroll(notes), verticalArrangement = Arrangement.spacedBy(Tokens.s2)) {
            Text(stringResource(R.string.update_title, release.version), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.update_installed, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall, color = Tokens.textSecondary)
            Text(
                release.notes, Modifier.weight(1f, fill = false).verticalScroll(notes),
                Tokens.textSecondary, style = MaterialTheme.typography.bodySmall,
            )
            error?.let { Text(stringResource(R.string.update_failed, it), color = Tokens.danger) }
            if (job != null) {
                Text(stringResource(if (progress < 1f) R.string.update_downloading else R.string.update_installing))
                LinearProgressIndicator({ progress }, Modifier.fillMaxWidth(), color = Tokens.accentFill, trackColor = Tokens.surfaceHigh)
            }
            val first = remember(job != null) { FocusRequester() }
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.s1)) {
                if (job == null) {
                    TvButton(::update, Modifier.focusRequester(first)) { Text(stringResource(R.string.update_now)) }
                    TvOutlinedButton(close) { Text(stringResource(R.string.update_later)) }
                } else {
                    TvOutlinedButton({ job?.cancel(); job = null }, Modifier.focusRequester(first)) { Text(stringResource(R.string.cancel)) }
                }
            }
            LaunchedEffect(job != null) { runCatching { first.requestFocus() } }
        }
    }
}
