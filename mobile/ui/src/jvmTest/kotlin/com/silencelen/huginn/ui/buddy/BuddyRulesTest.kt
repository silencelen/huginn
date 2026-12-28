package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddySettings
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.settings.Surface
import com.silencelen.huginn.ui.BuddyNow
import com.silencelen.huginn.ui.BuddyRuleWords
import com.silencelen.huginn.ui.BuddyTownWords
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.system.PhoneRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The sheet of how the buddy lives with somebody: on a page, and over an app.
 *
 * Set `BUDDY_SHOTS=<dir>` to also write each picture as a PNG, for looking at.
 */
@OptIn(ExperimentalTestApi::class)
class BuddyRulesTest {
    private val keeper = BuddyKeeper(HuginnClient({ "" }, { "" }), "desktop") { 0 }
    @Suppress("UNCHECKED_CAST")
    private val says = BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(keeper) as MutableStateFlow<BuddyState>
    private val long = BuddyPlace("San Francisco", area = "California", country = "United States")
    private fun lives(family: String = "f1", place: BuddyPlace? = null) = BuddyState(available = true, view = BuddyView(family = family, hatched = true, buddy = Buddy("Skaii"), settings = BuddySettings(place = place, zone = "Etc/UTC")))
    init { says.value = lives() }

    private var closed = 0
    private val rules = BuddyRules(keeper, onClosed = { closed++ })

    /** What is on it, as an app has it. */
    private val on = mutableStateMapOf("shown" to true, "walks" to true, "tells" to true, "sounds" to false)
    private var can by mutableStateOf(true)
    private var sought by mutableStateOf<String?>(null)
    private var still by mutableStateOf(true)
    private var dark by mutableStateOf(true)
    private var towns = 0
    private val pressed = mutableListOf<String>()

    @Composable
    private fun Sheet(phone: Boolean, away: (() -> Unit)? = null) = BuddyRulesPaper(still, away = away) {
        val surface = if (phone) Surface.PHONE else Surface.DESKTOP
        @Composable
        fun Rule(id: String, name: String, line: String, whyNot: String? = null) = BuddyRule(id, name, line, on.getValue(id), { pressed += id; on[id] = it }, still, whyNot = whyNot, sought = sought == id)
        BuddyRuleScope(SettingScope.DEVICE, surface)
        Rule("shown", if (phone) BuddyRuleWords.IN_APP else BuddyRuleWords.IN_WINDOW, BuddyRuleWords.inWindow(on.getValue("shown")))
        Rule("walks", BuddyRuleWords.WALKS, BuddyRuleWords.walks(on.getValue("walks")))
        Rule("tells", BuddyRuleWords.TELLS, BuddyRuleWords.tells(on.getValue("tells")), NOT_NOW.takeIf { !can })
        Rule("sounds", BuddyRuleWords.SOUNDS, BuddyRuleWords.sounds(on.getValue("sounds"), phone))
        BuddyRuleScope(SettingScope.SERVER, surface)
        BuddyTownRow("town", says.value, onOpen = { towns++ })
    }

