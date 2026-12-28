package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyEgg
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.SentFile
import com.silencelen.huginn.ui.GardenShot
import com.silencelen.huginn.ui.SentFileHost
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A picture somebody takes in the garden: as it is in that moment, with whose garden it is under it, to keep or to show.
 *
 * Set `BUDDY_SHOTS=<dir>` to also write what came of it, for looking at.
 */
@OptIn(ExperimentalTestApi::class)
class GardenCameraTest : GardenRig() {
    private val shots = System.getenv("BUDDY_SHOTS")?.let(::File)

    /** What this device was given: to save, to show to somebody. */
    private val saved = mutableListOf<Pair<SentFile, ByteArray>>()
    private val shown = mutableListOf<SentFile>()
    private fun host(share: Boolean = false, fails: Boolean = false) = object : SentFileHost {
        override suspend fun fetch(id: String) = error("nothing is fetched for this")
        override suspend fun download(file: SentFile, bytes: ByteArray): String { if (fails) error("the disk is full"); saved += file to bytes; return "Saved to Downloads" }
        override suspend fun open(file: SentFile, bytes: ByteArray): String? = null
        override val shares get() = share
        override suspend fun share(file: SentFile, bytes: ByteArray): String? { shown += file; return null }
    }

    private fun ComposeUiTest.take() { node("camera").performClick(); until("a picture") { there("print") } }
    private fun ComposeUiTest.save(name: String): BufferedImage {
        val many = saved.size
        node("card.save").performClick()
        until("the file") { saved.size > many }
        val image = assertNotNull(ImageIO.read(saved.last().second.inputStream()), "it is a picture")
        shots?.let { it.mkdirs(); ImageIO.write(image, "png", File(it, "$name.png")) }
        return image
    }
    private fun ComposeUiTest.look(name: String) { shots?.let { it.mkdirs(); ImageIO.write(onNodeWithTag(GARDEN_TAG).captureToImage().let { map -> val px = map.toPixelMap(); BufferedImage(px.width, px.height, BufferedImage.TYPE_INT_RGB).also { out -> for (y in 0 until px.height) for (x in 0 until px.width) out.setRGB(x, y, rgb(px[x, y])) } }, "png", File(it, "$name.png")) } }
    private fun rgb(c: Color) = ((c.red * 255 + .5f).toInt() shl 16) or ((c.green * 255 + .5f).toInt() shl 8) or (c.blue * 255 + .5f).toInt()
    private fun ink(hex: String) = hex.drop(1).toInt(16)
    private fun BufferedImage.at(x: Int, y: Int) = getRGB(x, y) and 0xFFFFFF

    /** The picture itself, without its paper: all there is between its lines. */
    private fun BufferedImage.inside(): BufferedImage { val dot = (width) / 84; return getSubimage(6 * dot, 6 * dot, 72 * dot, 54 * dot) }

    @Test
    fun `a press takes the garden as it is, and nothing of what is over it`() = runComposeUiTest {
        // So low that the camera itself is over what is taken.
        size = DpSize(WIDE.dp, 300.dp)
        files = host()
        show(moves = false)
        val before = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        take()
        tap("print")
        val image = save("still")
        assertEquals("Skaii, 23 December 2025.png", saved.single().first.name)
        node("card.name").assertTextEquals("A picture of Skaii")
        node("card.said").assertTextEquals("Saved to Downloads")
        assertTrue(image.width >= GardenShot.PRINTED, "${image.width}")
        val inside = image.inside()
        // Its sky, its grass, and the buddy: whatever was on the screen there but for the camera and its shade.
        val scene = (0 until 300).flatMap { y -> (0 until 280).map { x -> rgb(before[x, y]) } }.toSet()
        val strange = (0 until inside.height step 3).flatMap { y -> (0 until inside.width step 3).map { x -> inside.at(x, y) } }.filter { it !in scene }
        assertEquals(emptyList(), strange.distinct().map { it.toString(16) }, "${strange.size} of them")
        assertTrue(ink(SKY) in scene && ink(GRASS) in scene)
    }

    private fun ComposeUiTest.focused(what: String) = there(what) && node(what).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true

