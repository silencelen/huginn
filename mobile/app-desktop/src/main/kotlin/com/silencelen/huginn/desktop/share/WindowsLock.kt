package com.silencelen.huginn.desktop.share

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.Wtsapi32
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/**
 * The two wtsapi32 calls the Windows lock check makes, so a test can stand in
 * for Windows. [JnaWts] is the real one.
 */
interface WtsCalls {
    /**
     * `WTSQuerySessionInformationW([server], [session], [infoClass], [buffer], [bytes])`;
     * [server] null is WTS_CURRENT_SERVER_HANDLE. True when it filled [buffer],
     * which the caller then frees with [free].
     */
    fun query(server: Pointer?, session: Int, infoClass: Int, buffer: PointerByReference, bytes: IntByReference): Boolean

    /** `WTSFreeMemory`. */
    fun free(memory: Pointer)

    /** The last Win32 error of this thread, for the log line. */
    fun lastError(): Int
}

/**
 * jna-platform's own binding. `Wtsapi32.INSTANCE` is loaded with
 * W32APIOptions.DEFAULT_OPTIONS, whose function mapper calls the `W` export:
 * WTSQuerySessionInformationW. Touched only on Windows, at the first probe.
 */
object JnaWts : WtsCalls {
    override fun query(server: Pointer?, session: Int, infoClass: Int, buffer: PointerByReference, bytes: IntByReference): Boolean =
        Wtsapi32.INSTANCE.WTSQuerySessionInformation(WinNT.HANDLE(server), session, infoClass, buffer, bytes)

    override fun free(memory: Pointer) = Wtsapi32.INSTANCE.WTSFreeMemory(memory)

    override fun lastError(): Int = Native.getLastError()
}

/**
 * WTSINFOEXW from wtsapi32.h, read by offset (jna-platform has no structure
 * for it):
 *
 *     typedef struct _WTSINFOEXW { DWORD Level; WTSINFOEX_LEVEL_W Data; } WTSINFOEXW;
 *     typedef union _WTSINFOEX_LEVEL_W { WTSINFOEX_LEVEL1_W WTSInfoExLevel1; } WTSINFOEX_LEVEL_W;
 *     typedef struct _WTSINFOEX_LEVEL1_W {
 *         ULONG SessionId; WTS_CONNECTSTATE_CLASS SessionState; LONG SessionFlags;
 *         WCHAR WinStationName[WINSTATIONNAME_LENGTH + 1];   // 32 + 1
 *         WCHAR UserName[USERNAME_LENGTH + 1];               // 20 + 1
 *         WCHAR DomainName[DOMAIN_LENGTH + 1];               // 17 + 1
 *         LARGE_INTEGER LogonTime, ConnectTime, DisconnectTime, LastInputTime, CurrentTime;
 *         DWORD IncomingBytes, OutgoingBytes, IncomingFrames, OutgoingFrames,
 *               IncomingCompressedBytes, OutgoingCompressedBytes;
 *     } WTSINFOEX_LEVEL1_W;
 *
 * ⚠ The union holds LARGE_INTEGERs, so it is 8-byte aligned: Data starts at 8,
 * not 4, and SessionFlags (after SessionId and SessionState) at 16. Packed at 4,
 * a reader would take SessionState (WTSActive is 0) for SessionFlags, and every
 * unlocked session would read as locked. WindowsLockTest derives these numbers
 * from the documented fields by the C rules and by JNA's MSVC layout.
 */
object WtsInfoEx {
    const val LEVEL_OFFSET: Long = 0
    const val DATA_OFFSET: Long = 8
    const val FLAGS_OFFSET: Long = DATA_OFFSET + 8
    const val SIZE: Int = 232

    /** The only level there is: Data is a WTSINFOEX_LEVEL1_W. */
    const val LEVEL1: Int = 1

    /** SessionFlags: WTS_SESSIONSTATE_LOCK, WTS_SESSIONSTATE_UNLOCK. Anything else (WTS_SESSIONSTATE_UNKNOWN) cannot be told. */
    const val SESSIONSTATE_LOCK: Int = 0
    const val SESSIONSTATE_UNLOCK: Int = 1

    /** WTS_INFO_CLASS.WTSSessionInfoEx. */
    const val INFO_CLASS: Int = 25

    /** WTS_CURRENT_SESSION: the session this process runs in, not the console's. */
    const val CURRENT_SESSION: Int = -1

    /** The lock state in a WTSINFOEXW of [bytes] bytes at [p]. */
    fun read(p: Pointer, bytes: Int): LockReading {
        if (bytes < SIZE) return LockReading(LockState.UNKNOWN, "a WTSINFOEXW of $bytes bytes, not $SIZE")
        val level = p.getInt(LEVEL_OFFSET)
        if (level != LEVEL1) return LockReading(LockState.UNKNOWN, "WTSINFOEXW level $level")
        return when (val flags = p.getInt(FLAGS_OFFSET)) {
            SESSIONSTATE_LOCK -> LockReading(LockState.LOCKED)
            SESSIONSTATE_UNLOCK -> LockReading(LockState.UNLOCKED)
            else -> LockReading(LockState.UNKNOWN, "SessionFlags $flags")
        }
    }
}

/**
 * Whether this Windows session is locked: WTSQuerySessionInformationW(
 * WTS_CURRENT_SERVER_HANDLE, WTS_CURRENT_SESSION, WTSSessionInfoEx), its
 * SessionFlags. The session's own lock state: Win+L and an idle lock set it;
 * a UAC prompt (the secure desktop) does not, so the share goes on there, its
 * frames black.
 *
 * Every buffer the call hands back is freed (WTSFreeMemory), whatever it says;
 * WTS_CURRENT_SERVER_HANDLE is not a handle that needs closing. A library that
 * cannot load (JNA's native unpacked nowhere, a runtime image without
 * java.logging) is unknown for the rest of the run, never retried per look.
 * On Windows 7 and Server 2008 R2 the two flags are reversed (Microsoft's
 * docs), so there it is never asked: unknown.
 */
class WtsLockProbe(
    private val wts: () -> WtsCalls = { JnaWts },
    private val osVersion: String = System.getProperty("os.version").orEmpty(),
) : () -> LockReading {
    /** Why this run can never ask; set once. */
    @Volatile private var never: String? = null

    override fun invoke(): LockReading {
        never?.let { return LockReading(LockState.UNKNOWN, it) }
        if (osVersion == "6.1" || osVersion.startsWith("6.1.")) return giveUp("Windows $osVersion reports the lock flags reversed")
        val calls = try { wts() } catch (e: LinkageError) { return giveUp(e) }
        val buffer = try { PointerByReference() } catch (e: LinkageError) { return giveUp(e) }
        val bytes = IntByReference()
        val ok = try {
            calls.query(null, WtsInfoEx.CURRENT_SESSION, WtsInfoEx.INFO_CLASS, buffer, bytes)
        } catch (e: LinkageError) {
            return giveUp(e)
        }
        if (!ok) {
            val err = runCatching { calls.lastError() }.getOrDefault(-1)
            return LockReading(LockState.UNKNOWN, "WTSQuerySessionInformationW failed (error $err)")
        }
        val p = buffer.value ?: return LockReading(LockState.UNKNOWN, "WTSQuerySessionInformationW gave no buffer")
        try {
            return WtsInfoEx.read(p, bytes.value)
        } finally {
            calls.free(p)
        }
    }

    private fun giveUp(e: LinkageError) = giveUp("${e::class.simpleName}: ${e.message}")

    private fun giveUp(why: String): LockReading {
        never = why
        return LockReading(LockState.UNKNOWN, why)
    }
}
