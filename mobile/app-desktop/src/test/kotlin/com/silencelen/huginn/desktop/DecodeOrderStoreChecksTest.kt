package com.silencelen.huginn.desktop

import com.silencelen.huginn.MockTransport
import com.silencelen.huginn.data.HuginnClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking

/**
 * Hostile check on decoding off the UI thread, at the desktop store: the list
 * poll and the refresh an archive, kill or rename runs both call
 * [AppStore.refreshSessions], with nothing between them that orders the
 * answers. The older read's answer is big, the newer one's small; the older
 * one is in (its body is being read) before the newer one is even sent. The
 * list left on screen must be the newer one.
 */
@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
class DecodeOrderStoreChecksTest {

    private val dirs = mutableListOf<File>()
    private val scopes = mutableListOf<CoroutineScope>()

    private fun store(): AppStore {
        val dir = Files.createTempDirectory("huginn-decode-order").toFile()
        dirs += dir
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        scopes += scope
        return AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), scope)
    }

    @AfterTest
    fun cleanup() {
        scopes.forEach { it.cancel() }
        dirs.forEach { it.deleteRecursively() }
    }

    /** [Dispatchers.Default], and says when the next piece of work reaches it. */
    private class Watched : CoroutineDispatcher() {
        @Volatile var next: CompletableDeferred<Unit>? = null
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            Dispatchers.Default.dispatch(context, block)
            next?.let { next = null; it.complete(Unit) }
        }
    }

    private fun sessions(n: Int, prefix: String): String = buildString(n * 22) {
        append("{\"sessions\":[")
        for (i in 0 until n) {
            if (i > 0) append(',')
            append("{\"name\":\"").append(prefix).append(i).append("\"}")
        }
        append("]}")
    }

    // DEFECT (red until the store, or the client, keeps arrival order).
    @Test
    fun `the poll's older answer must not replace the list a newer refresh landed`() {
        val big = sessions(BIG, "old")
        val small = sessions(1, "new")
        val hits = AtomicInteger()
        val work = Watched()
        val c = HuginnClient(
            baseUrlProvider = { "http://appd.test" },
            tokenProvider = { "test-token" },
            // 1 = warm-up, 2 = the poll (sent first, big), 3 = the refresh (sent second, small)
            transport = MockTransport("test-token") { respond(if (hits.incrementAndGet() == 2) big else small, HttpStatusCode.OK) },
            workDispatcher = work,
        )
        val s = store()
        val main = newSingleThreadContext("fake-main")
        try {
            runBlocking(main) {
                s.refreshSessions { c.sessions(preview = true) }
                val pollIn = CompletableDeferred<Unit>().also { work.next = it }
                val poll = launch { s.refreshSessions { c.sessions(preview = true) } }
                pollIn.await()
                val refresh = launch { s.refreshSessions { c.sessions(preview = true) } }
                joinAll(poll, refresh)
            }
        } finally {
            main.close()
        }
        assertEquals(3, hits.get())
        assertEquals(
            1, s.sessions.value.size,
            "the list shows ${s.sessions.value.size} rows: the poll's older answer landed after the newer refresh",
        )
    }

    private companion object {
        const val BIG = 600_000
    }
}
