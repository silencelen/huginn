package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBuilt
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenSun
import com.silencelen.huginn.data.GardenSunset
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.data.SentFile
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.SentFileHost
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenSounds
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** The weather of its town in the garden: the buddy under its umbrella wherever it is out there, and what the rain does to all else. */
@OptIn(ExperimentalTestApi::class)
class GardenRainTest : GardenRig() {
    private val stands = Color(0xFF2050F0)
    private val walks = Color(0xFF50A0F0)

    /** The columns and the rows of the garden in which more than its handle is painted in this colour, or in that [other] one. Null: none. */
    private fun ComposeUiTest.painted(ink: Color, other: Color = ink): Pair<IntRange, IntRange>? {
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        val zero = spot(0, 0)
        val rows = (0 until all.height).associateWith { y -> (0 until all.width).filter { x -> all[x, y].let { it == ink || it == other } } }.filterValues { it.size > 2 * PX }
        if (rows.isEmpty()) return null
        fun of(at: Int, from: Float) = Math.floorDiv((at - from + 1).toInt(), PX)
        return of(rows.values.minOf { it.first() }, zero.x)..of(rows.values.maxOf { it.last() }, zero.x) to of(rows.keys.min(), zero.y)..of(rows.keys.max(), zero.y)
    }

    /** The top of its umbrella over one that has its feet on this column and row: 36 columns of it, which begin 16 to the left of its foot. */
    private fun top(x: Int, y: Int, right: Boolean = false): Pair<IntRange, IntRange> = (if (right) x - 4 - 19..x - 4 + 16 else x + 4 - 16..x + 4 + 19) to y - 47..y - 36

    private fun rains() { weather = GardenPicture.RAIN; over = umbrella }

    /** The garden hears of what is so now. */
    private fun ComposeUiTest.hears(what: String, done: () -> Boolean) { keeper.look(); until(what, done) }

    // ------------------------------------------------------------ its umbrella

    @Test
    fun `it stands under its umbrella and before it`() = runComposeUiTest {
        rains()
        show()
        until("its umbrella") { there("over") }
        assertEquals(top(150, 154), painted(stands))
        // Its handle goes down beside it, and behind it: there one sees the buddy.
        assertTrue(colour(spot(154, 154 - 12)) !in listOf(stands, walks))
        assertEquals(stands, colour(spot(154, 154 - 34)))
        assertNull(painted(walks))
        // It is of no use to anybody's hand or ear: that is the buddy.
        assertEquals(null, node("over").fetchSemanticsNode().config.let { config -> if (SemanticsProperties.ContentDescription in config) config[SemanticsProperties.ContentDescription] else null })
        node("it").fetchSemanticsNode()
    }

    @Test
    fun `where it goes that goes along and is turned with it`() = runComposeUiTest {
        rains()
        show()
        until("its umbrella") { there("over") }
        press(Key.MoveEnd)
        var right = 0
        watch(9_000, "it comes along", look = {
            assertTrue(there("over"))
            painted(walks)?.let { (columns) -> val x = column("it"); if (columns.last - columns.first == 35 && x < 250) { right++; assertEquals(x - 4 - 19, columns.first.toFloat(), 2f) } }
        }) { column("it") > 200 && painted(stands) != null }
        assertTrue(right > 3, "$right")
        // And to the left again.
        press(Key.MoveHome)
        var left = 0
        watch(9_000, "it comes back", look = { painted(walks)?.let { (columns) -> val x = column("it"); if (columns.last - columns.first == 35) { left++; assertEquals(x + 4 - 16, columns.first.toFloat(), 2f) } } }) { column("it") < 100 && painted(stands) != null }
        assertTrue(left > 3, "$left")
    }

    @Test
    fun `it comes with the rain and goes with it`() = runComposeUiTest {
        show()
        assertFalse(there("over"))
        rains()
        hears("its umbrella") { there("over") }
        weather = null
        over = null
        hears("it is folded") { !there("over") }
    }

