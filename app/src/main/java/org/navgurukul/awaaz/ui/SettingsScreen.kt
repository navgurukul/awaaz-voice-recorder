package org.navgurukul.awaaz.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.navgurukul.awaaz.Analytics
import org.navgurukul.awaaz.BuildConfig
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.transcribe.Languages

object Links {
    const val PLAY = "https://play.google.com/store/apps/details?id=org.navgurukul.awaaz"
    /** Play link put on everything the app shares. Plain, untagged, so people can read it. */
    const val SHARE_URL = PLAY
    /** All of NavGurukul's free apps on Google Play. */
    const val MORE_APPS = "https://play.google.com/store/apps/dev?id=7281346806084799049"
    const val PRIVACY = "https://navgurukul.github.io/awaaz-site/privacy.html"
    const val WEBSITE = "https://navgurukul.github.io/awaaz-site/"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onFeedback: () -> Unit, onLanguages: () -> Unit) {
    val ctx = LocalContext.current
    var quality by remember { mutableIntStateOf(Settings.quality(ctx)) }
    var natural by remember { mutableStateOf(Settings.naturalMic(ctx)) }
    var auto by remember { mutableStateOf(Settings.autoTranscribe(ctx)) }
    var autoClean by remember { mutableStateOf(Settings.autoClean(ctx)) }
    var lang by remember { mutableStateOf(Settings.speechLang(ctx)) }
    var pickLang by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf(Analytics.isOn(ctx)) }
    if (pickLang) LanguageDialog(lang, onChoice = { lang = it; Settings.setSpeechLang(ctx, it); pickLang = false }) { pickLang = false }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.settings)) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
        )
    }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState())) {
            Section(R.string.sec_recording)
            Row2(Icons.Outlined.HighQuality, stringResource(R.string.quality),
                stringResource(listOf(R.string.quality_0, R.string.quality_1, R.string.quality_2)[quality.coerceIn(0, 2)])) {
                quality = (quality + 1) % 3; Settings.setQuality(ctx, quality)
            }
            Toggle(Icons.Outlined.Mic, R.string.natural_mic, R.string.natural_mic_desc, natural) { natural = it; Settings.setNaturalMic(ctx, it) }
            Toggle(Icons.Outlined.Subject, R.string.auto_text, R.string.auto_text_desc, auto) { auto = it; Settings.setAutoTranscribe(ctx, it) }
            Toggle(Icons.Outlined.AutoFixHigh, R.string.auto_clean, R.string.auto_clean_desc, autoClean) { autoClean = it; Settings.setAutoClean(ctx, it) }
            Row2(Icons.Outlined.Translate, stringResource(R.string.speech_language),
                if (lang == Languages.AUTO) stringResource(R.string.lang_auto) else Languages.name(lang)) { pickLang = true }
            Row2(Icons.Outlined.Download, stringResource(R.string.speech_languages), stringResource(R.string.speech_languages_desc), onLanguages)

            Section(R.string.sec_help)
            Row2(Icons.Outlined.MailOutline, stringResource(R.string.send_feedback), stringResource(R.string.send_feedback_desc), onFeedback)
            Row2(Icons.Outlined.StarOutline, stringResource(R.string.rate), null) {
                ctx.openPlayPage()
            }
            Row2(Icons.Outlined.Share, stringResource(R.string.share_app), null) {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, ctx.getString(R.string.invite, Links.SHARE_URL)), ctx.getString(R.string.share_app)))
            }
            Row2(Icons.Outlined.Apps, stringResource(R.string.more_apps), stringResource(R.string.more_apps_desc)) { ctx.openUrl(Links.MORE_APPS) }

            Section(R.string.sec_about)
            Toggle(Icons.Outlined.Insights, R.string.share_usage, R.string.share_usage_desc, usage) { usage = it; Analytics.setOn(ctx, it) }
            Row2(Icons.Outlined.Lock, stringResource(R.string.privacy), stringResource(R.string.privacy_desc)) { ctx.openUrl(Links.PRIVACY) }
            Row2(Icons.Outlined.Info, stringResource(R.string.about), stringResource(R.string.about_desc, BuildConfig.VERSION_NAME), null)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Section(title: Int) = Text(stringResource(title), Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Row2(icon: ImageVector, title: String, desc: String?, onClick: (() -> Unit)?) = ListItem(
    modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    leadingContent = { Icon(icon, null) },
    headlineContent = { Text(title) },
    supportingContent = desc?.let { { Text(it) } },
)

@Composable
private fun Toggle(icon: ImageVector, title: Int, desc: Int, on: Boolean, set: (Boolean) -> Unit) = ListItem(
    modifier = Modifier.clickable { set(!on) },
    leadingContent = { Icon(icon, null) },
    headlineContent = { Text(stringResource(title)) },
    supportingContent = { Text(stringResource(desc)) },
    trailingContent = { Switch(on, set) },
)
