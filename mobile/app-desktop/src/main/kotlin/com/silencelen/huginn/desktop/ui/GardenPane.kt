package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.ui.common.DeskType
import com.silencelen.huginn.desktop.ui.common.EmptyBlock
import com.silencelen.huginn.desktop.ui.common.Space
import com.silencelen.huginn.desktop.ui.common.Tip
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenPage
import com.silencelen.huginn.ui.buddy.buddyVerbs
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The buddy's garden, as wide as the window has room for ([GardenPage]), under a header that says which house
 * somebody has gone into and leads out of it again.
 */
@Composable
fun GardenPane(store: AppStore, keeper: BuddyKeeper = store.buddy, garden: GardenKeeper = store.garden) {
    val visit = store.gardenVisit
    val state by keeper.state.collectAsState()
    val seen by garden.state.collectAsState()
    val still by store.still.collectAsState()
    val attended by store.presence.present.collectAsState()
    // There is no page before the first answer, and that is of now.
    val before = remember { garden.state.value.reads }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.view) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(30_000)
        }
    }
    // A tune ends when nobody can see the garden any more, as it does when they leave it.
    LaunchedEffect(visit) { store.gardenOnScreen.collect { if (!it) visit.quiet() } }
    Column(Modifier.fillMaxSize()) {
        val house = visit.house
        // As high with the way back as without it: the garden under it does not move when somebody goes in.
        Row(Modifier.fillMaxWidth().heightIn(min = HEADER).padding(start = if (house == null) Space.wide else Space.tight, end = Space.tight), verticalAlignment = Alignment.CenterVertically) {
            if (house != null) Tip("Back to the garden") {
                IconButton(visit::leave, Modifier.size(28.dp).testTag("$GARDEN_TAG.out")) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to the garden", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                house?.let(GardenWords::house) ?: GardenWords.TITLE, style = DeskType.paneTitle, maxLines = 1,
                modifier = Modifier.padding(start = if (house == null) 0.dp else Space.tight).testTag("$GARDEN_TAG.title"),
            )
        }
        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val view = state.view
            when {
                seen.missing -> EmptyBlock("No garden yet", "This server has a buddy and no garden. A newer huginn server has one.")
                view == null || seen.land == null -> if (seen.away) EmptyBlock("Garden", "This server did not answer.")
                else -> {
                    val verbs = buddyVerbs(keeper, view, store::buddyDoes, play = { kind: GardenGame.Kind -> visit.play(kind) }.takeIf { !still })
                    val here = buddyHere(store)
                    GardenPage(
                        buddy = keeper.state, keeper = garden, visit = visit, playing = store.buddyMoves, still = still, verbs = verbs,
                        onPet = { store.buddyDoes { keeper.pet() } }, onActed = keeper::acted, onNotNow = here.hide,
                        now = { System.nanoTime() / 1_000_000 }, nowMs = nowMs, minutesLeftToday = minutesLeftToday(), talks = here.talks,
                        here = listOf(HouseMenuItem("This computer", header = true) {}) + here.rows.map { (words, press) -> HouseMenuItem(words, onClick = press) },
                        atDesk = true, sounds = store.gardenSounds, before = before, attended = attended,
                        // Whether the server has heard of it is nothing they have to know.
                        onPlayed = { how -> store.scope.launch { keeper.played(how) } },
                    )
                }
            }
        }
    }
}

/** With a row of its own for the way back, and as high as the other panes' headers. */
private val HEADER = 36.dp
