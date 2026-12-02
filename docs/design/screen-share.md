# Screen shares

**Status:** the server half (appd and its MCP tools) is implemented (Train C, piece C1), and the desktop
client on Windows and X11 (C2; a Wayland desktop refuses with the reason). Still to come: Android (C3),
Wayland through xdg-desktop-portal (C4, if wanted), one window instead of the whole screen.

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

## Where it lives

- `server/appd/lib/shares.js`: the state machine, the frame rules, the ring, retention, the store.
- `server/appd/lib/sharehub.js`: the routes, the spool tick, the push, the store's clock.
- `server/appd/mcp/huginn-mcp.js`: `screen_share_request`, `screenshot`, `watch_start`, `watch_stop`,
  `watch_next`.
- `server/appd/lib/watch.js` `withShares`: the open shares on the watch digest.
- `mobile/core/.../data/Shares.kt`: the share models, the words every client shows (the reason cleaned
  again on the client), and `ShareCapture`, the capture loop both apps run: look about once a second,
  send only a changed frame (a thumbnail's hash), never two closer than 3 s (counted from the end of the
  previous upload), one frame for a screenshot, and nothing while the share is not confirmed open; a look
  or an upload that throws ends the capture, is logged, and makes one bounded stop call. `HuginnClient` makes the calls (`Watch.shares` is
  null on a daemon without shares: no card, no "Share screen").
- `mobile/ui/.../ShareCards.kt`: the consent card and the sharing banner.
- `mobile/app-desktop/.../share/`: `DesktopShares` (capture starts only from this computer's own Accept
  or "Share screen"; the digest can only stop one; while a digest leaves the share out, or the watch
  stream is down, each look first asks `GET /v1/shares`, and a share that cannot be confirmed is a pause;
  the first look of every capture waits for that confirm, and a Decline, Stop or "ended" digest during
  this computer's Accept wins: never armed, and stopped where the share is bound here; Quit, an update's
  install and the shutdown hook stop each captured share once, 2 s in all; the first digest of a run
  stops this id's live shares it does not capture), `ScreenFrames.kt` (the screen pinned at the press
  by its device id AND bounds, a look that cannot find it reads nothing; chips named by place and size;
  an area-averaged thumbnail for the change hash; the JPEG at long edge 1568 and at most 1.5 MiB; the
  Wayland refusal), `ShareBar.kt` (an always-on-top, never-focused bar with a Stop per captured share,
  at the top centre of the pinned screen, and the app's own tray rows) and `ShareStrip` (above every
  screen). Frames go up through huginn core's proxy, which passes the raw body and every `X-Huginn-*`
  header; the desktop holds no token.
