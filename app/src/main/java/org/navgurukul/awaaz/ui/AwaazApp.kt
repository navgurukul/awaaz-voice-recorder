package org.navgurukul.awaaz.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.MainActivity
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.record.RecState
import org.navgurukul.awaaz.record.RecorderService

@Composable
fun AwaazApp(activity: MainActivity) {
    val nav = rememberNavController()
    val ctx = LocalContext.current
    val rec by RecorderService.state.collectAsState()
    var micDenied by remember { mutableStateOf(false) }
    var afterGrant by remember { mutableStateOf<(() -> Unit)?>(null) }

    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true) afterGrant?.invoke() else micDenied = true
        afterGrant = null
    }

    /** Runs [then] once the microphone may be used (and notifications, on Android 13+, asked once). */
    fun withMic(then: () -> Unit) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) then()
        else {
            afterGrant = then
            perms.launch(buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }.toTypedArray())
        }
    }

    fun startRecording() = withMic {
        RecorderService.send(ctx, RecorderService.ACTION_START)
        nav.navigate("record") { launchSingleTop = true }
    }

    // A saved recording opens straight away; deep links from the notification and imports too.
    LaunchedEffect(rec.savedId) {
        rec.savedId?.let { id ->
            RecorderService.consumeSaved()
            nav.navigate("detail/$id") { popUpTo("home"); launchSingleTop = true }
        }
    }
    LaunchedEffect(rec.error) {
        rec.error?.let { if (rec.unsavedId == null) ctx.toast(it); RecorderService.consumeSaved() }
    }
    val pending by activity.pending
    LaunchedEffect(pending) {
        when (val p = pending) {
            null -> {}
            "recorder" -> if (rec.phase != RecState.Phase.IDLE) nav.navigate("record") { launchSingleTop = true }
            "record" -> if (rec.phase != RecState.Phase.IDLE) nav.navigate("record") { launchSingleTop = true } else startRecording()
            else -> nav.navigate("detail/$p") { popUpTo("home"); launchSingleTop = true }
        }
        activity.pending.value = null
    }

    // First open: the welcome pages. Not for anyone who already has recordings or came in to record or import.
    val start = remember {
        if (Settings.onboarded(ctx) || activity.pending.value != null || org.navgurukul.awaaz.data.Library.get(ctx).items.value.isNotEmpty()) "home"
        else "welcome"
    }
    fun leaveWelcome() {
        Settings.setOnboarded(ctx)
        nav.navigate("home") { popUpTo("welcome") { inclusive = true } }
    }

    NavHost(nav, startDestination = start) {
        composable("welcome") {
            WelcomeScreen(onStart = { leaveWelcome(); startRecording() }, onLook = ::leaveWelcome)
        }
        composable("home") {
            HomeScreen(
                recState = rec,
                importing = activity.importing.value,
                onRecord = ::startRecording,
                onOpenRecorder = { nav.navigate("record") { launchSingleTop = true } },
                onDictate = { withMic { nav.navigate("dictate") } },
                onOpen = { nav.navigate("detail/$it") },
                onSettings = { nav.navigate("settings") },
            )
        }
        composable("record") { e -> RecordScreen(rec, onBack = { nav.back(e) }) }
        composable("detail/{id}") { e ->
            DetailScreen(e.arguments?.getString("id").orEmpty(), onBack = { nav.back(e) },
                onLanguages = { nav.navigate("languages") }, onEdit = { nav.navigate("edit/$it") },
                onOpen = { nav.navigate("detail/$it") { popUpTo("home") } })
        }
        composable("edit/{id}") { e ->
            EditScreen(e.arguments?.getString("id").orEmpty(), onBack = { nav.back(e) },
                onSaved = { id -> nav.navigate("detail/$id") { popUpTo("home") } })
        }
        composable("dictate") { e -> DictateScreen(onBack = { nav.back(e) }, onSaved = { id ->
            nav.navigate("detail/$id") { popUpTo("home") } }, onLanguages = { nav.navigate("languages") }) }
        composable("languages") { e -> LanguagesScreen(onBack = { nav.back(e) }) }
        composable("settings") { e ->
            SettingsScreen(onBack = { nav.back(e) }, onFeedback = { nav.navigate("feedback") },
                onLanguages = { nav.navigate("languages") })
        }
        composable("feedback") { e -> FeedbackScreen(onBack = { nav.back(e) }) }
    }

    // A save failed (most often a full phone): the audio is kept; say so plainly and offer to try again.
    rec.unsavedId?.let { id ->
        AlertDialog(
            onDismissRequest = { RecorderService.dismissUnsaved() },
            title = { Text(stringResource(R.string.save_failed_title)) },
            text = { Text(stringResource(R.string.save_failed_body)) },
            confirmButton = { TextButton({ RecorderService.retrySave(ctx, id) }) { Text(stringResource(R.string.try_again)) } },
            dismissButton = { TextButton({ RecorderService.dismissUnsaved() }) { Text(stringResource(R.string.later)) } },
        )
    }

    if (micDenied) AlertDialog(
        onDismissRequest = { micDenied = false },
        title = { Text(stringResource(R.string.mic_needed_title)) },
        text = { Text(stringResource(R.string.mic_needed_body)) },
        confirmButton = { TextButton({ micDenied = false; ctx.openAppSettings() }) { Text(stringResource(R.string.open_settings)) } },
        dismissButton = { TextButton({ micDenied = false }) { Text(stringResource(R.string.not_now)) } },
    )
}

fun android.content.Context.openAppSettings() {
    startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        android.net.Uri.fromParts("package", packageName, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Leaves [entry]'s screen only while it is the one on top, so a second call (a double tap, or a screen that
 *  closes itself after its recording is deleted) can't also close the screen underneath it. Checks the back stack,
 *  not the lifecycle, so a screen can still close itself while the app is in the background. */
private fun androidx.navigation.NavController.back(entry: androidx.navigation.NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id) popBackStack()
}
