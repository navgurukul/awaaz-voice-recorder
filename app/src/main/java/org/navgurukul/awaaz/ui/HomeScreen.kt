package org.navgurukul.awaaz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.navgurukul.awaaz.R
import org.navgurukul.awaaz.Settings
import org.navgurukul.awaaz.data.Day
import org.navgurukul.awaaz.data.Days
import org.navgurukul.awaaz.data.Kind
import org.navgurukul.awaaz.data.Library
import org.navgurukul.awaaz.data.Recording
import org.navgurukul.awaaz.data.TranscriptState
import org.navgurukul.awaaz.data.search
import org.navgurukul.awaaz.data.snippet
import org.navgurukul.awaaz.record.RecState
import org.navgurukul.awaaz.record.RecorderService

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    recState: RecState,
    importing: Boolean,
    onRecord: () -> Unit,
    onOpenRecorder: () -> Unit,
    onDictate: () -> Unit,
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
    /** Screen tests pass a fixed time and switch the breathing record button off, so pictures match every run. */
    now: Long = System.currentTimeMillis(),
    animate: Boolean = true,
) {
    val ctx = LocalContext.current
    val all by Library.get(ctx).items.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) } // 0 all, 1 with text, 2 flagged
    val shown = remember(all, query, filter) {
        all.search(query).filter { when (filter) { 1 -> it.hasText; 2 -> it.marks.isNotEmpty() || it.highlights.isNotEmpty(); else -> true } }
    }
    val groups = remember(shown, now / 60_000) { Days.group(shown, now) }
    val busy = recState.phase != RecState.Phase.IDLE
    var rate by remember { mutableStateOf(Settings.rateAsk(ctx)) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButtonPosition = FabPosition.Center,
        floatingActionButton = {
            Surface(shape = CircleShape, tonalElevation = 6.dp, shadowElevation = 10.dp, color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)), modifier = Modifier.navigationBarsPadding()) {
                Row(Modifier.padding(start = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onDictate, enabled = !busy, modifier = Modifier.heightIn(min = 56.dp).padding(start = 4.dp)) {
                        Icon(Icons.Outlined.KeyboardVoice, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.dictate))
                    }
                    RecordButton(busy, onClick = if (busy) onOpenRecorder else onRecord, size = 64.dp, animate = animate && !busy)
                }
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(bottom = 150.dp),
        ) {
            item(key = "hero") { Hero(all, now, onSettings, animate) }
            if (busy) item(key = "banner") { RecordingBanner(recState, onOpenRecorder) }
            if (importing) item(key = "importing") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
            if (all.isEmpty()) {
                item(key = "empty") { EmptyHome() }
            } else {
                item(key = "search") {
                    TextField(
                        value = query, onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
                        placeholder = { Text(stringResource(R.string.search_hint)) },
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Outlined.Close, stringResource(R.string.clear)) } },
                        singleLine = true, shape = CircleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                }
                item(key = "filters") {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(R.string.filter_all, R.string.filter_text, R.string.filter_flagged).forEachIndexed { i, l ->
                            FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text(stringResource(l)) },
                                leadingIcon = if (filter == i) { { Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)) } } else null)
                        }
                    }
                }
                if (rate.shouldAsk && !busy) item(key = "rate") {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        RateCard(
                            onRate = { rate = Settings.updateRateAsk(ctx) { it.rate() }; ctx.openPlayPage() },
                            onLater = { rate = Settings.updateRateAsk(ctx) { it.later() } },
                        )
                    }
                }
                if (shown.isEmpty()) item(key = "none") {
                    Text(stringResource(R.string.no_results), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                groups.forEach { (day, list) ->
                    item(key = "day-${day.name}") {
                        Text(stringResource(day.label()), Modifier.animateItem().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
                            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    items(list, key = { it.id }) { r ->
                        Box(Modifier.animateItem().padding(horizontal = 16.dp, vertical = 5.dp)) { RecordingCard(r, query) { onOpen(r.id) } }
                    }
                }
            }
        }
    }
}

private fun Day.label() = when (this) {
    Day.TODAY -> R.string.day_today
    Day.YESTERDAY -> R.string.day_yesterday
    Day.THIS_WEEK -> R.string.day_week
    Day.EARLIER -> R.string.day_earlier
}

