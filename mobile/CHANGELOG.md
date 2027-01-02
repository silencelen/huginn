# Huginn changelog

## 3.33.1 — 2027-01-02

### Fixed
- The app could crash in its first second, rarely, since 3.22.0 (ktor 3.6.3).
- A request that was called off just as its answer came could leave its connection open (ktor 3.6.3).

## 3.33.0 — 2027-01-01

### Fixed
- Leaving a chat right after Send no longer stops the message, and a photo or file goes with its message when you leave
  the chat or session before it is up. The words went without it.
- When a message to a session could not be sent after you had gone on, the notice says which session, and that it is
  back in its box.
- When a chat was deleted, or a session ended, before your message got there, the message is shown to you until you have
  read or copied it. It stood in a box that nobody could open, or in that of the next session with the same name.
- A message is no longer called delivered when the connection broke and the server never got it. It is in the box again.
- Messages to a session go one after the other, in the order in which you sent them, also when you rename it in between.
- A message to a chat that another device has at work waits there, and is no longer put back into the box as well.
- A new chat is no longer deleted when you leave it right after its first message.
- On a wide screen, the answer of a chat that is at work no longer shows up in the chat you open next.
- A page, photo or file chosen for the next message no longer goes with the one before, and stays when you send a
  `!command`.
- A message that waits while its session is renamed goes to it under its new name. It was not sent.
- The session you have open stays open when it gets another name, here or on another device. It could be said to have
  ended.
- When a session gets a name that an older one had, what was left in the older one's box is shown to you. It came into
  this one's box, or was gone.
- A chat message whose run failed before Claude had it stands in the chat, with the reason. It was gone.
- At a shell, no line is typed behind one that still stands at the prompt after you rename the session.
- A short notice stands above the keyboard and the message box. While you typed it was hidden behind the keyboard, also
  when it said why a message was not sent.
- Held sideways, the message box has its full height while you type. The tabs and the settings step aside until the
  keyboard is gone.
- A message that waits for the question whether to trust a folder says that a question is open, and one that waits for
  the transcript view, the agents view or an agent's own view to be closed says which is open.
- In a chat, a finished part of an answer stays on the screen. It vanished for as long as the next tool ran, and the list
  jumped. After a Stop, and when a run fails, all that was finished is kept.
- An open chat shows what is asked and answered in it on another device.
- After the phone has slept in the middle of an answer, the rest of it is there within seconds. Half of it could stand
  there for up to a minute.
- In a long chat, what you read further up stays where it is. It moved by a row with everything that came.
- A message that waits in a chat stands under the answer it waits for, as on the computer. It stood above it.

## 3.32.1 — 2026-12-31

### Security
- A notification's buttons show an answer whole or not at all, and only where all of the question can be read over them, in
  any writing and however the phone is held. One that does not fit, such as "Yes, and don't ask again for…", is behind
  "More…", which opens the session.

### Changed
- The notice of a permission question says what is wanted and the whole command, and has its answers again, with a buddy
  and without one.
- About 180 more lines are in plain words. "Spawn" is now "Start them".
- A project's page says how many of its sessions are counted so far, and calls the cost "so far" until all are.
- Overview says which figures are for the whole session, and calls a refused call refused.
- The card of a permission shows Claude Code's own warning, where there is one.

### Fixed
- Deleting a chat from the list asks first.
- A press that began before a question's warning came up answers nothing.
- The buttons of a round are no longer under the navigation bar.
- Renaming an open session keeps dashes.
- A message sent in a chat is on the screen at once. A slash command stands there once while it runs, and a first message
  with a page whose run fails does, too.
- A refused "Take back" is said at the message.
- The login in use shows the same usage as Status.

## 3.32.0 — 2026-12-30

### Added
- The Overview of a session begins with its day as a picture: when it worked, when it waited for you, how many
  helpers it had. Then how much of the plan's week it used, what it cost at API prices, and its helpers. The rest is
  behind More. Needs huginn-appd 3.33.0.
- Light or dark for this app alone, in Settings > Appearance & behaviour.
- A notification counts down how long its question waits, and a question says what became of it when it is over.
- Messages that wait, from any device, stay visible and can be taken back. A long plan can be shown whole.
- After Android closes the app it opens where you were, for up to 12 hours. A half-written round or project is still
  there.

### Changed
- Back returns to where you came from, at the same place in the conversation, and swiping back previews it.
- Names stay readable in lists, also unfolded and with large text, and tabs no longer break words.
- Permission cards show the end of a command and what is hidden, "Always allow" says what it allows, and plans are
  formatted. The answers stay in sight with large text, the keyboard open, or half a screen.
- What failed has a cross instead of another dot, and Status is red only for what is wrong.
- Settings, failures and empty pages are in plain words. Settings are also found by their former names.
- Lists that could not be loaded say so, and why, instead of "No sessions".
- The app loads far less. Overview says when it is still counting or its numbers are old.
- Tool output stays folded until you open it. Storage says which conversations are kept.
- Interrupt leads to a question that waits instead of turning it down.
- A session at rest is "at rest", not "waiting", and ages in lists keep counting.
- Tables no longer break words. Wide ones scroll.

