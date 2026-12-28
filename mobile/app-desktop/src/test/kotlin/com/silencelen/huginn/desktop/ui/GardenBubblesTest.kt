package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.data.BuddyEgg
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenThing
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.buddy.BUDDY_ASKS_TAG
import com.silencelen.huginn.ui.buddy.BubblePart
import com.silencelen.huginn.ui.buddy.BuddyVerbs
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.buddyVerbs
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What comes up round the buddy, what it says over its head, and its face at the edge of the window. */
@OptIn(ExperimentalTestApi::class)
class GardenBubblesTest : GardenRig() {
    private val gave = mutableListOf<String>()

    /** Everything there is to do with it, and some clothes. */
    private fun ComposeUiTest.lives(moves: Boolean = true) {
        toys = true
        days = listOf(GardenDay("2025-12-22", "calm", line = "I sat by the water."), GardenDay("2025-12-23"))
        made = 3
        dresses("bow", "scarf")
        verbs = { BuddyVerbs({}, {}, { gave += it }, {}, { dressed += it }, { answers += it }, play = { visit.play(it) }) }
        show(moves)
        until("its toys") { keeper.state.value.run { ball != null && bush != null && lifted != null } }
    }
    private fun dresses(vararg pieces: String) {
        buddy.value = buddy.value.let { on -> on.copy(view = on.view!!.copy(buddy = on.view!!.buddy!!.copy(wardrobe = pieces.toList()))) }
    }
    private fun ComposeUiTest.box(id: String): Rect = bubble(id).fetchSemanticsNode().let { Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
    private fun ComposeUiTest.all(): List<String> = round()
    private fun ComposeUiTest.focused(): String? = onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.config?.getOrElseNullable(SemanticsProperties.TestTag) { null }

    // ------------------------------------------------------------ round it

    @Test
    fun `a press on it pets it, and what can be done with it comes up round it`() = runComposeUiTest {
        lives()
        tap("it")
        assertEquals(1 to GardenCard.Home, pets to visit.card)
        assertEquals(listOf("play", "treat", "clothes", "things", "more"), all())
        val it = middle("it")
        for (id in all()) box(id).let { box -> assertTrue((box.center - it).getDistance() < 230, "$id is at ${box.center}, and it is at $it"); assertFalse(it in box, id) }
        // Another press is for the buddy, and they stay.
        tap("it")
        assertEquals(2 to GardenCard.Home, pets to visit.card)
        assertEquals(5, all().size)
    }

    @Test
    fun `a press on one puts new ones in their place, and the first of those leads back`() = runComposeUiTest {
        lives()
        bubbles("play")
        assertEquals(listOf("back", "ball", "hide", "lift"), all())
        bubbles("back")
        assertEquals(listOf("play", "treat", "clothes", "things", "more"), all())
        bubbles("treat")
        assertEquals(listOf("back", "snack", "meal", "feast"), all())
        // What the way back does everywhere is one step as well, and not all of them.
        runOnUiThread { visit.back() }
        settle()
        assertEquals(GardenCard.Home to "play", visit.card to all().first())
        bubbles("things", "family")
        assertEquals(listOf("back", "kin.2", "kin.1"), all())
        bubbles("back")
        assertEquals(listOf("back", "library", "diary", "book", "family"), all())
        runOnUiThread { visit.back(); visit.back() }
        settle()
        assertNull(visit.card)
        assertEquals(emptyList(), all())
    }

    @Test
    fun `each does what it says`() = runComposeUiTest {
        lives()
        bubbles("play", "hide")
        assertNull(visit.card, "it plays, and nothing is in the way of that")
        watch(20_000, "it hides") { there("bush0") }
        runOnUiThread { visit.back() }
        bubbles("treat", "snack")
        assertEquals(listOf("snack"), gave)
        bubbles("clothes", "wear.scarf")
        assertEquals(listOf<String?>("scarf"), dressed)
        assertTrue("wear.bow" in all(), "one can go on with its clothes")
        bubbles("back", "things", "diary")
        assertEquals(GardenCard.Diary, visit.card)
        bubbles("things", "book")
        assertEquals(GardenCard.Book(3), visit.card)
        bubbles("things", "family", "kin.1")
        assertEquals(GardenCard.Elder(1), visit.card)
        bubbles("things", "library")
        until("the library") { there("room") }
        assertEquals("library", visit.house)
    }

    @Test
    fun `what cannot be done just now is there all the same, and a press on it is told why, under it`() = runComposeUiTest {
        buddy.value = there.copy(view = there.view!!.copy(ready = false))
        show()
        bubbles("treat")
        assertEquals(FIRST to "It cannot make anything now.", all() to told())
        assertEquals("It cannot make anything now.", bubble("treat").fetchSemanticsNode().config[SemanticsProperties.StateDescription], "whoever has it read out hears that as well")
        bubbles("clothes")
        assertEquals(FIRST to "It has no clothes yet.", all() to told())
        assertNull(visit.part, "neither leads anywhere")
        bubbles("things")
        assertNull(told())
        runOnUiThread { visit.close() }
        settle()
        // Nobody plays with it while it sleeps.
        sleeps()
        bubbles("play")
        assertEquals(Triple(FIRST, null, "It is asleep."), Triple(all(), visit.part, told()))
        assertEquals(emptyList(), played)
        runOnUiThread { visit.close() }
        settle()
        bubbles()
        assertNull(told(), "that was the last time")
    }
    private fun sleeps() { buddy.value = buddy.value.let { on -> on.copy(view = on.view!!.copy(buddy = on.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep", mood = "sleeping")))) } }
    private fun ComposeUiTest.told(): String? = onAllNodesWithTag("buddy.page.told", useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString("")
    private val FIRST = listOf("play", "treat", "clothes", "things", "more")

    @Test
    fun `while they are up none of them moves, comes or goes, whatever happens to it meanwhile`() = runComposeUiTest {
        size = DpSize(700.dp, 600.dp)
        lives(moves = false)
        verbs = { BuddyVerbs({}, {}, { gave += it }, {}, {}, {}, play = { played += it }) }
        bubbles("clothes")
        fun places() = all().associateWith { box(it) }
        val before = places()
        assertEquals(listOf("back", "wear.bow", "wear.scarf"), before.keys.toList())
        // It has put one of them on, on another device, and has got a new one.
        buddy.value = buddy.value.let { on -> on.copy(view = on.view!!.copy(buddy = on.view!!.buddy!!.copy(wardrobe = listOf("bow", "cap", "scarf"), dressed = "scarf"))) }
        settle()
        assertEquals(before, places())
        assertEquals("It is wearing this", bubble("wear.scarf").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertNull(bubble("wear.bow").fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.StateDescription) { null })
        // Whatever is new is there the next time.
        bubbles("back", "clothes")
        assertEquals(listOf("back", "wear.bow", "wear.cap", "wear.scarf"), all())
        bubbles("back")
        val first = places()
        assertEquals(FIRST, first.keys.toList())
        // It falls asleep, has something to ask, has made something, and lays an egg.
        sleeps()
        buddy.value = buddy.value.let { on -> on.copy(egg = eggSheet, view = on.view!!.copy(canHatch = true, egg = BuddyEgg(5), idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack"), ready = false)) }
        settle()
        assertEquals(first, places())
        assertEquals(mapOf("play" to "Nothing moves here, so it cannot play.", "treat" to "It cannot make anything now."), all().mapNotNull { id -> bubble(id).fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.StateDescription) { null }?.let { id to it } }.toMap())
    }

    @Test
    fun `whatever goes on in the garden meanwhile, they stay up, and go only where the buddy they are round goes`() = runComposeUiTest {
        far = true
        lives()
        bubbles()
        fun stays(what: String) {
            assertEquals(GardenCard.Home to FIRST, visit.card to all(), what)
            for (id in all()) box(id).let { assertTrue(it.left >= 0 && it.top >= -3 && it.right <= size.width.value && it.bottom <= size.height.value + 3, "$what: $id at $it") }
        }
        // Whoever is not near them for so long sees them go: a hand is.
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(box("treat").let { Offset(it.center.x, it.top - 20f) }) }
        huginn = comesBy
        learns("the raven to come") { keeper.state.value.garden!!.huginn != null }
        pass(3_000)
        stays("the raven comes")
        huginn = null
        night = true
        learns("the night") { keeper.state.value.land!!.night }
        pass(3_000)
        stays("it gets dark")
        egg = listOf(110, 154)
        buddy.value = buddy.value.copy(egg = eggSheet, view = buddy.value.view!!.copy(canHatch = true, egg = BuddyEgg(5)))
        learns("an egg") { keeper.state.value.land!!.egg.isNotEmpty() }
        stays("it has laid an egg")
        size = DpSize(320.dp, 420.dp)
        settle()
        stays("the window gets small")
        night = false
        trip = packs
        learns("a trip") { keeper.state.value.garden!!.outing != null }
        stays("it is about to go on a trip")
        // Its egg has been opened elsewhere: these were round another one.
        trip = null
        buddy.value = buddy.value.copy(view = buddy.value.view!!.copy(canHatch = false, egg = null, buddy = buddy.value.view!!.buddy!!.copy(name = "Murrel", generation = 4)))
        settle()
        assertEquals(null to emptyList(), visit.card to all())
        // Whoever goes into a house has turned to that.
        bubbles()
        runOnUiThread { visit.goInto("library") }
        until("the library") { there("room") }
        assertEquals(emptyList(), all())
    }

    @Test
    fun `they are inside the window at any width, over nothing of each other and not over it`() = runComposeUiTest {
        lives()
        for ((wide, high) in listOf(320 to 420, 320 to 640, 360 to 480, 411 to 860, 560 to 400, 800 to 360, 1200 to 700, 1920 to 1000, 2560 to 1300)) {
            size = DpSize(wide.dp, high.dp)
            settle()
            runOnUiThread { visit.close() }
            settle()
            for (way in listOf(emptyArray(), arrayOf("play"), arrayOf("treat"), arrayOf("clothes"), arrayOf("things"), arrayOf("more"))) {
                runOnUiThread { visit.close() }
                settle()
                press(Key.MoveHome)
                bubbles(*way)
                val boxes = all().associateWith { box(it) }
                assertTrue(boxes.size >= 2, "$wide x $high, ${way.toList()}: $boxes")
                for ((id, box) in boxes) {
                    // They float up and down a little, and one that is pointed at is a little larger.
                    assertTrue(box.left >= 0 && box.top >= -3 && box.right <= wide && box.bottom <= high + 3, "$wide x $high, $id: $box")
                    for ((other, its) in boxes) if (other != id) assertTrue(box.deflate(3f).intersect(its.deflate(3f)).let { it.width <= 0 || it.height <= 0 }, "$wide x $high: $id $box is over $other $its")
                }
            }
        }
    }

    @Test
    fun `they go along with it, and with the garden`() = runComposeUiTest {
        size = DpSize(700.dp, 600.dp)
        lives()
        bubbles()
        val from = middle("it").x
        val beside = box("treat").left - from
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(center); scroll(1f) }
        var most = 0f
        repeat(60) {
            mainClock.advanceTimeByFrame()
            most = maxOf(most, from - middle("it").x)
            assertEquals(beside, box("treat").left - middle("it").x, 6f)
        }
        assertTrue(most > 60, "the garden has moved: $most")
    }

    @Test
    fun `whoever walks off, presses beside them, or is not near them for a while has none of them any more`() = runComposeUiTest {
        size = DpSize(700.dp, 600.dp)
        lives()
        bubbles()
        press(Key.Escape)
        runOnUiThread { visit.close() }
        settle()
        bubbles("play")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(12f, 12f)); up() }
        settle()
        assertNull(visit.card, "beside them")

        bubbles()
        pass(12_000)
        assertEquals(GardenCard.Home, visit.card)
        pass(4_000)
        assertNull(visit.card, "by themselves")

        // A hand near them keeps them there.
        bubbles()
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(box("treat").let { Offset(it.center.x, it.top - 20f) }) }
        pass(30_000)
        assertEquals(GardenCard.Home, visit.card)
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(Offset(4f, 4f)) }
        pass(16_000)
        assertNull(visit.card)
    }

    @Test
    fun `whoever walks on until it is out of view has none of them any more`() = runComposeUiTest {
        lives()
        bubbles()
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(center); repeat(6) { scroll(1f) } }
        // It comes after them, and does not bring the bubbles.
        watch(1_000, "it is out of view") { !inView("it") }
        pass(1_000)
        assertNull(visit.card)
        assertEquals(emptyList(), all())
    }

    @Test
    fun `the second of two clicks that have put them away goes to nothing that lies under them`() = runComposeUiTest {
        lives(moves = false)
        fun opened() = visit.card to visit.house
        for (wide in listOf(360, 500, 900)) {
            size = DpSize(wide.dp, 700.dp)
            settle()
            bubbles("more")
            // The silo is under that one, which puts them away.
            val at = box("quiet").intersect(node("silo").fetchSemanticsNode().boundsInRoot).center
            twice(at)
            assertEquals(null to null, opened(), "$wide wide: they are gone, and that is all")
            // With nothing over it a click counts, and so does the second one of two that are not at once.
            tap(at)
            assertTrue(opened() != null to null, "$wide wide: the silo at $at")
            fun away() { runOnUiThread { visit.close(); if (visit.house != null) visit.leave() }; settle() }
            away()
            bubbles("more")
            twice(at, apart = 600)
            assertTrue(opened() != null to null, "$wide wide: after a while")
            away()
        }
        assertEquals(0, pets)
    }
    private fun ComposeUiTest.tap(at: Offset) {
        pass(400)
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(at); press() }
        pass(48)
        onNodeWithTag(GARDEN_TAG).performMouseInput { release() }
        settle()
    }
    private fun ComposeUiTest.twice(at: Offset, apart: Long = 180) {
        val all = onNodeWithTag(GARDEN_TAG)
        all.performMouseInput { moveTo(at); press() }
        pass(48)
        all.performMouseInput { release() }
        pass(apart - 48)
        all.performMouseInput { press() }
        pass(48)
        all.performMouseInput { release() }
        settle()
    }

