package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SentFile
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.LocalSentFiles
import com.silencelen.huginn.ui.SentFileHost
import com.silencelen.huginn.ui.buddy.BIRTH_TAG
import com.silencelen.huginn.ui.buddy.BirthCertificates
import com.silencelen.huginn.ui.buddy.BirthPapers
import com.silencelen.huginn.ui.theme.HuginnTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val OWN = "#e01020"
private const val PARENT = "#2030e0"

/** A birth certificate as somebody meets it, over a stand-in for the server that writes them. One dp is one pixel here. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class BirthPaperTest {
    /** Whether a pointer was used last is kept for the whole process. */
    @BeforeTest
    fun atTheKeyboard() { PlatformContext.Empty.inputModeManager.requestInputMode(InputMode.Keyboard) }

    // ------------------------------------------------------------ the server's side

    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var writes = true
    @Volatile private var down = false
    @Volatile private var generation = 1
    @Volatile private var egg = false
    /** The ears of the first one: how rare those are, in the server's word. */
    private var tier = "legendary"
    private var bold = 2
    /** The server says nothing of what it loves, nor that it shimmers. */
    private var brief = false
    private var rarity = "rare"
    /** What those after the first are called. */
    private var child = "Skaii"
    /** So many answers about a certificate are none. */
    @Volatile private var stumbles = 0
    /** Its pictures cannot be had. */
    @Volatile private var blank = false

    private fun part(slot: String, name: String, tier: String, odds: String, from: String?) =
        """{"slot":"$slot","id":"x","tier":"$tier","name":"$name","from":${from?.let { "\"$it\"" }},"earlier":${if (from == "earlier") """{"generation":1,"name":"Tisail"}""" else null},"odds":${if (from == null) odds else null}}"""

    /** The second has new ears, and all else from the first. The third has the ears of the second, and the tail of the first, which the second had not. */
    private fun birth(n: Int): String {
        fun from(there: String) = if (n == 1) null else there
        return """{"generation":$n,"name":"${if (n > 1) child else "Tisail"}","day":"2026-12-27","rarity":"$rarity","shimmer":${n > 1 && !brief},"parts":[
            ${part("body", "round", "common", "20", from("parent"))},${part("head", "proud crest", "uncommon", "12.5", from("parent"))},${part("ears", "two leaves", tier, "1", from(if (n == 2) "new" else "parent"))},
            ${part("eyes", "sleepy", "common", "30", from("parent"))},${part("tail", "little lantern", "rare", "5", from(if (n == 3) "earlier" else "parent"))},${part("wings", "none", "common", "30", from("parent"))},
            ${part("feet", "neat little talons", "uncommon", "8.33", from("parent"))},${part("pattern", "patches of moss", "uncommon", "8.33", from(if (n == 3) "new" else "parent"))},${part("palette", "moss green and gold", "rare", "5", from("parent"))}],
            "traits":[{"axis":"bold-shy","value":$bold},{"axis":"chatty-quiet","value":3},{"axis":"tidy-messy","value":5},{"axis":"warm-prickly","value":1},{"axis":"curious-content","value":4}],
            ${if (brief) "" else """"likes":[{"id":"a","name":"a good feast"},{"id":"b","name":"clear skies"}],"dislike":{"id":"c","name":"loud alarms"},
            "leanings":{"main":{"id":"d","name":"the stars"},"minor":{"id":"e","name":"music"}},"""}"parent":${if (n > 1) """{"generation":${n - 1},"name":"${if (n > 2) child else "Tisail"}"}""" else "null"}}"""
    }

    /** One of 32 by 32, all of it in one colour, on its last row but one. */
    private fun sheet(key: String, colour: String): String {
        val rows = List(32) { y -> if (y in 11..30) ".".repeat(8) + "a".repeat(16) + ".".repeat(8) else ".".repeat(32) }
        return """{"key":"$key","size":32,"palette":{"a":"$colour"},"frames":[[${rows.joinToString(",") { "\"$it\"" }}]],"clips":{"now":[[0,500]],"waiting":[[0,900]],"hatching":[[0,300],[0,300]]}}"""
    }

    private val client = HuginnClient({ "http://appd.test" }, { "t" }, transport = mockTransport("t") { r ->
        val n = r.url.parameters["generation"]?.toInt() ?: 0
        val of = r.url.parameters["of"]
        if (r.url.encodedPath == "/v1/garden/birth" || of?.startsWith("newborn") == true) asked += "${of ?: "birth"} $n"
        fun none() = respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
        when {
            blank && of?.startsWith("newborn") == true -> none()
            stumbles > 0 && r.url.encodedPath == "/v1/garden/birth" -> { stumbles--; respond("""{"error":"internal"}""", HttpStatusCode.InternalServerError) }
            down -> respond("""{"error":"it is starting"}""", HttpStatusCode.ServiceUnavailable)
            r.url.encodedPath == "/v1/garden/birth" -> if (writes && n in 1..generation) respond(birth(n)) else none()
            of == "newborn" -> respond(sheet("n$n", OWN))
            of == "newborn-parent" -> if (n > 1) respond(sheet("p$n", PARENT)) else none()
            of != null -> respond(sheet("$of$generation$egg", OWN))
            r.url.encodedPath == "/v1/buddy/hatch" -> { generation++; egg = false; respond(view()) }
            else -> respond(view())
        }
    })
    private fun view() = """{"family":"f1","hatched":${generation > 0},"canHatch":$egg,"egg":${if (egg) """{"laidAt":5}""" else "null"},"buddy":${if (generation == 0) "null" else """{"name":"N","generation":$generation,"stage":"hatchling","mood":{"pose":"idle","mood":"content"}}"""},
        "sheets":{"buddy":${if (generation == 0) "null" else "\"g$generation\""},"egg":${if (egg) "\"e$generation\"" else "null"}},"ready":true}"""

    // ------------------------------------------------------------ the screen's side

    private val keeper = BuddyKeeper(client, "desktop") { 0 }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val papers = BirthPapers(keeper, scope)
    @AfterTest fun ends() = scope.cancel()
    private var comes by mutableStateOf(false)
    private var still by mutableStateOf(true)
    private var dark by mutableStateOf(true)
    private var letters by mutableStateOf(1f)
    private var way by mutableStateOf(LayoutDirection.Ltr)
    private var behind = 0
    private val saved = CopyOnWriteArrayList<Pair<SentFile, ByteArray>>()
    private val files = object : SentFileHost {
        override suspend fun fetch(id: String) = error("nothing is fetched for this")
        override suspend fun download(file: SentFile, bytes: ByteArray): String { saved += file to bytes; return "Saved to /home/me/Downloads/${file.name}" }
        override suspend fun open(file: SentFile, bytes: ByteArray): String? = null
    }

    private fun window(wide: Int = 1000, tall: Int = 760, dots: Float = 1f, test: SkikoComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(wide * dots, tall * dots), Density(dots)) {
        mainClock.autoAdvance = false
        runBlocking { keeper.refresh() }
        setContent {
            CompositionLocalProvider(LocalSentFiles provides files, LocalLayoutDirection provides way, LocalDensity provides Density(dots, letters)) {
                HuginnTheme(darkTheme = dark) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        if (field) BasicTextField(text, { text = it }, Modifier.size(300.dp, 40.dp).background(Color.White).testTag("composer"))
                    }
                    BirthCertificates(papers, comes, MutableStateFlow(!still), still, seen, writing = { field })
                }
            }
        }
        pass(100)
        if (stumbles == 0) until("it is known whether there are any") { keeper.state.value.certifies != null }
        test()
    }

    /** Somebody writes here. */
    private var field by mutableStateOf(false)
    private var text by mutableStateOf("")
    private var seen by mutableStateOf(true)
    /** The app is put aside, and taken up again. */
    private fun ComposeUiTest.aside() { seen = false; pass(100); seen = true; pass(100) }

    /** A key as a window gets it: that asks here first, and what is not taken there goes to whoever has the keyboard, a [letter] as one of its own. */
    private fun SkikoComposeUiTest.press(key: Key, letter: Char? = null) {
        runOnUiThread {
            if (!papers.typed(key)) {
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                letter?.let { scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = it.code, nativeEvent = AwtKeyEvent(nowhere, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, it))) }
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
            }
        }
        mainClock.advanceTimeByFrame()
    }
    private val nowhere = java.awt.Canvas()
    private fun SkikoComposeUiTest.type(words: String) = words.forEach { press(Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.code)), it) }

    private fun ComposeUiTest.pass(ms: Long) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) mainClock.advanceTimeByFrame()
    }

    /** Waits in real time for something the client does on its own threads. */
    private fun ComposeUiTest.until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "waited 10 s for $what" }
            Thread.sleep(2)
            mainClock.advanceTimeByFrame()
        }
        pass(50)
    }

    private fun ComposeUiTest.there(tag: String = "") = onAllNodesWithTag(BIRTH_TAG + tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.node(tag: String, of: String = BIRTH_TAG) = onNodeWithTag(of + tag, useUnmergedTree = true)
    private fun ComposeUiTest.says(words: String) = onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    /** On so many lines these words are where they are for the [nth] time, and how large their letters are. */
    private fun ComposeUiTest.lines(words: String, nth: Int = 0): Pair<Int, Float> = mutableListOf<TextLayoutResult>().also { onAllNodesWithText(words, useUnmergedTree = true)[nth].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> get(it) } }.single().let { it.lineCount to it.layoutInput.style.fontSize.value }
    private fun ComposeUiTest.save() = onAllNodesWithText("Save", useUnmergedTree = false)[0].performSemanticsAction(SemanticsActions.OnClick)
    /** Where something is, in sight or not. */
    private fun ComposeUiTest.at(tag: String) = node(tag).fetchSemanticsNode().let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }
    private fun ComposeUiTest.told(tag: String) = node(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.single()

    private fun ComposeUiTest.shows(of: Int) {
        runOnUiThread { papers.show(of) }
        until("it is on paper") { there(".name") && there(".own") }
    }

    // ------------------------------------------------------------ what is on it

    @Test
    fun `it says who that is, when it hatched, how rare it is and what of, each part with the word for that`() = window {
        shows(1)
        for (line in listOf("Birth certificate", "Tisail", "Hatched on 27 December 2026", "The first of its family", "Rare", "What it is made of", "What it is like")) assertTrue(says(line), line)
        assertTrue(says("with three rare things: its tail, its colour and its legendary ears"))
        assertFalse(there(".shimmers"))
        assertEquals("Ears: two leaves, legendary, one in a hundred", told(".part.ears"))
        assertEquals("Colour: moss green and gold, rare, one in twenty", told(".part.palette"))
        // For whoever sees it that is there in letters too, and not by its colour alone.
        assertTrue(says("legendary, one in a hundred") && says("rare, one in twenty") && says("uncommon, one in eight") && says("uncommon, one in twelve") && says("common, one in five") && says("common, three in ten"))
        assertTrue(says("It loves a good feast and clear skies.") && says("It does not like loud alarms.") && says("Most of all it is drawn to the stars, and now and then to music."))
        assertFalse(there(".new") || there(".from") || there(".back.0") || there(".parent"))
        // One who has it read to them hears first who it is.
        val order = listOf(".name", ".photo", ".day", ".family", ".type")
        assertEquals(order, order.sortedBy { at(it).top })
    }

    @Test
    fun `a child is beside its parent, with what is new in the family and what it has from that, and no odds`() = window {
        generation = 2
        runBlocking { keeper.refresh() }
        shows(2)
        until("its parent") { there(".parent") }
        for (line in listOf("Skaii", "The second of its family, child of Tisail", "New in the family", "From Tisail", "Tisail, its parent")) assertTrue(says(line), line)
        assertTrue(there(".shimmers"))
        assertEquals("Ears: two leaves, legendary", told(".part.ears"))
        assertTrue(at(".part.ears").let { at(".new").contains(it.center) } && at(".part.tail").let { at(".from").contains(it.center) })
        assertFalse(there(".back.0"))
        assertEquals("Skaii on the day it hatched" to "Tisail, its parent, old by then", told(".own") to told(".parent"))
        // The parent on the left, and the child on the right, on the same grass.
        assertTrue(at(".parent").center.x < at(".own").center.x)
        val photo = node(".photo").captureToImage().toPixelMap()
        fun columns(of: String) = (0 until photo.width).filter { x -> (0 until photo.height).any { photo[x, it] == Color(0xFF000000 or of.drop(1).toLong(16)) } }
        assertTrue(columns(PARENT).max() < columns(OWN).min(), "they do not stand in each other's way")
        assertEquals(16 * 4, columns(OWN).size, "each of its pixels is a whole number of the screen's")
    }

    @Test
    fun `what its parent did not have and an earlier one did is back from that one, and not new`() = window {
        generation = 3
        runBlocking { keeper.refresh() }
        shows(3)
        for (line in listOf("The third of its family, child of Skaii", "New in the family", "Back from Tisail", "From Skaii")) assertTrue(says(line), line)
        for ((part, group) in listOf("pattern" to ".new", "tail" to ".back.0", "ears" to ".from", "palette" to ".from")) assertTrue(at(group).contains(at(".part.$part").center), "$part is in $group")
        assertTrue(at(".new").bottom <= at(".back.0").top && at(".back.0").bottom <= at(".from").top)
    }

    @Test
    fun `the light nearer to the one word or the other is on, and is said in words`() {
        for ((value, words) in listOf(1 to "bold", 2 to "rather bold", 3 to "between bold and shy", 5 to "shy")) {
            bold = value
            papers.close()
            runBlocking { keeper.forget() }
            window { shows(1); lights(value, words) }
        }
    }

    private fun ComposeUiTest.lights(value: Int, words: String) {
        assertEquals(words, told(".trait.bold-shy"))
        assertEquals(listOf("between chatty and quiet", "messy", "warm", "rather content"), listOf("chatty-quiet", "tidy-messy", "warm-prickly", "curious-content").map { told(".trait.$it") })
        val row = node(".trait.bold-shy").captureToImage().toPixelMap()
        // The middle of what shines brightest between the words.
        val bright = (row.width / 6 until row.width * 5 / 6).filter { x -> (0 until row.height).any { y -> row[x, y].let { it.red > 0.97f && it.green > 0.85f && it.blue in 0.5f..0.95f } } }
        val lamps = at(".trait.bold-shy").width
        assertTrue(bright.isNotEmpty(), "nothing is lit for $value")
        assertTrue(bright.max() - bright.min() < lamps / 6, "one is, for $value: $bright of $lamps")
        assertEquals((value - 3).coerceIn(-1, 1), (bright.average() - lamps / 2).let { if (abs(it) < 14) 0 else if (it < 0) -1 else 1 }, "for $value: ${bright.average()} of $lamps")
    }

    @Test
    fun `how rare something is that a newer server knows of is said in its own word`() {
        tier = "out-of-this-world"
        window {
            shows(1)
            assertEquals("Ears: two leaves, out of this world, one in a hundred", told(".part.ears"))
        }
    }

    // ------------------------------------------------------------ where it is shown

    @Test
    fun `it has two columns where there is room, and one where there is not or the letters are large`() {
        fun columns(wide: Int, letters: Float = 1f): Int {
            var n = 0
            this.letters = letters
            window(wide) { shows(1); n = if (at(".traits").left > at(".name").right) 2 else 1 }
            return n
        }
        assertEquals(listOf(2, 2, 1, 1), listOf(1400, 720, 600, 412).map { columns(it) })
        assertEquals(1, columns(1000, letters = 2f))
        // Its button is above the second of two, however little there is in the first. It is round, and smaller than what can be pressed.
        generation = 2
        brief = true
        letters = 1f
        papers.close()
        window(1000) {
            shows(2)
            until("what is new") { there(".new") }
            assertTrue(at(".new").top >= at(".close").bottom - 8, "${at(".new")} under ${at(".close")}")
        }
        // However wide the window is, it is a sheet of paper.
        window(2000) { shows(1); assertTrue(at("").width <= 800f && abs(at("").center.x - 1000) < 2) }
    }

    @Test
    fun `on a small phone and with large letters all of it can be read, its name and picture first`() {
        for (size in listOf(1f, 2f)) window(320, 568) {
            letters = size
            pass(50)
            generation = 2
            runBlocking { keeper.refresh() }
            shows(2)
            val paper = at("")
            assertTrue(paper.left >= 0 && paper.right <= 320 && paper.top >= 0 && paper.bottom <= 568, "$paper")
            assertTrue(at(".name").top >= paper.top && at(".own").bottom <= paper.bottom, "who it is comes first at $size")
            for (tag in listOf(".name", ".day", ".family", ".type", ".remark", ".photo", ".loves", ".traits", ".new", ".from", ".part.palette", ".trait.curious-content")) at(tag).let { assertTrue(it.left >= paper.left + 12 && it.right <= paper.right - 12, "$tag $it at $size") }
            // No word is broken in two: each of them is as wide as it is alone.
            for (word in listOf("curious", "content", "prickly", "legendary")) {
                val all = onAllNodesWithText(word, substring = true, useUnmergedTree = true)
                for (i in all.fetchSemanticsNodes().indices) mutableListOf<TextLayoutResult>().also { all[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> get(it) } }.single().let { text ->
                    val from = text.layoutInput.text.indexOf(word)
                    assertEquals(text.getLineForOffset(from), text.getLineForOffset(from + word.length - 1), "$word at $size")
                }
            }
            // It goes on to its end under a finger.
            val before = at(".loves").bottom
            repeat(12) { node("").performTouchInput { down(Offset(160f, 400f)); repeat(8) { moveBy(Offset(0f, -40f)) }; up() }; pass(400) }
            assertTrue(at(".loves").bottom < before && at(".loves").bottom <= paper.bottom, "${at(".loves")} in $paper at $size")
        }
    }

    @Test
    fun `the arrow keys and the page keys go through it`() = window(412, 500) {
        shows(1)
        val top = at(".name").top
        fun press(key: Key): Float { node("").performKeyInput { pressKey(key) }; pass(700); return at(".name").top }
        val one = press(Key.DirectionDown)
        assertTrue(one < top)
        val page = press(Key.PageDown)
        assertTrue(page < one - 200)
        assertTrue(press(Key.MoveEnd) < page && press(Key.MoveHome) == top)
    }

    @Test
    fun `where there is more of it it fades out, and at its end it does not`() = window(412, 500) {
        shows(1)
        /** How dark the line round it is, so far above what can be pressed at its foot: on its left side, and along its foot. */
        fun line(above: Int): Pair<Float, Float> {
            val map = node("").captureToImage().toPixelMap()
            val y = map.height - 52 - above
            fun dark(x: IntRange) = 1f - x.minOf { map[it, y].blue }
            return dark(8..14) to dark(map.width / 2..map.width / 2)
        }
        assertTrue(line(80).first > 0.2f, "${line(80)}")
        assertTrue(line(2).first < 0.1f, "${line(2)}")
        node("").performKeyInput { pressKey(Key.MoveEnd) }
        pass(900)
        assertTrue((9..12).any { line(it).second > 0.2f }, "its foot is there in full")
    }

    @Test
    fun `it is the same paper in a dark app and in a light one`() {
        val seen = listOf(true, false).map { theme ->
            var it: List<Color> = emptyList()
            dark = theme
            window { shows(1); it = node("").captureToImage().toPixelMap().let { map -> listOf(map[map.width / 2, 5], map[map.width / 2, map.height - 5]) } }
            it
        }
        assertEquals(seen[0], seen[1])
        assertTrue(seen[0].all { it.red > 0.95f && it.green > 0.95f && it.blue > 0.9f }, "$seen")
    }

    @Test
    fun `where words are read from the right its strings and its picture are as they are`() {
        way = LayoutDirection.Rtl
        window {
            generation = 2
            runBlocking { keeper.refresh() }
            shows(2)
            assertTrue(at(".parent").center.x < at(".own").center.x)
            val (bold, shy) = listOf("bold", "shy").map { onAllNodesWithText(it, useUnmergedTree = true).fetchSemanticsNodes().single().positionInRoot.x }
            assertTrue(bold < shy)
        }
    }

    // ------------------------------------------------------------ how it goes away

    @Test
    fun `escape, its button and a press beside it put it away, and a press on it does not`() = window {
        val ways: List<ComposeUiTest.() -> Unit> = listOf(
            { node("").performKeyInput { pressKey(Key.Escape) } },
            { node(".close").performSemanticsAction(SemanticsActions.OnClick) },
            { node(".beside").performTouchInput { click(Offset(15f, 15f)) } },
        )
        for ((n, way) in ways.withIndex()) {
            shows(1)
            node("").performTouchInput { click(Offset(width / 2f, 30f)) }
            pass(300)
            assertTrue(there(), "a press on it")
            way()
            pass(400)
            assertFalse(there(), "way $n")
            assertNull(papers.open)
        }
    }

    // ------------------------------------------------------------ when it comes by itself

    /** An egg that opens before their eyes. */
    private fun hatches() {
        egg = true
        runBlocking { keeper.refresh(); keeper.hatch() }
        val act = assertNotNull(keeper.state.value.opening)
        keeper.acted(act.id)
    }

    @Test
    fun `once somebody has seen it hatch it comes after a breath, and only once`() = window {
        comes = true
        hatches()
        pass(600)
        assertFalse(there(), "there is a moment for whoever has hatched")
        until("it comes") { there(".name") }
        assertTrue(says("Skaii"))
        pass(700)
        node("").performKeyInput { pressKey(Key.Escape) }
        pass(300)
        assertFalse(there())
        runBlocking { keeper.refresh() }
        pass(6_000)
        assertFalse(there(), "it was here")
        // It can be opened again all the same.
        runOnUiThread { assertNotNull(papers.press(keeper.state.value))() }
        until("it again") { there(".name") }
    }

    @Test
    fun `it waits for as long as they are at something else`() = window {
        hatches()
        pass(5_000)
        assertFalse(there(), "they have something open")
        mainClock.advanceTimeBy(20 * 60_000)
        waitForIdle()
        assertFalse(there())
        comes = true
        until("it comes then") { there(".name") }
    }

    @Test
    fun `in its first moment a press is not meant for it`() = window {
        comes = true
        hatches()
        until("it comes") { there() }
        node(".beside").performTouchInput { click(Offset(5f, 5f)) }
        node(".close").performSemanticsAction(SemanticsActions.OnClick)
        pass(200)
        assertTrue(there())
        pass(700)
        node(".beside").performTouchInput { click(Offset(5f, 5f)) }
        pass(300)
        assertFalse(there())
    }

    @Test
    fun `whoever has put the app aside in between meets it as they come back`() = window {
        // As an egg opens they leave. Its last pictures are over a moment later.
        egg = true
        runBlocking { keeper.refresh(); keeper.hatch() }
        aside()
        keeper.acted(assertNotNull(keeper.state.value.opening).id)
        comes = true
        until("it comes") { there(".name") }
        runOnUiThread { papers.close() }
        // Or once the egg is open, before it has come.
        hatches()
        aside()
        until("the next") { there(".name") }
    }

    @Test
    fun `an answer that fails is asked for again, as the app starts and as it is to come`() {
        stumbles = 2
        window {
            until("both") { stumbles == 0 }
            pass(1_000)
            assertNull(keeper.state.value.certifies)
            mainClock.advanceTimeBy(30_000)
            until("it is known then") { keeper.state.value.certifies == true }
            assertNotNull(papers.press(keeper.state.value))
            comes = true
            stumbles = 2
            hatches()
            pass(1_600)
            until("both again") { stumbles == 0 }
            assertFalse(there())
            mainClock.advanceTimeBy(30_000)
            until("it comes") { there(".name") }
        }
    }

    @Test
    fun `what is on it is known from the start, and its pictures are fetched as it opens`() = window {
        assertEquals(listOf("birth 1"), asked.toList())
        shows(1)
        assertEquals(listOf("birth 1", "newborn 1"), asked.toList())
    }

    @Test
    fun `without its pictures it is a certificate all the same, and has no empty place for them`() = window {
        blank = true
        runOnUiThread { papers.show(1) }
        until("it is on paper") { there(".name") && !there(".photo") }
        assertTrue(says("Tisail") && there(".day"))
    }

    // ------------------------------------------------------------ whoever is writing goes on with that

    @Test
    fun `it does not come before they have left the keyboard alone, and no letter is lost, whenever it comes`() {
        field = true
        comes = true
        window {
            node("", "composer").performClick()
            type("Dear ")
            assertEquals("Dear ", text)
            hatches()
            // A letter every two seconds.
            for (letter in "raven,") { type("$letter"); pass(2_000); assertFalse(there(), text) }
            assertEquals("Dear raven,", text)
            pass(1_500)
            assertFalse(there(), "it is not five seconds since the last")
            until("it comes") { there(".name") }
            pass(700)
            // They go on where they were, and see it before them.
            type(" it is")
            press(Key.Spacebar, ' ')
            press(Key.DirectionLeft)
            press(Key.DirectionRight)
            type("here")
            assertTrue(there())
            onAllNodesWithText("Save")[0].performClick()
            until("it is saved") { saved.isNotEmpty() }
            type(" now")
            assertEquals("Dear raven, it is here now", text)
            press(Key.Escape)
            pass(300)
            assertFalse(there(), "Escape is for the certificate")
            type(".")
            assertEquals("Dear raven, it is here now.", text)
        }
    }

    @Test
    fun `with nobody writing whoever has a keyboard reads on with it`() = window(412, 500) {
        comes = true
        hatches()
        until("it comes") { there(".name") }
        pass(700)
        val top = at(".name").top
        press(Key.PageDown)
        pass(700)
        assertTrue(at(".name").top < top - 200)
        press(Key.Escape)
        pass(300)
        assertFalse(there())
    }

    @Test
    fun `nothing hints at one while the egg opens, nor on a server that writes none, and there none comes`() {
        window {
            assertNotNull(papers.press(keeper.state.value))
            egg = true
            runBlocking { keeper.refresh(); keeper.hatch() }
            assertNull(papers.press(keeper.state.value), "who that is they are about to see")
            assertNotNull(papers.press(keeper.state.value, 1), "its parent they know")
        }
        writes = false
        window {
            runBlocking { keeper.forget(); keeper.refresh() }
            until("it is known that there are none") { keeper.state.value.certifies == false }
            comes = true
            assertNull(papers.press(keeper.state.value))
            hatches()
            until("the next one is asked for too") { asked.count { it == "birth 2" } > 0 || asked.count { it == "birth 3" } > 0 }
            pass(9_000)
            assertFalse(there() || says("It is being fetched…"))
            assertNull(papers.press(keeper.state.value))
        }
    }

    // ------------------------------------------------------------ a server that does not answer, and keeping it

    @Test
    fun `while the server does not answer it says so, and can be asked again`() = window {
        // That of the next one is not here yet.
        generation = 2
        down = true
        runOnUiThread { papers.show(2) }
        until("why") { says("it is starting") }
        assertFalse(there(".name"))
        down = false
        node(".again").performSemanticsAction(SemanticsActions.OnClick)
        until("the paper") { there(".name") }
    }

    @Test
    fun `it is kept as a picture of all of it, also of what is out of sight`() = window(412, 500) {
        shows(1)
        val shown = at("")
        assertTrue(at(".loves").bottom > shown.bottom, "there is more of it than can be seen")
        save()
        until("the picture") { saved.isNotEmpty() }
        val (file, bytes) = saved.single()
        assertEquals("Birth certificate of Tisail.png" to "image/png", file.name to file.mime)
        val picture = assertNotNull(ImageIO.read(ByteArrayInputStream(bytes)))
        assertEquals(shown.width.toInt(), picture.width)
        assertTrue(picture.height > at(".loves").bottom - at(".name").top, "${picture.height}")
        // Its corners are paper as well, and there is ink at its lower end.
        assertEquals(picture.getRGB(picture.width / 2, 3), picture.getRGB(0, 0))
        assertTrue((picture.height - 90 until picture.height - 20).any { y -> (0 until picture.width).any { x -> picture.getRGB(x, y).let { (it shr 16 and 255) + (it shr 8 and 255) + (it and 255) < 300 } } })
        // Where it is now is enough: a file name says nothing to them.
        assertTrue(says("Saved to Downloads"))
    }

    @Test
    fun `saved at once it is the same picture as later, with all of its lights on`() {
        still = false
        window(412, 860) {
            runOnUiThread { papers.show(1) }
            until("it is on paper") { there(".own") }
            save()
            until("one") { saved.size == 1 && onAllNodesWithText("Saved to Downloads", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            pass(4_000)
            save()
            until("another") { saved.size == 2 }
            val (one, other) = saved.map { ImageIO.read(ByteArrayInputStream(it.second)) }
            assertEquals(one.width to one.height, other.width to other.height)
            val unlike = (0 until one.height).sumOf { y -> (0 until one.width).count { x -> one.getRGB(x, y) != other.getRGB(x, y) } }
            assertEquals(0, unlike, "so many of its pixels")
        }
    }

    @Test
    fun `it is saved also when it is closed before that is done`() = window {
        shows(1)
        save()
        runOnUiThread { papers.close() }
        until("the picture") { saved.isNotEmpty() }
        pass(300)
        assertFalse(there())
        assertNotNull(ImageIO.read(ByteArrayInputStream(saved.single().second)))
    }

    @Test
    fun `however large the letters are the picture is no larger than a phone can hold`() {
        letters = 2f
        generation = 2
        window(320, 640, dots = 3f) {
            shows(2)
            save()
            until("the picture") { saved.isNotEmpty() }
            val picture = assertNotNull(ImageIO.read(ByteArrayInputStream(saved.single().second)))
            assertTrue(picture.height in 7_900..8_000, "${picture.width} by ${picture.height}")
            // All of it is there, smaller: the line round it goes down both its sides and along its foot.
            fun dark(x: Int, y: Int) = picture.getRGB(x, y).let { it and 255 } < 210
            for (y in listOf(1_000, 4_000, 7_000)) assertTrue((0..60).any { dark(it, y) } && (0..60).any { dark(picture.width - 1 - it, y) }, "at $y")
            assertTrue((1..60).any { dark(picture.width / 2, picture.height - it) })
        }
    }

    @Test
    fun `on a small phone with large letters what belongs on one line is on one`() {
        letters = 2f
        generation = 2
        rarity = "legendary"
        for (name in listOf("Homaupend", "Mwombwomthwandrawskyndth")) window(320, 640) {
            child = name
            runBlocking { keeper.forget(); keeper.refresh() }
            shows(2)
            assertEquals(1, lines("Legendary").first)
            assertEquals(1, lines("Birth certificate").first)
            val (paper, title) = node("").getUnclippedBoundsInRoot() to onNodeWithText("Birth certificate", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals((title.left - paper.left).value, (paper.right - title.right).value, 2f, "with a star on each side of it")
            // The longest name there can be takes two there, and none is broken under the photo.
            assertEquals(if (name.length > 12) 2 else 1, lines(name).first, name)
            assertEquals(1, lines(name, 1).first, "$name under the photo")
            assertTrue(lines(name).second >= 16, "it is larger than what is under it: ${lines(name)}")
            runOnUiThread { papers.close() }
            pass(100)
        }
        papers.close()
        letters = 1f
        window(320, 640) {
            shows(2)
            assertEquals(22f, lines("Legendary").second, "with room for it nothing is smaller")
        }
    }

    @Test
    fun `its button is never over words as it goes by`() {
        generation = 2
        for (size in listOf(1f, 2f)) {
            papers.close()
            letters = size
            window(320, 500) {
                shows(2)
                fun corner(): List<Color> { val map = node("").captureToImage().toPixelMap(); return (map.width - 60 until map.width - 8).flatMap { x -> (8 until 50).map { y -> map[x, y] } } }
                node("").performKeyInput { pressKey(Key.PageDown) }
                pass(900)
                val then = corner()
                repeat(6) {
                    node("").performKeyInput { pressKey(Key.DirectionDown) }
                    pass(900)
                    assertTrue(corner() == then, "at $size, press $it")
                }
            }
        }
    }

    @Test
    fun `nothing moves where nothing is to, and else the lights come on one after another`() {
        fun lit(): ComposeUiTest.() -> Boolean = { node(".trait.curious-content").captureToImage().toPixelMap().let { map -> (0 until map.width).any { x -> (0 until map.height).any { y -> map[x, y].let { it.red > 0.97f && it.green > 0.9f && it.blue in 0.6f..0.97f } } } } }
        still = true
        window {
            runOnUiThread { papers.show(1) }
            mainClock.advanceTimeByFrame(); mainClock.advanceTimeByFrame()
            assertTrue(there(".name") && lit()(), "at once")
            val first = node("").captureToImage().toPixelMap()
            pass(1_000)
            val then = node("").captureToImage().toPixelMap()
            assertTrue((0 until first.width step 3).all { x -> (0 until first.height step 3).all { y -> first[x, y] == then[x, y] } })
        }
        still = false
        window {
            shows(1)
            pass(200)
            assertFalse(lit()(), "the last of them is dark still")
            pass(2_500)
            assertTrue(lit()())
        }
    }
}
