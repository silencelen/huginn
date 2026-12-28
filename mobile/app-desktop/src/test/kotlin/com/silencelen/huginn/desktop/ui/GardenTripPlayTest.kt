package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenFind
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenToy
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.TuneVoice
import com.silencelen.huginn.ui.buddy.BubblePart
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What somebody plays with the buddy where it is on its trip, by hand, by key and from the bubbles round it, and what it does there by itself. */
@OptIn(ExperimentalTestApi::class)
class GardenTripPlayTest : GardenRig() {
    private val kite = GardenToy("kite", at = listOf(760, 154), roam = listOf(660, 840), sheets = mapOf("kite" to "kite"))
    private val roast = GardenToy("roast", at = listOf(740, 154), right = false, things = listOf(GardenWith("hearth", listOf(712, 150), sheet = "hearth"), GardenWith("fire", listOf(712, 148), sheet = "fire")), sheets = mapOf("mallow" to "mallow"))
    private val stones = GardenToy("stones", at = listOf(770, 154), right = true, hops = listOf(listOf(784, 146), listOf(796, 144), listOf(806, 142), listOf(814, 141), listOf(820, 141)), sheets = mapOf("pebble" to "pebble"))
    private val treasure = GardenToy("treasure", area = listOf(listOf(660, 152), listOf(840, 160)), sheets = mapOf("hole" to "hole", "chest" to "chest", "digging" to "digging"))
    private val all = listOf(kite, roast, stones, treasure)

    /** It looks for things there, and all of these can be played. */
    private val there15 = fires.copy(does = "look", things = emptyList(), wind = 1, games = all)
    private val flies = there15.copy(does = "kite", things = listOf(GardenWith("flying", listOf(772, 100), held = true, sheet = "flying")))

    /** Out on its board, and in again on a wave. */
    private val surfs = there15.copy(
        does = "surf", at = listOf(740, 150), right = false,
        things = listOf(GardenWith("surfboard", listOf(0, 1), rides = listOf(0, 1, 2, 3), sheet = "surfboard"), GardenWith("wave", listOf(-12, 4), front = true, rides = listOf(3), sheet = "wave")),
        way = listOf(GardenLeg(listOf(740, 150), 3_000), GardenLeg(listOf(740, 150), 6_000), GardenLeg(listOf(800, 142), 1_500), GardenLeg(listOf(800, 142), 4_000)),
    )

    /** They have come, and have heard since how it is now: with the first answer they may be taken to where it is. */
    private fun ComposeUiTest.away(on: GardenOuting = there15, moves: Boolean = true) {
        far = true
        trip = on
        show(moves)
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
        until("what it takes") { keeper.state.value.run { garden!!.outing!!.games.all { toy -> ready(GardenGame.Kind.of(toy.id)!!) != null } && garden!!.outing!!.things.all { it.id in things } } }
    }
    private fun ComposeUiTest.now(on: GardenOuting) {
        trip = on
        keeper.look()
        until("that is known") { keeper.state.value.garden!!.outing!!.does == on.does }
    }
    private fun ComposeUiTest.words(what: String) = node(what).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
    private fun ComposeUiTest.says(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.signs() = onAllNodesWithTag("$GARDEN_TAG.sign", useUnmergedTree = true)
    private fun ComposeUiTest.sign(words: String) = there("sign.$words")

    /** What there is to be played with it now, by the bubbles that come up as somebody presses it. Null: it cannot be pressed here, or none have come up. */
    private fun ComposeUiTest.offers(): List<String>? {
        if (!there("it") || !inView("it")) return null
        node("it").performClick()
        settle()
        if (visit.card != GardenCard.Home) return null
        bubbles("play")
        return onAllNodes(isABubble, useUnmergedTree = true).fetchSemanticsNodes().takeIf { visit.part == BubblePart.PLAY }.orEmpty().map { it.config[SemanticsProperties.ContentDescription].single() }.drop(1).also { runOnUiThread { visit.close() }; settle() }
    }
    private fun ComposeUiTest.plays(words: String) {
        until("what there is to play") { words in offers().orEmpty() }
        node("it").performClick()
        settle()
        bubbles("play")
        onNodeWithContentDescription(words, useUnmergedTree = true).performClick()
        watch(8_000, words) { there("hand") }
    }
    private val isABubble = SemanticsMatcher("a bubble") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("bubble.") == true }
    private fun ComposeUiTest.ends(most: Long = 40_000) = watch(most, "the end of it") { !there("hand") && !visit.watches }

    // ------------------------------------------------------------ what there is to be played

    @Test
    fun `whoever is with it out there finds all there is to play round it`() = runComposeUiTest {
        away()
        // And nothing of what there is to play at home.
        assertEquals(listOf("Fly its kite", "Roast something sweet", "Skip stones", "Look for treasure"), offers())
        // Only what there is now.
        now(there15.copy(does = "fish", games = listOf(roast)))
        assertEquals(listOf("Roast something sweet"), offers())
        // Where it cannot be seen there is nothing to be played with it.
        press(Key.MoveHome)
        pass(3_000)
        assertFalse(inView("it"))
        assertTrue(there("road"))
    }

    @Test
    fun `there is nothing to play where nothing moves or while it sleeps`() = runComposeUiTest {
        away(moves = false)
        pass(3_000)
        assertEquals(emptyList(), offers())
        assertTrue(inView("it"))
    }