    @Test
    fun `what says where the keyboard is, a frame and a name, is not on it`() = runComposeUiTest {
        files = host()
        show(moves = false)
        val signs = SemanticsMatcher("a name over something") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$GARDEN_TAG.sign.") == true }
        fun named() = onAllNodes(signs, useUnmergedTree = true).fetchSemanticsNodes().size
        /** Every pixel of a picture taken now. As a screen reader presses it: the keyboard stays where it is. */
        fun taken(name: String): List<Int> {
            val many = named()
            node("camera").performSemanticsAction(SemanticsActions.OnClick)
            until("a picture") { there("print") }
            settle()
            assertEquals(many, named(), "it is there again for whoever looks")
            tap("print")
            return save(name).let { all -> (0 until all.height).flatMap { y -> (0 until all.width).map { x -> all.at(x, y) } } }.also { tap("card.close") }
        }
        /** What is on the screen where the picture is taken: all of its width, and three quarters of that from its foot up. */
        fun screen() = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap().let { map -> (map.height - map.width * 3 / 4 until map.height).flatMap { y -> (0 until map.width).map { x -> rgb(map[x, y]) } } }
        var tabs = 0
        while (!focused("silo")) { press(Key.Tab); check(++tabs < 24) { "it is nowhere" } }
        val (many, at, points) = Triple(named(), left("silo"), screen())
        val pointed = taken("pointed")
        // Somebody presses the sky: nothing has the keyboard any more but the garden itself, and nobody has gone anywhere.
        onNodeWithTag(GARDEN_TAG).performTouchInput { click(Offset(150f, 90f)) }
        settle()
        assertEquals(null, visit.card)
        assertEquals(many - 1, named(), "its name was over what the keyboard was at")
        assertEquals(at, left("silo"))
        val nothing = screen()
        assertTrue(points.indices.count { points[it] != nothing[it] } > 100, "a frame and a name were there")
        val plain = taken("plain")
        assertEquals(0, plain.indices.count { plain[it] != pointed[it] }, "pixels of them are on the picture")
    }

    @Test
    fun `the buddy is in the middle of it`() = runComposeUiTest {
        // Larger than a picture, across and down: where there is no room for that it is as far down as it stands.
        size = DpSize(1_000.dp, 700.dp)
        files = host()
        far = true
        show(moves = false)
        val (x, y) = middle("it").let { it.x to feet("it") }
        node("camera").performClick()
        watch(500, "the corners of it", look = {}) { there("flash") }
        until("a picture") { there("print") }
        tap("print")
        val inside = save("middle").inside()
        val sky = ink(SKY); val grass = ink(GRASS); val thing = ink(THING)
        val its = (0 until inside.height step 2).flatMap { row -> (0 until inside.width step 2).filter { col -> inside.at(col, row).let { it != sky && it != grass && it != thing } }.map { it to row } }
        assertTrue(its.isNotEmpty(), "it is there: it was at $x, $y of the view")
        // Its feet: nobody else is as far down as that.
        val low = its.maxOf { it.second }
        val feet = its.filter { it.second > low - 6 }
        val middle = (feet.minOf { it.first } + feet.maxOf { it.first }) / 2f / inside.width
        assertTrue(abs(middle - 0.5f) < 0.06f, "it is at $middle of its width")
        assertTrue(low.toFloat() / inside.height in 0.6f..0.85f, "with its feet in the lower part")
    }

    @Test
    fun `Huginn is on it from its head to its feet, and the picture is upright then`() = runComposeUiTest {
        // As much of the garden as on a phone: with the buddy in the middle of the usual one its head would be cut off.
        size = DpSize(400.dp, 480.dp)
        night = true
        huginn = comesBy.copy(now = false)
        atHome = tells
        files = host()
        show(moves = false)
        assertTrue(whole("huginn.sits"))
        take()
        tap("print")
        val image = save("huginn")
        assertTrue(image.height > image.width && image.width >= GardenShot.PRINTED, "${image.width} by ${image.height}")
        val dot = image.width / 84
        val inside = image.getSubimage(6 * dot, 6 * dot, 72 * dot, 96 * dot)
        /** So many of the garden's own rows and columns are of that colour. */
        fun size(hex: String): Pair<Int, Int> {
            val one = inside.width / 120f
            val all = (0 until inside.height step 2).flatMap { y -> (0 until inside.width step 2).filter { x -> inside.at(x, y) == ink(hex) }.map { it to y } }
            return ((all.maxOf { it.first } - all.minOf { it.first }) / one).roundToInt() to ((all.maxOf { it.second } - all.minOf { it.second }) / one).roundToInt()
        }
        assertEquals(24 to 24, size(SITS))
        assertEquals(9 to 9, size(LAMP))
    }

