package com.silencelen.huginn.desktop.desk

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.DeskAsk
import com.silencelen.huginn.ui.buddy.BuddyQuestion
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What the buddy on the desktop asks of this app. */
internal class StoreHost(private val store: AppStore) : DeskHost {
    override val state: StateFlow<BuddyState> get() = store.buddy.state
    override suspend fun refresh() {
        // By the time somebody asks what can be done with it they are here.
        store.scope.launch { store.garden.fetchBubbles() }
        store.buddy.refresh()
    }
    override val pictures: StateFlow<BubblePictures?> get() = store.garden.bubbles
    override suspend fun motion() = store.readMotion().join()
    override fun pet() { store.scope.launch { store.buddy.pet() } }
    override fun acted(id: Long) = store.buddy.acted(id)
    override fun longest(waiting: Set<String>): String? =
        store.sessions.value.filter { it.name in waiting }.minByOrNull { it.stateSince ?: Long.MAX_VALUE }?.name ?: waiting.firstOrNull()
    override fun letOut(may: Boolean) { store.scope.launch { store.settings.setBuddyDesk(may) } }
    // Never over a tune somebody listens to.
    override fun calls() { if (store.settings.buddySounds.value && store.gardenVisit.tunes?.on == null) store.gardenSounds.calls() }
}

/**
 * The buddy on this computer's desktop. Not while the screen is shared: somebody else is watching it then. And not
 * while its garden is on the screen, where it is to be seen.
 */
internal fun deskBuddyOf(store: AppStore, clock: BuddyClock) = DeskBuddy(
    store.scope, StoreHost(store), store.buddyWalk, clock, DeskAble.here,
    may = combine(store.settings.buddyDesk, store.settings.buddyShown, store.shares.captures, store.gardenOnScreen) { may, shown, shared, garden ->
        may == true && shown && shared.isEmpty() && !garden
    },
    elsewhere = store.presence.inFront.map { !it }, still = store.still, wanted = store.settings.buddyTells, stands = store.coreDevice.tells,
    seen = { store.buddyAtHome.value },
)

/** What it asks about this computer's desktop ([DeskAsk]). Once it has begun that stands there until it is answered. */
@Composable
internal fun deskQuestion(store: AppStore, state: BuddyState, nowMs: Long): BuddyQuestion? {
    val answer by store.settings.buddyDesk.collectAsState()
    val here by store.presence.inFront.collectAsState()
    val begins = DeskAsk.begins(state, answer, store.deskBuddy.able == DeskAble.YES, here, nowMs)
    var asks by remember { mutableStateOf(false) }
    LaunchedEffect(begins) { if (begins) asks = true }
    return if (asks && answer == null) BuddyQuestion(DeskAsk.WORDS) { may -> store.scope.launch { store.settings.setBuddyDesk(may) } } else null
}
