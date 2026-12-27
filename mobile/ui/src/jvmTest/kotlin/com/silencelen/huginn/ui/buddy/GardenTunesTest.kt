package com.silencelen.huginn.ui.buddy

import com.silencelen.huginn.data.GardenWork
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** One tune at a time, whatever somebody presses and how quickly. In real time: what plays it has threads of its own. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenTunesTest {
    private class Player : TunePlayer {
        @Volatile var begun = 0
        @Volatile var stopped = 0
        @Volatile var heard: Int? = 0
        @Volatile var mute = false
        override fun play(samples: ShortArray): TuneRun? {
            if (mute) return null
            begun++
            return object : TuneRun {
                private var over = false
                override fun heard(): Int? = if (over) null else this@Player.heard
                override fun stop() { if (!over) stopped++; over = true }
            }
        }
    }

    /** One turn after the other, as on the thread of a window. */
    private val window = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(window + SupervisorJob())
    private val player = Player()
    private val tunes = GardenTunes(player)
    private fun tune(id: String) = GardenWork(id = id, kind = "tune", notes = List(40) { listOf(JsonPrimitive("C4"), JsonPrimitive(2)) })

    private fun <T> there(what: () -> T): T = runBlocking(window) { what() }
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!there(done)) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(3) }
    }

    @AfterTest
    fun close() = scope.cancel()

    @Test
    fun `stopped, and wanted once more at once, it is on`() {
        there { tunes.play(tune("7"), scope) }
        there { tunes.stop(); assertNull(tunes.on); tunes.play(tune("7"), scope) }
        until("the second") { tunes.beat == 0 }
        until("the end of the first") { player.begun - player.stopped == 1 }
        assertEquals("7", there { tunes.on }, "what was stopped takes nothing from what is on")
        there { tunes.stop() }
        until("quiet") { player.begun == player.stopped }
        assertNull(there { tunes.on })
        assertEquals(-1, there { tunes.beat })
    }

    @Test
    fun `that nothing can be heard is not said any more once they have gone on, or try again`() {
        player.mute = true
        fun silent() { there { tunes.play(tune("7"), scope) }; until("the word on it") { tunes.silent == "7" } }
        silent()
        there { tunes.stop() }
        assertNull(there { tunes.silent })
        silent()
        player.mute = false
        there { tunes.play(tune("7"), scope); assertNull(tunes.silent) }
        until("it to begin") { tunes.beat == 0 }
        assertNull(there { tunes.silent })
    }

    @Test
    fun `at its end it is quiet`() {
        there { tunes.play(tune("7"), scope) }
        until("it to begin") { tunes.beat == 0 }
        player.heard = null
        until("its end") { tunes.on == null }
        assertEquals(1, player.stopped)
        assertNull(there { tunes.silent })
    }
}