    @Test
    fun `somebody has it by the scruff and it has no umbrella until it is down again`() = runComposeUiTest {
        toys = true
        rains()
        show()
        until("its toys") { keeper.state.value.lifted != null && there("over") }
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        assertFalse(there("over"))
        tap("puts")
        watch(9_000, "it is down and has it again") { there("over") }
    }

    @Test
    fun `after its ball it runs with it`() = runComposeUiTest {
        toys = true
        rains()
        show()
        until("its toys") { keeper.state.value.ball != null && there("over") }
        visit.play(GardenGame.Kind.BALL)
        var ran = 0
        watch(20_000, "it has brought it", look = { if (painted(walks) != null) ran++; assertTrue(there("over")) }) { played.isNotEmpty() }
        assertTrue(ran > 5, "$ran")
    }

    @Test
    fun `behind a bush nothing sticks out that would tell where it is`() = runComposeUiTest {
        toys = true
        rains()
        show()
        until("its toys") { keeper.state.value.bush != null && there("over") }
        visit.play(GardenGame.Kind.HIDE)
        until("the bushes") { there("bush0") }
        watch(9_000, "it has hidden") { !there("over") }
        pass(1_000)
        assertNull(painted(stands, walks))
        var n = 0
        while (there("bush0")) { tap("bush$n"); check(++n <= 4) { "it is behind none of them" } }
        watch(9_000, "it is found and has it again") { there("over") }
    }

    @Test
    fun `up its ladder it has none and on its way over the grass it has`() = runComposeUiTest {
        builds = listOf(patch, tower)
        rains()
        show()
        until("its umbrella") { there("over") }
        atHome = stars
        buddy.value = there.busy("stars")
        hears("its way") { keeper.state.value.garden!!.busy != null }
        watch(20_000, "it climbs", look = { if (feet("it") > spot(0, 153).y) assertTrue(there("over"), "it is on the grass") }) { feet("it") < spot(0, 120).y }
        assertFalse(there("over"))
        watch(9_000, "it is up there") { there("with.rail") }
        assertFalse(there("over"))
    }

    @Test
    fun `a way of its own carries both of them`() = runComposeUiTest {
        // It jumps along the puddles, and it is one of a newer server that has its umbrella up meanwhile.
        atHome = GardenBusy("splashes", at = listOf(100, 154), right = true, things = listOf(GardenWith("splash", listOf(0, 0), rides = listOf(1), sheet = "splash")), way = listOf(GardenLeg(listOf(100, 154), 1_500), GardenLeg(listOf(100, 154), 1_500, up = 20), GardenLeg(listOf(160, 154), 1_500), GardenLeg(listOf(160, 154), 1_500, clip = "walk")))
        buddy.value = there.busy("splashes")
        rains()
        show()
        watch(9_000, "it jumps") { there("with.splash") && painted(stands).let { it != null && it.second.first < 154 - 47 - 15 } }
        val (columns, rows) = painted(stands)!!
        assertEquals(36 to 12, columns.last - columns.first + 1 to rows.last - rows.first + 1)
        assertEquals(column("it") - 4 - 19, columns.first.toFloat(), 2f)
    }

    @Test
    fun `out there it has it over it as well and in its bed there it has none`() = runComposeUiTest {
        far = true
        trip = fires.copy(does = "castle", things = emptyList())
        rains()
        show()
        until("its umbrella") { there("over") && inView("it") }
        // It looks to the right for what it does there.
        assertEquals(top(760, 154, right = true), painted(stands))
        trip = sleeps
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        hears("it is in there") { keeper.state.value.garden!!.outing!!.inside }
        visit.goInto("hut")
        until("its bed") { there("room") && there("bed") }
        assertFalse(there("over"))
    }

