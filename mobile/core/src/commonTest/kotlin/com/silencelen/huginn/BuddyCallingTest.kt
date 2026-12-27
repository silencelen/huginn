package com.silencelen.huginn

import com.silencelen.huginn.data.BuddyCalls
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.WatchBuddy
import com.silencelen.huginn.notify.BuddyCall
import com.silencelen.huginn.notify.BuddyCall.Kind.EGG
import com.silencelen.huginn.notify.BuddyCall.Kind.IDEA
import com.silencelen.huginn.notify.BuddyCall.Kind.MADE
import com.silencelen.huginn.notify.BuddyCalling
import com.silencelen.huginn.ui.BuddyWords
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the buddy calls its person for on a phone, and when. */
class BuddyCallingTest {
    private val frost = BuddyWork("w7", "painting", "Frost on the pears", "picture-gallery")
    private val house = BuddyLine(3, 5, "I would like to paint our house by night.")
    private fun digest(calls: BuddyCalls?) = WatchBuddy(name = "Pilo", generation = 4, calls = calls)

    /** What is told, and what is on the shade, as one look after the other finds it. */
    private inner class Phone(var told: Set<String>? = emptySet()) {
        val shade = HashMap<BuddyCall.Kind, String>()
        fun look(calls: BuddyCalls?, may: Boolean = true, here: Boolean = false): List<String> {
            val plan = BuddyCalling.plan(digest(calls), told, may, here)
            told = plan.told
            plan.over.forEach(shade::remove)
            plan.tell.forEach { shade[it.kind] = it.id }
            return plan.tell.map { it.id }
        }
    }

    @Test
    fun `each is told once, and goes when it is over`() {
        val phone = Phone()
        assertEquals(emptyList(), phone.look(null))
        assertEquals(listOf("egg 4"), phone.look(BuddyCalls(egg = true)))
        assertEquals(listOf("made w7", "idea 3"), phone.look(BuddyCalls(egg = true, made = frost, idea = house)))
        assertEquals(emptyList(), phone.look(BuddyCalls(egg = true, made = frost, idea = house)))
        assertEquals(setOf(EGG, MADE, IDEA), phone.shade.keys.toSet())
        // They have looked at it, and answered, somewhere else.
        assertEquals(emptyList(), phone.look(BuddyCalls(egg = true)))
        assertEquals(setOf(EGG), phone.shade.keys.toSet())
        assertEquals(emptyList(), phone.look(null))
        assertEquals(emptySet(), phone.shade.keys.toSet())
        assertEquals(listOf("egg 4"), phone.look(BuddyCalls(egg = true)), "the next time is another time")
    }

    @Test
    fun `the next one of a kind is in the place of the last`() {
        val phone = Phone()
        phone.look(BuddyCalls(idea = house))
        assertEquals(listOf("idea 4"), phone.look(BuddyCalls(idea = house.copy(seq = 4))))
        assertEquals(mapOf(IDEA to "idea 4"), phone.shade.toMap())
        assertEquals(setOf("idea 4"), phone.told)
        // At night the last one goes, and the next is not told yet.
        assertEquals(emptyList(), phone.look(BuddyCalls(idea = house.copy(seq = 5), quiet = true)))
        assertEquals(emptyMap(), phone.shade.toMap())
        assertEquals(listOf("idea 5"), phone.look(BuddyCalls(idea = house.copy(seq = 5))))
    }

    @Test
    fun `at night, or while they look at the app, nothing is told, and what is new then is told after that`() {
        val phone = Phone()
        assertEquals(emptyList(), phone.look(BuddyCalls(made = frost, quiet = true)))
        assertEquals(emptyList(), phone.look(BuddyCalls(made = frost), here = true))
        assertEquals(listOf("made w7"), phone.look(BuddyCalls(made = frost)))
        // What is there already stays there in the evening.
        assertEquals(emptyList(), phone.look(BuddyCalls(made = frost, quiet = true)))
        assertEquals(mapOf(MADE to "made w7"), phone.shade.toMap())
        assertEquals(emptyList(), phone.look(BuddyCalls(made = frost)))
    }

