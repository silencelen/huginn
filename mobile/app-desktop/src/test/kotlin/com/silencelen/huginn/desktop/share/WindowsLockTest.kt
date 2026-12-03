package com.silencelen.huginn.desktop.share

import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.Union
import com.sun.jna.platform.win32.Wtsapi32
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Windows (M5): `WTSQuerySessionInformationW(WTS_CURRENT_SERVER_HANDLE,
 * WTS_CURRENT_SESSION, WTSSessionInfoEx)`, read as WTSINFOEXW, and the buffer
 * freed with WTSFreeMemory every time.
 *
 * jna-platform has no structure for WTSINFOEXW, so it is read by offset, and
 * the offsets are proven here against the layout wtsapi32.h documents, two
 * ways that share nothing with the code: the C rules worked by hand over the
 * documented fields, and JNA's own MSVC layout of a mirror of the structs. The
 * stand-in wtsapi32 below hands out buffers laid out by that mirror, so a
 * decoder reading the wrong offset reads the wrong field.
 *
 * The trap the order names: `Level` is a DWORD, but the union after it holds
 * LARGE_INTEGERs, so it is 8-byte aligned. A reader that packs Data at 4 reads
 * SessionState (WTSActive = 0) where SessionFlags should be, and an unlocked
 * session reads as locked.
 */
class WindowsLockTest {

    // ------------------------------------------------- the documented layout

    /** A C type on Windows x64 (MSVC, default packing 8): its size and alignment. */
    private data class C(val size: Int, val align: Int)

    private val dword = C(4, 4) // DWORD, ULONG, LONG, and an enum (WTS_CONNECTSTATE_CLASS)
    private val wchar = C(2, 2) // WCHAR is 16-bit on Windows
    private val largeInteger = C(8, 8) // a union holding a LONGLONG

    private fun array(t: C, n: Int) = C(t.size * n, t.align)

    private fun roundUp(n: Int, a: Int) = (n + a - 1) / a * a

    /** A struct by the C rules: each field at its own alignment (at most the packing, 8), the size rounded to the largest. */
    private fun struct(vararg fields: Pair<String, C>): Pair<C, Map<String, Int>> {
        var off = 0
        var align = 1
        val at = LinkedHashMap<String, Int>()
        for ((name, t) in fields) {
            val a = minOf(t.align, 8)
            off = roundUp(off, a)
            at[name] = off
            off += t.size
            align = maxOf(align, a)
        }
        return C(roundUp(off, align), align) to at
    }

    private fun union(vararg members: C): C {
        val align = members.maxOf { minOf(it.align, 8) }
        return C(roundUp(members.maxOf { it.size }, align), align)
    }

    // wtsapi32.h: WINSTATIONNAME_LENGTH 32, USERNAME_LENGTH 20, DOMAIN_LENGTH 17; each array holds one more.
    private val level1 = struct(
        "SessionId" to dword,
        "SessionState" to dword,
        "SessionFlags" to dword,
        "WinStationName" to array(wchar, 32 + 1),
        "UserName" to array(wchar, 20 + 1),
        "DomainName" to array(wchar, 17 + 1),
        "LogonTime" to largeInteger,
        "ConnectTime" to largeInteger,
        "DisconnectTime" to largeInteger,
        "LastInputTime" to largeInteger,
        "CurrentTime" to largeInteger,
        "IncomingBytes" to dword,
        "OutgoingBytes" to dword,
        "IncomingFrames" to dword,
        "OutgoingFrames" to dword,
        "IncomingCompressedBytes" to dword,
        "OutgoingCompressedBytes" to dword,
    )
    private val infoEx = struct("Level" to dword, "Data" to union(level1.first))

    @Test
    fun `the offsets are the documented layout's, by the C rules`() {
        val (size, at) = infoEx
        assertEquals(0, at.getValue("Level"))
        assertEquals(8, at.getValue("Data"), "the union of LARGE_INTEGERs is 8-byte aligned")
        assertEquals(WtsInfoEx.LEVEL_OFFSET, at.getValue("Level").toLong())
        assertEquals(WtsInfoEx.DATA_OFFSET, at.getValue("Data").toLong())
        assertEquals(WtsInfoEx.FLAGS_OFFSET, (at.getValue("Data") + level1.second.getValue("SessionFlags")).toLong())
        assertEquals(16L, WtsInfoEx.FLAGS_OFFSET)
        assertEquals(WtsInfoEx.SIZE, size.size)
        assertEquals(232, WtsInfoEx.SIZE)
    }

