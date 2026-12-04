package net.broodjeaap.roost.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import java.io.IOException
import kotlinx.coroutines.launch
import net.broodjeaap.roost.data.Update

/** Offers [update]; leaving the dialog during the download cancels it. */
@Composable
fun UpdateDialog(update: Update, install: suspend () -> Unit, dismiss: () -> Unit) {
    var installing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Update available") },
        text = {
            val message = when {
                installing -> "Downloading…"
                error != null -> "Download failed: $error"
                else -> "A newer build of Roost is available (${update.commit.take(7)}).\n\n${update.notes}"
            }
            Text(message, Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            TextButton(enabled = !installing, onClick = {
                installing = true
                error = null
                scope.launch {
                    try {
                        install()
                        // Android takes over with its own confirmation.
                        dismiss()
                    } catch (e: IOException) {
                        error = e.message ?: e.toString()
                    } finally {
                        installing = false
                    }
                }
            }) { Text(if (error != null) "Retry" else "Install") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(if (installing) "Cancel" else "Later") } },
    )
}
