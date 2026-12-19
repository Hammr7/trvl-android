package com.trvl.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.trvl.app.R
import com.trvl.app.remote.RemoteConfigServer
import com.trvl.app.remote.qrBitmap

/**
 * "Configure from phone": a QR code with the page address and a fresh session key (docs/remote-config.md). The
 * server opens with this dialog and closes with it, same lifecycle as Replayer's.
 */
@Composable
fun RemoteConfigDialog(onDismiss: () -> Unit) {
    var server by remember { mutableStateOf<RemoteConfigServer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.trvl.app.TrvlApp
    DisposableEffect(Unit) {
        val s = try {
            RemoteConfigServer.start(app, secure = true)
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
            null
        }
        server = s
        onDispose { s?.stop() }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 480.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)).padding(Tokens.s3),
            verticalArrangement = Arrangement.spacedBy(Tokens.s1),
        ) {
            Text(stringResource(R.string.remote_title), style = MaterialTheme.typography.titleLarge)
            when {
                error != null -> Text(stringResource(R.string.remote_error, error ?: ""), color = MaterialTheme.colorScheme.error)
                server == null -> Row(Modifier.padding(Tokens.s3), Arrangement.Center) { CircularProgressIndicator() }
                server!!.urls.isEmpty() -> Text(stringResource(R.string.remote_no_network), color = MaterialTheme.colorScheme.error)
                else -> {
                    val url = server!!.urls.first()
                    val bitmap = remember(url) { qrBitmap(url, 320) }
                    Image(bitmap.asImageBitmap(), null, Modifier.size(240.dp))
                    Text(stringResource(R.string.remote_scan), color = Tokens.textSecondary)
                    Text(url.substringBefore('#'), style = MaterialTheme.typography.bodyMedium)
                }
            }
            TvOutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.close)) }
        }
    }
}