    @Test
    fun `two clicks at once are one, and not one on what comes in the place of that`() = runComposeUiTest {
        lives()
        bubbles()
        val at = box("treat").center
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(at); press(); release(); advanceEventTime(80); press(); release() }
        settle()
        assertEquals(BubblePart.TREAT, visit.part)
        assertEquals(emptyList(), gave)
    }

    // ------------------------------------------------------------ what it costs

    @Test
    fun `a treat that costs much says so before anything is spent, and a no leads back to the treats`() = runComposeUiTest {
        val view = there.view!!.copy(warnings = mapOf("feast" to "This feast uses Opus time."))
        buddy.value = there.copy(view = view)
        verbs = { buddyVerbs(BuddyKeeper(HuginnClient({ "" }, { "" }), "desktop") { 0 }, view, act = { gave += "asked" }, dialogs = false) }
        show()
        bubbles("treat", "feast")
        assertEquals(emptyList(), gave, "nothing has been asked of the server")
        assertTrue(says("This feast uses Opus time."))
        tap("question.no")
        assertEquals(emptyList<String>() to BubblePart.TREAT, gave.toList() to visit.part)
        assertTrue("feast" in all())
        bubbles("feast")
        runOnUiThread { visit.back() }
        settle()
        assertFalse(there("question"))
        assertEquals(emptyList(), gave)
        bubbles("feast")
        tap("question.yes")
        assertEquals(listOf("asked"), gave)
        // What costs nothing out of the way is given at once.
        bubbles("treat", "snack")
        assertEquals(2, gave.size)
        assertFalse(there("question"))
    }

    @Test
    fun `a press beside a price is a no, and so is a door`() = runComposeUiTest {
        val view = there.view!!.copy(warnings = mapOf("feast" to "This feast uses Opus time."))
        buddy.value = there.copy(view = view)
        verbs = { buddyVerbs(BuddyKeeper(HuginnClient({ "" }, { "" }), "desktop") { 0 }, view, act = { gave += "asked" }, dialogs = false) }
        show()
        bubbles("treat", "feast")
        assertTrue(there("question"))
        assertFalse(SemanticsProperties.LiveRegion in node("question").fetchSemanticsNode().config, "it is a pane of its own, and is not told twice")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(12f, 12f)); up() }
        settle()
        assertFalse(there("question"))
        assertEquals(GardenCard.Home to BubblePart.TREAT, visit.card to visit.part)
        // Two clicks at once on the no: the second is not on the bubbles that are there again.
        bubbles("feast")
        twice(middle("question.no"))
        assertFalse(there("question"))
        assertEquals(GardenCard.Home to BubblePart.TREAT, visit.card to visit.part)
        bubbles("feast")
        runOnUiThread { visit.goInto("library") }
        until("the library") { there("room") }
        assertFalse(there("question"))
        assertEquals(null to emptyList(), visit.card to all())
        assertEquals(emptyList(), gave)
    }

    @Test
    fun `a yes that comes in the moment the price does was meant for something else`() = runComposeUiTest {
        val view = there.view!!.copy(warnings = mapOf("feast" to "This feast uses Opus time."))
        buddy.value = there.copy(view = view)
        verbs = { buddyVerbs(BuddyKeeper(HuginnClient({ "" }, { "" }), "desktop") { 0 }, view, act = { gave += "asked" }, dialogs = false) }
        show()
        bubbles("treat")
        bubble("feast").performClick()
        watch(1_000, "the price") { there("question.yes") }
        pass(200)
        node("question.yes").performClick()
        settle()
        assertEquals(emptyList(), gave)
        assertTrue(there("question"))
        tap("question.yes")
        assertEquals(1, gave.size)
    }

    // ------------------------------------------------------------ with the keyboard

    @Test
    fun `with the keyboard one goes round them, and away again`() = runComposeUiTest {
        lives()
        node("it").requestFocus()
        node("it").performKeyInput { pressKey(Key.Enter) }
        settle()
        assertEquals("bubble.play", focused())
        press(Key.DirectionRight)
        assertEquals("bubble.treat", focused())
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        assertEquals("bubble.more", focused(), "round and round")
        press(Key.DirectionRight)
        bubble("play").performKeyInput { pressKey(Key.Enter) }
        settle()
        assertEquals(BubblePart.PLAY to "bubble.back", visit.part to focused())
        press(Key.Tab)
        assertEquals("bubble.ball", focused())
        // The way back is Escape as well, which the app gives to this.
        runOnUiThread { visit.back(); visit.back() }
        settle()
        assertNull(visit.card)
        assertEquals(GARDEN_TAG, focused(), "and the arrows go along the garden again")
    }

    @Test
    fun `keys that are held down with another one are not theirs`() = runComposeUiTest {
        lives()
        node("it").requestFocus()
        node("it").performKeyInput { pressKey(Key.Enter) }
        settle()
        for (held in listOf(Key.CtrlLeft, Key.AltLeft, Key.MetaLeft)) {
            onNodeWithTag(GARDEN_TAG).performKeyInput { keyDown(held); pressKey(Key.DirectionRight); keyUp(held) }
            settle()
            assertEquals("bubble.play", focused(), "$held")
        }
    }

    @Test
    fun `however wide the window is, with the keyboard one begins at the first of them`() = runComposeUiTest {
        lives()
        for ((wide, high) in listOf(320 to 420, 360 to 480, 411 to 860, 560 to 400, 800 to 360, 1200 to 700)) {
            size = DpSize(wide.dp, high.dp)
            settle()
            node("it").requestFocus()
            node("it").performKeyInput { pressKey(Key.Enter) }
            settle()
            assertEquals(all().first(), focused()?.removePrefix("bubble."), "$wide x $high")
            runOnUiThread { visit.back() }
            settle()
            assertNull(visit.card)
        }
    }

    @Test
    fun `while they are there a cursor on its way to them sees no name of anything else`() = runComposeUiTest {
        lives()
        node("silo").performMouseInput { moveTo(Offset(4f, 4f)) }
        settle()
        assertTrue(signs().isNotEmpty(), "what one points at has a name")
        runOnUiThread { visit.show(GardenCard.Home) }
        settle()
        assertEquals(emptyList(), signs())
        node("elder1").performMouseInput { moveTo(center) }
        settle()
        assertEquals(emptyList(), signs())
        runOnUiThread { visit.back() }
        settle()
        assertTrue(signs().isNotEmpty(), "and then it has one again")
    }
    private fun ComposeUiTest.signs(): List<String> = onAllNodes(SemanticsMatcher("a name") { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("$GARDEN_TAG.sign.") == true }, useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].substringAfterLast('.') }

    @Test
    fun `each is a button that says what it does, and large enough for a finger`() = runComposeUiTest {
        lives()
        for (way in listOf(emptyArray(), arrayOf("play"), arrayOf("treat"), arrayOf("clothes"), arrayOf("things"), arrayOf("more"))) {
            runOnUiThread { visit.close() }
            settle()
            bubbles(*way)
            for (id in all()) bubble(id).fetchSemanticsNode().let { node ->
                assertEquals(Role.Button, node.config[SemanticsProperties.Role], id)
                assertTrue(node.config[SemanticsProperties.ContentDescription].single().isNotBlank(), id)
                assertTrue(node.config.contains(SemanticsActions.OnClick), id)
                assertTrue(node.size.width >= 48 && node.size.height >= 48, "$id: ${node.size}")
            }
        }
    }

    // ------------------------------------------------------------ where nothing moves

    @Test
    fun `where nothing is to move they are there at once, and stay where they are`() = runComposeUiTest {
        lives(moves = false)
        node("it").performClick()
        repeat(3) { mainClock.advanceTimeByFrame() }
        val all = all()
        assertEquals(FIRST, all)
        val before = all.map { box(it) }
        val seen = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap().let { map -> before.map { map[it.center.x.toInt(), it.top.toInt() + 6] } }
        pass(3_000)
        assertEquals(before, all.map { box(it) })
        assertEquals(seen, onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap().let { map -> before.map { map[it.center.x.toInt(), it.top.toInt() + 6] } })
        // It plays nothing where nothing is to move.
        bubbles("play")
        assertEquals("Nothing moves here, so it cannot play.", told())
    }

    @Test
    fun `their names grow with the letters, as far as there is room for that`() = runComposeUiTest {
        size = DpSize(900.dp, 800.dp)
        lives(moves = false)
        fun high(at: Float): Float { letters = at; runOnUiThread { visit.close() }; settle(); bubbles("treat"); return text("Snack").size.height.toFloat() }
        val one = high(1f)
        assertEquals(one * 1.6f, high(1.6f), 1.5f)
        assertEquals(one * 1.6f, high(2f), 1.5f, "and no further")
        // Where there is none they are smaller, and none of them lies on another.
        size = DpSize(320.dp, 240.dp)
        assertTrue(high(2f) < one * 1.6f - 2)
        bubbles("back", "things")
        val boxes = all().map { box(it) }
        for ((n, it) in boxes.withIndex()) for (k in 0 until n) assertTrue(it.deflate(3f).intersect(boxes[k].deflate(3f)).let { on -> on.width <= 0 || on.height <= 0 }, "${all()[n]} $it, ${all()[k]} ${boxes[k]}")
    }
    private fun ComposeUiTest.text(words: String): TextLayoutResult = mutableListOf<TextLayoutResult>().also { all -> onNodeWithText(words, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(all) } }.single()

    @Test
    fun `in a low window what is said under it does not lie on it`() = runComposeUiTest {
        lives(moves = false)
        feels("worried", "context-full")
        for ((wide, high) in listOf(320 to 420, 411 to 300, 568 to 260, 800 to 280, 1200 to 700)) {
            size = DpSize(wide.dp, high.dp)
            settle()
            runOnUiThread { visit.close() }
            settle()
            bubbles()
            val it = node("it").fetchSemanticsNode().boundsInRoot
            val name = onNodeWithTag("buddy.page.name", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(name.width > 0 && name.top >= 0 && name.bottom <= high && name.left >= 0 && name.right <= wide, "$wide x $high: $name")
            assertTrue(name.intersect(it.deflate(6f)).let { on -> on.width <= 0 || on.height <= 0 }, "$wide x $high: $name lies on it at $it")
        }
    }

    @Test
    fun `else they come one after the other`() = runComposeUiTest {
        lives()
        node("it").performClick()
        repeat(3) { mainClock.advanceTimeByFrame() }
        fun wide(id: String) = bubble(id).fetchSemanticsNode().boundsInRoot.width
        watch(400, "the first") { wide("play") > 40 }
        assertTrue(wide("play") > wide("more") + 5, "${wide("play")} ${wide("more")}")
    }

    @Test
    fun `they float by whole pixels, and all at the same moments`() = runComposeUiTest {
        show()
        intoLibrary()
        tap("work.w8")
        until("the work") { there("card.text") }
        pass(1_000)
        // There and back once. Whatever is behind them is drawn anew with each step of any of them.
        val tops = List(6_800 / 16) { mainClock.advanceTimeByFrame(); listOf("previous", "next", "close").map { node("card.$it").fetchSemanticsNode().boundsInRoot.top } }
        val steps = tops.zipWithNext { a, b -> a.zip(b) { from, to -> to - from } }.filter { by -> by.any { it != 0f } }
        assertTrue(steps.size in 8..12, "$steps")
        assertTrue(steps.all { by -> by.all { it == 1f || it == -1f } }, "$steps")
    }

    // ------------------------------------------------------------ the pictures in them

    private val star = GardenPicture(wide = 9, tall = 9, palette = mapOf("x" to HELD), rows = List(9) { "xxxxxxxxx" })

    @Test
    fun `they have the server's own little pictures in them, which are asked for once`() = runComposeUiTest {
        pictures = BubblePictures("b1", listOf("ball", "cookie", "hanger", "picture", "dots").associateWith { star })
        lives()
        until("the pictures") { keeper.bubbles.value != null }
        bubbles()
        val held = Color(0xFF000000 or HELD.drop(1).toLong(16))
        for (id in listOf("play", "treat", "things", "more")) box(id).let { assertEquals(held, colour(Offset(it.center.x, it.top + 30)), id) }
        runOnUiThread { visit.close() }
        learns("the garden again") { keeper.state.value.reads >= 2 }
        assertEquals(1, asked.count { it == "bubbles" })
    }

    @Test
    fun `an old server has none of them, and then the app's own icons are in there`() = runComposeUiTest {
        lives()
        assertNull(keeper.bubbles.value)
        bubbles()
        for (id in all()) {
            val box = box(id)
            // Something white with a dark edge is drawn in the middle of it: one of the two is seen whatever is behind.
            val map = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
            val all = (-14..14).flatMap { x -> (-14..14).map { y -> map[(box.center.x + x).toInt(), (box.top + 30 + y).toInt()].let { it.red + it.green + it.blue } } }
            val (dark, white) = all.count { it < 0.9f } to all.count { it > 2.9f }
            assertTrue(dark > 20 && white > 20, "$id: $dark dark, $white white")
        }
        bubbles("treat", "snack")
        assertEquals(listOf("snack"), gave)
    }

    // ------------------------------------------------------------ what it says

    private fun line(text: String, seq: Long = 4, at: Long = 1_766_500_000_000 - 30_000) { buddy.value = buddy.value.let { on -> on.copy(view = on.view!!.copy(lines = listOf(BuddyLine(seq = seq, at = at, text = text)))) } }

    @Test
    fun `what it says is over its head for a while, once, and nothing says how long ago that was`() = runComposeUiTest {
        line("I like this rain.")
        show()
        until("what it says") { there("says") }
        node("says").fetchSemanticsNode().let { assertTrue(it.positionInRoot.y + it.size.height <= middle("it").y, "over its head"); assertTrue(SemanticsProperties.LiveRegion in it.config) }
        assertTrue(says("I like this rain.") && !says("ago"))
        watch(12_000, "it is gone") { !there("says") }
        pass(6_000)
        assertFalse(there("says"), "that once")
        assertEquals(listOf(4L), read)
        line("And this wind.", seq = 5)
        until("the next one") { there("says") }
    }

    @Test
    fun `what it says while their window is in the back goes as well, and has not been read`() = runComposeUiTest {
        inFront = false
        line("I like this rain.")
        show()
        until("what it says") { there("says") }
        watch(12_000, "it is gone") { !there("says") }
        inFront = true
        pass(6_000)
        assertFalse(there("says"), "that once")
        assertEquals(listOf<Long>(), read)
    }

    @Test
    fun `nor has it been read where their window was in the back for the first part of that time`() = runComposeUiTest {
        inFront = false
        line("I like this rain.")
        show()
        until("what it says") { there("says") }
        pass(1_000)
        inFront = true
        watch(12_000, "it is gone") { !there("says") }
        assertEquals(listOf<Long>(), read)
    }

    @Test
    fun `what it says is over what it has on its head as well`() = runComposeUiTest {
        size = DpSize(800.dp, 600.dp)
        news = mapOf("w9" to false)
        show()
        watch(20_000, "it sets off with that") { there("held") }
        line("Look at that.")
        until("what it says") { there("says") }
        val (words, thing) = node("says").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height } to node("held").fetchSemanticsNode().positionInRoot.y
        assertTrue(words <= thing, "$words, $thing")
    }

    @Test
    fun `its lines are about as long as each other, however wide the bubble could be`() = runComposeUiTest {
        size = DpSize(800.dp, 600.dp)
        for ((seq, words) in listOf("I would like to paint our house by night, with the lamp on.", "I like this rain.", "Two green runs before noon. I counted them twice, and then once more.").withIndex()) {
            line(words, seq = 10L + seq)
            if (seq == 0) show() else settle()
            until("what it says") { says(words) }
            val on = mutableListOf<TextLayoutResult>().also { all -> onNodeWithText(words, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(all) } }.single()
            val wide = (0 until on.lineCount).map { on.getLineRight(it) - on.getLineLeft(it) }
            assertEquals(words.length > 20, wide.size > 1, "$words: $wide")
            assertTrue(wide.last() > wide.max() * 0.5f, "$words: $wide")
        }
    }

    private fun feels(mood: String, why: String) { buddy.value = buddy.value.let { on -> on.copy(view = on.view!!.copy(buddy = on.view!!.buddy!!.copy(mood = on.view!!.buddy!!.mood!!.copy(mood = mood, why = why)))) } }
    private fun ComposeUiTest.sign(): List<String> = listOf("name", "why", "state").mapNotNull { line ->
        onAllNodesWithTag("buddy.page.$line", useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString("")
    }

    @Test
    fun `whoever points at it is told how it is and why, under its feet`() = runComposeUiTest {
        lives()
        feels("worried", "context-full")
        assertEquals(emptyList(), sign(), "nobody has asked")
        val at = middle("it")
        node("it").performMouseInput { moveTo(center) }
        settle()
        assertEquals(listOf("Skaii is worried", "A session is almost full.", "64% of the plan is left."), sign())
        assertTrue(onNodeWithTag("buddy.page.name", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y > at.y)
        assertNull(visit.card, "that is all there is of it")
        // It is in nobody's way: a press where it stands is one on the garden still.
        tap("it")
        assertEquals(GardenCard.Home, visit.card)
        assertEquals("A session is almost full.", sign()[1], "and it stands under the bubbles as well")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(Offset(5f, 5f)) }
        runOnUiThread { visit.close() }
        settle()
        assertEquals(emptyList(), sign())
    }

    @Test
    fun `an old server does not say why, and then there is only how it is`() = runComposeUiTest {
        lives()
        bubbles()
        assertEquals(listOf("Skaii is calm", "64% of the plan is left."), sign())
    }

    @Test
    fun `an old line is not over its head, and what it said last stands under its bubbles for a day`() = runComposeUiTest {
        val now = 1_766_500_000_000
        line("I like this rain.", at = now - 24 * 60_000)
        show()
        pass(3_000)
        assertFalse(there("says") || says("I like this rain.") || says("24m"))
        bubbles()
        assertEquals("24m ago: “I like this rain.”", last())
        val lines = listOf("name", "why", "state", "last").mapNotNull { onAllNodesWithTag("buddy.page.$it", useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.positionInRoot?.y }
        assertEquals(lines.sorted(), lines, "it is the last of them")
        // Whatever it is, it takes no more than two rows.
        line("Two prompts have waited nine minutes, the rain has not stopped, and I have eaten all of the crumbs you left me", seq = 5, at = now - 3 * 3_600_000)
        settle()
        val rows = mutableListOf<TextLayoutResult>().also { all -> onNodeWithTag("buddy.page.last", useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(all) } }.single()
        assertEquals(2, rows.lineCount)
        assertTrue(onNodeWithTag("buddy.page.last", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single().endsWith("you left me”"), "whoever has it read out hears all of it")
        line("All green.", seq = 6, at = now - 25 * 3_600_000)
        settle()
        assertNull(last())
        // Where its words are hidden that is one of them.
        line("All green.", seq = 7, at = now - 3 * 60_000)
        talks = false
        settle()
        assertNull(last())
    }
    private fun ComposeUiTest.last(): String? = onAllNodesWithTag("buddy.page.last", useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString("")

    // ------------------------------------------------------------ its face at the edge

    private fun has(idea: Long?) { buddy.value = buddy.value.copy(view = buddy.value.view!!.copy(idea = idea?.let { BuddyIdea(it, 5, "I would like to paint our house by night.", "snack") })) }

    @Test
    fun `it asks over its head, and whoever is elsewhere sees its face at the edge, which leads there`() = runComposeUiTest {
        // It is at home, and they are at the other end of all that is out there.
        far = true
        show()
        press(Key.MoveEnd)
        assertFalse(inView("it"))
        has(7)
        until("its face") { there("asks") }
        assertFalse(there("card"), "and nothing else: no words where it is not")
        node("asks").fetchSemanticsNode().let {
            assertTrue(it.positionInRoot.x < WIDE / 2, "on the side where it is")
            assertTrue(it.positionInRoot.x >= 0 && it.size.width >= 48 && it.size.height >= 48)
            assertTrue(it.config[SemanticsProperties.ContentDescription].single().isNotBlank())
        }
        tap("asks")
        until("the question") { inView("it") && there("card") }
        assertFalse(there("asks"))
        val card = node("card").fetchSemanticsNode()
        assertTrue(card.positionInRoot.y + card.size.height <= middle("it").y)
        assertTrue(abs(card.positionInRoot.x + card.size.width / 2 - middle("it").x) < card.size.width / 2 + 10, "over its head")
        onNodeWithTag("$BUDDY_ASKS_TAG.notNow", useUnmergedTree = true).performClick()
        settle()
        assertEquals(listOf(false), answers.toList())
        assertFalse(there("card") || there("asks"))
    }

    @Test
    fun `its face at the edge says whose it is to whoever points at it`() = runComposeUiTest {
        far = true
        show()
        press(Key.MoveEnd)
        has(7)
        until("its face") { there("asks") }
        assertEquals("Skaii would like to ask you something", node("asks").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        assertFalse(there("asks.says"))
        node("asks").performMouseInput { moveTo(center) }
        settle()
        val (words, face) = listOf("asks.says", "asks").map { node(it).fetchSemanticsNode().boundsInRoot }
        assertEquals("Skaii would like to ask you something", node("asks.says").fetchSemanticsNode().config[SemanticsProperties.Text].single().text)
        assertTrue(!words.overlaps(face) && words.left >= 0 && words.right <= WIDE, "$words beside $face")
    }

    @Test
    fun `after an answer to its idea it does not say the same once more`() = runComposeUiTest {
        val idea = "I would like to paint our house by night."
        val asks = there.view!!.copy(idea = BuddyIdea(7, 1_766_499_990_000, idea, "snack"), lines = listOf(BuddyLine(4, 1_766_499_990_000, idea)))
        buddy.value = there.copy(view = asks)
        show()
        until("its question") { visit.card == GardenCard.Idea(7) }
        onNodeWithTag("$BUDDY_ASKS_TAG.notNow", useUnmergedTree = true).performClick()
        // As the app keeps it from then on.
        buddy.value = there.copy(view = asks.copy(idea = null), asked = idea)
        pass(4_000)
        assertFalse(there("says") || says(idea))
        // Whatever else it says is said.
        buddy.value = buddy.value.copy(view = asks.copy(idea = null, lines = asks.lines + BuddyLine(5, 1_766_499_995_000, "All green.")))
        until("that") { there("says") }
    }

    @Test
    fun `a picture is of now, whatever else there is, and never of later`() = runComposeUiTest {
        show()
        bubbles("more")
        // Meanwhile it has something to ask, which it does as soon as these have gone.
        has(7)
        settle()
        bubble("picture").performClick()
        until("the picture") { visit.print != null }
        val first = visit.print
        until("its question") { visit.card == GardenCard.Idea(7) }
        runOnUiThread { visit.back() }
        pass(4_000)
        assertTrue(visit.print == null || visit.print === first, "there is no other one")
    }

    @Test
    fun `in one of its houses it waits to be asked, and says it over its head there`() = runComposeUiTest {
        show()
        intoLibrary()
        has(7)
        pass(3_000)
        assertFalse(there("asks") || there("card"), "they look at something")
        bubbles("asks")
        assertEquals("library", visit.house)
        val card = node("card").fetchSemanticsNode()
        assertTrue(inView("it") && card.positionInRoot.y + card.size.height <= middle("it").y)
    }

    // ------------------------------------------------------------ what is held up before them

    @Test
    fun `a work is large, the garden is dark, and one goes on with the keys`() = runComposeUiTest {
        size = DpSize(900.dp, 700.dp)
        show()
        intoLibrary()
        val wall = Offset(4f, 200f)
        val light = colour(wall)
        tap("work.w9")
        until("the work") { there("card.text") }
        colour(wall).let { assertTrue(it.red + it.green + it.blue < (light.red + light.green + light.blue) * 0.5f, "$it, and $light before") }
        press(Key.DirectionLeft)
        until("the one before") { runCatching { node("card.name").fetchSemanticsNode() }.isSuccess && says("Work 8") }
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(3f, 300f)); up() }
        settle()
        assertNull(visit.card, "beside it")
        assertEquals("library", visit.house, "and they are in there still")
        assertEquals(light, colour(wall))
    }

    @Test
    fun `a finger pushes a work aside, for the next one or for the one before`() = runComposeUiTest {
        show()
        intoLibrary()
        tap("work.w8")
        fun name() = runCatching { node("card.name").fetchSemanticsNode().config[SemanticsProperties.Text].single().text }.getOrNull()
        until("the work") { name() == "Work 8" }
        fun push(by: Float) { onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(180f, 60f)); repeat(8) { moveBy(Offset(by / 8, 0f)) }; up() }; settle() }
        push(-140f)
        until("the next one") { name() == "Work 9" }
        push(140f)
        until("the one before") { name() == "Work 8" }
        push(30f)
        pass(1_000)
        assertEquals("Work 8", name(), "that was not far enough")
    }

    @Test
    fun `while something is held up nothing behind it can be come to`() = runComposeUiTest {
        show()
        intoLibrary()
        tap("work.w9")
        until("the work") { there("card.text") }
        repeat(12) {
            press(Key.Tab)
            val at = focused()
            assertTrue(at == null || at == GARDEN_TAG || at.startsWith("$GARDEN_TAG.card"), "$at")
        }
        // Nor does whoever has the page read out.
        assertEquals(emptyList(), listOf("room", "it", "work.w8", "work.w9").filter { onAllNodesWithTag("$GARDEN_TAG.$it").fetchSemanticsNodes().isNotEmpty() })
        runOnUiThread { visit.close() }
        settle()
        assertEquals(listOf("work.w8", "work.w9"), listOf("work.w8", "work.w9").filter { onAllNodesWithTag("$GARDEN_TAG.$it").fetchSemanticsNodes().isNotEmpty() })
    }

    @Test
    fun `while something is held up the garden stands still behind it, and goes on after that`() = runComposeUiTest {
        builds = listOf(patch)
        atHome = waters
        made = 3
        show()
        press(Key.MoveHome)
        /** So far it goes within that time, with its can along its bed. */
        fun goes(ms: Long): Float { val all = mutableListOf(column("it")); watch(ms + 100, "that time", { all += column("it") }) { all.size > ms / 16 }; return all.max() - all.min() }
        until("it is at that") { keeper.state.value.garden!!.busy != null }
        assertTrue(goes(12_000) > 40)
        runOnUiThread { visit.show(GardenCard.Book(3)) }
        settle()
        assertEquals(0f, goes(12_000), 0.5f)
        runOnUiThread { visit.close() }
        settle()
        assertTrue(goes(12_000) > 40, "and it goes on after that")
    }

    // ------------------------------------------------------------ what they have picked

    @Test
    fun `what they have picked has a line along its own shape, and no box`() = runComposeUiTest {
        size = DpSize(700.dp, 600.dp)
        home = listOf(GardenThing("lantern", "a lantern", "2025-12-22", generation = 1, by = "Wauvimi", placed = true))
        show()
        val white = Color.White
        /** White to the left of it, on it at its left, and in the corner over that. */
        fun line(what: String): List<Boolean> = node(what).fetchSemanticsNode().positionInRoot.let { at ->
            val map = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
            listOf(-1 to 9, 1 to 9, 4 to 9, -7 to -7).map { (x, y) -> map[(at.x + x).toInt(), (at.y + y).toInt()] == white }
        }
        val none = listOf(false, false, false, false)
        // All of what stands in this garden is a box of its own colour: the line is right beside that, and nothing of it is on it.
        assertEquals(none, line("thing.lantern"))
        tap("thing.lantern")
        assertEquals(GardenCard.Thing("lantern"), visit.card)
        assertEquals(listOf(true, false, false, false), line("thing.lantern"))
        assertEquals(none, line("silo"))
        runOnUiThread { visit.close() }
        settle()
        assertEquals(none, line("thing.lantern"))
        // With the keyboard on it as well.
        press(Key.Tab)
        node("silo").requestFocus()
        settle()
        assertEquals(listOf(true, false, false, false), line("silo"))
    }

    private fun ComposeUiTest.says(words: String) = onAllNodes(androidx.compose.ui.test.hasText(words, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
}