    @Test
    fun `asleep it does not play`() = runComposeUiTest {
        away()
        assertEquals(4, offers()!!.size)
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep", mood = "content", energy = 64))))
        settle()
        assertEquals(emptyList(), offers())
    }

    @Test
    fun `what is not all here yet is not offered and nobody waits long for it`() = runComposeUiTest {
        // Left to chance it can have walked out of view by the time it is pressed again.
        chance = 0.5f
        lacks = setOf("pebble")
        far = true
        trip = there15
        show()
        offers()!!.let { assertTrue("Fly its kite" in it && "Skip stones" !in it, "$it") }
        // From elsewhere they can ask for that all the same.
        visit.play(GardenGame.Kind.STONES)
        pass(20_000)
        assertFalse(there("hand"))
        // It is here now, and by then nobody waits for that any more.
        lacks = emptySet()
        keeper.look()
        until("all of it is here") { keeper.state.value.ready(GardenGame.Kind.STONES) != null }
        pass(3_000)
        assertFalse(there("hand") || visit.watches)
        offers()!!.let { assertTrue("Fly its kite" in it && "Skip stones" in it, "they can play that and something else: $it") }
    }

    @Test
    fun `with large letters no word at the foot is broken in two`() = runComposeUiTest {
        letters = 2f
        away()
        plays("Skip stones")
        for (words in listOf("Throw a stone", "Done")) assertEquals(1, lines(words), words)
        assertTrue(inView("hand") && inView("enough"))
    }

    @Test
    fun `the bubbles somebody has round it are there while the buddy goes out of view`() = runComposeUiTest {
        away(longer)
        press(Key.DirectionLeft)
        watch(24_000, "it is ashore again, and has not set off") { column("it") < 741 }
        tap("it")
        bubbles("play")
        watch(12_000, "it is out there") { !inView("it") }
        pass(500)
        assertTrue("kite" in round(), "${round()}")
        bubble("kite").fetchSemanticsNode().let { assertTrue(it.positionInRoot.x >= 0 && it.positionInRoot.x + it.size.width <= size.width.value, "at the edge where it has gone") }
        bubbles("kite")
        watch(24_000, "they have it") { there("hand") }
        watch(6_000, "it is up") { there("kite") }
        assertTrue(inView("it") && inView("kite"))
    }

    // ------------------------------------------------------------ something sweet

    /** Its fire is a way off. */
    private val farRoast = roast.copy(at = listOf(670, 154), things = roast.things.map { it.copy(at = listOf(642, it.at[1])) })

    @Test
    fun `whoever has had enough on the way to its fire ends that at once and has roasted nothing`() = runComposeUiTest {
        away(there15.copy(games = listOf(farRoast)))
        plays("Roast something sweet")
        assertEquals("Done", words("hand"))
        assertTrue(visit.goesBack && visit.back())
        pass(200)
        assertFalse(there("hand") || visit.watches)
        // With a card open they have something else in hand.
        plays("Roast something sweet")
        visit.show(GardenCard.Home)
        pass(200)
        assertFalse(visit.watches)
        visit.close()
        pass(8_000)
        assertTrue(went.isEmpty(), "$went")
        plays("Roast something sweet")
        watch(6_000, "it holds something over that") { there("mallow") }
        pass(100)
        assertEquals("Take it out", words("hand"))
        tap("hand")
        ends()
        assertEquals("white", went.single().done)
    }

    @Test
    fun `whoever thinks of another game on the way to its fire has roasted nothing either`() = runComposeUiTest {
        away(there15.copy(games = listOf(farRoast, stones)))
        plays("Roast something sweet")
        visit.play(GardenGame.Kind.STONES)
        watch(8_000, "a stone") { there("stone") }
        assertTrue(went.isEmpty(), "$went")
        tap("enough")
        ends()
        assertTrue(went.isEmpty(), "nor thrown any: $went")
    }

    @Test
    fun `whoever cannot see it is told of it by something that is in view`() = runComposeUiTest {
        away()
        plays("Roast something sweet")
        watch(6_000, "that is told") { there("told") }
        assertTrue(canBeHeard("told"))
        press(Key.DirectionLeft)
        assertTrue(canBeHeard("told"), "and wherever they go")
    }

