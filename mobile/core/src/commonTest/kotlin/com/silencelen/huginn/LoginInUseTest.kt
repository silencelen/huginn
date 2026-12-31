package com.silencelen.huginn

import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.PlanAccount
import com.silencelen.huginn.data.PlanLimit
import com.silencelen.huginn.data.SavedAccount
import com.silencelen.huginn.ui.AccountNotes
import com.silencelen.huginn.ui.TimeFormat
import kotlin.test.Test
import kotlin.test.assertEquals

/** The login in use said "0% of week, as of yesterday" on its page, and Status had 91% for it: what a saved login was last seen with, and what the plan says now. */
class LoginInUseTest {
    private val now = 1_800_000_000_000L
    private val old = SavedAccount(slug = "one", email = "alex@example.net", isActive = true, weeklyPercent = 0.0, sessionPercent = 3.0, planAgeSec = 90_000)
    private val plan = Plan(
        limits = listOf(PlanLimit(kind = "session", percent = 12.0), PlanLimit(kind = "weekly_all", percent = 91.0, resetsAt = "2027-01-17T08:00:00Z")),
        fetchedAt = now - 5_000, account = PlanAccount(email = "alex@example.net", slug = "one"),
    )
    private fun said(a: SavedAccount) = AccountNotes.lines(a, now) { TimeFormat() }.joinToString("\n")

    @Test
    fun `the login in use has the figures that Status has`() {
        val it = AccountNotes.asInUse(old, plan, now)
        assertEquals(91.0 to 12.0, it.weeklyPercent to it.sessionPercent)
        assertEquals(1_800_172_800L, it.weeklyResetsAt)
        assertEquals(false, "as of" in said(it), said(it))
        assertEquals(true, "91% of week" in said(it), said(it))
    }

    @Test
    fun `any other login keeps its own`() {
        val other = old.copy(slug = "two", email = "second@example.net", isActive = false)
        assertEquals(other, AccountNotes.asInUse(other, plan, now))
        // Switched in between: the plan is still that of the last one.
        val new = other.copy(isActive = true)
        assertEquals(new, AccountNotes.asInUse(new, plan, now))
    }

    @Test
    fun `a plan that says nothing changes nothing`() {
        for (none in listOf(null, Plan(), plan.copy(error = "no answer", limits = emptyList()))) assertEquals(old, AccountNotes.asInUse(old, none, now))
        // Only a part of it: what is not said there stays, and nobody passes it off as of now.
        val part = AccountNotes.asInUse(old, plan.copy(limits = plan.limits.take(1)), now)
        assertEquals(old, part)
    }

    /** An older server does not say whose plan it is: it is that of the login in use. And a plan from an hour ago says so. */
    @Test
    fun `an older server and an older plan`() {
        assertEquals(91.0, AccountNotes.asInUse(old, plan.copy(account = null), now).weeklyPercent)
        val hour = AccountNotes.asInUse(old, plan.copy(fetchedAt = now - 3_600_000), now)
        assertEquals(3_600L, hour.planAgeSec)
        assertEquals(true, "as of 1h ago" in said(hour), said(hour))
    }
}
