package org.navgurukul.awaaz.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Subject
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.navgurukul.awaaz.R

/**
 * First open only: three short pages on the studio lights (record, text, private), then "Start recording" or
 * "Look around first". Skippable from the first page. Not shown to anyone who already has recordings.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun WelcomeScreen(onStart: () -> Unit, onLook: () -> Unit, startPage: Int = 0, animate: Boolean = true) {
    val pages = listOf(
        Triple(Icons.Outlined.Mic, R.string.w1_t, R.string.w1_b),
        Triple(Icons.Outlined.Subject, R.string.w2_t, R.string.w2_b),
        Triple(Icons.Outlined.Lock, R.string.w3_t, R.string.w3_b),
    )
    val pager = rememberPagerState(initialPage = startPage) { pages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex
    Box(Modifier.fillMaxSize().aurora()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.End) {
                if (!last) TextButton(onLook) { Text(stringResource(R.string.welcome_skip), color = Color.White) }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { i ->
                val (icon, t, b) = pages[i]
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    WelcomeArt(icon, animate)
                    Spacer(Modifier.height(32.dp))
                    Text(stringResource(t), style = MaterialTheme.typography.headlineMedium, color = Color.White, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(b), style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.88f),
                        textAlign = TextAlign.Center)
                }
            }
            val pageLabel = stringResource(R.string.welcome_page, pager.currentPage + 1, pages.size)
            Row(Modifier.fillMaxWidth().padding(vertical = 20.dp).semantics { contentDescription = pageLabel },
                horizontalArrangement = Arrangement.Center) {
                pages.indices.forEach { i ->
                    val on = i == pager.currentPage
                    val w by animateDpAsState(if (on) 24.dp else 8.dp, label = "dot")
                    val c by animateColorAsState(if (on) Color.White else Color.White.copy(alpha = 0.4f), label = "dotc")
                    Box(Modifier.padding(horizontal = 4.dp).height(8.dp).width(w).clip(CircleShape).background(c))
                }
            }
            val button = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Studio.Night)
            if (last) {
                Button(onStart, Modifier.fillMaxWidth().heightIn(min = 56.dp), colors = button) {
                    Icon(Icons.Outlined.Mic, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.welcome_start))
                }
                TextButton(onLook, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.welcome_look), color = Color.White) }
            } else {
                Button({ scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }, Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    colors = button) { Text(stringResource(R.string.welcome_next)) }
                Spacer(Modifier.height(48.dp))
            }
        }
    }
}

/** The page's icon in a lit ring, with sound flowing through it. */
@Composable
private fun WelcomeArt(icon: ImageVector, animate: Boolean) {
    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
        SoundRibbons(0.55f, Modifier.matchParentSize(), animate, turns = 2)
        SpectrumRing(Modifier.size(136.dp), animate)
        Box(Modifier.size(116.dp).clip(CircleShape).background(Studio.Night), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(52.dp))
        }
    }
}