    @Test
    fun `taken out while it is golden it has done it just right`() = runComposeUiTest {
        away()
        plays("Roast something sweet")
        node("it").performClick()
        repeat(4) { mainClock.advanceTimeByFrame() }
        assertEquals(emptyList(), round(), "one thing at a time")
        assertTrue(there("with.fire") && there("with.hearth"), "there is a fire for that")
        watch(6_000, "it holds something over that") { there("mallow") }
        pass(100)
        assertEquals("Take it out", words("hand"))
        assertEquals(740f, column("it"), 1f)
        assertEquals(Color.White, colour(middle("mallow")))
        watch(6_000, "it is golden") { colour(middle("mallow")) == Color(0xFFFFA000) }
        tap("hand")
        assertTrue(sign("Golden") && !there("hand"))
        assertEquals("Golden", node("told").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        ends()
        assertEquals(listOf(GardenPlayed(GardenGame.Kind.ROAST, done = "golden")), went)
        pass(4_000)
        assertFalse(there("with.fire"), "and the fire is out")
        assertTrue("Roast something sweet" in offers()!!, "and once more")
    }

    @Test
    fun `left there it burns and smokes`() = runComposeUiTest {
        away()
        plays("Roast something sweet")
        watch(20_000, "it smokes") { there("smoke") }
        assertEquals(Color.Black, colour(middle("mallow")))
        watch(8_000, "that is told") { sign("Burnt") }
        ends()
        assertEquals("burnt", went.single().done)
    }

    @Test
    fun `whoever presses on its fire holds something over that`() = runComposeUiTest {
        away(fires.copy(at = listOf(760, 154), games = all))
        until("its fire") { there("roast") }
        assertTrue(there("with.stick"))
        tap("roast")
        watch(8_000, "it does") { there("mallow") }
        assertFalse(there("with.stick"), "it has only that in its hand")
        // By hand, on what is over the fire.
        watch(6_000, "it is golden") { colour(middle("mallow")) == Color(0xFFFFA000) }
        node("sweet").performClick()
        ends()
        assertEquals("golden", went.single().done)
        assertEquals(0, pets)
        until("the stick again") { there("with.stick") }
    }

    // ------------------------------------------------------------ stones

    @Test
    fun `a stone that is thrown well hops all of the way and that counts`() = runComposeUiTest {
        away()
        plays("Skip stones")
        watch(6_000, "it holds one") { there("stone") }
        val was = looks()
        // Quick, and flat over the water.
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(60f, 300f)); repeat(6) { moveBy(Offset(30f, -1f), delayMillis = 10) }; up() }
        watch(4_000, "it hops") { there("rings") && sign("1 hop") }
        // No two of them hop alike: the best of all there is, or one less.
        watch(4_000, "and hops") { sign("4 hops") }
        pass(1_000)
        val hops = if (sign("5 hops")) 5 else 4
        assertEquals("$hops hops", node("told").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        assertEquals(was, looks(), 1f, "nothing goes along under a hand that throws")
        assertTrue(went.isEmpty(), "there may be more")
        // And one by the button, or by a key, which has it.
        watch(4_000, "the next one") { there("stone") && !sign("$hops hops") }
        assertTrue(node("hand").fetchSemanticsNode().config[SemanticsProperties.Focused])
        onRoot().performKeyInput { pressKey(Key.Enter) }
        watch(4_000, "that hops too") { sign("1 hop") }
        // Whoever presses once more while that is on its way has the next one thrown as soon as there is one.
        onRoot().performKeyInput { pressKey(Key.Enter) }
        watch(8_000, "it is over the water") { !sign("1 hop") && !there("stone") }
        watch(8_000, "the third one") { sign("1 hop") }
        assertEquals("Done", words("enough"))
        tap("enough")
        ends()
        assertEquals(1, went.size)
        assertTrue(went.single().let { it.kind == GardenGame.Kind.STONES && it.hops!! >= hops })
    }

