package com.silencelen.huginn

import com.silencelen.huginn.data.SavedAccount
import com.silencelen.huginn.ui.AccountNotes
import com.silencelen.huginn.ui.TimeFormat
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The saved-account row's words. NOW is Saturday 2026-11-28T12:00:00Z and every
 * other instant is real arithmetic from it. kotlin.test's order is
 * (expected, actual, message).
 */
class AccountNotesTest {
    private companion object {
        const val NOW_SEC = 1_795_867_200L
        const val NOW = NOW_SEC * 1000L
        val H12 = TimeFormat(tzOffsetSec = 0, hour24 = false)
        val H24 = TimeFormat(tzOffsetSec = 0, hour24 = true)
        const val SAME_DAY = 1_795_882_200L      // Sat 16:10
        const val TUE = 1_796_133_600L           // Tue Dec 1 14:00
        const val FAR = 1_796_479_200L           // Sat Dec 5 14:00 (7 civil days)
        const val MON_AGO = 1_795_428_000L       // Mon Nov 23 10:00
        const val YESTERDAY = 1_795_820_400L     // Fri Nov 27 23:00
        const val LONG_AGO = 1_794_304_800L      // Tue Nov 10
    }

    private fun acct(
        weekly: Double? = null, session: Double? = null,
        weeklyReset: Long? = null, sessionReset: Long? = null,
        plan: String? = null, freshness: String? = null, active: Boolean = false,
        live: Boolean = false, ageSec: Long? = null,
        tokenExp: Long? = null, lastActive: Long? = null,
    ) = SavedAccount(
        slug = "s", isActive = active, subscriptionType = plan, weeklyPercent = weekly,
        sessionPercent = session, weeklyResetsAt = weeklyReset, sessionResetsAt = sessionReset,
        planLive = live, planAgeSec = ageSec, freshness = freshness,
        tokenExpiresAt = tokenExp, lastActiveAt = lastActive,
    )

    private fun lines(a: SavedAccount, f: TimeFormat = H12) = AccountNotes.lines(a, NOW) { f }

    // ---- the clock-time register
    @Test fun `same day is a bare clock time`() {
        assertEquals("4:10 pm", AccountNotes.resetClock(SAME_DAY, NOW, H12))
        assertEquals("16:10", AccountNotes.resetClock(SAME_DAY, NOW, H24))
    }
    @Test fun `another day within a week carries the weekday`() =
        assertEquals("Tue 2:00 pm", AccountNotes.resetClock(TUE, NOW, H12))
    @Test fun `a week or more away is a date`() =
        assertEquals("Dec 5", AccountNotes.resetClock(FAR, NOW, H12))
    @Test fun `a missing or non-positive stamp is empty, never 1970`() {
        for (v in listOf(null, 0L, -5L)) assertEquals("", AccountNotes.resetClock(v, NOW, H12))
    }

    // ---- the whole row
    @Test fun `weekly line carries reset clock and countdown`() {
        val l = lines(acct(weekly = 62.0, weeklyReset = TUE, live = true, ageSec = 0))
        assertEquals("62% of week · resets Tue 2:00 pm (in 3d 2h)", l[0])
    }
    @Test fun `session line is its own note`() {
        val l = lines(acct(session = 40.0, sessionReset = SAME_DAY, live = true, ageSec = 0))
        assertEquals(listOf("5h 40% · resets 4:10 pm (in 4h 10m)"), l)
    }
    @Test fun `old daemon with no new fields is exactly today's one line`() {
        val a = Json { ignoreUnknownKeys = true }.decodeFromString<SavedAccount>(
            """{"slug":"s","isActive":true,"subscriptionType":"max","weeklyPercent":62.0,"freshness":"expiring"}""",
        )
        assertEquals(listOf("62% of week · max · expiring · active"), lines(a))
    }
    @Test fun `an account with nothing yields no lines`() = assertEquals(emptyList(), lines(acct()))
    @Test fun `no reading at all makes no as-of claim`() {
        val l = lines(acct(plan = "max", ageSec = null))
        assertEquals(listOf("max"), l)
    }
    @Test fun `an aged reading says how old and omits as-of when live`() {
        val aged = lines(acct(weekly = 10.0, ageSec = 3 * 3600L))
        assertEquals("as of 3h ago", aged.last())
        val live = lines(acct(weekly = 10.0, live = true, ageSec = 0))
        assertEquals(listOf("10% of week"), live)
    }
    @Test fun `token expiry and last active join the third note`() {
        val l = lines(acct(weekly = 10.0, ageSec = 3 * 3600L, tokenExp = NOW_SEC + 5 * 3600L, lastActive = MON_AGO))
        assertEquals("as of 3h ago · token expires in 5h 0m · last active Mon", l.last())
    }
    @Test fun `token expiry is omitted when the freshness word already says it`() {
        for (f in listOf("expired", "unrefreshable")) {
            val l = lines(acct(freshness = f, tokenExp = NOW_SEC + 3600L))
            assertTrue(l.none { "token expires" in it }, f)
        }
    }
    @Test fun `a token expiry in the past is not announced`() {
        val l = lines(acct(freshness = "fresh", tokenExp = NOW_SEC - 100L))
        assertTrue(l.none { "token" in it })
    }
    @Test fun `the active account says active and never last active`() {
        val l = lines(acct(active = true, lastActive = NOW_SEC))
        assertEquals(listOf("active"), l)
    }
    @Test fun `last active day words`() {
        assertEquals("last active yesterday", lines(acct(lastActive = YESTERDAY)).last())
        assertEquals("last active Mon", lines(acct(lastActive = MON_AGO)).last())
        assertEquals("last active Nov 10", lines(acct(lastActive = LONG_AGO)).last())
        assertEquals("last active today", lines(acct(lastActive = NOW_SEC - 600L)).last())
    }
    @Test fun `a reset in the past on the wire draws no reset text`() {
        val l = lines(acct(weekly = 5.0, weeklyReset = NOW_SEC - 60L, session = 1.0, sessionReset = NOW_SEC - 1L))
        assertEquals(listOf("5% of week", "5h 1%"), l)
    }
}
