package com.silencelen.huginn

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.wall.LandArt
import com.silencelen.huginn.wall.LandPicture
import com.silencelen.huginn.wall.LandShown
import com.silencelen.huginn.wall.LandStill
import com.silencelen.huginn.wall.LandThing
import com.silencelen.huginn.wall.art
import com.silencelen.huginn.wall.landFrame
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** The buddy's land behind everything else on the phone: how it fills a screen, and what is painted in it. */
class GardenWallTest {
    /** A screen by its pixels and its density. */
    private data class Screen(val wide: Int, val tall: Int, val density: Float) { val turned get() = Screen(tall, wide, density) }
    private val phone = Screen(1080, 2400, 2.625f)
    private val phones = listOf(phone, Screen(1440, 3120, 3.5f), Screen(1080, 2640, 2.625f), Screen(1080, 2400, 3f), Screen(720, 1600, 2f), Screen(904, 2316, 2.8125f))
    /** Those as well on their side, one that folds, open both ways, and a tablet. */
    private val screens = phones + phones.map { it.turned } + listOf(Screen(2208, 1840, 2.625f), Screen(1840, 2208, 2.625f), Screen(2560, 1600, 2f))
    /** And a tablet held upright, a very large one, and what a phone is plugged into. */
    private val others = listOf(Screen(1600, 2560, 2f), Screen(2960, 1848, 2.125f), Screen(3840, 2160, 1f), Screen(1440, 3840, 4f))

    /** As high as the daemon's: each row of it in a colour of its own, and in the sky a star now and then. */
    private fun shade(y: Int) = "#%02x%02x40".format(y % 256, if (y < 210) 200 else 20 + y / 256)
    private val land = GardenPicture(
        key = "day", wide = 640, tall = 300, line = 210, stand = listOf(320, 240), shade = "#1d4a4558",
        palette = (0 until 300).associate { (0x100 + it).toChar().toString() to shade(it) } + ("*" to "#ffffff"),
        rows = List(300) { y -> String(CharArray(640) { x -> if (y < 200 && (x * 7 + y * 13) % 311 == 0) '*' else (0x100 + y).toChar() }) },
    )
    /** A block with its left side in another colour, that shuts its eye now and then. */
    private val its = BuddySheet(
        key = "b", palette = mapOf("b" to "#d89a5e", "l" to "#c02020", "e" to "#202020"),
        frames = listOf("e", "b").map { eye -> List(32) { y -> if (y == 31) ".".repeat(32) else "llll" + "b".repeat(10) + (if (y == 10) eye else "b") + "b".repeat(17) } },
        clips = mapOf("now" to listOf(listOf(0.0, 900.0), listOf(1.0, 120.0), listOf(0.0, 900.0))),
    )
    private val picture = LandPicture(land, its = its, at = listOf(320, 240), middle = 320)

    private fun LandPicture.on(s: Screen) = LandShown(this, night = false).art(s.wide, s.tall, s.density)
    /** The colour of the land's place [x], [y]. */
    private fun LandArt.at(x: Int, y: Int) = land.argb[(y - frame.top) * land.wide + x - frame.left]

    /** The land's columns that the screen shows, with its pages turned so far. */
    private fun LandArt.seen(s: Screen, part: Float = 0f, pages: Int = 1): IntRange = frame.aside(part, pages).let { frame.left + it / frame.pixel..frame.left + (it + s.wide - 1) / frame.pixel }

    /** [ink] over [under], channel by channel, as it should be. */
    private fun assertMixed(what: String, ink: String, under: Int, is_: Int) {
        val covers = ink.substring(7).toInt(16) / 255.0
        for ((n, by) in listOf(16, 8, 0).withIndex()) assertEquals(what, ink.substring(1 + 2 * n, 3 + 2 * n).toInt(16) * covers + (under ushr by and 0xFF) * (1 - covers), (is_ ushr by and 0xFF).toDouble(), 1.0)
        assertEquals("$what: and that is no hole", 0xFF, is_ ushr 24)
    }

    @Test
    fun `on every screen a pixel is a whole square, about as large as in the app`() {
        assertEquals("a phone shows 135 columns", 135, 1080 / picture.on(phone).frame.pixel)
        for (s in screens) {
            val f = picture.on(s).frame
            assertTrue("$s: ${f.pixel}", f.pixel - buddyPixel(96 * s.density, 32) in 0..1)
            assertTrue("$s is filled", (f.across - f.spare) * f.pixel >= s.wide && f.rows * f.pixel >= s.tall)
            assertTrue("$s: and no more than that", (f.across - f.spare - 1) * f.pixel < s.wide && (f.rows - 1) * f.pixel < s.tall)
        }
    }