    private fun on(wide: Int, tall: Int, large: Float = 1f, dots: Float = 2f, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(Size(wide * dots, tall * dots), Density(dots, large)) { mainClock.autoAdvance = false; block() }

    private fun SkikoComposeUiTest.pass(ms: Long = 100) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    /** On a page of the settings, which is what can be scrolled there. */
    private fun SkikoComposeUiTest.page(phone: Boolean = false) {
        setContent {
            HuginnTheme(darkTheme = dark, rowMetrics = if (phone) PhoneRowMetrics else DesktopRowMetrics, rootSurface = true) {
                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { Sheet(phone) }
            }
        }
        pass()
    }

    private var living by mutableStateOf(true)
    /** Over an app, which has one thing in it to press. */
    private fun SkikoComposeUiTest.world(phone: Boolean = false) {
        setContent {
            HuginnTheme(darkTheme = dark, rowMetrics = if (phone) PhoneRowMetrics else DesktopRowMetrics, rootSurface = true) {
                Box(Modifier.fillMaxSize().background(WORLD)) { Box(Modifier.size(60.dp, 48.dp).testTag("app").clickable { rules.show() }) }
                BuddyRulesOver(rules, living) { Sheet(phone, away = rules::close) }
            }
        }
        pass()
    }

    private fun SkikoComposeUiTest.open() { runOnUiThread { rules.show() }; pass(500) }
    private fun SkikoComposeUiTest.node(tag: String) = onNodeWithTag(tag, useUnmergedTree = true)
    private fun SkikoComposeUiTest.switch(id: String) = onNode(isToggleable() and hasAnyAncestor(hasTestTag(id)))
    private fun SkikoComposeUiTest.there(tag: String = RULES_TAG) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.at(tag: String): Rect = node(tag).fetchSemanticsNode().let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }
    private fun SkikoComposeUiTest.seen(tag: String): PixelMap = node(tag).captureToImage().toPixelMap()

    private fun SkikoComposeUiTest.shot(name: String) {
        val to = System.getenv("BUDDY_SHOTS")?.let(::File) ?: return
        to.mkdirs()
        val roots = onAllNodes(isRoot())
        val n = roots.fetchSemanticsNodes().size
        ImageIO.write(roots[n - 1].captureToImage().toAwtImage(), "png", File(to, "$name.png"))
    }

    /** How many of the dots of a row's end are the green of what is so. */
    private fun SkikoComposeUiTest.green(id: String): Int = seen(id).let { p -> (0 until p.width).sumOf { x -> (0 until p.height).count { y -> p[x, y].near(SO) } } }
    private fun Color.near(other: Color, by: Float = 0.03f) = abs(red - other.red) < by && abs(green - other.green) < by && abs(blue - other.blue) < by