    @Test
    fun `nor is when an egg can hatch, which is said over that where the cursor lies on it`() = runComposeUiTest {
        files = host()
        egg = listOf(180, 152)
        buddy.value = there.copy(egg = eggSheet, view = there.view!!.copy(egg = BuddyEgg(1, 1_766_500_000_000 + 3_600_000), canHatch = false))
        show(moves = false)
        val signs = SemanticsMatcher("a name over something") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$GARDEN_TAG.sign.") == true }
        fun named() = onAllNodes(signs, useUnmergedTree = true).fetchSemanticsNodes().size
        /** As a screen reader presses it: the cursor stays where it is. */
        fun taken(name: String): List<Int> {
            node("camera").performSemanticsAction(SemanticsActions.OnClick)
            until("a picture") { there("print") }
            settle()
            tap("print")
            return save(name).let { all -> (0 until all.height).flatMap { y -> (0 until all.width).map { x -> all.at(x, y) } } }.also { runOnUiThread { visit.close() }; settle() }
        }
        val many = named()
        val plain = taken("egg")
        node("egg").performMouseInput { moveTo(center) }
        settle()
        assertTrue(named() > many, "it is said")
        assertEquals(plain, taken("egg-pointed"))
    }

    @Test
    fun `it comes out under the camera, goes by itself, and the next one takes its place`() = runComposeUiTest {
        files = host()
        show()
        assertTrue(!there("print"))
        take()
        assertTrue(node("print").getUnclippedBoundsInRoot().top >= node("camera").getUnclippedBoundsInRoot().bottom)
        assertTrue(hasContentDescription("Your picture").matches(node("print").fetchSemanticsNode()))
        val first = visit.print
        pass(4_000)
        take()
        assertTrue(visit.print !== first)
        pass(6_000)
        assertTrue(there("print"), "it has not been there for so long")
        pass(4_000)
        assertTrue(!there("print") && visit.print == null)
        assertEquals(null, visit.card)
    }

