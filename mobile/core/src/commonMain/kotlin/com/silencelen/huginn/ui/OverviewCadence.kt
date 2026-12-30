package com.silencelen.huginn.ui

/**
 * When a session's Overview is fetched — one rule for both clients.
 *
 * ⚠ THE OWNER (2026-10-01): the Overview tab "seems to fully fetch and rerender
 * from scratch everything but the user input boxes every time. lets ensure this is
 * a task of starting the session, and updated periodically in the background, with
 * a refresh upon navigation."
 *
 * Until then each client polled ONLY while the tab was on screen, and the phone
 * also blanked what it had and asked for the whole map again with no cursor on
 * every visit — so every return to the tab was an empty pane, a full
 * whole-transcript walk on the host, and a list built from nothing.
 *
 * Now:
 *  - the loop starts when the SESSION opens, so the first visit to the tab finds
 *    the map already there;
 *  - ⚠ but its first fetch behind the other tabs waits until opening is DONE
 *    (12-05: "Keep 10-01, but load later"): the conversation's first page on
 *    screen and the open's own first loads answered — the history, the strip's
 *    agents list, the ruler's person index — and then [SETTLE_MS]. The header and
 *    the map were measured at 0.5-0.6 s of the host's time each on a big session,
 *    asked for beside the open they only slowed; now they never compete with it.
 *    The tab shown before that fetches at once;
 *  - behind the other tabs it keeps the map current at [BACKGROUND_MS] — cheap,
 *    because the cursor makes an unchanged session two numbers on the wire;
 *  - arriving on the tab refreshes at once (the header too) and then polls at
 *    [FOREGROUND_MS];
 *  - nothing already fetched for this session is thrown away to do any of that.
 *
 * Neither client polls while it is not visible — that gate stays each shell's own
 * (a lifecycle on the phone, window presence on the desktop).
 */
object OverviewCadence {
    const val FOREGROUND_MS: Long = 5_000
    const val BACKGROUND_MS: Long = 30_000

    /**
     * How long the map waits, once opening the session is done, before its first
     * fetch behind the other tabs: the open's own late work (the frames after the
     * first page, a second tail read) goes first.
     */
    const val SETTLE_MS: Long = 2_000

    /**
     * The longest the map behind the other tabs waits for opening to be done
     * ([SETTLE_MS] still follows). An open is normally done in a second or two;
     * a page that is never drawn (the app sent to the background mid-open), a
     * load the host never answers, or the ruler's index asked again for every
     * message that lands must not keep the map from ever starting.
     */
    const val OPEN_CEILING_MS: Long = 15_000

    /** How long to wait between graph polls. */
    fun intervalMs(onTab: Boolean): Long = if (onTab) FOREGROUND_MS else BACKGROUND_MS

    /** Whether anything is asked at all: behind the other tabs not while the phone saves its owner's mobile data. */
    fun asks(onTab: Boolean, savesData: Boolean): Boolean = onTab || !savesData

    /**
     * Whether this pass should also fetch the header (`/overview`, which carries
     * meta and the totals the map does not): on the first pass for a session, and
     * on every arrival at the tab. Behind the tab the cursor poll is enough.
     */
    fun fetchHeader(onTab: Boolean, haveHeader: Boolean): Boolean = onTab || !haveHeader

    /** Whether a cached answer may be kept when the loop (re)starts for [name]. */
    fun keepCache(cachedFor: String?, name: String): Boolean = cachedFor == name
}