    /** What keeps some words from being read, all of them and none broken. Null: nothing does. */
    private fun SkikoComposeUiTest.flaw(words: String): String? {
        val l = mutableListOf<TextLayoutResult>().also { onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
        return when {
            l.multiParagraph.didExceedMaxLines || l.getLineEnd(l.lineCount - 1) < words.length || l.multiParagraph.height > l.size.height + 1 -> "\"$words\" is cut"
            (1 until l.lineCount).any { !words[l.getLineStart(it) - 1].isWhitespace() } -> "\"$words\" is broken within a word"
            else -> null
        }
    }

    // ------------------------------------------------------------ a row

    @Test
    fun `each row is a switch that says how it is, and the mark at its end is green when it is so`() = on(500, 700) {
        page()
        assertEquals(listOf(ToggleableState.On, ToggleableState.Off), listOf("walks", "sounds").map { switch(it).fetchSemanticsNode().config[SemanticsProperties.ToggleableState] })
        assertEquals(Role.Switch, switch("walks").fetchSemanticsNode().config[SemanticsProperties.Role])
        // Whoever has it read to them hears its name, and what that means now.
        assertEquals(listOf(BuddyRuleWords.WALKS, BuddyRuleWords.walks(true)), switch("walks").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
        assertTrue(green("walks") > 300 && green("sounds") == 0, "${green("walks")} ${green("sounds")}")
        node("sounds").performTouchInput { click() }
        pass()
        node("walks").performTouchInput { click() }
        pass()
        assertEquals(mapOf("shown" to true, "walks" to false, "tells" to true, "sounds" to true), on.toMap())
        assertTrue(green("walks") == 0 && green("sounds") > 300, "${green("walks")} ${green("sounds")}")
        assertTrue(BuddyRuleWords.walks(false) in switch("walks").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
        shot("page")
    }

    @Test
    fun `it is pressed anywhere along it, and tall enough for a thumb`() {
        for (phone in listOf(false, true)) on(360, 700) {
            page(phone)
            for (row in listOf("shown", "walks", "tells", "sounds", "town")) assertTrue(at(row).height >= 48 * 2 && at(row).width == at(RULES_TAG).width, "$row ${at(row)} on ${at(RULES_TAG)}")
            pressed.clear()
            for (x in listOf(0.01f, 0.5f, 0.99f)) node("walks").performTouchInput { click(Offset(width * x, height / 2f)) }
            for (y in listOf(0.04f, 0.96f)) node("walks").performTouchInput { click(Offset(width / 2f, height * y)) }
            assertEquals(List(5) { "walks" }, pressed)
            val was = towns
            for (x in listOf(0.01f, 0.99f)) node("town").performTouchInput { click(Offset(width * x, height / 2f)) }
            assertEquals(was + 2, towns)
        }
    }

    @Test
    fun `what cannot be changed now is faint and takes no press, and why is as plain as everything else`() = on(500, 700) {
        page()
        fun ink(words: String) = onNodeWithText(words, useUnmergedTree = true).captureToImage().toPixelMap().let { p -> (0 until p.width).minOf { x -> (0 until p.height).minOf { y -> p[x, y].let { it.red + it.green + it.blue } } } }
        val plain = ink(BuddyRuleWords.TELLS)
        val said = ink(BuddyRuleWords.tells(on = true))
        can = false
        pass()
        switch("tells").assertIsNotEnabled()
        assertTrue(ink(BuddyRuleWords.TELLS) > plain + 0.6f, "$plain ${ink(BuddyRuleWords.TELLS)}")
        assertEquals(said, ink(NOT_NOW), 0.05f)
        assertEquals(0, green("tells"))
        node("tells").performTouchInput { click() }
        pass()
        assertEquals(emptyList(), pressed)
        assertEquals(true, on["tells"])
        shot("page-faint")
    }

    @Test
    fun `what is off for now is not marked as on, and says so to whoever has it read to them`() = on(500, 700) {
        page()
        fun hears() = switch("tells").fetchSemanticsNode().config
        assertEquals(ToggleableState.On, hears()[SemanticsProperties.ToggleableState])
        can = false
        pass(1_000)
        assertEquals(ToggleableState.Off, hears()[SemanticsProperties.ToggleableState])
        assertTrue(SemanticsProperties.Disabled in hears())
        assertEquals(listOf(BuddyRuleWords.TELLS, NOT_NOW), hears()[SemanticsProperties.Text].map { it.text })
        // It is as it was once it can be again.
        can = true
        pass(1_000)
        assertEquals(ToggleableState.On to true, hears()[SemanticsProperties.ToggleableState] to (green("tells") > 300))
    }

    @Test
    fun `the row somebody has searched for stands out from the others`() = on(500, 700) {
        page()
        fun under(row: String) = seen(row).let { it[it.width / 2, it.height - 8] }
        assertEquals(under("shown"), under("walks"))
        sought = "walks"
        pass()
        assertNotEquals(under("shown"), under("walks"))
        shot("page-sought")
    }

    @Test
    fun `the mark moves as it changes, and does not where nothing is to move`() {
        fun between(still: Boolean): Set<Int> {
            this.still = still
            on["sounds"] = false
            val seen = mutableSetOf<Int>()
            on(500, 700) {
                page()
                on["sounds"] = true
                repeat(60) { mainClock.advanceTimeByFrame(); seen += green("sounds") }
            }
            return seen
        }
        assertTrue(between(still = false).size > 4)
        assertEquals(2, (between(still = true) + 0).size, "not there, and there")
    }

    // ------------------------------------------------------------ the paper

    @Test
    fun `it is the same cream paper by day and by night, with corners in steps`() {
        val seen = listOf(true, false).map { night ->
            dark = night
            var p: PixelMap? = null
            on(500, 700) { page(); p = seen(RULES_TAG); shot(if (night) "page-dark" else "page-light") }
            p!!
        }
        val (night, day) = seen
        assertEquals(night.width to night.height, day.width to day.height)
        for (x in 0 until night.width step 3) for (y in 24 until night.height - 24 step 3) assertEquals(night[x, y], day[x, y], "$x $y")
        val paper = night[60, 14]
        assertEquals(Color(0xFFFFF8E6), paper)
        // One step of six dp is out of each corner, and what is under it is seen there.
        for ((x, y) in listOf(4 to 4, night.width - 5 to 4)) assertNotEquals(paper, night[x, y])
        assertEquals(paper, night[16, 16])
    }

    @Test
    fun `on each paper all of it can be read, also narrow, in large letters and with a long name`() {
        says.value = lives(place = long)
        for (phone in listOf(false, true)) for ((wide, large) in listOf(320 to 1f, 320 to 1.5f, 412 to 1.5f, 900 to 1f)) on(wide, 1100, large) {
            page(phone)
            val words = listOf(BuddyRuleWords.TITLE, BuddyRuleWords.TELLS, BuddyRuleWords.tells(on = true), BuddyRuleWords.WALKS, BuddyRuleWords.sounds(false, phone), BuddyTownWords.TITLE, BuddyTownWords.WITH, "San Francisco, California")
            assertEquals(emptyList(), words.mapNotNull { flaw(it) }, "$wide dp, letters $large")
            assertTrue(at(RULES_TAG).width <= 660 * 2 && at(RULES_TAG).left >= 0, "${at(RULES_TAG)}")
            shot("page-$wide-$large${if (phone) "-phone" else ""}")
        }
    }

    // ------------------------------------------------------------ over an app

    @Test
    fun `it comes up over the app, and a press beside it, its button or Escape puts it away, but none on it`() = on(700, 800) {
        world()
        assertTrue(!there())
        fun escape() { onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }; pass(200) }
        for ((n, away) in listOf<() -> Unit>({ node("$RULES_TAG.away").performTouchInput { click() } }, { node("$RULES_TAG.beside").performTouchInput { click(Offset(12f, 12f)) } }, ::escape).withIndex()) {
            open()
            assertTrue(there(), "$n")
            node(RULES_TAG).performTouchInput { click(Offset(width / 2f, 20f)) }
            pass()
            assertTrue(there(), "$n: that was on it")
            if (n == 0) shot("world")
            away()
            pass(200)
            assertTrue(!there() && !rules.open, "$n")
            assertEquals(n + 1, closed)
        }
        assertEquals(emptyList(), pressed)
    }

    @Test
    fun `it comes up by growing a little, and is there at once where nothing is to move`() = on(700, 800) {
        still = false
        world()
        runOnUiThread { rules.show() }
        // Seen from beside it: how far from the edge of the window the paper begins, as soon as it is more than a shimmer.
        fun begins() = node("$RULES_TAG.beside").captureToImage().toPixelMap().let { p -> (0 until p.width).firstOrNull { x -> p[x, p.height / 2].red > 0.35f } }
        val seen = mutableListOf<Int?>()
        repeat(40) { mainClock.advanceTimeByFrame(); if (there()) seen += begins() }
        val began = seen.dropWhile { it == null }
        assertTrue(began.first()!! > began.last()!! + 10 && began.distinct().size > 3, "$seen")
        runOnUiThread { rules.close() }
        pass()
        still = true
        runOnUiThread { rules.show() }
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(began.last(), begins())
    }

    @Test
    fun `it goes with the buddy when that is hidden, and when there is another one`() = on(700, 800) {
        world()
        open()
        living = false
        pass(200)
        assertTrue(!there() && !rules.open)
        // Hidden already, it is the way back.
        open()
        assertTrue(there())
        living = true
        pass(200)
        assertTrue(there())
        says.value = lives("f2")
        pass(200)
        assertTrue(!there() && !rules.open)
        assertEquals(2, closed)
        open()
        assertTrue(there(), "that of the other one")
    }

    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    @Test
    fun `whoever has a keyboard walks down its rows, changes them, and is back where they were after it`() = on(700, 800) {
        PlatformContext.Empty.inputModeManager.requestInputMode(InputMode.Keyboard)
        world()
        node("app").requestFocus()
        pass()
        onNodeWithTag("app").performKeyInput { pressKey(Key.Enter) }
        pass(500)
        // What had the keyboard before it has it still in the window under it.
        fun focused() = onAllNodes(isFocused(), useUnmergedTree = true).let { it[it.fetchSemanticsNodes().size - 1] }
        fun press(key: Key) { focused().performKeyInput { pressKey(key) }; pass() }
        val met = mutableListOf<String?>()
        repeat(6) {
            press(Key.DirectionDown)
            met += generateSequence(focused().fetchSemanticsNode()) { it.parent }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }
        }
        assertEquals(listOf<String?>("$RULES_TAG.away", "shown", "walks", "tells", "sounds", "town"), met)
        shot("world-keyboard")
        press(Key.Enter)
        assertEquals(1, towns)
        press(Key.DirectionUp)
        press(Key.Spacebar)
        assertEquals(true, on["sounds"])
        switch("sounds").assertIsFocused()
        press(Key.Escape)
        pass(200)
        assertTrue(!there())
        onNodeWithTag("app").assertIsFocused()
        press(Key.Enter)
        assertTrue(rules.open, "and that takes a key again")
    }

    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    @Test
    fun `a keyboard comes to a row that is off for now as well, and changes nothing there`() = on(700, 800) {
        PlatformContext.Empty.inputModeManager.requestInputMode(InputMode.Keyboard)
        can = false
        world()
        open()
        fun focused() = onAllNodes(isFocused(), useUnmergedTree = true).let { it[it.fetchSemanticsNodes().size - 1] }
        fun press(key: Key) { focused().performKeyInput { pressKey(key) }; pass() }
        val met = mutableListOf<String?>()
        repeat(6) {
            press(Key.DirectionDown)
            val tag = generateSequence(focused().fetchSemanticsNode()) { it.parent }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }
            met += tag
            if (tag == "tells") { shot("world-keyboard-faint"); press(Key.Spacebar); press(Key.Enter) }
        }
        assertEquals(listOf<String?>("$RULES_TAG.away", "shown", "walks", "tells", "sounds", "town"), met)
        assertEquals(emptyList(), pressed)
        assertEquals(true, on["tells"])
    }

