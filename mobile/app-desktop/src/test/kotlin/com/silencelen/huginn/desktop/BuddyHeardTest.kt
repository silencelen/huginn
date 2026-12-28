package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.SmallSound
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.buddy.GardenSounds
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** When something of the buddy is heard in this app's window: what goes on by itself is only for somebody who is there. */
class BuddyHeardTest {
    @Test
    fun `an egg that hatches is heard only where somebody is at the computer`() {
        val dir = Files.createTempDirectory("huginn-heard").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val heard = CopyOnWriteArrayList<Float>()
        fun until(what: String, done: () -> Boolean) { val end = System.nanoTime() + 10_000_000_000; while (!done()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(5) } }
        try {
            val presence = Presence()
            val store = AppStore(DesktopSettings(File(dir, "settings.json")), presence, scope)
            val sounds = GardenSounds(object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }, object : TunePlayer {
                override fun play(samples: ShortArray): TuneRun? = null
                override fun play(sound: SmallSound, loud: Float): TuneRun? { heard += loud; return null }
            }) { _, _ -> SmallSound(ShortArray(100)) }
            AppStore::class.java.getDeclaredField("gardenSounds").apply { isAccessible = true }.set(store, sounds)
            val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { respond("""{"error":"no"}""", HttpStatusCode.ServiceUnavailable) })
            val keeper = BuddyKeeper(client, "desktop", now = System::currentTimeMillis)
            @Suppress("UNCHECKED_CAST")
            val state = BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(keeper) as MutableStateFlow<BuddyState>
            val sheet = BuddySheet(key = "a", size = 1, frames = listOf(listOf(".")), clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0))))
            state.value = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Pilo", mood = BuddyMood(pose = "idle"))), sheet = sheet)
            fun hatches(n: Long) { state.value = state.value.copy(act = BuddyAct(n, BuddyClips.HATCHING, sheet)) }
            // The window is on the screen, behind another one, and has not had the keyboard at any time.
            store.openView(View.SESSIONS)
            store.noteFrameWidth(1400f)
            presence.setVisible(true)
            presence.setFocused(false)
            scope.launch { store.followBuddy(keeper, GardenKeeper(client, keeper.state)) }
            until("it to be on the screen") { store.buddyOnScreen.value }
            Thread.sleep(300)
            hatches(1)
            Thread.sleep(500)
            assertEquals(emptyList(), heard.toList())
            // Somebody comes: that one has hatched, and the next one is heard.
            presence.setFocused(true)
            Thread.sleep(300)
            assertEquals(emptyList(), heard.toList())
            hatches(2)
            until("the next one") { heard.size == 1 }
            assertTrue(heard[0] < 0.6f, "outside the garden it is softer: ${heard[0]}")
        } finally { scope.cancel(); dir.deleteRecursively() }
    }
}
