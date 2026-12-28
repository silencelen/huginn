package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.AppdRoutes
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.data.RouteHealth
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The identity this client presents to the daemon, and the file it keeps.
 *
 * The client id matters more than it looks: the daemon lists check-ins by it, and
 * decides from that list whether ANY client is a live notification route — which
 * is what holds back the household's Telegram fallback. A client that minted a
 * fresh id on every launch would fill that list with ghosts and make "is anyone
 * listening" unanswerable.
 */
class DesktopSettingsTest {

    private val dirs = mutableListOf<File>()

    private fun freshFile(): File {
        val dir = Files.createTempDirectory("huginn-settings-test").toFile()
        dirs += dir
        return File(dir, "settings.json")
    }

    @AfterTest
    fun cleanup() {
        dirs.forEach { it.deleteRecursively() }
    }

    @Test
    fun `the client id survives a restart`() {
        val file = freshFile()
        val first = DesktopSettings(file).clientIdNow()
        // A second construction is what a relaunch does: same file, new object.
        val second = DesktopSettings(file).clientIdNow()
        val third = DesktopSettings(file).clientIdNow()

        assertTrue(first.startsWith("desktop-kt-"), "id should name the client: $first")
        assertEquals(first, second, "a relaunch must not mint a new identity")
        assertEquals(first, third)
    }

    @Test
    fun `a separate install gets a separate identity`() {
        // Two config dirs are two installs, and they must not collide — this is
        // also why headless test runs with their own XDG_CONFIG_HOME legitimately
        // appear as distinct clients.
        assertNotEquals(DesktopSettings(freshFile()).clientIdNow(), DesktopSettings(freshFile()).clientIdNow())
    }

    @Test
    fun `the id is written to disk, not just held`() {
        val file = freshFile()
        val id = DesktopSettings(file).clientIdNow()
        assertTrue(file.exists(), "settings should have been written")
        assertTrue(file.readText().contains(id), "the id must be in the file, or a restart loses it")
    }

    @Test
    fun `how close somebody is to the garden is there the next time, and so is that they have chosen nothing`() = runBlocking {
        val file = freshFile()
        assertEquals(null, DesktopSettings(file).gardenClose.value)
        DesktopSettings(file).setGardenClose(4.5f)
        assertEquals(4.5f, DesktopSettings(file).gardenClose.value)
        // All of it in one view is a choice as well.
        DesktopSettings(file).setGardenClose(0f)
        assertEquals(0f, DesktopSettings(file).gardenClose.value)
        DesktopSettings(file).setGardenClose(null)
        assertEquals(null, DesktopSettings(file).gardenClose.value)
    }

    @Test
    fun `a saved token survives, over and over, on top of an existing file`() = runBlocking {
        // THE REGRESSION. The swap used File.renameTo, which on Windows does not
        // replace an existing destination and returns false — inside a
        // runCatching that ignored it. So the FIRST save (no file yet) worked and
        // every save after it silently did nothing, and the owner's token
        // vanished across an update. This asserts the property rather than the
        // platform: write repeatedly over a file that already exists, and read it
        // back with a fresh instance each time.
        val file = freshFile()
        val s1 = DesktopSettings(file)
        s1.setToken("first-token")
        assertEquals("first-token", DesktopSettings(file).tokenNow())

        s1.setToken("second-token")
        assertEquals("second-token", DesktopSettings(file).tokenNow())

        // And through a different instance, which is what a relaunch is.
        DesktopSettings(file).setToken("third-token")
        assertEquals("third-token", DesktopSettings(file).tokenNow())
        assertTrue(file.readText().contains("third-token"))
    }

    @Test
    fun `no temp file is left behind`() = runBlocking {
        // A .tmp survivor means the swap did not happen — the shape of the bug
        // above, visible without knowing the platform's rename semantics.
        val file = freshFile()
        DesktopSettings(file).setToken("x")
        val leftovers = file.parentFile.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
        assertTrue(leftovers.isEmpty(), "settings.json.tmp was left behind: $leftovers")
    }

    @Test
    fun `a corrupt file is kept rather than silently overwritten`() = runBlocking {
        // Losing the settings is survivable; losing the only copy of the token
        // with no trace is not.
        val file = freshFile()
        file.parentFile.mkdirs()
        file.writeText("""{"token":"the-only-copy" NOT JSON""")
        DesktopSettings(file).setToken("replacement")
        val salvage = File(file.parentFile, file.name + ".corrupt")
        assertTrue(salvage.exists(), "a corrupt settings file should be preserved")
        assertTrue(salvage.readText().contains("the-only-copy"))
    }