    /** WTSINFOEX_LEVEL1_W as JNA lays it out for MSVC. ShortArray for WCHAR: JNA's char is wchar_t, 32-bit on Linux. */
    @Structure.FieldOrder(
        "SessionId", "SessionState", "SessionFlags", "WinStationName", "UserName", "DomainName",
        "LogonTime", "ConnectTime", "DisconnectTime", "LastInputTime", "CurrentTime",
        "IncomingBytes", "OutgoingBytes", "IncomingFrames", "OutgoingFrames", "IncomingCompressedBytes", "OutgoingCompressedBytes",
    )
    class Level1Mirror : Structure(Structure.ALIGN_MSVC) {
        @JvmField var SessionId: Int = 0
        @JvmField var SessionState: Int = 0
        @JvmField var SessionFlags: Int = 0
        @JvmField var WinStationName = ShortArray(33)
        @JvmField var UserName = ShortArray(21)
        @JvmField var DomainName = ShortArray(18)
        @JvmField var LogonTime: Long = 0
        @JvmField var ConnectTime: Long = 0
        @JvmField var DisconnectTime: Long = 0
        @JvmField var LastInputTime: Long = 0
        @JvmField var CurrentTime: Long = 0
        @JvmField var IncomingBytes: Int = 0
        @JvmField var OutgoingBytes: Int = 0
        @JvmField var IncomingFrames: Int = 0
        @JvmField var OutgoingFrames: Int = 0
        @JvmField var IncomingCompressedBytes: Int = 0
        @JvmField var OutgoingCompressedBytes: Int = 0

        fun offsetOf(field: String) = fieldOffset(field)
    }

    class LevelMirror : Union(null as Pointer?, Structure.ALIGN_MSVC) {
        @JvmField var WTSInfoExLevel1 = Level1Mirror()
    }

    @Structure.FieldOrder("Level", "Data")
    class InfoExMirror : Structure(Structure.ALIGN_MSVC) {
        @JvmField var Level: Int = 0
        @JvmField var Data = LevelMirror()

        fun offsetOf(field: String) = fieldOffset(field)
    }

    @Test
    fun `the offsets are the documented layout's, by JNA's own MSVC layout`() {
        val m = InfoExMirror()
        assertEquals(WtsInfoEx.LEVEL_OFFSET, m.offsetOf("Level").toLong())
        assertEquals(WtsInfoEx.DATA_OFFSET, m.offsetOf("Data").toLong())
        assertEquals(WtsInfoEx.FLAGS_OFFSET, (m.offsetOf("Data") + Level1Mirror().offsetOf("SessionFlags")).toLong())
        assertEquals(WtsInfoEx.SIZE, m.size())
    }

    @Test
    fun `the call asks WTSSessionInfoEx of this session on this server`() {
        assertEquals(Wtsapi32.WTS_INFO_CLASS.WTSSessionInfoEx, WtsInfoEx.INFO_CLASS)
        // WTS_CURRENT_SESSION is (DWORD)-1: the session this process runs in, not the console's.
        assertEquals(-1, WtsInfoEx.CURRENT_SESSION)
        val wts = FakeWts()
        WtsLockProbe(wts = { wts }, osVersion = WIN11)()
        assertEquals(listOf(Query(server = null, session = -1, infoClass = 25)), wts.queries)
    }

    // ------------------------------------------------- the stand-in wtsapi32

    data class Query(val server: Pointer?, val session: Int, val infoClass: Int)

    /** wtsapi32 played by the test: each buffer a WTSINFOEXW laid out by JNA's MSVC mirror. */
    private class FakeWts(
        var level: Int = 1,
        var flags: Int = 1,
        var state: Int = 0, // WTSActive
        var bytes: Int? = null,
        var ok: Boolean = true,
        var noBuffer: Boolean = false,
        var fault: Throwable? = null,
    ) : WtsCalls {
        val queries = mutableListOf<Query>()
        val handed = mutableListOf<Pointer>()
        val freed = mutableListOf<Pointer>()
        private val kept = mutableListOf<InfoExMirror>()

        override fun query(server: Pointer?, session: Int, infoClass: Int, buffer: PointerByReference, bytes: IntByReference): Boolean {
            queries += Query(server, session, infoClass)
            fault?.let { throw it }
            if (!ok) return false
            if (noBuffer) { buffer.value = null; bytes.value = 0; return true }
            val m = InfoExMirror()
            m.Level = level
            m.Data.setType(Level1Mirror::class.java)
            m.Data.WTSInfoExLevel1.apply {
                SessionId = 2
                SessionState = state
                SessionFlags = flags
                LogonTime = 0x01DB_0000_0000_0000L
            }
            m.write()
            kept += m
            handed += m.pointer
            buffer.value = m.pointer
            bytes.value = this.bytes ?: m.size()
            return true
        }

        override fun free(memory: Pointer) {
            freed += memory
        }

        override fun lastError(): Int = 1_008 // ERROR_NO_TOKEN, any number will do
    }

    private fun probe(wts: FakeWts, os: String = WIN11) = WtsLockProbe(wts = { wts }, osVersion = os)