    @Test
    fun `whoever goes away in the middle of it has played it`() = runComposeUiTest {
        away()
        plays("Skip stones")
        watch(6_000, "it holds one") { there("stone") }
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(60f, 300f)); up() }
        watch(4_000, "it hops") { sign("1 hop") }
        open = false
        settle()
        assertEquals(1, went.size)
        assertFalse(visit.goesBack || visit.watches)
    }

    // ------------------------------------------------------------ a treasure

    @Test
    fun `it digs where they point until it has found what is there`() = runComposeUiTest {
        away()
        plays("Look for treasure")
        assertEquals("Dig here", words("hand"))
        assertTrue(there("mark"))
        val look = looks()
        // From one end of what they see to the other one.
        var column = (look - 46).toInt()
        var holes = 0
        while (!there("chest")) {
            assertTrue(column < look + 56, "it is where they can see it")
            onNodeWithTag(GARDEN_TAG).performTouchInput { down(spot(column, 156)); up() }
            watch(6_000, "it digs") { there("digs") }
            watch(3_000, "it is there") { !there("digs") }
            holes++
            if (!there("chest")) { assertTrue(there("hole.0") && (sign("Cold") || sign("Warm") || sign("Hot")), "$holes") }
            column += 12
        }
        assertFalse(there("hand"))
        watch(3_000, "it opens") { there("shines") }
        assertTrue(sign("There it is"))
        ends()
        assertEquals(listOf(GardenPlayed(GardenGame.Kind.TREASURE)), went)
        assertFalse(there("hole.0") || there("chest"), "and nothing of that is left")
    }

    @Test
    fun `at the end of the ground it digs in all of it is in view`() = runComposeUiTest {
        // It stands to the left of that at first.
        away(there15.copy(at = listOf(640, 154)))
        plays("Look for treasure")
        tap("hand")
        watch(8_000, "it digs") { there("digs") }
        assertTrue(middle("it").x >= 16 * PX, "${middle("it").x}")
        watch(4_000, "it has dug") { there("hole.0") }
        assertTrue(column("hole.0") in 660f..710f, "${column("hole.0")}")
        assertTrue(middle("it").x >= 16 * PX, "${middle("it").x}")
    }

    @Test
    fun `with the keys they go along the ground and dig there`() = runComposeUiTest {
        away()
        plays("Look for treasure")
        val before = looks()
        repeat(3) { onRoot().performKeyInput { pressKey(Key.DirectionRight) } }
        assertEquals(before, looks(), 1f, "the garden stays where it is")
        onRoot().performKeyInput { pressKey(Key.Enter) }
        watch(6_000, "it digs") { there("digs") }
        // Beside where the mark is: that was 44 columns before it, and has gone on 24.
        assertEquals(760f + 44 + 24 - 24, column("it"), 2f)
        // The mark is not on that hole any more, and whoever only presses again has it look somewhere else.
        watch(4_000, "it has dug") { there("hole.0") && !there("digs") }
        if (!there("chest")) {
            onRoot().performKeyInput { pressKey(Key.Enter) }
            watch(6_000, "another one") { there("hole.1") }
            assertTrue(abs(column("hole.1") - column("hole.0")) >= 36, "${column("hole.0")}, ${column("hole.1")}")
        }
        assertTrue(visit.back())
        ends()
        assertTrue(went.isEmpty() || went.single().kind == GardenGame.Kind.TREASURE)
    }

    @Test
    fun `pressed on the sky it digs under that and the next one is somewhere else`() = runComposeUiTest {
        away()
        while (true) {
            plays("Look for treasure")
            onNodeWithTag(GARDEN_TAG).performTouchInput { down(spot(730, 60)); up() }
            watch(8_000, "it digs") { there("digs") }
            watch(4_000, "it has dug") { !there("digs") }
            assertEquals(730f, column("hole.0"), 2f)
            // It may have been there.
            if (!there("chest")) break
            ends()
            watch(8_000, "once more") { !offers().isNullOrEmpty() }
        }
        tap("hand")
        watch(8_000, "another one") { there("hole.1") }
        assertTrue(abs(column("hole.1") - column("hole.0")) >= 36, "${column("hole.0")}, ${column("hole.1")}")
    }

    @Test
    fun `whoever goes on with the keys sees where the mark is and what it digs there`() = runComposeUiTest {
        away()
        plays("Look for treasure")
        // To the very end of where there can be one, which is out of view at first.
        repeat(10) { onRoot().performKeyInput { pressKey(Key.DirectionRight) }; pass(200) }
        pass(700)
        onRoot().performKeyInput { pressKey(Key.Enter) }
        watch(8_000, "it digs") { there("digs") }
        watch(4_000, "it has dug") { there("hole.0") && !there("digs") }
        assertEquals(840f, column("hole.0"), 2f)
        assertTrue(inView("hole.0") && inView("it"), "${looks()}")
    }

    @Test
    fun `in a window of another size it digs where they press`() = runComposeUiTest {
        away()
        plays("Look for treasure")
        // It is so low that all of it is drawn smaller.
        size = DpSize(360.dp, 300.dp)
        pass(1_500)
        // Beside the buttons at the foot.
        val at = Offset(40f, feet("it") - 4)
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(at); up() }
        watch(8_000, "it digs") { there("digs") }
        watch(4_000, "it has dug") { there("hole.0") }
        assertEquals(at.x, middle("hole.0").x, 8f)
    }

    // ------------------------------------------------------------ the kite

    @Test
    fun `in a wider window the kite goes as far as they see by then`() = runComposeUiTest {
        away()
        plays("Fly its kite")
        pass(2_000)
        size = DpSize(840.dp, 480.dp)
        pass(1_000)
        val (goal, was) = looks(840) + 100 to looks(840)
        node("string").performMouseInput { moveTo(Offset(100f, 380f)); moveTo(Offset(420f + 300, 380f)) }
        pass(3_000)
        assertTrue(column("kite") > goal - 12, "$goal, ${column("kite")}, $was")
    }

    @Test
    fun `its kite is up while it hops and whoever presses on it has the string`() = runComposeUiTest {
        away(flies)
        until("its kite") { there("with.flying") && there("flying") }
        node("it").performClick()
        pass(200)
        assertEquals(1, pets)
        assertTrue(there("with.flying"), "it holds on to that")
        runOnUiThread { visit.back() }
        pass(2_000)
        tap("flying")
        watch(8_000, "they have it") { there("hand") && there("kite") }
        assertFalse(there("with.flying"), "there is only one")
        assertEquals("Give it back", words("hand"))
        pass(3_000)
        val before = column("kite")
        assertTrue(before in 735f..785f, "it flies in the middle of what they see: $before")
        // The cursor is the hand: whoever lets it down pulls the kite in.
        node("string").performMouseInput { moveTo(Offset(330f, 330f)) }
        pass(2_500)
        assertTrue(column("kite") > before + 20, "$before, ${column("kite")}")
        assertTrue(abs(column("it") - column("kite")) < 40, "and it runs along underneath")
        val high = middle("kite").y
        node("string").performMouseInput { moveTo(Offset(330f, 470f)) }
        pass(2_000)
        assertTrue(middle("kite").y > high + 30)
        tap("hand")
        ends()
        assertEquals(listOf(GardenPlayed(GardenGame.Kind.KITE)), went)
        pass(6_000)
        assertTrue(there("with.flying"), "it goes on with that by itself")
    }

    @Test
    fun `a cursor that only lies where the bubble was has not taken the string yet`() = runComposeUiTest {
        away()
        tap("it")
        bubbles("play")
        val cursor = bubble("kite").fetchSemanticsNode().boundsInRoot.center
        bubbles("kite")
        watch(8_000, "it is theirs") { there("hand") }
        pass(3_000)
        val before = middle("kite")
        assertTrue(column("kite") in 735f..785f, "it flies in the middle of what they see: ${column("kite")}")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveBy(Offset(-2f, 0f)) }
        pass(2_500)
        // It swings: as far as the cursor on one side.
        watch(12_000, "$cursor: $before, and then ${middle("kite")}") { abs(middle("kite").x - cursor.x) < 10 && before.x - middle("kite").x > 30 }
    }

    @Test
    fun `a finger has the string and the garden stays where it is`() = runComposeUiTest {
        away()
        plays("Fly its kite")
        pass(3_000)
        val (was, kite) = looks() to column("kite")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(120f, 400f)); repeat(10) { moveBy(Offset(14f, 0f), delayMillis = 20) } }
        pass(2_500)
        assertEquals(was, looks(), 1f)
        assertTrue(column("kite") > kite + 10, "$kite, ${column("kite")}")
        onNodeWithTag(GARDEN_TAG).performTouchInput { up() }
        // With the arrow keys as well.
        val there = column("kite")
        repeat(4) { onRoot().performKeyInput { pressKey(Key.DirectionLeft) } }
        pass(2_500)
        assertTrue(column("kite") < there - 30)
        assertEquals(was, looks(), 1f)
        // One step back gives it back.
        assertTrue(visit.goesBack)
        visit.back()
        ends()
        assertEquals(1, went.size)
    }

    // ------------------------------------------------------------ what it does by itself

    @Test
    fun `on its board it goes out and comes in on a wave`() = runComposeUiTest {
        away(surfs)
        until("its board") { there("with.surfboard") }
        assertFalse(there("with.wave"))
        watch(10_000, "it is out there") { column("it") > 799 }
        assertEquals(column("it"), column("with.surfboard"), 1.5f)
        watch(4_000, "a wave") { there("with.wave") }
        val far = column("it") - column("with.wave")
        pass(1_500)
        assertEquals(far, column("it") - column("with.wave"), 1f, "it goes along with that")
        assertEquals(12f, far, 1.5f, "it comes in from the right, and that is on its left")
        assertTrue(column("it") in 742f..798f)
    }

    @Test
    fun `where there is no room for all of its way they go along with it until they go somewhere themselves`() = runComposeUiTest {
        away(surfs)
        assertEquals(740f, looks(), 2f)
        watch(12_000, "it is out there", look = { assertTrue(abs(looks() - column("it")) < 12, "${looks()}, ${column("it")}") }) { column("it") > 798 }
        press(Key.DirectionLeft)
        val at = looks()
        pass(10_000)
        assertEquals(at, looks(), 1f)
    }

    @Test
    fun `where there is room for it all of its way is in view and nothing goes along`() = runComposeUiTest {
        size = DpSize(840.dp, 480.dp)
        away(surfs)
        val at = looks(840)
        assertTrue(at in 750f..780f, "in the middle of that: $at")
        var (least, most) = 1_000f to 0f
        watch(18_000, "it has been out there and back", look = { column("it").let { least = minOf(least, it); most = maxOf(most, it) }; assertEquals(at, looks(840), 0.5f) }) { most > 799 && column("it") < 741 }
    }

    @Test
    fun `it has its board until it is ashore whatever it does after that`() = runComposeUiTest {
        away(surfs)
        watch(12_000, "it is out there") { column("it") > 780 }
        now(there15.copy(does = "paint", at = listOf(700, 156), right = true, things = listOf(GardenWith("easel", listOf(716, 154), sheet = "easel"))))
        assertTrue(there("with.surfboard") && !there("with.easel"))
        var least = 1_000f
        watch(14_000, "it is ashore", look = { if (there("with.surfboard")) least = minOf(least, column("it")) }) { !there("with.surfboard") }
        assertEquals(740f, least, 1f)
        until("what it has there") { there("with.easel") }
        watch(8_000, "it is at that") { abs(column("it") - 700) < 1 }
    }

    @Test
    fun `whoever would like to play waits until it is ashore and is told so`() = runComposeUiTest {
        away(surfs)
        watch(12_000, "it is out there") { column("it") > 760 }
        visit.play(GardenGame.Kind.ROAST)
        watch(3_000, "that is told") { there("soon") }
        assertTrue(says("As soon as it is back"))
        assertFalse(there("hand"))
        watch(16_000, "and then it begins") { there("hand") }
        assertFalse(there("soon"))
        watch(6_000, "and it is at that") { there("mallow") }
    }

    @Test
    fun `whoever waits for a game with it pets it with a press, and the game comes`() = runComposeUiTest {
        away(surfs)
        watch(12_000, "it is out there") { column("it") > 760 }
        visit.play(GardenGame.Kind.ROAST)
        watch(3_000, "it is waited for") { there("soon") && inView("it") }
        val before = pets
        node("it").performClick()
        pass(60)
        assertEquals(before + 1 to null, pets to visit.card)
        assertEquals(emptyList(), round(), "nothing comes up between them and what they wait for")
        assertTrue(there("soon"), "and it is still waited for")
        watch(16_000, "it begins") { there("hand") }
    }

    /** The same with a longer way out than half of what they see. */
    private val longer = surfs.copy(way = surfs.way.map { if (it.at[0] == 800) it.copy(at = listOf(840, 142)) else it })

    @Test
    fun `whoever has been taken to it goes along with it from then on`() = runComposeUiTest {
        away(longer)
        press(Key.MoveHome)
        watch(4_000, "the button") { there("road") && words("road") == "To Skaii" }
        tap("road")
        watch(4_000, "they see it") { inView("it") }
        pass(1_000)
        var most = 0f
        watch(24_000, "it has been out there and back", look = { most = maxOf(most, column("it")); assertTrue(inView("it"), "${looks()}, ${column("it")}") }) { most > 838 && column("it") < 741 }
    }

    @Test
    fun `whoever reads of a day at home is not taken away from that by its ride`() = runComposeUiTest {
        days = (0..9).map { GardenDay("2025-12-${10 + it}", "busy", turns = 3.0) }
        away(longer)
        watch(12_000, "it sets off") { column("it") > 745 }
        visit.show(GardenCard.Day(days[2].day))
        // As long as the way home takes.
        pass(2_000)
        val at = looks()
        assertTrue(at < 200, "$at")
        pass(12_000)
        assertEquals(at, looks(), 1f)
        // They have gone there: it is there for them when they go back.
        tap("card.close")
        pass(12_000)
        assertEquals(at, looks(), 1f)
    }

    @Test
    fun `whoever looks at something out there sees that until they have closed it`() = runComposeUiTest {
        finds = listOf(GardenFind(n = 1, find = "shell", name = "a shell", to = "sea", day = "2025-12-23", generation = 3, by = "Skaii", placed = true))
        lies = 748 to 157
        away(longer)
        watch(12_000, "it sets off") { column("it") > 745 }
        visit.show(GardenCard.Find(1))
        settle()
        val at = looks()
        pass(10_000)
        assertEquals(at, looks(), 1f)
        tap("card.close")
        watch(12_000, "they are with it again") { abs(looks() - column("it")) < 6 }
    }

    /** Where they throw stones is out of view for whoever sees it on its board. */
    private val further = surfs.copy(games = listOf(stones.copy(at = listOf(610, 154), hops = listOf(624, 636, 646, 654, 660).map { listOf(it, 145) })))

    @Test
    fun `from its ride they are taken to where that is played and back again with it`() = runComposeUiTest {
        roamsThere = listOf(600, 860)
        away(further)
        watch(12_000, "it is out there") { column("it") > 780 }
        visit.play(GardenGame.Kind.STONES)
        watch(3_000, "that is told") { there("soon") }
        watch(16_000, "it is ashore", look = { assertTrue(inView("it"), "they see it until then: ${looks()}, ${column("it")}") }) { !there("soon") }
        watch(6_000, "it begins") { there("hand") }
        watch(6_000, "it holds one") { there("stone") }
        assertTrue(inView("stone") && inView("it"), "${looks()}")
        assertEquals(635f, looks(), 3f, "all of that is in view")
        tap("enough")
        ends()
        watch(8_000, "it is on its way back", look = { assertTrue(inView("it"), "${looks()}, ${column("it")}") }) { column("it") > 730 }
        watch(20_000, "it is out there again", look = { assertTrue(inView("it"), "${looks()}, ${column("it")}") }) { column("it") > 795 }
    }

    @Test
    fun `where there is room for all of its way that is in view again after a game`() = comesBack(listOf(600, 860))

    /** From there it is a long way back, on which the view goes along with it by itself. */
    @Test
    fun `and so it is after a game that is far from where it lives there`() = comesBack(roamsThere)

    private fun comesBack(where: List<Int>) = runComposeUiTest {
        size = DpSize(560.dp, 480.dp)
        roamsThere = where
        away(further)
        assertEquals(770f, looks(560), 3f)
        visit.play(GardenGame.Kind.STONES)
        watch(20_000, "it holds one") { there("stone") }
        assertEquals(635f, looks(560), 3f)
        tap("enough")
        ends()
        watch(30_000, "it is out there again") { column("it") > 780 }
        assertEquals(770f, looks(560), 3f)
        // Whoever goes somewhere themselves stays there.
        press(Key.DirectionLeft)
        val at = looks(560)
        pass(12_000)
        assertEquals(at, looks(560), 1f)
    }

    @Test
    fun `whoever has walked on while it was on its way back stays there`() = runComposeUiTest {
        away(further)
        visit.play(GardenGame.Kind.STONES)
        watch(30_000, "it holds one") { there("stone") }
        tap("enough")
        ends()
        press(Key.DirectionLeft)
        val at = looks()
        pass(12_000)
        assertEquals(at, looks(), 1f)
    }

    /** Where it throws stones is far to the left of where it flies its kite. */
    private val spread = there15.copy(games = listOf(kite, roast, stones.copy(at = listOf(610, 154), hops = listOf(624, 636, 646, 654, 660).map { listOf(it, 145) })))

    @Test
    fun `whoever would like to play something else while it is on its way back sees that as well`() = runComposeUiTest {
        away(spread)
        for (wait in listOf(0L, 90, 400)) {
            plays("Fly its kite")
            pass(1_500)
            node("string").performMouseInput { moveTo(Offset(350f, 250f)) }
            pass(4_000)
            tap("hand")
            ends()
            pass(wait)
            visit.play(GardenGame.Kind.STONES)
            watch(40_000, "it begins") { there("hand") }
            assertEquals(635f, looks(), 3f, "$wait ms after the end of the last one")
            watch(20_000, "a stone") { there("stone") }
            assertTrue(inView("it") && inView("stone"))
            tap("enough")
            ends()
            pass(200)
            visit.play(GardenGame.Kind.KITE)
            watch(40_000, "and back again") { there("hand") }
            assertTrue(inView("it") || abs(looks() - 760f) < 4, "${looks()}, ${column("it")}")
            tap("hand")
            ends()
        }
    }

    @Test
    fun `what was as good as over begins again when they ask for the same`() = runComposeUiTest {
        away()
        plays("Roast something sweet")
        watch(20_000, "over the fire") { there("sweet") }
        pass(1_000)
        tap("hand")
        assertFalse(there("hand"))
        visit.play(GardenGame.Kind.ROAST)
        watch(20_000, "once more") { there("hand") }
        assertEquals(listOf(GardenGame.Kind.ROAST), went.map { it.kind })
    }

    /** They are at home, and would like to throw stones by the sea: the view is on its way there. */
    private fun ComposeUiTest.sets() {
        away(spread)
        press(Key.MoveHome)
        assertEquals(60f, looks(), 1f)
        visit.play(GardenGame.Kind.STONES)
        // Slowly at first.
        pass(300)
        assertTrue(looks() in 62f..600f, "${looks()}")
    }

    @Test
    fun `a finger on the way there keeps nobody from what they wished for`() = runComposeUiTest {
        sets()
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(150f, 200f)) }
        pass(80)
        onNodeWithTag(GARDEN_TAG).performTouchInput { up() }
        watch(20_000, "it begins") { there("hand") }
        assertEquals(635f, looks(), 3f)
    }

    @Test
    fun `whoever flicks on through the garden is not pulled back by it, and has thought better of it`() = runComposeUiTest {
        sets()
        watch(3_000, "halfway") { looks() > 300f }
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(60f, 200f)); repeat(6) { moveBy(Offset(40f, 0f), delayMillis = 8) }; up() }
        var before = looks()
        repeat(40) { pass(50); looks().let { now -> assertTrue(now <= before + 1f, "$now after $before"); before = now } }
        assertTrue(before < 200f, "that far: $before")
        nothingBegins()
        assertEquals(before, looks(), 1f)
    }

    @Test
    fun `whoever goes on pulling at the garden has thought better of it`() = runComposeUiTest {
        sets()
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(150f, 200f)) }
        repeat(20) {
            onNodeWithTag(GARDEN_TAG).performTouchInput { moveBy(Offset(if (it % 2 == 0) 30f else -30f, 0f)) }
            pass(100)
        }
        onNodeWithTag(GARDEN_TAG).performTouchInput { up() }
        val at = looks()
        nothingBegins()
        assertEquals(at, looks(), 40f)
    }

    @Test
    fun `a finger on what is said over the garden pulls at that`() = runComposeUiTest {
        away()
        until("it is said where it is") { there("today") }
        val at = looks()
        val on = node("today").fetchSemanticsNode().boundsInRoot
        assertTrue(on.height >= 24)
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(on.center); repeat(6) { moveBy(Offset(15f, 0f)); advanceEventTime(16) }; up() }
        pass(1_000)
        assertTrue(looks() < at - 15, "$at, then ${looks()}")
    }

    // ------------------------------------------------------------ while they write somewhere else

    @Test
    fun `a game that is over by itself leaves the keyboard with whoever writes over it`() = runComposeUiTest {
        away()
        plays("Fly its kite")
        writes = true
        pass(300)
        assertTrue(writes())
        watch(60_000, "it is over by itself", look = { assertTrue(writes()) }) { !there("hand") }
        pass(3_000)
        assertTrue(writes())
    }

    @Test
    fun `and so does one that begins then`() = runComposeUiTest {
        waits()
        writes = true
        pass(300)
        assertTrue(writes())
        watch(20_000, "it begins") { there("hand") }
        pass(1_000)
        assertTrue(writes())
        // Whoever comes back to the garden has it on what can be pressed there.
        writes = false
        pass(300)
        onNodeWithTag(GARDEN_TAG).performMouseInput { click(Offset(150f, 12f)) }
        pass(300)
        watch(20_000, "a stone") { there("stone") }
    }

    // ------------------------------------------------------------ a phone that is turned

    @Test
    fun `what they wished for waits on while their phone is turned`() = runComposeUiTest {
        waits()
        turns(DpSize(640.dp, 360.dp))
        watch(30_000, "it begins") { there("hand") }
        assertTrue(inView("it"))
        assertTrue(visit.watches)
    }

    @Test
    fun `whoever goes along with it still does so with their phone turned`() = runComposeUiTest {
        roamsThere = listOf(600, 860)
        away(further)
        // All of its way has room there, and has none here.
        watch(12_000, "it is out there") { column("it") > 790 }
        assertTrue(inView("it"))
        turns(DpSize(640.dp, 360.dp))
        watch(20_000, "it is out there again") { column("it") > 797 }
        turns(DpSize(300.dp, 640.dp))
        pass(1_500)
        assertTrue(inView("it"), "${looks(300)}, ${column("it")}")
    }

    /** It is out on its board, and they would like to throw stones once it is back. */
    private fun ComposeUiTest.waits() {
        roamsThere = listOf(600, 860)
        away(further)
        watch(12_000, "it is out there") { column("it") > 760 }
        visit.play(GardenGame.Kind.STONES)
        watch(3_000, "that is told") { there("soon") }
    }
    private fun ComposeUiTest.nothingBegins() {
        repeat(40) { pass(500); assertFalse(there("hand"), "after ${it / 2} s") }
        assertFalse(there("soon"))
    }

    @Test
    fun `whoever goes home while a game waits does not want that any more`() = runComposeUiTest {
        waits()
        tap("road")
        pass(1_500)
        assertTrue(inView("silo"))
        assertFalse(there("soon"))
        nothingBegins()
        assertTrue(inView("silo"))
    }

    @Test
    fun `nor does whoever has gone as far by themselves`() = runComposeUiTest {
        waits()
        press(Key.MoveHome)
        assertEquals(60f, looks(), 1f)
        nothingBegins()
        assertEquals(60f, looks(), 1f)
    }

    @Test
    fun `whoever only looks about meanwhile is taken there all the same`() = runComposeUiTest {
        waits()
        press(Key.DirectionLeft)
        watch(20_000, "it begins") { there("hand") }
        watch(8_000, "a stone") { there("stone") }
        assertTrue(inView("stone") && inView("it"))
    }

    @Test
    fun `one step back takes it back`() = runComposeUiTest {
        waits()
        assertTrue(visit.goesBack)
        assertTrue(visit.back())
        assertFalse(visit.goesBack)
        pass(200)
        assertTrue(!there("soon") && !offers().isNullOrEmpty())
        nothingBegins()
        assertTrue(inView("it"))
    }

    @Test
    fun `with large letters what waits takes no more than two lines`() = runComposeUiTest {
        letters = 2f
        waits()
        assertTrue(lines("As soon as it is back") <= 2, "${lines("As soon as it is back")}")
        press(Key.MoveHome)
        bubbles()
        for (words in listOf("Its things", "Treat", "More")) assertEquals(1, lines(words), words)
    }

    @Test
    fun `a game that was about to begin when all of it stood still leaves no buttons there`() = runComposeUiTest {
        away(there15.copy(games = listOf(treasure.copy(area = listOf(listOf(700, 152), listOf(790, 160))))))
        for (ms in listOf(20L, 60L, 100L, 140L, 180L, 220L, 260L, 300L, 340L)) {
            watch(8_000, "once more") { !offers().isNullOrEmpty() }
            // They are taken there first.
            press(Key.DirectionLeft)
            visit.play(GardenGame.Kind.TREASURE)
            pass(ms)
            playing.value = false
            pass(1_500)
            playing.value = true
            pass(3_000)
            assertEquals(visit.watches, there("hand"), "after $ms ms")
            if (visit.goesBack) visit.back()
            ends()
            pass(1_000)
            assertFalse(visit.goesBack, "after $ms ms")
        }
    }

    @Test
    fun `where nothing moves it stands on the shore with its board`() = runComposeUiTest {
        away(surfs, moves = false)
        until("its board") { there("with.surfboard") }
        assertEquals(740f, column("it"), 1f)
        pass(5_000)
        assertEquals(740f, column("it"), 1f)
        assertFalse(there("with.wave"))
    }

    @Test
    fun `from its menu at home they come to where it is and play that`() = runComposeUiTest {
        far = true
        trip = there15
        visit.play(GardenGame.Kind.STONES)
        show()
        watch(12_000, "it begins") { there("hand") }
        watch(6_000, "it holds one") { there("stone") && inView("stone") }
        assertTrue(inView("it"))
    }

    @Test
    fun `a storm ends whatever they play and nothing is left of that`() = runComposeUiTest {
        away()
        plays("Look for treasure")
        pass(1_000)
        trip = there15.copy(does = "inside", inside = true, games = emptyList())
        keeper.look()
        until("it is in its hut") { keeper.state.value.garden!!.outing!!.inside && !there("it") }
        pass(1_000)
        assertFalse(visit.watches || there("hand") || there("mark") || offers() != null)
        now(there15.copy(does = "fish"))
        until("it is out again") { !offers().isNullOrEmpty() }
    }

    // ------------------------------------------------------------ its guitar

    private class Player : TunePlayer {
        val played = CopyOnWriteArrayList<ShortArray>()
        @Volatile var stopped = 0
        override fun play(samples: ShortArray): TuneRun { played += samples; return object : TuneRun { override fun heard() = 0; override fun stop() { stopped++ } } }
    }

    @Test
    fun `a press on its guitar lets them hear that tune on its strings`() = runComposeUiTest {
        val player = Player()
        visit = visits(player)
        away(there15.copy(does = "guitar", things = listOf(GardenWith("guitar", listOf(760, 152), front = true, sheet = "guitar")), tune = "t0"))
        until("its guitar") { there("guitar") }
        tap("guitar")
        until("its tune") { player.played.size == 1 }
        assertEquals(TuneSound.samples(listOf(TuneBar(0, 4, 60), TuneBar(8, 4, 64)), TuneVoice.GUITAR).toList(), player.played.single().toList())
        assertEquals("t0", visit.tunes!!.on)
        assertEquals(0, pets)
        tap("guitar")
        until("it is quiet") { visit.tunes!!.on == null }
    }

    /** The column in the middle of what they see. */
    private fun ComposeUiTest.looks(wide: Int = WIDE): Float = 140 + (wide / 2f - left("silo")) / pixel()
}