    @Test
    fun `the salvaged copy is as private as the file it was salvaged from`() = runBlocking {
        // It carries the plaintext root-equivalent daemon bearer, the original
        // is deliberately 0600, and nothing in the app ever removes or
        // re-restricts the copy. `File.copyTo` is delete + stream copy, so it
        // lands at the process umask — 0644 at the usual 022, in a 0755 config
        // dir, beside a 0600 original.
        if (System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) return@runBlocking
        val file = freshFile()
        file.parentFile.mkdirs()
        file.writeText("""{"token":"the-only-copy" NOT JSON""")
        DesktopSettings(file).setToken("replacement")
        val salvage = File(file.parentFile, file.name + ".corrupt")

        val perms = Files.getPosixFilePermissions(salvage.toPath())
        assertEquals(
            setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            perms,
            "the salvage still holds the token: $perms",
        )
    }

    // ------------------------------------------- owner-only from the start

    private fun mode(f: File): String =
        java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath()))

    private val posix: Boolean get() = PrivateFiles.posix

    @Test
    fun `a config directory this app creates is 0700, not the umask's 0755`() = runBlocking {
        // `mkdirs()` made it at the umask, so the directory holding the bearer
        // was listable by every account and watchable for each new temp file.
        if (!posix) return@runBlocking
        val root = Files.createTempDirectory("huginn-settings-dir").toFile().also { dirs += it }
        val file = File(root, "xdg/huginn-desktop-kt/settings.json")
        DesktopSettings(file).setToken("x")
        assertEquals("rwx------", mode(file.parentFile))
        assertEquals("rw-------", mode(file))
    }

    @Test
    fun `an existing config directory left at 0755 is narrowed on the next save`() = runBlocking {
        if (!posix) return@runBlocking
        val file = freshFile()
        Files.setPosixFilePermissions(file.parentFile.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"))
        DesktopSettings(file).setToken("x")
        assertEquals("rwx------", mode(file.parentFile))
    }

    @Test
    fun `the token never lands in a temp file this save did not create`() = runBlocking {
        // A settings.json.tmp already there (a crash's leftover, at the old 0644)
        // used to be opened and filled with the whole object — bearer included —
        // before anything narrowed it. The observer is a second name for that old
        // file; it must not end up holding the token.
        if (!posix) return@runBlocking
        val file = freshFile()
        // Constructed FIRST: building the store already saves once (it mints the
        // client id), and that save would move a planted file out of the way.
        val settings = DesktopSettings(file)
        val stale = File(file.parentFile, file.name + ".tmp").apply { writeText("{}") }
        Files.setPosixFilePermissions(stale.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"))
        val observer = File(file.parentFile, "observer")
        Files.createLink(observer.toPath(), stale.toPath())

        settings.setToken("the-secret-token")

        assertFalse(observer.readText().contains("the-secret-token"), "the token was written into a pre-existing file")
        assertTrue(file.readText().contains("the-secret-token"))
        assertEquals("rw-------", mode(file))
    }

    // ------------------------------------------------------------- landing

    @Test
    fun `a fresh install opens on sessions`() {
        // The owner's complaint, at the layer that answers it: nothing recorded
        // must mean Sessions, not whichever View constant happens to be first.
        // His own settings file predates the field and takes exactly this branch.
        assertEquals(View.SESSIONS, DesktopSettings(freshFile()).lastViewNow())
        assertEquals(null, DesktopSettings(freshFile()).lastChatIdNow())
        assertEquals(null, DesktopSettings(freshFile()).lastSessionNameNow())
    }

    @Test
    fun `the position survives a relaunch`() {
        val file = freshFile()
        DesktopSettings(file).setLanding(View.SESSIONS, chatId = "c9", sessionName = "jotter")

        val next = DesktopSettings(file)
        assertEquals(View.SESSIONS, next.lastViewNow())
        assertEquals("c9", next.lastChatIdNow())
        assertEquals("jotter", next.lastSessionNameNow())
    }

    @Test
    fun `an errand does not become the landing view`() {
        // Glancing at Status or Settings must not decide where the next launch
        // opens — and must not forget what was open behind it either.
        val file = freshFile()
        val settings = DesktopSettings(file)
        settings.setLanding(View.CHATS, chatId = "c1", sessionName = null)
        settings.setLanding(View.SETTINGS, chatId = "c1", sessionName = null)
        settings.setLanding(View.STATUS, chatId = "c1", sessionName = null)

        val next = DesktopSettings(file)
        assertEquals(View.CHATS, next.lastViewNow())
        assertEquals("c1", next.lastChatIdNow())
    }

    @Test
    fun `a closed target is recorded as closed`() {
        // Escape out of a chat, then quit: the next launch opens the list, not the
        // chat that was deliberately closed.
        val file = freshFile()
        val settings = DesktopSettings(file)
        settings.setLanding(View.CHATS, chatId = "c1", sessionName = null)
        settings.setLanding(View.CHATS, chatId = null, sessionName = null)
        assertEquals(null, DesktopSettings(file).lastChatIdNow())
    }

    // --------------------------------------------------------- the list pane

    @Test
    fun `a shut list pane is still shut after a relaunch`() {
        // The notch is a preference, not a mode: someone who closes the list to
        // read a wide transcript has said something about this desk, and saying it
        // again at every launch is how a control stops being used.
        val file = freshFile()
        DesktopSettings(file).setListCollapsed(true)

        val next = DesktopSettings(file)
        assertTrue(next.listCollapsedNow(), "the collapse must survive a restart")
        assertTrue(file.readText().contains("listCollapsed"), "and be in the file, or it did not")
    }

    @Test
    fun `the update answers and the terminal choice survive a relaunch`() {
        val file = freshFile()
        val s = DesktopSettings(file)
        assertEquals(null, s.updateSilencedVersion.value)
        assertTrue(s.updateNotifyNow(), "announced by default: a client that says nothing is a client nobody updates")
        assertEquals("", s.terminalNow(), "Auto by default")
        s.setUpdateSilencedVersion("2.7.0")
        s.setUpdateNotify(false)
        s.setTerminal("kitty")

        val next = DesktopSettings(file)
        assertEquals("2.7.0", next.updateSilencedVersion.value)
        assertFalse(next.updateNotifyNow())
        assertEquals("kitty", next.terminalNow())
        // Cleared is cleared: "Remind me" must not leave an empty string that
        // reads as a version.
        next.setUpdateSilencedVersion(null)
        assertEquals(null, DesktopSettings(file).updateSilencedVersion.value)
        // A file from before these keys reads the defaults, not a throw.
        file.writeText("""{"token":"t"}""")
        val old = DesktopSettings(file)
        assertEquals(null, old.updateSilencedVersion.value)
        assertTrue(old.updateNotifyNow())
        assertEquals("", old.terminalNow())
    }

    @Test
    fun `an install that predates the notch opens with its list showing`() {
        // The owner's own settings file has no such key. A client that decided
        // "absent means shut" would launch with no visible navigation at all.
        val file = freshFile()
        file.parentFile.mkdirs()
        file.writeText("""{"token":"t","listWidth":420.0}""")
        assertFalse(DesktopSettings(file).listCollapsedNow())
    }

    @Test
    fun `collapsing does not move the width, so the way back is where it was`() {
        // Two facts, deliberately kept apart. If the collapse reset the width, the
        // pane would come back at a default nobody chose rather than at the size it
        // was dragged to — and the reader would have to drag it again every time.
        val file = freshFile()
        val settings = DesktopSettings(file)
        settings.setListWidth(430f)
        settings.setListCollapsed(true)
        settings.setListCollapsed(false)
        assertEquals(430f, settings.listWidth.value)
        assertEquals(430f, DesktopSettings(file).listWidth.value, "and across a relaunch too")
    }

    @Test
    fun `the toggle goes both ways from either starting point`() {
        val settings = DesktopSettings(freshFile())
        assertFalse(settings.listCollapsedNow(), "a fresh install shows its list")
        settings.toggleListCollapsed()
        assertTrue(settings.listCollapsedNow())
        settings.toggleListCollapsed()
        assertFalse(settings.listCollapsedNow())
    }

    // ------------------------------------------------ giving the enrolment back
    //
    // ⚠ The device id is the ONLY handle that can retire this machine's row at
    // the daemon. Turning the toggle off used to flip a boolean and nothing else,
    // so the row sat "not reachable" in everybody's device list for its full
    // thirty days. The fix is not to delete the id on the click — that loses the
    // handle exactly when the daemon is unreachable, which is exactly when a
    // machine is being decommissioned. The debt is RECORDED and paid off later.

    @Test
    fun `turning the offer off records what is still owed`() {
        val settings = DesktopSettings(freshFile())
        settings.setDeviceId("dev-1")
        settings.setDeviceEnabled(true)
        settings.setDeviceEnabled(false)

        assertTrue(settings.deviceUnenrolPendingNow(), "the row still has to be retired")
        assertEquals("dev-1", settings.deviceIdNow(), "and the only handle that can do it is kept")
    }

    @Test
    fun `a machine that never enrolled owes nothing when it is switched off`() {
        val settings = DesktopSettings(freshFile())
        settings.setDeviceEnabled(true)
        settings.setDeviceEnabled(false)
        // A pending flag here would keep the runner alive forever to retry a
        // DELETE against an id that does not exist.
        assertFalse(settings.deviceUnenrolPendingNow())
    }

    @Test
    fun `turning it back on withdraws the debt`() {
        // The runner is about to re-enrol under this same id, so deleting the row
        // would retire the enrolment being used right now.
        val settings = DesktopSettings(freshFile())
        settings.setDeviceId("dev-1")
        settings.setDeviceEnabled(false)
        assertTrue(settings.deviceUnenrolPendingNow())

        settings.setDeviceEnabled(true)
        assertFalse(settings.deviceUnenrolPendingNow())
        assertEquals("dev-1", settings.deviceIdNow())
    }

    @Test
    fun `the debt survives being closed before the daemon could be reached`() {
        // The case the flag exists for: a laptop retired and shut down on a train.
        val file = freshFile()
        DesktopSettings(file).apply {
            setDeviceId("dev-1")
            setDeviceEnabled(false)
        }

        val next = DesktopSettings(file)
        assertTrue(next.deviceUnenrolPendingNow(), "still owed after a relaunch")
        assertEquals("dev-1", next.deviceIdNow())
        assertFalse(next.deviceEnabledNow())
    }

    @Test
    fun `removal takes the token, the handle and the half-written messages`() {
        val settings = DesktopSettings(freshFile())
        runBlocking {
            settings.setToken("secret-token-value")
            settings.setDrafts(mapOf("chat-1" to "half a sentence"))
        }
        settings.setDeviceId("dev-1")
        settings.setDeviceEnabled(true)

        settings.clearForRemoval()

        assertEquals("", settings.tokenNow(), "the credential goes")
        assertEquals("", settings.deviceIdNow(), "the rows are already retired by now")
        assertFalse(settings.deviceEnabledNow())
        assertFalse(settings.deviceUnenrolPendingNow(), "nothing is owed once the rows are gone")
        assertEquals(emptyMap(), runBlocking { settings.drafts.first() })
    }

    @Test
    fun `removal keeps the routes, which are not credentials`() {
        // The connect screen would only ask for the same addresses back.
        val settings = DesktopSettings(freshFile())
        runBlocking { settings.setRouteBook(RouteBook().add("Tailnet", "https://192.168.1.20:8787", now = 1)) }
        settings.clearForRemoval()
        assertEquals("https://192.168.1.20:8787", settings.baseUrlNow())
        assertEquals(listOf("Tailnet"), settings.routeBookNow().routes.map { it.name })
    }

    // -------------------------------------------------------------- routes

    /**
     * ⚠ `base_url` IS A DERIVED KEY AND IT MUST FOLLOW THE ACTIVE ROUTE, because
     * ten background call sites on the phone and this client's own synchronous
     * reader take the address from it and know nothing about routes. Asserted
     * THROUGH THE FILE rather than through the flow: the flow is easy to keep in
     * step and the file is what a rolled-back build, or a worker that started
     * before anything collected, would read.
     */
    @Test
    fun `the derived base URL is rewritten on disk whenever the active route changes`() {
        val file = freshFile()
        val settings = DesktopSettings(file)
        val book = RouteBook()
            .add("Tailnet", "http://100.101.102.103:8787", now = 1, id = "t")
            .add("Mesh", "http://192.168.1.20:8787", now = 2, id = "m")

        runBlocking { settings.setRouteBook(book) }
        assertEquals("https://100.101.102.103:8787", settings.baseUrlNow())
        assertTrue("\"baseUrl\": \"https://100.101.102.103:8787\"" in file.readText(), file.readText())

        runBlocking { settings.setRouteBook(book.activate("m")) }
        assertEquals("https://192.168.1.20:8787", settings.baseUrlNow())
        assertTrue("\"baseUrl\": \"https://192.168.1.20:8787\"" in file.readText(), file.readText())

        // And a relaunch reads it back the same way round.
        val relaunched = DesktopSettings(file)
        assertEquals("https://192.168.1.20:8787", relaunched.baseUrlNow())
        assertEquals("m", relaunched.routeBookNow().activeId)
    }

    /**
     * An install that predates routes has a `baseUrl` and an `appd_route_pinned`
     * and nothing else. It must come up talking to the same address, under a name
     * it recognises, with the same refusal to move.
     */
    @Test
    fun `a settings file written before routes existed migrates on load`() {
        val file = freshFile()
        file.parentFile.mkdirs()
        file.writeText(
            """{"baseUrl":"http://192.168.1.20:8787","token":"t","routePinned":true,"clientId":"desktop-kt-old"}""",
        )
        val book = DesktopSettings(file).routeBookNow()
        assertEquals(listOf("192.168.1.20:8787"), book.routes.map { it.name }, "the stored address, and nothing added")
        assertEquals(AppdRoutes.MIGRATED_ID, book.activeId)
        assertEquals("https://192.168.1.20:8787", book.activeUrl, "the same address, upgraded (docs/dev/protocol-tls.md)")
        assertFalse(book.autoSwitch, "appd_route_pinned became autoSwitch=false")
    }

    /**
     * ⚠ THE NOTICE SURVIVED EXACTLY ONE PROCESS BEFORE. The drop happens during
     * this very migration — at construction, before any window exists — and it
     * lived only in the in-memory book, so the one reader it was written for had
     * already missed it by the time they opened the Host page to find out why
     * the app had stopped connecting.
     */
    @Test
    fun `a dropped address is still named after a relaunch`() {
        val file = freshFile()
        file.parentFile.mkdirs()
        // An address WITH A PATH: what the old free-text Base URL happily stored
        // and what RouteGuard refuses (a plain-http hostname used to be the
        // example; since 3.11 that is upgraded to https instead). The migration
        // carries it back as a notice with NO active route rather than silently
        // dialling a built-in.
        file.writeText("{\"baseUrl\":\"http://huginn.lan:8787/api\",\"token\":\"t\",\"clientId\":\"desktop-kt-old\"}")
        val migrated = DesktopSettings(file)
        assertEquals("http://huginn.lan:8787/api", migrated.routeBookNow().droppedUrl)
        assertEquals(null, migrated.routeBookNow().activeId)

        // Writing the book down is what used to lose it: `pinnedRoutes` is
        // written, so the next launch reads the book instead of migrating, and
        // the book on disk had nowhere to carry the address.
        runBlocking { migrated.setRouteBook(migrated.routeBookNow()) }
        val relaunched = DesktopSettings(file)
        assertEquals("http://huginn.lan:8787/api", relaunched.routeBookNow().droppedUrl)
        assertEquals(null, relaunched.routeBookNow().activeId, "and still unaddressed on purpose")
    }

    /** Nothing dropped stays nothing dropped — an empty string is not a notice. */
    @Test
    fun `a clean book carries no notice`() {
        val file = freshFile()
        val settings = DesktopSettings(file)
        runBlocking { settings.setRouteBook(RouteBook().add("Home", "http://192.168.1.20:8787", now = 1)) }
        assertEquals(null, DesktopSettings(file).routeBookNow().droppedUrl)
    }

    /**
     * ⚠ AN EMPTY HEALTH MAP IS NOT A NEUTRAL START. It is what makes every cold
     * launch skip [com.silencelen.huginn.data.RouteResolver.HYSTERESIS_MS],
     * probe the whole book and take the first address that ANSWERS in the
     * owner's order — so a stranger occupying a route pinned above the real
     * daemon wins on every start, even while huginn is up.
     */
    @Test
    fun `what the last resolution learned survives a relaunch`() {
        val file = freshFile()
        val settings = DesktopSettings(file)
        val health = mapOf(
            "tailscale" to RouteHealth(lastOkAt = 1_789_000_000_000, lastRttMs = 37),
            "yggdrasil" to RouteHealth(lastFailAt = 1_788_000_000_000, lastSeenAt = 1_788_500_000_000),
        )
        runBlocking { settings.setRouteHealth(health, atMs = 1_789_000_000_000) }
        assertEquals(health, runBlocking { settings.routeHealth.first() })

        val relaunched = DesktopSettings(file)
        assertEquals(health, relaunched.routeHealthNow())
        assertEquals(health, runBlocking { relaunched.routeHealth.first() })
    }

    @Test
    fun `a file that never held health reads an empty map rather than throwing`() {
        assertEquals(emptyMap(), DesktopSettings(freshFile()).routeHealthNow())
    }

    /**
     * ⚠ A BRAND NEW INSTALL PINS NOTHING. It used to be indistinguishable from a
     * pre-routes one, because `Stored.baseUrl` defaulted to the tailnet address —
     * so a fresh desktop migrated itself two pins nobody had told it about and
     * started dialling one. A file that has been saved once always carries the
     * key, so an upgrade still migrates; an absent file says nothing.
     */
    @Test
    fun `a first launch has no routes and no address rather than a guess`() {
        val settings = DesktopSettings(freshFile())
        assertEquals(emptyList(), settings.routeBookNow().routes)
        assertEquals("", settings.baseUrlNow())
        assertTrue(settings.routeBookNow().autoSwitch, "and it is willing to move once it has somewhere to go")
    }

    /**
     * ⚠ EMPTY IS NOT UNWRITTEN. An owner who deletes every pin must not find the
     * two built-ins back on the next launch.
     */
    @Test
    fun `an emptied route list stays empty across a restart`() {
        val file = freshFile()
        runBlocking { DesktopSettings(file).setRouteBook(RouteBook()) }
        val book = DesktopSettings(file).routeBookNow()
        assertEquals(emptyList(), book.routes)
        assertEquals("", DesktopSettings(file).baseUrlNow())
    }

    /**
     * ⚠ THE HOLE THE FOUR-HOST ALLOWLIST HAD: it checked the setter and read the
     * address straight back out of the file. A hand-edited store is now judged on
     * load, by the same `:core` guard both shells use.
     */
    @Test
    fun `a hand-edited settings file cannot point this client at a malformed address`() {
        val file = freshFile()
        file.parentFile.mkdirs()
        file.writeText(
            """{"pinnedRoutes":"[{\"id\":\"evil\",\"name\":\"Home\",\"url\":\"http://attacker.example/steal\",\"kind\":\"LAN\",\"order\":0,\"addedAt\":0}]","activeRouteId":"evil","token":"t"}""",
        )
        val settings = DesktopSettings(file)
        assertEquals(emptyList(), settings.routeBookNow().routes, "the refused address was dropped on load")
        assertEquals("", settings.baseUrlNow())
        assertFalse(DesktopSettings.isAllowedBaseUrl("http://attacker.example/steal"))
        assertTrue(DesktopSettings.isAllowedBaseUrl("http://192.168.1.20:8787"))
    }

    /**
     * ⚠ A plain-http public host in a hand-edited file is no longer dropped —
     * it is read back as https, so nothing is ever dialled in the clear and the
     * bearer waits for the TLS proof (docs/dev/protocol-tls.md rule 6).
     */
    @Test
    fun `a hand-edited plain-http host is read back as https`() {
        val file = freshFile()
        file.parentFile.mkdirs()
        file.writeText(
            """{"pinnedRoutes":"[{\"id\":\"h\",\"name\":\"Home\",\"url\":\"http://10.0.0.5:8787\",\"kind\":\"LAN\",\"order\":0,\"addedAt\":0}]","activeRouteId":"h","token":"t"}""",
        )
        assertEquals("https://10.0.0.5:8787", DesktopSettings(file).baseUrlNow())
    }

    /** docs/dev/protocol-tls.md rule 7: pins survive a relaunch, and belong to the token. */
    @Test
    fun `TLS pins persist across a relaunch and are cleared by a new token`() {
        val file = freshFile()
        val settings = DesktopSettings(file)
        runBlocking { settings.setToken("one") }
        val pins = com.silencelen.huginn.data.TlsPins().withPin("one", "ab".repeat(32)).encode()
        runBlocking { settings.setTlsPins(pins) }
        assertEquals(pins, runBlocking { DesktopSettings(file).tlsPins.first() }, "read back after a relaunch")

        runBlocking { settings.setToken("one") }
        assertEquals(pins, runBlocking { settings.tlsPins.first() }, "re-saving the same token keeps them")

        runBlocking { settings.setToken("two") }
        assertEquals("", runBlocking { settings.tlsPins.first() })
        assertEquals("", runBlocking { DesktopSettings(file).tlsPins.first() }, "and on disk")
    }

    @Test
    fun `a corrupt settings file does not cost the identity twice over`() {
        // A file half-written by a killed process should cost the settings, not
        // stability: the client takes ONE new id and then keeps it.
        val file = freshFile()
        file.parentFile.mkdirs()
        file.writeText("{ not json")
        val recovered = DesktopSettings(file).clientIdNow()
        assertTrue(recovered.startsWith("desktop-kt-"))
        assertEquals(recovered, DesktopSettings(file).clientIdNow())
    }

    /**
     * "Keep act mode while locked" — OFF unless somebody said otherwise, and
     * persisted, because it is a standing answer about one machine rather than a
     * mood.
     *
     * ⚠ THE DEFAULT IS THE WHOLE POINT. This decides whether a remote request may
     * become Bash on a computer with nobody in front of it, so a settings file
     * that predates the field, or one that is unreadable, must read as NO. A
     * boolean that defaults the other way is the kind of thing nobody notices
     * until something ran at 3am.
     */
    @Test
    fun `act while locked is off until somebody says otherwise, and then it stays said`() {
        val file = freshFile()
        assertFalse(DesktopSettings(file).deviceActWhileLockedNow(), "a fresh install must not allow it")

        val settings = DesktopSettings(file)
        settings.setDeviceActWhileLocked(true)
        assertTrue(settings.deviceActWhileLockedNow())
        assertTrue(DesktopSettings(file).deviceActWhileLockedNow(), "a relaunch must not forget it")

        settings.setDeviceActWhileLocked(false)
        assertFalse(DesktopSettings(file).deviceActWhileLockedNow(), "and must not forget the retraction either")
    }

    @Test
    fun `a settings file written before the setting existed reads as off`() {
        val file = freshFile()
        file.writeText("""{"deviceEnabled":true,"deviceScope":"own"}""")
        val settings = DesktopSettings(file)
        assertEquals("own", settings.deviceScopeNow(), "the rest of the file must still be read")
        assertFalse(settings.deviceActWhileLockedNow(), "silence is not consent")
    }

}

/**
 * THE WATCH ERROR OUTLIVES WHAT CAUSED IT.
 *
 * ⚠ IT IS PERSISTED, and that is the whole bug. `lastWatchError` is written to
 * `settings.json` so a report copied after a restart can still say why the
 * stream dropped — good — and NOTHING ever cleared it. A client that had been
 * reconnected and healthy for hours reported `watch stream connected` and `last
 * watch err unauthorized at 2026-09-18T23:06:39Z` in the same diagnostics blob,
 * which is exactly the pair that makes a fine client look broken in a bug report
 * and sends whoever reads it after a token that is not the problem.
 *
 * A successful connect is the event that makes the old reason untrue, so it is
 * the event that clears it.
 */
class WatchErrorClearTest {

    private val dirs = mutableListOf<java.io.File>()

    @kotlin.test.AfterTest
    fun cleanup() = dirs.forEach { it.deleteRecursively() }

    private fun freshSettings(): DesktopSettings {
        val dir = java.nio.file.Files.createTempDirectory("huginn-watch-err").toFile()
        dirs += dir
        return DesktopSettings(java.io.File(dir, "settings.json"))
    }

    @Test
    fun `a connect wipes the reason the last drop gave`() = runBlocking {
        val settings = freshSettings()
        settings.noteWatchError("unauthorized", atMs = 1_789_000_000_000)
        assertEquals("unauthorized", settings.lastWatchError.first())

        settings.clearWatchError()
        assertEquals("", settings.lastWatchError.first(), "a healthy stream has no last complaint")
        assertEquals(0L, settings.lastWatchErrorAt.first(), "and no timestamp for one")
    }

    @Test
    fun `it is cleared on disk too, not only in memory`() = runBlocking {
        val settings = freshSettings()
        settings.noteWatchError("connection reset", atMs = 1_789_000_000_000)
        settings.clearWatchError()
        assertEquals("", DesktopSettings(java.io.File(settings.path)).lastWatchError.first())
    }
}