    /** Who has the keyboard: null is nobody. */
    private fun ComposeUiTest.who(): String? = onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.TestTag) ?: "one without a name" }.firstOrNull()?.removePrefix("$GARDEN_TAG.")
    private fun ComposeUiTest.enters(what: String) { node(what).requestFocus(); node(what).performKeyInput { pressKey(Key.Enter) }; settle() }

    @Test
    fun `whoever is at the print with the keyboard has it for as long as they like`() = runComposeUiTest {
        files = host()
        show()
        take()
        node("print").requestFocus()
        pass(12_000)
        assertEquals("print", who())
        // Once they go on, it goes.
        press(Key.Tab)
        node("camera").requestFocus()
        pass(1_000)
        assertTrue(!there("print") && visit.print == null)
        assertEquals("camera", who())
    }

    @Test
    fun `where the camera goes the garden has the keyboard`() = runComposeUiTest {
        files = host()
        show()
        take()
        enters("print")
        assertEquals(GardenCard.Print, visit.card)
        assertEquals(GARDEN_TAG, who())
        runOnUiThread { visit.close() }
        settle()
        node("camera").requestFocus()
        // A card that comes up by itself.
        buddy.value = buddy.value.copy(view = buddy.value.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        settle()
        assertTrue(visit.card is GardenCard.Idea, "${visit.card}")
        assertEquals(GARDEN_TAG, who())
        val was = left("silo")
        press(Key.DirectionRight)
        assertTrue(left("silo") != was, "and its arrows go along it")
    }

    @Test
    fun `somebody who writes over the garden keeps the keyboard as the camera goes`() = runComposeUiTest {
        files = host()
        show()
        take()
        writes = true
        settle()
        assertTrue(writes())
        runOnUiThread { visit.show(GardenCard.Print) }
        settle()
        assertTrue(writes())
    }

    @Test
    fun `whoever saves it by key has the keyboard there still`() = runComposeUiTest {
        files = host()
        show()
        take()
        tap("print")
        // After a hand the first key of all is only one that says that there is a keyboard.
        press(Key.Tab)
        enters("card.save")
        until("the file") { saved.size == 1 }
        assertEquals("card.save", who())
    }

    @Test
    fun `with a card at the foot there is no camera, and closing its own lets it go`() = runComposeUiTest {
        files = host()
        show()
        take()
        tap("print")
        assertEquals<GardenCard?>(GardenCard.Print, visit.card)
        assertTrue(!there("camera") && !there("print") && there("card.print"))
        tap("card.close")
        assertTrue(there("camera") && !there("print"), "it has been looked at")
        assertEquals(null, visit.print)
    }

    @Test
    fun `on its card all of it is in view, and so is what can be done with it`() = runComposeUiTest {
        files = host(share = true)
        show()
        for (at in listOf(DpSize(360.dp, 480.dp), DpSize(640.dp, 360.dp), DpSize(320.dp, 460.dp), DpSize(900.dp, 700.dp))) for (large in listOf(1f, 1.5f)) {
            size = at
            letters = large
            settle()
            take()
            tap("print")
            for (what in listOf("card.print", "card.save", "card.share")) assertTrue(whole(what), "$what at $at with letters of $large")
            tap("card.close")
        }
    }

    @Test
    fun `a picture is on its card still once their phone is turned`() = runComposeUiTest {
        files = host()
        show()
        take()
        tap("print")
        turns(DpSize(TALL.dp, WIDE.dp))
        assertEquals<GardenCard?>(GardenCard.Print, visit.card)
        assertTrue(whole("card.print") && whole("card.save"))
        save("turned")
    }

    @Test
    fun `in a house it is the room, and the keyboard takes one as well`() = runComposeUiTest {
        files = host()
        show(moves = false)
        intoLibrary()
        // After a hand the first key of all is only one that says that there is a keyboard.
        press(Key.Tab)
        node("camera").requestFocus()
        node("camera").performKeyInput { pressKey(Key.Enter) }
        until("a picture") { there("print") }
        node("print").requestFocus()
        node("print").performKeyInput { pressKey(Key.Enter) }
        settle()
        val inside = save("room").inside()
        assertTrue((0 until inside.height step 3).any { row -> (0 until inside.width step 3).any { inside.at(it, row) == ink(THING) } }, "a work hangs there")
    }

    @Test
    fun `it can be shown to somebody where the device has a way for that, and says what went wrong`() = runComposeUiTest {
        files = host()
        show()
        take()
        tap("print")
        assertTrue(!there("card.share") && !there("card.open"))
        files = host(share = true, fails = true)
        settle()
        node("card.share").performClick()
        until("whoever is to see it") { shown.isNotEmpty() }
        assertEquals("image/png", shown.single().mime)
        node("card.save").performClick()
        until("what went wrong") { there("card.said") }
        node("card.said").assertTextEquals("That did not work: the disk is full")
    }

    @Test
    fun `while it moves there is a flash, and none where nothing is to move`() {
        for (moves in listOf(true, false)) runComposeUiTest {
            show(moves)
            val dark = colour(androidx.compose.ui.geometry.Offset(180f, 200f))
            node("camera").performClick()
            var brightest = 0f
            watch(3_000, "the corners") { there("flash") }
            watch(3_000, "until they are gone", look = { colour(androidx.compose.ui.geometry.Offset(180f, 200f)).let { brightest = maxOf(brightest, it.red) } }) { !there("flash") }
            assertEquals(moves, brightest > 0.6f, "moves $moves: from ${dark.red} to $brightest")
            look("after-$moves")
        }
    }
}
