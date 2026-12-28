package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.center
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyEgg
import com.silencelen.huginn.data.BuddyHush
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyTreat
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.steps
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

/**
 * The buddy's section, painted from sheets the server really drew (`resources/buddy`).
 *
 * Set `BUDDY_SHOTS=<dir>` to also write each state as a PNG, for looking at.
 */
@OptIn(ExperimentalTestApi::class)
class BuddySectionTest {
    private val t = 1_800_000_000_000L
    private val shots = System.getenv("BUDDY_SHOTS")?.let(::File)

    private fun sheet(name: String): BuddySheet = Json { ignoreUnknownKeys = true }
        .decodeFromString(javaClass.getResource("/buddy/$name.json")!!.readText())

    private val view = BuddyView(
        hatched = true,
        buddy = Buddy(name = "Skaii", generation = 1, stage = "grown", mood = BuddyMood(pose = "idle", mood = "content", energy = 64)),
    )
    private val home = BuddyState(available = true, view = view, sheet = sheet("idle"))
    private val withEgg = home.copy(view = view.copy(canHatch = true, egg = BuddyEgg(t)), egg = sheet("egg"))
    /** So much is under its feet: they are on that, and not on the edge of the window. */
    private val FLOOR = 8.dp

    /** The longest line the daemon keeps. */
    private val longLine = "Two prompts have waited nine minutes, the rain has not stopped, and I have eaten all of the crumbs you left me"

    private val seen = MutableStateFlow(true)
    private val unseen = MutableStateFlow(false)
    /** What the pane is painted with, and what was handed to the shell's tip. */
    private var ground = Color.Unspecified
    private val tips = mutableListOf<String>()
    private var talks by mutableStateOf(true)
    /** What was answered to what it would like to make. */
    private val ideas = mutableListOf<Boolean>()
    /** How often they went to what waits in the garden, and whether there is one to go to. */
    private var walks = 0
    private var garden by mutableStateOf(true)

