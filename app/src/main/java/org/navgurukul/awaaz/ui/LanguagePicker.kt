package org.navgurukul.awaaz.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.transcribe.Languages
import org.navgurukul.awaaz.transcribe.Models
import org.navgurukul.awaaz.transcribe.SpeechModel
import java.util.Locale

/** "Detect language", the likely languages, and all of them one tap away. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LanguagePicker(choice: String, onChoice: (String) -> Unit, enabled: Boolean = true) {
    val ctx = LocalContext.current
    var all by remember { mutableStateOf(false) }
    val short = remember(choice) { (listOf(choice, Languages.likely(ctx), "hi", "en").filter { it != Languages.AUTO }).distinct().take(3) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(choice == Languages.AUTO, { onChoice(Languages.AUTO) }, { Text(stringResource(R.string.lang_auto)) }, enabled = enabled,
            leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp)) })
        short.forEach { l -> FilterChip(choice == l, { onChoice(l) }, { Text(Languages.name(l)) }, enabled = enabled) }
        AssistChip({ all = true }, { Text(stringResource(R.string.lang_more)) }, enabled = enabled,
            trailingIcon = { Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp)) })
    }
    if (all) LanguageDialog(choice, onChoice = { all = false; onChoice(it) }) { all = false }
}

@Composable
fun LanguageDialog(choice: String, onChoice: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val ui = ctx.resources.configuration.locales[0]
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.spoken_language)) },
        text = {
            LazyColumn {
                item { Option(stringResource(R.string.lang_auto), stringResource(R.string.lang_auto_desc), choice == Languages.AUTO) { onChoice(Languages.AUTO) } }
                items(Languages.all) { l ->
                    val m = SpeechModel.of(l.code)
                    val here = remember(m) { Models.installed(ctx, m) }
                    Option(l.name, Locale(l.code).getDisplayLanguage(ui) + " · " +
                        if (here) stringResource(R.string.pack_ready) else stringResource(R.string.mb, m.sizeMb), choice == l.code) { onChoice(l.code) }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Option(title: String, desc: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(on, onClick = null)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** For Hindi and Marathi: write "मीटिंग" instead of "meeting". */
@Composable
fun HindiLettersSwitch(lang: String) {
    if (lang != Languages.AUTO && !Languages.hasHindiLetters(lang)) return
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(Settings.hindiLetters(ctx)) }
    fun set(v: Boolean) { on = v; Settings.setHindiLetters(ctx, v) }
    Row(Modifier.fillMaxWidth().clickable { set(!on) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.hindi_letters), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.hindi_letters_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, ::set)
    }
}
