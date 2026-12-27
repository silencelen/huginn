package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is said of the weather in the town its garden is in, and of what the buddy does because of that. */
class GardenRainWordsTest {
    private fun says(does: String?, pose: String = "idle", mood: String = "content", outing: BuddyOuting? = null, weather: String = "clear", outfit: String = "", busy: BuddyBusy? = does?.let { BuddyBusy(it) }) =
        BuddyWords.state(Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = pose, mood = mood, energy = 64, weather = weather, outfit = outfit)), outing, busy = busy)

    // ------------------------------------------------------------ at home

    @Test
    fun `it says what it does because of the weather`() {
        assertEquals("at a window of its library, watching the rain · 64%", says("watches"))
        assertEquals("jumping into the puddles · 64%", says("splashes"))
        assertEquals("building a snowman · 64%", says("snowman"))
        assertEquals("on the pond, skating · 64%", says("skates"))
    }

    @Test
    fun `and in a word or two where there is no room for more`() {
        assertEquals("at a window of its library", BuddyWords.place(BuddyBusy("watches")))
        assertEquals("jumping into the puddles", BuddyWords.place(BuddyBusy("splashes")))
        assertEquals("building a snowman", BuddyWords.place(BuddyBusy("snowman")))
        assertEquals("on the pond", BuddyWords.place(BuddyBusy("skates")))
    }

    @Test
    fun `with something else on its mind that is what there is to say`() {
        assertEquals("at a window of its library, delighted · 64%", says("watches", pose = "happy", mood = "delighted"))
        assertEquals("on the pond, delighted · 64%", says("skates", pose = "happy", mood = "delighted"))
        assertEquals("delighted · 64%", says("splashes", pose = "happy", mood = "delighted"))
    }

    @Test
    fun `a screen reader says that of its picture`() =
        assertEquals("Skaii, at a window of its library, watching the rain", BuddyWords.picture(BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle", mood = "content")), busy = BuddyBusy("watches"))))

    // ------------------------------------------------------------ on a trip

    private val inside = BuddyOuting(1, "mountains", "there", "inside")

    @Test
    fun `in its room out there it waits for the rain to be over or for the storm`() {
        assertEquals("in the mountains, out of the rain · 64%", says(null, outing = inside))
        assertEquals("in the mountains, out of the rain · 64%", says(null, outing = inside, weather = "cloudy"))
        // Something is wrong on the server: that is a storm, whatever it is like in the town.
        assertEquals("in the mountains, out of the storm · 64%", says(null, outing = inside, weather = "storm"))
        assertEquals("in the mountains, out of the storm · 64% · server in trouble", says(null, outing = inside, weather = "outage", outfit = BuddyMood.HELMET))
        // A server that does not say knows of no rain.
        assertEquals("in the mountains, out of the storm · 64%", says(null, outing = inside, weather = ""))
    }

    private val hut = GardenOuting(seq = 1, to = "sea", shelter = "hut", phase = GardenOuting.THERE, day = 1, does = "inside", inside = true)

    @Test
    fun `whoever comes to its garden reads what it waits for in there`() {
        for (wet in listOf(GardenPicture.RAIN, GardenPicture.SHOWER)) assertEquals("Skaii waits in its hut until the rain is over.", GardenWords.outing("Skaii", hut, wet))
        for (other in listOf(GardenPicture.STORM, GardenPicture.FOG, null, GardenPicture.SNOW)) assertEquals("Skaii waits in its hut until the storm is over.", GardenWords.outing("Skaii", hut, other))
        // It sleeps in the rain as on any other night.
        assertEquals("Skaii sleeps in its hut by the sea.", GardenWords.outing("Skaii", hut.copy(does = GardenOuting.SLEEPS), GardenPicture.RAIN))
        assertEquals("Skaii is by the sea.", GardenWords.outing("Skaii", hut.copy(inside = false, does = "look"), GardenPicture.RAIN))
    }

    // ------------------------------------------------------------ the weather itself

    @Test
    fun `it says that it rains or snows there and where that is`() {
        assertEquals("It is raining in Oslo.", GardenWords.town(GardenPicture.RAIN, "Oslo"))
        assertEquals("It is raining in Oslo.", GardenWords.town(GardenPicture.SHOWER, "Oslo"))
        assertEquals("It is snowing in Oslo.", GardenWords.town(GardenPicture.SNOW, "Oslo"))
    }

    @Test
    fun `of anything else it says nothing and without a town nothing at all`() {
        for (other in listOf(GardenPicture.GREY, GardenPicture.MIST, GardenPicture.STORM, GardenPicture.FOG, "hail", "", null)) assertNull(GardenWords.town(other, "Oslo"), "$other")
        for (none in listOf(null, "", " ")) assertNull(GardenWords.town(GardenPicture.RAIN, none))
    }

    @Test
    fun `no weather of the town is trouble on the server`() {
        for (one in listOf(GardenPicture.RAIN, GardenPicture.SHOWER, GardenPicture.SNOW, GardenPicture.GREY, GardenPicture.MIST)) {
            assertNull(GardenWords.weather(one), one)
            assertNull(BuddyWords.trouble(BuddyMood(weather = one)), one)
        }
        // And of that there is a word still.
        assertEquals("There is a storm: the server can't keep up.", GardenWords.weather(GardenPicture.STORM))
    }

    // ------------------------------------------------------------ a day of it

    private fun day(rain: Double = 0.0, snow: Double = 0.0, storm: Double = 0.0) = GardenWords.happened(GardenDay(day = "2026-12-24", kind = "calm", visits = 1.0, rain = rain, snow = snow, storm = storm))

    @Test
    fun `a day says that it rained and for how long and that it snowed`() {
        assertEquals("You came by once. It rained for 2 hours.", day(rain = 121.0))
        assertEquals("You came by once. It rained for 40 minutes.", day(rain = 40.0))
        assertEquals("You came by once. It snowed.", day(snow = 200.0))
        assertEquals("You came by once. It rained for 40 minutes. It snowed.", day(rain = 40.0, snow = 5.0))
        // Trouble on the server is that, and comes first.
        assertEquals("You came by once. There was a storm for 3 hours. It rained for 40 minutes.", day(rain = 40.0, storm = 180.0))
        assertFalse(day().let { "rain" in it || "snow" in it })
        assertTrue(GardenWords.happened(GardenDay(rain = 95.0)) == "It rained for 2 hours.", "that is something that happened")
    }
}
