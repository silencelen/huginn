package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyEgg
import com.silencelen.huginn.data.SentFile
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.SentFileHost
import com.silencelen.huginn.ui.SmallSound
import com.silencelen.huginn.ui.SoundTurn
import com.silencelen.huginn.ui.SoundLevels
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.WorldPiece.*
import com.silencelen.huginn.ui.WorldSound
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenSounds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is heard of what goes on in the garden: each thing once, as it is seen, and nothing that nobody has done or sees. */
@OptIn(ExperimentalTestApi::class)
class GardenMomentsTest : GardenRig() {
    private companion object { val MADE = (WorldPiece.entries - HUM).associateWith { piece -> List(piece.versions) { WorldSound.of(piece, it).samples } } }

    /** Each by what it is and in which version, and when it was asked for. */
    private class One(val piece: WorldPiece, val which: Int, val at: Long) { override fun toString() = "$piece $which" }
    private val heard = CopyOnWriteArrayList<One>()
    private val small = object : TunePlayer {
        override fun play(samples: ShortArray): TuneRun? = error("nobody asks for that")
        override fun play(sound: SmallSound, loud: Float): TuneRun? {
            val (piece, all) = MADE.entries.first { (_, all) -> all.any { it contentEquals sound.samples } }
            heard += One(piece, all.indexOfFirst { it contentEquals sound.samples }, System.nanoTime() / 1_000_000)
            if (!rings) return null
            return object : TuneRun {
                private var over = false
                override fun heard(): Int? = 0.takeIf { !over }
                override fun stop() { over = true }
                override fun fades(ms: Int) { if (!over) faded += piece; over = true }
            }
        }
    }

    /** What has begun rings on, as it does out of a loudspeaker, and what of that has to go softly. If not, it is over at once. */
    private var rings = false
    private val faded = CopyOnWriteArrayList<WorldPiece>()