    @Test
    fun `there is sky for a clock and grass for a dock, and the buddy stands over that`() {
        for (s in screens) {
            val f = picture.on(s).frame
            val (line, feet) = (210 - f.top) * f.pixel / s.tall.toFloat() to (240 - f.top + 1) * f.pixel
            assertTrue("$s: the first grass is at $line", line in 0.5f..0.71f)
            assertTrue("$s: ${(s.tall - feet) / s.density} dp under its feet", s.tall - feet >= 64 * s.density)
            assertTrue("$s: it is whole", feet - 32 * f.pixel >= 0)
        }
        for (s in phones) {
            val f = picture.on(s).frame
            assertTrue("$s: two thirds of it are sky", (210 - f.top) * f.pixel >= 0.66f * s.tall)
            assertTrue("$s: a dock and its search bar have room", s.tall - (240 - f.top + 1) * f.pixel >= 150 * s.density)
        }
    }

    @Test
    fun `no screen shows an end of it, and it is as it was there`() {
        // In the middle of what is kept of the land, and at both ends of that.
        for (s in screens + others) for (x in listOf(320, 5, 636)) {
            val a = picture.copy(land = land.copy(stand = listOf(x, 240)), its = null, at = listOf(x, 240), middle = x).on(s)
            val f = a.frame
            assertTrue("$s, $x: $f", f.left >= 0 && f.left + f.across <= 640 && f.top >= 0 && f.top + f.rows <= 300)
            assertTrue("$s: $x is not in ${a.seen(s)}", x in a.seen(s))
            for (y in f.top until f.top + f.rows) for (k in listOf(f.left, f.left + f.across / 3, f.left + f.across - 1)) {
                assertEquals("$s: $k, $y", argbOf(if (land.rows[y][k] == '*') "#ffffff" else shade(y)), a.at(k, y))
            }
        }
    }

    @Test
    fun `it goes along with the pages, a little and in even steps`() {
        for (s in screens + others) {
            val a = picture.on(s)
            val middle = a.seen(s).run { (first + last) / 2 }
            assertTrue("$s: by itself the buddy is in the middle: $middle", abs(middle - 320) <= 1)
            for (pages in 2..9) {
                val all = (0 until pages).map { a.seen(s, it / (pages - 1f), pages) }
                val steps = all.zipWithNext { one, next -> next.first - one.first }
                assertTrue("$s, $pages pages: $steps", steps.min() > 0 && steps.max() - steps.min() <= 1)
                assertTrue("$s, $pages pages: it is on all of them: $all", all.all { 320 - 16 in it && 320 + 15 in it })
                assertTrue("$s: there is land there", all.first().first >= a.frame.left && all.last().last < a.frame.left + a.frame.across)
                assertTrue("$s: half of what is seen at most", all.last().first - all.first().first <= a.frame.spare)
            }
            assertEquals("odd numbers", a.frame.aside(0f, 1), a.frame.aside(7f, 0))
        }
    }

    @Test
    fun `the buddy stands there as it looks, over its shade`() {
        val a = picture.on(phone)
        val (block, red) = argbOf("#d89a5e") to argbOf("#c02020")
        assertEquals(listOf(red, block, block), listOf(304, 320, 335).map { a.at(it, 239) })
        assertEquals("beside it there is grass", listOf(argbOf(shade(239))), listOf(303, 336).map { a.at(it, 239) }.distinct())
        assertMixed("under its feet", "#1d4a4558", argbOf(shade(240)), a.at(320, 240))
        val turned = picture.copy(right = true).on(phone)
        assertEquals("the other way round in the same place", listOf(block, block, red), listOf(304, 319, 335).map { turned.at(it, 239) })
        assertFalse("nobody is there", block in picture.copy(its = null).on(phone).land.argb.toSet())
    }

    @Test
    fun `what is with it is behind it or before it, and light lets through what is under it`() {
        fun thing(ink: String, x: Int, right: Boolean = false) = LandThing(
            BuddySheet(key = ink, size = 8, palette = mapOf("x" to ink), frames = listOf(List(8) { "xxxxx..." }), clips = mapOf("now" to listOf(listOf(0.0, 500.0))), foot = listOf(3, 7)), "now", listOf(x, 239), right,
        )
        val a = picture.copy(behind = listOf(thing("#0000ff", 303), thing("#ffffff80", 280), thing("#ff00ff", 350, right = true)), front = listOf(thing("#00ff00", 330))).on(phone)
        val grass = argbOf(shade(239))
        assertEquals("behind it", listOf(argbOf("#0000ff"), argbOf("#c02020")), listOf(303, 304).map { a.at(it, 239) })
        assertEquals("before it", argbOf("#00ff00"), a.at(330, 239))
        assertEquals("its foot is at that place, and it goes on to the right of that", listOf(grass, argbOf("#0000ff")), listOf(299, 300).map { a.at(it, 239) })
        assertEquals("or to the left", listOf(grass, argbOf("#ff00ff"), argbOf("#ff00ff"), grass), listOf(348, 349, 353, 354).map { a.at(it, 239) })
        assertMixed("half of it is light", "#ffffff80", grass, a.at(280, 239))
    }