    @Test
    fun `on a phone on its side it is scrolled, and fades where there is more`() = on(740, 320) {
        world(phone = true)
        open()
        val sheet = at(RULES_TAG)
        assertTrue(sheet.height <= (320 - 24) * 2 && sheet.top >= 24, "$sheet")
        // The darkest of what is written at its foot, of which nothing but a breath is left there.
        fun foot() = seen(RULES_TAG).let { p -> (24 until p.width - 24).minOf { x -> (8..14).minOf { y -> p[x, p.height - y].blue } } }
        assertTrue(at("town").bottom > sheet.bottom, "there is more of it")
        shot("world-side")
        assertTrue(foot() > 0.75f, "nothing ends hard at the foot of it: ${foot()}")
        node(RULES_TAG).performTouchInput { swipe(Offset(width / 2f, height * 0.9f), Offset(width / 2f, 0f), 200) }
        pass(1500)
        assertTrue(at("town").bottom <= sheet.bottom + 1, "${at("town")} on $sheet")
        assertTrue(at("$RULES_TAG.away").top >= sheet.top, "its button stays")
        shot("world-side-end")
        node("town").performTouchInput { click() }
        assertEquals(1, towns)
    }

    /** Its rows on a phone, with the longest that is on any of them. */
    @Composable
    private fun OnPhone(away: (() -> Unit)?) = BuddyRulesPaper(still, away = away) {
        BuddyRuleScope(SettingScope.DEVICE, Surface.PHONE)
        BuddyRule("shown", BuddyRuleWords.IN_APP, BuddyRuleWords.inApp(true), true, {}, still)
        BuddyRule("looks", BuddyRuleWords.LOOKS_OUT, BuddyRuleWords.looksOut(true), true, {}, still)
        BuddyRule("calls", BuddyRuleWords.CALLS, BuddyRuleWords.calls(true), true, {}, still)
        BuddyRule("sounds", BuddyRuleWords.SOUNDS, BuddyRuleWords.sounds(on = true, phone = true), true, {}, still)
        BuddyRuleScope(SettingScope.SERVER, Surface.PHONE)
        BuddyTownRow("town", says.value, onOpen = {})
    }