    @Test
    fun `SessionFlags LOCK is locked, UNLOCK is unlocked, anything else cannot be told`() {
        assertEquals(LockState.LOCKED, probe(FakeWts(flags = 0))().state)
        assertEquals(LockState.UNLOCKED, probe(FakeWts(flags = 1))().state)
        for (f in listOf(-1, 2, 7, 256)) {
            assertEquals(LockState.UNKNOWN, probe(FakeWts(flags = f))().state, "flags $f")
        }
    }

    /** The trap: an unlocked, active session (SessionState WTSActive = 0) must never read as locked. */
    @Test
    fun `an unlocked active session is unlocked, whatever SessionState holds`() {
        for (state in 0..9) {
            assertEquals(LockState.UNLOCKED, probe(FakeWts(flags = 1, state = state))().state, "SessionState $state")
            assertEquals(LockState.LOCKED, probe(FakeWts(flags = 0, state = state))().state, "SessionState $state")
        }
    }

    @Test
    fun `a level other than 1, or a buffer too short, cannot be told`() {
        assertEquals(LockState.UNKNOWN, probe(FakeWts(level = 2, flags = 0))().state)
        assertEquals(LockState.UNKNOWN, probe(FakeWts(level = 0, flags = 0))().state)
        assertEquals(LockState.UNKNOWN, probe(FakeWts(flags = 0, bytes = WtsInfoEx.SIZE - 1))().state)
        assertEquals(LockState.UNKNOWN, probe(FakeWts(flags = 0, bytes = 20))().state)
    }

    @Test
    fun `every buffer handed out is freed, once, also when it cannot be read`() {
        val cases = listOf(FakeWts(flags = 0), FakeWts(flags = 1), FakeWts(flags = 9), FakeWts(level = 2), FakeWts(bytes = 8))
        for (wts in cases) {
            probe(wts)()
            assertEquals(1, wts.handed.size)
            assertEquals(1, wts.freed.size, "a buffer was not freed (or freed twice)")
            // By address: the probe reads the buffer back through a Pointer of its own.
            assertEquals(Pointer.nativeValue(wts.handed.single()), Pointer.nativeValue(wts.freed.single()), "freed something it was not handed")
        }
    }

    /** No leak per look: a thousand looks, a thousand frees of exactly what was handed out. */
    @Test
    fun `a thousand looks free a thousand buffers`() {
        val wts = FakeWts(flags = 1)
        val p = probe(wts)
        repeat(1_000) { assertEquals(LockState.UNLOCKED, p().state) }
        assertEquals(1_000, wts.queries.size)
        assertEquals(wts.handed.map(Pointer::nativeValue), wts.freed.map(Pointer::nativeValue))
    }

    @Test
    fun `a call that fails cannot be told, frees nothing, and says why`() {
        val wts = FakeWts(ok = false)
        val r = probe(wts)()
        assertEquals(LockState.UNKNOWN, r.state)
        assertEquals(emptyList(), wts.freed)
        assertTrue("1008" in r.why, "the reason does not carry the error: ${r.why}")
        val none = FakeWts(noBuffer = true)
        assertEquals(LockState.UNKNOWN, probe(none)().state)
        assertEquals(emptyList(), none.freed)
    }

    /** JNA or wtsapi32 that cannot load (no java.logging in the image, a TEMP that refuses the dll): unknown, never asked again. */
    @Test
    fun `a library that cannot load is unknown, and is not loaded again every look`() {
        for (fault in listOf<Throwable>(UnsatisfiedLinkError("Unable to load library 'Wtsapi32'"), NoClassDefFoundError("com/sun/jna/Native"))) {
            val wts = FakeWts(fault = fault)
            val p = probe(wts)
            repeat(20) { assertEquals(LockState.UNKNOWN, p().state) }
            assertEquals(1, wts.queries.size, "${fault::class.simpleName}: tried ${wts.queries.size} times")
        }
        var loads = 0
        val p = WtsLockProbe(wts = { loads++; throw ExceptionInInitializerError("com.sun.jna.Native") }, osVersion = WIN11)
        repeat(20) { assertEquals(LockState.UNKNOWN, p().state) }
        assertEquals(1, loads)
    }

    /** Windows 7 and Server 2008 R2 report LOCK and UNLOCK the wrong way round (Microsoft's docs): never guess there. */
    @Test
    fun `Windows 7 cannot be told`() {
        val wts = FakeWts(flags = 0)
        assertEquals(LockState.UNKNOWN, probe(wts, os = "6.1")().state)
        assertEquals(emptyList(), wts.queries)
        assertEquals(LockState.LOCKED, probe(FakeWts(flags = 0), os = "6.3")().state)
    }

    private companion object {
        const val WIN11 = "10.0"
    }
}