    @Test
    fun `what falls there stands still in the air, over the buddy as well`() {
        val snow = GardenAir(wide = 10, tall = 7, palette = mapOf("s" to "#ffffff"), rows = listOf("s.........") + List(6) { ".........." })
        val flash = snow.copy(rows = List(7) { "s".repeat(10) }, every = 7_000)
        val a = picture.copy(land = land.copy(air = listOf(snow, flash))).on(phone)
        assertEquals("again and again, and no lightning", listOf(true, true, true, false, false), listOf(250 to 7, 260 to 14, 320 to 224, 321 to 224, 320 to 225).map { (x, y) -> a.at(x, y) == argbOf("#ffffff") })
        assertEquals("it blinks behind that", 1, a.steps.count { it.patch != null })
    }

    @Test
    fun `as it blinks no more is painted than its eye`() {
        val a = picture.on(phone)
        assertEquals(listOf(900L, 120L, 900L), a.steps.map { it.ms })
        assertEquals("before and after that it is as in the picture", listOf(null, null), listOf(a.steps[0].patch, a.steps[2].patch))
        val eye = a.steps[1].patch!!
        assertEquals(listOf(1, 1, 318, 219), listOf(eye.pixels.wide, eye.pixels.tall, eye.x + a.frame.left, eye.y + a.frame.top))
        assertEquals(argbOf("#d89a5e"), eye.pixels.argb.single())
        assertEquals(argbOf("#202020"), a.at(318, 219))
        // One that never moves has nothing to be done, nor has one that nobody sees.
        assertTrue(picture.copy(its = its.copy(clips = mapOf("now" to listOf(listOf(0.0, 900.0), listOf(0.0, 300.0))))).on(phone).steps.isEmpty())
        assertTrue(picture.copy(its = null).on(phone).steps.isEmpty())
    }

    @Test
    fun `before there is any land there are sky and grass, by day and by night`() {
        for (s in screens + others) {
            val (day, night) = listOf(false, true).map { LandShown(null, it).art(s.wide, s.tall, s.density) }
            for (a in listOf(day, night)) {
                val f = a.frame
                assertTrue(a.land.argb.none { it ushr 24 != 0xFF } && a.steps.isEmpty())
                assertTrue("$s: several colours", a.land.argb.toSet().size in 8..16)
                fun row(y: Int) = (f.left until f.left + f.across).map { a.at(it, y) }
                val grass = row(210).groupingBy { it }.eachCount().maxBy { it.value }
                assertTrue("$s: the grass begins where the land's does", grass.value > 0.9 * f.across && grass.key !in row(209))
            }
            fun bright(a: LandArt) = a.land.argb.sumOf { (it ushr 8 and 0xFF).toLong() } / a.land.argb.size
            assertTrue("$s: it is dark at night", bright(night) < 60 && bright(day) > 150)
        }
    }

    @Test
    fun `odd numbers in a picture leave it a picture`() {
        val odd = listOf(
            picture.copy(at = emptyList()), picture.copy(at = listOf(-500, 9_000)), picture.copy(middle = -4_000), picture.copy(middle = 90_000), picture.copy(land = land.copy(rows = land.rows.take(3))),
            picture.copy(land = land.copy(rows = land.rows.map { it.take(9) }, palette = emptyMap())), picture.copy(land = land.copy(line = 299)), picture.copy(land = land.copy(line = 1)),
            picture.copy(land = land.copy(tall = 20, line = 10, rows = land.rows.take(20))), picture.copy(land = land.copy(wide = 30)), picture.copy(its = its.copy(size = 7)), picture.copy(its = its.copy(frames = emptyList())), picture.copy(its = its.copy(clips = emptyMap())),
            picture.copy(front = listOf(LandThing(BuddySheet(), "now", emptyList()))), LandPicture(),
        )
        for (p in odd) for (s in screens + others + listOf(Screen(1, 1, 1f), Screen(3000, 40, 4f), Screen(40, 3000, 0.5f))) {
            val a = p.on(s)
            assertTrue("$s", a.land.argb.size == a.frame.across * a.frame.rows && a.land.argb.none { it ushr 24 != 0xFF })
            assertTrue("$s", (a.frame.across - a.frame.spare) * a.frame.pixel >= s.wide && a.frame.rows * a.frame.pixel >= s.tall)
        }
        assertEquals("the bare one is as large", picture.on(phone).frame.pixel, landFrame(1080, 2400, 2.625f).pixel)
    }

