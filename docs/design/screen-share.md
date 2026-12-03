# Screen shares

**Status:** implemented in huginn-appd 3.26.0 (the daemon and its MCP tools), Huginn Desktop 2.17.0 on
Windows and Linux X11 (a Wayland session is refused with the reason), the tray of huginn core 2.17.0, and
the Android app 3.24.0. Still to come: Wayland through xdg-desktop-portal, if wanted, and one window
instead of the whole screen on the desktop.

A Claude Code session asks to see the person's screen; the person accepts on one of their clients; frames come
up from that client, and the session receives them as image results. **See only**: a screenshot on request, or
a live watch (changed frames only, downscaled, at most one every 3 s). Whole screen or one window. The wire is
in [api.md, Screen shares](../reference/api.md#screen-shares).

## Decisions

1. **Consent first.** Nothing is captured before Accept. A request becomes a card on every client that can
   capture (the watch digest's `shares`) and a `share_request` push to phones. The FIRST Accept wins and binds
   the share to that client's `X-Huginn-Client` id; every other card closes. Frames are taken only from that
   client and only while the share is accepted or live. Every client shows a sharing banner with Stop for as
   long as it is open; the person can also start a share from the session header (accepted at once, no card).
   **A client starts capturing only from its own Accept or its own "Share screen" tap**, never because the
   digest shows a share accepted for its id: any token holder can claim any `X-Huginn-Client` id.
2. **The reason is the session's words**, always shown as a labelled line of them (`<session> asks to see your
   screen. Its reason: <reason>`), never inside quote marks and never as huginn's own text, so nothing in the
   words can close a frame. At most 200 characters, cleaned like a peer's message (no controls, bidi or line
   separators; square brackets become parentheses). As defence in depth it holds no quote mark either: NFKC
   first, then every mark of the quote family (the Unicode quotation marks, Pi and Pf, the UTS #39 look-alikes
   of `"` and `'`) and every quote-shaped accent with nothing visible under it becomes `ʼ`, U+02BC, a run of
   them one. A reason with nothing visible in it is no reason.
3. **No card spam.** One open share per session (409). After a Decline or an expiry, the same session's next
   request within 60 s is refused (429). An unanswered offer expires at 120 s.
4. **A screenshot share takes one frame** and ends once the session has been given it (or 120 s after its
   Accept); the client stops capturing after its frame and never calls stop for that. **Every stop is the
   person's Stop**: from any client, with any `by` (Android's own "Stop sharing" arrives as the client's stop,
   and a client cannot tell it from its own end), and the session's own. It ends the share, and no frame the
   session was not handed yet is ever handed over, the screenshot's one frame included: until the session has
   it, the person can stop it unseen. No frame of a share that is not open is ever handed to a session.
5. **Transport: not the device conduit.** That is run by huginn core and carries JSON chat turns. Frames go up
   the client's own path: Android to appd directly (as attachments do); the desktop through the local core's
   proxy (the desktop never holds the token). A frame is a raw JPEG or PNG, at most 1.5 MiB, long edge at most
   1568 px, one at a time and at most one per 2.5 s per share; the daemon checks the magic bytes and the real
   size. The daemon has no request timeout, so an upload that sends no byte for 15 s, or is not whole 120 s
   after its body began, is cut (408) and the share takes the next frame; a slow upload that keeps sending is
   not cut early. On a 408 or a 429 the client waits, re-encodes smaller if it was slow, and tries again: only
   that frame is lost.
6. **Identity on the session side** is the reports spool's: the MCP server parks a request in
   `<state>/.shares/<session>/`, holds it open, and the daemon answers only when that process holds the file and
   runs inside a pane of the session the path names. A session only ever sees, watches or stops its own share.
   A request is answered once: the spool tick re-checks a request is unanswered right before taking it (a route
   may have answered it while the tick awaited another), and an answer never replaces one (link, not rename).
7. **Storage.** `DATA/shares/<id>/` (0700; frames and `share.json` 0600). A ring keeps the last
   `HUGINN_APPD_SHARE_REPLAY_MIN` minutes (default 10) and always the newest frame. **When a share ends, for
   any reason** (any stop, an expiry, its session gone, a daemon restart), **every frame the session was not
   handed is deleted at once**: a Stop withholds on disk too, not only from the API. Only frames the session
   saw stay (they are in its transcript anyway). The deletion stays inside the share's folder and never
   follows a link. A share's folder is deleted 24 h after it ended, and the storage cleanup has a rule for the
   folder. A daemon restart ends every open share (`endedBy: "daemon"`) with the same deletion; the 24 h clock
   runs from then.
   An ask still parked in the spool after a restart is answered `{state: "ended", endedBy: "daemon"}`, never
   offered again; the 60 s wait after a Decline or an expiry survives the restart (read from the stored shares).
8. **The tools are allowed without a prompt** (install-hooks): they only ask, and the person's Accept on the
   card is the consent.
9. **The `share_request` push ignores an alert hold, on purpose.** A card lives 120 s and a hold can last up to
   10 min: a held request would expire unseen. The digest's `shares` stay live under a hold as well.

## Client rules

Every client that captures holds to these:

- **A Stop stays in view for the whole time this device captures**, whatever the app's window does
  (hidden to a tray, minimized, covered by other apps). On the desktop that is an always-on-top bar,
  "Sharing your screen with <session>" with Stop; on Android, the persistent notification with Stop.
  Every tray, the app's own and huginn core's, also carries "Stop sharing with <session>", and its
  tooltip says that sharing is on.
- **The capturing client calls stop when the person ends the capture without pressing Stop**: Quit, an
  update's install, or a capture that cannot go on (a look or an upload that throws). That stop withholds
  like every other. After a crash, the app's next start stops every live share bound to its own id that
  it is not capturing; it never resumes one.
- **Locking the computer ends the share**, as the person's Stop. Android stops the projection itself
  (the keyguard). The desktop asks before every look whether the session is locked (Windows:
  `WTSQuerySessionInformationW`, `WTSSessionInfoEx`'s `SessionFlags`; X11: logind's `LockedHint` and
  the screen saver's `GetActive`, every 2 s at most) and stops every share it captures at the first
  sighting. Unlocking resumes nothing. A UAC prompt is not a lock (its frames are black), and a lock
  state that cannot be told never ends a share.
- **Who stops what.** The person's explicit Stop (a bar, a banner, a tray row, the notification, Android's
  own "Stop sharing") is asked again on a backoff until it lands, for any share. The stops a client
  originates (Quit, a capture that cannot go on, the start-up check) go only to shares bound to it:
  captured there, or shown bound to its id by the newest word from appd.
- **The picked screen is pinned at Accept** by its device id and its bounds. A look that cannot find that
  same screen captures nothing (a pause) and never falls back to another screen.
- **A press made while this client's Accept is on its way wins.** A Decline or a Stop pressed meanwhile
  stops the share, and the capture never starts; a digest that says the share ended keeps it from
  starting too. Otherwise the client confirms with appd that the share is open before its first capture.
  The card's buttons are disabled while its Accept is pending.
- **Frames are spaced from the end of the previous upload**, as appd's 2.5 s gap counts from the end of
  the last body. A frame goes up only when the screen changed, by a hash of every pixel (a hash of a
  thumbnail missed changes).

## Accepted limits

Known and accepted; none of them lets a frame reach a session without the person's Accept:

- **A frame handed over while its share's record could not be saved** (a full disk) can be deleted at
  the next daemon restart. The session already had it, and its transcript keeps it.
- **A stored share written before the record of handed frames existed** reads as if no frame was handed,
  so its frames are deleted. No released daemon wrote such a share.
- **An older huginn core with a tray but no screen shares** posts no request notification while the
  desktop window is hidden. The desktop installs its own core, so this lasts only until that core is
  replaced, and it fails safe: nothing is captured without the card's Accept.
- **Linux: the lock is seen up to about 2 s late** (the watch asks every 2 s at most), and a share goes on
  while the lock reads unknown: no logind to ask, no graphical session of this user in `loginctl
  list-sessions` (a headless box, a text console), or a locker that tells neither logind nor the screen
  saver. Unknown never ends a share, on a guess.
- **A stop answered 404 counts as landed** (nothing is left to stop). A person's Stop that keeps getting
  another 4xx is asked again every 15 s.
- **huginn core's request notification** can stay up to two minutes after huginn core crashes, and a
  rare error path of the tray withdraws it and posts it again, with a second sound.
- **On Android, a failure of the start-up check** that stops this phone's leftover shares is only
  logged; such a share's Stop on any client still ends it.

## Where it lives

- `server/appd/lib/shares.js`: the state machine, the frame rules, the ring, retention, the store.
- `server/appd/lib/sharehub.js`: the routes, the spool tick, the push, the store's clock.
- `server/appd/mcp/huginn-mcp.js`: `screen_share_request`, `screenshot`, `watch_start`, `watch_stop`,
  `watch_next`.
- `server/appd/lib/watch.js` `withShares`: the open shares on the watch digest.
- `mobile/core/.../data/Shares.kt`: the share models, the words every client shows (the reason cleaned
  again on the client), and `ShareCapture`, the capture loop both apps run: look about once a second,
  send only a changed frame (a 64-bit hash of every pixel), never two closer than 3 s (counted from the
  end of the previous upload), one frame for a screenshot, and nothing while the share is not confirmed
  open; a look or an upload that throws ends the capture, is logged, and stops the share.
  `HuginnClient` makes the calls (`Watch.shares` is null on a daemon without shares: no card, no "Share
  screen").
- `mobile/core/.../data/ShareStops.kt`: the stop latch both apps share. The person's explicit Stop is asked
  again on a backoff until it lands, for any share; the stops a client originates (Quit, a capture that
  cannot go on, the start-up check) go only to shares bound to it. `OneShotFrames.kt`: OkHttp never sends a
  frame twice by itself, so a frame whose upload broke off is re-encoded smaller instead.
- `mobile/ui/.../ShareCards.kt`: the consent card and the sharing banner.
- `mobile/app-desktop/.../share/`: `DesktopShares` (capture starts only from this computer's own Accept
  or "Share screen"; the digest can only stop one; while a digest leaves the share out, or the watch
  stream is down, each look first asks `GET /v1/shares`, and a share that cannot be confirmed is a pause;
  the first look of every capture waits for that confirm, and a Decline, Stop or "ended" digest during
  this computer's Accept wins: never armed, and stopped where the share is bound here; Quit, an update's
  install and the shutdown hook stop each captured share once, 2 s in all; the first digest of a run
  stops this id's live shares it does not capture), `ScreenFrames.kt` (the screen pinned at the press
  by its device id AND bounds, a look that cannot find it reads nothing; chips named by place and size;
  the change hash over every pixel, read where Robot's raster lies; the JPEG at long edge 1568 and at
  most 1.5 MiB; the Wayland refusal, XWayland included), `ShareBar.kt` (an always-on-top, never-focused
  bar with a Stop per captured share,
  at the top centre of the pinned screen, and the app's own tray rows) and `ShareStrip` (above every
  screen). Frames go up through huginn core's proxy, which passes the raw body and every `X-Huginn-*`
  header; the desktop holds no token. `ShareNotices.kt`: the app's own request notification, used only
  where huginn core's tray is not running. `SessionLock.kt` (the lock watch every capture asks: off
  the UI thread, a cannot-tell logged once), `WindowsLock.kt` (WTSINFOEXW read by offset through JNA,
  the offsets proven in WindowsLockTest) and `LinuxLock.kt` (loginctl and the screen saver, each call
  bounded, a program that is not there asked once).
- `mobile/app/.../share/`: `PhoneShares` (the cards, the banners and the capture of the share accepted on
  this phone: notifications first, then Android's own capture dialog, and only then the Accept to appd),
  `ScreenProjection` (MediaProjection through a VirtualDisplay; Android draws a FLAG_SECURE window, the app
  lock, black), `ShareCaptureService` (the foreground service of type mediaProjection and its notification
  with Stop), `ShareRequestNotice` (the `share_request` push), `ShareRuntime` (the start-up check and the
  notification gate), `PhoneShareStrip` (the card and banner above every screen) and `FrameFit` (the
  frame's size and the change hash straight from the capture's pixels).
- `core/internal/daemon/shares.go`, `core/internal/notify/shares.go` and `core/internal/tray/`: huginn
  core's tray, its tooltip and "Stop sharing with <session>" rows (up to three, through the core; the
  tray holds no token), and the request notification that only opens the app.