    @Test
    fun `where it may not call nothing is there, and nothing old comes when it may again`() {
        val phone = Phone()
        phone.look(BuddyCalls(made = frost))
        assertEquals(emptyList(), phone.look(BuddyCalls(made = frost, egg = true), may = false))
        assertEquals(emptyMap(), phone.shade.toMap())
        assertEquals(emptyList(), phone.look(BuddyCalls(made = frost, egg = true)))
        assertEquals(listOf("idea 3"), phone.look(BuddyCalls(made = frost, egg = true, idea = house)))
    }

    @Test
    fun `what there is at the first look is no news`() {
        val phone = Phone(told = null)
        assertEquals(emptyList(), phone.look(BuddyCalls(made = frost)))
        assertEquals(setOf("made w7"), phone.told)
        assertEquals(listOf("egg 4"), phone.look(BuddyCalls(made = frost, egg = true)))
    }

    @Test
    fun `a server that has only just started says nothing about it`() {
        val phone = Phone()
        phone.look(BuddyCalls(idea = house))
        val plan = BuddyCalling.plan(null, phone.told, may = true, here = false)
        assertEquals(BuddyCalling.Plan(emptyList(), emptySet(), setOf("idea 3")), plan)
        assertNull(BuddyCalling.plan(null, null, may = true, here = false).told, "nor is that a first look")
    }

    @Test
    fun `what it says in a line, and more to it`() {
        val calls = BuddyCalling.plan(digest(BuddyCalls(egg = true, made = frost, idea = house)), emptySet(), may = true, here = false).tell
        assertEquals(
            listOf("Pilo's egg can hatch" to null, "Pilo has painted something" to "Frost on the pears", "Pilo has an idea" to "I would like to paint our house by night."),
            calls.map(BuddyWords::call),
        )
        fun made(kind: String) = BuddyWords.call(BuddyCall(MADE, "w1", "Pilo", work = frost.copy(kind = kind))).first
        assertEquals(listOf("Pilo has written a tune", "Pilo has written something", "Pilo has written a postcard", "Pilo has made something"), listOf("tune", "text", "postcard", "vase").map(::made))
    }

    // ------------------------------------------------------------ an answer from there

    private val asked = mutableListOf<String>()
    private fun server(answer: HttpStatusCode, says: String) = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" },
        transport = mockTransport("test-token") { r -> asked += r.url.encodedPath + " " + (r.body as TextContent).text; respond(says, answer) },
    )

    @Test
    fun `an answer to an idea says nothing more, unless it takes so much that they are asked for that`() = runTest {
        assertNull(BuddyCalling.answer(server(HttpStatusCode.Accepted, """{"treat":{"seq":1,"size":"snack","state":"cooking","at":9}}"""), 3, go = true, confirmed = false))
        assertNull(BuddyCalling.answer(server(HttpStatusCode.OK, """{"hatched":true}"""), 3, go = false, confirmed = false))
        val asks = server(HttpStatusCode.OK, """{"needsConfirm":true,"warning":"That takes about 2% of your five hours."}""")
        assertEquals(BuddyCalling.Reply("That takes about 2% of your five hours.", confirmed = true), BuddyCalling.answer(asks, 3, go = true, confirmed = false))
        BuddyCalling.answer(server(HttpStatusCode.Accepted, """{"treat":{"seq":1}}"""), 3, go = true, confirmed = true)
        assertEquals(
            listOf("""{"seq":3,"go":true}""", """{"seq":3,"go":false}""", """{"seq":3,"go":true}""", """{"seq":3,"go":true,"confirm":true}""").map { "/v1/buddy/idea $it" }, asked.toList(),
        )
    }

    @Test
    fun `why it did not is said, and can be answered again`() = runTest {
        val busy = server(HttpStatusCode.Conflict, """{"error":"it is busy just now; try again in a moment"}""")
        assertEquals(BuddyCalling.Reply("it is busy just now; try again in a moment", confirmed = true), BuddyCalling.answer(busy, 3, go = true, confirmed = true))
        assertNull(BuddyCalling.answer(server(HttpStatusCode.Conflict, """{"error":"that idea is over"}"""), 3, go = false, confirmed = false), "that is what they wanted")
        val away = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" }, transport = mockTransport("test-token") { error("no route") })
        assertEquals(BuddyCalling.Reply("This server did not answer"), BuddyCalling.answer(away, 3, go = false, confirmed = false))
    }
}