### Fixed
- A double tap no longer answers the next question.
- A message, an answer or an upload is never sent a second time when the connection drops (#84). A message you take
  back is never lost.
- A message that comes back does not change what you are typing, and dictation keeps a new line at the end.
- A page deleted elsewhere no longer throws you out while you write.
- Undo on a scratchpad page no longer brings in another page's text.
- The line you read stays when the phone is unfolded or its letters change size, and the keyboard no longer covers
  goals and notes.
- Rows no longer jump when a state or a time changes.
- Screen readers name the controls that had no name, and hear that a command failed.

## 3.31.0 — 2026-12-28

### Added
- One notification for all who wait for you, with the buddy's face and the answers. After one comes the next. "Later"
  is a quarter of an hour.
- Touch the buddy on your home screen and it is glad. A second touch opens its garden.
- Stroke the buddy with a finger and you feel it purr, for as long as you do.
- On an unfolded phone, and on a tablet, its garden is in the free half until you open a chat or a session there. From
  then on the buddy is under your list, and now and then walks over to the message box and back.
- The buddy gets up to things of its own accord, and you come upon it at them: it swings on the oak, jumps into a heap
  of leaves, lets paper boats sail, looks at clouds, plays with its shadow, makes music with the rain, makes an angel
  in the snow, has tea with the snowman, sets up its books or reads under a tent of blankets. Over days it builds a
  cart, sews a balloon or buries a box. Come too late, and something of it is still lying there. Needs huginn-appd
  3.32.0.
- A map of the garden, on paper: press a place on it and you fly there over the land. The name of where you are stands
  at the top.
- The garden opens closer, and you can go closer still, or see all of its land.
- A birth certificate for each of the family: how rare it is, which of its parts come from whom, and what it is like.
- You walk up to a house: you come closer, its door opens, and you are inside.
- Point at a book in the library and it comes out of its shelf, large, with its title.
- "How we live": one sheet for how the buddy lives with you, in the garden and in Settings, where Buddy has a page of
  its own. What is off for now says why.
- The garden has sounds: wood for what you do, a music box for the big moments, and each place in its weather.
  Settings > Buddy > "Has sounds" turns them off.
- A line under the buddy says how it is, and why.

### Changed
- A notification that somebody waits shows what is to be approved, such as the command, and offers an answer only
  where all of it can be read.
- Soap bubbles round the buddy in place of menus and cards.
- One sky over all of the garden, with one sun or moon, and what is far off goes by more slowly than the land.
- The garden is there as you last saw it until it is painted anew.
- What is new in a house glows, in place of stars round it.
- What the buddy says is gone once you have had time to read it.
- In hide and seek no two bushes side by side are the same.

### Fixed
- Whoever came back to the garden while the buddy was at something else in the same house could be left standing
  before its door.

## 3.30.0 — 2026-12-26

### Added
- A buddy: a small creature that lives on your server, the same one in both apps. It begins as an egg, and nothing runs
  for it until you hatch it. It says something now and then, grows up over about three months, and one day lays an egg
  of its own. Needs huginn-appd 3.31.0.
- It looks over the bar of tabs, and now and then over the message box. Tap it for its meadow: pet it, dress it, give it
  treats or keep it quiet. Settings hides it, or keeps it out of conversations.
- It shows how things are going: a work helmet while the server is short of room or cannot keep up, a worried look while
  tests fail, tired eyes as your plan runs out, and a sign while a session waits for you.
- A Garden tab with its land, from the hills through the woods and the mountains to the sea. It has houses for the
  pictures, books, music and postcards that the buddy and its family make. Go in, and look at each work closely.
- It goes on trips there by itself, for a few days, and comes home with a find and a story. At home it builds a
  vegetable patch and a lookout for the stars, and an apple tree grows from the day you met.
- Play with it: throw a ball, look for it when it hides, fly its kite, roast something sweet, skip stones, look for a
  treasure.
- The garden follows the seasons, the sun and the moon outside, by your server's time zone. Or pick a town: then it has
  that town's weather as well, with an umbrella in the rain, a snowman after snow and skating when it freezes. Weather
  data by Open-Meteo.com.
- Evenings there: some days Huginn looks in, on others an old one of the family tells a story out of its diary, and
  stars fall on the nights that have many. On Sundays they play music, and after a finished project the buddy lights
  three small rockets.
- It purrs and hums, and its garden can be heard while you are in it. A muted phone stays silent, and Settings turns
  that off.
- Save or share a picture of its garden, or its book: a PDF with everything it has made and its diary.
- A home-screen widget with the buddy in its meadow, and its land as a live wallpaper. On your lock screen it is in the
  notification of a session that waits, and with its land as your lock screen's picture it comes up to the glass and
  knocks.
- Notifications when its egg can hatch, when it has made something by itself, and when it has an idea. Settings turns
  them off.
- Its words come from Claude, in very small calls on your plan. It thinks once a day, in one small call, and makes
  something small by itself at most once a week. When something comes in between, such as rain in your town, it thinks
  again what it does now, up to three times a day. Its nature has a say in what it does, and while it naps it may not
  feel like playing.
- A session that Claude Code stopped over its sign-in, as it does after an account switch, says so, and several of them
  are one notification. Needs huginn-appd 3.31.0.

### Changed
- Back to bottom also appears when a block you opened has pushed the newest message out of view.
- The names of the tabs stay on one line with large text.
- Send on the Screen tab still reaches a shell that is left there, as huginn-appd 3.31.0 refuses a message to one.

### Fixed
- A picture that loads late, or a block you open while a bar or the keyboard comes or goes, no longer moves what you
  read.
- What you type into a waiting message is no longer lost when an answer goes on, when you scroll away, when the session
  is renamed, or when saving fails, and its Save button stays in view. If it was sent or changed elsewhere meanwhile,
  the editor says so and keeps your words.
- Of several waiting messages that say the same, the one you edit is the one that is changed. Needs huginn-appd 3.31.0.
- While one waiting message is edited or deleted, the others no longer show twice or look delivered.
- The sessions widget shows the last of two changes that come close together.
- The app no longer crashes now and then as it starts.
- After "Use" on a saved login the note says what becomes of running sessions. It said that they keep the old account.

## 3.29.0 — 2026-12-08

### Changed
- A project's member rows look like session rows: the state dot, the member's name, and how long since it was last
  active, in place of the status word.

## 3.28.0 — 2026-12-08

### Added
- Project members show their display name in the project tree and dashboard, and their role when they have none.

### Fixed
- A project member that has not started yet no longer opens an empty session view.

## 3.27.1 — 2026-12-07

### Fixed
- Scrolling up through a long conversation no longer jumps far back when earlier messages load
  while you scroll or with your finger still on the screen: you stay on the message you were
  reading, and each approach to the top loads one page of earlier messages instead of two.
- An open subagent card stays open when earlier messages load into it, and what you were reading in it
  stays in place.
- After jumping far back with the ruler, or back to the latest, no extra page of messages loads by itself.

## 3.27.0 — 2026-12-06

### Changed
- Opening a session no longer shifts the conversation: the history loading bar sits in the header,
  the pills lie over the conversation, and the ruler's column is kept from the start.
- The status line is back above the input box, over the conversation's bottom edge as on the
  desktop: it says one sentence, no longer opens a sheet, and takes no room while the session is idle.
- A cold start asks for the session list at once instead of after the other first reads.
- A session's map loads in the background once its conversation is on screen.
- Answers from the daemon are read and decoded off the UI thread, in the order they arrived.

### Fixed
- A new terminal frame no longer redraws an open conversation twice.
- An ended project member's row says when it ended and no longer opens a session that is gone.
- A proposal card lists the roles it will not start because they duplicate members already running.

## 3.26.0 — 2026-12-05

### Changed
- The subsession strip at the top of a session stays one row: every agent's chip while they fit, one
  chip per run ("Run … · N running", tap it for that run's list) when they don't, and a sideways scroll
  with Main pinned when even that does not fit. Chips say the agent's own short description.

### Fixed
- The session list's green dot means the session is working; background shells and agents show as
  muted words, as on the desktop, and a session that needs you while background work runs says
  "needs you".
- The lock screen's title reads in the dark theme (it was drawn black on black).
- A background agent's permission request with a long command scrolls to its Allow and Deny
  buttons; several requests and a question stack and scroll together.
- A ruler jump cut off by switching to an agent's stream no longer moves the conversation afterwards.
- Stopping a screen share always records the stop before the capture ends, so it still reaches the
  server if Android closes the app right after; the list of unsent stops is bounded.
- Scrolling up through a conversation no longer stops at a single record larger than 64 MiB.

## 3.25.0 — 2026-12-03

3.24.0 was never released: its changes ship here.

### Added
- Screen sharing with a session, see only. When a session asks to see your screen, a card at the
  top of every screen says who asks and shows its reason as a labelled line of the session's
  words; a notification says the same, and tapping it opens the app on the card (it never accepts
  anything). Over the open app, where the card already asks, the notification neither pops up nor
  sounds: it waits quietly in the notification shade, so it is still there if you leave before
  answering, and it goes away when the request is answered, declined or ends. Accept opens Android's own screen-capture dialog (where Android offers it, you can
  pick one app instead of the whole screen); nothing is captured until you accept both. "Share
  screen" in a session's menu starts a share of your own the same way. Needs huginn-appd 3.26.0 or
  newer; with an older daemon nothing changes.
- Sharing needs notifications, because the Stop lives in one: on Android 13 and later Accept asks
  for them first. When they are refused, turned off for the app, or the screen-sharing channel is
  blocked, nothing starts and the card says so, with Open settings.
- While a share runs, a notification "Sharing your screen with <session>" with Stop stays up the
  whole time, and a banner with Stop shows in the app. Android's own "Stop sharing" and the lock
  screen end it the same way, and a Stop that does not reach huginn is sent again until it does.
- A screenshot sends one frame; a watch sends a frame only when something on screen changed (every
  pixel is compared), at most one every 3 s and at most 1568 px on the long edge. A frame whose
  upload breaks off is not sent again as it was: the next one goes smaller. With the app lock on,
  the app's own window stays black in every frame.
- A share this phone was still running when the app was killed is stopped the next time the app
  starts, even in the background, and never resumed.
- A page note takes images and files (photo library, local file, or paste image). It uploads to
  huginn at once, by the same route and limits as chat attachments, and the note gets a readable
  `[Image: name at path — view it with the Read tool.]` (or `[File: …]`) line at the cursor, not a
  rendered picture; a failure, a cancel, or leaving the page leaves the note as it was and says why.
- A side question asked with `/btw` in a session shows as a card at the bottom of the Conversation
  tab while it is open: the question, the answer as far as the terminal shows it ("The rest is on
  the Screen tab" when cut), and Dismiss, which closes it on the session. The card goes when the
  side question closes. Needs huginn-appd 3.27.0.
- Earlier messages load by themselves as you scroll up, and what you were reading stays where it
  was; a thin line shows at the top while they load; if a page fails, a quiet Retry line replaces
  the old "Load earlier messages". A picked agent's stream loads the same way, however long the
  agent ran, and keeps the rows you scrolled to while it works.
- Your messages are marked on a strip beside the conversation, loaded or not; on a long session it
  shows your latest messages and follows the conversation; touch and drag along it with a label
  following your finger and lift to jump; hold a finger at its top or bottom to go back for more.
  Dragging along it is not taken for Android's Back gesture. After
  a jump, scrolling down loads later messages by itself as scrolling up does earlier ones, and
  "Jump to latest" goes back to the newest. A jump that cannot show its message says so in a quiet
  line.

### Changed
- A waiting Claude Code update is no longer shown on the sessions list. The session's Overview tab
  has one quiet line, which says the update happens on its own only when it will, and otherwise
  points to its "Restart now" button.

### Fixed
- A message sent while a session was working showed twice in the conversation, once as "queued" and
  once with Edit and Delete; it now shows once, with its Edit and Delete.
- A queued message deleted or edited from another client, or before a restart, no longer stays in
  the conversation as queued. Needs huginn-appd 3.27.0.

## 3.23.0 — 2026-12-01

### Added
- Projects: a project's dashboard says what each member costs to run: the context each request
  carried on average, how many requests it made and its share of the project's spend, and how many
  messages it received and sent, the reports it filed and its compactions. When the project has a
  weekly budget, the dashboard shows what was spent this week against it, and says when part of the
  use has no price, could not be read, or the last figure cannot be read. Both are estimates; the
  budget is soft and never stops anything. Needs huginn-appd 3.25.0 or newer; an older daemon shows
  the dashboard as before.

### Changed
- Dependency updates: Android Gradle Plugin 9.5.3, Ktor 3.6.2, Gradle 9.9.2 and the Firebase BOM 35.2.0.

## 3.22.0 — 2026-11-29

### Added
- Settings, Updates & diagnostics, Server storage: how full the server's disk is, what the daily
  cleanup removed on its own, and what could be freed. Pick items and delete them, or delete or
  compress old transcripts of ended sessions. Scan now runs a fresh scan in the background. Review
  with Claude opens a new session with a prompt asking Claude to read the report and suggest what
  to delete; nothing is deleted without your approval. The storage notice opens this page. Needs
  huginn-appd 3.23.0 or newer.

### Fixed
- Chat: a link written in bold or italics opens; it used to take in the closing stars and fail.

## 3.21.0 — 2026-11-28

### Added
- First run: a new install walks through connecting to the server, checking Claude Code there,
  notifications, running in the background (so alerts arrive) and the microphone for voice. Only
  connecting is required; the rest can be skipped, and Settings can run setup again. Installs that
  already have a server are not asked.
- Pair by QR code: scan the code that Huginn Desktop or `huginn pair-phone` shows, or paste its link.
  The phone shows which server it is about to connect to before anything is sent, and accepts the
  code only from the server the code names. Scanning uses Google's code scanner, so Huginn needs no
  camera permission. Needs huginn-appd 3.22.0 or newer.
- Messages still queued in a session or a chat can be edited or deleted before Claude takes them.
  Needs huginn-appd 3.22.0 or newer.
- Settings, saved logins: each login shows when its weekly and 5-hour usage reset, how old the
  reading is, when its token expires and when it was last active.

### Fixed
- The context meter and card counted against the model's whole window when the session compacts
  earlier. They now count against the session's own compaction point, and the card names the model
  window beside it. Needs huginn-appd 3.22.0 or newer.

## 3.20.0 — 2026-11-11

### Added
- When a session's background agent asks for permission to run something, the session shows a
  card with the agent, everything it asked for and Allow / Deny. The whole request is shown,
  hidden characters spelled out, and Allow waits until it has been scrolled to its end. The
  sessions list marks the row
  "agent asks". An unanswered request is declined automatically after 10 minutes, and the card
  says when. Needs huginn-appd 3.20.0 or newer.

## 3.19.0 — 2026-11-09

### Added
- The model menus show models that a newer Claude Code offers but the server's installed one does
  not, greyed and not pickable, with the version they need (for example "Fable 5.3 · needs Claude
  Code 2.1.330"). Needs huginn-appd 3.19.3 or newer.

### Fixed
- A session's model menu now picks up a model the server gained after the app started. The list
  was refreshed only when a chat opened, so the menu kept the list from launch.

## 3.18.1 — 2026-11-08

### Changed
- The app no longer installs its own updates. A found release still shows on the chats list and
  under Settings > Updates; its button opens devstore, which installs it, or the release page on
  GitHub on a phone without devstore.

### Security
- `REQUEST_INSTALL_PACKAGES` is gone from the manifest, with the APK download, the sha256 check and
  the installer hand-off it served. A downloaded APK left in the app's cache by an earlier version
  is removed at start.

## 3.18.0 — 2026-11-07

### Added
- A session whose Claude Code is behind what a launch would load now (appd 3.19) carries a
  "restart to update" mark on its row ("update" in the two-pane column); one being restarted reads
  "restarting" with the breathing dot.
- The session's action menu has "Restart to pick up updates": the restart is queued at the next
  turn boundary and the toast says whether it is due now, what holds it, or that one is already
  under way. With a terminal attached it asks once before forcing past that hold.

### Fixed
- A project page draws the last dashboard it had for that project at once, with its own "as of"
  line, across navigation and across app restarts (a small per-project cache on disk); "Nothing to
  show yet." appears only for a project that has never answered. A dashboard read that fails is
  retried after a second instead of at the next five-second tick.

## 3.17.0 — 2026-11-06

### Added
- A project that has gone quiet notifies once for the whole project (the `project_idle` push), under
  Finished, with no buttons; a tap opens that project's page. Nothing is posted while that page is on
  screen, and the notice comes down when the page is opened.

### Changed
- A "needs you" the app posts itself for a project session is titled `<project name> · <role> needs
  you` (`lead` for the lead), the way the server titles the push; a tap still opens that session.

## 3.16.1 — 2026-11-04

### Added
- A chat whose Claude is waiting on a new-session approval notifies under Needs you (the
  `chat_attention` push). A tap opens that chat; there is no reply box and no button. Nothing is
  posted while that chat is on screen, and the notice comes down when the chat is opened or
  finishes.

### Fixed
- With the keyboard open, a session's or a chat's conversation is laid out above it. The question
  or new-session card is capped from the room left above the keyboard and the composer, a focused
  field in the card (Other…, Tell Claude why) comes into view with its button under it, and the
  composer is never squeezed.
- The project page moves up for the keyboard: Re-role's and Add member's fields and their buttons
  stay in view, and the last row clears the navigation bar.
- An open project page shows a roster change that arrives while it is open: its poll, Refresh and
  the `project_change` push re-read the project.
- New session: a long starting directory shows its end. The field wraps to two lines, a path picked
  from Recent lands with the cursor at its end, and Recent rows are shortened in the middle.
- A message typed as `! command` (a space after the `!`) runs as a shell command: the box takes the
  shell tint and hint and the send is flagged, instead of being refused by the server. A `!` with
  nothing after it stays a message.
- A shell command is sent with its Enter, so it runs at once instead of waiting as unsent text.
- A shell command and its output show as what they are: the command as `! command` in the shell
  tint, the output as a monospace block with errors in the error colour and "no output" when there
  was none, instead of raw `<bash-input>` and `<bash-stdout>` tags. Long output is folded to its
  first lines until opened.
- Markdown keeps underscores inside words (`mcp__server__tool`, `snake_case`) instead of turning
  them into italics, while `_emphasis_` and `__strong__` still work.
- Code inside bold or italic text (`` **`file.png`** ``) is drawn as code, without its backticks.
- The closed `/context` card shows the total (`45k / 1m tokens · 4%`) instead of repeating its
  heading; other folded cards preview their first line without Markdown marks.
- An answered question shows each answer under its question's header, one line each and cut at a
  word, instead of the result's text cut mid-word. An answer that arrives after its question was
  drawn completes the question's card, and a refused question says "Not answered".

## 3.16.0 — 2026-11-02

### Added
- New session takes a starting directory, with a dropdown of the directories recent sessions used;
  empty means the server default. A directory the server does not have is refused in the dialog with
  the reason.
- Claude can ask for a new session (its `start_session` tool): the card shows the directory, the
  prompt as written, who asked and when the request lapses, with the suggested name editable; Start
  creates it and the sessions list refreshes, Decline tells Claude why. Chats draw the card too.
- A message starting with `!` in a session runs as a Claude Code shell command: the box takes the
  attention tint with a one-line hint and the send is flagged, so the server types the `!` itself.
  The server's refusals (a multi-line command, a `!` message sent as text) are shown.
- Projects: a roster change the lead proposes for a running project shows as a card with the added,
  removed and re-roled roles, Approve and Decline; members can be added (role, task, optional model,
  effort, directory), re-roled, or asked to wrap up, and one asked reads "winding down". The
  `project_change` push opens the project.

### Security
- Approve and Decline on a roster change, on the card and on the notification, send the change's
  content token with the rev, so a proposal the lead rewrote after the card was drawn is refused and
  redrawn rather than approved.
- The new-session card wraps the prompt inside the card (no sideways scroll), spells out control and
  bidi characters, collapses a run of three or more spaces to a visible gap, and says the prompt's
  lines and characters beside Start, so no part of a Claude-written prompt can sit off-screen. The
  prompt sent is unchanged.
- The roster-change card shows, for every added role, its mode, directory, model and the whole first
  prompt, and for every re-roled role the whole new task — the same wrapped block as the new-session
  card, with hidden characters spelled out and the size as sent, nothing clipped to a line. Approve is
  disabled when the card has no text to show for a role. The `project_change` notification carries no
  buttons: approval happens on the project page, where the text is.
- The display copy of a prompt marks the word joiner and every other format character, not only the
  bidi and zero-width marks.
- The prompt blocks on the new-session and roster-change cards show "↓ more" while there is text
  below their fold, and Start / Approve stay disabled, with the reason beside them, until every block
  has been scrolled to its end. The display copy treats every space-like character (no-break, figure,
  Braille and ideographic blanks included) as a gap, folds a run of two or more blank lines into one
  line that says how many, and the counts say how many lines are blank. The text sent is unchanged.
- Start on the new-session card sends `start: true` with the question's id, the shape the server
  now requires before it creates anything; an answer without it is refused with "update the app"
  and the request stays on the card. A notification about a waiting session request has no Start or
  Decline button: it opens the session, where the card shows the whole prompt.

## 3.15.1 — 2026-11-02

### Fixed
- An available update is announced on the chats list when the app opens, with Download, Later and
  Don't remind me, instead of only in Settings > Updates. The launch check only looks; nothing is
  downloaded or installed without a tap.
- Opening a project shows its last dashboard at once while the new one is fetched, instead of
  "Nothing to show yet." until the next poll.
- The Pages editor moves up for the keyboard instead of staying under it.
- A project's "x of y working" line is counted from the member rows shown under it, and open rows'
  members refresh with every list poll, so the header and the rows agree.

## 3.15.0 — 2026-10-30

### Added
- Files Claude sends you show in the conversation: an image inline (tap for full size), any other file
  as a card with its name and size, with Download (to Downloads) and Open (in the app the phone picks
  for its type). Anything that would run when opened, such as an APK, is download-only. Needs huginn-appd
  3.16.0.

### Security
- Open is offered only for documents, text, images, audio and video; every other type a file Claude
  sends is download-only.

## 3.14.1 — 2026-10-30

### Changed
- The fast chip shows the state you asked for, faded, with "next turn" until the session takes it,
  instead of reading as if the tap did nothing.
- The Screen tab's dot no longer shows while the question card is up in the Conversation tab.

### Fixed
- A photo attached to a message now shows on every device, not only the one that sent it. A photo
  whose download was interrupted (its row scrolled away or was replaced as the message was delivered)
  left that photo stuck as "photo attached" until the app restarted, and a passing network error was
  remembered as if the file were gone.
- Every photo in a message shows, not only the first; one still loading keeps its place.
- A project member's name is no longer pushed out of its row by a long status, and a lead reads
  "lead", not "lead (lead)".
- A page in the Pages list is deleted from a trash icon rather than a "Delete" word on every row,
  which left the page names little room.
- A mouse-wheel tick at the bottom of a conversation while an answer streams no longer stops it
  following the newest text.

## 3.14.0 — 2026-10-26

### Added
- A session's Conversation tab shows a compact question card again for a request the server has
  bound: a multi-part ask stepped one question at a time, options with explanations and previews,
  a multi-select checklist, an Other… line, Yes / Always allow / No with a note for a permission,
  the plan text with Yes / No, tell Claude what to change for a plan. The one-line bar stays for
  everything else; nothing is drawn over the Screen tab.

### Fixed
- The transcript's "waiting for your answer" line no longer promises buttons that are not there.
- A question card scrolls within its own height now, so a tall question's lower options and its own
  answer buttons stay reachable instead of running off the bottom of the screen.
- A half-answered question is kept when you switch to the Screen tab or to another chat and back: a
  part-done multi-part ask, a typed Other… answer, or a No, tell Claude message is no longer cleared.

## 3.13.0 — 2026-10-24

### Added
- Tap the context meter in a session's strip for a sheet: tokens used of the window, the model,
  effort and fast mode, and Claude Code's own `/context` table as a bar and rows, with when it was
  taken and a Refresh that asks the session for a new one at its next idle moment.
- A fast-mode chip beside the model and effort chips; turning it on notes that auto mode turns off
  while fast is on. Shown disabled, with Claude Code's reason, when the session cannot use it.
- A chat's options bar offers fast mode: host default, fast or normal speed.
- Settings › Chats & sessions: "Fast mode by default for new sessions", kept on huginn.

### Changed
- One "Back to bottom" pill floats over a conversation while you are scrolled up, reading "New
  messages" once something has arrived below; it no longer takes a row of its own under the list.

### Fixed
- Loading earlier messages no longer raises "New messages" or scrolls the conversation to its end.

## 3.12.6 — 2026-10-23

### Security
- With the app lock on, the ask bar's sheet asks for the unlock whenever it comes back after the
  lock's minute, not only when it first opens. Nothing is sent from it while the app is locked, and
  what was typed is still there after the unlock.

### Fixed
- A conversation stays on its newest message when the work strip, suggestions, question bar or
  keyboard appear around it. Once you swipe up to read, nothing pulls you back down, and "New
  messages" lands at the very end.
- An answer with a very long run of path-like punctuation no longer freezes the app when its chat
  is opened or while it streams.
- Settings search no longer offers settings the page hides: Sign out with nobody signed in, the
  relay-only alert switch without a relay, Background use and the notification details while this
  phone's notifications are off, Lock now with the lock off, the account-switching thresholds while
  switching is off, and Projects and Apps against a host without them.

### Changed
- Settings pages say where each setting is kept: on huginn, shared by every app, or on this phone.

## 3.12.5 — 2026-10-21

### Fixed
- While a busy session is open on the Conversation or Overview tab, its screen is read about once a
  second instead of about four times a second, so the question bar and the live model there can
  take up to a second to update. The Screen tab still updates with every change.

## 3.12.4 — 2026-10-21

### Fixed
- A session or chat opened from a notification, or restored after the app was closed in the
  background, waits for the app's settings instead of showing "Rejected by huginn" or "No route
  yet" for its first seconds.
- Opening a session loads its history first, then its other panels.
- A chat's details and history load together.
- Two screens asking for the same list at the same time share one request.
- A phone with no token says "No token set — add it in Settings" instead of "Rejected by huginn".

## 3.12.3 — 2026-10-20

### Fixed
- Watch continuously works on Android 10 to 13 instead of stopping the app.
- A finished chat's answer appears once in its notification.
- Send empties the box at once and keeps the message until the server accepts it; a refused or
  unsent message comes back to the composer.
- A chat restored after the app was closed in the background loads and reattaches a running answer.
- With the app lock on, unlocking returns to where you were, without replaying the last
  notification.
- A share in progress survives folding or rotating.
- Notifications offer no answer buttons for a question that takes several answers.
- Coming back to a page or session notes whose save is in flight shows what you typed; a page whose
  rename was refused keeps saving.
- Backspace in live typing deletes a whole emoji.
- Dependencies: Gradle 9.8.1, core-ktx 1.19.1, Firebase BoM 35.0.2, google-services 4.5.0.

## 3.12.2 — 2026-10-19

### Added
- **The Apps page names the device that saved an address that does not answer**, and can forget
  the address. The phone sends its model name with the addresses it saves.

### Security
- **With the app lock on, a notification reply is not sent while the app is locked.** It is kept
  as the chat's draft, and chat notifications offer "Open Huginn to reply" instead of a reply box.
- The app proves the daemon on a loopback route (a USB or ssh forward) before sending the token.
- Debug builds are signed with a key kept outside the repository. A debug install from an earlier
  build has to be uninstalled before a new debug build installs.
- The sign-in page opens on a tap, and only at an http(s) address.
- A notification answer without the dialog's fingerprint is refused instead of sent without one.
- A plain HTTP answer from a daemon the app has already proved, or on a loopback address, is
  reported as an interception, not as an old daemon.
- An app's address is judged as a browser will read it, after percent-decoding and every IPv4
  spelling, so a public host cannot pass as a local name.
- A loopback address is decided by the parser that dials it, and a port must be ASCII digits.
- Server-sent event lines and frames are capped at 1 MiB, the terminal view clamps the pane width
  and colours the daemon sends, and wrapped message blocks are folded in one linear pass.
- An archived session's resume command is offered for copying only in the form the daemon builds
  it, so a pasted command can only resume the conversation.

## 3.12.1 — 2026-10-18

3.12.0 did not reach the in-app store, which refused an example address in a setup hint: its
changes ship here.

### Changed
- **Long blocks fold.** A paste, a message from another session, a subagent's report and the
  summary written after a compaction each show as a card with a label and the first line. Tap to
  open it.
- **Leaving a chat you never wrote in deletes it.** A chat with an unsent draft is kept.
- The Sessions page counts projects ("2 projects"), not the sessions inside them.

### Fixed
- Pasted text no longer shows its `<pasted_content>` tags.
- A session's time is its last message or tool call, not the last time its screen redrew.

## 3.12.0 — 2026-10-18

### Changed
- **No built-in server addresses.** A fresh install starts with none; an upgrade keeps the address
  it was using and adds nothing.
- **"Message me when a session needs me" is available whenever the server can push or has an alert
  relay**, and says which it will use. It used to need a relay script and promised one service.
- Alert copy names "your other devices" or "huginn's alert relay". Ask mode is described as it is:
  it reads files and the web and changes nothing.
- **Self-built APKs can point updates elsewhere.** `-Phuginn.updateRepo=owner/repo` sets the release
  feed, and an empty value turns update checks off. Official builds are unchanged.

## 3.11.1 — 2026-10-13

### Fixes to the new skin
- **The composer lines up.** A one-line field is the same 46 dp as the attach, mic and send
  circles beside it, with one gap between everything; more lines grow upward with the controls
  anchored on the last one.
- **Sessions rows** carry the dot top-left on the title line, with the state word beside the
  name, like the desktop; chats carry their host chip and tools bolt on the title line, so the
  trailing column is only the time and the menu.
- **One house menu** for every ⋮ on the phone: tier-3 surface, each verb inked by its tone,
  destructive verbs in red.
- Attachment and page markers read *Photo attached*, *File: name* and *Page: title* instead of
  emoji; nothing on the wire changed.

## 3.11.0 — 2026-10-13

### The new skin
- **Moss & Heather.** Every colour comes from the brand's token file (`assets/brand/BRAND.md`):
  a dark grey ground with a breath of green, cool bone ink, moss as the one accent, heather for
  code, links and the "worth a look" voice. Light mode is the same scheme deepened, with light
  system bars. The launcher and the status-bar glyph are the new raven.
- **One state language.** Seven words everywhere — working, needs you, waiting, shell, ok,
  error, info — with one colour each. *Needs you* is the lit accent (gold), never the error red:
  a question is not a failure. Red now means something failed, or a verb that destroys. Success
  is teal, info is heather, waiting is a quiet grey dot.
- **One severity ramp.** Disk, the context meter, the plan meters and the usage-limit notice all
  read normal / warning / critical the same way; a week at 81 % is a warning in gold, not a
  healthy green and not a failure.
- **Surfaces in tiers.** Code blocks and tables sit in the darkest well; rows and strips on the
  first tier; cards on the second; chips on the top. Dividers are hairlines.
- **The accent means live and you.** Section labels, tool detail, attribution and routine
  buttons left the accent; Send is the one filled button on a screen; Stop and Interrupt are
  plain; Wrap up is quiet ink; the active tab, selected rows and selected chips share one tint.
- **One row, one header, one dialog.** Lists share a row anatomy (dot, title, one meta line,
  trailing time or state), headers are Title Case with no tracking, confirm dialogs share one
  shape with destructive verbs in red, and the triangles, chevrons and arrows that stood in for
  icons are icons.
- **Notifications and widgets carry the brand**: the accent colour, channels named *Needs you*,
  *Finished*, *Watching* and *Proposals*, and widgets on the scheme with the same words and dots.
- **Type.** IBM Plex Mono leads (names, labels, the terminal); IBM Plex Sans reads (titles and
  body), bundled so the phone and the desktop show the same glyphs.

## 3.10.0 — 2026-10-12

### Security
- **The app talks to appd over TLS, pinned by a token-bound proof (needs appd 3.11).** Every route
  is now `https://` on the same address and port. Stored `http://` routes, the built-in LAN and
  Yggdrasil routes, and anything typed in are upgraded, except loopback. The daemon's self-signed
  certificate is checked with a proof bound to the pairing token (`docs/TLS.md`), and the token
  never goes out until the certificate is pinned. The pins are saved next to the token, shared
  across every route to the same daemon, and cleared when the token changes. A changed
  certificate is proved again before it is trusted. A connection that can't prove itself shows
  *"this address could not prove it is your huginn daemon; someone may be intercepting the
  connection"*, and the app never falls back to plain HTTP. A daemon older than 3.11 is named as
  such.
- **Cleartext traffic is off app-wide** except to `localhost` and `127.0.0.1`. Previously it was
  permitted everywhere, because the tailnet was assumed to be the trust boundary.

## 3.9.2 — 2026-10-05

- **A missing agent no longer switches the stream strip off.** The strip read every 404 from the
  agent-transcript route as "the host is older than appd 3.0" and disabled itself for the rest of
  the session — including the daemon's own "no such agent", which it answers when an id the list
  just returned is not in the session's agents directory. That happened whenever a `claude -p` run
  inside the session's tmux pane rewrote the session's state file between the list and the read
  (fixed on the host in CLI 1.6.2), so on a 3.10 host the picker vanished mid-session with "needs
  appd 3.0" under it. A 404 carrying "no such agent" now keeps the strip and the page already
  read; only a 404 without that sentence means the route is missing.

## 3.9.1 — 2026-10-02

- **No crash when push is not ready.** 3.9.0 closed itself seven times in a row on the first
  launches after updating: Play services answers "not available" for a minute after an app update,
  and the push-token callback read the failed answer as if it had succeeded. A token that is not
  ready now waits for the next start, which is what was always meant to happen.
- **Apps: a route you remove stops being required.** The phone now reports the routes it uses
  whenever that list changes, not once per launch, and appd 3.9.1 treats each report as the
  phone's whole list, so deleting a dead route clears it on the daemon. Only routes you added,
  the one in use, and ones that have actually worked are reported; the old Tailscale address an
  upgrade added to the book, which no longer exists, no longer makes every app add fail.
- **Apps: a route the host does not check is named.** A route like `huginn.example.net`, which the
  Apps check does not use (it checks only loopback, private LAN, tailnet and mesh addresses and
  names with no dot), is held back and said in a line at the bottom of the Apps page instead of
  vanishing silently.
- **Apps: "Also check from" splits like the host does.** A no-break space or other pasted
  whitespace separates two addresses, and the same address in two spellings counts once, so the
  8-address limit agrees with the host. Against an older host that does not keep the field, the
  app now says the addresses were not saved instead of pretending they were.
- **Apps: an advisory miss is not a failing row.** An address a device merely arrived on that
  does not answer no longer puts a "Why" beside "reachable from your devices"; the row offers
  "Details" with the host's note.

- **Overview keeps your saved goals and notes.** The goals and notes editors could open blank
  even though the session had goals saved, and typing into them then replaced the saved text with
  only what you had just typed. The editor was judging the server's copy older than its own empty
  starting point and throwing it away. It now takes the server's copy on arrival, and keeps asking
  for it until it has arrived. Shared with the desktop, where it happened on every first visit.

- **A Round two days away no longer says "tomorrow".** On a Friday morning the Sunday Rounds read
  "tomorrow", while a run that really was tomorrow read "in 22h". The countdown measures hours,
  not calendar days, so it no longer uses a calendar word: a run 24 to 48 hours out reads "in 1 day".
- **The Rounds verdict stays readable at large text sizes.** At font scale 1.3 and 2.0, "Needs you
  · 4 days ago · 7 items" was cut down to "Needs…" beside Pause, Run now and Edit. When the line
  and the buttons do not fit side by side, the verdict now gets its own line above them.
- **A Sessions card keeps its age at large text sizes.** At font scale 2.0 the "now" beside a
  session disappeared or became an 8 pixel sliver, and "ctx 48%" broke over three lines. The
  session name now shortens with an ellipsis instead, and the age and context stay on one line.
- **The Sessions tab no longer redraws constantly while a session works.** The breathing dot was
  a smooth animation that redrew the whole tab about 100 times a second for as long as anything
  was working. It now breathes in small steps, a few redraws a second, which is easier on the
  battery and looks the same at a glance.
- **Odd session names can no longer reach the wrong request.** Names went into request addresses
  as typed, so a name containing "?" could turn "release the pane size" into "end the session".
  Every name and id is now encoded as one piece of the address, and a session link from another
  app with a name huginn could never have is ignored.
- **Retrying an Ask after a timeout no longer asks twice.** When the Ask widget gave up after 25
  seconds, the chat it had just started was neither removed nor reused, so pressing Send again
  started a second chat and ran the same question twice. The retry now goes into the first chat.

- **A route that has stopped working is not reported.** One that answered before the September
  network change and has failed ever since is history, not a route your phone uses, so it no longer
  makes every app add fail.
- **The "working" dot rests when nothing is on screen.** Its breathing steps now wait for the screen
  to draw, so the app does no work for it while the phone is locked or the app is in the background.

## 3.9.0 — 2026-10-01

Small bugs from the 3.8.0 / desktop 1.8.0 pair, collected for one release.

- **Mark done works.** The button on a Round's report failed on the spot with a Ktor message
  about a body it could not prepare, and the dot came back on the next refresh. The acknowledge
  call was the one request in the client built from a plain map rather than a JSON object, so it
  left with no serializer and no content type and never reached the daemon — since the feature
  shipped in 2.77.0. It is JSON now, the request builder refuses any body it cannot type, and a
  test pins both. Shared with the desktop.
- **Hide the list on a wide screen.** Unfolded, the Chats and Sessions pages are list-plus-detail,
  and the list could not be put away. The seam between them now carries the desktop's notch: tap
  it and the detail takes the whole screen, tap it again and the list is back. Remembered across
  launches; a phone-width screen never shows the seam and never reads the setting.
- **Apps are checked where your devices actually go.** An app used to have to answer on every
  address any device had merely arrived from in the last week — a stale one kept new apps
  unaddable for days. Now (appd 3.9) what is required is loopback, the routes this phone has
  pinned — reported to huginn once per launch, nothing to set up — and whatever an app's own new
  *Also check from* field lists. Addresses devices arrived on are still probed and shown, marked
  *not required*, and never make a row red or refuse an add.
- **Only the Status page hangs from the left, and it gets more room.** On a wide screen Rounds,
  Devices, Apps and Settings had picked up Status's left-snap; they are centred again. Status stays left and
  stops at 1200 dp instead of 840. Settings is shared with the desktop.
- **A session's Overview is ready before you open it.** The Overview tab used to fetch only while
  it was on screen, and the phone threw away what it had on every visit and asked the host for the
  whole map again — an empty pane, a full walk of the transcript, and a list rebuilt from the top.
  Now the map loads when the session opens, stays current every 30 s behind the other tabs (a
  two-number answer when nothing changed), refreshes the moment you arrive on the tab and every
  5 s while you are there, and keeps its scroll position. Nothing polls while the app is in the
  background. Shared with the desktop.
- **Tighter model, effort and mode menus.** Each option was a 48 dp row, so a short list ran long. Rows are
  40 dp now: still an easy thumb target, a third less scrolling past white space.

## 3.8.0 — 2026-09-20

The first project run from the phone and the desktop together, and what the sessions list and
the transcript got wrong about it.

- **Project sessions are not on the Sessions page.** A lead or a member lives on its project's
  dashboard and nowhere else; the list shows the sessions outside every project and one line
  under them — *"3 sessions are in projects"* — that opens Projects. The 3.5 headings put a copy
  of each member in the main list, where a project's lead read as a second, unrelated session
  that had failed to do something. Rows carry the daemon's own join (appd 3.7.0), and the names
  off the project tree cover a daemon older than that.
- **A lead's proposal is a card in the transcript, not a paragraph of JSON.** The fence that
  opens it carries the project's tag after the language word, and the markdown reader only knew
  one-word fences, so the whole block was drawn as prose. It reads as a card now — the summary,
  the roles, where to approve it — with the block itself a tap away. A closing fence is a bare
  fence, as CommonMark says, so a fence line with a language inside a block is content rather
  than the end of it. Shared with the desktop.
- **A new project gets its own folder.** Leave the Directory field empty and the daemon makes
  `<projects dir>/<name>` for it (appd 3.7.0); the field says the path it will use as you type the
  name, instead of the host's working directory — which is where the first project landed.

## 3.7.1 — 2026-09-20

The phone's round-three review: the small things, and the two that were quietly wrong.

- **Chip rows say that they scroll.** The model chips, the suggestions above the composer and the
  Screen tab's key pad all ran off the right edge with a chip or a key sliced in half — they have
  always dragged sideways, but a control cut by the screen edge reads as a rendering fault rather
  than as "there is more this way". Each row now fades at whichever edge has something past it, and
  nothing fades on a row whose contents fit.
- **A freshly added app stops contradicting itself.** The row read *"not checked yet · reachable
  from your devices"* — two opposite tenses about two different questions. It now leads with what
  was actually proven and says the liveness check is still to come. An app that is simply up is
  drawn in a calm mark instead of the amber one, which is kept for the row that needs somebody: up
  on the host, but not reachable from where you are.
- **The wrap-up phrase is attributed to huginn.** *"Finish outstanding items, commit your work…"* is
  typed into the pane by the host, and both clients drew it as a message you had written — which on
  an archived conversation was the only account of how that session ended. It is a system row now.
- **A new project stops saying "no members yet" over a list with its lead in it.** It says it is
  just the lead so far, and the cluster's pace and a member's token count are written the way every
  other number in the app is ("1.8k/min", "59.0k tokens") rather than as raw digits.
- **A turn whose answer is a table is labelled as one.** The Overview map labelled it with the raw
  markdown header — `| Host | Role |` — instead of saying what it was.
- **The Pace card measures before it projects.** A fifty-four-second session was enough to produce
  "about 186.5M tokens more"; it now says it is measuring until there are a few minutes behind the
  number.
- **Routes explain themselves.** A red dot carries the reason beside it ("did not answer 2m ago"), a
  long route name wraps instead of being cut mid-word, and **Find live route** reports what it found
  on the list you pressed it from — it used to answer with a message raised behind the Settings
  screen, so the button looked inert.
- **One Cancel on the add-route form.** It had two, 190 px apart.
- **The New session dialog opens with the cursor in the field** and quotes the host's actual naming
  rule — it forbade the dash that every session on this fleet is named with, and said nothing about
  the dot that really is refused. A name the host would reject is now refused in the dialog.
- **The Status tab lines up with the other three.** Its label sat five pixels low because the
  headroom meter added height under the icon, and its glyph was the solid one among three outlines,
  which read as permanently selected.
- **A cold start comes back to the session you had open.** Backgrounding and resuming always did;
  a force-stop, a low-memory kill or a reboot put you back on the list. It only reopens a session
  that is still running, and only if you have not already gone somewhere.
- **The Devices status dot is in the same place on every card** — it used to sit on the title for a
  machine with one line and float between the lines for a machine with several.
- **Nothing on a list sits under its button.** The last remaining cases: a host whose sessions have
  all been archived, where the archive rows were the only thing on screen and were underneath "New
  session".
- **"Copy resume" fits the row it is in.** The archived session's third action read "Copy resume
  co…" — a button label cut off rather than a value — and it copies exactly what it always did, the
  session's own `claude --resume` command.

## 3.7.0 — 2026-09-19

The phone's half of the round-two review.

- **What you type into the live view is what arrives.** A burst delivered faster than a finger —
  gesture typing, a clipboard paste, a dictation commit — was repeated several times over, so five
  characters could reach the pane as fifteen. While the keyboard is up the prompt line and cursor
  now stay on screen instead of sitting behind the key row, and coming back to a session that is
  still in live mode re-claims the terminal window it is typing into rather than only saying it has.
- **A new session opens on its conversation**, where the composer is, instead of on whichever tab
  was last used — which on a session that has done nothing was an empty stats page with nowhere to
  type.
- **Nothing sits under the system navigation bar any more.** Overview, Status, Apps, an archived
  conversation, Host & sign-in and Devices all ended with their last row underneath it. Held
  sideways, the conversation no longer runs under the navigation strip on the right edge, the
  navigation rail scrolls so **Devices** can actually be reached, and "New session" is a button at
  the corner of its own list rather than a pill floating over the middle of the screen.
- **The add-route form clears the keyboard.** Address and Add were behind it and the page would not
  scroll, so taps aimed at Address landed back in Name and put the URL on the end of the name.
- **A project can be ended from the phone** — leave its sessions running, wind them down, or end
  them now. Until now a project started here stranded its sessions in the Sessions list.
- **"Wrap up" lines up with the other verbs** in a session's menu, and the refusal you get when an
  app is not reachable from your devices carries **Copy fix** beside the dialog's own buttons, so
  the lines can be copied without discovering a scroll.
- **huginn now proves an address is huginn before trusting it with your token.** The app asks the
  address a question only the real daemon can answer and moves there only if it answers correctly;
  an address that merely *looks* right is shown as "answers, cannot prove it is huginn" and is
  never adopted on its own. A host running a daemon older than 3.6 reads the same way, and you can
  still connect to it deliberately.
- **The session list stops moving under your finger.** While a row's menu or a confirm dialog is
  open the order is frozen, so "Kill session" on one row can no longer raise "Wrap up" on another;
  when the list does re-sort the rows move rather than teleport, and every confirm dialog now puts
  the session's **name** in the largest text on screen.
- **The New chat picker scrolls**, so every machine and every local model can actually be chosen —
  three of them, including the largest model in the fleet, were off the bottom edge. Reachable
  machines come first, a machine that is not answering greys out its models too, and an embedding
  model is no longer offered as something to have a conversation with.
- **The selection bar's ✕ really cancels.** It used to leave the highlight, the drag handles and
  Android's own Copy popup on screen. Its verbs now act on the words you highlighted rather than on
  the whole message, and copying or quoting a **table** keeps its rows and columns instead of
  running every cell together.
- **A message that went in on top of text somebody was still typing says so**, quoting what it
  landed in — until now the "Queued" line simply disappeared and the two messages arrived merged.
- **A wrap-up that turned into a question says so** instead of looking exactly like one that
  finished: the session is still running and waiting for an answer.
- **Removing an app or a route asks first**, naming it, the way Kill and Archive already did.
- **A proposal's brief can be opened in full** before you approve it, rather than being cut at six
  lines with Spawn directly underneath.
- **An archived conversation gets the live one's margins** — text no longer runs off both edges —
  and says "Archived · read-only" at the top.
- **A message relayed through a project reads as a relay**, naming the project and the member it
  came from, instead of appearing as something you typed yourself.
- **A project row has its own menu**, so a cluster can be ended without going into it first.
- **The keep-awake setting is described one way.** It said "Nothing is spent" on one page and
  "Spends a fraction of a cent" on another, about the same switch.
- **The dim suggestion Claude Code offers back from history** is no longer drawn on a session's row
  as though it were a message waiting to send.

## 3.6.1 — 2026-09-19

- **A route that answers is offered by name** instead of passed over in silence, and the app
  remembers which addresses were working when it was last open.
- **Sending the same message twice says it is already on its way**, instead of leaving the composer
  looking as though it had swallowed it.
- **Archived conversations can be read without reviving them** (View on the archived row).
- **Projects:** a session you already had open can be brought into a project, a member can be dropped
  without stopping it, deleting a project says which of its sessions are still running, and renaming
  a session that belongs to a project explains why it cannot be.
- An app whose icon changed shows the new one without a restart; a question that arrives by push can
  no longer have its answer buttons replaced a second later by a blank "waiting for your answer".

## 3.6.0 — 2026-09-18

Apps, and the notes from the review walk.

- **Consoles are now Apps** — the things huginn makes and hosts itself. Every app shows its own
  icon and whether **your devices** can reach it, not only whether the host can; tapping a row
  opens the app in your browser. An app that answers on the host but not where you are says
  "needs retrofit" and opens to show which address failed, why, and the exact lines that fix it,
  with a Copy button — huginn never runs them. Adding an app checks it is reachable from your
  devices first; if it is not, the form stays open with what you typed and the fix underneath.
  A saved place from the old name still opens the right page; Settings gains an Apps row.
- **The text-selection bar has an X** to cancel the selection, always visible at its right edge.
- **The session menu reads "Wrap up" and "Kill session"**, both in the destructive red with the
  gentler one lighter.
- **Opening Chats from another tab jumps to the latest conversation**, while coming back out of a
  chat keeps your place — the place was being lost on every drill-in before.
- **Devices:** a machine set to keep acting while its screen is locked says so in the fleet list.
- **A send held because you have unsent text in the live view says so** (appd 3.5.0), and the same
  message pressed twice no longer goes twice.

## 3.5.2 — 2026-09-18

- The route form's placeholder is `huginn.example.net` instead of an `example.ts.net` name: the
  a self-hosted app store's string scan reads any `.ts.net` host in the APK as a private endpoint and held 3.5.1
  back at last-known-good. Same RFC 2606 example domain, nothing else changes.

## 3.5.1 — 2026-09-18

A read-only walk of 3.5.0 on a phone, and what it found.

- **A table in an answer draws as a table**, scrolling sideways on its own instead of spilling raw
  pipes down the conversation.
- **A long press raises the app's own verbs and nothing else.** Android's Copy / Select all popup no
  longer sits on top of them — the gate that was meant to hold it back since 3.1.1 was provided
  inside the selection container, which reads its toolbar before its content, so it never applied.
- **An old chat whose messages the host has swept says so**, instead of opening as if it had never
  run. An archived session's summary reads as a sentence instead of showing its markdown markers.
- **A long suggested reply trims** and the next suggestion shows beside it; the extra-usage card says
  "turned on" instead of trailing a stray "on"; a round that needs you says so in the colour of its
  mark; a system line for a finished task appears once (appd 3.4.1).
- **The Screen tab no longer reshapes the pane just by being open.** The phone claims the tmux
  window only while live typing is on, releases it the moment you leave, and no longer sends a
  release for sessions it never leased.
- **The route form suggests a placeholder** instead of pre-filling an address; the full-size image
  viewer can no longer crash a selection.
- **Consoles and Projects scroll**, so the rebind steps and Copy at the bottom of the approval card
  can be reached, and "Add console" / "New project" no longer sit under the navigation bar.
- **A pinned route shows its whole address** and says when it last worked, kept current by ordinary
  use rather than only by "Find live route". Searching Settings for "quiet hours" or the keep-awake
  model no longer offers rows the Usage page hides while keep-awake is off; the sign-in steps keep
  their "(now: step 1)" marker; the Notifications page says what arrived here and where huginn's
  lifetime count comes from instead of stacking two totals; the model and ladder pickers use the
  app's own muted surface instead of a stray violet.

## 3.5.0 — 2026-09-18

Wave 3: Projects and Consoles, and the phone half of a 99-finding edge-case hunt.

- **Projects live inside Sessions.** Member sessions group under their project's heading; the
  project tree and each project's dashboard open from there or from a Settings row; a lead's
  proposal arrives as a card with Spawn · Edit · Discard, and a proposal notification carries
  Spawn and Discard only. A message from another session now says who sent it instead of reading
  as your own. Shown only on a host that has Projects (appd 3.4.0).
- **Consoles.** The host's internal pages on Status with their reachability *from the host*, and a
  full list with the exact rebind commands to copy. Huginn never runs them.
- **Routes.** An address only counts as huginn once it proves it is huginn, so the token is never
  offered to a stranger that happens to answer HTTP; a plain-http route you did not add by hand is
  offered, not adopted. Editing a route's name and address in one Save keeps both; an address
  huginn refuses now says so on the form instead of closing it; turning "Switch automatically" on
  looks for a live route instead of answering that the route is pinned.
- **Settings.** Percentage boxes accept any value in their range again (typing 92 no longer lands
  on 50 or 100); the monthly Round's dates field no longer eats separators while you edit it.
- **Robustness.** A damaged settings file no longer makes the app impossible to open — it is set
  aside and the app starts locked; the app lock can no longer be skipped by setting the clock back;
  a blank reply from the notification shade puts the notification back instead of leaving it stuck;
  a failed question from the home-screen ask bar no longer leaves an empty chat behind; the
  continuous watcher revives itself if its loop ends; the widget says when what it shows was true
  and works on Android 10 and 11 again; two observations arriving at once can no longer replace a
  question and its buttons with "Waiting for your answer".
- **Transcripts.** A slow "load earlier" can no longer drop one session's history into another's;
  hopping straight from one chat to another no longer leaves the new one spinning; a screen copy
  drops terminal colour codes and keeps its links; typed newlines survive as newlines.
- **Words.** Connection failures are said in plain words without printing huginn's address, IPv6
  included; session names follow one rule everywhere (dots refused, dashes allowed), and a session
  huginn cannot address no longer claims to have ended; 999,950 rounds to "1.0M", not "1000.0K".

## 3.4.0 — 2026-09-18

The rest of the Wave 2 surface: links, pictures, times, and more than one attachment.

- **Links in an answer are clickable** and open in your browser. The URL no longer appears in
  brackets after the label, in the transcript or in the chats list. `http(s)` only: a `file:`,
  `javascript:` or `huginn://` link is shown as plain text and does nothing. Long-press a link to see
  where it goes.
- **Pictures render.** A `![…](…)` image on its own line draws as a picture, and an image file path
  an answer mentions (`/tmp/…/plot.png`, `~/shots/a.jpg`) draws as a thumbnail served by the host
  (appd 3.3.0). Tap for full size. Paths inside code blocks are left alone; a path the host will not
  serve shows a small placeholder with the path, never a broken image.
- **Messages carry their time.** Long-press any message and the action bar's first line says when it
  was written — "Yesterday 21:40", "Tue 14:05", "3 Sep 2025 14:05". No new gesture and no setting:
  your phone's zone and its 12- or 24-hour clock are followed. Every "3m ago" on every screen now
  comes from one shared vocabulary, so the phone, the desktop and your notifications cannot disagree
  about the same moment; a message the host sent no time for shows nothing instead of 1970.
- **Attach more than one thing.** The photo picker, the file picker and a share all take up to ten;
  each gets its own chip with name, size and remove. **Paste a screenshot** from the attach menu,
  through the same transcode as the camera. A message with five attachments and one refusal sends
  the four that landed and says which one did not, and a failed attachment no longer rides the next
  message.

## 3.3.0 — 2026-09-17

- **Archived sessions.** A section at the bottom of Sessions lists what was put away, when and
  where it ran, with Revive and Copy resume command on each row. A row whose transcript is gone
  says so before you press anything; one already running offers to open it instead. "Archive…"
  joins the session menu between Wind down and End. Hidden on a host without the feature.
- **The Status page says whether a 5-hour window is running and when it resets**, and, when the
  host's keep-awake is on, how many times huginn has kept one open today. Three new rows under
  Usage & headroom switch it on, choose its model, and set quiet hours. Off until you turn it on.
- **The "Queued" line under the composer says the right thing from the first frame.** It was
  seeded from the send's answer, which carried a number and no reason, so for about two seconds
  every held message read "will send when Claude finishes its turn" — including a session so new
  that Claude has not started — and then quietly corrected itself. The daemon (3.2.0) now says why
  on the send itself and the app carries it through; an older host renders the line it always did.

## 3.2.0 — 2026-09-16

Connectivity becomes a list you keep, and the pages stop floating.

- **Pinned routes replace the Tailscale and Yggdrasil chips and the Base URL field.** Pin as many
  addresses as you need, name them whatever you call them, put them in the order you want tried,
  and huginn uses the first one that answers. Your existing address becomes your first pin under
  a name you can change; a fresh install starts with no routes and the first address you save
  becomes pin #1. Every pin is checked against one rule before it is kept — https anywhere, plain
  http only to a private, loopback, tailnet or mesh address — because the bearer follows the
  address, and the phone had no such check before.
- **A send into a session that is still starting says so.** The queued line reads "waiting for
  Claude to start" instead of describing a turn that has not begun (appd 3.0.7 holds the send
  until the composer draws, then delivers it).
- **Capped pages snap left.** Status, Rounds, Round editing, Devices and every Settings page keep
  their reading width on a wide screen, but the column now sits at the leading edge instead of
  floating in the middle of the pane.
- **Devices says whether a serving machine stays on.** A local-model box reads "always on" or
  "only while someone is logged in" once its runner is on CLI 1.1.0.

## 3.1.1 — 2026-09-15

A walk over 3.1.0 on a foldable phone's cover screen, and what it found.

- **The stream picker's chips say which agent, not what it was told.** They were labelled with the
  agent's PROMPT, and a fan-out hands every sibling the same opening paragraph — so nine finished
  agents were nine chips all reading "You are a READ-ONLY reconnaiss…". A chip now takes the
  agent's own summary of what it did, or its task when that is not a prompt, and falls back to its
  type and short id; two chips that would say the same thing get told apart by id. Unfolding the
  '…' pill also draws a proper panel now — opaque, its own scroll, two chips to a row — instead of
  loose text over the conversation, and the finished ones are dimmed without being hard to read.
- **The headroom pill is gone from the top bar.** The Status page and the line under the Status
  icon already say it; the title gets its width back.
- **One toolbar when you long-press a message.** Android's own Copy / Select all was floating over
  the app's five verbs, having selected a single word. It stays down while the app's bar is up —
  which carries Copy anyway — and the verbs still act on the whole message. Dragging to select a
  phrase is unchanged.
- **Chat snippets read as sentences.** A one-line preview is drawn in one style, so the `**` around
  a bold opening line was just two characters of noise at the front of it. The markers come off.
- **Every threshold's slider can reach the values it is allowed to hold.** "Move back up below" and
  "Treat a window as cleared below" are the low end of the scale and were stuck on a 50–100 track,
  so a typed 20 was snapped back to 50 by the next touch of the slider beside it. Each field's
  slider and number box now share one range. The resume phrase is a multi-line field, the ladder
  and model pickers look like pickers, and the sliders use the app's own colours.
- **The push counts come from the same clock.** "1274 of 916 pushes arrived" was the phone's tally
  since install against a host tally that restarts when the push token rotates. With appd 3.0.5 the
  two carry a shared epoch and the phone re-bases itself when the host's restarts; against an older
  host it simply never claims more arrived than were sent.
- **Notifications says what went wrong in plain words** and no longer prints huginn's address on
  screen, and the background-check line gives the schedule and the last run together: "runs every
  10 minutes when Android lets it; last ran 7h ago — Android has been deferring it."
- Smaller: the Chats tab is titled Chats, a session's subtitle stays on one line, the last control
  chip is not flush against the edge, the New round button no longer covers the newest round, and
  quick actions are introduced once in words that fit both a phone and a desktop.

## 3.1.0 — 2026-09-15

- **Settings is a place you can find things in.** Nine categories, a search field at the top that
  finds a setting by what it does, and one screen per category instead of one long scroll.
  Everything that was there is still there, once — account switching was rendered three times, and
  quick actions can now be edited here too. Updates & diagnostics gained Copy diagnostics: the
  delivery facts, route and versions as text you can paste (never the token).

## 3.0.2 — 2026-09-15

- **How much of your session is left, under the Status icon.** A 2px line under the Status tab
  shows the current 5-hour window for the account you are signed in to, tinted the same way the
  headroom pill is. It is a different number from the pill — the pill reports the fullest limit
  anywhere, usually the Fable week — and it draws nothing at all when the host has no reading yet.
- **A question is now one line, not a card.** When Claude asks something, a session's Conversation
  and Overview show "Claude is asking a question · Answer on Screen →" and the Screen tab carries a
  dot; tap either to go and answer it there, where every kind of question works. The cards took a
  third of the screen for five options and could only answer some of them. The lock-screen
  notification buttons are unchanged.
- **Long-press a message** for Explain · Execute · Quote · Ask in new chat · Copy. Each one puts
  text in the composer for you to edit; none of them sends. "Ask in new chat" makes the chat and
  stages it there. The wording is the host's (Settings → Quick actions), so this phone and the
  desktop now say the same thing. You can still drag to select a phrase the usual way.
- **A message sent into a busy session no longer looks lost.** With appd 3.0.3 it goes straight
  to the pane, where Claude Code's own queue shows it and takes it up after the turn; the one thing
  that still holds it is a dialog on screen, and then the composer says so — "Queued · waiting for
  the dialog" with the count — until it lands. The sessions list marks a session that has one
  waiting, and a delivery problem is shown in the host's own words.

## 3.0.1 — 2026-09-15

- **The stream picker shows live agents; finished ones fold away.** It listed every subagent a
  session had ever used; it now offers the ones still running — the same set Claude Code's own
  agent footer shows — with the finished ones behind a '…' pill you can expand to read back
  through, and keeps the one you are reading in view.

## 3.0.0 — 2026-09-15

Huginn 3.

- **The usage bars say whose usage they are.** The Status tab captions the plan section with the
  signed-in email and plan.
- **A headroom pill in the top bar** — the fullest limit and when it resets — and a Headroom
  section in Settings: the thresholds for the heads-up and the model step-down, the ladder order,
  the default model, auto-resume and its phrase, and account auto-switch (which moved here).
- **Sessions survive limits.** A session that hits a usage limit shows it as a notice, not as an
  answer; when the limit resets huginn resumes it (default on, a toggle on the session's control
  bar), and tells you which sessions resumed. On Fable, a session gets a handoff heads-up at 85 %
  and is moved to Opus at 92 % with an Undo button on the notification.
- **Watch any agent.** Above a session's conversation, pick Main or any subagent or workflow
  member and read its own stream.
- Saved accounts show whether their login is fresh, expiring, expired or gone, and a switch to a
  dead one says why instead of "could not switch".

## 2.88.0 — 2026-08-31

Fixes from the 2026-08-30 program-wide audit.

- **Voice mode speaks the current turn's answer**, not the previous one — usable again
  in a conversation with history.
- **Pinch-zoom uses the live font scale** instead of the size captured when the view was
  first composed.
- **The shared prompt card now renders on the phone**: fused/multi-part prompts and the
  choice-reconciliation fix reach Android, an unreadable dialog surfaces as a read-only
  steer card, and a multi-question dialog can no longer over-answer the next question
  with one tap.
- **Plan approvals are visible** on the phone (an ExitPlanMode approval card).
- **"Load earlier" history is no longer undone** by the next tail poll.
- The overview map no longer crashes on a duplicate node id, and a lock-screen reply
  keeps its authentication gate when the notification is rebuilt.

## 2.87.0 — 2026-08-27

The question card stops following you to the Screen tab.

### Fixed
- **A question's buttons no longer draw over the Screen tab.** That tab is
  where you go to answer what the buttons cannot handle — a multi-part
  question's card says so itself — and the card then drew itself on top of
  the very pane it had just sent you to. The conversation keeps its card
  exactly as before; the rule (a question shows its card on every face
  except the live terminal) now lives in one shared place for both the
  phone and the desktop, so the two clients cannot drift apart on it.

## 2.86.0 — 2026-08-27

Attaching a page is a thing you ask for, not a thing on the screen.

### Changed
- **The attach button asks what kind.** Tap the clip and choose — Take photo,
  Photo library, Local file, or **Notes page**, which opens the same page list
  the chip used to. Everything the button already did is still one tap and a
  choice away; the page is simply in the same place as the rest of it.
- **The standing "Attach a page" chip is gone** from every composer, chats and
  sessions alike. It was a row of chrome above every message box, permanently
  offering something used occasionally.
- **A page you HAVE attached still says so**, in the same compact mark by the
  composer — its name, and the ✕ to send without it. Tapping it still switches
  pages. A whole page riding out with a message is not something to send
  silently, so that half stays exactly where it was.
- Against an older daemon with no pages, the menu is the three it has always
  been — nothing offers a route that can only fail.
- **The Overview now says what the session would have cost.** An "api cost"
  stat, priced at Anthropic's published API list rates **per model** — a run
  that used opus for the work and haiku for a subagent has no single blended
  rate — with cache writes billed at the TTL the record actually carries, and
  the fan-out's share named beside it: "~$457.00 · ~$112.02 of it in agents".
  Under it, in the same quiet line as the cache split, is what the figure IS:
  what this session's tokens would bill at API list rates, covered by the
  subscription and not a bill. That caption is the reason the number is
  allowed on the screen at all — the version that shipped this tab withheld
  dollars entirely, because the client would have had to invent them, and the
  daemon prices them now. Tokens on a model it has never seen are counted and
  said out loud rather than rounded into a total that would look complete, and
  a session nothing could price shows no figure rather than a zero.

## 2.85.0 — 2026-08-27

A round of requested features: pages you keep, a place to
rest in a long run, honest budgets, and clean exits.

### Added
- **Pages** (scratchpads): notes that live on the host — Main plus your own.
  Open them from the top bar on Chats, Sessions and inside any conversation;
  attach ONE page to a message from the composer chip (the daemon quotes it
  server-side, and nothing attaches unless you ask); "Send to…" stages a page's
  text into any chat or session draft — appended to what's already typed, never
  auto-sent. Autosave holds your text through conflicts, page switches and
  failures; a page edited on two devices says so instead of losing one side.
- **Overview**, a third tab on a session — a place to rest in a long
  unattended run. Exact token stats with the cache split, the pace and what it
  adds by each plan-window reset (tokens and percentages only — no invented
  dollars), goals and notes that autosave to the host and follow the session,
  and the map: the whole run drawn as blocks — you, the work, the answers —
  with agent branches that leave the spine and come back where they merged.
- **Polish** under a Round's prompt and goal: one caged model call drafts a
  tighter version against how a round actually runs — the single unattended
  turn, the mode's tools, the "done when" sentence the goal completes. You
  read it, then Use or Discard. Nothing is ever applied by itself.
- **Extra usage on Status**: the budget, the amount used and the state
  ("paused until the monthly reset", "limit reached") — shown for any account
  that ever enabled credits. A paused month used to hide real spend entirely.

### Changed
- The Status plan and usage sections are one shared implementation with the
  desktop, and the reset countdowns tick while you watch.
- Settings decluttered: the three "send a test" buttons are gone, the
  background-delivery counters fold away until asked for, and the connection
  test lives inside "Save and connect", which already ran it.

### Fixed
- A refused send hands back BOTH the text and the attached page — chat and
  session alike. The composer being emptied on press is a promise, not a risk.
- The auth token is excluded from device-to-device transfer; cloud backup was
  already off, and now a phone migration cannot carry the credential either.

## 2.84.0 — 2026-08-26

The conduits: the local tier and Claude, connected in exactly one direction
each.

### Added
- **Escalate to Claude** on a local chat: the conversation lands as a DRAFT
  in a new Claude chat, for you to read, edit and send. Nothing is auto-sent,
  and the local chat is untouched. A local model never calls Claude itself.

## 2.83.0 — 2026-08-26

The journey wave: how the local tier is discovered, entered and lived with.

### Added
- **Local AI in the new-chat dialog**: serving machines' models are listed
  below the hosts — one tap makes the chat (Ask is forced by design, so there
  is no second question to answer).
- **"waking the local model…"** between send and first token on a local chat.
  A cold model takes up to ~30s to load, and the thinking shimmer over that
  silence read as a hang.

## 2.82.0 — 2026-08-25

The audit wave: a six-surface review of the local-AI features in real use,
every finding adversarially verified against the code before it was fixed.

### Fixed
- The Settings "Devices" line counts machines that can RUN WORK, with serving
  machines on their own line — and no longer counts one box twice.
- **The model menu tracks reality**: the catalog refreshes when a chat opens
  (it was fetched once per app launch, freezing every machine in whatever
  state the app started with), shrinks to what the daemon will accept on a
  STARTED chat, and gains "Host default" rows so a picked model or effort can
  be cleared again.
- **Ask/Act is a real control on claude chats**, as the desktop always had —
  the chip claimed "fixed at creation" while the daemon accepted the change.
  Local chats stay honestly Ask-only.
- **A refused send costs nothing typed**: the message returns to the composer
  (it was destroyed with only a snackbar left), and notification replies
  report the daemon's actual reason instead of "huginn is unreachable".
- The new-chat dialog no longer offers a serving machine as a place to run
  claude work; Forget forgets the whole machine, not silently half of it, and
  says which services would re-enrol.

## 2.81.0 — 2026-08-25

### Changed
- **One machine, one card.** A PC that both runs work and serves local AI
  used to appear twice in Devices ("DESKTOP" and "desktop-llm"). It is
  now one card, named the way you know the box, with each capability on its
  own line — what it will do as a device, and what it serves as local AI.
  Ask/Act belong to the work capability; Forget takes away everything the
  box holds. Chat model menus title local rows by the machine's own name
  too ("Qwen3 8B — DESKTOP").

## 2.80.0 — 2026-08-25

### Added
- **Local models in the chat model menu.** A machine serving local AI (the
  huginn local tier) now shows its models as rows named after the machine —
  picking one is picking the machine. Local chats are Ask-only and say so; the
  effort control is absent for them (a local model has no effort knob).
  Session model menus never offer local rows: a session control types into a
  live Claude pane, where a local model could never work.
- **The Devices screen explains a serving machine**: what it serves, whether it
  is reachable, and how to chat with it — with no Ask-or-Act-here buttons,
  which could never work there.

## 2.79.0 — 2026-08-25

### Fixed
- **A Round's model and effort can now be changed after creation.** The
  client API omitted both fields from round updates, so a Round born with a
  model could never be moved off it — the daemon accepted them all along. An
  empty value clears back to the host default.

## 2.78.0 — 2026-08-25

### Changed
- A device that has not asked for work since huginn restarted now reads
  **"free? not asked for work since huginn restarted"** rather than "idle".
  Reachable and free are different questions, and the row was answering the
  second with the first — which is how work got handed to a machine that was
  still finishing an earlier job.

### Fixed
- The wire-contract test — the only automated check that the app and the daemon
  still agree on the payload shape — had no Round and no Device fixture. Its
  fixtures were captured before either feature existed, so the two most likely
  to have a field renamed were the two it did not cover. Both are captured now,
  including the report's item count and its read state.

## 2.77.0 — 2026-08-25

### Added
- **"Mark done" on a round that has reported something.** The status mark goes
  quiet and the line reads "read"; the report stays exactly as it was and is still
  fully readable. Undo puts it back.

  A report saying "Needs you" is true when written and stays true forever, so the
  red mark outlived the work it was about — the only thing that would clear it was
  the next run, which for still-open findings said the same thing again.

  The control sits beside the dot it turns off rather than down among Pause and
  Run now: those act on the schedule, this acts on the report. It appears only
  when there is something to answer, so it is not a fourth permanent control.

  Marking is remembered against that RUN, so the next report arrives unanswered.

## 2.76.0 — 2026-08-25

### Fixed
- **A round that found more than the daemon keeps now says both numbers** —
  "500 items, showing 20" — instead of rendering the kept count as if it were the
  whole story. The two used to contradict each other on one screen, with the
  headline saying 500 and the line directly beneath it saying 20.

## 2.75.0 — 2026-08-25

### Fixed
- **The two channels announcing a round no longer disagree.** Push led with "did not finish — "
  while the Telegram fallback indexed the *reported* status, so an `ok` report with `goalMet:false`
  — the one case this design calls out as most worth surfacing — arrived as a **green tick and a
  clean sentence**, on the channel used precisely when the app is not there to show the warning
  row. The display status and text are now one pure function, `reportDisplay`, so there is nowhere
  for a second opinion to live.
- **A round pinned to a machine that is gone can be edited again.** Both clients send `host` on
  every save, so an unenrolled device made EVERY edit fail — including changing only the title —
  with an error naming something the person did not touch, and their typing discarded. If it was
  the only device the editor hid the where-it-runs chips, so there was no way to move the round
  back. Permanently uneditable, while Pause/Resume kept working so the row looked alive. Keeping a
  host that no longer exists is now allowed; MOVING onto one that never existed, and widening an
  `act` round onto a look-only machine, are both still refused. The editor draws the section
  whenever a round is pinned elsewhere, showing the missing machine as "a machine that is gone".
- **A midnight daylight-saving gap no longer moves a round to the wrong day.** In America/Havana,
  America/Santiago and Atlantic/Azores the spring-forward begins at 00:00, and a wall time that
  does not exist resolved to 23:xx the PREVIOUS local day — a different date, weekday and
  day-of-month. A `Daily at 12:00 AM` round ran twice on one day and never on the transition day;
  `Sundays at 12:00 AM` fired on **Saturday** while the row still read Sundays; `Monthly on the
  8th` fired on the 7th. Silent on every surface, because the cadence is rendered from the
  schedule and the schedule was never wrong.
- **Switching a round to Interval no longer destroys its timezone.** An interval does not use one,
  but dropping it destroyed it — and the editor seeds itself from `schedule.tz`, so a
  `9:00 AM Asia/Tokyo` round toggled to Interval and back landed on the editing device's zone,
  eight hours out, with no way to recover the original.
- A device that has been removed is named as "a removed device" rather than by raw uuid when its
  run is lost — the resolver for exactly that case existed and was called four lines too late.

## 2.74.0 — 2026-08-25

### Fixed
- **A mode nobody defined is now refused, not mapped to a scope.** `modeNeeds` is a plain object,
  so `modeNeeds.constructor` is a *function* and `indexOf` of it is `-1`. The daemon refused these
  by accident of that arithmetic; the headless runner's `rank(scope) >= -1` was true for **every**
  scope, so the one function whose whole job is to say no returned "no refusal" on a look-only
  machine. Nothing escalated — `argvFor` compares `mode === 'act'` literally, so the tools stayed
  read-only — but a fence that fails open is not a fence. Kotlin was immune to the prototype trick
  and wrong for a different reason: it mapped the unknown to `work`, which let anything
  unrecognised run on any machine enrolled at work or own. All four implementations now refuse
  outright, and **36 hostile rows are in the shared case matrix** so both runners are held to it.
- **A session id that is really a flag can no longer reach an argv.** `meta.claudeSessionId` was
  stored verbatim from `ev.session_id` — an event the DEVICE posts — and rode back to that machine
  as the value of `--resume`. `--resume` takes its value optionally, so a string beginning with
  `--` does not become the id, it becomes the **next flag**: `--resume
  --dangerously-skip-permissions` is two flags, not one. An unvalidated string in flag position is
  authority travelling inside a request, and a work item is defined as carrying a request and no
  authority. Now validated as a uuid **at the source and at the fence** — the device builds its own
  argv, so it does not get to assume the other end checked.

## 2.73.0 — 2026-08-25

### Changed
- **This build accepts both `mobile-v` and `app-v` release tags, and that is the whole point of
  it.** A tag prefix is an UPDATE CHANNEL, not a label: a client only knows the prefix it was
  built with, so renaming one does not fail loudly — the old client keeps checking, matches
  nothing, and reports "up to date" forever, with nothing able to tell it the new name.
  So the rename is sequenced. This release goes out under the OLD tag, so every phone already in
  the field can still find it; once it is installed, that phone understands both. Only then does
  publishing switch to `mobile-v`. Nothing is ever orphaned, and no release has to carry a
  duplicate 56 MB APK under two tags.
- Release titles now name the platform: **Huginn Mobile 2.73.0 (Android)**, alongside
  Huginn Desktop (Windows, Linux), Huginn CLI (Linux, macOS, Windows) and huginn-appd (server).

### Fixed
- **A round that says "Needs you" now has somewhere to go.** Tapping one opened its run — which is
  SEALED, and said only "This round has finished. It is kept here for review." Everything in that
  chain was individually right: "Needs you" is a claim about the world, not about the conversation,
  and sealing a finished run is correct. What was missing was a door between them.
  A sealed run whose report left something to do now offers **Carry on**, opening a fresh chat on
  the same machine, in the same mode, with the report already in the composer — as a DRAFT, never
  a sent message, because a round can be `act` and sending on a tap meant as reading would start
  unattended work. First thing to consume `RoundItem.suggest`, which was added for exactly this.
  An all-clear round with no items gets no button.
- **Editing a Round no longer moves it to your timezone.** The draft behind the editor carried no
  zone, so opening a Round set for 07:30 Europe/London on a device in Los Angeles and saving it
  UNCHANGED rewrote it eight hours out. Invisible too: the editor never showed a zone, and "7:30"
  reads as correct in every zone on earth. The Round's own zone is now carried through the editor
  untouched, the device's zone is only a default for a NEW round, and the cadence line names the
  clock — `Every day at 7:30 AM - Europe/London`.

## 2.72.0 — 2026-08-25

### Fixed
- **A question no longer covers the terminal or the controls.** 0.8.7 stopped the prompt card
  resizing the real terminal by floating it over the pane — which traded one problem for another:
  on the Screen tab it sat on top of the output and the controls underneath it.
  The card is back below the pane where it blocks nothing, and the viewport genuinely shrinks to
  make room. What makes that safe is the distinction the last two releases kept missing: **a
  prompt may take LAYOUT space, it may not change the REPORTED geometry.** The geometry report is
  now held while a question is up, so tmux never hears about the shrink — the terminal keeps its
  own shape and scrolls inside the shorter window instead of re-wrapping.

## 2.71.0 — 2026-08-24

### Fixed
- **The live pane kept resizing your real terminal, and everything attached to it saw it.**
  Reported as wrong wrapping, jumping, garbled content and live typing not working — on the phone
  and the desktop at once, which is the tell: they share the tmux window, so one client reporting
  a bad geometry breaks it for both.
  - **A question resized the terminal, twice per question.** The prompt card was a SIBLING of the
    box that measures itself into tmux rows, so it took ~16 rows on the phone (~9 on the desktop)
    the moment Claude asked something and gave them back when it was answered. The pane re-wrapped
    under the reader exactly while they were trying to read the thing being asked. It is now an
    overlay over the pane — same card, same promise that a question is always answerable, zero rows.
  - **The copy buttons shipped in the last release did the same thing**, and worse: they were
    conditional on the pane having text, so they came and went with the content and walked the pane
    between two shapes. Moved into the tab strip, which is above the measured box entirely.
  - **Clicking a copy button stopped live typing.** The button took keyboard focus from the pane,
    and nothing gave it back. The trailing slot is now out of the focus order.
  - **The screen-error banner flapped sub-second.** It cleared on every successful poll, so one
    failed keystroke shrank the terminal and the next poll grew it back — two real resizes out of a
    transient hiccup. Overlaid.
  - The tab strip's height is now pinned, so a trailing action cannot change it by the 4dp that was
    enough to cost a row.
- **The screen menu shifted under your finger.** Read live, a URL scrolling on or off the pane
  inserted or removed the FIRST item while the menu was open, moving everything below it by a row —
  a tap aimed at "Wind down…" could land on "Kill session…". The link list is snapshotted on open.

## 2.70.0 — 2026-08-24

### Added
- **You can get text back out of the screen view.** It could render a live pane and offered no
  way to take anything from it. Found the hard way: a 450-character sign-in URL on a headless
  machine, visible on screen and impossible to use.
  - **Copy link**, and it undoes the wrap. A terminal breaks a long URL across rows, so even a
    text-selection gesture would have handed back five fragments with newlines in them. The
    unwrap is exact rather than a guess — the pane reports its own column count, and a row that
    reaches it is one the terminal broke, not one the writer ended.
  - **Copy screen** copies what is *there*, with no reflowing. A terminal draws in columns, and a
    copy that silently rejoined its rows would corrupt every table, tree and progress bar on it.
    Only the link copy undoes a wrap, and only inside the link.
  - Offered only when there is something to take, and named for what it will give you: "Copy
    link", or "Copy 3 links" when the pane holds more than one.

## 2.69.0 — 2026-08-24

### Added
- **You can write a Round.** Until now `createRound` existed in the client library and nothing
  called it, so a scheduled job could only be made with curl — the feature was real and
  unreachable. There is a New round button on the Rounds tab, an Edit on every row, and a
  full-screen form: name, what it should do, how you will know it finished, when, what it may
  do, where it runs, and who to tell.
  - **Full screen, not a sheet.** Seven decisions do not fit in half a phone without putting
    scrolling inside scrolling.
  - **The goal field explains itself where it sits**: with one, each run answers whether it got
    there, and a run that did not is flagged even when it sounds pleased with itself.
  - **Choosing "Change things" says so out loud** — it runs unattended, nobody will be watching,
    and it will not stop to ask. Wanting something on a schedule is not consent to that.
  - A device is only offerable for an `act` Round if its **enrolled** scope allows it — not what
    it will do this second, or a Round for next Sunday would be un-pickable because the laptop is
    locked on a Tuesday.
  - A live cadence line under the picker ("Sun at 7:00 PM"), so a wrong schedule is wrong
    visibly rather than after a save that discards the typing.
  - Tapping a Round that has never run now opens the Round instead of swallowing the tap.

### Fixed
- **The app never knew which machine a Round ran on.** The daemon has always sent `host` and
  `hostName`; the model simply lacked the fields, so every Round read as local however it was
  placed — and a Round on a Device is the one thing neither feature can do alone.
- `createRound` did not send `goal` **at all**, so a Round written by a client could never have
  had a finish line. It and `host` now go with it.

## 2.68.0 — 2026-08-24

### Added
- **A Devices screen.** Until now the phone could only *pick* a machine in the new-chat dialog —
  it could not see which machines were enrolled, what each would allow, whether one was locked
  or running, or take an enrolment away. All of that was desktop-only. Now it is in Settings →
  Devices, with Ask here / Act here / Forget on every machine.
  - **In Settings, not the bottom bar.** Chats, Sessions, Rounds and Status are the daily loop;
    how many machines are enrolled is something you look at when you are changing it. A fifth
    bar slot would have cost one of the four a place it earns every day.
  - **Act is offered from what a machine will do RIGHT NOW**, not from what it is enrolled at, so
    a locked machine does not show a button that always fails.
  - **Forget asks first, and says what it does not do**: huginn stops offering that machine work,
    but nothing reaches onto the machine — a runner still going there will enrol again. The
    desktop does not confirm and does not need to; a phone is a pocketful of mis-taps.
  - The rows are one composable shared with the desktop, so a device cannot read as one thing on
    a laptop and another in a pocket. It says "own, look while locked" rather than just "look" —
    showing only the second makes a correctly-configured machine look misconfigured.
  - No scope control anywhere on the screen, and one line under the list saying why: what a
    machine will do is set on the machine. A control here would be a lie about where the decision
    is made, and the lie would only surface the day it mattered.

## 2.67.0 — 2026-08-24

### Changed
- **A round's Pause is a button, not a switch.** It was a filled Switch riding the title row,
  which on a dark list was the loudest thing on screen — louder than the status mark and the
  report it sits beside — for a control you touch about twice a year. Pausing is not a mode you
  set, it is a thing you do, so it now reads as a word next to Run now, at the same weight.
- **Rounds stay live while you are looking at them.** The list refreshed only on resume or a
  manual pull, so tapping Run now left the row showing the previous verdict. It now polls while
  the Rounds tab is on screen and stops when you leave, the same shape as the sessions poller.
- The status dot sits on the round's TITLE rather than centred between title and cadence, where
  it read as floating between the two and belonging to neither.

### Fixed
- A machine enrolled since the last refresh is now offerable: the new-chat dialog reads the
  device list as it opens, instead of showing whatever was known at resume.
- A finished round no longer shows suggestion chips above its "kept for review" note.

## 2.66.0 — 2026-08-24

### Added
- **Start a chat on another machine, from the phone.** New chat now asks where it runs when
  any machine is enrolled — this host, or one of them. Machines that cannot take the job stay
  VISIBLE but unselectable with the reason, because "asleep" and "read-only" need different
  actions from whoever is reading, and hiding a device you enrolled would just look like it
  had disappeared. Act is disabled for a machine that will only Look: the host would refuse
  anyway, so the answer arrives before the tap rather than after it.
- The question only appears when there is a choice to make. With nothing enrolled, "where"
  is not a question, and asking it on the one dialog every chat goes through would be noise.

## 2.65.0 — 2026-08-24

### Changed
- **Rounds has its own tab.** It was a band above the chat list, which made each of them read
  as the other's preamble — a Round is not a conversation: it has a cadence, a goal and a
  verdict. It now sits in the bottom bar between Sessions and Status, with the same list on a
  wide screen kept to a readable measure rather than stretched.

### Added
- **A finished round says so instead of offering a composer.** The run is one turn against its
  goal, and afterwards it is kept for reading only. The input is replaced by a note, because a
  send would be refused by the host anyway.
- **"Did not finish" on a round that missed its goal**, ahead of the headline — a headline can be
  perfectly cheerful while the job was not done.
- **A chat that runs on another machine is badged with its name.** Only when it is not this
  host: a badge on every row is a badge that says nothing.

## 2.64.0 — 2026-08-23

### Added
- **Rounds on the phone.** The host's scheduled work now sits above the chat list: what each
  Round is, when it next goes out, and what it last found — the report itself on a full-width
  line rather than a truncated fragment, because the report is the point of the feature.
  Tapping a Round opens the run behind it; the switch pauses it; Run now fires it.
  State is one small dot beside the title, in the app's own palette, and the quiet states are
  drawn smaller as well as duller so a screen of healthy Rounds recedes.
- A host with Rounds and no conversations no longer reads as empty. It is set up, not empty,
  and "No chats yet" would have hidden the only thing it had.

### Fixed
- **A reused session name showed the DEAD session's conversation.** The daemon could briefly
  serve a previous session's transcript for a reused tmux name, and the merge APPENDED it — so
  a one-second window on the host became a permanent artefact on screen. `claudeSessionId` is
  now the window's identity: when it changes the view resets instead of appending, and the read
  offset and history handle are dropped with it (they are positions in a file this session never
  wrote). Self-healing regardless of what the daemon says.

## 2.63.0 — 2026-08-15

### Push moves to a new Firebase project

The app registers for push against a different Firebase project now. Nothing
about push changes in use, but the move invalidates the old registration: the
first launch after updating mints a fresh token and re-registers it with the
daemon, and until that happens the host has no way to reach this device. If a
notification seems to go missing right after the update, open the app once.

The reason is that a Firebase project id is permanent — it cannot be renamed,
only replaced — and the old one carried a name with no business being in a
public repository. The config file that names it has left the tree as well: it
is per-deployment now, with a google-services.json.example to fill in from your
own project. The key the new project issues is restricted to this package and
its signing certificates, which the old one never was.

## 2.62.0 — 2026-08-12

### The ask bar

A second widget: a search-bar for huginn, the launcher's quick-search shape.
Tap it and a thin overlay opens over the home screen with the keyboard already
up — type a question, pick Ask or Act, hit send, and it becomes a chat you land
in as the answer streams. Nothing is created on the host until you actually
send, and the overlay honours the app lock: it is a second doorway into
free-text-to-the-host, so it demands the same unlock the front door does.

## 2.61.0 — 2026-08-12

### The fleet on your home screen

A home-screen widget shows the session fleet without opening the app: who needs
you first, what is working, what is waiting, plus how many chats are running.
Tap a session to open it; tap **New chat** to land in the app with the ask/act
question already open; the arrow refreshes on demand.

The widget draws the last observation the app recorded — every path an
observation arrives by (push, stream, alarm, background poll) feeds it, so it
stays current without a watcher of its own, and an "as of" time says exactly how
fresh what you are looking at is. Placement and a half-hour system tick also
refetch on their own, so the widget keeps working even with notifications
switched off. Resizing it taller shows more sessions.

No daemon change: appd stays at 2.59.x.

## 2.60.0 / appd 2.59.0 — 2026-08-11

### Update the app from within the app

Settings gains a **Software update** section: the app checks the project's public
GitHub releases, and — on your tap — downloads a newer build, verifies its sha256,
and hands it to the system installer. It is no longer tied to a self-hosted app store; the
check never downloads on its own, and nothing installs without your confirmation
and Android's own "install unknown apps" prompt.

### Context used, and when a session is compacting

A session now shows a "context used" reading (a small meter in the header, `ctx
N%` in the list) and a **Compacting…** marker while it is rewriting its context.
The session menu gains **Compact context**, which reclaims context from your
phone without opening the pane.

### Under the daemon (appd 2.59.0)

A multi-question dialog that could not be answered from the desktop buttons now
serves a card that sends you to the Screen tab instead of misfiring; the daemon
also surfaces the context percentage and a compaction signal, and gained the
`/compact` action the button above uses.

## 2.59.0 / appd 2.57.0 — 2026-08-11

### Wind down a session

The session menu (both the row menu and the open-session menu) gains **Wind
down…** beside "Kill": it asks Claude to wrap up and commit, and — when the host
has auto-end on — the session ends itself once it settles. It only sends a
message, so it is not destructive.

### Photo thumbnails

A photo you attached now shows as a real thumbnail in the chat history instead of
a "photo attached" line, read back from the host (it falls back to the line if
the file has been removed there).

### Sharper question buttons

The buttons for a Claude question now carry the exact option text and its
description, fused on the host from what Claude actually asked rather than
reconstructed from the on-screen width — so a long option is no longer clipped,
and an answer no longer bounces because the pane re-wrapped underneath it.

Alongside (appd 2.57.0, deployed): soft-end/auto-end on the host, the prompt
sidecars + fusion this release renders, and photo uploads served back for the
thumbnails.

## 2.58.0 — 2026-08-10

### The raven

Huginn is Odin's thought-raven, and now the icon is one: a dark raven, drawn as
a single silhouette, on a bone tile. The old mark read as a waterfowl head and
was light-on-dark — a bone-white raven is not a raven.

Everywhere the app shows an identity, it is the same bird now: the launcher
icon (with a proper Android 13 themed/monochrome variant, which the old icon
never had), the status-bar notification silhouette, and the self-hosted app store's listing.
The canonical mark lives at `assets/brand/raven.svg`; every platform's icon
derives from that one path, so the phone, the desktop client and the CLI all
say Huginn the same way.

## 2.57.0 / appd 2.54.0 — 2026-08-10

### The conversation holds the whole session

The Conversation tab showed the most recent part and said so, with no way to ask
for the rest. On a long session that was a sliver — measured on a real transcript
here, 51 messages out of 3452.

Scroll to the top and there is **Load earlier messages**, one page per tap, until
you reach the beginning. That warning belongs to the **Screen** tab, where it
stays and is true: a Claude pane runs on the terminal's alternate screen and has
no scrollback at all. The transcript always held the full history; only the
reader was capped.

Needs huginn-appd 2.54.0, which is deployed.

### Things that used to go blank a few seconds after opening a session

The model control fell back to a placeholder, and the composer showed Send on a
session that was working (or Stop on one that had finished). Both were the same
cause: the screen keeps session details that a transcript update does not repeat,
and this app was quietly dropping four of them each time it caught up — including
the one the Send/Stop control is derived from. Worst on a folded phone, where the
sessions list is not on screen to correct it.

### A delivered message stops saying it is still waiting

2.56.0's notes claimed this and were wrong: the fix landed in shared code that
this app was not using. It is genuinely fixed now.

## 2.56.0 / appd 2.53.1 — 2026-08-04

### A waiting message stops saying it is still waiting

A message you type while Claude is mid-turn is queued, and it shows a badge that
says so. The badge used to stay until you left the session and came back, because
the host announced the delivery by sending the whole message a second time —
which also meant the conversation briefly held two copies of it, the older one
still marked as waiting. The host now reports just the delivery, and the badge
clears where the message already is.

You will only see the difference on a message sent while Claude is busy, which is
exactly when it was wrong before.

### Answer buttons only appear when they can be trusted

The buttons on a "needs you" notification carry a fingerprint of the question they
were drawn for, and the host refuses an answer whose fingerprint no longer
matches — that is what stops a tap answering some *later* question that has taken
its place. The host now requires that fingerprint rather than accepting an answer
without one, so this release stops offering buttons in the rare case where there
is none to send. The notification still arrives and still opens the session.

Nothing you would have noticed: in practice the host never sends options without a
fingerprint. This closes the gap on both sides rather than trusting that to stay
true.

## 2.52.0 / appd 2.47.0 — 2026-07-30

### Any file can be sent now, including router backups
Attaching a UniFi backup was refused. The rule was "only what Claude can read
directly", which conflated two different questions: whether a file may be stored
on huginn, and whether the Read tool can display it. A backup, a tarball, a
database or a capture can all be examined perfectly well — with `file`, `unzip`,
`sqlite3` — they just cannot be *read* as text.

So nothing is refused for its type any more. What the type decides instead is
what the message asks Claude to do: readable things say "read it", binaries say
"inspect it with shell tools", which is what the refusal was really protecting
against — a binary handed to Read comes back as gibberish and the answer is a
shrug. Binaries need act mode, and the message says so.

The size limit went from 20 MB to 128 MB, because both ends now stream the file
straight through instead of holding it in memory: the daemon writes to disk as
bytes arrive, and the phone reads from the file to the socket. The limit lives on
the host alone now, so there is no stale number in the app quietly refusing what
the daemon would have taken.

## 2.51.0 / appd 2.46.0 — 2026-07-29

### The agent count now matches the one Claude Code prints
The work sheet counted only agents that had already started, because it counts
files on huginn and a planned agent has no file until it runs. So "1 of 2
agents" sat beside the pane's own "1/6 agents done" and read as a different
fan-out. The total now comes from the TUI's own row, and the wording matches it.

### A queued message behaves like one
Two things were half-right. A message still waiting was drawn where it was
typed — which is mid-turn, so it sat *above* the rest of the answer it was typed
during and above the answer it was waiting for. It now waits at the bottom,
where the pane shows it and where you look for it. And on delivery it used to
just lose its "queued" tag in place; now it moves into its real position in the
conversation, so the bubble goes where the exchange actually happened instead of
being stranded mid-answer.

## 2.50.0 — 2026-07-29 (switchable routes to huginn)

### The app now knows more than one way to reach huginn
Android runs one VPN at a time, so the address that reaches huginn depends on
which tunnel is up: the tailnet address while Tailscale holds the slot, and
huginn's LAN address (through the yggdrasil mesh gateway) while Yggdrasil does.
Connecting one tunnel used to leave the app talking to an address that no longer
routed, with nothing to do but retype the URL.

Settings now offers both routes as a choice. Leave it on Auto and the app probes
them on startup, keeping whichever answers; tap a route to pin it and auto stays
out of the way. Typing a custom URL pins it too, so a deliberate address is never
silently overridden. If nothing answers the existing setting is kept rather than
cleared, because a dead network should not look like a misconfigured app.

The chosen route is stored where the background workers already read it, so a
switch applies to notifications and the watch service as well as the UI.

## 2.49.1 / appd 2.45.0 — 2026-07-29 (audit fixes, round 8)

### Changing an alert setting during a check no longer undoes itself
The alert watcher took a copy of its settings when a check began and wrote the
whole thing back when the check finished — so turning alerts off, or changing
the mode, while a check was in flight was silently reverted a moment later. The
watcher now writes only the bookkeeping it owns and leaves your settings alone.

### A refused run no longer destroys the messages it was given
Queued messages are removed from the queue before the run that will deliver them
is known to have started. When the start was refused — too many runs at once, or
one already active — they were simply gone, after you had been told they were
queued. They now go back to the front of the queue.

## 2.49.0 / appd 2.44.0 — 2026-07-28 (audit fixes, round 7)

### A momentary tmux hiccup could fake a wave of answered questions
Any failure to list sessions — a fork that hit a resource limit, the tmux server
restarting — was reported as "there are no sessions". The alert watcher read
that as every waiting question having been answered: it cancelled all those
notifications, then announced them again when tmux came back. A blip became a
burst of wrong notifications in both directions. Failing to look is now
distinguished from looking and seeing nothing, and a tick that cannot see skips
rather than concludes.

### Instant alerts could stop for good after a reboot
The watcher on huginn's session-state directory is attached once at startup, and
that directory lives on storage cleared by a reboot. Starting before it existed
threw once, logged once, and left alerts on the slower ten-second poll for the
rest of the daemon's life with nothing saying so. It now creates the directory,
and retries if the watch is ever lost.

### Sending while a photo was still uploading lost it
The message went without the photo, and because the attachment stayed staged it
silently rode your *next* message instead. Attaching something is a statement
about the message you are writing, so the send now waits for the upload — with a
timeout, so a stuck upload cannot strand the message.

## 2.48.0 / appd 2.43.0 — 2026-07-28 (audit fixes, round 6)

### Session controls were wrong on the folded phone
Whether a session is "working" decides which control the composer offers —
interrupt while it runs, send when it is idle. That state came from the sessions
list, which is only kept fresh while the list is on screen. Folded, a session
opens *alone*, so the list stopped updating and the flag froze: a session that
started working still offered Send, and one that finished still offered Stop.
It now reads the live state the session view already polls for itself.

### Closing voice mode could turn the microphone back on
Text-to-speech reports completion by posting back to the main thread, so a
completion already in flight when you dismissed the sheet still arrived — and
drove the loop's "finished speaking, now listen" step, starting the recogniser
for a sheet you had closed. Dismissal is now final: pending callbacks are inert
and the engines refuse to restart.

### A message could vanish from the top of a long conversation
Reading the tail of a long transcript assumed the window always lands mid-record
and dropped its first line. When the window happened to land exactly on a record
boundary, that line was a whole message — and it was thrown away. The reader now
checks the file instead of assuming.

## 2.47.0 — 2026-07-28 (audit fixes, round 5)

### The background heartbeat could end silently and never restart
Each beat scheduled the next one only *after* its network check — a check
allowed 25 seconds, inside a receiver the system guarantees about ten. If the
process was killed in that window (Doze, memory pressure, the system reclaiming
a background app — precisely the conditions this alarm exists to survive) no
next alarm was ever scheduled, and the fallback was simply over until you next
opened the app by hand. The next beat is now armed *before* any work, so the
chain survives the check dying in any manner at all.

### "Stop watching" now actually stops
The notification's Stop button stopped the service but left the preference on,
so the next heartbeat tick — or the next time you opened the app — quietly
started it again. It looked like it worked and came back within the hour. It
now turns the setting off too, which is what the button always claimed to do.

## 2.46.0 / appd 2.42.0 — 2026-07-28 (audit fixes, round 4)

### Answering one waiting session no longer hides the others
When several sessions needed you at once, they shared a single "3 sessions need
you" notification — posted under the first session's slot. Answering that one
cancelled the slot, and the notice about the rest vanished with it, their
transitions already consumed. Each waiting session now gets its own
notification, which also means each can be answered from the lock screen
instead of only the lucky first one.

### Claude's own prompts no longer appear as things you said
"[Your previous response had no visible output...]" is Claude Code nudging
itself after an empty turn. It was rendering as a message bubble you appeared to
have typed. Found by scanning every real transcript on the host rather than
guessing at shapes. Attachment markers stay visible — the rule matches known
system phrasings, not "anything in brackets", precisely so your photos and
files keep showing.

### Sending the same message twice no longer produces three
Queued messages were tracked one-per-text, so sending identical text twice while
Claude was busy left the first stuck with a "queued" badge forever and invented
a third bubble on delivery. Two sends, two messages, both delivered.

## 2.45.0 / appd 2.41.0 — 2026-07-28 (audit fixes, round 3)

### Typing in one session could land in another
Live typing queues keystrokes and drains them in the background. The drainer
remembered whichever session started it, but a later burst joined the same queue
without starting a new one — so typing in a session, switching, and typing again
sent the new keystrokes to the **old** session's pane. Arbitrary text into the
wrong live Claude Code session, which can answer a prompt or run something you
never saw. Every keystroke now carries its own destination.

### A permission prompt could vanish because it mentioned a redirect
The selection caret was matched anywhere on the line, so a `>` inside an
option's own text counted as one — and "Yes, and don't ask again for `echo a >
b`" is ordinary Claude Code wording. Two options then looked selected, the
guard that requires exactly one rejected the whole dialog, and that permission
prompt got **no buttons in the app, no options on its notification, and no
lock-screen answer**. The caret is only ever drawn at the start of a line, and
is now matched only there.

## 2.44.0 / appd 2.40.1 — 2026-07-28 (audit fixes, round 2)

### Folding the phone no longer loses your place
Every unfold, rotate, or theme change rebuilds the activity, and three things
did not survive it:

- **The screen you were on.** Reading a session and unfolding threw you back to
  the sessions list, every time.
- **"Lock now".** The lock flag lived in the activity, so locking and unfolding
  reopened the app unchallenged — inside the grace window that was supposed to
  keep it shut.
- **The notification you already dealt with.** The launching intent is returned
  forever, so each rebuild re-read it and navigated you back to that session or
  chat again. It is consumed now.

### Answering a prompt in the app is checked like answering from the lock screen
Tapping an option on the prompt card typed a bare digit into the pane with no
verification — while the same answer from a notification went through the
guarded endpoint that refuses a stale one. Exactly backwards: the in-app card
shows a *polled* screen and is the most likely to be out of date, and a digit
landing in a question you never saw can accept something you never agreed to.
Both paths now carry the question's fingerprint, and you get told when the
session has moved on instead of being left thinking the tap landed.

### A chat stream that dies mid-turn now recovers
The streaming client had no read timeout at all, so a socket lost to a network
change looked identical to Claude thinking — the composer stayed disabled until
the app was restarted. Bounded now, comfortably above the server's existing
15-second heartbeat.

## 2.43.1 / appd 2.39.1 — 2026-07-28 (audit fixes, round 1)

A 15-lane audit of every file in the app and daemon produced 94 confirmed
findings. This is the first round of fixes — the ones that could lose your data
or take the whole service down.

### The daemon could be crash-looped by an ordinary chat message
`spawn('claude')` had no error handler, and an unhandled child-process error is
fatal to Node. If the claude binary were ever unresolvable — a wedged update, a
PATH change — sending any message killed the daemon outright, taking every
phone's live stream and the alert watcher with it, and systemd's restart just
queued up the next crash. Reproduced on this host before fixing.

### Two paths could silently lose or duplicate your messages
`POST /messages` and `PATCH` both loaded the chat's metadata, awaited the
request body, then wrote that stale snapshot back. Two quick follow-ups meant
the second overwrote the first — a message you were told was queued, gone. A
send landing as a run ended could resurrect an already-delivered message and
answer it twice. And a mode toggle timed across a run's start could erase the
chat's session id, losing its entire conversation context on the next turn.

### An alert that failed to send was lost forever
The code cleared its repeat-guard and a comment promised a retry, but the
observation advanced regardless — and alerts only fire on transitions, so the
transition was consumed. A blocking question that hit a brief network blip on
both channels was never delivered again, on any channel. Failed alerts now keep
their edge for the next tick.

### Push deficit detection was silently disabled
The streaming watch path omitted the host's push tally, so every state change
overwrote the phone's copy with zero — meaning the phone could no longer tell a
quiet night from a broken delivery path, and would never tighten its fallback.

Also: one bad FCM payload could unregister every device at once
(INVALID_ARGUMENT is not proof of a dead token); FCM and Google-token requests
had no timeout, so one hung socket could stall the whole alert pipeline; and
the app fired API calls before its credentials finished loading — 63 rejected
requests a day, a flashed error and an empty list on every cold start.

## 2.42.1 — 2026-07-28

### File attach in chats actually attaches
Picking a file from a chat's attach menu did nothing at all — the chat
composer's file handler was left unwired (sessions had it), so the tap fell
into an empty default. The daemon log was the tell: photos arrived, files never
even tried. Wired, and the file path is now crash-proof besides: anything that
throws while reading or uploading becomes a visible "Attachment failed" chip
with the reason, never silence.

## 2.42.0 / appd 2.38.0 — 2026-07-28

### A second photo no longer "deletes" the conversation (it never did)
Sending a second image made the history above it vanish from view. Nothing was
lost: each photo embeds itself into the transcript as megabytes of base64, and
the reader tailed the file by a fixed 256KB of *bytes* — two photos pushed the
whole first exchange behind the window, so the view began mid-turn-2. The tail
is now measured in *events*, growing its window until the conversation is
actually in it. Your "what's this" chat shows both turns again — reopen it.

Also gone: the "[Image: original 1530x2048…]" bubble — that caption is
coordinate-mapping instructions for the model, not something you said.

### The attach button is now a real attachment menu
**Take photo** (straight into the camera), **Photo library**, or **File** —
in both chat and session composers. Files cover what huginn can genuinely read:
PDFs and text in its many suits (md, json, csv, logs, configs, code). Types it
would print as garbage — docx, zip, apk — are refused at upload with a plain
sentence, because a mute failure downstream is worse than a named one here.
File chips show the filename; file messages render as "📎 name".

## 2.41.0 — 2026-07-28

### Share to an existing chat or session
Sharing always started a new chat, which was wrong exactly when sharing is most
useful: the screenshot of an error belongs in the session already working on
that error, with all its context. A destination sheet now asks — new chat
first (the safe default for a link), then sessions with their live state, then
recent chats. Text appends to the target's draft without clobbering anything
half-typed; a photo stages on the target's composer. Dismissing the sheet drops
the share: you were just shown everywhere it could go.

Under the hood the attachment slot now has an *owner*. It was a single global,
and a photo staged on one screen could ride a send from another if you moved
fast enough. Every stage, send, chip and clear now names its surface, so a
photo can only leave in a message from the place it was attached — which is
also what lets a share staged for the destination survive the previous
screen's teardown during navigation.

## 2.40.1 / appd 2.37.1 — 2026-07-28

### Photo messages read like photos, not plumbing
A photo-only message used to display — and title its chat — as the raw
attachment marker: "[Attached image at /var/lib/huginn-appd/uploads/img-…".
The bracketed path is for Claude; people now see "📷 Photo attached" in the
transcript bubble, and chat titles and list snippets derived from such messages
say "📷 photo" instead of where the daemon stored a file.

Also: the README now documents everything this week actually built —
notification channels and un-notification rules, the adaptive heartbeat,
attachments and the share sheet, deterministic ask mode, and the new API routes.

## 2.40.0 — 2026-07-28

### Photos in sessions, not just chats
The attach button now lives in the session conversation composer too — same
chip, same states, same photo-alone-is-a-message rule. Screenshot an error and
send it to the session that is working on the problem; Claude in that session
reads it like any file. One shared implementation for both composers, so
"works in chats but not sessions" cannot happen by drift.

## 2.39.2 — 2026-07-28

### Sharing into a cold-started huginn works
A share often arrives in a fresh process, and the new-chat call raced the
settings load — it went out with a blank token, was refused, and the share died
silently on the Sessions screen. It now waits for the credentials to load
first.

## 2.39.1 — 2026-07-28

### Attaching a photo failed for every image — fixed
The transcoder's first pass asks Android only for the image's dimensions, and in
that mode the decoder returns null *by design*. 2.39.0 read that null as "could
not read this image" and rejected every photo ever attached. The dimensions are
now the success signal, as they always should have been.

Portrait photos also arrive upright now: the camera records rotation as EXIF
metadata rather than turning the pixels, a re-encode drops the metadata, and
without applying it first every portrait shot would have reached huginn
sideways.

## 2.39.0 / appd 2.36.1 — 2026-07-28

### Share to huginn, and photo attachments
huginn now appears in Android's share sheet. A link or paragraph from any app
becomes a new chat with the text staged as the draft — compose around it, then
send. A shared photo, or one attached with the new 🖼 button in the chat
composer, uploads to huginn and the chat reads it: snap the breaker panel, ask
what the tripped one feeds.

Everything is transcoded to JPEG and downscaled to 2048px before upload —
Samsung cameras shoot HEIC, which Claude cannot read, and the failure without
transcoding is the worst kind: upload fine, chat runs, shrug about an unreadable
file. A photo alone is a complete message; the staged chip shows uploading /
attached / failed states and can be removed before sending. Uploads are pruned
on huginn after 7 days.

One honest note: ask-mode chats could always read files on huginn — `-p` mode
auto-allows read-only tools, and a scoped-Read rule tried during this work
turned out to be a no-op and was removed rather than shipped as a fake fence.
The ask/act line is drawn at mutation, not at reading.

## appd 2.35.0 — 2026-07-28 (host)

### No "finished" buzz for a session you are sitting at
session_finished would have fired for every long turn of a session actively
driven from a terminal — a push per exchange, all evening, for someone at the
keyboard watching it happen. The finish now stays quiet while a tmux client is
attached, the terminal-side sibling of the app's foreground suppression.

Only the finish. A question always alerts: an attached-but-idle terminal in
another room missing a blocking ask is the one failure worse than a redundant
buzz. And attachment is read from the final stretch of the run, deliberately not
sticky — a ten-second attach early in a two-hour run must not silence its finish.
The phone app never attaches, so app-driven sessions still notify unless the app
itself is open on them.

## 2.38.0 / appd 2.34.0 — 2026-07-28

### A notification that stops being true stops being shown
Answer a session's question in tmux, or from another device, and the phone's
"needs you" notification used to sit in the shade forever — inviting a tap the
host would refuse, since the question it referred to no longer exists. huginn
now pushes a silent resolution the moment a waiting question is handled, and the
phone takes the stale notification down. Nothing appears; something disappears.
Telegram never carries these — "main answered" arriving as a message would be
noise about something you yourself just did.

Two companions to that:
- **Opening a chat or session clears its notification.** Read is dismissed —
  leaving it up would just be a chore handed back to you.
- **An answered question resets the repeat guard.** The 30-minute quiet window
  exists to stop the *same* question re-alerting; once one was answered, the next
  question from that session is genuinely new and alerts immediately.

## 2.37.0 — 2026-07-28

### No buzz about the screen you are looking at
A chat finishing while you were watching it stream in still posted a
notification, and a session asking a question while you had that session open
did the same — announcing what was already in front of you. Every messaging app
suppresses this, and for the same reason: a buzz that carries nothing teaches
you that buzzes carry nothing, and then the ones that matter get ignored too.

Suppressed only while the app is actually in the foreground on that exact chat
or session. A conversation left open in a pocketed phone still notifies, and the
suppressed alert is consumed rather than deferred — navigating away later does
not make an already-seen question suddenly buzz.

## 2.36.1 — 2026-07-28

### The app states its own version beside appd's
The Status tab showed "appd 2.33.0" with nothing beside it, which reads as this
app's version to anyone who has not internalised that the phone app and the host
daemon are separate release lines — updating to 2.35.0 and then seeing "2.33.0"
looked like the update had not landed. Status now shows **This app** and **appd
(host)** as adjacent rows, and the connection toast names both: "Connected to
huginn — app 2.36.1, appd 2.33.0".

## 2.36.0 — 2026-07-28

### The conversation survives huginn answering
2.34.0 made a chat notification a thread, and replying did append to it — but only
until huginn answered. The next result rebuilt the notification from scratch with
a single message, and everything above it vanished, so a two-turn exchange was
never visible as one.

Both writers now append to the same thread. Caught by driving the shade on a real
phone: the reply reached the chat, the chat answered, and the notification came
back showing one message with no trace of what had been asked.

## 2.35.0 / appd 2.33.0 — 2026-07-28

### A long session finishing now tells you
Chats have announced their results for a while; sessions never did, so the one
thing the app is most useful for — start something slow, put the phone down, get
told when it lands — only worked for the wrong half. A session going idle now
notifies, and tapping it opens that session.

Gated on how long it ran (5 minutes), because a session goes idle after *every*
turn. Without the gate this is a notification per exchange, which is the fastest
possible way to get the whole app muted. The threshold is the line between "I am
working in this session" and "I left it running and walked away", and only the
second is worth interrupting anyone for. A session that stops to ask something is
not a finish — that is the other notification, and reporting both would say
"finished" about a session actively waiting on you.

### Notification channels now split by nature, not by type
"Chat results" became **"Finished work"** and now carries finished sessions too.
A session waiting on you is *blocking* — work has stopped until you answer — while
a chat result and a finished session are both news you asked for. Splitting them
that way is what lets the chatty kind be silenced without silencing the kind that
blocks.

## 2.34.0 — 2026-07-28

### A chat notification is now a conversation, not a line of text
Replying used to overwrite the notification body: huginn's answer vanished and
"Sent: ..." took its place. A chat is a conversation, so it now renders as one —
huginn's answer, then your reply underneath it, then whatever comes next. The
thread is read back off the shade itself rather than kept in a store of our own,
which means swiping the notification away really does forget it; a parallel
history could otherwise resurrect messages you had deliberately cleared.

A successful send now says nothing at all. It does not need to: your reply is
already in the thread and huginn's answer arrives as the next message in it.
Only failures speak up, and they repeat your text back, because the box it was
typed into is gone by then.

## 2.33.0 — 2026-07-28

### Settings says what the background check has decided, and why
The wake-up cadence swings by a factor of six and used to choose silently, so the
one bug it has had could only be found by reading a night of server logs after
the fact. Settings now states the decision in the same terms the rule is written
in: *"40 of 40 pushes arrived — nothing dropped, so the backup check only runs
hourly"*, or, in red, *"2 pushes huginn sent never arrived, so the backup check
has tightened to every 10 minutes"*. The line is derived from the very function
the alarm uses, so the screen cannot claim one thing while the alarm does
another.

## 2.32.0 — 2026-07-28

### Notification answers stay bounded; free text needs the phone unlocked
A session's notification offers the options huginn itself put on the screen, and
nothing else. That bound is what lets the answer buttons work on a locked phone
with no login at all: whoever taps one can only choose among answers the session
was already waiting for. Free text into a pane is a different power — arbitrary
instruction to Claude Code on the host — so it is deliberately not offered there.
A session asking something the buttons cannot express is answered by opening the
app, one tap away on the same notification.

The chat reply box, being free text, now **requires the device to be unlocked**
before it sends. The answer buttons deliberately do not: a choice among offered
options is bounded, which is exactly why it needs no authentication.

### Chat results have their own notification channel
They were sharing the sessions channel, so silencing the chatty one silenced the
blocking one too. A session waiting on you has stopped working until you answer;
a chat that finished is news you asked for. Now tunable separately in Android's
notification settings.

## 2.31.0 — 2026-07-28

### Reply to a finished chat from the notification
A chat finishing used to announce only that it had ("huginn finished: audit the
arr stack"), which raises exactly one question — *and?* — that you had to unlock
the phone to answer. The notification now carries **the answer itself**, and a
**reply box**: type a sentence in the shade and it goes straight to that chat.
The notification then stays, updated with what was sent, rather than vanishing
and leaving no evidence the send worked. Tapping it opens that chat.

### Tapping a notification works while the app is already open
The notifications launch SINGLE_TOP, so a tap on an app that is already running
delivers to `onNewIntent` — which nothing read. Tapping "main needs you" did
nothing at all whenever the app happened to be foregrounded, which is exactly
when you are most likely to tap one. Fixed for sessions and chats alike.

### The overnight wake-up cadence was backwards
Measured on a test phone, 02:00-06:00: **33 wake-ups**, in the hours with
the least to report. The alarm relaxed to hourly only while a push had arrived
in the last two hours, and a quiet night sends no pushes — so silence was read
as failure and the alarm tightened to ten minutes precisely when nothing was
happening.

Silence is not failure. Only a push that was *sent and never arrived* is, and
the phone cannot tell those apart on its own — so huginn now reports how many
pushes it has sent this install, and the phone compares that against how many
actually landed. Nothing dropped, however long the quiet: stay hourly. Something
dropped: tighten immediately, without waiting out any window.

## appd 2.32.0 — 2026-07-28 (host)

### A short chat could finish without ever telling you
A chat created *and* finished between two observations was absent from the
previous one, so the "don't announce history" rule skipped it — and it never
alerted at all. A one-line question answered in eight seconds is an ordinary
thing to want told about, and it was silently the one thing this could not
report. The watcher now stamps when it last looked, so a chat born since then is
news while one that predates it stays history. Verified live: the same request
that produced nothing now pushes in ~8s.

## appd 2.31.1 — 2026-07-28 (host)

### A finished chat now quotes its answer
The alert carries the last thing Claude said, so the notification and the
Telegram fallback both say what happened rather than only that something did.

**A field that evaporated one layer down.** `chatStates()` grew a `snippet`, the
alert code read it, and it was null every single time: `digest()` rebuilds each
chat from an explicit field list and silently dropped anything not named. Nothing
failed — the value simply disappeared between two correct-looking functions, and
only reading the notification on a real phone showed it. Pinned by a test, along
with the reason `snippet` and `title` stay OUT of the change hash: they are
payload, and hashing them would wake every parked phone to report a rename.

### The watch response reports pushes sent
So the phone can tell a quiet night from a broken delivery path. See 2.31.0.

## appd 2.30.0 — 2026-07-28 (host only, no app update needed)

### Alerts are noticed instantly instead of on a timer
huginn checked every ten seconds whether a session had started waiting on you,
so a question could sit unnoticed for that long before the (sub-100ms) push even
began. It now watches the file the session hook writes, and reacts the moment it
changes. Measured end to end — session starts waiting, phone asleep, app not
running — **176-428ms**, down from ~1.9s. The ten-second check stays underneath
as a floor, since not every alert has a file to watch.

### A pushed alert no longer forgets it was sent
When a push delivered an alert, huginn cleared the marker that prevents the same
alert repeating — so a session flipping in and out of waiting could push every
single time with no rate limit. Delivery by push now counts as delivery.
Verified: flapping a session immediately produced exactly one push.

## 2.29.1 — 2026-07-28

Each arriving push now defers the wake-up alarm directly, instead of waiting for
the next beat to notice push is healthy. On a phone receiving pushes the alarm
may never fire at all.

## 2.29.0 — 2026-07-28

### Snapchat-fast, without a process camped on your battery
Notifications were measured on the phone across every state that matters, timed
from the moment huginn decides to tell you:

| state | delivery |
|---|---|
| app open | 42ms |
| app backgrounded | 21ms |
| app process killed | 86ms |
| screen off | 17ms |
| deep Doze (unplugged, asleep) | 72ms |
| deep Doze **and** process killed | 35ms |
| deep Doze, killed, **and off the battery allowlist** | 34ms |

No foreground service, no persistent connection, nothing kept alive — this is
push doing exactly what it is for.

### The wake-up alarm now stays out of the way
Because push proved that fast even with the app killed and unexempted, the
ten-minute background check was insurance against something that does not need
it — at 144 device wake-ups a day. It now stretches to **hourly while push is
delivering**, and tightens back to ten minutes on its own if pushes stop for a
couple of hours. Same safety net, a sixth of the cost, self-correcting.

### One thing worth knowing
Force-stopping the app (or an aggressive "battery saver" that does it for you)
stops notifications entirely — Android blocks push to force-stopped apps until
they are opened again. Measured: no delivery while force-stopped, back to 56ms
after a single launch. If notifications ever go quiet, opening the app once is
the fix.

## 2.28.1 — 2026-07-28

### The crash behind three releases of voice trouble
Every runtime permission request has been crashing the app since 2.22.0 — the
release that added the biometric lock. Making the main screen a different kind
of Android activity quietly pulled in an old support library whose permission
handling rejects the request codes the modern one generates. The mic tap was
simply the first permission this app had asked for since. Found by attaching a
debugger to the phone and reading the stack trace; fixed by pinning the modern
library.

This also explains the earlier "the voice button does nothing" reports: they
were this crash, and the three fixes before it were treating symptoms of a bug
introduced two releases before the feature existed.

### Dictation can find the recogniser again
The app declared that it looks for the speech *dialog* but never the speech
*service*, so Android answered "no recogniser here" on a phone carrying
Google's. Both are declared now. Verified on-device: the mic opens Listening,
and speech lands in the message box.

### A question notification could lose its buttons
A push carrying a question and its answer buttons could be replaced moments
later by a generic "Waiting for your answer" from the app's own follow-up
check. The push now claims the session first, so nothing re-announces what you
have already been told.

## 2.28.0 — 2026-07-28

### Dictation rebuilt on the path this phone actually has
2.27.1's honest error named the condition: this phone has no app left that
handles the old system speech dialog — modern builds provide speech input as a
background service instead (the same engine voice mode uses). The dictation mic
now hosts its own small "Listening…" dialog on that service path: tap, speak,
and the words land in the message box. The old system dialog remains as a
fallback for devices that still have one, and a phone with neither says so in
the dialog rather than pretending.

The service path needs the microphone permission (the old dialog carried its
own): the first tap asks, and the dictation you asked for starts the moment the
grant lands — no second tap. All three mics — chats, session conversation, and
the terminal composer — use the new path.

## 2.27.1 — 2026-07-28

### The voice buttons stop being silent, for real this time
The report was exact: "it used to open the Google speech to text, now nothing" —
and that named the actual culprit. The dictation mic hid itself behind an
availability check that asks Android whether the speech dialog is *visible to
this app*, not whether it exists; without a `queries` declaration that answer
can be no on a phone where dictation works fine, so the mic vanished and the
new waveform button sat in its place, eating the taps meant for it.

Three fixes, all with the same shape — no silent gates:

- The app now declares the speech-recognition query, so the visibility check
  answers honestly.
- The dictation mic never hides itself again. It always shows, and a launch
  that truly cannot work says so in a toast instead of not existing.
- The waveform button **always opens the voice sheet**. If the microphone
  permission is missing, the ask happens inside the sheet, visibly — with a
  Grant button and a note about what it means if no dialog appears — instead of
  behind an unopened sheet where a blocked request looked like a dead button.

## 2.27.0 — 2026-07-28

### Live typing echoes instantly
Characters you type in Live mode now appear at the cursor the moment you press
them, slightly translucent, and solidify when the pane confirms — perceived echo
drops from a round trip to a frame. The echo is deliberately cowardly about
guessing: it never predicts a line wrap (it clips at the row's end), any key
whose effect it cannot foresee — Enter, arrows, backspacing past what you just
typed — silences it until the next real frame, and every authoritative frame
wins. A wrong guess would be a ghost character floating in a live pane, which is
worse than the latency this hides.

### The voice button always answers
In 2.26.0, tapping the voice button could visibly do nothing: on some builds the
system auto-denies the microphone request without ever showing a dialog, and the
silent version of that reads as a broken button. Now every outcome speaks — a
grant opens the voice sheet immediately (no second tap), a denial explains
itself and points at App info → Permissions, and a missing speech service says
so on the sheet instead of sitting mute.

## 2.26.0 — 2026-07-28

### Voice mode
The waveform button beside a chat's mic opens a hands-free conversation: it
listens, sends what you said, and reads the answer aloud — then listens again,
until you close the sheet. Tap anywhere while it speaks to cut in; a silence
just makes it keep listening; a real mic failure stops the loop instead of
retrying into the same wall.

Answers are translated for ears before they are spoken: code blocks become
"code omitted", links speak their text rather than their targets, tables are
skipped, and a very long answer is cut at a sentence with "the rest is on
screen" — because markdown is for eyes, and a minute of recited punctuation is
nobody's assistant. The full answer always remains in the chat.

Voice mode uses the streaming recognizer, which needs the microphone permission
(asked on first use); declining it leaves the dictation mic working as before,
since that one goes through the system dialog. If a phone has no recognizer or
no speech engine, the loop degrades to silent steps rather than hanging.

## 2.25.0 — 2026-07-28

### Suggestions come to chats
The same next-message chips the sessions conversation got: up to three grounded
suggestions at each turn boundary, filling the composer rather than sending,
stepping aside the moment you type or a new turn starts. Same generation, same
cache — a chat and a session are the same transcript wearing different UIs.

### The top-bar slot earns its keep
The space the settings gear vacated now holds controls for the thing you are
looking at. In a session: rename, fit the pane to the phone, interrupt (Esc),
kill. In a chat: rename, delete. Destructive ones confirm first.

### Settled agents show their conclusions
The work sheet's settled agents used to end on their last tool call ("last:
StructuredOutput" — technically true, useless). The workflow journal records
each agent's own summary of what it concluded, and that is what a settled row
now shows: "Traced the migration; sound." Live agents keep the live line.

## 2.24.0 — 2026-07-28

### Multi-select questions work
When huginn asks a pick-several question, the app now shows real checkboxes:
toggle what you want, then one **Answer** button submits the set. Nothing touches
the session until you answer, so a half-formed selection is never typed into the
pane — and if you had already toggled some options in tmux, the app starts from
that state and the host reconciles the difference rather than blindly re-toggling.

Under the hood the dialog takes a little dance (digits toggle, a review tab,
then submit), learned by driving a real one and watched all the way through: the
end-to-end test pre-toggled an option by hand in tmux, asked the app for a
different set, and the session recorded exactly that set.

Notification buttons stay single-select only — one tap cannot honestly express a
set, so a multi-select question's notification opens the app instead.

## 2.23.0 — 2026-07-28

### Accounts rotate themselves
The reason for keeping several Max accounts, finally automated: when the active
account's binding limit crosses ~95%, huginn switches to the saved account with
the most headroom and notifies you it did — push if the app is reachable,
Telegram otherwise. Decided and executed on the host, so it works with the phone
in a drawer.

It is deliberately conservative: no switch unless a candidate is meaningfully
fresher (not just less dead), a 30-minute cooldown so a misjudgment cannot
oscillate, an account with unknown headroom is never chosen, and running
sessions keep their account until they restart — the same rule manual switching
has always had. The toggle lives in Settings under the saved accounts, with the
last rotation shown beneath it.

## 2.22.1 — 2026-07-27

### Sessions is now the home screen
The app opens on Sessions instead of Chats — watching and steering running
sessions is what this app is for; chats keep their tab one tap away.

## 2.22.0 — 2026-07-27

### The app lock now actually locks
The toggle was on and nothing ever happened — no lock, no prompt. Two compounding
faults: the system-level prompt this was built on fails silently on this device,
and the failure path "failed open", unlocking before the first frame drew. An
invisible security feature is indistinguishable from a missing one. Rebuilt on the
Android library made to absorb exactly these per-device differences, and failure
now fails CLOSED: the lock screen stays, shows the reason, and offers retry.
There is also a **Lock now** button under the toggle — proof on demand, since the
normal trigger (a minute away) makes "is it even on?" unanswerable by looking.

### Dead workflows exorcised, round two
Ghost workflow rows survived in two more places: a finished workflow reporting
"4/4 agents done" still mirrored into the strip as if running (done is done — those
rows are dropped now), and the sessions list preview could headline a dead workflow
forever, because the terminal keeps those rows in its footer and the preview read
the footer. The work sheet also forgets settled agents after 45 minutes instead of
six hours — it answers "what is happening", not "what has happened since lunch".

## 2.21.0 — 2026-07-27

### Question popups actually pop up
When huginn asks a question through Claude Code's question tool, the app used to
show the raw tool call — `AskUserQuestion {"questions":[{"question":"…` — and no
buttons anywhere. The dialog's on-screen shape defeated the prompt detector three
ways at once: each option carries an indented description line, a rule sits inside
the list before the built-in choices, and a help footer sits underneath. All three
are now understood (pinned by tests against a live capture), so the question
appears as tappable buttons in both the Conversation and Screen tabs, answered
through the same fingerprint guard as every other prompt. Verified end to end
against a real dialog: parsed, answered "Blue" from the API, Claude confirmed.

In the transcript, the question renders as a proper card — header, question,
choices — and once answered it shows the chosen reply instead of the choices.
Raw JSON appears nowhere.

## 2.20.0 — 2026-07-27

### Suggested next messages
When a turn ends, the conversation offers up to three tappable suggestions for
your next message — grounded in what was just said, with the first one answering
any question huginn left hanging. Tapping one **fills the composer** rather than
sending: a suggestion is a draft, not a decision. They step aside for a live
permission prompt, disappear the moment you start typing or a new turn starts,
and are generated once per turn boundary by a small, caged model call on the host
(no tools, one turn, none of huginn's own instructions) — cached, so reopening a
conversation costs nothing.

### Stale workflows no longer haunt the strip
The terminal keeps workflow and board rows in its footer after a run finishes —
readable as history there, but mirrored into the work strip they claimed a
workflow was still running when it had long ended. Pane-derived rows now show
only while the session is actually working; background shells and agents are
unaffected, because their liveness is measured rather than read off a screen.

## 2.19.0 — 2026-07-27

### Tap the work strip to see the agents
The strip now opens into a sheet: the TUI's progress rows, the background shells
with elapsed times, and — the point — **each individual agent** behind "0/4 agents
done". Every agent shows whether it is working or settled, which workflow run it
belongs to, the task it was given (in the parent's own words), and the very last
thing it did, read live from its own transcript. Polling for this runs only while
the sheet is open.

### The strip stopped flapping
Two separate causes. The per-tool rows ("Running 2 shell commands · 4s…",
"Searching for 1 pattern…") turn over at tool speed, so the strip grew a line and
lost it again on repeat — they are now a single slot that updates its text in place
and never blinks out mid-turn. And the strip sometimes echoed lines of the
conversation itself: the TUI marks ordinary messages with a bullet the parser was
reading as a progress glyph, and old scroll text looked like status. Progress rows
now match only the real progress glyphs, and only in the bottom of the pane where
the status area actually lives.

### Sends that sat in the composer
Rarely, a message sent from the conversation tab landed in Claude's input box
without submitting — the text and the Enter arrived in one burst, which the TUI
occasionally reads as a paste, inserting the newline instead of submitting. huginn
now puts a beat between the text and the Enter, making it a distinct keypress
every time.

### Composer padding, take three
A couple of pixels of breathing room under the entry bubble (6dp) — the previous
fix removed the doubled inset but took the gap to nothing.

## 2.18.0 — 2026-07-27

### Background work is visible everywhere it was invisible
A session blocked on a twenty-minute build looked stalled from the conversation and
the list, with the truth only on the tmux screen. Now:

- **The sessions list says "background work"** (with a pulsing dot) instead of
  "waiting", and shows the longest-running command — "⚙ npm run build · 14m" — plus
  a count of any other shells and agents.
- **The conversation work strip stays up while background work runs**, even after
  the turn ends, listing each background shell with its elapsed time.
- **Workflows and fan-outs now show the way Claude Code itself shows them.** The
  strip lifts the TUI's own progress rows verbatim: "Waiting for 1 dynamic workflow
  to finish", "wave-3 · 0/4 agents done · 7m 39s · ↓ 562k tokens", "Running 2
  agents". The earlier version missed these entirely — the workflow-wait status has
  no "…" and lived outside the line the parser matched.

Detection is exact rather than guessed: a background shell counts only while a
process in that session still holds its output open, and only when the transcript
itself called that task background — a foreground command writes to the same place,
and counting it would show you the thing you were already watching.

### A killed session closes its own view
If a session exits while you are inside it, the app returns to the sessions list
with a note, instead of leaving you on a dead screen.

### The doubled gap under the composer is gone
The layout reserved the navigation-bar height twice — once by the scaffold, once by
the composer — which read as a thick dead band on phones with button navigation.
One owner per inset now.

### Also
Live typing coalesces faster (15ms window), and each background-task fact above
comes from a live capture rather than assumption: the wrapper argv, the workflow
rows, and the foreground-task trap were all measured on running sessions.

## 2.17.0 — 2026-07-27

### The conversation shows what Claude is doing, live
Right after sending a message the conversation went silent while Claude did its
opening thinking — all the life was on the Screen tab. A **work strip** now sits
above the composer showing exactly what Claude Code itself shows: "Gallivanting… ·
3m 15s · ↓ 10.0k tokens", read live off the pane's own status line. When that line
is not on screen, the strip falls back to what the transcript says is in flight —
the running tool and its argument, plus "· N subagents" while a fan-out or workflow
is underway. Tapping the strip jumps to the newest content.

### Live typing is faster, and now provably in order
Two changes. Keystrokes used to each ride their own request, fired independently —
which was not just slow but unordered: typed fast enough, "ls" could arrive "sl".
They now go through a single ordered queue that merges each burst into one request.
And the screen poll re-checks the pane every 130ms right after activity (decaying
to 450ms when idle) instead of a flat 700ms, so the echo of what you type comes
back at roughly keystroke speed.

### Unfolded, the open chat or session gets the width
The list pane narrowed from 348dp to 292dp — it is a picker, not a reading
surface — so the conversation or terminal alongside it takes the difference.

### Less dead space under the composer
The entry bubble's bottom padding no longer stacks on top of the system bar inset.

## 2.16.0 — 2026-07-27

### Following now locks on
Auto-scroll was still failing in sessions: the "new messages" pill appeared where a
scroll should have happened. The cause was structural — the app asked "are they at
the bottom?" at the moment content arrived, but by then the new content was already
laid out, so a reader who WAS at the bottom measured as scrolled-up. Following is now
a **latch**: reaching the bottom by any route locks it on, and only your own finger
dragging away breaks it. Scroll back down and it re-engages. Programmatic scrolling
can never be mistaken for you leaving, because it never involves a finger.

### Type straight into the terminal
The Screen view has a **Live** toggle on the key bar: the keyboard types into the
tmux pane keystroke by keystroke — backspace, Enter, pastes — instead of composing
in a bubble below. Arrow keys, Tab and Esc from a hardware keyboard go through too.
The compose bubble remains the default, because premeditated input is still most
input.

### Voice
Every composer — chats, session conversation, terminal — has a mic. It uses the
system speech dialog and appends what you said to the draft, so dictating a prompt
while walking works the way it does in any messaging app.

### Subagents and workflows are now visible units
A fan-out used to drown the conversation in interleaved subagent chatter with no way
to see any single delegated task as a whole. Consecutive subagent activity now folds
into one **Subagent** card: closed, it shows the task (in the parent's own words) and
a step count; open, the full play-by-play — thinking, tools, results — rendered like
the main thread. Workflow tool calls keep their named cards. Both conversation
surfaces, sessions and chats, share the rendering.

### Unfolded, the app becomes two panes
On a foldable phone's inner screen (or any window ≥700dp) the bottom bar becomes a rail and
the list screens become list-plus-detail: chats on the left, the open chat on the
right, same for sessions, with the selected row highlighted. Status and Settings keep
a readable measure instead of stretching. Folded, everything is exactly as before.

### Lock the app
Settings → Security can require fingerprint, face or the device PIN to open the app
after it has been away for a minute. Huginn is a hand on the homelab; an unlocked
phone handed to someone should not include it. Quick hops to another app and back do
not re-prompt. The toggle is disabled (and says why) on a phone with no screen lock.

### Fixed: "Fit anyway" kept coming back
Forcing a resize worked, and then the banner returned on the next poll anyway —
huginn kept reporting "blocked" merely because a client was attached, even though the
pane already fit. Blocked now means a resize is actually NEEDED and refused, so the
banner stays gone until the geometry genuinely diverges again.

### Chats wear their state
Working chats pulse and say "working"; queued messages show amber with a count; idle
chats show when they last spoke. The settings gear is gone from inside chats and
sessions — that slot is reserved for per-session controls to come.

## 2.15.0 — 2026-07-27

### Answer a session from the notification
A "needs you" alert used to say only that — something was waiting, with no hint what,
so the only possible response was to unlock the phone, find the app, find the session
and read it there. The question is right in the pane and the app already turns it into
buttons once you are inside; now it travels with the alert.

**The notification carries the question and its options as tappable buttons.** Tap
"2. No, tell Claude what to do differently" on the lock screen and that is what the
session receives. Both paths do it — a push, and the background check that finds a
transition on its own — so what you see does not depend on which noticed first.

### An answer cannot land on the wrong question
Worth spelling out, because this is where the feature could have done real damage. By
the time you tap, the session may have been answered in tmux, moved to a different
question, or gone back to an idle composer. Sending the digit regardless would type it
into whatever is there now, and in a Claude Code pane that is not a harmless
keystroke — it could accept a **different** prompt you never saw.

So each answer carries a fingerprint of the question it was offered for, and **huginn
refuses it if the pane no longer shows that same question.** The check happens on the
host in the same request, because nothing on the phone can hold the pane still between
reading it and typing into it. Moving the selection highlight does *not* invalidate an
answer — that changes nothing about what is being asked.

A tap always tells you what happened: the answer that was sent, or why it was refused.
An action button that silently does nothing is worse than no button.

### Also
Telegram now reports the question too, as a statement — "Asked: …" with the options
listed — so the fallback channel is as informative as the push. Two sessions waiting at
once no longer overwrite each other's notification, which previously meant the first
one's buttons silently vanished.

## 2.14.1 — 2026-07-27 (server-side only)

### Fixed: a push that worked left no trace
2.14.0 logged and counted push FAILURES but not successes, so two test pushes that
had genuinely been delivered showed "0 delivered" in Settings and produced no log
line — the only evidence was a 200 buried in the request log. For a feature whose
entire point is arriving while nobody is watching it arrive, "it worked" has to be at
least as visible as "it did not".

huginn now logs each delivery with the device it reached, keeps a running total, and
records when each phone was last pushed to. The total survives a handset being
pruned, since it is a record of what the host managed to deliver. No app update
needed — the count Settings was already trying to show now has something behind it.

## 2.14.0 — 2026-07-27

### Real push: huginn now reaches this phone in seconds, asleep or not
Firebase Cloud Messaging is wired up. High-priority FCM is the one transport Google
delivers straight into Doze, so an alert no longer waits for the ten-minute background
check — it arrives about as fast as any message on your phone.

The other two paths stay exactly as they were, because all three fail differently.
FCM needs Play Services, a network, and an app that has not been force-stopped. The
alarm needs none of those and gets there within ten minutes. Telegram needs neither
the app nor the phone to be reachable at all. **Push first, alarm underneath, Telegram
when nothing else got through.**

Settings → Background delivery now leads with whether push is working, and separates
two things worth separating: whether **huginn** can send, and whether **this phone**
has registered to receive. Those fail for different reasons, and a single "push: on"
would hide the second. There is a **Send a test push** button that goes the whole way
through Google rather than faking the last step.

### Telegram now steps aside on real delivery, not a guess
Previously the fallback was decided by whether the phone had checked in recently.
Now, when FCM accepts a message, that is evidence the app was actually reached, and
Telegram holds back on that basis instead. Set alerts to "always" in Settings if you
would rather have both regardless.

### Details worth knowing
Registration tokens are stored per installation rather than per token, because
Firebase reissues them after a reinstall or restore — keyed the other way, every
reinstall would leave a dead token behind to be retried forever. A token FCM reports
as **dead** is forgotten; any other failure is only counted, so an outage or a lapsed
credential can never quietly unregister a working phone.

Messages are data-only by design. A `notification` payload would be drawn by the
system without consulting the app, which is simpler but means the app never learns it
has already told you — and the ten-minute alarm would then repeat the same alert
later. This way one place decides what you have already seen.

## 2.13.0 — 2026-07-27

### Notifications that survive a sleeping phone
The honest problem with 2.12.0: the app's own notifications worked all day and
then stopped overnight. **Android's Doze mode was the cause**, and it defeats both
mechanisms the app had. WorkManager's periodic check is *deferred* while the device
is idle — it does not run and then catch up, it waits for the screen to come on. The
foreground service keeps its process alive but loses network access, so its
connection dies and every retry fails silently. Nothing reported a fault; it simply
went quiet. (The same is true of a self-hosted app store's six-hourly update check, for the same
reason.)

Three things changed, each fixing a different way it failed:

**A background check that fires while the phone is asleep.** Ten-minute alarms of
the one kind Doze honours, independent of the service, so they keep working when it
has been killed — and they restart it when they find it gone.

**Battery optimisation is now surfaced, and askable.** Without an allowlist entry
Android suspends this app's network while idle, so the check still fires but reaches
nothing — a failure that looks exactly like no check at all. Settings now says
plainly whether the app is exempt, with a button to ask. **This is the single
setting most likely to be why notifications were not arriving.**

**Silence now means failure.** The watching connection used to be a long poll,
where a socket killed by a network change was indistinguishable from one patiently
waiting — so the app went on believing it was watching for hours. huginn now sends
a keepalive every 25 seconds and the app gives up after 60, reconnecting at once
rather than after a two-minute backoff, and immediately when the network returns.

### Telegram is now a fallback rather than a duplicate
huginn records when your phone last checked in, so it can tell whether the app is
reachable. When it is, huginn stays quiet and lets the app notify you; when it is
not, Telegram carries the alert. Two notifications for one event teaches you to
dismiss both without reading, and then the one that mattered is gone too. Set it
back to "always" in Settings if you would rather have both.

### Background delivery, in Settings
A new section answers "is this actually working?" without guesswork: whether the app
is exempt from battery optimisation, when it last reached huginn, when the
background check last ran, and — from the host, which never sleeps — **when huginn
last heard from this phone and how many times it has checked in.** That last figure
is the one worth trusting. Lock the phone, leave it half an hour, and it will tell
you whether the vigil held.

### Fixed: short chats finished without telling you
A chat that started and finished between two observations was never seen running, so
its finish was never reported — measured on a run that took five seconds against a
ten-second check. Completed runs are now counted rather than inferred from an edge,
so a finish cannot fall through a gap. This also covers back-to-back runs, where a
queued message restarts a chat and it never appears to stop.

### Fixed: transitions during a gap were absorbed instead of reported
The comparison baseline was rebuilt from scratch each time the watcher started, so
anything that changed while it was down was quietly accepted as "how things have
always been" — and the watcher is most likely to have been killed exactly while the
phone was asleep. The baseline now persists, so a restart compares rather than
forgets. Installing a new version of the app also used to cancel its alarms
silently; it now re-arms itself.

### Still true
Real FCM push — the kind Google delivers straight to a sleeping phone — needs a
Firebase project created under your own Google account. Everything above is what
can be built without one, and it is close: the practical difference is seconds
versus up to ten minutes when the phone is deeply asleep.

## 2.12.0 — 2026-07-27

### Push notifications that arrive with the app closed
**huginn now messages you itself.** Turn on "Message me when a session needs me"
in Settings and the host watches its own state and reaches out over the Telegram
path this homelab already uses — so an alert arrives when your phone has been in a
pocket for two hours, with the app not running and no battery cost.

That is the difference from what shipped before: watching continuously is instant
but only lives as long as the app does, and the periodic check needs the app too.
Only the host can notice something while the phone is asleep.

It is deliberately quiet. It alerts on the **transition** into needing an answer,
never on a session that has simply been waiting a while; it stays silent about
whatever was already true when you switched it on; the same subject will not
repeat inside half an hour; and a send that fails is retried rather than swallowed.
A chat finishing is announced by name. There is a **Send a test** button, and
every message is logged on the host like every other alert it sends.

Real push to the app itself needs a Firebase project, which only you can create
under your own Google account — say the word and I will wire it up. Until then
this reaches the same phone by a route that already works.

## 2.11.1 — 2026-07-27

### Switching accounts now moves the identity too
With three accounts saved, switching swapped the credentials correctly but Claude
Code kept **naming the account you left**. Its identity — the email, org and rate
tier that `claude auth status` reports — lives in a different file from the
credentials, so moving the tokens alone left the two disagreeing.

The identity now travels with the tokens. Where a saved account has no identity
recorded yet, the stale one is **removed** rather than left in place, because
Claude Code re-derives it from the token the next time it runs, and no answer is
better than a confidently wrong one. Meanwhile the app reports the account by
asking the credentials themselves, so it never shows "not signed in" on a host
that is signed in.

Verified across all three accounts: each switch reports the right account
immediately, in the app and from the command line, and switching back restores
exactly what was there before.

## 2.11.0 — 2026-07-27

### Adding a second and third account actually adds them
The reason a second sign-in kept producing the account you already had: **the
authorize page uses whichever account your browser is already signed into.** Click
through it while signed in as one account and it authorizes that one, whatever you
intended. Nothing in the app could tell, so it saved what it was given and showed
you two rows that were one account.

Adding an account now asks which one you are adding, and:

- aims the sign-in page at that account,
- says up front that the browser's current session decides it, and that a private
  window or signing out of claude.ai is how to be sure,
- **asks the new token who it belongs to** and tells you the answer — so a
  duplicate or the wrong account is stated at the moment it happens, with a **Try
  again** button, rather than turning up later as a row that looks like an account
  you do not have.

Once three genuinely different accounts are saved, each row shows its own plan and
how much of its own week it has used, and switching picks the one with headroom.

## 2.10.1 — 2026-07-27

### Accounts are named by their own credentials
A saved account was labelled with whatever `claude auth status` reported at the
time, which describes the login that is **active** — so a profile could be filed
under the wrong person whenever those two reads disagreed. Nothing was lost (a
profile is keyed by its credentials, since 2.8.0), but the name could be wrong,
and a wrong name here is not cosmetic: it made the per-account headroom figures
describe an account other than the one named.

Each profile's name now comes from asking its own token who it belongs to, so it
cannot disagree with the credentials it labels.

That immediately surfaced something worth knowing on this host: **two saved
profiles were the same Claude account signed in twice.** They share one usage
limit, so switching between them gains nothing — which is the opposite of the
point. Settings now says so plainly instead of showing two rows that look like
two accounts, and marks any name it could not confirm.

## 2.10.0 — 2026-07-27

### Alerts in seconds, not fifteen minutes
**Watch continuously** in Settings keeps a live connection to huginn, so a session
waiting on an answer reaches you in seconds. Previously the only option was a
periodic check on Android's fifteen-minute floor, which is fine for "the disk is
filling" and useless for "Claude is asking you something".

The connection is a single request the host holds open until something an alert
depends on actually changes, so idling costs one parked connection rather than a
poll loop. What counts as a change is deliberately narrow: a session's state, a
chat starting or finishing, a message joining a queue. Panes repainting, token
counts and titles do **not** wake your phone.

Android requires an ongoing notification while this runs. That is the honest cost,
so it is made to earn its place: it shows what huginn is doing right now, sits on
the quietest channel the system allows, and carries a **Stop watching** action.
Watching resumes after a reboot, and turning it off restores the periodic check.

### Signing in happens in the app
Adding an account no longer sends you into a terminal session to paste a code. The
sign-in page opens in your browser and the code goes into a field in the app,
which reports what happened — including quoting the reason if the code is refused,
rather than whatever fragment the pane happened to end on.

## 2.9.0 — 2026-07-27

### Sending to a busy chat queues instead of failing
Typing into a chat that was still working used to dead-end with an error, while
the same thing typed into a session simply queued. Chats now behave the same way:
the message is held, shown in the conversation as **queued**, and delivered when
the current turn ends. Several waiting messages are delivered together as one
turn, which is what the interactive composer does. Pressing stop drops what is
waiting, because stop should not launch the next thing.

Messages queued before the daemon restarts are delivered on startup rather than
sitting unanswered.

### Sessions and chats are ordered by real recency
Sessions were sorted on tmux's session activity, which does not move when a pane
produces output — on sessions that had been busy for hours it read **eight hours
stale**, so the order was effectively frozen. They now sort on window activity,
which tracks output. Chats were already newest-first.

### Interrupt a session from the conversation
With nothing typed, a working session offers a stop button that sends Esc, the
same interrupt as at the keyboard. Previously that meant switching to the Screen
tab to find the key.

### A notification when a chat finishes
The background check now also notices a chat that was running and is not any
more, so a long answer you walked away from tells you it is done.

## 2.8.1 — 2026-07-27

### The model control names the version
"Opus" is no longer enough to know what you are talking to, since Claude Code can
be running Opus 5 or Opus 4.8. The control now reads **Opus 5**, **Opus 4.8**,
**Fable 5**, **Sonnet 4.6** and so on, everywhere the model appears.

The version was never actually missing: the pane's status line already says
"Opus 5" and the transcript carries a full model id. The label was collapsing both
to a family name. Ids are now formatted with their version by the host, so there
is one implementation of that rule rather than one per surface.

### And you can pick a specific version
The model menu is **discovered from the installed CLI** rather than hardcoded, so
it lists what that copy of Claude Code actually offers — currently Fable 5,
Opus 5, Opus 4.8, Sonnet 5, Sonnet 4.6, Haiku 4.5 — and follows a `claude update`
instead of going stale. Dated snapshots, `-fast` and `-v1` variants are left out
so the menu stays a menu, and a named variant cannot appear as a second,
indistinguishable entry. If discovery ever finds nothing, the family aliases,
which always work, are used instead.

## 2.8.0 — 2026-07-27

### Fixed: adding a second account could lose the first one
This one lost real data and is worth explaining. Saved logins were filed under
the email that `claude auth status` reported, while the credentials themselves
came from a separate read of the credentials file. Those are two different reads
of two different things, and any skew between them filed one account's secrets
under another account's name — which does not merely mislabel it, it **overwrites
that account's saved copy**. On this host it happened within minutes: two saved
profiles ended up holding the same login.

A profile is now identified by a fingerprint of its own credentials, so a wrong
label can only ever be a wrong label. Two logins cannot collide, and the label
corrects itself the next time that account is made active, when the host can be
asked authoritatively who it is. Existing profiles are migrated on startup and
duplicates left by the old scheme are collapsed.

**If an account has gone missing from your list, sign in to it once more** and it
will come back. Its stored copy was overwritten before this fix; nothing else was
affected, and the account itself was never touched.

### Adding and switching accounts is smoother
- The account you are using is snapshotted **before** a sign-in starts, so adding
  an account can no longer cost you the one you were on.
- Completing a sign-in retires the temporary `login` session by itself, instead of
  leaving it in your sessions list waiting at a prompt. A sign-in still in
  progress is left alone.
- Settings lists every account with the one in use marked, rather than hiding it,
  and the account in use cannot be forgotten out from under itself.
- Each row still shows how much of the week that account has used, so the choice
  is about headroom rather than guesswork.

## 2.7.1 — 2026-07-27

### Fixed: the effort control never showed the effort
It was meant to read as its current value all along, like the model and mode
chips do. Two things stopped it:

- A tail read of the transcript only reports fields whose records happen to fall
  inside it, and the app carried forward the model, mode and title but **not the
  effort** — so a couple of seconds after opening a session it reverted to null
  and the chip fell back to the word "Effort". Every session-level field is now
  carried forward, including cwd and last-activity.
- Effort was only picked up when an assistant turn stamped it, so a change made
  mid-turn would not show until that turn finished. `/effort` and `/model` are
  now read from the command itself, so the control reflects the change straight
  away, and a later turn still wins if it disagrees.

## 2.7.0 — 2026-07-27

Refinement pass.

- **Chats pick a model and effort too**, not just sessions, from a bar at the top
  of the chat. These apply to the next turn; a turn already running keeps what it
  started with, because the flags are fixed when it launches. Values outside the
  documented aliases and levels are rejected rather than passed to a spawn.
- **Chats are named by Claude**, using the same generated title a session gets,
  instead of the first sixty characters of whatever you typed.
- **The sessions list stays live** while you are looking at it, rather than
  waiting for a manual refresh.
- **The Screen tab tells the truth about scrollback.** It can now load pane
  history where history exists, and where it does not it says so: Claude Code
  runs on the terminal's alternate screen, which keeps no scrollback at all
  (every Claude pane reports zero history, while a shell pane reports hundreds).
  A "load earlier output" button there would have been a button that does
  nothing, so instead it points at the Conversation tab, which has the whole
  session.

## 2.6.0 — 2026-07-27

### The conversation follows new messages
It opened on the newest message but then stopped following, for four separate
reasons, all now fixed:

- The retained event window is **capped**, so on a long session the event count
  stops changing — and the follower was keyed on that count, so it went quiet
  exactly where it was needed most. It now keys on the transcript's byte offset,
  which keeps advancing.
- A **streaming** answer grows without adding an item, so token-by-token arrival
  moved nothing. It follows the text now.
- The item count ignored the "showing the most recent part" header, so it always
  aimed one item short of the end.
- "Near the bottom" was judged by item index against stale layout, which counted
  a message taller than the screen as at-the-bottom while you sat at its top.
  It is now measured from real geometry, and following scrolls to the end of the
  content rather than the top of the last message.

Scrolling up to read something older still stops the follow, as it should — and a
**New messages** button now appears when something arrives while you are up
there, so "not following" can never be mistaken for "nothing happened".

## 2.5.0 — 2026-07-27

### Fixed: slash commands looked like garbled messages you sent
Running a command like `/model fable` writes three separate records: a caveat
aimed at the model, the command wrapped in tags, and the command's output. All
three were rendered as things you had said, tag markup and all. Now the caveat is
dropped, the command shows as `/model fable`, and its output shows as a short
note with terminal colour codes stripped. A record that mixes plumbing with real
text keeps the real text, so a message can never be swallowed.

### Fixed: the model button did nothing visible
The model and mode came from the transcript, which reports what the **last
completed turn** used — so after changing the model, the control kept showing the
old one until the next turn happened. Both are now read from the session's status
line, which is current, and the change also appears in the conversation as the
command that ran.

### Notifications you can actually verify
- Settings now shows whether **Android** is allowing notifications, which is a
  separate question from whether the app wants to send them and the usual reason
  none arrive.
- **Allow** requests the permission, **System settings** opens the right page, and
  **Send a test** posts one through the same code path the real alerts use.
- The permission state is re-checked whenever the app comes back to the
  foreground, so turning it on in system settings is reflected immediately.

## 2.4.0 — 2026-07-27

### Multiple accounts, switchable when a plan runs out
- Settings lists every Claude login saved on huginn and switches between them
  with one tap. Each row shows its plan and **how much of the week it has used**,
  which is the thing you are actually deciding on.
- The account currently signed in is saved automatically, so an account you have
  used is always there to come back to. "Add account" runs the normal sign-in
  flow; "Forget" removes a saved copy from huginn without signing it out anywhere.
- Switching changes the login for the whole host. **Sessions already running keep
  the old account until they restart**; new runs use the new one. The app says so
  rather than implying otherwise, because Claude Code holds its token in memory
  and there is no way to move a live session.
- The account being left is snapshotted immediately before every switch, so a
  token refreshed since it was last saved cannot strand it.
- Saved credentials live beside the daemon's own data, 0600 inside a 0700
  directory, and are never sent to the phone: the app receives emails, plans and
  percentages only.

## 2.3.0 — 2026-07-27

### Fixed: follow-up messages vanished from a conversation
Sending a second message while Claude was still working showed nothing in the
Conversation tab, though it was plainly there in the Screen tab. A message typed
mid-turn is **queued** by Claude Code, and a queued message is written to the
transcript only as a queue record — it never becomes an ordinary message record,
even after it is delivered. The reader dropped those, so every follow-up was
invisible. They now appear, marked **queued** until they are picked up.

Machine text that Claude Code injects (background-task notifications, system
reminders) is shown as a one-line note instead of a message bubble, since it is
input to the model but nobody said it.

### Model, effort and mode, from the session
- A control bar on both session tabs sets the **model** and **effort** level, and
  cycles the **permission mode**.
- The current values are read back from the session's own transcript, so the bar
  shows what the session is actually on, not what the app last asked for.
- These send the same `/model` and `/effort` commands and the same Shift+Tab you
  would type by hand. It is a shortcut for keys, not a separate control channel.

### Moved
- **Plan usage and token counts now live on the Status tab**, with the rest of
  huginn's live state. Settings keeps the account.

## 2.2.0 — 2026-07-27

### Code is coloured now
- Code blocks in a conversation are syntax highlighted, and so are the commands
  on tool cards, which is where most of the code you actually read lives.
- Shell, Kotlin/Java/JS/Python-ish, JSON, config and **diffs** — a diff colours
  whole lines by their sign, so an Edit's result reads at a glance.
- Five restrained hues that sit inside the app's palette rather than a rainbow,
  with separate light and dark sets. The highlighter is a lexer, so a missed
  keyword only ever costs a colour: the text always renders whole.

### Plan usage, the same numbers as `/usage`
- Settings now shows the real plan utilization Claude reports, not just token
  volume: **current session**, **current week (all models)** and **current week
  (per model)**, each with a bar and a "resets in 3h 12m" countdown.
- The bar colours by headroom, since this is the number that actually stops work.
- Extra-usage credits appear only when that feature is switched on for the
  account, so a disabled 100%-used counter cannot alarm you for no reason.
- Read on the host with its own credentials; the app is handed percentages and
  reset times only, never a token.
- Token counts (exact) and the list-price dollar estimate (labelled) are still
  there, below the plan limits, under "Tokens".

## 2.1.0 — 2026-07-27

From using it: two fixes you asked for, and account + usage in Settings.

### Fixed
- **A conversation opens at the newest message.** It was landing at the very
  first message of the session. The auto-follow rule could never fire on a cold
  open, because with nothing laid out yet it read your position as "scrolled to
  the top" and decided not to move. It now jumps to the newest message on open,
  then follows new arrivals only while you are already at the bottom.
- **An unsent message stays put.** Type into a session or chat, navigate away,
  come back, and the text is still there — including after the app is killed.
  Drafts are kept per session and per chat, and the session's Conversation and
  Screen tabs share one draft, since they send to the same place.

### Claude account, in Settings
- Shows the account huginn is signed in as, its plan and org.
- **Sign in / switch account** starts the real interactive flow in a session
  called `login` and hands the sign-in URL straight to your browser (the pane
  hard-wraps that 450-character URL, which is impossible to copy on a phone).
  Paste the code back in the Screen tab.
- **Sign out** is there too, behind a confirmation that says what it really
  does: it signs out the whole host, so every session and every scheduled job
  stops working until someone signs back in.

### Usage, in Settings
- Tokens for today and the last 7 days, with the cache-read share.
- Token counts are exact. Dollar figures are list-price estimates that run high
  on a Max plan, and are labelled as a trend rather than a bill.
- Computed on the host and cached: it walks every transcript and takes about
  half a minute, so the app shows the cached number and refreshes behind it.

## 2.0.1 — 2026-07-27

Fixes from a review of the 2.0.0 changes, most of them in the pane-resize path.

- **A leased pane could be stranded at phone size permanently.** `window-size`
  is a per-window option, and the lease targeted "the session's current window".
  Opening or switching to another window (prefix+c) after a lease was taken left
  the original window at `manual` with every release path — expiry, leaving the
  screen, shutdown, and the startup sweep — silently missing it, because
  `list-sessions` only reports each session's *active* window. Leases now record
  the concrete window id and act on it, and the sweep enumerates every window.
  This was the exact failure the lease design existed to prevent.
- **Opening any session resized it**, even when the Screen tab was never opened,
  because the last session's geometry was never cleared.
- **"Fit anyway" was sticky.** It kept re-sending on every poll, renewing the
  lease indefinitely, so its 90-second expiry could never fire. It is now a
  single shot.
- **Polling no longer runs while the app is backgrounded**, so a backgrounded app
  can no longer hold a laptop's window at phone geometry.
- **Permission-prompt detection no longer fires on an ordinary numbered list.**
  An assistant answer ending in "1. … 2. … 3. …" matched every rule and produced
  fake buttons, and tapping one typed a digit into Claude's composer. Detection
  now requires the live selection caret and refuses a run with the composer
  below it.
- **The parked long poll costs far less on huginn**: one tmux process per tick
  instead of three, at a slower tick, measured against an idle baseline.
- **A dead socket no longer freezes the screen forever** — screen polls have a
  bounded read and call timeout, so the retry/backoff path can actually run.
- Transcript events are capped in memory instead of growing without limit, and a
  non-numeric `offset` is rejected rather than returning an undecodable response.

## 2.0.0 — 2026-07-27

A development pass on how sessions are shown. v1 rendered a tmux session by
scraping its screen; v2 reads the session's actual Claude Code transcript, and
keeps the pane for the things only a live pane can do.

### Sessions are a conversation now, not a screenshot

- Each session opens on **Conversation**, built from that session's own Claude
  Code transcript: assistant text, **thinking** (collapsed, expandable),
  tool calls folded together with their results, **subagent** output marked and
  indented, and **workflow** runs labelled with the workflow's name.
- The session list leads with Claude Code's **own generated title** for each
  session, plus the last couple of meaningful pane lines, so you can tell four
  sessions apart without opening any of them.
- Sessions can be renamed from the app.

### The Screen tab is a real character grid

- The pane is parsed into cells and drawn at exact cell metrics, so the glyphs
  Claude Code's interface is built from (box drawing, `●`, `❯`, `⏵⏵`, emoji) can
  no longer shift the columns after them. Borders line up.
- **The pane is resized to your phone.** With no client attached, tmux keeps a
  window at the size it was created (80x24), so v1 showed a laptop-shaped layout
  through a keyhole. The app now reports the geometry it can actually display and
  the server resizes the tmux window to match, so Claude Code re-wraps its own
  output to fit the phone. The resize is a lease that expires and is released on
  exit, on a crash, and on daemon restart, so a laptop attaching later is never
  left with a shrunken window. If another client is attached the resize is
  refused, with a "Fit anyway" override. (2.0.0 had a hole in this; see 2.0.1.)
- Pinch to zoom; the column count follows the text size.
- OSC 8 hyperlinks (which Claude Code wraps around file paths) are consumed
  instead of dumping raw URLs into the text.
- A block cursor, drawn hollow so it never hides the character under it.

### Permission prompts are buttons

- When a session asks a numbered question ("Do you want to proceed?"), the app
  detects it and offers the options as **tappable buttons**, in both the
  Conversation and Screen tabs. Answering no longer means hunting for a digit on
  a soft keyboard while the interface redraws.

### Notifications

- An optional background check notices when a session starts **waiting on you**
  and posts a notification; tapping it opens that session. It fires on the
  transition, not repeatedly, and needs the phone to be on the tailnet.

### Chats

- Answers render as **markdown**: real code blocks with a copy button, inline
  code, headings, lists and quotes, instead of one flat run of text.
- Chat history now comes from the transcript too, so a chat also shows thinking
  and tool results, not just the final answer.

### Under the hood

- The screen endpoint **long-polls**: the server holds the request until the
  screen actually changes. An idle session costs one parked connection instead of
  a capture every second, and a busy one updates as soon as it changes.
- Session state files now carry the Claude session id and transcript path,
  written by the `huginn-claude-title` hook.
- 71 automated tests (47 Kotlin, 24 for the daemon), including tests that decode
  real captured daemon responses so a wire-format change cannot pass unnoticed.

Same signing key as 1.0.0, so this updates in place.

## 1.0.0 — 2026-07-27

First release. Replaces driving huginn from a tmux session in Termux.

### Chats
- Headless Claude Code conversations that run on huginn in the working directory, streamed
  token by token over SSE.
- Two modes, chosen per chat: **Ask** has reasoning and memory-server recall but no
  tools (the CLI's `huginn -p`), **Act** also reads and writes files, runs
  commands and fetches the web (`huginn -y`).
- Transcripts and Claude session IDs live on the server, so a chat resumes with
  full context and survives the app being killed. Leaving a chat detaches the
  stream but never cancels the turn.
- Cost and duration are shown per turn.

### Sessions
- The real tmux sessions on huginn, the same list `huginn ls` prints.
- Each row carries the live state the Claude hooks record: working, needs you, or
  waiting.
- Create a session (opens Claude Code in the working directory, exactly like `cc`) or end one.

### Terminal
- Renders the pane with colour, and a key row for what a phone keyboard cannot
  send: Esc, Shift+Tab, arrows, Ctrl-C/D/L/R, PgUp/PgDn.

### Status
- Host health: uptime, load, disk, Claude Code version, memory-server reachability.

### Notes
- Tailnet only. `huginn-appd` binds huginn's Tailscale address and every request
  needs the bearer token from `/etc/huginn-appd/token`.