    // ---------------------------------------------------------- what the phone is told of it

    private val main = File(generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }, "app/src/main")

    @Test
    fun `only the system can bind it, and it has a name, some words and a small picture`() {
        val service = File(main, "AndroidManifest.xml").readText().substringAfter("android:name=\".wall.LandWallpaper\"").substringBefore("</service>")
        for (says in listOf("android:permission=\"android.permission.BIND_WALLPAPER\"", "android:exported=\"true\"", "android:label=\"@string/wall_land_label\"")) assertTrue(says, says in service.substringBefore(">"))
        assertTrue("android:name=\"android.service.wallpaper.WallpaperService\"" in service && "android:resource=\"@xml/land_wallpaper\"" in service)
        val about = File(main, "res/xml/land_wallpaper.xml").readText()
        assertTrue(File(main, "res/drawable-nodpi/${about.substringAfter("@drawable/").substringBefore('"')}.png").isFile)
        val words = File(main, "res/values/strings.xml").readText()
        for (name in listOf("wall_land_label", about.substringAfter("@string/").substringBefore('"'))) assertTrue(name, "<string name=\"$name\">" in words)
    }

    @Test
    fun `it asks nobody for a permission, and nothing in it wakes the phone`() {
        val manifest = File(main, "AndroidManifest.xml").readText()
        for (asks in listOf("SET_WALLPAPER", "SCHEDULE_EXACT_ALARM", "USE_EXACT_ALARM", "WAKE_LOCK", "READ_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE")) assertFalse(asks, "android.permission.$asks" in manifest)
        val sources = File(main, "kotlin/com/silencelen/huginn/wall").listFiles().orEmpty()
        assertTrue(sources.isNotEmpty())
        for (source in sources) for (wakes in listOf("AlarmManager", "WorkManager", "WakeLock", "startForeground", "Timer(", "registerReceiver")) assertFalse("${source.name}: $wakes", wakes in source.readText())
    }

    @Test
    fun `the phone keeps its colours, whatever there is to be seen`() {
        val paints = File(main, "kotlin/com/silencelen/huginn/wall/LandWallpaper.kt").readText()
        // Since Android 12 the whole phone takes its colours from there. The system asks for them by itself, and is never told that there are new ones.
        for (tells in listOf("notifyColorsChanged(", "fromBitmap", "fromDrawable", "HINT_")) assertFalse(tells, tells in paints.replace(Regex("""/\*[\s\S]*?\*/|//.*"""), ""))
        assertTrue("override fun onComputeColors()" in paints)
    }

    @Test
    fun `it is the graphics chip that paints it, and nobody else tries that on the same glass`() {
        // Whoever has painted there first has it from then on: the processor would be refused.
        val paints = File(main, "kotlin/com/silencelen/huginn/wall/LandWallpaper.kt").readText()
        assertEquals(listOf("lockHardwareCanvas"), Regex("""\block\w*Canvas\b""").findAll(paints).map { it.value }.distinct().toList())
    }

    /** What is behind the home screen keeps the app's process, which Android never puts to sleep then: whatever goes on in there goes on all day. */
    @Test
    fun `what a page asks again and again ends when the app leaves the screen`() {
        val begins = Regex("""(?:onStart|vm\.start)\w*Polling\(""")
        val effect = Regex("""(\w+Effect)\(""")
        val all = File(main, "kotlin").walk().filter { it.extension == "kt" }.flatMap { f ->
            val text = f.readText()
            // Not where it is only handed on to a page: there the page's own effect counts.
            begins.findAll(text).filterNot { "onStartPolling = {" in text.substring(0, it.range.first).substringAfterLast('\n') }
                .mapNotNull { m -> effect.findAll(text.substring(0, m.range.first)).lastOrNull()?.let { "${f.name}: ${it.groupValues[1]}" } }
        }.toList()
        assertTrue("$all", all.size > 10)
        assertEquals(emptyList<String>(), all.filterNot { it.endsWith(": LifecycleStartEffect") })
    }

    @Test
    fun `it is kept with all that is in it, and a file of another version is read`() {
        val json = Json { ignoreUnknownKeys = true }
        val still = LandStill(at = 5, of = "o", news = "n", dark = true, day = picture, night = picture.copy(front = listOf(LandThing(its, "now", listOf(1, 2), right = true))))
        val back = json.decodeFromString(LandStill.serializer(), json.encodeToString(LandStill.serializer(), still))
        assertEquals(still, back)
        assertEquals("by night there is that one", 1, back.last!!.front.size)
        assertNull(json.decodeFromString(LandStill.serializer(), """{"at":7,"later":[1]}""").last)
    }
}