    @Test
    fun `with letters twice as large no word on it is broken, and its town stands under what is said of that`() {
        says.value = lives(place = long)
        for (over in listOf(true, false)) on(320, 1900, large = 2f) {
            setContent {
                HuginnTheme(darkTheme = dark, rowMetrics = PhoneRowMetrics, rootSurface = true) {
                    if (over) BuddyRulesOver(rules, true) { OnPhone(rules::close) } else Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { OnPhone(null) }
                }
            }
            if (over) open() else pass()
            shot("phone-letters-2-${if (over) "over" else "page"}")
            val words = listOf(
                BuddyRuleWords.TITLE, BuddyRuleWords.IN_APP, BuddyRuleWords.LOOKS_OUT, BuddyRuleWords.looksOut(true), BuddyRuleWords.calls(true), BuddyRuleWords.sounds(on = true, phone = true),
                BuddyRuleWords.over(SettingScope.SERVER, Surface.PHONE), BuddyTownWords.TITLE, BuddyTownWords.WITH, "San Francisco, California",
            )
            assertEquals(emptyList(), words.mapNotNull { flaw(it) }, "over an app: $over")
            fun box(words: String) = onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }
            assertTrue(box("San Francisco, California").top >= box(BuddyTownWords.WITH).bottom, "its town is beside that")
            assertEquals(box(BuddyTownWords.WITH).left, box("San Francisco, California").left)
            rules.close()
        }
    }

    @Test
    fun `in a low window with large letters its title goes with the rows, and they have the room`() {
        for ((wide, tall, large) in listOf(Triple(320, 190, 2f), Triple(740, 320, 1.5f), Triple(320, 480, 2f))) on(wide, tall, large) {
            setContent { HuginnTheme(darkTheme = dark, rowMetrics = PhoneRowMetrics, rootSurface = true) { BuddyRulesOver(rules, true) { OnPhone(rules::close) } } }
            open()
            val sheet = at(RULES_TAG)
            shot("phone-low-$wide-$tall-$large")
            assertTrue(at("$RULES_TAG.away").top >= sheet.top, "it begins with that")
            repeat(12) { node(RULES_TAG).performTouchInput { swipe(Offset(width / 2f, height * 0.9f), Offset(width / 2f, height * 0.1f), 100) }; pass(600) }
            shot("phone-low-$wide-$tall-$large-end")
            assertTrue(at("$RULES_TAG.away").bottom <= sheet.top, "$wide x $tall, letters $large: ${at("$RULES_TAG.away")} on $sheet")
            assertTrue(at("town").bottom <= sheet.bottom + 1, "${at("town")} on $sheet")
            // Escape is there for whoever does not go all the way up again.
            onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }
            pass()
            assertTrue(!rules.open)
        }
    }

    @Test
    fun `it fits into a narrow window`() = on(320, 640) {
        world(phone = true)
        open()
        val sheet = at(RULES_TAG)
        assertTrue(sheet.left >= 12 * 2 && sheet.right <= (320 - 12) * 2 && sheet.bottom <= (640 - 12) * 2, "$sheet")
        assertEquals(null, flaw(BuddyRuleWords.TELLS))
        shot("world-narrow")
    }

    private companion object {
        val SO = Color(0xFF4D8A3A)
        val WORLD = Color(0xFF203040)
        val NOT_NOW = BuddyRuleWords.whyTellsNot(BuddyNow(), desk = false, can = true)!!
    }
}