    @Test
    fun `while it talks with Huginn it holds it and what it says is over that`() = runComposeUiTest {
        night = true
        huginn = comesBy.copy(now = false)
        atHome = tells
        rains()
        show()
        until("they are at it") { there("huginn.sits") && there("over") }
        var said = 0
        for (i in 1..200) {
            pass(100)
            assertEquals(top(178, 154, right = true), painted(stands), "nothing lies over that")
            if (there("said.buddy.book") && ++said == 5) break
        }
        assertEquals(5, said)
    }

    @Test
    fun `in its houses it needs none`() = runComposeUiTest {
        rains()
        show()
        until("its umbrella") { there("over") }
        intoLibrary()
        watch(9_000, "it is in there with them") { there("room") && there("it") }
        settle()
        assertFalse(there("over"))
        visit.leave()
        until("outside again") { there("silo") }
        watch(9_000, "and out here it has it") { there("over") }
    }

    @Test
    fun `asleep out on the grass it lies under it`() = runComposeUiTest {
        night = true
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        rains()
        show()
        until("its umbrella") { there("over") }
        assertEquals(top(150, 154), painted(stands))
    }

    @Test
    fun `where nothing moves it is there all the same`() = runComposeUiTest {
        rains()
        show(moves = false)
        until("its umbrella") { there("over") }
        val was = painted(stands)
        assertEquals(top(150, 154), was)
        pass(3_000)
        assertEquals(was, painted(stands))
    }

    @Test
    fun `whoever takes a picture of it has the umbrella on that as well`() = runComposeUiTest {
        val saved = mutableListOf<ByteArray>()
        files = object : SentFileHost {
            override suspend fun fetch(id: String) = error("nothing is fetched for this")
            override suspend fun download(file: SentFile, bytes: ByteArray): String { saved += bytes; return "Saved to Downloads" }
            override suspend fun open(file: SentFile, bytes: ByteArray): String? = null
        }
        rains()
        show(moves = false)
        until("its umbrella") { there("over") }
        node("camera").performClick()
        until("a picture") { there("print") }
        tap("print")
        node("card.save").performClick()
        until("the file") { saved.isNotEmpty() }
        val image = assertNotNull(ImageIO.read(saved.single().inputStream()))
        // The top of it is 36 by 12, and each of those is many by many on the paper.
        val inked = (0 until image.height).sumOf { y -> (0 until image.width).count { x -> image.getRGB(x, y) and 0xFFFFFF == 0x2050F0 } }
        assertTrue(inked > 36 * 12 * 40, "$inked")
    }

    @Test
    fun `until its picture is here there is none and nothing waits for that`() = runComposeUiTest {
        rains()
        lacks = setOf("over")
        show()
        assertTrue(there("it") && !there("over"))
        press(Key.MoveEnd)
        watch(9_000, "it comes along") { column("it") > 200 }
    }

    // ------------------------------------------------------------ the evening

    private fun evening() {
        dusk = true
        ends = List(300) { 90 }
        sunset = GardenSunset(-10_000, 300_000, listOf(GardenSun(listOf(180, 70), 40)), "sunset")
    }

    @Test
    fun `a shower that begins while the sun is half down takes that away`() = runComposeUiTest {
        evening()
        show()
        assertTrue(there("sun.0"))
        assertNotNull(painted(Color(0xFFFFC080)))
        // The server has neither the red sky nor the sun in that.
        weather = GardenPicture.SHOWER
        over = umbrella
        dusk = false
        sunset = null
        hears("the shower") { there("over") }
        assertFalse(there("sun.0"))
        assertNull(painted(Color(0xFFFFC080)))
    }

    @Test
    fun `in the rain nobody sees the sun go down whatever is said of it`() = noSun(GardenPicture.RAIN)
    @Test
    fun `nor in the snow`() = noSun(GardenPicture.SNOW)
    @Test
    fun `nor behind clouds`() = noSun(GardenPicture.GREY)
    @Test
    fun `nor in the mist`() = noSun(GardenPicture.MIST)
    @Test
    fun `nor in a shower`() = noSun(GardenPicture.SHOWER)