    /** Somebody has the edge of the window in their hand. */
    private fun ComposeUiTest.drags(steps: Int = 4) = repeat(steps) { n -> runOnUiThread { size = DpSize((364 + 4 * n).dp, 480.dp) }; pass(32); Thread.sleep(110) }
    private fun ComposeUiTest.listens(moves: Boolean = true) {
        val it = GardenSounds(object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }, small, pieces = WorldPiece.entries.toSet(), most = emptyMap())
        sounds = it
        scope.launch { it.follow(flowOf(true)) }
        // As in the app all of them are made before somebody has done anything.
        val end = System.nanoTime() + 20_000_000_000
        while (heard.none { one -> one.piece == TREASURE }) { check(System.nanoTime() < end) { "nobody listens" }; it.play(TREASURE); Thread.sleep(20) }
        // Of those that came meanwhile one waits for its turn.
        Thread.sleep(50)
        it.ends(TREASURE)
        quiet()
        show(moves)
    }
    private fun of(vararg pieces: WorldPiece) = heard.filter { it.piece in pieces }
    private fun quiet() { Thread.sleep(60); heard.clear() }

    @Test
    fun `a door opens and shuts as they go in and out and a ladder is climbed`() = runComposeUiTest {
        above = 2
        listens()
        assertEquals(emptyList(), heard, "whoever comes to the garden has gone through no door")
        intoLibrary()
        until("the door") { of(DOOR_SHUT).isNotEmpty() }
        assertEquals(listOf(DOOR_OPEN, DOOR_SHUT), heard.map { it.piece })
        assertTrue(heard[1].at - heard[0].at in 600..1_500, "${heard[1].at - heard[0].at}")
        heard.clear()
        press(Key.MoveHome)
        until("the ladder") { there("ladder") }
        tap("ladder")
        until("its rungs") { heard.size == 3 }
        assertEquals(listOf(RUNG, RUNG, RUNG), heard.map { it.piece })
        assertEquals(listOf(0, 1, 2), heard.map { it.which })
        heard.clear()
        runOnUiThread { visit.leave() }
        until("the door again") { of(DOOR_SHUT).isNotEmpty() }
        assertEquals(listOf(DOOR_OPEN, DOOR_SHUT), heard.map { it.piece })
    }

    @Test
    fun `its ball is heard from their hand until it lies there again`() = runComposeUiTest {
        toys = true
        listens()
        until("its ball") { there("ball.it") && keeper.state.value.run { bush != null && lifted != null } }
        quiet()
        node("ball").performClick()
        watch(20_000, "it is over", look = { Thread.sleep(1) }) { played.isNotEmpty() }
        until("all of it") { of(BROUGHT).isNotEmpty() }
        assertEquals(listOf(THROWN, BOUNCE, BOUNCE, BOUNCE, CAUGHT, BROUGHT), heard.filter { it.piece != STEP }.map { it.piece })
        assertEquals(listOf(0, 1, 2), of(BOUNCE).map { it.which })
        // Picked up, and let go of.
        quiet()
        val from = middle("it")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(from); press(); moveTo(from + Offset(0f, -40f)); moveTo(from + Offset(0f, -35f * PX)) }
        pass(400)
        onNodeWithTag(GARDEN_TAG).performMouseInput { release() }
        watch(6_000, "it is down") { played.size == 2 }
        until("that") { of(FALLS).isNotEmpty() }
        assertEquals(listOf("LIFT", "FALLS 1"), listOf("${of(LIFT).single().piece}", "${of(FALLS).single()}"))
    }

    @Test
    fun `whoever makes the window wider meanwhile hears nothing of a game twice`() = runComposeUiTest {
        toys = true
        listens()
        until("its ball") { there("ball.it") && keeper.state.value.run { bush != null && lifted != null } }
        quiet()
        node("ball").performClick()
        watch(20_000, "it is thrown", look = { Thread.sleep(1) }) { of(THROWN).isNotEmpty() }
        drags()
        assertEquals(1, of(THROWN).size, "$heard")
        watch(20_000, "it is over", look = { Thread.sleep(1) }) { played.isNotEmpty() }
        until("all of it") { of(BROUGHT).isNotEmpty() }
        assertEquals(of(BOUNCE).map { it.which }.distinct(), of(BOUNCE).map { it.which })
        assertEquals(listOf(THROWN, CAUGHT, BROUGHT), heard.filter { it.piece != STEP && it.piece != BOUNCE }.map { it.piece })
    }

    @Test
    fun `where their party breaks off its music goes with it`() = runComposeUiTest {
        party = "grown"
        listens()
        rings = true
        watch(30_000, "it has grown", look = { Thread.sleep(1) }) { there("glitter") }
        watch(6_000, "that is heard", look = { Thread.sleep(1) }) { of(PARTY).isNotEmpty() }
        pass(300)
        assertEquals(emptyList(), faded)
        drags(1)
        until("its music to go") { PARTY in faded }
        // They begin once more, and so does that.
        watch(30_000, "it has grown again", look = { Thread.sleep(1) }) { of(PARTY).size == 2 }
        assertEquals(1, faded.count { it == PARTY })
    }

    @Test
    fun `a picture clicks and slides out`() = runComposeUiTest {
        files = object : SentFileHost {
            override suspend fun fetch(id: String) = error("nothing is fetched for this")
            override suspend fun download(file: SentFile, bytes: ByteArray) = "saved"
            override suspend fun open(file: SentFile, bytes: ByteArray): String? = null
        }
        listens(moves = false)
        node("camera").performClick()
        until("a picture") { there("print") }
        until("both") { heard.size == 2 }
        assertEquals(listOf(CLICK, PRINT), heard.map { it.piece })
    }

    @Test
    fun `an egg knocks and an old one purrs`() = runComposeUiTest {
        egg = listOf(180, 152)
        buddy.value = there.copy(egg = eggSheet, view = there.view!!.copy(egg = BuddyEgg(1, 1_766_540_000_000), canHatch = false))
        listens()
        until("the egg") { there("egg") }
        node("egg").performClick()
        until("that") { heard.isNotEmpty() }
        assertEquals(listOf(TAP), heard.map { it.piece })
        quiet()
        node("elder2").performClick()
        until("its purr") { heard.isNotEmpty() }
        settle()
        assertEquals(listOf(OLD_PURR), heard.map { it.piece })
    }

    @Test
    fun `it grows among them once and that is heard`() = runComposeUiTest {
        party = "grown"
        listens()
        watch(30_000, "it has grown", look = { Thread.sleep(1) }) { there("glitter") }
        watch(6_000, "that is heard", look = { Thread.sleep(1) }) { of(PARTY).isNotEmpty() }
        watch(40_000, "they are up there again") { !there("guest1") && !there("guest2") }
        pass(4_000)
        assertEquals(1, of(PARTY).size)
        assertTrue(heard.all { SoundLevels.turn(it.piece) == SoundTurn.BIG || it.piece in setOf(STEP, RUNG) }, "$heard")
    }

    @Test
    fun `the lanterns are heard one after the other`() = runComposeUiTest {
        night = true
        lanterns = listOf(180, 191, 202, 213, 224)
        listens()
        until("a lantern") { keeper.state.value.lantern != null }
        watch(20_000, "all of them", look = { Thread.sleep(1) }) { of(LANTERN).size == 5 }
        assertEquals(listOf(0, 1, 2, 3, 4), of(LANTERN).map { it.which })
        pass(5_000)
        assertEquals(5, of(LANTERN).size)
    }

    @Test
    fun `three rockets burst three times`() = runComposeUiTest {
        night = true
        rockets = itsRockets
        listens()
        watch(30_000, "all of them", look = { Thread.sleep(1) }) { of(FIREWORK).size == 3 }
        pass(6_000)
        assertEquals(3, of(FIREWORK).size)
    }

    @Test
    fun `a new work is heard as its flag goes up and not for whoever finds it there`() = runComposeUiTest {
        news = mapOf("w9" to false)
        listens()
        until("what it holds") { there("held") }
        assertEquals(emptyList(), of(NEW_WORK))
        watch(20_000, "the flag") { there("flag.library") }
        until("that") { of(NEW_WORK).isNotEmpty() }
        pass(5_000)
        assertEquals(1, of(NEW_WORK).size)
        heard.clear()
        open = false
        settle()
        open = true
        until("the flag again") { there("flag.library") }
        pass(1_000)
        Thread.sleep(60)
        assertEquals(emptyList(), of(NEW_WORK, DOOR_OPEN, DOOR_SHUT))
    }

    @Test
    fun `Huginn is heard as it comes and not while it is far off`() = runComposeUiTest {
        night = true
        huginn = comesBy
        listens()
        var far = false
        watch(20_000, "it sits there", look = { Thread.sleep(1); if (there("huginn.far")) { if (!far) quiet(); far = true; assertEquals(emptyList(), of(FLAP)) } }) { there("huginn.sits") }
        until("what it says") { of(CROAK).isNotEmpty() }
        val beats = of(FLAP)
        assertTrue(beats.size in 3..5, "$beats")
        assertEquals(beats.map { it.which }.sorted(), beats.map { it.which }, "nearer and nearer")
        assertEquals(1, of(CROAK).size)
    }

    @Test
    fun `where nothing moves nothing is heard but what somebody does`() = runComposeUiTest {
        night = true
        fireworks = listOf(0, 20_000)
        rockets = itsRockets
        party = "grown"
        lanterns = listOf(180, 191)
        toys = true
        listens(moves = false)
        pass(8_000)
        Thread.sleep(100)
        assertEquals(emptyList(), heard.map { it.piece })
    }

    @Test
    fun `fireworks that others light are heard while there are any`() = runComposeUiTest {
        night = true
        fireworks = listOf(1_000, 9_000)
        listens()
        watch(6_000, "the first") { of(FIREWORK).isNotEmpty() }
        pass(6_000)
        Thread.sleep(50)
        assertTrue(of(FIREWORK).size in 3..20, "$heard")
        pass(10_000)
        quiet()
        pass(5_000)
        assertEquals(emptyList(), of(FIREWORK))
    }
}
