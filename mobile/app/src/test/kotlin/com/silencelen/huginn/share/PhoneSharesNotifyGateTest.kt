package com.silencelen.huginn.share

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R5, decided for Android: sharing requires notifications on Android 13+. The
 * Stop lives in the capture's notification for the whole share, and a Stop stays
 * in view for the whole share (CONTRACT). Accept (or "Share screen") first asks
 * for POST_NOTIFICATIONS when it is not granted, BEFORE Android's capture dialog;
 * denied, nothing starts and the card says why. The permission check is a fake.
 */
class PhoneSharesNotifyGateTest {
    private val r = Rig()

    @After fun done() = r.close()

    private fun nothingStarted() {
        stays(what = "a call, the capture dialog or the service") {
            r.calls.log.isEmpty() && r.host.events.none { it.startsWith("consent") || it.startsWith("service") }
        }
    }

    @Test
    fun `Accept without notifications asks for them first, and opens no capture dialog`() {
        r.host.notifications = false
        r.shares.accept("s1")
        assertEquals(listOf("notifications:s1"), r.host.events.toList())
        nothingStarted()
    }

    @Test
    fun `notifications denied - nothing starts and the card says why`() {
        r.host.notifications = false
        r.shares.accept("s1")
        r.shares.notificationsAnswered("s1", granted = false)
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["s1"])
        assertEquals("Allow notifications to share: the Stop lives there while you share", PhoneShares.NOTIFICATIONS)
        assertEquals("the card stays", listOf("s1"), r.shares.offers.value.map { it.id })
        nothingStarted()
    }

    @Test
    fun `notifications granted - then Android's capture dialog, then the start`() {
        r.host.notifications = false
        r.calls.listed = listOf(bound())
        r.shares.accept("s1")
        r.host.notifications = true
        r.shares.notificationsAnswered("s1", granted = true)
        assertEquals(listOf("notifications:s1", "consent:s1"), r.host.events.toList())
        r.shares.consented("s1", r.grant)
        eventually(what = "the accept and a frame") { r.calls.count("accept:s1") == 1 && r.calls.count("frame:s1") >= 1 }
    }

    @Test
    fun `a yes that Android did not keep is a no`() {
        r.host.notifications = false
        r.shares.accept("s1")
        r.shares.notificationsAnswered("s1", granted = true)
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["s1"])
        nothingStarted()
    }

    @Test
    fun `Android's capture yes without notifications starts nothing`() {
        r.host.notifications = false
        r.shares.consented("s1", r.grant)
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["s1"])
        nothingStarted()
    }

    @Test
    fun `a card declined while the permission was asked opens no capture dialog`() {
        r.host.notifications = false
        r.shares.accept("s1")
        r.shares.decline("s1")
        r.host.notifications = true
        r.shares.notificationsAnswered("s1", granted = true)
        stays(what = "the capture dialog for a declined card") { r.host.events.none { it.startsWith("consent") } }
    }

    @Test
    fun `allowed later, the next Accept goes straight to Android's dialog and the line goes`() {
        r.host.notifications = false
        r.shares.accept("s1")
        r.shares.notificationsAnswered("s1", granted = false)
        r.host.notifications = true
        r.shares.accept("s1")
        assertTrue(r.host.events.contains("consent:s1"))
        assertEquals(null, r.shares.notes.value["s1"])
    }

    @Test
    fun `Share screen goes through the same gate - notifications, then Android's dialog, then the start`() {
        r.host.notifications = false
        r.shares.startOwn("build")
        assertEquals(listOf("notifications:own:build"), r.host.events.toList())
        r.shares.notificationsAnswered("own:build", granted = false)
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["own:build"])
        nothingStarted()

        r.shares.startOwn("build")
        r.host.notifications = true
        r.shares.notificationsAnswered("own:build", granted = true)
        assertTrue(r.host.events.contains("consent:own:build"))
        assertFalse("no start before Android's yes", r.calls.log.any { it.startsWith("start") })
        r.shares.consented("own:build", r.grant)
        eventually(what = "the start") { r.calls.count("start:build") == 1 }
    }

    // C3 fix round 2: the permission is not the only thing that hides the Stop.
    // Notifications switched off for the app (any API level) or the share channel
    // blocked hide the notification just the same. No prompt can turn those back
    // on, so the card says why at once, and its line opens the settings that can.

    @Test
    fun `notifications off for the app - no prompt, nothing starts, and Open settings opens the app's`() {
        r.host.appOff = true
        r.shares.accept("s1")
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["s1"])
        assertTrue("a permission prompt cannot turn them on", r.host.events.none { it.startsWith("notifications") })
        nothingStarted()
        r.shares.openNotificationSettings()
        assertEquals(listOf("settings:app"), r.host.events.toList())
    }

    @Test
    fun `the share channel blocked - nothing starts, and Open settings opens the channel's`() {
        r.host.channelBlocked = true
        r.shares.accept("s1")
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["s1"])
        assertEquals("the card stays", listOf("s1"), r.shares.offers.value.map { it.id })
        nothingStarted()
        r.shares.openNotificationSettings()
        assertEquals(listOf("settings:channel"), r.host.events.toList())
    }

    @Test
    fun `the app off and the channel blocked - Open settings opens the app's first`() {
        r.host.appOff = true
        r.host.channelBlocked = true
        r.shares.accept("s1")
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["s1"])
        r.shares.openNotificationSettings()
        assertEquals(listOf("settings:app"), r.host.events.toList())
    }

    @Test
    fun `the permission granted but the channel blocked - nothing starts`() {
        r.host.notifications = false
        r.host.channelBlocked = true
        r.shares.accept("s1")
        assertEquals(listOf("notifications:s1"), r.host.events.toList())
        r.host.notifications = true
        r.shares.notificationsAnswered("s1", granted = true)
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["s1"])
        nothingStarted()
    }

    @Test
    fun `Android's capture yes with the app's notifications off starts nothing`() {
        r.host.appOff = true
        r.shares.consented("s1", r.grant)
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["s1"])
        nothingStarted()
    }

    @Test
    fun `Android's capture yes with the channel blocked starts nothing`() {
        r.host.channelBlocked = true
        r.shares.consented("s1", r.grant)
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["s1"])
        nothingStarted()
    }

    @Test
    fun `Share screen with the channel blocked - the same line, and nothing starts`() {
        r.host.channelBlocked = true
        r.shares.startOwn("build")
        assertEquals(PhoneShares.NOTIFICATIONS, r.shares.notes.value["own:build"])
        nothingStarted()
        r.shares.openNotificationSettings()
        assertEquals(listOf("settings:channel"), r.host.events.toList())
    }

    @Test
    fun `turned back on, the next Accept goes to Android's dialog and the line goes`() {
        r.host.appOff = true
        r.shares.accept("s1")
        r.host.appOff = false
        r.shares.accept("s1")
        assertEquals(listOf("consent:s1"), r.host.events.toList())
        assertEquals(null, r.shares.notes.value["s1"])
    }

    @Test
    fun `the host's check goes in order - the permission, the app's switch, the channel`() {
        assertEquals(NotifyBlock.NONE, NotifyBlock.of(permission = true, appOn = true, channelOn = true))
        assertEquals(NotifyBlock.PERMISSION, NotifyBlock.of(permission = false, appOn = false, channelOn = false))
        assertEquals(NotifyBlock.APP, NotifyBlock.of(permission = true, appOn = false, channelOn = false))
        assertEquals(NotifyBlock.CHANNEL, NotifyBlock.of(permission = true, appOn = true, channelOn = false))
    }
}