    private fun ComposeUiTest.show(state: () -> BuddyState, playing: StateFlow<Boolean> = unseen, width: Int = 320, onPet: () -> Unit = {}, onHatch: () -> Unit = {}, onNotNow: (() -> Unit)? = null, onActed: (Long) -> Unit = {}) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                ground = MaterialTheme.colorScheme.background
                // The root surface hands its child the whole window; the outer box lets the pane be itself.
                Box {
                    Box(Modifier.width(width.dp).background(ground).testTag("pane")) {
                        BuddySection(
                            state(), t, playing, onPet = onPet, onHatch = onHatch, onNotNow = onNotNow, onActed = onActed, talks = talks, onIdea = { ideas += it },
                            onGarden = { walks++; Unit }.takeIf { garden },
                            tip = { text, content -> tips += text; content() },
                        )
                    }
                }
            }
        }
        mainClock.advanceTimeByFrame()
    }

    private fun argb(c: Color) =
        (0xFF shl 24) or ((c.red * 255 + .5f).toInt() shl 16) or ((c.green * 255 + .5f).toInt() shl 8) or (c.blue * 255 + .5f).toInt()

    /** The buddy itself, as it is on screen now. */
    private fun ComposeUiTest.looks(): List<Int> {
        val map = onNodeWithTag("$BUDDY_SECTION_TAG.pet").captureToImage().toPixelMap()
        return List(map.width * map.height) { argb(map[it % map.width, it / map.width]) }
    }

    private fun ComposeUiTest.shot(name: String) {
        shots?.let { it.mkdirs(); ImageIO.write(onNodeWithTag("pane").captureToImage().toAwtImage(), "png", File(it, "$name.png")) }
    }

    @Test
    fun `the picture on screen is the server's, every pixel three by three`() = runComposeUiTest {
        show({ home })
        val shown = onNodeWithTag("$BUDDY_SECTION_TAG.pet").captureToImage().toPixelMap()
        assertEquals(96, shown.width)
        val drawn = home.sheet!!.pixels(home.sheet!!.steps(BuddyClips.NOW).first().frame)
        assertTrue(drawn.count { it != 0 } in 200..900, "a picture with a creature in it, and air around it")
        // Its last row is empty, and hangs below the pane: its feet are on the edge.
        for (y in 0 until 31) for (x in 0 until 32) {
            val want = drawn[y * 32 + x].takeIf { it != 0 } ?: argb(ground)
            for (dy in 0 until 3) for (dx in 0 until 3) assertEquals(want, argb(shown[x * 3 + dx, y * 3 + dy]), "picture pixel $x,$y")
        }
        shot("calm")
    }

    @Test
    fun `it moves while it can be seen, and stands still while it cannot`() = runComposeUiTest {
        val playing = MutableStateFlow(true)
        show({ home }, playing = playing)
        fun poses(): Set<List<Int>> = (1..40).map { mainClock.advanceTimeBy(100); looks() }.toSet()
        assertTrue(poses().size > 1)
        // Nothing is drawn anew to say that the window is hidden.
        playing.value = false
        mainClock.advanceTimeBy(home.sheet!!.steps(BuddyClips.NOW).maxOf { it.ms } + 50)
        assertEquals(1, poses().size)
        playing.value = true
        assertTrue(poses().size > 1)
    }

    @Test
    fun `what it does once is over at once when nobody can see it`() = runComposeUiTest {
        val ended = mutableListOf<Long>()
        val playing = MutableStateFlow(true)
        var state by mutableStateOf(home.copy(act = BuddyAct(3, BuddyClips.PETTED, home.sheet!!)))
        show({ state }, playing = playing, onActed = { ended += it; state = state.copy(act = null) })
        mainClock.advanceTimeByFrame()
        assertEquals(emptyList(), ended)
        playing.value = false
        mainClock.advanceTimeBy(home.sheet!!.steps(BuddyClips.PETTED).maxOf { it.ms } + 50)
        assertEquals(listOf(3L), ended)
        state = state.copy(act = BuddyAct(4, BuddyClips.PETTED, home.sheet!!))
        mainClock.advanceTimeBy(50)
        assertEquals(listOf(3L, 4L), ended)
    }

    @Test
    fun `a new pose arriving while it is petted does not start the clip over`() = runComposeUiTest {
        val ended = mutableListOf<Long>()
        val idle = home.sheet!!
        var state by mutableStateOf(home.copy(act = BuddyAct(7, BuddyClips.PETTED, idle)))
        show({ state }, playing = seen, onActed = { ended += it; state = state.copy(act = null) })
        val whole = idle.steps(BuddyClips.PETTED).sumOf { it.ms }
        mainClock.advanceTimeBy(whole / 2)
        state = state.copy(sheet = sheet("waiting"))
        mainClock.advanceTimeBy(whole / 2 + 200)
        assertEquals(listOf(7L), ended)
    }

    @Test
    fun `two sheets under one name do not bring the painter down`() = runComposeUiTest {
        fun odd(pictures: Int, clip: String) = BuddySheet(
            palette = mapOf("r" to "#cc2200"), frames = List(pictures) { List(32) { "r".repeat(32) } },
            clips = mapOf(clip to listOf(listOf(pictures - 1.0, 500.0))),
        )
        var state by mutableStateOf(BuddyState(available = true, view = BuddyView(canHatch = true), egg = odd(1, BuddyClips.WAITING)))
        show({ state })
        state = BuddyState(available = true, view = view, sheet = odd(5, BuddyClips.NOW))
        mainClock.advanceTimeByFrame()
        onNodeWithTag("pane").captureToImage()
        state = state.copy(sheet = odd(1, BuddyClips.NOW))
        mainClock.advanceTimeByFrame()
        onNodeWithTag("pane").captureToImage()
    }

    @Test
    fun `in the narrowest panel both answers to the egg can be pressed, and an old one's egg makes room`() = runComposeUiTest {
        var pressed = 0
        var state by mutableStateOf(BuddyState(available = true, view = BuddyView(canHatch = true), egg = sheet("egg")))
        show({ state }, width = 220, onHatch = { pressed++ }, onNotNow = { pressed += 10 })
        val pane = onNodeWithTag("pane").getUnclippedBoundsInRoot()
        for (button in listOf("hatch", "notNow")) {
            val at = onNodeWithTag("$BUDDY_SECTION_TAG.$button").getUnclippedBoundsInRoot()
            assertTrue(at.left >= pane.left && at.right <= pane.right && at.top >= pane.top && at.bottom <= pane.bottom, "$button: $at in $pane")
            assertTrue(at.width >= 60.dp, "$button is ${at.width} wide")
            onNodeWithTag("$BUDDY_SECTION_TAG.$button").performClick()
        }
        assertEquals(11, pressed)
        shot("narrow-egg")
        state = withEgg
        mainClock.advanceTimeByFrame()
        // Its picture has no room here, so that an egg is what would hatch is said in words.
        onAllNodesWithTag("$BUDDY_SECTION_TAG.egg").assertCountEquals(0)
        onNodeWithText("An egg is waiting").assertExists()
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").assertExists()
        shot("narrow-old-with-egg")
    }

    @Test
    fun `an old buddy whose picture did not come is not shown as the egg it laid`() = runComposeUiTest {
        var state by mutableStateOf(withEgg.copy(sheet = null))
        show({ state })
        onAllNodesWithTag(BUDDY_SECTION_TAG).assertCountEquals(0)
        onAllNodesWithTag("$BUDDY_SECTION_TAG.hatch").assertCountEquals(0)
        state = withEgg
        mainClock.advanceTimeByFrame()
        onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextEquals("Skaii")
    }

    @Test
    fun `an old buddy with an egg says more in little more room, and its news is not left out for that`() = runComposeUiTest {
        var state by mutableStateOf(withEgg)
        show({ state })
        onNode(hasContentDescription("An egg is waiting")).assertExists()
        val quiet = onNodeWithTag("pane").getUnclippedBoundsInRoot().height
        state = withEgg.copy(view = withEgg.view!!.copy(lines = listOf(BuddyLine(1, t - 1000, longLine))))
        repeat(3) { mainClock.advanceTimeByFrame() }
        val talking = onNodeWithTag("pane").getUnclippedBoundsInRoot().height
        assertTrue(quiet <= FLOOR + 112.dp && talking <= FLOOR + 168.dp, "quiet $quiet, talking $talking")
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").assertExists()
        onNodeWithTag("$BUDDY_SECTION_TAG.said").assertTextEquals(longLine)
        assertEquals(emptyList(), cut(), "all of it is there to read")
        shot("old-with-egg-talking")
        val state0 = "$BUDDY_SECTION_TAG.state"
        onAllNodesWithTag(state0).assertCountEquals(0)
        val talk = state.view!!
        for ((news, words) in listOf(
            talk.copy(treat = BuddyTreat(1, "meal", "cooking", t - 5000)) to "making something…",
            talk.copy(treat = BuddyTreat(1, "meal", "failed", t - 9000, t - 1000)) to "made nothing this time",
            talk.copy(buddy = talk.buddy!!.copy(mood = BuddyMood(pose = "waiting", mood = "waiting", sign = 2))) to "2 prompts waiting",
        )) {
            state = withEgg.copy(view = news)
            repeat(3) { mainClock.advanceTimeByFrame() }
            onNodeWithTag(state0).assertTextEquals(words)
        }
    }

    @Test
    fun `what there is no room for is whole for whoever points at it, and a treat that made nothing says why to whoever points at it`() = runComposeUiTest {
        val work = BuddyWork("w1", "postcard", "The Long Winter of the Forgotten Lighthouse Keeper and Their Cat, Who Never Once Complained of It", "travel-museum")
        var state by mutableStateOf(BuddyState())
        show({ state })
        /** What a pointer can ask for, once [view] is on screen. */
        fun toAsk(view: BuddyView): List<String> {
            state = BuddyState()
            mainClock.advanceTimeByFrame()
            tips.clear()
            state = home.copy(view = view)
            repeat(3) { mainClock.advanceTimeByFrame() }
            return tips.filter { it.isNotEmpty() }.distinct()
        }
        assertEquals(listOf("made a postcard: ${work.title}"), toAsk(view.copy(treat = BuddyTreat(1, "feast", "done", t - 9000, t - 1000, work))))
        onNodeWithTag("$BUDDY_SECTION_TAG.state").assertTextEquals("made a postcard")
        assertEquals(emptyList(), cut())
        assertEquals(emptyList(), toAsk(view.copy(treat = BuddyTreat(1, "feast", "done", t - 9000, t - 1000, work.copy(title = "The Long Winter")))))
        onNodeWithTag("$BUDDY_SECTION_TAG.state").assertTextEquals("made a postcard: The Long Winter")
        assertEquals(emptyList(), cut())
        shot("made")
        assertEquals(
            listOf("made nothing this time: it took too long"),
            toAsk(view.copy(treat = BuddyTreat(2, "snack", "failed", t - 9000, t - 1000, error = "it took too long"))),
        )
        onNodeWithText("made nothing this time").assertExists()
        onNode(hasContentDescription("made nothing this time: it took too long")).assertExists()
        assertEquals(emptyList(), toAsk(view.copy(buddy = view.buddy!!.copy(name = "Bartholomew the Exceedingly Fluffy"))))
        onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextEquals("Bartholomew the Exceedingly Fluffy")
        assertEquals(emptyList(), cut())
        assertEquals(emptyList(), toAsk(view), "all of it is there to read")
    }

    @Test
    fun `what it would like to make stays in its bubble with two answers, but for what is news`() = runComposeUiTest {
        val idea = BuddyIdea(7, t - 5 * 3_600_000, "I would like to paint our house by night.", "snack")
        val asked = BuddyLine(3, idea.at, idea.text)
        var state by mutableStateOf(home.copy(view = view.copy(idea = idea, lines = listOf(asked))))
        show({ state })
        fun said() = onAllNodesWithTag("$BUDDY_SECTION_TAG.said", useUnmergedTree = true).fetchSemanticsNodes().map { n -> n.config[SemanticsProperties.Text].single().text }
        fun answers() = listOf("idea", "notNow").map { onAllNodesWithTag("$BUDDY_SECTION_TAG.$it").fetchSemanticsNodes().size }
        assertEquals(listOf(idea.text) to listOf(1, 1), said() to answers())
        // Whoever presses in the moment it comes up has meant something else.
        onNodeWithTag("$BUDDY_SECTION_TAG.idea").performClick()
        assertEquals(emptyList(), ideas.toList())
        mainClock.advanceTimeBy(700)
        onNodeWithTag("$BUDDY_SECTION_TAG.idea").performClick()
        onNodeWithTag("$BUDDY_SECTION_TAG.notNow").performClick()
        assertEquals(listOf(true, false), ideas.toList())
        // It has just said something else: that is not what somebody would say yes to.
        state = state.copy(view = state.view!!.copy(lines = listOf(asked, BuddyLine(4, t - 60_000, "All green."))))
        mainClock.advanceTimeByFrame()
        assertEquals(listOf("All green.") to listOf(0, 0), said() to answers())
        state = state.copy(view = state.view!!.copy(lines = listOf(asked, BuddyLine(4, t - 3_600_000, "All green."))))
        mainClock.advanceTimeByFrame()
        assertEquals(listOf(idea.text) to listOf(1, 1), said() to answers())
        // An egg that can hatch has its answers there, and where its words are hidden there are none.
        state = state.copy(view = state.view!!.copy(canHatch = true, egg = BuddyEgg(t)), egg = sheet("egg"))
        mainClock.advanceTimeByFrame()
        assertEquals(emptyList<String>() to listOf(0, 0), said() to answers())
        // It asks nothing in its sleep, nor while it is to be quiet.
        for (quiet in listOf(view.copy(hush = BuddyHush(t + 60_000)), view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))) {
            state = home.copy(view = quiet.copy(idea = idea, lines = listOf(asked)))
            mainClock.advanceTimeByFrame()
            assertEquals(emptyList<String>() to listOf(0, 0), said() to answers())
        }
        state = home.copy(view = view.copy(idea = idea, lines = listOf(asked.copy(at = t))))
        talks = false
        mainClock.advanceTimeByFrame()
        assertEquals(emptyList<String>() to listOf(0, 0), said() to answers())
    }

    @Test
    fun `what waits for them in the garden is said there, and a press on that goes to it`() = runComposeUiTest {
        var state by mutableStateOf(home)
        show({ state }, width = 200)
        fun row() = onAllNodesWithTag("$BUDDY_SECTION_TAG.garden").fetchSemanticsNodes().size
        assertEquals(0, row())
        for ((waits, words) in listOf(BuddyView.PARTY to "There is a party in the garden", BuddyView.GOODBYE to "An old one waits in the garden to say goodbye")) {
            state = home.copy(view = view.copy(waits = waits))
            mainClock.advanceTimeByFrame()
            onNodeWithTag("$BUDDY_SECTION_TAG.garden").assertTextEquals(words)
            val (pane, row) = listOf("pane", "$BUDDY_SECTION_TAG.garden").map { onNodeWithTag(it).getUnclippedBoundsInRoot() }
            assertTrue(row.left >= pane.left && row.right <= pane.right && row.bottom <= pane.bottom, "$row in $pane")
            shot("waits-$waits")
        }
        onNodeWithTag("$BUDDY_SECTION_TAG.garden").performClick()
        assertEquals(1, walks)
        // One that this client does not know, and a server without a garden.
        state = home.copy(view = view.copy(waits = "a parade"))
        mainClock.advanceTimeByFrame()
        assertEquals(0, row())
        state = home.copy(view = view.copy(waits = BuddyView.PARTY))
        garden = false
        mainClock.advanceTimeByFrame()
        assertEquals(0, row())
    }

    @Test
    fun `while it is on a trip the panel says where it is, and leads there`() = runComposeUiTest {
        var state by mutableStateOf(home)
        show({ state }, width = 200)
        state = home.copy(view = view.copy(outing = BuddyOuting(seq = 1, to = "sea", phase = "there", does = "fish", right = true)))
        mainClock.advanceTimeByFrame()
        fun says(name: String, state: String?) {
            onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextEquals(name)
            if (state == null) onNodeWithTag("$BUDDY_SECTION_TAG.state").assertDoesNotExist() else onNodeWithTag("$BUDDY_SECTION_TAG.state").assertTextEquals(state)
            val (pane, words) = listOf("pane", "$BUDDY_SECTION_TAG." + if (state == null) "name" else "state").map { onNodeWithTag(it).getUnclippedBoundsInRoot() }
            assertTrue(words.left >= pane.left && words.right <= pane.right, "$words in $pane")
        }
        says("Skaii", "by the sea, fishing")
        onNodeWithTag("pane").performMouseInput { moveTo(center) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        // There is no room for more here. In a panel as it opens there is.
        says("Skaii is by the sea, fishing", null)
        assertTrue("64% of the plan is left." in tips, "whoever points at that finds it")
        shot("trip")
        state = home.copy(view = view.copy(waits = BuddyView.LEAVING, outing = BuddyOuting(seq = 2, to = "mountains", phase = "packed")))
        mainClock.advanceTimeByFrame()
        onNodeWithTag("$BUDDY_SECTION_TAG.garden").assertTextEquals("It is about to go to the mountains")
        onNodeWithTag("$BUDDY_SECTION_TAG.garden").performClick()
        assertEquals(1, walks)
    }

    @Test
    fun `what it asks is there to read to its end, however narrow the panel is`() = runComposeUiTest {
        val long = "I would like to write a long letter to all those who ever lived here, and to hang it up in the library beside the door."
        show({ home.copy(view = view.copy(idea = BuddyIdea(7, t, long, "snack"), lines = listOf(BuddyLine(3, t, long)))) }, width = 240)
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(emptyList(), tips.filter { it.isNotEmpty() }, "nothing of it is cut")
    }

    @Test
    fun `whoever leaves the page has seen the end of what it did once`() = runComposeUiTest {
        val ended = mutableListOf<Long>()
        var here by mutableStateOf(true)
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                if (here) BuddySection(home.copy(act = BuddyAct(5, BuddyClips.PETTED, home.sheet!!)), t, seen, onPet = {}, onHatch = {}, onActed = { ended += it })
            }
        }
        mainClock.advanceTimeByFrame()
        assertEquals(emptyList(), ended)
        here = false
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertEquals(listOf(5L), ended)
    }

    @Test
    fun `a press by hand leaves the keyboard where it was, and the keyboard can walk to it and press it`() = runComposeUiTest {
        var pets = 0
        var frame = Color.Unspecified
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                frame = MaterialTheme.colorScheme.primary
                Column(Modifier.width(320.dp)) {
                    BasicTextField("a message being written", {}, Modifier.testTag("message"), singleLine = true)
                    BuddySection(home, t, unseen, onPet = { pets++ }, onHatch = {}, onActed = {})
                }
            }
        }
        /** Whether the frame is there, on all four sides of the buddy. */
        fun framed(): List<Boolean> {
            mainClock.advanceTimeByFrame()
            val shown = onNodeWithTag(BUDDY_SECTION_TAG).captureToImage().toPixelMap()
            val top = shown.height - 96
            return listOf(48 to top, 48 to shown.height - 1, 0 to top + 48, 95 to top + 48).map { (x, y) -> argb(shown[x, y]) == argb(frame) }
        }
        val message = onNodeWithTag("message")
        val buddy = onNodeWithTag("$BUDDY_SECTION_TAG.pet")
        mainClock.advanceTimeByFrame()
        message.performMouseInput { click() }
        buddy.performMouseInput { click() }
        assertEquals(1, pets)
        assertEquals(List(4) { false }, framed())
        message.assertIsFocused()
        // The other button opens the menu, and is no pet.
        buddy.performMouseInput { rightClick() }
        assertEquals(1, pets)

        message.performKeyInput { pressKey(Key.Tab) }
        assertEquals(List(4) { true }, framed())
        buddy.assertIsFocused()
        message.assertIsNotFocused()
        buddy.performKeyInput { pressKey(Key.Enter) }
        buddy.performKeyInput { pressKey(Key.Spacebar) }
        assertEquals(3, pets)
    }

    @Test
    fun `however long the line and however narrow the panel, what is above it stays in place or nearly so`() {
        val line = longLine
        assertEquals(110, line.length)
        for (width in listOf(320, 220)) runComposeUiTest {
            tips.clear()
            var state by mutableStateOf(home)
            show({ state }, width = width)
            assertEquals(FLOOR + 104.dp, onNodeWithTag("pane").getUnclippedBoundsInRoot().height, "quiet, at $width")
            state = home.copy(view = view.copy(lines = listOf(BuddyLine(1, t - 1000, "Hello."))))
            mainClock.advanceTimeByFrame()
            assertEquals(FLOOR + 104.dp, onNodeWithTag("pane").getUnclippedBoundsInRoot().height, "a short line, at $width")
            assertEquals("", tips.last(), "all of it is there to read")
            state = home.copy(view = view.copy(lines = listOf(BuddyLine(2, t - 1000, line))))
            repeat(3) { mainClock.advanceTimeByFrame() }
            val height = onNodeWithTag("pane").getUnclippedBoundsInRoot().height
            assertTrue(height <= FLOOR + if (width == 320) 160.dp else 184.dp, "$height at $width")
            onNodeWithTag("$BUDDY_SECTION_TAG.said").assertTextEquals(line)
            // Whole in the narrowest panel as well.
            assertEquals("" to emptyList(), tips.last() to cut(), "at $width")
            shot("long-line-$width")
        }
    }

    @Test
    fun `nothing is drawn before there is a picture`() = runComposeUiTest {
        var state by mutableStateOf(BuddyState())
        show({ state })
        onAllNodesWithTag(BUDDY_SECTION_TAG).assertCountEquals(0)
        state = BuddyState(available = true, view = view)
        mainClock.advanceTimeByFrame()
        onAllNodesWithTag(BUDDY_SECTION_TAG).assertCountEquals(0)
        state = home
        mainClock.advanceTimeByFrame()
        onAllNodesWithTag(BUDDY_SECTION_TAG).assertCountEquals(1)
    }

    @Test
    fun `a press pets it, and the answer plays once`() = runComposeUiTest {
        var pets = 0
        val ended = mutableListOf<Long>()
        var state by mutableStateOf(home)
        show({ state }, playing = seen, onPet = { pets++ }, onActed = { ended += it; state = state.copy(act = null) })
        onNodeWithTag("$BUDDY_SECTION_TAG.pet").performClick()
        assertEquals(1, pets)
        val once = home.sheet!!.steps(BuddyClips.PETTED).sumOf { it.ms }
        state = home.copy(act = BuddyAct(7, BuddyClips.PETTED, home.sheet!!))
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(once - 100)
        assertEquals(emptyList(), ended)
        mainClock.advanceTimeBy(300)
        assertEquals(listOf(7L), ended)
        // Then it goes on with what it was doing, for as long as anyone looks.
        mainClock.advanceTimeBy(60_000)
        assertEquals(listOf(7L), ended)
    }

    @Test
    fun `an egg offers itself, opens, and only then has a name`() = runComposeUiTest {
        var hatched = 0
        var notNow = 0
        val egg = BuddyState(available = true, view = BuddyView(canHatch = true), egg = sheet("egg"))
        var state by mutableStateOf(egg)
        show({ state }, onHatch = { hatched++ }, onNotNow = { notNow++ })
        shot("egg")
        onNode(hasContentDescription("An egg")).assertExists()
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").performClick()
        onNodeWithTag("$BUDDY_SECTION_TAG.notNow").performClick()
        assertEquals(listOf(1, 1), listOf(hatched, notNow))
        onAllNodesWithTag("$BUDDY_SECTION_TAG.pet").assertCountEquals(0)

        state = home.copy(act = BuddyAct(1, BuddyClips.HATCHING, egg.egg!!))
        mainClock.advanceTimeByFrame()
        onAllNodesWithTag("$BUDDY_SECTION_TAG.hatch").assertCountEquals(0)
        onAllNodesWithTag("$BUDDY_SECTION_TAG.pet").assertCountEquals(0)
        // Who it is comes after the shell.
        onAllNodesWithTag("$BUDDY_SECTION_TAG.name").assertCountEquals(0)
        shot("hatching")
        state = state.copy(act = null)
        mainClock.advanceTimeByFrame()
        // Whoever has just pressed that is pointing at it still, and is told how it is.
        onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextContains("Skaii", substring = true)
    }

    @Test
    fun `what it says, what it makes, and an old one's egg`() = runComposeUiTest {
        var state by mutableStateOf(home.copy(view = view.copy(lines = listOf(BuddyLine(1, t - 1000, "Two prompts have waited nine minutes. I could wave at you, if it helps.")))))
        show({ state }, onHatch = {})
        onNodeWithTag("$BUDDY_SECTION_TAG.said").assertExists()
        shot("talking")
        state = home.copy(view = view.copy(treat = BuddyTreat(1, "feast", "cooking", t)))
        mainClock.advanceTimeByFrame()
        onNodeWithText("making something…").assertExists()
        shot("cooking")
        state = withEgg
        mainClock.advanceTimeByFrame()
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").assertExists()
        onNodeWithTag("$BUDDY_SECTION_TAG.name").assertExists()
        onNodeWithTag("$BUDDY_SECTION_TAG.egg").assertExists()
        shot("old-with-egg")
        val waiting = view.buddy!!.copy(mood = BuddyMood(pose = "waiting", mood = "waiting", energy = 64, sign = 2, popOut = true))
        state = home.copy(view = view.copy(buddy = waiting), sheet = sheet("waiting"))
        mainClock.advanceTimeByFrame()
        onNodeWithText("2 prompts waiting").assertExists()
        shot("waiting")
    }

    /** The words that are not there to their end. */
    private fun ComposeUiTest.cut(): List<String> = onAllNodes(SemanticsMatcher("words") { SemanticsActions.GetTextLayoutResult in it.config }, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
        val all = mutableListOf<TextLayoutResult>().also { node.config[SemanticsActions.GetTextLayoutResult].action!!(it) }
        node.config[SemanticsProperties.Text].single().text
            // Not hasVisualOverflow: that says yes to words that fit.
            .takeIf { all.any { on -> on.didOverflowHeight || (0 until on.lineCount).any { line -> on.isLineEllipsized(line) || on.getLineRight(line) > on.size.width + 1 } } }
    }
    private fun ComposeUiTest.words(of: String): String? = onAllNodesWithTag("$BUDDY_SECTION_TAG.$of").fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.Text)?.single()?.text

    @Test
    fun `it is as high in a wide list as in a narrow one, and as high while somebody points at it, and nothing in it is cut off`() {
        val states = mapOf(
            "calm" to view, "full" to feels("tired", "context-full"), "a long name" to view.copy(buddy = view.buddy!!.copy(name = "Wauvimiraldo", mood = view.buddy!!.mood!!.copy(why = "context-full"))),
            "a trip" to view.copy(outing = BuddyOuting(seq = 1, to = "mountains", phase = "there", does = "fish")),
            "made" to view.copy(treat = BuddyTreat(1, "feast", "done", t - 9000, t - 1000, BuddyWork("w1", "postcard", "The Long Winter of the Forgotten Lighthouse Keeper and Their Cat, Who Never Once Complained of It", "travel-museum"))),
        )
        var width by mutableStateOf(220)
        runComposeUiTest {
            var state by mutableStateOf(home)
            mainClock.autoAdvance = false
            setContent {
                HuginnTheme(darkTheme = true, rootSurface = true) { Box { Box(Modifier.width(width.dp).testTag("pane")) { BuddySection(state, t, unseen, onPet = {}, onHatch = {}, onActed = {}) } } }
            }
            for ((what, its) in states) for (wide in listOf(220, 236, 260, 280, 300, 320, 360, 440, 560)) for (pointed in listOf(false, true)) {
                width = wide
                state = home.copy(view = its)
                onNodeWithTag("pane").performMouseInput { moveTo(if (pointed) center else Offset(center.x, -40f)) }
                repeat(3) { mainClock.advanceTimeByFrame() }
                val at = "$what, $wide wide, ${if (pointed) "pointed at" else "alone"}"
                assertEquals(FLOOR + 104.dp, onNodeWithTag("pane").getUnclippedBoundsInRoot().height, at)
                assertEquals(emptyList(), cut(), at)
                val name = words("name")!!
                assertTrue(name.startsWith(its.buddy!!.name) && (!pointed || name.length > its.buddy!!.name.length + 4), "$at: $name")
                // What there is room for in a list as it is to begin with is there.
                if (wide >= 320 && pointed && what != "made") assertTrue(words("state") != null, at)
            }
        }
    }
    private fun feels(mood: String, why: String) = view.copy(buddy = view.buddy!!.copy(mood = view.buddy!!.mood!!.copy(mood = mood, why = why)))

    @Test
    fun `with letters twice as large nothing moves either as somebody points at it`() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                HuginnTheme(darkTheme = true, rootSurface = true) { Box { Box(Modifier.width(260.dp).testTag("pane")) { BuddySection(home.copy(view = feels("worried", "context-full")), t, unseen, onPet = {}, onHatch = {}, onActed = {}) } } }
            }
        }
        val heights = listOf(-40f, 40f, -40f).map { y ->
            onNodeWithTag("pane").performMouseInput { moveTo(Offset(center.x, y)) }
            repeat(3) { mainClock.advanceTimeByFrame() }
            assertEquals(emptyList(), cut())
            onNodeWithTag("pane").getUnclippedBoundsInRoot().height to words("name")
        }
        assertEquals(1, heights.map { it.first }.distinct().size, "$heights")
        assertEquals(listOf("Skaii", "Skaii is worried", "Skaii"), heights.map { it.second })
    }

    @Test
    fun `what it says stands beside it where there is room for that, and else over it, and never over its head`() = runComposeUiTest {
        var width by mutableStateOf(320)
        var words by mutableStateOf("Hello.")
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                Box { Box(Modifier.width(width.dp).testTag("pane")) { BuddySection(home.copy(view = view.copy(lines = listOf(BuddyLine(1, t - 1000, words)))), t, unseen, onPet = {}, onHatch = {}, onActed = {}) } }
            }
        }
        val sheet = home.sheet!!
        for (wide in listOf(220, 260, 320, 440)) for (line in listOf("Hello.", "Seven commits today, and it is not even noon.", longLine)) {
            width = wide
            words = line
            repeat(3) { mainClock.advanceTimeByFrame() }
            val (said, pet) = listOf("said", "pet").map { onNodeWithTag("$BUDDY_SECTION_TAG.$it").fetchSemanticsNode().boundsInRoot }
            val at = "$wide wide, ${line.length} letters"
            assertEquals(emptyList(), cut(), at)
            // The topmost row of it that is drawn at all.
            val head = pet.top + sheet.extent(BuddyClips.NOW)!!.top * 3
            assertTrue(said.left >= pet.right || said.bottom <= head, "$at: $said, its head is at $head")
            assertTrue(said.left >= 0f && said.right <= wide, at)
            if (line == "Hello.") assertTrue(said.left >= pet.right, at)
        }
    }
}
