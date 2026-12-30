package com.silencelen.huginn.data

import com.silencelen.huginn.ui.PersonIndexFeed
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assume

/**
 * The index of the person's messages, carried on from the pages of the tail, against the server's own:
 * server/appd/test/person-recording.js plays a conversation against the real reader and the real index, and after every page
 * the app has to hold what it would be sent if it asked for the whole.
 */
class PersonIndexRecordedTest {
    @Serializable
    private data class Look(val step: Int, val what: String, val every: Int, val asked: Long? = null, val page: TranscriptPage, val whole: PersonIndex)
    private val loose = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private fun play(seed: Int, steps: Int): List<Look> {
        val appd = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "server/appd") }.first { it.isDirectory }
        Assume.assumeTrue("no node here", runCatching { ProcessBuilder("node", "--version").start().waitFor() }.getOrDefault(1) == 0)
        val out = File.createTempFile("person-recording", ".jsonl")
        try {
            val p = ProcessBuilder("node", File(appd, "test/person-recording.js").path, "$seed", "$steps").redirectOutput(out).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            assertTrue(p.waitFor(240, TimeUnit.SECONDS) && p.exitValue() == 0, "the play did not end well")
            return out.readLines().map { loose.decodeFromString<Look>(it) }
        } finally {
            out.delete()
        }
    }

    private fun size(i: PersonIndex) = Json.encodeToString(PersonIndex.serializer(), i).length

    @Test
    fun `after every page the index is the one that would be fetched, and it is hardly ever fetched`() {
        var looks = 0; var brought = 0; var asks = 0; var before = 0L; var now = 0L
        val wrong = ArrayList<String>()
        for (seed in 1..8) for ((every, own) in play(seed, 400).groupBy { it.every }) {
            lateinit var look: Look
            val feed = PersonIndexFeed(CoroutineScope(Dispatchers.Unconfined)) { asks++; now += size(look.whole); look.whole }
            for ((i, l) in own.withIndex()) {
                look = l
                looks++
                if (i == 0 || PersonIndexFeed.brings(l.page)) { brought++; before += size(l.whole) }
                feed.page(l.page, start = i == 0)
                if (feed.index.value != l.whole) wrong += "seed $seed, step ${l.step} (${l.what}), every $every: " + differs(feed.index.value!!, l.whole)
            }
        }
        println("$looks pages, $brought with a message; the whole was fetched $asks times, $now bytes for $before")
        assertEquals(emptyList(), wrong.take(6), "${wrong.size} of $looks differ")
        assertTrue(brought > 1_000, "the play was too tame")
        assertTrue(asks * 3 < brought, "the whole was fetched $asks times for $brought")
    }

    /** One that does not say when a waiting message was delivered: its mark keeps the time it was typed at, and nothing is asked for that. */
    @Test
    fun `with an older server the marks are the same ones, at the same places`() {
        fun marks(i: PersonIndex) = i.messages.map { it.at to it.text }
        val all = play(5, 400)
        var asks = 0
        for ((every, own) in all.groupBy { it.every }) {
            lateinit var look: Look
            val feed = PersonIndexFeed(CoroutineScope(Dispatchers.Unconfined)) { asks++; look.whole }
            for ((i, l) in own.withIndex()) {
                look = l
                feed.page(l.page.copy(deliveredAt = emptyList()), start = i == 0)
                assertEquals(marks(l.whole), marks(feed.index.value!!), "step ${l.step} (${l.what}), every $every")
            }
        }
        assertTrue(asks * 3 < all.count { PersonIndexFeed.brings(it.page) }, "$asks asks")
    }

    /** The whole takes its time, and pages come meanwhile: its answer is from before them, or from after some of them. */
    @Test
    fun `pages that come while the whole is on its way are not lost`() {
        val wrong = ArrayList<String>()
        for (seed in 21..24) for (late in listOf(1, 2, 5)) for ((every, own) in play(seed, 300).groupBy { it.every }) {
            lateinit var look: Look
            var waits: Pair<CompletableDeferred<PersonIndex?>, Int>? = null
            val feed = PersonIndexFeed(CoroutineScope(Dispatchers.Unconfined)) { CompletableDeferred<PersonIndex?>().also { waits = it to late }.await() }
            for ((i, l) in own.withIndex()) {
                look = l
                feed.page(l.page, start = i == 0)
                val (answer, left) = waits ?: continue
                if (left > 0) { waits = answer to left - 1; continue }
                waits = null
                // Every other time it was made before the last page.
                answer.complete(if (i % 2 == 0 || i == 0) l.whole else own[i - 1].whole)
                if (waits == null && feed.index.value != look.whole) wrong += "seed $seed, step ${l.step} (${l.what}), every $every, $late late: " + differs(feed.index.value!!, l.whole)
            }
        }
        assertEquals(emptyList(), wrong.take(6), "${wrong.size} differ")
    }

    private fun differs(a: PersonIndex, b: PersonIndex): String {
        val i = (0 until maxOf(a.messages.size, b.messages.size)).firstOrNull { a.messages.getOrNull(it) != b.messages.getOrNull(it) }
        return if (i == null) "size ${a.size}/${b.size}, dropped ${a.dropped}/${b.dropped}" else "${a.messages.size}/${b.messages.size}, the ${i}th ${a.messages.getOrNull(i)} / ${b.messages.getOrNull(i)}"
    }
}
