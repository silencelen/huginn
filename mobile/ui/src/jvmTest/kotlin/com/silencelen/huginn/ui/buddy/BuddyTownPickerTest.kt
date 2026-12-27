package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyCredit
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddyPlaces
import com.silencelen.huginn.data.BuddySettings
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyTown
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyTownSearch
import com.silencelen.huginn.ui.BuddyTownWords
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.system.PhoneRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The town of the buddy's garden in the settings, and the search for one: as a dialog for a keyboard and a mouse, and as a sheet for a thumb.
 *
 * Set `BUDDY_SHOTS=<dir>` to also write each picture as a PNG, for looking at.
 */
@OptIn(ExperimentalTestApi::class)
class BuddyTownPickerTest {
    private val oslo = BuddyPlace("Oslo", area = "Oslo", country = "Norway", north = 59.91, east = 10.75, tz = "Europe/Oslo")
    private val portlands = listOf("Oregon", "Maine", "Tennessee", "Indiana", "Michigan", "Texas", "Connecticut", "Pennsylvania", "Arkansas", "North Dakota")
        .map { BuddyPlace("Portland", area = it, country = "United States", tz = "Etc/UTC") }
    private val whose = listOf(BuddyCredit("Location data based on GeoNames", "https://www.geonames.org/"), BuddyCredit("Open-Meteo.com", "https://open-meteo.com/"))
    private val data = listOf(BuddyCredit("Weather data by Open-Meteo.com", "https://open-meteo.com/"), BuddyCredit("CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/"), whose[0])

    private fun there(place: BuddyPlace? = null) = BuddyState(
        available = true,
        view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii"), settings = BuddySettings(place = place, zone = "Etc/UTC"), town = place?.let { BuddyTown(data) }),
    )

    private val asked = mutableListOf<String>()
    private val picked = mutableListOf<BuddyPlace?>()
    private val opened = mutableListOf<String>()
    private var presses = 0
    private var refusal: String? = null
    private var gate: CompletableDeferred<Unit>? = null
    private val found: (String) -> Pair<BuddyPlaces?, String?> = { name -> BuddyPlaces(portlands.filter { it.name.startsWith(name) }, whose) to null }
    private var answer = found
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val search = BuddyTownSearch(scope, towns = { asked += it; gate?.await(); answer(it) }, set = { picked += it; refusal }, pauseMs = 0)
    private var buddy by mutableStateOf(there())
    private var stroke = Color.Unspecified

    @AfterTest
    fun cleanup() = scope.cancel()