    private fun noSun(one: String) = runComposeUiTest {
        weather = one
        evening()
        show()
        until("the sheet of it") { keeper.state.value.sunset != null }
        assertFalse(there("sun.0"), one)
        assertNull(painted(Color(0xFFFFC080)))
    }

    // ------------------------------------------------------------ what is said

    private fun BuddyState.busy(does: String) = copy(view = view!!.copy(busy = BuddyBusy(does, right = true), buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = "idle", mood = "content", energy = 64, settled = true))))
    private fun inOslo(from: BuddyState = there) = from.copy(view = from.view!!.copy(settings = from.view!!.settings.copy(place = BuddyPlace("Oslo", country = "Norway", tz = "Europe/Oslo"))))

    @Test
    fun `under the buddy is said that it rains and where`() = runComposeUiTest {
        buddy.value = inOslo()
        rains()
        show()
        visit.show(GardenCard.Home)
        until("its bubbles") { "treat" in round() }
        onNodeWithTag("buddy.page.weather").assertTextEquals("It is raining in Oslo.")
        // As it clears up there is nothing to say of it.
        weather = GardenPicture.GREY
        over = null
        keeper.look()
        until("it is over") { keeper.state.value.land!!.weather == GardenPicture.GREY }
        onNodeWithTag("buddy.page.weather").assertDoesNotExist()
        // Trouble on the server is said as ever.
        weather = GardenPicture.STORM
        keeper.look()
        until("a storm") { keeper.state.value.land!!.weather == GardenPicture.STORM }
        onNodeWithTag("buddy.page.weather").assertTextEquals("There is a storm: the server can't keep up.")
    }

    @Test
    fun `out of the rain in its hut it says so`() = runComposeUiTest {
        far = true
        trip = sleeps.copy(does = "inside")
        weather = GardenPicture.RAIN
        show()
        until("the words") { there("today") }
        node("today").says("Skaii waits in its hut until the rain is over.")
    }
    private fun SemanticsNodeInteraction.says(words: String) =
        assertTrue(fetchSemanticsNode().let { node -> (listOf(node) + node.children).any { it.config.let { c -> SemanticsProperties.Text in c && c[SemanticsProperties.Text].any { t -> t.text == words } } } }, words)

    @Test
    fun `its snowman has a card as all that it builds has`() = runComposeUiTest {
        season = GardenPicture.WINTER
        builds = listOf(GardenBuilt("snowman", "A snowman", "It has a head by now. It built it on 24 December."))
        show()
        press(Key.MoveEnd)
        tap("build.snowman")
        assertEquals("A snowman", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
    }

    // ------------------------------------------------------------ what is heard

    private val quiet = object : TunePlayer { override fun play(samples: ShortArray): TuneRun? = null }
    private val endless = object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }

    @Test
    fun `the rain is heard and a winter without snow is`() = runComposeUiTest {
        sounds = GardenSounds(endless, quiet)
        season = GardenPicture.BARE
        rains()
        show()
        watch(6_000, "that") { sounds!!.around.value?.weather == GardenPicture.RAIN }
        assertTrue(sounds!!.around.value!!.let { it.bare && !it.winter && !it.window && !it.silent })
    }

    @Test
    fun `its steps crunch where snow lies`() = walks(GardenPicture.WINTER) { assertTrue(it > 0, "$it") }
    @Test
    fun `and on the brown grass of a winter without any they do not`() = walks(GardenPicture.BARE) { assertEquals(0, it) }

    /** It goes along with them to the other end of the garden, and so many of its steps are heard. */
    private fun walks(at: String, check: (Int) -> Unit) = runComposeUiTest {
        val heard = CopyOnWriteArrayList<ShortArray>()
        sounds = GardenSounds(endless, object : TunePlayer { override fun play(samples: ShortArray): TuneRun? { heard += samples; return null } })
        scope.launch { sounds!!.follow(flowOf(true)) }
        season = at
        show()
        press(Key.MoveEnd)
        watch(9_000, "it comes along") { column("it") > 200 }
        check(heard.size)
    }
}