/** The top of the home screen: greeting, the app's name and what's in the library, on the studio gradient. */
@Composable
private fun Hero(all: List<Recording>, now: Long, onSettings: () -> Unit, animate: Boolean) {
    val hour = remember(now / 3_600_000) { java.util.Calendar.getInstance().apply { timeInMillis = now }.get(java.util.Calendar.HOUR_OF_DAY) }
    val greet = when (hour) { in 4..11 -> R.string.greet_morning; in 12..16 -> R.string.greet_afternoon; else -> R.string.greet_evening }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp)).aurora()) {
        SoundRibbons(0.42f, Modifier.fillMaxWidth().height(96.dp).align(Alignment.Center).offset(y = 22.dp), animate, turns = 2)
        Box(Modifier.statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 22.dp)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(greet), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.85f))
                IconButton(onSettings) { Icon(Icons.Outlined.Settings, stringResource(R.string.settings), tint = Color.White) }
            }
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold), color = Color.White)
            Spacer(Modifier.height(64.dp))
            if (all.isEmpty()) {
                Text(stringResource(R.string.hero_tagline), Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.9f))
            } else Row(Modifier.padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat(all.size.toString(), stringResource(R.string.stat_recordings), Modifier.weight(1f))
                Stat(formatDuration(all.sumOf { it.durationMs }), stringResource(R.string.stat_time), Modifier.weight(1f))
                Stat(all.count { it.hasText }.toString(), stringResource(R.string.stat_text), Modifier.weight(1f))
            }
        }
        }
    }
}

/** A number to read, not to press: plain text with no box around it. */
@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), color = Color.White, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecordingBanner(st: RecState, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(RecordRed))
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(if (st.phase == RecState.Phase.PAUSED) R.string.notif_paused else R.string.notif_recording) +
                    " · " + RecorderService.formatElapsed(st.elapsedMs),
                color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.titleSmall,
            )
        }
    }
}

/** First screen with no recordings yet: what Awaaz does, in three lines, and the promises. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyHome() {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        StudioArt(Icons.Outlined.Mic, size = 150.dp)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.headlineSmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.empty_body), style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        listOf(
            Triple(Icons.Outlined.GraphicEq, R.string.feat_record_t, R.string.feat_record_b),
            Triple(Icons.Outlined.Subject, R.string.feat_text_t, R.string.feat_text_b),
            Triple(Icons.Outlined.AutoFixHigh, R.string.feat_clean_t, R.string.feat_clean_b),
        ).forEach { (icon, t, b) ->
            Surface(color = Color.Transparent,
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                        Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(stringResource(t), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(b), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(R.string.promise_no_ads, R.string.promise_offline, R.string.promise_private).forEach {
                Badge(Icons.Outlined.CheckCircle, stringResource(it))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordingCard(r: Recording, query: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = Color.Transparent,
        modifier = Modifier.fillMaxWidth().glass(MaterialTheme.shapes.large)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(48.dp).clip(MaterialTheme.shapes.medium).background(tileBrush(r)), contentAlignment = Alignment.Center) {
                Icon(
                    when { r.kind == Kind.NOTE -> Icons.Outlined.Notes; r.imported -> Icons.Outlined.AudioFile; else -> Icons.Outlined.GraphicEq },
                    null, tint = Color.White,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (r.durationMs > 0) Text(formatDuration(r.durationMs), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(formatDate(r.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val line = if (query.isNotBlank() && r.hasText) r.snippet(query) else r.text.lineSequence().firstOrNull().orEmpty()
                if (line.isNotBlank()) Text(line, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val badges = buildList {
                    when (r.transcript) {
                        TranscriptState.QUEUED, TranscriptState.RUNNING -> add(Icons.Outlined.HourglassTop to R.string.status_transcribing)
                        TranscriptState.FAILED -> add(Icons.Outlined.ErrorOutline to R.string.status_failed)
                        TranscriptState.DONE -> if (r.kind == Kind.AUDIO && r.hasText) add(Icons.Outlined.Subject to R.string.badge_text)
                        else -> {}
                    }
                    if (r.cleanFile != null) add(Icons.Outlined.AutoFixHigh to R.string.clean_sound)
                }
                if (badges.isNotEmpty() || r.marks.isNotEmpty()) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    badges.forEach { (icon, label) -> Badge(icon, stringResource(label)) }
                    if (r.marks.isNotEmpty()) Badge(Icons.Outlined.Flag, stringResource(R.string.flags_n, r.marks.size))
                }
            }
        }
    }
}

/** Recordings in the studio colours; notes and imported files in their own colours, so the kinds tell apart. */
private fun tileBrush(r: Recording) = when {
    r.kind == Kind.NOTE -> androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF00695C), Color(0xFF00897B)))
    r.imported -> androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF8E3FB0), Color(0xFFB45FD6)))
    else -> Studio.action
}

@Composable
private fun Badge(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), tint = Studio.Glow)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Studio.Glow)
    }
}

/** The quiet "Rate on Play" card ([org.navgurukul.awaaz.data.RateAsk] decides when). Never a pop-up. */
@Composable
private fun RateCard(onRate: () -> Unit, onLater: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.rate_title), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.rate_body), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onLater) { Text(stringResource(R.string.rate_later)) }
                Button(onRate) { Icon(Icons.Outlined.StarOutline, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.rate_now)) }
            }
        }
    }
}