    @Composable
    private fun App(phone: Boolean, content: @Composable () -> Unit) = HuginnTheme(darkTheme = true, rowMetrics = if (phone) PhoneRowMetrics else DesktopRowMetrics, rootSurface = true) {
        stroke = MaterialTheme.colorScheme.outlineVariant
        CompositionLocalProvider(LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { opened += uri } }, content = content)
    }

    /** On a glass of [wide] by [tall] dp, with letters [large] times their size. */
    private fun on(wide: Int, tall: Int, large: Float = 1f, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(Size(wide * 2f, tall * 2f), Density(2f, large)) { block() }

    private fun SkikoComposeUiTest.row(phone: Boolean = true) {
        setContent { App(phone) { Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) { BuddyTownRow(ROW, buddy, onOpen = { presses++ }) } } }
        waitForIdle()
    }

    private fun SkikoComposeUiTest.dialog() {
        search.open()
        setContent { App(false) { BuddyTownDialog(search, buddy) } }
        waitForIdle()
    }

    private fun SkikoComposeUiTest.sheet(titled: Boolean = true) {
        search.open()
        setContent { App(true) { BuddyTownSheet(search, buddy, titled) } }
        waitForIdle()
    }

    private val SkikoComposeUiTest.field get() = onNodeWithTag(TOWN_FIELD_TAG)
    private fun SkikoComposeUiTest.town(i: Int) = onNodeWithTag("$TOWN_ROW_TAG$i")
    private fun SkikoComposeUiTest.towns() = onAllNodes(SemanticsMatcher("a town") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(TOWN_ROW_TAG) == true }).fetchSemanticsNodes().size
    private fun SkikoComposeUiTest.type(words: String) { field.performTextInput(words); waitForIdle() }
    private fun SkikoComposeUiTest.key(on: SemanticsNodeInteraction, key: Key) { on.performKeyInput { pressKey(key) }; waitForIdle() }
    private fun SkikoComposeUiTest.links(of: String = TOWN_CREDIT_TAG) = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(of)), useUnmergedTree = true)
    private fun SemanticsNodeInteraction.bounds(): Rect = fetchSemanticsNode().boundsInRoot

    /** What keeps its text from being read: a part of it is missing, or a line ends within a word. `null` where nothing does. */
    private fun SemanticsNodeInteraction.flaw(): String? {
        val got = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(got)
        val l = got.single()
        val words = l.layoutInput.text.text
        // Not hasVisualOverflow: that says yes to words that fit.
        val what = when {
            l.multiParagraph.didExceedMaxLines || l.getLineEnd(l.lineCount - 1) < words.length || l.multiParagraph.height > l.size.height + 1 -> "is cut"
            (0 until l.lineCount).any { l.getLineRight(it) - l.getLineLeft(it) > l.size.width + 1 } -> "goes out at the side"
            (1 until l.lineCount).any { !words[l.getLineStart(it) - 1].isWhitespace() } -> "is broken within a word"
            else -> return null
        }
        return "\"$words\" $what in ${l.size}, ${l.lineCount} lines"
    }

    private fun SemanticsNodeInteraction.assertWhole(which: String) = assertNull(flaw(), which)

    private fun SkikoComposeUiTest.shot(name: String) {
        val to = System.getenv("BUDDY_SHOTS")?.let(::File) ?: return
        waitForIdle()
        to.mkdirs()
        val roots = onAllNodes(isRoot())
        repeat(roots.fetchSemanticsNodes().size) { ImageIO.write(roots[it].captureToImage().toAwtImage(), "png", File(to, "$name-$it.png")) }
    }

    // ------------------------------------------------------------ the row

    @Test
    fun `without a town the row says so, and what its garden goes by`() = on(412, 400) {
        row()
        onNodeWithTag(ROW).assertTextEquals(BuddyTownWords.TITLE, BuddyTownWords.WITHOUT, BuddyTownWords.NOT_SET)
        onNodeWithTag(TOWN_CREDIT_TAG).assertDoesNotExist()
        onNodeWithTag(ROW).performClick()
        assertEquals(1, presses)
        shot("row-without")
    }

    @Test
    fun `with one it says which, and beside that whose data it is, each a link to them`() = on(412, 400) {
        buddy = there(portlands[1])
        row()
        onNodeWithTag(ROW).assertTextEquals(BuddyTownWords.TITLE, BuddyTownWords.WITH, "Portland, Maine")
        onNodeWithTag(TOWN_CREDIT_TAG).assertTextEquals("Weather data by Open-Meteo.com · CC BY 4.0 · Location data based on GeoNames. ${BuddyTownWords.DRAWN}")
        assertTrue(onNodeWithTag(TOWN_CREDIT_TAG).bounds().top >= onNodeWithTag(ROW).bounds().bottom + 4 * 2, "under the town, and clear of the mark of the row")
        assertEquals(3, links().fetchSemanticsNodes().size)
        repeat(3) { links()[it].performClick() }
        assertEquals(data.map { it.url }, opened)
        assertEquals(0, presses, "that opens no search")
        shot("row-with")
    }

    @Test
    fun `before the server has said there is nothing to say of it`() = on(412, 400) {
        buddy = BuddyState(available = true)
        row()
        onNodeWithTag(ROW).assertTextEquals(BuddyTownWords.TITLE, BuddyTownWords.WHAT)
        // A town of which it knows whose data there is none is shown without.
        buddy = there(oslo).let { it.copy(view = it.view?.copy(town = null)) }
        waitForIdle()
        onNodeWithTag(ROW).assertTextEquals(BuddyTownWords.TITLE, BuddyTownWords.WITH, "Oslo, Norway")
        onNodeWithTag(TOWN_CREDIT_TAG).assertDoesNotExist()
    }

    @Test
    fun `it can be read in large letters, on a narrow phone, and with a long name`() {
        val long = BuddyPlace("San Francisco", area = "California", country = "United States")
        for ((wide, large) in listOf(412 to 1f, 360 to 1f, 412 to 1.5f, 360 to 1.3f)) for (place in listOf(null, oslo, long)) on(wide, 700, large) {
            buddy = there(place)
            row()
            val which = "$wide dp, letters $large, ${place?.name}"
            for (words in listOf(BuddyTownWords.TITLE, place?.let(BuddyTownWords::where) ?: BuddyTownWords.NOT_SET, if (place == null) BuddyTownWords.WITHOUT else BuddyTownWords.WITH))
                onNodeWithText(words, useUnmergedTree = true).assertWhole(which)
            assertTrue(onNodeWithTag(ROW).bounds().height >= 48 * 2, which)
            shot("row-$wide-$large-${place?.name}")
        }
        // As long as they get, it leaves the title its half.
        on(412, 700) {
            buddy = there(BuddyPlace("Llanfairpwllgwyngyllgogerychwyrndrobwllllantysiliogogogoch", area = "Wales", country = "United Kingdom"))
            row()
            onNodeWithText(BuddyTownWords.TITLE, useUnmergedTree = true).assertWhole("a long name")
            assertNotNull(onNodeWithText("Llanfair", substring = true, useUnmergedTree = true).flaw(), "the name itself is broken")
        }
    }

    // ------------------------------------------------------------ the search, with a keyboard

    @Test
    fun `it has the keyboard at once, and says what is told to whom`() = on(900, 700) {
        dialog()
        field.assertIsFocused()
        onNodeWithText(BuddyTownWords.TOLD).assertExists()
        onNodeWithTag(TOWN_NONE_TAG).assertDoesNotExist()
        onNodeWithTag(TOWN_CREDIT_TAG).assertDoesNotExist()
        assertEquals(0, towns())
        shot("dialog-empty")
        key(field, Key.Escape)
        assertNull(search.state.value, "it is closed")
        field.assertDoesNotExist()
    }

    @Test
    fun `it shows that it has the keyboard`() {
        fun SkikoComposeUiTest.shows() {
            // The words in the field go up to its edge then.
            val words = onNodeWithText(BuddyTownWords.FIELD, useUnmergedTree = true).bounds()
            assertTrue(words.bottom < field.bounds().center.y, "$words in ${field.bounds()}")
        }
        on(900, 700) { dialog(); shows() }
        on(412, 915) { sheet(); shows() }
    }

    @Test
    fun `closed there is nothing`() = on(900, 700) {
        setContent { App(false) { BuddyTownDialog(search, buddy); BuddyTownSheet(search, buddy) } }
        field.assertDoesNotExist()
        onNodeWithText(BuddyTownWords.TOLD).assertDoesNotExist()
    }

    @Test
    fun `each town is one thing to read, with its area and its country`() = on(900, 700) {
        dialog()
        type("P")
        assertEquals(emptyList(), asked)
        type("ort")
        assertEquals(listOf("Port"), asked)
        assertEquals(10, towns())
        town(1).assertTextEquals("Portland", "Maine, United States")
        assertTrue(hasClickAction().matches(town(1).fetchSemanticsNode()))
        // How many there are is told by itself, to those who cannot see the list.
        onNodeWithText("10 towns").fetchSemanticsNode().let { assertEquals(LiveRegionMode.Polite, it.config[SemanticsProperties.LiveRegion]) }
        onNodeWithTag(TOWN_CREDIT_TAG).assertTextEquals("Location data based on GeoNames · Open-Meteo.com")
        // Through the app's own way to the browser, over a dialog as well.
        repeat(2) { links()[it].performClick() }
        assertEquals(whose.map { it.url }, opened)
        shot("dialog-towns")
        town(1).performClick()
        waitForIdle()
        assertEquals(listOf<BuddyPlace?>(portlands[1]), picked)
        field.assertDoesNotExist()
    }

    @Test
    fun `the arrows walk through the towns, and Enter picks`() = on(900, 700) {
        dialog()
        // There is nowhere to go yet.
        key(field, Key.DirectionDown)
        field.assertIsFocused()
        type("Port")
        key(field, Key.DirectionUp)
        field.assertIsFocused()
        key(field, Key.DirectionDown)
        town(0).assertIsFocused()
        key(town(0), Key.DirectionUp)
        field.assertIsFocused()
        key(field, Key.DirectionDown)
        for (i in 0 until 9) { key(town(i), Key.DirectionDown); town(i + 1).assertIsFocused() }
        shot("dialog-last")
        key(town(9), Key.DirectionDown)
        town(9).assertIsFocused()
        key(town(9), Key.DirectionUp)
        assertEquals(emptyList(), picked)
        key(town(8), Key.Enter)
        assertEquals(listOf<BuddyPlace?>(portlands[8]), picked)
        assertNull(search.state.value)
    }

    @Test
    fun `Enter goes to the first town, and only a second one picks it`() = on(900, 700) {
        dialog()
        type("Port")
        key(field, Key.Enter)
        town(0).assertIsFocused()
        assertEquals(emptyList(), picked)
        assertEquals(listOf("Port"), asked, "they are there already")
        key(town(0), Key.Enter)
        assertEquals(listOf<BuddyPlace?>(portlands[0]), picked)
    }

    @Test
    fun `Enter that is held down goes to the first town, and no further`() = on(900, 700) {
        dialog()
        type("Port")
        field.performKeyInput { keyDown(Key.Enter); advanceEventTime(1_200); keyUp(Key.Enter) }
        waitForIdle()
        town(0).assertIsFocused()
        assertEquals(emptyList(), picked)
        key(town(0), Key.Spacebar)
        assertEquals(listOf<BuddyPlace?>(portlands[0]), picked)
    }

    @Test
    fun `the keyboard goes on after a press of the mouse`() = on(900, 700) {
        dialog()
        type("Port")
        field.performClick()
        key(field, Key.DirectionDown)
        town(0).assertIsFocused()
        field.performClick()
        key(field, Key.Enter)
        town(0).assertIsFocused()
        assertEquals(emptyList(), picked)
    }

    @Test
    fun `asked for with Enter, the towns have the keyboard once they are there, unless somebody types on`() = on(900, 700) {
        dialog()
        gate = CompletableDeferred()
        type("Port")
        key(field, Key.Enter)
        field.assertIsFocused()
        gate!!.complete(Unit)
        waitForIdle()
        town(0).assertIsFocused()

        field.performClick()
        gate = CompletableDeferred()
        type("l")
        key(field, Key.Enter)
        type("a")
        gate!!.complete(Unit)
        waitForIdle()
        assertEquals("Portla", search.state.value?.of)
        field.assertIsFocused()
    }

    @Test
    fun `there is no town to go to where nothing was found`() = on(900, 700) {
        buddy = there(oslo)
        dialog()
        type("Xy")
        onNodeWithText(BuddyTownWords.NONE).assertExists()
        shot("dialog-nothing")
        key(field, Key.Enter)
        field.assertIsFocused()
        assertEquals(emptyList(), picked, "that would be to take the town away")
    }

    @Test
    fun `a town that is set can be taken away, at the end of the list`() = on(900, 700) {
        buddy = there(oslo)
        dialog()
        onNodeWithTag(TOWN_NONE_TAG).assertTextEquals(BuddyTownWords.NO_TOWN, BuddyTownWords.CLOCK)
        shot("dialog-set")
        type("Port")
        assertTrue(onNodeWithTag(TOWN_NONE_TAG).performScrollTo().bounds().top >= town(9).bounds().bottom)
        key(field, Key.DirectionDown)
        for (i in 0 until 9) key(town(i), Key.DirectionDown)
        key(town(9), Key.DirectionDown)
        onNodeWithTag(TOWN_NONE_TAG).assertIsFocused()
        key(onNodeWithTag(TOWN_NONE_TAG), Key.Enter)
        assertEquals(listOf<BuddyPlace?>(null), picked)
        assertNull(search.state.value)
    }

    @Test
    fun `while it asks nothing moves`() {
        fun SkikoComposeUiTest.places() = listOf(field, town(0), town(3), onNodeWithText("10 towns"), onNodeWithText(BuddyTownWords.TOLD), onNodeWithTag(TOWN_CREDIT_TAG)).map { it.bounds() }
        fun SkikoComposeUiTest.asks() {
            type("Port")
            val before = places()
            gate = CompletableDeferred()
            type("l")
            assertEquals(true, search.state.value?.asks)
            assertEquals(before, places())
            shot("asks")
            gate!!.complete(Unit)
            waitForIdle()
            assertEquals(false, search.state.value?.asks)
            assertEquals(before, places(), "as many towns, in the same places")
            search.close()
            waitForIdle()
        }
        on(900, 700) { dialog(); asks() }
        on(412, 915) { sheet(); asks() }
    }

    @Test
    fun `the field stays where it is, whatever is found`() {
        fun SkikoComposeUiTest.holds() {
            val top = field.bounds().top
            // With nothing in it, it is a hair taller here. Nothing is asked for one letter.
            type("P")
            val before = field.bounds()
            assertEquals(top, before.top, "one letter")
            type("ort")
            assertEquals(before, field.bounds(), "ten towns")
            field.performTextClearance()
            type("Xy")
            assertEquals(before, field.bounds(), "none")
            answer = { null to "too many names in one minute: try again in a while" }
            type("z")
            assertEquals(before, field.bounds(), "an error")
            answer = found
            search.close()
            waitForIdle()
        }
        on(900, 700) { dialog(); holds() }
        on(412, 915) { sheet(); holds() }
    }

    @Test
    fun `in a dialog a line says that the towns go on`() = on(900, 700) {
        /** Where there are lines from one side of the list to the other. */
        fun lines(): List<Float> {
            val at = field.bounds()
            val roots = onAllNodes(isRoot())
            val glass = roots[roots.fetchSemanticsNodes().lastIndex].captureToImage().toPixelMap()
            val rows = (at.bottom.toInt() until glass.height).filter { y -> (at.left.toInt() + 4 until at.right.toInt() - 4 step 8).all { x -> glass[x, y] == stroke } }
            return rows.filter { it - 1 !in rows }.map { it.toFloat() }
        }
        buddy = there(oslo)
        dialog()
        assertEquals(emptyList(), lines(), "it is all there")
        type("Port")
        val all = towns()
        assertEquals(10, all)
        lines().let { assertEquals(1, it.size, "$it"); assertTrue(it.single() > town(4).bounds().bottom, "$it") }
        town(5).performScrollTo()
        assertEquals(2, lines().size, "on both sides")
        onNodeWithTag(TOWN_NONE_TAG).performScrollTo()
        // The other one stands between the towns and the way to have none.
        lines().let { assertEquals(2, it.size, "$it"); assertTrue(it[0] < town(7).bounds().top && it[1] >= town(9).bounds().bottom, "$it") }
    }

    @Test
    fun `in the smallest window all of it is there`() = on(480, 560) {
        buddy = there(oslo)
        dialog()
        type("Port")
        shot("dialog-small")
        val all = listOf(field, town(0), town(1), onNodeWithText(BuddyTownWords.TOLD), onNodeWithTag(TOWN_CREDIT_TAG), onNodeWithText("Close"))
        all.map { it.bounds() }.zipWithNext { one, next -> assertTrue(one.height >= 28 && one.top >= 0 && one.bottom <= next.top && next.bottom <= 560 * 2, "$one, $next") }
        onNodeWithText(BuddyTownWords.TOLD).assertWhole("the smallest window")
        key(field, Key.DirectionUp)
        key(field, Key.DirectionDown)
        for (i in 0 until 10) key(town(i), Key.DirectionDown)
        onNodeWithTag(TOWN_NONE_TAG).assertIsFocused()
        assertTrue(onNodeWithTag(TOWN_NONE_TAG).bounds().height >= 48 * 2, "it comes into view")
    }

    @Test
    fun `why there is no answer stands there in the server's words, and it can be asked again`() = on(900, 700) {
        dialog()
        answer = { null to "too many names in one minute: try again in a while" }
        type("Port")
        val said = onNodeWithText("too many names in one minute: try again in a while")
        assertEquals(LiveRegionMode.Polite, said.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        assertEquals(0, towns())
        shot("dialog-wrong")
        answer = { BuddyPlaces(portlands, whose) to null }
        onNodeWithText(BuddyTownWords.AGAIN).performClick()
        waitForIdle()
        assertEquals(listOf("Port", "Port"), asked)
        assertEquals(10, towns())
        said.assertDoesNotExist()
        onNodeWithText(BuddyTownWords.AGAIN).assertDoesNotExist()
    }

    @Test
    fun `a town that could not be set stands there still, with the reason`() = on(900, 700) {
        dialog()
        type("Port")
        refusal = "This server did not answer"
        town(2).performClick()
        waitForIdle()
        onNodeWithText("This server did not answer").assertExists()
        assertEquals(10, towns())
        onNodeWithText(BuddyTownWords.AGAIN).assertDoesNotExist()
        refusal = null
        town(2).performClick()
        waitForIdle()
        assertEquals(2, picked.size)
        assertNull(search.state.value)
    }

    @Test
    fun `nobody picks what they have not looked at`() = on(900, 700) {
        buddy = there(oslo)
        dialog()
        gate = CompletableDeferred()
        type("Port")
        // The arrow is for the towns that are to come, and not for the way to take the town away, which is all there is yet.
        key(field, Key.DirectionDown)
        field.assertIsFocused()
        gate!!.complete(Unit)
        waitForIdle()
        town(0).assertIsFocused()

        // The tab key goes to what there is: here to a town of the last name, and others come in their place.
        field.performClick()
        gate = CompletableDeferred()
        type("l")
        key(field, Key.Tab)
        repeat(5) { key(town(it), Key.DirectionDown) }
        town(5).assertIsFocused()
        answer = { BuddyPlaces(portlands.take(2), whose) to null }
        gate!!.complete(Unit)
        waitForIdle()
        assertEquals(2, towns())
        field.assertIsFocused()
        assertEquals(emptyList(), picked)
    }

    // ------------------------------------------------------------ the search, under a thumb

    @Test
    fun `on a phone every town is tall enough for a thumb, and a press sets it`() = on(412, 915) {
        buddy = there(oslo)
        sheet()
        onNodeWithText(BuddyTownWords.TITLE).assertExists()
        field.assertIsFocused()
        type("Port")
        repeat(10) { assertTrue(town(it).performScrollTo().bounds().height >= 48 * 2, "town $it") }
        assertTrue(onNodeWithTag(TOWN_NONE_TAG).performScrollTo().bounds().height >= 48 * 2)
        shot("sheet-end")
        town(1).performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf<BuddyPlace?>(portlands[1]), picked)
        field.assertDoesNotExist()
    }

    @Test
    fun `the search key of a phone asks at once`() = on(412, 915) {
        sheet()
        answer = { null to "nobody can say just now which towns there are: try again in a while" }
        type("Port")
        answer = { BuddyPlaces(portlands.take(1), whose) to null }
        field.performImeAction()
        waitForIdle()
        assertEquals(listOf("Port", "Port"), asked)
        assertEquals(1, towns())
        onNodeWithText("1 town").assertExists()
        shot("sheet-one")
    }

    @Test
    fun `everything of it can be reached with the keyboard up, on a turned phone, and in large letters`() {
        for ((wide, tall, large) in listOf(Triple(412, 560, 1f), Triple(412, 560, 1.5f), Triple(915, 190, 1f), Triple(780, 190, 1.3f), Triple(360, 500, 2f))) on(wide, tall, large) {
            buddy = there(oslo)
            sheet(titled = tall > 300)
            val which = "$wide x $tall, letters $large"
            if (tall < 300) onNodeWithText(BuddyTownWords.TITLE).assertDoesNotExist()
            type("Port")
            shot("sheet-$wide-$tall-$large")
            val glass = Rect(0f, 0f, wide * 2f, tall * 2f)
            for (one in List(10) { town(it) } + onNodeWithTag(TOWN_NONE_TAG)) {
                val at = one.performScrollTo().bounds()
                assertTrue(at.top >= glass.top && at.bottom <= glass.bottom + 1 && at.left >= 0 && at.right <= glass.right, "$which: $at")
            }
            onNodeWithText("Maine, United States", useUnmergedTree = true).assertWhole(which)
            onNodeWithText(BuddyTownWords.TOLD).performScrollTo().assertWhole(which)
            val end = onNodeWithTag(TOWN_CREDIT_TAG).performScrollTo()
            assertTrue(end.bounds().bottom <= glass.bottom, "$which: ${end.bounds()}")
            shot("sheet-$wide-$tall-$large-end")
            search.close()
            waitForIdle()
        }
    }

    private companion object {
        const val ROW = "appearance.buddy-town"
    }
}
