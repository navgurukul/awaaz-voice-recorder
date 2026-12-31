package org.navgurukul.awaaz.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.transcribe.Models
import org.navgurukul.awaaz.transcribe.SpeechModel

/** Download or remove the speech models. Shows sizes up front; nothing downloads without a tap. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagesScreen(onBack: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.speech_languages)) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
        )
    }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.languages_intro), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            HindiLettersSwitch(Settings.speechLang(LocalContext.current))
            SpeechModel.entries.forEach { ModelCard(it) }
            Text(stringResource(R.string.model_credit), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ModelCard(m: SpeechModel) {
    val ctx = LocalContext.current
    val infos by remember(m) { WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(Models.workName(m)) }.collectAsState(emptyList())
    val w = infos.firstOrNull()
    var tick by remember { mutableIntStateOf(0) }
    val installed = remember(w?.state, tick) { Models.installed(ctx, m) }
    val running = w != null && !w.state.isFinished
    var confirm by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(if (m.isSpeech) m.languageNames else stringResource(R.string.speaker_labels), style = MaterialTheme.typography.titleMedium)
            if (!m.isSpeech) Text(stringResource(R.string.speakers_desc),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            when {
                installed -> Row {
                    Text(stringResource(R.string.on_phone, m.sizeMb), Modifier.weight(1f).align(androidx.compose.ui.Alignment.CenterVertically))
                    TextButton({ confirm = true }) { Text(stringResource(R.string.remove)) }
                }
                running -> {
                    val p = w!!.progress.getFloat("p", 0f)
                    Text(stringResource(if (w.state == WorkInfo.State.ENQUEUED) R.string.waiting_network else R.string.downloading_pct, (p * 100).toInt()))
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth())
                    TextButton({ Models.cancel(ctx, m) }) { Text(stringResource(R.string.cancel)) }
                }
                else -> {
                    if (w?.state == WorkInfo.State.FAILED) Text(stringResource(R.string.download_failed), color = MaterialTheme.colorScheme.error)
                    Button({ Models.download(ctx, m) }) { Text(stringResource(R.string.download_mb, m.sizeMb)) }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        text = { Text(stringResource(R.string.remove_model_body, if (m.isSpeech) m.languageNames else stringResource(R.string.speaker_labels))) },
        confirmButton = { TextButton({ confirm = false; Models.delete(ctx, m); tick++ }) { Text(stringResource(R.string.remove)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
