# Huginn Desktop changelog

## 2.26.0

### Changed
- While you can see all of Huginn's window, whatever its size, the buddy tells you in there and no longer comes over the
  window. For a question it runs up to you, says which session asks, and that session's row in the list lights up. A
  press on the buddy opens it. What has finished waits there until you are at that screen.

### Fixed
- A message with a file goes with its file when you open something else before the file is up. In a session it went
  without it, in a chat it could be lost.
- A message that could not be sent after you had left its chat or session is in its box again, with its files, and that
  is said. Several are back in the order in which you wrote them, and one that is still on its way when you quit Huginn is
  in its box the next time.
- When a chat was deleted, or a session ended, before your message got there, the message is shown to you until you have
  read or copied it. It stood in a box that nobody could open, or in that of the next session with the same name.
- A message with the same words as an earlier one is no longer lost when it is refused or the connection breaks, and a
  short one is no longer called delivered because an earlier one has the same word in it.
- A message sent before the chat has loaded is no longer lost when the chat turns out to be at work.
- A new chat is no longer deleted when you leave it while its first message waits for a file.
- A chat that you open again shows the message you sent there just before, and its answer. An answer that ends while the
  connection is broken is shown in full.
- A chat no longer looks as if it were at work for good after its state could not be read once.
- Files and a page that you chose beside a `!command` stay for the next message, and a page chosen for the next message
  no longer goes with the one before.
- A message that waits while its session is renamed goes to it under its new name. It was not sent.
- The session you have open stays open when it gets another name, here or on another device. It could be said to have
  ended.
- What is half written goes along when you rename a session, also what you type while that is under way, and is not in
  the box of the next session with the old name.
- When a session gets a name that an older one had, what was left in the older one's box is shown to you. It came into
  this one's box, or was gone.
- A chat message whose run failed before Claude had it stands in the chat, with the reason. It was gone.
- At a shell, no line is typed behind one that still stands at the prompt after you rename the session.
- What you type while a refused message comes back is in the box at once, and a letter typed right before a click in the
  same box stays.
- A shortcut pressed right after Ctrl+K or the sheet of keys has been closed works. It did nothing.
- After choosing a file, Enter sends.
- A message that waits for the question whether to trust a folder says that a question is open, and one that waits for
  the transcript view, the agents view or an agent's own view to be closed says which is open.
- In a chat, a finished part of an answer stays on the screen. It vanished for as long as the next tool ran, and the list
  jumped. After a Stop, and when a run fails, all that was finished is kept.
- An open chat shows what is asked and answered in it on another device.
- An answer goes on by itself after the computer has slept, and once the server can be reached again, however long that
  took. Half of it could stand there until the next message.
- After a Stop over a connection that had died, half of the answer no longer stands in the chat twice for up to a minute.
- A chat that is deleted on another device says so, and no longer looks as if it were at work.
- In a chat with few rows or with long outputs, the rows keep their place when the chat grows.

## 2.25.1

### Changed
- About 180 more lines are in plain words. "Spawn" is now "Start them".
- A project's page says how many of its sessions are counted so far, and calls the cost "so far" until all are.
- Overview says which figures are for the whole session, and calls a refused call refused.
- The card of a permission shows Claude Code's own warning, where there is one.

### Fixed
- A press that began before a question's warning came up answers nothing.
- Escape no longer throws away a round you are writing. In the garden it leads back to where you came from.
- Starting Huginn again brings back a window you can type in.
- New round, Add an app, Other and Edit can be typed into at once, and Enter answers a question.
- After attaching a page, Enter sends. In the setup, Enter works in every step, and each page takes a press only after a
  moment.
- After Stop, the way back for an unsent message is in sight. A refused "Take back" is said at the message.
- A slash command stands in a chat once while it runs, and stays when it is sent a second time. So does a first message
  with a page whose run fails.
- A closed session no longer counts as selected, and questions about several sessions name them.
- The login in use shows the same usage as Status.
- A session named "enrol" or "enroll" opens instead of running the command of that name.

## 2.25.0

### Added
- A light look, like warm paper. The app is now light when your computer is; Settings > Appearance & behaviour >
  Theme changes that. The Screen tab and the garden stay dark.
- Text size from 85 to 150 %, in the same place or with Ctrl +, Ctrl - and Ctrl 0.
- The Overview of a session begins with its day as a picture: when it worked, when it waited for you, how many
  helpers it had. Then how much of the plan's week it used, what it cost at API prices, and its helpers. The rest is
  behind More. Needs huginn-appd 3.33.0.
- Every session and chat has a ⋮ button with all that can be done with it. The header has the same menu.
- Ctrl K finds pages, single settings, rounds and archived sessions, and what can be done with a session.
- A question says how long it waits, and what became of it when it is over. A waiting session's row shows its
  question.
- Messages that wait, from any device, stay visible and can be taken back.
- Setup works with the package alone, and says what it sets up.

### Changed
- What failed or is down has a cross instead of another dot.
- Permission cards show the end of a command and what is hidden, "Always allow" says what it allows, and plans are
  formatted and can be shown whole.
- What you type right after opening a chat, a dialog or Ctrl K goes where you meant it. You see where the keyboard
  is, arrows walk the lists, and Tab and Escape lead out of everything.
- Settings, failures and empty pages are in plain words, with the technical cause in the tip and the log. Settings
  are also found by their former names.
- The message box stands under the conversation, and tool output stays folded until you open it.
- The name, Ask/Act and the menu stay visible in narrow windows.
- Storage says which conversations are kept.
- Overview uses far less data, and says when it is still counting or its numbers are old.
- Interrupt leads to a question that waits instead of turning it down.
- A session at rest is "at rest", not "waiting", and ages in lists keep counting.
- Tables no longer break words. Wide ones scroll.

### Fixed
- The connection no longer gets stuck after a drop, with "that address answered, but not like huginn does", and a
  message is never sent a second time by itself (#84). One that did not go says why and comes back into the box.
- A click or a double click from before a question came up no longer answers it.
- If a session ends while you write to it, your text stays and can be copied. Nothing meant for it reaches another
  that has taken its name.
- A window appears at once at the start, and never two apps. A Huginn that hangs is reported.
- The Screen tab draws Claude's signs.
- Right-click menus offer what fits, and rows no longer move under the pointer.
- AltGr characters no longer trigger shortcuts, and shortcuts with + and 0 work on French, Czech, Swiss and Hungarian
  keyboards.
- Letters typed right before an arrow, Home, a deletion or a paste are no longer lost, and a message that comes back
  does not change what you are typing.
- A message sent just before you go to another view no longer stands in the box again, and you are told there if it
  did not go.
- Ctrl Z no longer brings words of another session, chat or scratchpad page into what you write. A half-written
  message is kept when you recall an older one and then switch session.
- A second Backspace right after a selection or an emoji deletes the right thing.
- The window no longer stands still while its settings are written.
- Changing text size or the window's size keeps the line you are reading, and the newest in sight at the end.
  Settings keep their place.
- Screen readers name the controls that had no name, and hear that a command failed.

## 2.24.1

### Fixed
- Right-clicking a session, a text field or selected text opens its menu again. In 2.24.0 it closed the app.

## 2.24.0

### Added
- The buddy tells you what waits, in place of this computer's notifications, once it may come out on the desktop: it
  climbs up from behind the taskbar and says who needs you and what the question is about, with the answers beside it.
  One comes after the other, whoever has waited longest first. "Later" is a quarter of an hour. News that needs
  nothing from you it only mentions. Where it cannot be seen, or is on a trip, one ordinary notification stands for
  all of it. Settings > Buddy > "Tells you who waits" turns that off.
- It calls when somebody waits for you: two notes in its own voice. Leave it, and it sinks down to its eyes; point at
  it, and it is back.
- After you have been away it holds up a sheet of paper with all that happened, and you choose what comes first.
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
- Soap bubbles round the buddy in place of menus and cards.
- One sky over all of the garden, with one sun or moon, and what is far off goes by more slowly than the land.
- The garden is there as you last saw it until it is painted anew.
- What is new in a house glows, in place of stars round it.
- What the buddy says is gone once you have had time to read it.
- In hide and seek no two bushes side by side are the same.
- An ordinary notification says what the question is about, and offers an answer only where all of both can be read.
  Otherwise it has "Show me", which opens the session.

### Fixed
- An answer from a notification that did not get through is told of again.
- Whoever came back to the garden while the buddy was at something else in the same house could be left standing
  before its door.

## 2.23.0

### Added
- A buddy: a small creature that lives on your server, the same one in both apps. It begins as an egg, and nothing runs
  for it until you hatch it. It says something now and then, grows up over about three months, and one day lays an egg
  of its own. Needs huginn-appd 3.31.0.
- It lives under the list. Press it to pet it; its menu has the rest: dress it, give it treats, keep it quiet. Now and
  then, and when a prompt has waited long, it comes out for a walk along the message box, and a press sends it home.
  Settings keeps it at home, hides its words, or hides it on this computer.
- Once you allow it, it also goes out onto your desktop while you work in other programs: along the taskbar, onto the
  edge of the window you use, and to you when a session waits. Windows, and Linux with X11.
- It shows how things are going: a work helmet while the server is short of room or cannot keep up, a worried look while
  tests fail, tired eyes as your plan runs out, and a sign while a session waits for you.
- A Garden view on the rail with its land, from the hills through the woods and the mountains to the sea. It has houses
  for the pictures, books, music and postcards that the buddy and its family make. Go in, and look at each work closely.
  The wheel and the arrow keys go along it.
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
- It purrs and hums, and its garden can be heard while you are in it. Settings turns that off.
- Save or share a picture of its garden, or its book: a PDF with everything it has made and its diary.
- Its words come from Claude, in very small calls on your plan. It thinks once a day, in one small call, and makes
  something small by itself at most once a week. When something comes in between, such as rain in your town, it thinks
  again what it does now, up to three times a day. Its nature has a say in what it does, and while it naps it may not
  feel like playing.
- A session that Claude Code stopped over its sign-in, as it does after an account switch, says so, and several of them
  are one notification. Needs huginn-appd 3.31.0.

### Changed
- Back to bottom also appears when a block you opened has pushed the newest message out of view.
- Send on the Screen tab still reaches a shell that is left there, as huginn-appd 3.31.0 refuses a message to one.

### Fixed
- A picture that loads late, or a block you open while a bar comes or goes, no longer moves what you read.
- What you type into a waiting message is no longer lost when an answer goes on, when you scroll away, when the session
  is renamed, or when saving fails, and its Save button stays in view. If it was sent or changed elsewhere meanwhile,
  the editor says so and keeps your words.
- Of several waiting messages that say the same, the one you edit is the one that is changed. Needs huginn-appd 3.31.0.
- While one waiting message is edited or deleted, the others no longer show twice or look delivered.
- After "Use" on a saved login the note says what becomes of running sessions. It said that they keep the old account.

## 2.22.0

### Changed
- A project's member rows look like session rows: the state dot, the member's name, and how long since it was last
  active. The ⋮ on each member row is gone: right-click a member for its menu, and hover the dot or the time for details.
- The Windows installer, the app and its JNA library are signed with a publicly trusted certificate (Microsoft's Artifact
  Signing service) and timestamped, so Windows names their publisher.

## 2.21.0

### Added
- Project members in the project tree have a right-click and a ⋮ menu: Open, Open in terminal, Rename…,
  Message…, Interrupt, Copy session name, Compact context, Restart, New task…, Ask to wrap up and Kill session.
- Rename… gives a project member a display name shown across the project views; the session's own name never
  changes.

### Changed
- A member's header has one ⋮, split into a part for the member and a part for the project, each headed with its
  name, instead of two identical ⋮ with different menus.

### Fixed
- An update no longer shows the installer's options page, whose ticks only ever counted on a first install; those
  options are in Settings.
- A project member that has not started yet no longer opens an empty session view.
- Opening a project member whose session name an ended member also had shows the live member.

## 2.20.1

### Fixed
- Scrolling up through a long conversation no longer jumps far back when earlier messages load
  while you scroll: you stay on the message you were reading, and each approach to the top loads
  one page of earlier messages instead of two.
- An open subagent card stays open when earlier messages load into it, and what you were reading in it
  stays in place.
- After jumping far back with the ruler, or back to the latest, no extra page of messages loads by itself.

## 2.20.0

### Changed
- The status line above the composer says one sentence ("Crafting response…", "Waiting for 4
  background agents to finish"); it no longer lists subsessions and does not open. It floats over
  the conversation's bottom edge and takes no room while the session is idle, so no empty band sits
  above the suggestions.
- A session's map loads in the background once its conversation is on screen; the Overview tab
  still loads at once when you open it first.
- Answers from the daemon are read and decoded off the UI thread, in the order they arrived.
- Start-up asks for the session list at once, beside the other first reads.

### Fixed
- The message box grows with your draft again while a request or question card sits above it.
- A new terminal frame no longer redraws an open conversation twice.
- Opening a project member whose session has ended no longer bounces between screens; its row says
  when it ended.
- A chat whose messages are gone no longer flashes the new-chat placeholder.
- Deleting a queued message, or saving it empty, no longer closes the app with an error when you
  click in its confirm.

## 2.19.0

### Changed
- The subsession strip at the top of a session stays one row: every agent's chip while they fit, one
  chip per run ("Run … · N running", tap it for that run's list) when they don't, and a sideways scroll
  with Main pinned when even that does not fit. Chips say the agent's own short description.

### Fixed
- Opening a session no longer shifts the conversation: the history loading bar sits in the session's
  header, and the subsession strip and the scroll ruler no longer take space from the conversation when
  they appear.
- A background agent's permission request with a long command no longer hides its Allow and Deny
  buttons above the composer: the cards scroll to them, and several requests and a question stack
  and scroll together.
- A ruler jump cut off by switching to an agent's stream no longer moves the conversation when its
  page arrives afterwards.
- Scrolling up through a conversation no longer stops at a single record larger than 64 MiB.

### Security
- Windows: JNA's native library ships signed beside the app's jars and is never unpacked into
  %TEMP%, so an application-control policy can no longer silently stop the lock check that ends a
  screen share.

## 2.18.0

Desktop 2.17.0 was never released: its changes ship here.

### Added
- Screen sharing with a session, see only. When a session asks to see your screen, a card says
  which session asks and shows its reason as a labelled line of the session's words; nothing is
  captured until you press Accept. With more than one screen, pick one on the card, each named by
  its place and size ("Left · 1920×1080"). The picked screen stays pinned for the whole share: while
  it is gone nothing is captured, and no other screen is ever taken instead. "Share screen" in a
  session's menu starts a share yourself.
- While this computer shares, an always-on-top bar "Sharing your screen with <session>" with Stop
  stays in view whatever the window does (hidden to the tray, minimized or covered). It is 38 dp
  tall for one share, never takes focus, and its Stop is a 32 dp click target. The app's tray
  and huginn core's tray carry "Stop sharing with <session>", and their tooltips say that sharing
  is on. Above every view, a banner with Stop shows each share from any of your devices. A Stop
  that does not reach huginn is sent again until it lands; a Decline or Stop pressed while an
  Accept is on its way wins.
- A watch sends the whole screen, captured at its full resolution on high-DPI displays and
  downscaled to at most 1568 px (about 1568 × 980 from a 2880 × 1800 screen, not the logical
  1152 × 720), only when a pixel changed and at most one frame every 3 s; a screenshot sends one
  frame. Frames go up through huginn core; the desktop holds no token.
- Quit, an update's install, or a capture that cannot go on stops the share. After a crash, the
  next start stops a live share of this computer that it is not capturing, and never resumes one.
- When huginn core's tray is not running, a request shows as the app's own notification while the
  window is not in front. It opens the window and never accepts anything.
- Windows and Linux X11. A Wayland session is refused with the reason on the card, also when apps
  run through XWayland; with no screen to capture the card says "No screen to share".
- Locking this computer (Win+L, an idle lock, or an X11 screen locker) ends every share it is
  capturing, as Stop does; unlocking resumes nothing, and a request that came meanwhile waits on its
  card. A UAC prompt is not a lock: the share goes on, its frames black.
- A page note takes images and files: paste one (Ctrl/Cmd+V with an image on the clipboard) or use
  the Attach control. It uploads to huginn at once, by the same route and limits as chat
  attachments, and the note gets a readable `[Image: name at path — view it with the Read tool.]`
  line at the cursor, not a rendered picture. While it uploads the editor shows "Uploading name…"
  with Cancel; a failure, a cancel, or leaving the page leaves the note as it was and says why.
- A side question asked with `/btw` in a session shows as a card at the bottom of the Conversation
  tab while it is open: the question, the answer as far as the terminal shows it ("The rest is on
  the Screen tab" when cut), and Dismiss, which closes it on the session. The card goes when the
  side question closes. Needs huginn-appd 3.27.0.
- Earlier messages load by themselves as you scroll up, and what you were reading stays where it
  was; a thin line shows at the top while they load; if a page fails, a quiet Retry line replaces
  the old "Load earlier messages". A picked agent's stream loads the same way, however long the
  agent ran, and keeps the rows you scrolled to while it works.
- Your messages are marked on a ruler in place of the conversation's scroll bar, loaded or not; on
  a long session it shows your latest messages spaced to hover, follows the conversation as you
  scroll, and the wheel or a drag goes back for more without moving the conversation. A band shows
  where you are; drag it to scroll the conversation. Hover a mark for its first words; a click
  jumps to the message. After a jump,
  scrolling down loads later messages by itself as scrolling up does earlier ones, and "Jump to
  latest" goes back to the newest. A jump that cannot show its message says so in a quiet line.

### Changed
- On a narrow window the message box stays one line tall with the attach clip inside it (centred
  while it is one line, top left once it grows), and Interrupt and Send become one control that
  shows icons below 560 dp, with Interrupt moving into the box below 360 dp; the sessions list
  folds away by itself when the window is too narrow for it plus a usable conversation, and the
  "<" button still opens it by hand.
- A waiting Claude Code update is no longer shown on the sessions list. The session's Overview tab
  has one quiet line, which says the update happens on its own only when it will, and otherwise
  points to its "Restart now" button; on the Projects page, Restart now on a session open in a
  terminal asks first and shows what happened.

### Fixed
- A message sent while a session was working showed twice in the conversation, once as "queued" and
  once with Edit and Delete; it now shows once, with its Edit and Delete.
- A queued message deleted or edited from another client, or before a restart, no longer stays in
  the conversation as queued. Needs huginn-appd 3.27.0.

Screen sharing needs huginn-appd 3.26.0 or newer; with an older daemon nothing changes. Carries
huginn core 2.18.0.

## 2.16.0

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

Carries huginn core 2.16.0.

## 2.15.0

### Added
- Settings, Updates & diagnostics, Server storage: the server's disk, what the daily cleanup
  removed, and what could be freed with your approval, including old transcripts (delete or
  compress). Review with Claude opens a session that suggests what to delete.

### Fixed
- Chat: a link written in bold or italics opens; it used to take in the closing stars and fail.

Needs huginn-appd 3.23.0 or newer. Carries huginn core 2.15.0.

## 2.14.0

### Added
- Settings, Pair a phone: shows a QR code the Huginn phone app scans to connect, with the code
  written out, the server's addresses and a countdown. A code lasts ten minutes and works once.
- Messages still queued in a session or a chat can be edited or deleted before Claude takes them.
- Settings, saved logins: reset times for the weekly and 5-hour windows, how old the reading is,
  token expiry and when each login was last active.

### Fixed
- The context card counted against the model's whole window when the session compacts earlier. It
  now counts against the session's compaction point and names the model window beside it.

Needs huginn-appd 3.22.0 or newer for the new features. Carries huginn core 2.14.0.

## 2.13.1

### Fixed
- Windows: after an update, huginn core could open a console window showing its log that did not
  go away, and closing it stopped the core. The core now starts with no window. Carries huginn
  core 2.13.1.

## 2.13.0

### Added
- When a session's background agent asks for permission to run something, the session shows a
  card with the agent, everything it asked for and Allow / Deny. The whole request is shown,
  hidden characters spelled out, and Allow waits until it has been scrolled to its end. The
  sessions list marks the row
  "agent asks". An unanswered request is declined automatically after 10 minutes, and the card
  says when. Needs huginn-appd 3.20.0 or newer.

## 2.12.0

### Added
- The model menus show models that a newer Claude Code offers but the server's installed one does
  not, greyed and not pickable, with the version they need (for example "Fable 5.3 · needs Claude
  Code 2.1.330"). Needs huginn-appd 3.19.3 or newer.

### Fixed
- A session's model menu now picks up a model the server gained after the app started. The list was
  fetched once per run, so a new model appeared only after a restart. It is refreshed on every
  session switch and every five minutes.

## 2.11.0

### Added
- A session launched before the last server update carries a small "restart to update" mark (its tip
  names the Claude Code versions when they differ), and the session menu has "Restart to pick up
  updates": the server restarts Claude Code in place at a safe point and resumes the conversation.
  While it is held the row says "restart queued" with the reason; while it runs the row shows the
  starting state. When somebody is attached to the session the menu asks once before forcing it.

### Fixed
- The project page draws the last dashboard it had for a project at once, with its "as of" line, and
  refreshes it in place; the dashboards are kept across navigation and relaunches (a small per-project
  cache under the settings directory). "Nothing to show yet." is only for a project that never had one.
- Notification links (`huginn://`) open the app on Linux desktops xdg-utils does not know (Hyprland and
  other bare compositors). The per-user menu entry's Exec is the bare launcher path instead of a quoted
  one, which xdg-open could not run and handed to the browser. At launch the app checks what xdg-mime
  resolves, repairs the entry and the default, and says on Settings > Notifications when a link still
  would not open it.

## 2.10.1

### Fixed
- The Projects list scrolls when its projects and members run past the bottom of the window, with a
  scrollbar, and its header and "+ New" stay at the top.
- A new session's conversation appears within a few seconds of its first prompt instead of up to a
  minute later: while Claude Code is running in a session with no transcript yet, the app asks again
  every 2.5 s. A plain shell is still asked less and less often.
- The New session dialog's Recent list is as wide as the directory field and shortens a long path in
  the middle, keeping its last folders, so two directories under one project no longer read the same;
  hovering a shortened row shows the whole path.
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

## 2.10.0

### Added
- New session takes a starting directory, with a Recent dropdown of the directories recent sessions
  used; empty means the server default. A directory the server does not have keeps the dialog open
  with the reason.
- Claude can ask for a new session (its `start_session` tool): the card shows the directory, the
  prompt as written, who asked and when the request lapses, with the suggested name editable; Start
  creates it and the sessions list refreshes, Decline tells Claude why. Chats draw the card too, fed
  by the stream's `questions` frames.
- A message starting with `!` in a session runs as a Claude Code shell command: the field takes the
  attention tint with a one-line hint and the send is flagged, so the server types the `!` itself.
  The server's refusals (a multi-line command, a `!` message sent as text) are shown.
- Projects: a roster change the lead proposes for a running project shows as a card with the added,
  removed and re-roled roles, Approve and Decline; members can be added (role, task, optional model,
  effort, directory), re-roled, or asked to wrap up, and one asked reads "winding down".

### Security
- Approve and Decline on a roster change send the change's content token with the rev, so a proposal
  the lead rewrote after the card was drawn is refused and redrawn rather than approved.
- The new-session card wraps the prompt inside the card (no sideways scroll), spells out control and
  bidi characters, collapses a run of three or more spaces to a visible gap, and says the prompt's
  lines and characters beside Start, so no part of a Claude-written prompt can sit off-screen. The
  prompt sent is unchanged.
- The roster-change card shows, for every added role, its mode, directory, model and the whole first
  prompt, and for every re-roled role the whole new task — the same wrapped block as the new-session
  card, with hidden characters spelled out and the size as sent, nothing clipped to a line. Approve is
  disabled when the card has no text to show for a role.
- The display copy of a prompt marks the word joiner and every other format character, not only the
  bidi and zero-width marks.
- The prompt blocks on the new-session and roster-change cards show "↓ more" while there is text
  below their fold, and Start / Approve stay disabled, with the reason beside them, until every block
  has been scrolled to its end. The display copy treats every space-like character (no-break, figure,
  Braille and ideographic blanks included) as a gap, folds a run of two or more blank lines into one
  line that says how many, and the counts say how many lines are blank. The text sent is unchanged.
- Start on the new-session card sends `start: true` with the question's id, the shape the server
  now requires before it creates anything; an answer without it is refused with "update the app"
  and the request stays on the card. A toast about a waiting session request has no Start or Decline
  button: it opens the session, where the card shows the whole prompt.

## 2.9.2

### Fixed
- The update notice shows above whichever list the window opens on (Chats, Sessions, Projects or
  Pages), not only Chats and Sessions, and stays up while the four-hourly re-check runs instead of
  blinking out until it finishes.
- Opening a project shows its last dashboard at once and fetches the new one immediately, instead of
  "Nothing to show yet." until the next poll.
- A project's "x of y working" line is counted from the member rows shown under it, so the header
  and the rows agree.

## 2.9.1

### Changed
- Install and restart shows an "Installing" screen with a progress bar until the app closes, and
  ignores a second click, instead of freezing the window while the update unpacks.
- The first start after an update says "Finishing the update" while huginn core restarts onto the new
  version, with a progress bar, instead of an unexplained "Connecting to huginn core…".

### Fixed
- Installing an update that is already in place counts as installed, not an error.

## 2.9.0

### Added
- Files Claude sends you show in the conversation: an image inline (click for full size), any other
  file as a card with its name and size, with Download (to your Downloads folder, never overwriting)
  and Open (in the system's default app). Anything that would run when opened, such as an installer or
  a script, is download-only. Needs huginn-appd 3.16.0.

### Security
- Open is offered only for documents, text, images, audio and video; every other type a file Claude
  sends is download-only. On Windows, downloaded and opened copies are marked as coming from the
  internet, so Windows applies its usual protections.

## 2.8.1

### Changed
- The fast chip shows the state you asked for, faded, with "next turn" until the session takes it,
  instead of reading as if the click did nothing.
- The Screen tab's dot no longer shows while the question card is up in the Conversation tab.

### Fixed
- A photo attached to a message now shows on every device, not only the one that sent it. A photo
  whose download was interrupted (its row scrolled away or was replaced as the message was delivered)
  left that photo stuck as "photo attached" until the app restarted, and a passing network error was
  remembered as if the file were gone.
- Every photo in a message shows, not only the first; one still loading keeps its place.
- Linux: the app comes back by itself after installing an update. The relaunch now runs as its own
  user service instead of a child of the app, and leaves a log (`huginn-relaunch.log`) beside the
  app's own.
- The app no longer comes up unlinked from huginn core when it starts while the core is restarting
  (as it does right after an update): it waits for the core instead of falling back to a link of its
  own that it no longer has a token for.
- The update card's buttons move to the next line when the list pane is narrow, instead of squeezing
  "Don't remind me" and "Later" into a column of letters.
- In a narrow list pane: a session's "ctx" badge is no longer cut off by its title, the Sessions
  header's "+ New" no longer wraps, and a project member's name is no longer pushed out by its status.
- A page in the Pages list is deleted from a trash icon rather than a "Delete" word on every row, which
  left the page names little room.
- A project lead reads "lead", not "lead (lead)".
- A half-answered question is kept when you switch to another session and back, not only when you
  switch tabs within one.
- A mouse-wheel tick at the bottom of a conversation while an answer streams no longer stops it
  following the newest text.

## 2.8.0

### Added
- A session's Conversation tab shows a compact question card again for a request the server has
  bound: a multi-part ask stepped one question at a time, options with explanations and previews,
  a multi-select checklist, an Other… line, Yes / Always allow / No with a note for a permission,
  the plan text with Yes / No, tell Claude what to change for a plan. The one-line bar stays for
  everything else; nothing is drawn over the Screen tab.

### Changed
- Notification buttons never offer the dialog's own "Type something." or "Chat about this" rows.

### Fixed
- A question card scrolls within its own height now, so a tall question's lower options and its own
  answer buttons stay reachable instead of running off the bottom.
- A half-answered question is kept when you switch tabs within a session, rather than cleared.

## 2.7.0

### Added
- A notice when a verified update is ready: a card at the top of the session and chat lists with
  Install and restart, Later and Don't remind me, a dot on Settings and an Update ready row in the
  tray menu. Later lasts until the next launch; Don't remind me covers that version only.
- Settings > Updates & diagnostics: Tell me when an update is ready, and a Remind me line while
  a version is silenced.
- Open in terminal on session rows and project member rows, right after Open, and in the palette
  as Open <session> in terminal for the open session.
- Settings > Appearance & behaviour > Terminal: Auto or one of the terminals found on this
  computer.
- The context meter in a session's header opens a card: tokens used of the window, the model,
  effort and fast mode, and Claude Code's own `/context` table as a bar and rows, with when it was
  taken and a Refresh that asks the session for a new one at its next idle moment.
- A fast-mode chip beside the model and effort pickers; turning it on notes that auto mode turns
  off while fast is on. Disabled with Claude Code's reason when the session cannot use it.
- A chat's options row offers fast mode: host default, fast or normal speed.
- Settings > Chats & sessions: Fast mode by default for new sessions, kept on the server.

### Changed
- On Windows, Open in terminal prefers Windows Terminal, then PowerShell 7, then Windows
  PowerShell; the menu says Open in PowerShell only when PowerShell is what opens.
- On Linux, the Terminal setting comes before $TERMINAL in the terminal order.
- One Back to bottom pill floats over a conversation while you are scrolled up, reading New
  messages once something has arrived below; it no longer takes a row of its own under the list.

### Fixed
- Loading earlier messages no longer raises New messages or scrolls the conversation to its end.

## 2.6.7

Carries core 2.6.7.

### Security
- A second launch hands its link only to a running Huginn Desktop that proves it holds this
  account's instance secret. Anything else on the recorded port is told nothing, and the launch
  starts the app instead of exiting. Next to an app from before this version, a launch opens a
  second window until that one is quit.
- An image that declares more than 100 megapixels is not decoded; its path is shown in its place.
- Purging the Debian package runs nothing in another account's home with root's terminal or
  environment.

### Fixed
- Open in terminal works on Arch and other Linux systems, not only Debian and Ubuntu. It uses
  `$TERMINAL` or xdg-terminal-exec, then the usual terminals, and when none is found it says which it
  tried and copies the command.
- A conversation stays on its newest message when the work strip, suggestions or a taller composer
  appear under it, or the window is resized. Once you scroll up, by wheel, drag or scrollbar, nothing
  pulls you back down.
- Every setting Settings search finds is on the page it opens. Through huginn core, Host & sign-in
  shows the token, saved logins, adding a login and Run setup again; Chats & sessions has Projects
  and Apps; Updates & diagnostics has Check for updates, and a huginn core row replaces CLI sync.
- Settings search no longer offers settings hidden behind a switch that is off.
- An answer with a very long run of path-like punctuation no longer freezes the window when its chat
  is opened or while it streams.

### Changed
- Settings pages say where each setting is kept: on huginn for every app, by huginn core on this
  computer, or by this app.

## 2.6.6

Carries core 2.6.6.

### Security
- On Windows, the downloaded installer is checked against its published hash again right before it
  starts, not only when it was downloaded.

## 2.6.4

Carries core 2.6.4.

### Fixed
- Opening a session shows its history first; the agent strip and the map follow it.
- Opening a chat reads its conversation and its details together.
- Away from the Screen tab, a busy session's pane is read at most once a second instead of several
  times a second, so the work line and a question card can take up to a second to update.
- An idle session's agent strip refreshes when the session starts working again, or once a minute.

## 2.6.3

Carries core 2.6.3.

### Fixed
- huginn core learns at once which session you are looking at, and stops holding back its alerts
  when the app quits.
- Setup records each check on the step it checked, and the step rail waits while a check runs.
- Batch kill and wrap up finish past a refusal and name each one.
- A project dashboard is never shown under another project.
- Telegram fallback resumes promptly when notifications are turned off or stop working.
- A downloaded update stays installable when a later check fails.
- Coming back to a page or session notes whose save is in flight shows what you typed; a page whose
  rename was refused keeps saving.
- Backspace in live typing deletes a whole emoji.
- Dependencies: Gradle 9.8.1, core-ktx 1.19.1, Firebase BoM 35.0.2.

## 2.6.2

Carries core 2.6.2.

### Added
- **The Apps page names the device that saved an address that does not answer**, and can forget
  the address. The desktop sends its computer name with the addresses it saves.

### Security
- **A `huginn://` answer or undo link acts only with the nonce of the notification that offered
  it**, within five minutes. Any other link, from a web page or another program, opens the
  session instead.
- The app proves the daemon on a loopback address before sending the token.
- Settings, their salvage copy and the single-instance lock are created owner-only, and the
  config folder is private on Linux.
- Local AI on Windows hands the token to the elevated step instead of writing it into ProgramData
  unelevated.
- An acknowledge or open link withdraws a notice only with that notification's nonce.
- The browser opens only http(s) addresses, the sign-in address included, and the command palette
  lists only the apps the Apps page can open.
- The single-instance hand-off reads a short, bounded line per connection, so an idle local
  connection cannot stall the next launch.
- Purging the `.deb` cleans each home as its owner and follows no link.
- A plain HTTP answer from a daemon the app has already proved, or on a loopback address, is
  reported as an interception, not as an old daemon.
- An app's address is judged as a browser will read it, after percent-decoding and every IPv4
  spelling, so a public host cannot pass as a local name.
- A loopback address is decided by the parser that dials it, and a port must be ASCII digits.
- Server-sent event lines and frames are capped at 1 MiB, the terminal view clamps the pane width
  and colours the daemon sends, and wrapped message blocks are folded in one linear pass.
- An archived session's resume command is offered for copying only in the form the daemon builds
  it, so a pasted command can only resume the conversation.

### Fixed
- **The first launch after an install, a reinstall or an update re-maximizes the window once**,
  which clears the garbled or black areas some displays showed until the window was resized by
  hand. Repainting alone, as in 2.6.1, did not clear them.

## 2.6.1

Carries core 2.6.1.

### Added
- `HUGINN_RENDER_API` (for example `OPENGL` or `SOFTWARE`) picks the renderer for a display that
  draws the window wrongly. The log records the renderer, scale and size at start.

### Changed
- **Long blocks fold.** A paste, a message from another session, a subagent's report and the
  summary written after a compaction each show as a card with a label and the first line. Click
  to open it.
- **Leaving a chat you never wrote in deletes it.** A chat with an unsent draft is kept.
- The Sessions list counts projects ("in 2 projects"), not the sessions inside them.

### Fixed
- **The window repaints itself in the first seconds after it opens**, to clear the garbled or
  black areas some displays showed after an install or update until the window was resized.
- Pasted text no longer shows its `<pasted_content>` tags.
- A session's time is its last message or tool call, not the last time its screen redrew. The
  tooltip reads "Last activity".

## 2.6.0

Carries core 2.6.0.

### Changed
- **No built-in server addresses.** A fresh install starts with none; an upgrade keeps the address
  it was using and adds nothing.
- The local-AI manager, shim and runner are downloaded from the newest `cli-v` release instead of
  the default branch.
- Alert copy names "your other devices" or "huginn's alert relay" instead of one messaging service.
  Ask mode is described as it is: it reads files and the web and changes nothing.

## 2.5.10

Carries core 2.5.10.

### Fixed
- **Setup no longer opens on every launch** when huginn core carries the app. The app's own address
  list stays empty in that case, which read as a first run until all seven steps were done.
- **Setup's address step shows huginn core's current address.** After a re-pairing it showed the
  old one beside the new one.
- **The Mode button reads "Accept edits", "Plan", "Bypass permissions"**, not "AcceptEdits".

## 2.5.9

Carries core 2.5.9. Desktop 2.5.8 was never released: its changes ship here.

### Security
- **On Windows, the local-AI files under `C:\ProgramData\huginn-local`, including the copy of
  huginn's token, were readable by every account on the PC**, and any account could add files
  beside a model server that runs as LocalSystem. Setting local AI up (or updating it) now locks the
  folder to SYSTEM, the Administrators and you. huginn core locks the token copy each time it hands
  it over. See core 2.5.9.

From a test setup run on Windows:

### Changed
- **One icon, and a clear way back.** Where huginn core is installed, this app never shows
  its own older tray icon. Hiding core's icon ("Hide this icon") used to bring that one up in its
  place. **Settings > Appearance & behaviour > Tray icon** now shows or hides core's icon at once.
  Hidden, it comes back at the next sign-in or from that switch. With it hidden, closing the window
  quits Huginn (huginn core keeps running), and the Close to tray row says so.

## 2.5.7

Carries core 2.5.7. From a test setup run on Windows.

### Changed
- **One tray icon, one menu.** While huginn core's tray icon is there, it carries this app's
  Close to tray and Quit Huginn, and this app shows no icon of its own. **Close to tray now works
  with it:** closing the window hides it, and the tray's Open Huginn brings it back. Before, closing
  always quit while the core's tray was attached. The app's own icon still appears wherever the core
  has no tray.

### Fixed
- **Setup's list says "downloaded; turning on the services" once the downloads are in,** instead of
  the manager's own notes ("note: the front door answers without the key…"). The card keeps the
  manager's lines.
- **The local-AI card's Details can be hidden again** ("Hide details").

## 2.5.6

Carries core 2.5.6. From a test setup run on Windows.

### Changed
- **Local AI can finish in the background while setup carries on.** A model download can
  take a long while, more so on a bigger machine. Once it starts, the step offers **Continue setup**,
  and says you can go on now or wait and watch it. The card shows one bar for the whole install,
  with how much is done, how fast and about how long is left (`1240 of 2568 MB, 2.3 MB/s, about
  10 min left`). The step's line in the list shows the same, and the finish screen says when local
  AI is still setting up and that it carries on after setup closes.

### Fixed
- **Setup's local-AI step says "setting up" while it downloads, with the latest progress,** instead
  of "checked, waiting on you" and "read the plan, then Download" for the whole download. The tally
  reads "1 still setting up". When the install ends, the step reads what the machine says: serving,
  or the manager's last line if it did not finish. That happens even if you have moved on or closed
  setup.
- **The "This computer" step follows its switch.** Turning "Available to huginn" off left the step
  reading "Waiting for work" and counted as set up. It now reads skipped, and passes again once the
  machine enrols.
- **The lock-screen rule is said once.** The switch's own line already says the machine drops to
  Look while locked. The note under it now adds only what the switch does not say: on Windows, a
  remote-desktop session counts as someone being there.
- **Settings' local-AI card says it is setting up while it runs,** and that it carries on if you
  leave the page. It used to show "Working…" over the text about checking the plan.

## 2.5.5

Carries core 2.5.5. From a test setup run on Windows.

### Fixed
- **The first launch opens maximized, the way Windows snaps a window,** not as a window bigger
  than the screen. On a laptop the default size put the title bar, with its minimize and close
  buttons, off the top edge. A window that would fill its screen opens maximized as well, and
  sizes are measured against the area above the taskbar.
- **A mistyped address no longer ends up in huginn core's address book.** The address step added
  each address it was given, so a typo it refused stayed beside the corrected one and was handed
  to the core. A new address now replaces the one in use.
- **Settings > Host says "Remove 192.168.1.20:8787",** not "Remove huginn", which read like
  uninstalling.
- **Settings > Privacy & security describes the token the core keeps,** not this app's settings
  file, and says that removing access unpairs huginn core.

### Changed
- **Local AI in setup has one way in.** "Show the plan" puts the plan, with its Download button,
  on the card. The card no longer has a second "Set up local AI…" button beside it.
- **Once local AI is serving, the manager's log folds away behind Details.** Its guardrail notes
  read as warnings at the end of a successful setup.
- **Notifications say how they arrive in plain words** ("Windows notifications"), with the
  backend's own name kept in the summary.

## 2.5.4

Carries core 2.5.4. From a test setup run on Windows.

### Fixed
- **Clicking setup's test notification no longer opens an empty "Untitled - not found" chat.**
  Windows keeps the toast in the Action Center after setup withdraws it. A click now only brings
  the window up.
- **The local-AI step stops offering a download once it is serving.** The note under the card
  ("can serve, 2568 MB to download") stayed after the step had passed. A note is cleared as soon
  as the card or a re-check settles its step.
- **No empty administrator windows during setup.** The elevated local-AI and core-install steps
  run hidden; their output already shows in the card. A click on the visible console used to
  pause the install in QuickEdit's "Select" mode.
- **The card's log keeps one line per download** and updates it, instead of a line every 10%.
- **Settings > Privacy & security reads "token kept by huginn core"** while the core carries the
  link, not "no token saved".

### Changed
- **The address step has one Check button,** the step's own. The field had a second one that did
  the same thing.
- **The token step says where the token comes from once,** not in the step and again under the
  field.
- **"This computer" asks for a folder only under Work,** the one scope that uses it, and no longer
  repeats the claude path from step 3.
- **Settings > Host shows Pin and "Switch addresses automatically" only when huginn core has more
  than one address.** Both choose between addresses.

## 2.5.3

Carries core 2.5.3. From test setup runs on Windows.

### Changed
- **Setup re-checks what it shows.**
  - Each time it opens, moves to another step, or the app moves onto huginn core (or the device
    enrols), every step that can be read without a question is read again and the list is
    corrected. That covers huginn core holding the token, the device enrolled, local AI serving and
    the window opening at sign-in.
  - A step that failed earlier and has since come right says so: the token step no longer reads
    "huginn core is not running" after the core came up.
- **The address is one field and a Check button,** not the address-list editor. More addresses go
  in Settings > Host, into huginn core's route book.
- **Shorter, plainer wording** on every step. The token step says where the token comes from and
  that connecting hands it to huginn core. The address check no longer reads "cannot prove it is
  huginn" before there is a token to prove it with.

### Fixed
- **Connect started nothing when huginn core was not running.** It said "set it up first (the first
  screen of this app)", and that screen was hidden under the setup window. It now starts the core
  (directly, when Windows holds its boot task back) and waits for it.
- **Local AI and start-at-sign-in stayed "skipped"** after the local AI card showed it serving, or
  the switch was turned on. Each step now follows its own card.
- A machine that had not downloaded the local AI manager yet showed "The manager did not answer:
  not fetched". It now reads "Not set up on this computer yet".
- **"Stop serving" (local AI) failed on Windows** with "activate.log (Access is denied)". The
  elevated step is now staged in your own temp folder, not in ProgramData, where an earlier elevated
  run had left files owned by administrators.

## 2.5.2

Carries core 2.5.2.

### Changed
- **The setup window configures huginn core.** Its address and token steps now pair the core: the
  core proves the token against the address and keeps it, and this app's addresses join the core's
  route book. The app moves onto the core in the same run, with no restart, and keeps no token of
  its own. Settings > Host's token row does the same, under a "Connect" button.
- The token step says where the token comes from: `sudo cat /etc/huginn-appd/token` on the huginn
  host.

### Fixed
- Its device step failed with "no appd token" after the token step had passed, on a machine whose
  core had kept an address without a token. See the CLI 2.5.2 changelog.

## 2.5.1

Carries core 2.5.1. **The app now goes through huginn core** (docs/DESKTOP-VIA-CORE.md, decided
2026-10-16): it no longer holds the appd token.

### Changed
- **One link per machine: huginn core's.**
  - When the core on this machine is running, is 2.5.1 or newer and is paired, every request the
    app makes goes through it, over its local socket.
  - The core adds its own token, proves huginn's certificate and picks the address from its route
    book.
  - The app keeps no token and pins nothing.
- **The app's own link is handed over once, at start:**
  - an unpaired core is paired with the app's address and token;
  - the app's other addresses join the core's route book;
  - only after a request through the core has worked does the app delete its own token and pins
    (the addresses stay);
  - a core paired with a different huginn is never migrated into. "Different" is judged by the
    certificate the core proved, so the same huginn on a LAN and a mesh address is recognised.
- **Setup.** On a machine whose core is paired, the address and token steps pass on their own:
  there is nothing to type. On a machine whose core is not paired yet, a token proved in setup also
  pairs the core; reopen the app and the link moves into the core.
- **Settings > Host** shows the core's route book while the core carries the app:
  - each address with its health, which one is in use and which one it was paired on;
  - pin and unpin, remove, add an address;
  - automatic switching on or off.
  It is the same book `huginn core route` shows. Settings > Privacy says the token is kept by
  huginn core.
- **Serve local models from this machine** takes the token from the core (`/core/local/seed`), not
  from the app.
- **Escape hatch:** with `HUGINN_DESKTOP_DIRECT=1` in its environment, the app keeps a link of its
  own for that run. After a hand-over it then asks for the token again.

## 2.4.2

Carries core 2.4.2.

### Fixed
- **Installing the desktop app no longer downgrades huginn core.** The Windows installer installs
  the core it carries, and through 2.3.6 it did so without comparing versions. Installing Desktop
  2.3.6 on a machine that had just been set up with CLI 2.4.1 put core 2.3.6 back. The core this
  release carries keeps a newer installed core in place.
- Versions 2.4.0 and 2.4.1 of the desktop were not released.

## 2.3.6

Carries core 2.3.6.

### Fixed
- **Updates close the app cleanly.** The app now accepts a "quit" request on its single-instance
  channel (only from your own account, never from a link). The installer and `huginn desktop update`
  send it first and wait for the app to close the way its tray's "Quit Huginn" does. Ending it by
  force made the Windows launcher show error dialogs. The forced close remains the fallback.

## 2.3.5

Carries core 2.3.5: on Windows the huginn tray now comes up properly at sign-in, without a console
flash (details in the CLI changelog). Version 2.3.4 of the desktop was not released.

## 2.3.3

Carries core 2.3.3.

### Changed
- **huginn core's tray is what starts at sign-in, and it opens this app.** The installer's "Start the
  Huginn window when you sign in" is now unticked by default. On a machine where the core's tray
  already starts at login, an install that had the app's own Startup entry turns it off once.
  Turn it back on in Settings and it stays on. While the core's tray was attached, the app's own
  entry showed nothing and cost sign-in time.

## 2.3.2

Carries core 2.3.2: on Windows, installing or updating the app no longer fails when a huginn window
from an older version is still open.

## 2.3.1

Carries core 2.3.1.

### Fixed
- **"Start huginn core" works on a Windows laptop on battery.** It runs `huginn core start`, which
  starts the core directly when Windows' Energy Saver holds the boot task back. Updating the app
  restarts its core the same way, instead of leaving it stopped until the laptop is charged.

## 2.3.0

Carries core 2.3.0. The core now includes the huginn console, so plain `huginn` in a terminal on a
machine set up from the desktop installer opens the console, and `huginn setup ssh` adds the SSH side
when you want to attach to sessions from a terminal. The app itself is unchanged apart from the
bundled core.

## 2.2.0

Carries core 2.2.0. The desktop is now a layer on top of huginn core, which includes the CLI.

### Changed
- **The app needs huginn core running.** Until the core answers, the window shows one screen with
  the action that fixes it: "Set up huginn core" when it has no boot service yet (Windows asks for
  administrator approval once), or "Start huginn core" when it is set up but stopped. A core that
  restarts for an update keeps the window for 20 seconds.
- **Uninstalling the app removes only the app.** Its settings (which hold a copy of the appd
  token), cache, shortcuts and bundled core copy go. The device row, the local-AI tier and the CLI
  belong to huginn core and stay working. They used to be removed with the app, and the device
  row they retired was the core's own. To remove everything, run `huginn uninstall`.
- The app no longer keeps the CLI files in `~/.huginn` current itself (that came from the
  repository's newest commit rather than a release). The core lays down the CLI of its own version.

## 2.1.2

Carries core 2.1.2.

### Fixed
- **Windows: updating the app no longer leaves huginn core stopped.** The app's installer restarts
  the running core onto the core it carries. That restart could be ignored by Task Scheduler while
  the old core was still exiting, and the core then stayed down for up to five minutes. The core's
  own fix is in the CLI 2.1.2 changelog.

## 2.1.1

The first desktop release of the 2.1 line. Desktop 2.1.0 was never published: its cut was stopped
for the CLI 2.1.1 core fix, and this release carries core 2.1.1.


### Changed
- **While `huginn core tray` is running, the app stands its own tray and notifications down.**
  It shows no second icon and posts no second copy of a notification. It stops claiming
  notifications from appd, because the core does that. Closing the window quits, and the core's
  tray reopens it. Without a core tray, nothing changes.
- The app tells the core which session or chat it is showing, so the core does not notify you
  about what is already on screen.
- **Updating the app updates its core.** At launch, the app installs the core it carries when that
  core is newer than the installed one. The running core restarts onto it (after any job it is
  running), and on a machine set up with 2.0.0 the core's tray is added and started.
- Kotlin 2.4.21, ktor 3.6.0, AGP 9.4.1 (Dependabot #18-#22).

## 2.0.0

### Changed
- **The app no longer runs work itself.** "Available to huginn" now drives `huginn core`, a
  per-user background service that starts at boot. This machine stays available with the window
  closed and nobody signed in, which is how a GPU workstation kept dropping off. The app's old built-in runner
  and lock probe are removed. Settings shows the core's status and sends changes to it over a
  local socket that only you can open.
- **Every desktop build carries its core.** The Windows installer installs it per-user. The Linux
  packages and portable build carry it in app-resources, and the app installs it at first launch.
  If no core is running, Settings shows **Set up huginn core**, which starts it at boot (one UAC
  prompt on Windows).
- **Remove this computer** now also makes the core forget its pairing.
- **The Windows installer, the app launcher and the bundled core are Authenticode-signed** (a private
  domain CA for now; see the CLI changelog for why).

## 1.13.0

### Added
- **Arch Linux is a standard build.** Every release now ships a native
  `huginn-desktop-kt-<ver>-1-x86_64.pkg.tar.zst` beside the Debian `.deb`, with the same paths
  under `/opt/huginn-desktop-kt` and dependencies taken from the bundled runtime. A debtap-converted
  install upgrades over it cleanly with `sudo pacman -U`.
- **Linux can update from the app.** A per-user portable install (`huginn desktop install`, CLI
  1.9.0) gets "Install and restart" like Windows. The update's sha256 is checked again right before
  use, and the archive is checked for unsafe entries before anything is unpacked. It unpacks beside
  the running version, swaps the `current` link atomically, keeps the previous version for
  rollback, and relaunches once this process has exited. A failure leaves the running install
  untouched. The menu entry, `huginn://` handler and autostart entry point at the stable `current`
  path, so an update never breaks them.
- A desktop installed as a distro package (`.deb` or Arch package under `/opt`) still can't update
  itself, because that needs root and the app never asks for a password. Its update notice now
  gives the exact command for its distro, plus `huginn desktop install` to switch to the
  self-updating install.

## 1.12.1

### Fixes to the new skin
- **The composer lines up**: the attach button and the Send / Interrupt circles sit on the
  field's centre line at desk widths instead of 8 dp below it.
- The chat top bar's menu is the house menu; its Delete is red like every other destructive
  verb. Attachment and page markers read as words instead of emoji.

## 1.12.0

### The new skin
- **Moss & Heather, shared with the phone.** The same tokens, the same seven state words and
  colours (needs you is the lit accent, never red), the same severity ramp, the same surface
  tiers and hairlines, the same row anatomy at the desktop's 12/6 density, and the same house
  dialog with destructive verbs in red. Headers are Title Case; the rail's marks, the status line
  and the header dot agree on one needs-you colour.
- **The tray is the brand's tile**: the raven cut out of a rounded square, tinted idle, working
  or needs-you, with the badge on needs-you; the window icon is the new mark.
- **Composer and session view.** Send is the one filled circle; Interrupt is plain; pickers are
  chips like Chat's; Live is an outlined toggle; one notice line.
- **Type.** IBM Plex Mono and Sans bundled; the terminal canvas prefers Plex Mono.
- Tooltips say *Waiting* and *Needs you*, never *Idle* or *Waiting on you*.
- Linux notifications carry the raven icon.

## 1.11.0

### Security
- **The desktop client talks to appd over TLS, pinned by a token-bound proof (needs appd 3.11).**
  It follows the same contract as the Android app (`docs/TLS.md`). Routes are upgraded to
  `https://` on the same address, except loopback. The token goes out only over a pinned
  certificate. The pins are saved in `settings.json`, cleared on a new token, and proved again
  when the certificate changes. A connection that fails the proof gets a clear message about
  possible interception, never a fallback to plain HTTP.

## 1.10.1

- **A missing agent no longer switches the stream strip off.** The strip read every 404 from the
  agent-transcript route as "the host is older than appd 3.0" and disabled itself for the rest of
  the session — including the daemon's own "no such agent", which it answers when an id the list
  just returned is not in the session's agents directory. That happened whenever a `claude -p` run
  inside the session's tmux pane rewrote the session's state file between the list and the read
  (fixed on the host in CLI 1.6.2), so on a 3.10 host the picker vanished mid-session with "needs
  appd 3.0" under it. A 404 carrying "no such agent" now keeps the strip, puts the daemon's words
  on it, and asks for the agent list again at once so the stale chip goes with the next frame.
  Only a 404 without that sentence means the route is missing.

## 1.10.0

- **A scope change reaches huginn.** The device runner captured the scope once at enrolment and
  re-sent that on every beat, so changing Look → Own in Settings never left the machine until the
  app restarted, and huginn kept refusing Act with "enrolled as look" while Settings showed Own.
  The beat now reads the current scope, and a change is beaten straight away. (A GPU workstation's row read
  `look` for exactly this reason.)
- **The device runner survives the tray.** Its supervisor is restarted from an always-on ticker,
  not only from the window's poll, and it catches Errors as well as Exceptions. A device that
  cannot reach huginn for a minute asks the route book for another address instead of dialling the
  dead one forever.
- **"Start with your session" shows the disk.** The toggle reflects whether the startup entry
  actually exists, re-read after every change, and a launch-time reconcile that fails is logged.
- **Setup says when claude has never been run here.** The claude step still passes on a found
  binary, and adds that the first job will fail until someone runs `claude` once and signs in as
  this account.
- **The retired tailnet address is no longer a seed.** An install still pointed at it is migrated
  to no active route with the LAN and mesh addresses offered, instead of coming up "connected" to
  an address that stopped answering on 2026-09-30.

## 1.9.1

- **Apps: a route you remove stops being required.** The desktop now reports the routes it uses
  whenever that list changes, not once per launch, and appd 3.9.1 treats each report as the
  desk's whole list, so deleting a dead route clears it on the daemon. Only routes you added,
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

- **Overview keeps your saved goals and notes.** Since 1.9.0, the first time you opened a
  session's Overview the goals and notes editors stayed blank even when goals were saved, and the
  first thing you typed replaced the saved text with only that. The editor threw away the server's
  copy as older than its own empty starting point, and with the session already polled in the
  background nothing sent it again until the session moved. It now shows the saved text on
  arrival, and keeps asking for it until it has arrived. Shared with the phone.

- **Open in PowerShell attaches, even to a session named like a command.** A session called
  `update`, `solo`, `list` or `uninstall` used to run that command instead: `update` replaced the
  installed CLI and `solo` disconnected every other device from main. The window now uses the
  CLI's new `huginn attach <name>`. With an older CLI that does not have it yet, a session with
  such a name gets a message asking you to run `huginn update` instead of running the command.
- **Open in PowerShell follows the same name rule as huginn.** Sessions starting with `_` open
  now. Before, they were refused with a message blaming shell characters. Names the CLI cannot
  open (a dot, more than 50 characters, or capitals the CLI would fold into a different
  session) no longer open a window that fails or lands somewhere else. The menu offers to copy
  the raw tmux command instead, and the tooltip says why.
- **A missing CLI is reported.** If `~/.huginn` has no huginn CLI, the menu now puts the
  command on the clipboard instead of opening a window that only says "huginn is not
  recognized". On Linux the window loads the CLI itself, so a `~/.bash_profile` that hides
  `~/.profile` no longer leaves it with "command not found".
- **"+ Local" is no longer clipped while chats are selected.** The chat list chose between
  words, icons and the single `+` from the pane width alone. The "12 selected" label takes
  part of that width, so at the default list width two selected chats clipped the third
  button to "+ L". The header now measures what fits beside the label.

- **A Round two days away no longer says "tomorrow".** The countdown measures hours, not calendar
  days, so a Sunday Round seen on a Friday morning read "tomorrow". A run 24 to 48 hours out now
  reads "in 1 day". Shared with the phone.
- **The Rounds verdict gets its own line when it would not fit.** When the verdict and the Pause,
  Run now and Edit buttons do not fit side by side, the verdict moves above them instead of being
  cut short.
- **Working dots no longer redraw every frame.** The breathing dot beside working sessions and
  agents was a smooth animation that redrew at the display's full rate. It now breathes in small
  steps, a few redraws a second.
- **Odd session names can no longer reach the wrong request.** The shared client put names into
  request addresses as typed, so a name containing "?" could turn one request into another (for
  example "release the pane size" into "end the session"). Every name and id is now encoded as one
  piece of the address.

## 1.9.0

Small bugs from the 1.8.0 / app 3.8.0 pair, collected for one release.

- **Mark done works.** The button on a Round's report failed on the spot with a Ktor message
  about a body it could not prepare, and the dot came back on the next refresh. The acknowledge
  call was the one request in the shared client built from a plain map rather than a JSON object,
  so it left with no serializer and no content type and never reached the daemon — since the
  feature shipped in desktop 0.8.13. It is JSON now, the request builder refuses any body it
  cannot type, and a test pins both. Shared with the phone.
- **Right-click a session's name to open it in PowerShell.** The tmux name beside the title in a
  session's header has a menu with one verb: *Open in PowerShell* (*Open in terminal* elsewhere).
  It starts a new window that loads your profile — `huginn` is a profile function — and runs
  `huginn <name>`, so the session is in a real terminal in one click. The command crosses two
  command lines as an encoded command, so a user folder with a space in it survives; a name with
  characters a shell would read is refused, and if the window cannot start the line to type is
  put on the clipboard instead.
- **"+ Local" no longer stacks its letters.** The chat list's three new-chat verbs were plain text
  buttons in a pane that can be 220 dp wide, and the last one got whatever width was left and
  wrapped one letter per line. The row now fits itself to the pane: words when there is room,
  one icon each (word in the tooltip) when there is less, and a single `+` with a menu below
  that. The shortcuts and the palette are unchanged.
- **Apps are checked where your devices actually go.** The required addresses are loopback, the
  routes this desk has pinned — reported to huginn once per launch — and an app's own new *Also
  check from* field (appd 3.9). Addresses devices merely arrived on are probed, shown as *not
  required*, and never make a row red or refuse an add.
- **Only the Status page hangs from the left, and it gets more room.** The left-snap made for
  Status on wide monitors had spread through the shared reading pane to Devices, Rounds and Apps,
  and been copied onto Settings and both transcripts. Those are centred again at their usual
  measure; Status stays left and now stops at 1200 dp instead of 840.
- **A session's Overview is ready before you open it.** The map loads when the session opens,
  stays current every 30 s behind the other tabs, refreshes the moment you arrive on the Overview
  tab and every 5 s while you are there, and keeps its scroll position and density between visits.
  Nothing polls while the window is hidden.
- **Tighter model, effort and mode menus.** Each option was a 48 dp row; they are 32 dp now, in a chat and
  in a session's header alike.

## 1.8.0

The first project run from this window, and what the sessions list and the transcript got wrong
about it. Both fixes are the shared code, so the phone has them too.

- **Project sessions are not on the Sessions page.** A lead or a member lives on its project's
  dashboard and nowhere else; the list, its rail badge and the count in the status line show
  only the sessions outside every project, plus one line under the rows — *"3 sessions are in
  projects"* — that opens Projects. A project's lead sat in this list between two hand-made
  sessions and read as a third, unrelated one that had failed to do something. The command
  palette still knows every session. Rows carry the daemon's own join (appd 3.7.0), and the
  names off the project tree cover a daemon older than that.
- **A lead's proposal is a card in the transcript, not a paragraph of JSON.** The fence that
  opens it carries the project's tag after the language word, and the markdown reader only knew
  one-word fences, so the whole block was drawn as prose. It reads as a card now — the summary,
  the roles, where to approve it — with the block itself a click away.
- **A new project gets its own folder.** Leave the Directory field empty and the daemon makes
  `<projects dir>/<name>` for it (appd 3.7.0); the field says the path it will use as you type the
  name, instead of the host's working directory — which is where the first project landed.

## 1.7.1

The shared half of the round-three review — the same code both clients draw from.

- **Chip rows say that they scroll.** The suggestion chips and the Screen tab's key pad ran past the
  right edge with the last chip cut mid-word and `PgUp` sliced in half; they scroll with
  shift+scroll, which is not something anybody tries on a row that merely looks clipped. Each row
  now fades at whichever edge has content past it, and a row whose contents fit does not fade at
  all. The desktop's own trailing-edge wash is gone: it was painted with the window background over
  a surface that is not the window background, it was drawn whether or not anything was cut, and it
  only ever covered the suggestion strip.
- **The wrap-up phrase is attributed to huginn.** *"Finish outstanding items, commit your work…"* is
  typed into the pane by the host, and it was drawn as a right-aligned bubble as though you had
  written it — the same class of attribution as a skill body or a peer's message, both of which were
  fixed earlier.
- **A freshly added app stops contradicting itself.** The row read *"not checked yet · reachable
  from your devices"*; it now leads with what was proven and says the liveness check is still to
  come. An app that is simply up is drawn calmly rather than in the accent colour.
- **A new project stops saying "no members yet"** over a MEMBERS list that shows its lead, and the
  cluster's pace and a member's token count are written the way the rest of the app writes numbers.
- **A turn whose answer is a table is labelled as one**, instead of with the raw markdown header row.
- **One Cancel on the add-route form** — it had two, in the setup flow and in Settings.
- **A route that failed says when**, beside the red dot that was previously the only thing that had
  noticed, and a long route name wraps rather than truncating.
Round three: the small things the round-two walk listed and nobody had got to. Nothing here
changes what a control does — they are all about a screen telling you the truth.

- **Setup steps 4 and 5 stop repeating themselves.** "Let huginn run work here" and "Serve local AI
  from this computer" each printed the step's own subtitle back at you with a few words changed,
  one line under it. The step keeps its heading; the form below it no longer brings a second one.
- **"Close to tray" greys out on a machine with no tray.** The row already said "there is no system
  tray on this computer, so closing the window quits huginn" — over a switch that was on and fully
  live. Your setting is kept untouched, so a machine that gains a tray gets your answer back.
- **Pressing "Use" on a route says what else it did.** Choosing a route by hand also turns "Switch
  automatically" off — deliberately, so nothing moves you off the route you just picked — and now
  it says so, and points at the switch that turns it back on.
- **A settings search result takes you to the row.** Searching *awake* found "Keep a window
  rotating", opened Usage & headroom at the top and left the match two screens below the fold. The
  pane now scrolls to what you searched for. Rows inside the big shared forms land on the form.
- **Answers are held to a reading measure.** On a wide window an assistant paragraph ran the whole
  width of the screen while your own message beside it was correctly capped — one conversation set
  to two measures. Chats, sessions and archived transcripts now share the one column.
- **A session's one-line preview skips a rule.** A pane that had just drawn `————————` showed that
  as the whole of what the session was doing.
- **"CLI sync" can be read.** It ended mid-word with no way to see the rest; it now wraps and can
  be copied.
- **Notifications stops contradicting itself.** "claiming: this window has been attended recently"
  sat directly above "nothing on this computer can show a notification". The claim row now reads
  the same fact the row under it does.
- **Setup uses one word per action.** The last screen offered "Close setup" and "Close" eight pixels
  apart, both of which closed setup, and the decline button said "Skip for now" on the first two
  steps and "Not now" on the next three. There is one way out, called one thing, and one decline
  verb — the word the flow actually records when you press it.
- **The local-AI check stops pretending it never ran.** "Check what this computer can serve" ran a
  real check and printed its verdict — *"This machine can serve (class C), 2548 MB to download."* —
  while the step in the list still read "not checked yet", the tally still read "4 of 7", and the
  button still offered the same check. The flow had no way to say "the machine has answered and the
  choice is yours"; it has one now, the step says so, the tally counts it as waiting on you, and the
  button moves you on instead of running the check again. It is still not a pass: nothing claims
  this computer serves anything until you turn it on.
- **A step that could not be proven can be read.** The reason sat on one line and was cut — "nothing
  on this computer can show a notification: …" — with no tooltip and no way to see the rest short of
  going back to the step. The far end's own sentence is the point of running the check, so it now
  wraps.
- **"Copy resume" fits the row it is in.** The archived session's third action read "Copy resume
  co…" — a button label cut off rather than a value. It copies the same `claude --resume` command.
- **The New session dialog quotes the same rule the phone does.** It explained the naming rule in
  its own words, naming the characters as symbols and saying nothing about the length limit the host
  really does enforce. Both clients now read one sentence, taken from the host's own rule.

## 1.7.0

Round two of the release walk, from the desktop's side.

- **Tab moves between the controls instead of typing a tab.** From the message box, Tab and
  Shift+Tab now reach Send, the clip and the suggestion chips — there was no keyboard route out of
  the composer at all. Ctrl+Tab still types a real tab, and Alt+Tab is left to your window manager.
  Both new bindings are in the `F1` list.
- **Clicking the live view gives it the keyboard back.** Once you clicked the composer, every
  keystroke went there for good — backspaces aimed at the pane included — and the only way back was
  turning Live off and on.
- **Projects have a visible menu.** Rename, Pause, Archive and Delete were reachable only by
  right-clicking the project's title and guessing it would answer. The detail header now carries a
  ⋮ for the project, and a second one for the member when a member is open.
- **A session that ends while you are reading it says so**, names itself, and offers what the host
  actually kept: the archived transcript and the resume command where there is one, and an honest
  sentence where there is not — instead of dropping to "No session open".
- **"Available to huginn" stops saying "Retrying" once it is not.** One network blip pinned the
  note for the life of the app while the device polled normally throughout.
- **A machine that cannot tell whether it is locked says that**, rather than telling you to unlock
  a computer that has no screen to unlock. It still reports itself locked and stays read-only, and
  the sentence now names the switch that changes it.
- **A route's "last reached" is kept current by every request that works**, not only by the status
  poll — which is polled only while the Status pane is open, so the row aged on the route serving
  everything.
- **huginn proves an address is huginn before trusting it with your token.** "Switch automatically"
  used to adopt any address in your route book that merely *looked* like the daemon — a header
  anybody can print — and then send it the real token. It now asks the address a question only the
  daemon can answer and moves there only on a correct answer; anything else is shown as "answers,
  cannot prove it is huginn" and is never adopted on its own. A host running a daemon older than
  3.6 reads the same way, and setup will still connect to it if you choose to.
- **The session list stops moving under the pointer.** While a row's menu is open the order is
  frozen — the walk wound down somebody else's session that way — rows animate when the list does
  re-sort, and a confirm dialog puts the session's **name** in the largest text on screen.
- **A message that went in on top of text somebody was still typing says so**, quoting what it
  landed in. Until now the queued note simply vanished and the two messages arrived merged as one.
- **A wrap-up that turned into a question says so** instead of looking exactly like one that
  finished.
- **Copying or quoting a selection across a table keeps the table.** Every cell used to run
  together with no column or row breaks at all.
- **Removing an app or a route asks first**, naming it, the way Kill and Archive already did.
- **Projects have a menu on the row as well as the header**, so a project can be renamed, paused,
  archived or deleted straight from the list.
- **The 422 refusal shows that it scrolls**, and "Copy fix" is beside the dialog's own buttons —
  these are lines you are expected to run on another machine.
- **An archived conversation gets the live one's margins** and says "Archived · read-only".
- **A message relayed through a project reads as a relay**, naming the project and the member it
  came from, rather than appearing as something you typed.
- **A proposal's brief can be opened in full** before you approve it.
- **The keep-awake setting is described one way** — it said "Nothing is spent" on one page and
  "Spends a fraction of a cent" on another, about the same switch.
- **The dim suggestion Claude Code offers back from history** is no longer drawn on a session's row
  as though it were a message waiting to send.
- **An embedding model is no longer offered as a chat model**, including as the target of
  "New local chat".

## 1.6.1

- **A route that answers is offered by name** instead of passed over in silence, and the desktop
  remembers which addresses were working when it was last open.
- **Sending the same message twice says it is already on its way.** Selecting backwards in the
  composer and pressing Up no longer risks your draft.
- **Archived conversations can be read without reviving them.**
- **Projects:** bring an open session into a project, drop a member without stopping it, see which
  sessions a deleted project left running, and read why a member cannot be renamed.
- An app whose icon changed shows the new one without a restart; a pinned route's "last reached" is
  kept current by ordinary polls.

## 1.6.0

- **Consoles are now Apps** — the things huginn makes and hosts itself. Every app shows its own
  icon and whether your devices can reach it; clicking a row opens the app in your browser; an app
  that needs a retrofit opens to the exact fix lines with Copy; adding an app checks reachability
  first and keeps the form open with the fix when it fails. `Ctrl+Shift+K` is unchanged, and the
  rail marks an app you cannot reach.
- **Settings › Devices › "Keep act mode while locked".** Off by default, and with it off nothing
  changes. Turn it on and the scope you enrolled at stays in force with nobody at the keyboard;
  set on the machine only. And a Windows machine reached over remote desktop no longer reports
  itself locked: a connected RDP session counts as someone being there, a disconnected one as
  nobody, and a locked remote session as locked.
- **The session menu reads "Wrap up" and "Kill session"**, both in the destructive red with the
  gentler one lighter. **Opening Chats from another rail item jumps to the latest conversation.**
- **A send held because there is unsent text in the live view says so** (appd 3.5.0).
- **Attachments:** a batch of uploads could lose one another's state in a race — the state is
  updated atomically now. A pinned route's "last reached" is kept current by ordinary polls.

## 1.5.1

A read-only walk of 1.5.0 on a virtual display against the live daemon, and what it found.

- **Selecting text in a session no longer crashes the client.** A drag started while a timestamp,
  a link's URL, a right-click menu or a full-size picture was on screen killed the window with
  "layouts are not part of the same hierarchy". Everything a tooltip, menu or viewer draws is now
  held out of the transcript's selection.
- **Consoles no longer vanish for the whole first session after a fresh install.** The very first
  probe fired before a token existed and its 401 was read as "never asked"; it is now asked again
  until the daemon answers, and `Ctrl+Shift+K` opens Consoles.
- **The setup flow's first step passes in its own order.** It pinged a token-gated route and printed
  "unauthorized" with a correct address; the daemon's own 401 with its version header is the proof
  now. "Try the token" tries the token you pasted; the notification step no longer asks whether you
  saw a notification it could not post; the flow ends on a finish card with its tally; one spelling
  for "huginn" and "this computer"; toggles in one place.
- **Wide windows.** The Screen tab's "Copy screen" and "Pages" buttons no longer stack; the palette
  keeps every row's label; the link URL peek no longer hides under the timestamp tip; tooltips wrap
  instead of clipping.
- **Stream picker.** Chips keep a stable order instead of moving under the pointer, and the "…"
  overflow opens an overlay with a filter instead of unfolding two hundred rows into the transcript.
- **Truth in the UI.** The rail's device count and the Devices card agree; Notifications says which
  path this computer uses, or that it has none; "Close to tray" says "closing quits" where there is
  no tray; a stale watch error clears on connect; a chat title cut at sixty characters shows an
  ellipsis; chats that never ran say "Empty chat"; the Consoles pane has a header and "+ New" at the
  top; the route form suggests a placeholder instead of a pre-filled address; the page-delete verb
  is red; the log path can be copied; the headroom sliders lose their phantom second thumb.
- **The pane lease is taken only in live keyboard mode**, so two clients watching one session cannot
  flap it; an old chat whose messages the host has swept says so.

## 1.5.0

- **Projects.** A rail item with the cluster tree in the list pane and a project dashboard beside
  it; a lead's proposal arrives as a card with Spawn · Edit · Discard, and a member opens its own
  session without leaving the project. Right-click a project for Rename, Pause/Resume, Archive and
  Delete; right-click a member for Message and End. `Ctrl+Shift+J` opens Projects. A message from
  another session names its sender.
- **Consoles.** A rail item listing the internal pages this host serves, with their reachability as
  seen from the host, a probe-now control, and a card carrying the exact rebind commands for you to
  run yourself. Both rail items appear only on a host that has them (appd 3.4.0).
- **Routes.** An address counts as huginn only once it proves it, so the token is never offered to
  a stranger that answers HTTP; a plain-http route you did not add by hand is offered, not adopted;
  editing a route's name and address in one Save keeps both; a refused address stays on the form
  with the reason; turning "Switch automatically" on looks for a live route.
- **Windows and screens.** The window position survives on a second monitor; the elevated command
  quotes every argument and refuses the characters quoting cannot contain; a job whose folder is
  missing is refused before it starts instead of running in the app's own folder; a libnotify that
  fails hands notifications to the fallback instead of keeping the claim.
- **Editing.** Shift+Enter over a selection made right-to-left inserts where you expect; the
  session-name rule is the same as the phone's (dots refused, dashes allowed) and a row huginn
  cannot address says so instead of opening nothing; percentage boxes and the monthly dates field
  behave as on the phone; "0m" reads "1m"; the Rounds pane no longer flashes 1970 on its first
  frame; a salvaged settings copy is owner-only; the pane lease release is bounded even where it
  cannot be cancelled.

## 1.4.0

- **Links and pictures.** Same link and image rendering as the phone, from the same renderer: labels
  without the bracketed URL, `http(s)` only, markdown images and mentioned image paths drawn as
  thumbnails served by the host (appd 3.3.0), click for full size. Hover a link to see its URL; a
  link that will not open is copied to the clipboard instead of failing silently.
- **Hover any message to see exactly when it was written** — "Thursday 17 September 2026, 14:32".
  Nothing moves on the page, and a message with no timestamp shows no popup. List rows and
  last-activity tooltips read from the same vocabulary as the phone ("last activity 3 days ago").
- **Drag several files onto the composer and all of them attach.** The list was always there; only
  the first was ever read. "Local file" picks several at once, and a paste of several files from the
  clipboard does the same. Chips, one per attachment, with name, size and state — the same row the
  phone draws; failed ones are tinted and named in the line under the composer while the rest send.
  A send waits for the whole batch under one budget, not one per file.

## 1.3.1

- **Archived sessions.** The same Archived section under the session rows in the list pane, and
  "Archive…" in the right-click menu between "Wind down…" and "End session" — not red, because it
  keeps everything it ends. Hidden on a host without the feature.

## 1.3.0

- **A first-run setup flow.** Seven steps, each checked against the real thing rather than saved
  and hoped for: the address is dialled, the token is used on a real call, `claude` is found and
  run, this computer's enrolment is confirmed by huginn, local AI reports what it can serve, a test
  notification is posted and you say whether it arrived, and autostart writes its file and reads it
  back. Every step is skippable; a skipped step is an answer, not a failure. Shown on first launch
  when no address is saved; **Run setup again** on Host & sign-in re-checks everything and resets
  nothing.
- **The Windows installer asks which optional features you want** — Claude detection, running work
  here, serving local AI, autostart. It installs none of them: it pre-answers the setup flow, which
  skips what you said no to. Silent installs and self-updates ask nothing and change nothing.
- **Start with your session** — new setting on Appearance & behaviour: a Startup shortcut on
  Windows, `~/.config/autostart` on Linux, removed when you turn it off and by the uninstaller.
- **The Status page says whether a 5-hour window is running and when it resets**, plus keep-awake's
  count when the host has it on; three rows under Usage & headroom control it.
- **The "Queued" line says the right thing from the first frame** — the daemon (3.2.0) now says why
  a send is held on the send itself, so a brand-new session reads "waiting for Claude to start"
  instead of "will send when Claude finishes its turn" for its first two seconds.

- **Windows: toast answer buttons work again.** The `huginn://` scheme was only ever half
  registered — the installer never wrote it, and the app's startup fallback failed silently on a
  `reg add` quoting bug (Java splits a value holding both a space and inner quotes into two
  arguments) — so clicking an option answered "don't know how to open the link huginn". The
  installer now registers it, the app repairs it at every launch through a `.reg` import and reads
  the key back, and the outcome lands in Copy diagnostics instead of a console the packaged app
  does not have.
- **Release gate:** an installer that does not register (and uninstall) `huginn://` is refused, and
  the key is read back out of the test install before publishing.

## 1.2.0

- **Pinned routes.** The same route list as the phone: name your addresses, order them, and the
  desktop uses the first that answers. The four-address allowlist is gone; every pin is checked
  against the shared rule instead (https anywhere, http only to private, loopback, tailnet or
  mesh addresses). Your current address migrates to pin #1 with nothing to do.
- **The desktop finds its way back on its own.** A Find live route button, and an automatic
  re-check after three failed calls — this client had neither and never re-probed after launch.
  The connection mark and the diagnostics report name the route, then its address.
- **Turning on local AI installs services that survive logging out on Linux, not only on Windows.**
  The section had always installed a login-session service while its card said "two always-on
  services". The card now tells the truth per OS (one administrator prompt on Windows, one
  password prompt on Linux), the status line says whether this machine keeps serving when you log
  out, and offers **Make it permanent** when it does not. An adopted llama-swap is named as adopted;
  stopping serving gives it back untouched.
- **The compact composer's clip and send share one centre.** Below the breakpoint the attach
  button was a text button with a 48 dp touch box beside 32 dp icon buttons, and the row
  top-aligns; the clip sat 8 px high. One control size for all three.
- **Capped panes snap left.** Status, Devices, Rounds and every Settings page keep their reading
  width on a wide window and sit at the leading edge instead of the middle.
- **A send into a session that is still starting says "waiting for Claude to start".**

## 1.1.1

- **Right-click over the transcript quotes what you just highlighted.** Explain, Execute, Quote and
  Ask in a new chat were staging the FIRST thing selected after the window opened, every time —
  the toolkit builds a context menu's rows once per area and caches them, and nothing about
  dragging out a new selection rebuilt ours, so the text was frozen inside the row at the moment
  the very first menu appeared. A right-click with nothing selected still offered all four. The
  rows are now rebuilt each time a menu opens, and each verb reads the selection when it is
  clicked rather than when it was drawn.
- **The headroom pill is gone from the status line.** The Status pane and the line under the
  Status icon already say it.

## 1.1.0

- **Settings is a place you can find things in.** Nine categories in the list pane, one page at a
  time on the right, and a search field that finds a setting by what it does. Everything that was
  there is still there, once — account switching had three renderings, quick actions were
  desktop-only, and "Close to tray" lived in the tray menu.

## 1.0.2

- **How much of your session is left, under the Status icon.** A 2px line under the rail's Status
  item shows the current 5-hour window for the account you are signed in to, tinted the same way
  the headroom pill is. It is a different number from the pill — the pill reports the fullest limit
  anywhere, usually the Fable week — and it draws nothing at all when the host has no reading yet.
- **A question is now one line, not a card.** When Claude asks something, a session's Conversation
  and Overview show "Claude is asking a question · Answer on Screen →" and the Screen tab carries a
  dot; click either to go and answer it there, where every kind of question works. The cards took
  290-330dp for a five-option question — most of a narrow window's transcript — and could only
  answer some of them.
- **The window adapts to its width.** Snap it to the side of a screen and the list pane folds
  itself away rather than taking three quarters of what is left — the notch and Ctrl+B still bring
  it back, and widening the window hands back exactly the seam you had dragged. Below about 560dp
  of composer, Send, Interrupt and Attach become their own icons on a line under the text box, so
  the box keeps its width instead of growing tall to fit a sentence about itself. The command
  palette fits the window it is centred in. The window can no longer be dragged into a shape it
  cannot draw.
- **Every scrolling pane has a scrollbar.** Settings, Status, Devices, Rounds, the chat and session
  lists and both transcripts now say how far down they are and let you drag there — drawn in the
  app's own palette rather than Compose's default black, which on this theme was a dark smudge on
  a dark ground.
- **Settings, Status, Devices and Rounds read like pages.** They stop at a reading measure and
  centre, the way the phone's already do, instead of setting 135 characters on one line across a
  1440px window. At narrow widths "Add login" drops below its field rather than being crushed into
  a vertical stripe, and the headroom thresholds put their label on its own line so the slider
  stays a slider.
- **The new-session and rename dialogs have a visible field.** It was a tinted box on a container
  of the same tone, with no border, no label and no placeholder — you could not see where to type.
- **A message held by a dialog says so.** With appd 3.0.3 a message sent into a busy session goes
  straight to the pane; the one thing that still holds it is a dialog on screen. The composer now
  carries a line saying it is queued and how many are waiting, clears it when the queue drains,
  shows the daemon's own error verbatim if one appears, and the session's row in the list carries
  an "n queued" mark.

## 1.0.1

- **The stream picker shows live agents; finished ones fold away.** It listed every subagent a
  session had ever used; it now offers the ones still running — the same set Claude Code's own
  agent footer shows — with the finished ones behind a '…' pill you can expand to read back
  through, and keeps the one you are reading in view.
- **Right-click selected text** in a chat or session conversation for Explain · Execute · Quote · Ask in new chat, beside Copy. Every one of them stages text in the composer for you to edit; none of them sends. The wording is the host's (Settings → Quick actions), so the phone and desktop will say the same thing once the phone's long-press lands.

## 1.0.0

Huginn Desktop 1.0 — shares the Huginn 3 client work: the account caption on the usage bars, the
headroom pill in the status line, the Headroom settings section, limit notices with auto-resume and
the Fable step-down (Undo on the toast; a mid-turn undo lands at the next turn boundary), the
agent stream picker above a session's conversation,
and account freshness in Settings.

## 0.19.0

Fixes from the 2026-08-30 program-wide audit.

- **The Telegram fallback is no longer suppressed while the desktop cannot actually
  deliver.** The notify-route claim is now tied to real delivery capability, not just to
  notifications being enabled.
- **The device runner no longer drops a failed events batch** (it is retried, mirroring
  the headless runner) and it honors a Stop that arrives while a run sits in a long quiet
  tool.
- Shares the client fixes: voice mode speaks the current turn, pinch-zoom reads the live
  font scale, plan approvals render, an unreadable multi-question dialog steers instead
  of over-answering, and "load earlier" history is no longer undone by the next poll.

## 0.18.0

- **The installer wears the house's face.** The wizard's side panel is now the
  raven in bone on Huginn's own dark ground instead of the stock blue Windows
  art. The bitmap is generated from the brand master by `assets/brand/generate.sh`,
  so it stays in step if the mark ever changes.

## 0.17.0

The list pane gets a way out, questions stop covering the terminal, and the
installer hands the app back when it is done.

- **A notch on the seam collapses the list.** A small tab at the top of the
  split between the list and the conversation shuts the pane — it slides
  toward the rail and the notch stays where it was, chevron flipped, so the
  way back is where the way out was. With the pane shut, an outward drag past
  a short deliberate pull reopens it at its previous width, and a double-click
  reopens it at the default. The state is remembered across restarts. Also on
  Ctrl+B and in the command palette — both of which stand aside for tmux's
  own C-b while the Screen tab's live keyboard is on.
- **The question card no longer follows you to the Screen tab.** A multi-part
  question's only affordance is "Answer on the Screen tab", and the card used
  to cover the terminal it had just sent you to; it now stops drawing the
  moment that lands, and takes its error note with it. Conversation and
  Overview are unchanged.
- **The Windows installer no longer ends by taking the app away.** Installing
  or updating finishes on a page with one checked box — Launch Huginn
  Desktop — and closing the installer starts the client; unchecking it closes
  quietly. Silent installs still show nothing and launch nothing, and because
  the installer never elevates, the app comes back with your own account
  rather than an administrator's.
- **"Install and restart" now does both.** The client closes itself as soon
  as the installer is genuinely running, so the installer can replace files
  it was holding open instead of having to end the process that launched it —
  and the finish page's checked box brings the app back. If the installer
  fails to start, nothing closes and the reason stays on screen.

## 0.16.0

Attaching a page is a thing you ask for, not a thing on the screen.

- **The clip button now asks what kind**: "Local file" or "Notes page". The
  first is the file dialog it always opened; the second is the page list the
  composer chip used to hold. Both chat and session composers.
- **The standing "Attach a page" chip is gone.** It sat above every message box
  permanently offering something used occasionally, and the button beside it
  already meant attach.
- **A page you HAVE attached still says so** — the same compact mark by the
  composer with its name and the ✕ to send without it, still clickable to
  switch pages. A whole page riding out with a message has to be visible.
- Against a daemon with no pages the button goes straight to the file dialog as
  before. A menu of one row is worse than no menu.
- **A session's Overview now says what the run would have cost**: an "api cost"
  stat priced at Anthropic's published API list rates per model — one blended
  rate over a session that ran two models would be a number about nothing —
  with cache writes billed at the TTL the record carries and the agents' share
  named in the same chip ("~$457.00 · ~$112.02 of it in agents"). The quiet
  line beneath, beside the cache split, says what the figure is: what those
  tokens would bill on the API, covered by the subscription rather than
  charged. Tokens on a model the rate table has never seen are named as
  unpriced instead of folded into a total that would look complete, and a
  session nothing could price gets no stat at all.

## 0.15.0

A round of requested features: pages you keep, a place to
rest in a long run, honest budgets, and clean exits.

- **Pages**: a rail view for all of them, and a side panel that slides in
  beside any chat or session — glance at the conversation while you write.
  `Ctrl+P` opens the pages, `Ctrl+Shift+P` the panel; the palette knows every
  page by name. Attach one to a message from the composer chip; "Send to this
  chat" is one click in the panel, anywhere else one picker.
- **Overview** on every session's tab strip: exact token stats, pace and
  plan-window projections, goals and notes that autosave to the host, and the
  session drawn as a map — action blocks with their intent, agent lanes that
  branch out and merge back, compactions as seams. Tap anything for its
  numbers; one control trades room for detail.
- **Polish** under a Round's prompt and goal — the AI drafts against how a
  round actually runs, you read and decide. Never applied by itself.
- **Status grows up**: the full shared plan/usage section including the
  extra-usage card this client never had — and "resets in" is finally in your
  timezone. It was slicing the offset off the UTC string and presenting the
  wall-clock as local.
- **Turning "Give Huginn access to this PC" off now unenrols** — server first,
  retried until the daemon hears it, so the Devices list stops collecting
  "not reachable" rows that were really just gone. "Remove this computer's
  access" unenrols the whole machine and wipes the local token in one step.
- **Uninstall means gone**: the Windows uninstaller unenrols best-effort and
  then removes every local file — settings (both config roots), caches (both
  cache roots), the local tier with its second token copy, the url-scheme key —
  and the .deb purge does the same for every home. Nothing keeps a plaintext
  token you can no longer see.
- **Ctrl+1/2/3 no longer type into your text.** The chord's printable debris
  arrived as its own event past the shortcut layer and autosave was committing
  it into pages; it is now filtered at the window, while Ctrl+letter chords
  keep working mid-typing.
- The node detail sheet scrolls instead of ending at the window's edge; the
  session header survives the panel opening; suggestion chips fade at the pane
  edge instead of being sliced mid-word; "1 round" and "1 agent" read singular;
  Rounds carries the same header band as its neighbours; empty-state prose
  holds a reading measure.

## 0.14.0

The conduits: the local tier and Claude, connected in exactly one direction
each.

- **Escalate to Claude** in a local chat's menu: the conversation lands as a
  DRAFT in a new Claude chat, for you to read, edit and send. Nothing is
  auto-sent, and the local chat is untouched. A local model never calls
  Claude itself; the other direction is `huginn llm` / huginn-side agents
  delegating TO the tier.
- **"New local chat"** in the command palette, beside New Ask/Act.

## 0.13.0

The journey wave: how the local tier is discovered, entered and lived with.

- **The app keeps this machine's CLI current.** Updating the desktop used to
  leave yesterday's `huginn` in the terminal beside it. On launch the app now
  quietly brings along whatever huginn files the machine already has — the
  client script and any fetched satellites — with the same validation the
  CLI's own updater uses (parse check, `.bak` kept, atomic swap) and the same
  pinned repo. Presence is the consent: nothing is installed onto a machine
  that never had it, and the elevated service copies on a serving box stay
  with `huginn local update`. Settings' "This install" says what happened.
- **"+ Local"** beside "+ Ask / + Act": one click, a chat on whichever machine
  is serving. Present only while one is — a door onto a refusal is a fake
  control.
- **A first-launch offer card** in the chats list: this PC may be able to
  serve local AI. "Set up" opens the door, either button dismisses it
  forever, and it never appears once anything already serves.
- **"waking the local model…"** between send and first token on a local chat —
  a cold model takes up to ~30s to load, and a bare spinner read as a hang.
- **"(this device)"** on the Devices page marks the machine you are sitting
  at, in words, without a badge.

## 0.12.0

The audit wave: a six-surface review of the local-AI features in real use,
every finding adversarially verified against the code before it was fixed.

- The Devices rail badge and the footer count machines, matching the merged
  list — one box was still counted twice in both.
- **Model menus tell the truth about a started chat**: a chat with history is
  pinned to its family and machine, so its menu offers only what the daemon
  will accept — and an unstarted chat may go anywhere, including back to the
  host default, which the menu offers whenever clearing is legal.
- **Forget forgets the machine** — both credentials at once (it silently kept
  one) — and its dialog names the serving services that would re-enrol.
- **A refused send costs nothing typed**: the message returns to the composer
  instead of sitting on screen as a delivered bubble with the spinner stuck.
- Ctrl N and the command palette report a failed chat-create instead of doing
  silently nothing; multi-select delete survives one refusal, finishes the
  rest and NAMES what was refused; the two delete confirms now agree about
  what is actually deleted (huginn's record — the transcript on the host
  stays).
- Refusals from Ask here / Forget / Run now stay on screen instead of being
  wiped by the next 5-second poll.
- **"Serve local AI from this PC" has no dead ends**: stopping offers the way
  back on; an install in flight survives leaving Settings; a machine-wide
  Windows install is recognised from a fresh user profile; an engine serving
  zero models is called exactly that; the healthy line warns when the runner
  service is down; a rotated daemon token reaches the services.
- The Round editor no longer shows a permanently dead chip named for a
  serving credential.

## 0.11.0

- **One machine, one card** (shared with the phone): a PC that both runs work
  and serves local AI is one entry in Devices now, with each capability on
  its own line, instead of appearing as itself and again as "<name>-llm".
  Chat model menus title local rows by the machine's own name.
- This machine's own enrolment now names its machine key, so a renamed
  device still folds into one object with its serving half.

## 0.10.3

- **Local-AI setup works on current Node.** The fetched manager is
  syntax-checked before install; the check ran on a `.tmp`-named download,
  and modern Node (22+, including the LTS the installer now offers) refuses
  to even parse an unknown extension — so a machine with brand-new Node hit
  "failed its syntax check: node:internal/modules/esm/get_format" before
  anything ran. Downloads are checked under a `.js` name now; the installed
  files are unchanged.

## 0.10.2

- **The installers carry the Node.js dependency now**, instead of the app's
  error message teaching it after the fact. The Windows installer detects a
  machine without node and offers to install Node.js LTS through winget — the
  one administrator prompt belongs to the signed Node.js package, never to
  this unsigned per-user installer, and silent upgrade installs skip the
  offer entirely. The Linux .deb declares `Recommends: nodejs`, so apt brings
  it by default while `--no-install-recommends` can still decline. The base
  app runs fine without node either way — only serving local AI models and
  running device work need it, and declining the offer only postpones those.

## 0.10.1

- **Local-AI setup finds node like a person would.** The first field run hit
  "node was not found" on a machine that runs claude fine — the native claude
  build needs no node, and a GUI app's PATH is not a terminal's. The app now
  probes the standard install locations (Program Files, the nvm symlink,
  /usr/local/bin and friends) and proves each candidate with `--version`;
  when node is genuinely absent, the message names the exact install step
  instead of a stale assumption. The elevated step also uses the resolved,
  quoted node path — `C:\Program Files` carries a space.

## 0.10.0

- **Set up local AI from Settings.** "Serve local AI from this PC" can now do
  the whole thing instead of pointing at a terminal: one click shows this
  machine's real plan — hardware class, the exact models and sizes, the disk
  check — as a card, and only a click on the sized button downloads and turns
  it on. Same manager, same consent, same refusals as `huginn local on`; the
  terminal door still works. On Windows the services install behind a single
  administrator (UAC) prompt, and stopping is elevated the same way now —
  which the old Stop button quietly was not.
- Serving still cannot be flipped from another machine: this door exists only
  on the machine itself.

## 0.9.0

- **Local models in the chat model menu** (shared with the phone): rows named
  after the serving machine, Ask-only chats that say so, no effort control for
  a model that has none, and session menus that never offer what a session
  cannot run.
- **Settings gains "Serve local AI from this PC"** — a door to the same
  manager the `huginn local` command drives: live status of what this machine
  serves, and a stop control. Setting up stays a terminal act on the machine
  itself, and serving is never remotely flippable.
- The Devices screen explains a serving machine instead of offering it
  Ask/Act buttons that could never work.

## 0.8.15

- **A Round's model and effort can now be changed after creation** — the
  shared client API omitted both fields from round updates while the daemon
  accepted them all along. An empty value clears back to the host default.

## 0.8.14

- **Forget now asks first**, as the phone already did. It sat directly beside
  "Ask here" and "Act here" and fired immediately — and what it does is easy to
  misread: the machine comes back with the same id under a minute later, because
  a runner that is still running simply re-enrols. So the button looked like it
  had done nothing, when what it had actually done was kill whatever that device
  was running. Same words as the phone's dialog, deliberately.
- A device that has not asked for work since huginn restarted reads "free? not
  asked for work since huginn restarted" rather than "idle".

## 0.8.13

- **"Mark done" on a round that has reported something** — the status mark goes
  quiet and the line reads "read", with the report untouched and still readable.
  Undo puts it back. Remembered against that run, so the next report arrives
  unanswered.

## 0.8.12

- A round that reports more findings than the daemon keeps now says both numbers
  — "500 items, showing 20" — rather than showing the kept count as the total.

The Compose Multiplatform desktop client, versioned separately from the phone
app and from the Electron desktop client. Its releases go to `/v1/desktop-kt`;
the Electron client's go to `/v1/desktop` and the two never mix — see
`scripts/release-desktop.sh`.

<!-- ───────────────────────────────────────────────────────────────────────────
     UNRELEASED — merge this into the next version's section.

     `release-desktop.sh` greps for `^## <version>$` and REFUSES to build without
     it, so this heading cannot ship as-is: rename it to the version being cut
     (and fold these notes in with whatever else that release carries). That
     refusal is deliberate — it is what stops a release going out with no notes.
     ─────────────────────────────────────────────────────────────────────────── -->

## 0.8.11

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

## 0.8.10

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

## 0.8.9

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

## 0.8.8

### Fixed
- **A question no longer covers the terminal or the controls.** 0.8.7 stopped the prompt card
  resizing the real terminal by floating it over the pane — which traded one problem for another:
  on the Screen tab it sat on top of the output and the controls underneath it.
  The card is back below the pane where it blocks nothing, and the viewport genuinely shrinks to
  make room. What makes that safe is the distinction the last two releases kept missing: **a
  prompt may take LAYOUT space, it may not change the REPORTED geometry.** The geometry report is
  now held while a question is up, so tmux never hears about the shrink — the terminal keeps its
  own shape and scrolls inside the shorter window instead of re-wrapping.

### Changed
- **Dropped "(Compose)" from the app name.** It is now just "Huginn Desktop" in the Start Menu,
  the uninstall entry, the installer, and the diagnostics header. The qualifier only ever existed
  to tell this client apart from the Electron one, which is gone.
  The rename is DISPLAY ONLY: the install directory and the uninstall registry key both key off
  `APP_ID` (`huginn-desktop-kt`), and the toast AUMID is untouched, so an upgrade cannot land
  beside the old copy, orphan its uninstall entry, or lose notification identity. The one thing
  that does move is the Start Menu folder, so the installer now deletes the old one by its literal
  pre-rename name.

### Changed
- **Dropped "(Compose)" from the app name.** It is now just "Huginn Desktop" in the Start Menu,
  the uninstall entry, the installer, and the diagnostics header. The qualifier only ever existed
  to tell this client apart from the Electron one, which is gone — so it had stopped saying
  anything and just made the name longer.
  The rename is DISPLAY ONLY: the install directory and the uninstall registry key both key off
  `APP_ID` (`huginn-desktop-kt`), and the toast AUMID is untouched, so an upgrade cannot land
  beside the old copy, orphan its uninstall entry, or lose notification identity. The one thing
  that does move is the Start Menu folder, so the installer now deletes the old one by its literal
  pre-rename name — otherwise a machine upgrading across this would keep a second, working, never-
  again-updated shortcut forever.

## 0.8.7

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

## 0.8.6

### Added
- **Copy link / Copy screen on the Screen tab.** The pane is a canvas, so there was nothing to
  select with a mouse either — the same gap the phone had, and the same fix, from the same shared
  code. A wrapped URL is rejoined using the pane's real column count; the screen copy reflows
  nothing.

## 0.8.5

### Added
- **New round, and Edit on every row.** The Rounds pane could show and run scheduled jobs but not
  make one — that needed curl. The editor replaces the list rather than floating over it: it is a
  form with seven decisions in it, and a dialog would put half of them behind a scrollbar inside
  a scrollbar. Shared with the phone, so a schedule cannot be written two different ways.
- Clicking a Round that has never run opens the Round instead of doing nothing.

### Fixed
- The empty state told you to "create one from the daemon". You can create one from here now.

## 0.8.4

### Changed
- The device rows are now the same composable the phone draws, which gained a confirm-before-
  forget and a line saying where scope is actually set. The desktop keeps its own empty state,
  since "turn on the toggle in Settings" is advice only this app can give — and it now also
  names `huginn device on` for machines that have no desktop app at all.

## 0.8.3

### Changed
- A round's Pause is a word beside Run now rather than a filled Switch, and the status dot sits
  on the title line. Shared with the phone — one composable, both clients.

### Fixed
- A finished round no longer shows suggestion chips above its "kept for review" note.

## 0.8.2

### Fixed
- **This machine was enrolling but never being given work.** The runner is kept in step with
  its setting from the app's five-second poll, and `start()` cancelled and relaunched
  unconditionally — so the loop was torn down every five seconds and could never hold a
  25-second long poll open. Measured against the live host: **518 registrations in 45 minutes
  and 4 work polls**, with every job queued to this machine sitting untouched until the daemon
  declared it silent. It looked healthy throughout, because registering and beating are short
  requests that always succeeded; only the one request that is *supposed* to be silent was
  being killed. `start()` is now idempotent.
- A transient poll failure no longer costs the enrolment — it is caught at the poll rather
  than unwinding to a re-enrol, so a flaky link stops producing a stream of registrations.
- Stopping the runner destroys the child it spawned. A cancelled coroutine stops reading, but
  the process it started keeps running with nobody listening.

## 0.8.1

### Added
- **A chat that runs on another machine is badged with its name**, ahead of the act mark —
  which machine a chat is changing matters more than that it can. Only ever drawn for a remote
  chat; the common case needs no label, and marking every row would stop the unusual one
  standing out.
- **A finished round replaces its composer with a note.** The run has ended and is kept for
  reading; the host refuses a send with 409, so offering an input that cannot deliver would be
  a small dishonesty.

## 0.8.0

### Give Huginn access to this PC

This machine can now offer itself to huginn as a place to run work — the feature the desktop
client was always the right home for, because it is already installed, already trusted, and
already running.

- **A Devices destination.** Every machine enrolled with the daemon, what it is willing to do,
  and the one control that matters here: start something on it. Ask here, Act here, Forget.
  Not a management console — a device's settings live ON that device, which is the point of the
  scope model — so this reads state and starts work.
- **The runner, in Settings.** One switch, a scope (Look / Work / Own), the folder a Work run
  starts in, and an optional path to the CLI for when `PATH` does not carry it. Off by default
  and it stays that way: a feature that arrives already on is one nobody consented to.
  - Nothing listens on a port. The app asks huginn for work and posts results back, so a laptop
    away from home behaves exactly like the desktop next door.
  - **The argv is built here, from this machine's own scope.** The daemon sends a request and no
    authority; if it sent tool grants, whoever held its bearer token would hold this computer.
  - **Locked means read-only.** While the screen is locked the machine drops to Look and refuses
    Act — not because a lock screen is a boundary, but because nobody is there to catch a bad
    call. Windows and Linux are detected; where detection is unavailable the machine reports
    itself as locked and will only ever Look, and Settings says so rather than leaving you to
    wonder why Act is refused.
  - Work scope is stated plainly as **the folder a run starts in, not a sandbox** — a command
    that is allowed to run can leave any folder, and overstating a fence is worse than not
    having one.
- **A Rounds destination.** The host's scheduled work, its cadence in words, what it last found,
  and Run now. Full width, because a Round row already carries its whole report.

### Fixed
- **A reused session name showed the DEAD session's conversation.** Same fix as the phone: a
  changed `claudeSessionId` now resets the transcript window instead of appending to it, and the
  read offset goes with it.

## 0.7.0

### The rail speaks icon

The nav rail's text tabs — Chats, Sessions, Status — repeated the header of
the very pane they opened: two adjacent columns saying the same word. Each tab
is now an icon (a chat bubble, a terminal, a gauge; Settings keeps its gear at
the foot), with the word on hover and in the accessibility description, and
the rail slims from 104dp to 52dp — the width goes to the panes that carry
actual content. Everything the rail already told you stays: the count under
the icon, the attention dot (now riding the icon's shoulder), and the same
selection wash the open list row uses.

## 0.6.0

### Updates come from GitHub now

The desktop client updates itself from the project's public GitHub releases
instead of the private daemon feed — huginn is a public project, so its updates
are not siloed to it. The safety property is unchanged: the source is still a
compile-time constant (the repo, never a Settings value), the download is HTTPS,
and every installer is verified against the sha256 in the release manifest before
it can be run. An already-installed 0.5.x client updates to this version over the
old feed, once; from here on it is GitHub.

### Context used, and when a session is compacting

The session header shows a "context used" meter (it tints when the window is
nearly full), and both the list and the header show a **Compacting…** marker
while a session is rewriting its context. The session menu gains **Compact
context**, which reclaims context without opening the pane.

### Multi-part questions point you the right way

A question that carries several parts can't be answered by one button tap, so its
card now says so and offers to jump to the Screen tab, where the parts are stepped
through — instead of a button that quietly answers the wrong thing.

## 0.5.0

### Wind down a session

Alongside "End session" the session menu now has **Wind down…**: it sends Claude
a wrap-up instruction (finish outstanding items, commit, prepare to end) and —
when the host has auto-end on — the session ends itself once it settles. A
wrap-up that turns into a question keeps the session open. It only sends a
message, so unlike End it is not destructive and your draft is left alone.

### Questions read right, every time

The question card is rebuilt on the host's fused prompt: the exact option text
(no longer whatever fitted the pane width), the one-line description under each
option, and an "N of N" marker when a dialog carries more than one question. When
Claude asks something the host cannot read off the screen at all, a card still
appears; answering it verifies against the live screen and, if it has to, sends
you to the Screen tab. A multi-select toggled directly in tmux is no longer
reverted when you press Answer.

### Photo thumbnails

A photo you attached shows as an actual thumbnail in the history, not a "photo
attached" line. (It falls back to the line if the file has been removed on the
host.)

### Up and down through what you have sent

The composer remembers what you have sent, per chat and per session: Up and Down
walk back through it like a shell, and it survives a restart. On the Screen tab
with live keyboard on, the arrows go to the pane as before.

## 0.4.0

### The raven

The Huginn raven — the same dark mark the phone app now carries — everywhere
this client shows an identity: the window and taskbar icon (which until now was
Java's default coffee cup), the Windows installer and its Start Menu shortcut,
the .deb's desktop entry, and the tray. The tray keeps its state colours
(grey idle, blue working, amber attention) but the dot is a raven now; attention
additionally carries a badge dot so it still reads on a monochrome tray theme.
Window and tray icons stay drawn in code rather than shipped as files, so they
cannot go missing from a package; the installer icons come from
`packaging/huginn.ico` / `huginn.png`, generated from `assets/brand/`.

### Enter sends

Both composers wanted Ctrl+Enter to send and treated a plain Enter as a newline.
That was deliberate once — a guard against firing off half-written messages — but
it reads as a broken send, because every other chat you use sends on Enter.

Enter sends now, in chats and sessions alike. Shift+Enter gives you a new line,
and Ctrl+Enter still sends if that is what your hands have learned.

## 0.3.3

Sessions can be started from here now, and the conversation is the whole
conversation.

### You can start a session without SSHing in

The Sessions list could open, rename and end sessions but never make one — it
even said so, in the empty state — so starting one from a desk meant logging into
the host. There is a **+ New** button now. It refuses a name the host would
refuse, and one that is already taken, while you type rather than after the
round trip. Claude Code starts in the new session automatically.

One thing worth knowing: tmux quietly rewrites some characters, so a session you
call `notes.today` is really called `notes_today`. The app now follows the name
tmux actually used rather than the one you typed — before this it would have
opened a session that does not exist.

### The Conversation tab holds the whole session

It used to show the tail and say "Showing the most recent part of this session."
On a long session that was a sliver — measured on a real transcript here, 51
messages out of 3452 — and there was no way to ask for the rest.

Scroll to the top and there is a **Load earlier messages** link, until you reach
the beginning of the conversation. Each click fetches one page, so a long session
stays quick to open.

That warning belongs to the **Screen** tab, where it stays: a Claude pane runs on
the terminal's alternate screen and genuinely has no scrollback. The transcript
always had the full history — only the reader was capped.

Needs **huginn-appd 2.54.0** or newer for the history.

### Scrolling up in a live session no longer snaps back

Reported in 0.3.2's notes as fixed; this is the release that carries it to the
session view as well as the chat view.

### A message sent during an upload could disappear, in sessions too

Same as the chat fix in 0.3.2, applied to the session composer.

## 0.3.2

Windows notifications should work for the first time, questions come back to the
conversation view, and a message you send while a file is uploading can no longer
vanish.

### Windows notifications never had an identity

Windows files every notification under the calling app's identity and throws it
away — silently, no error, nothing in any log — if that identity does not match an
installed Start Menu shortcut. This app has always said it needed that stamp; the
installer never applied it. So on Windows the toasts were almost certainly going
nowhere, and worse than nowhere: while this app is open it tells the daemon it is
handling notifications, which holds back the Telegram message that would otherwise
have reached you. It swallowed the notice and the fallback.

The installer now stamps the identity, and registers a name for it so the app
appears in Settings > Notifications — being unable to find it there is the other
way toasts disappear without saying anything.

This one cannot be tested from the build host, because there is no Windows machine
in the loop. If notifications still do not arrive after this update, that is worth
knowing quickly.

### Scrolling up in a live session no longer snaps back

The follower stopped following when you dragged the list with a finger — which is
the right rule on a phone, and meaningless with a mouse, because a wheel does not
produce a drag. On the desktop it meant the latch could never be released: scroll
up to read something while Claude is still typing and the next token pulls you
back to the bottom. A wheel or trackpad scroll now counts as taking control, the
same way a drag does.

### A message sent during an upload could disappear

Attach something large, type a message, press send, then switch to another chat
or session while the upload is still going: the composer had already emptied, the
send was cancelled with it, and the message was gone with nothing left to retry
from. The text comes back to the composer now if the send cannot be completed.

### The update section stops reporting a problem you already fixed

The app checks for updates at launch — which on a fresh install is before you
have typed a token, so the first check failed and Settings said "update check
failed" for four hours no matter what you did about it. A failed check now
retries within half a minute, backing off while the problem persists, and any
wait ends the moment the token changes — because the token is the thing that
was usually wrong.

### Quitting no longer forgets the last thing you opened

The remembered position is written on a short delay so that walking a list is
not a disk write per key repeat — but that means the change most likely to be
lost was the last one you made, the one just before quitting. Both ways out of
the app now write it immediately.

### Not in this release, but you already have it

Questions and permission prompts had stopped appearing in the conversation view
on desktop and phone alike, leaving the raw Screen tab as the only way to
answer. That was the host reading the pane with an outdated idea of what Claude
Code draws under a question, and it was fixed on the host (2.52.2) — both
clients got it at once, no update required.

## 0.3.1

Nothing new. Six things that were wrong, five of them found by using the app
rather than by reading it, and the worst of them a way to lose your token.

### Live typing put junk in the pane

Every capital letter and every shifted symbol arrived with a stray glyph in
front of it: typing `ABC` into a live shell produced `￿A￿B￿C`. A bare
Shift press has no character, and the platform says so with a code point that
this app was reading as if it were one. Modifiers now send nothing. Because a
held modifier repeats, a slow Shift was spraying rather than prefixing.

Insert was refused by the host, and not quietly: keystrokes are batched into one
request, so a single Insert took every character typed alongside it down with
it. The host accepts it now, which means this release wants **huginn-appd
2.52.1 or newer**.

And the first keystroke after turning Live on was swallowed — the pane took
focus a moment after the click that asked for it, and whatever you typed in
between went nowhere. Turning Live on and typing `ls` put `s` in the pane.

### Your token could disappear on update

Saving settings replaced the file by renaming a temporary one over it, which on
Windows does not replace anything, fails, and returns a value the app was
ignoring. The first save worked because there was no file yet; every save after
it silently did nothing. The visible cost was a token that vanished across an
update. Settings are now swapped atomically, the file is left readable only by
you, and a settings file that cannot be parsed is copied aside before defaults
land on top of it rather than being overwritten with no trace.

If your token went missing on the way here, enter it once more. It will stay
this time.

### The installer no longer half-installs over a running app

Updating while the app was open left the old files locked and the new ones
partly written, and said nothing about it. The installer now finds the running
app, asks it to close, and — because this app hides to the tray rather than
exiting — ends it outright if it will not. It refuses to continue rather than
proceeding into a broken install.

### Drafts, the status bar, and where the window opens

A message half-typed into a session was discarded the moment you looked at
anything else. Session drafts are now kept the way chat drafts already were:
they survive switching, and they survive a restart. They follow a session that
gets renamed, and they are cleaned up when one is killed.

The bar along the foot had a single error slot that only a click could clear,
so the first failure of a run pinned itself there for the rest of the session —
which is why it could read `unauthorized` while you sat watching a session
stream. Each source now reports its own state and a success clears it.

The window opens where you left it: Chats or Sessions, and the thing you had
open, if it is still there. Glancing at Status or Settings does not count, and
an install that has never recorded a position opens on Sessions.

### Still not proven

The same as 0.3.0 — Windows notifications, the answer buttons on them, and the
interface on real graphics hardware. The live-typing fixes above were verified
by typing into a real pane on huginn, so they are proven on Linux and reasoned
on Windows.

## 0.3.0

The polish release. The app worked; it did not yet feel finished. Three passes:
what the phone can do and this could not, what a mouse-and-keyboard machine
should have, and how densely the whole thing sits.

### The chat was showing you less than the phone was

It read the daemon's flat summary of a conversation, which contains no thinking
records and no tool results — so no amount of rendering could have shown them.
It now reads the same transcript the phone reads. Tool cards open onto what the
tool actually returned, thinking appears, and a fan-out folds into one row you
can expand.

Suggestions exist now, in chats and in sessions: at the end of a turn, a few
things you might say next, which fill the box rather than sending themselves.
Drafts survive closing the app. Model, effort and mode can be changed, and go
quiet mid-turn because the host fixes those when a run starts. Chats can be
renamed and deleted, and when the host refuses — it will not delete a chat with
a run in flight — it says so in its own words. A message sent while something is
already running appears where it will land, marked as waiting.

### The session view can show you what the work is doing

A strip above the composer while a session is working: what it is doing, which
background shells are still going and for how long, how many agents are out.
Open it and each agent is there — what it was asked, what it is doing now, and
once it settles, its own account of what it found. It stays for a few minutes
after the work ends, because that is exactly when those conclusions become worth
reading, and vanishing then would be the worst possible moment.

### It behaves like a desktop program

Right-click a chat or a session for everything you can do to it. Hover a state
dot and it tells you which state and for how long. The window remembers its size
and where the pane divider was. Ctrl and Shift select more than one row, and the
menu addresses them together. Along the foot, a line that says which route you
are on, whether the watch stream is attached, what is working, and what is
waiting on a human — it replaced an error banner that used to shove the whole
view down whenever the network hiccuped.

### It sits more tightly

List rows, the rail, the palette and the transcript itself are all closer than
they were: the rhythm that reads as comfortable under a thumb reads as loose
under a mouse, where the eye travels further and you are scanning rather than
dwelling. The phone is untouched — it keeps its own spacing, and the difference
is a setting the window chooses rather than two copies of the same screen.

### Still not proven

The same three as 0.2.0: Windows notifications, the answer buttons on them, and
the interface on real graphics hardware.

## 0.2.0

The release that makes this worth living in rather than looking at. Everything
here exists because the Electron client has it and this one did not.

### It tells you when something needs you

A notification router driven by the watch stream: a session asking a question
raises one, a chat finishing raises a quieter one, and both are taken back down
when the question is answered or you open the thing they were about. Finishes
are counted rather than watched for, because a run that starts and ends between
two glances was never seen running at all. The first look after launch teaches
it what is already true instead of announcing all of it.

On Windows the toast carries the answer buttons, and each one is stamped with
the question's fingerprint — so a button clicked after the pane has moved on is
refused rather than landing somewhere it did not belong. Elsewhere, and if
anything about that path fails, it falls back to a plain notification rather
than going quiet.

There is a tray icon that says at a glance whether anything wants you, and the
window can close to it and keep listening.

### It takes what you give it

Paste a screenshot, drop a file, or pick one. Images are shrunk before they are
sent, because a twelve-megapixel screenshot costs tokens for pixels no model can
use. Anything else streams from disk rather than through memory, so sending a
large file is not an act of faith.

### It can be driven from the keyboard

Ctrl+K finds any chat or session, and does not make you spell them — `hdk` is
enough for `huginn-desktop-kt`. Ctrl+1/2/3 and Ctrl+, move between views, Ctrl+N
starts a chat, Alt with the arrow keys walks the list without making you leave
what you were typing, Esc steps back, and F1 lists all of it. Nothing steals a
keystroke while you are writing.

### It handles accounts, and it will tell you what is wrong

Saved logins with their weekly usage, switching between them, and adding one —
including the two answers a hopeful interface hides: that the login you just
added was already there, or that the token now saved belongs to somebody other
than the account you meant.

Settings can also copy a description of this install for pasting into a chat
when something looks wrong. Your token is not in it, and a test asserts that
from every field it could have leaked through.

### Still not proven

The Windows notification path, the answer buttons on it, and the whole interface
on real graphics hardware. Everything so far was verified on a Linux box with a
software renderer; the parts only Windows can answer are still open.

## 0.1.0

First packaged build, and the first that can replace itself.

### It installs on Windows, and nothing but this Linux box built it

There is a Windows installer now, produced end to end on huginn. `jpackage`
cannot cross-compile — on Linux its only valid output types are app-image, rpm
and deb — so the Windows one runs under wine, against a Windows runtime image
linked from Windows jmods, and Linux `makensis` wraps the result. The Linux
`.deb` comes from Compose's own packaging. The two builds share every jar except
skiko, which ships a native per platform and is resolved through a configuration
of its own; a single global declaration is what once put a Linux renderer inside
a Windows package.

The installer is deliberately its own application as far as Windows is
concerned: its own directory, Start Menu entry, uninstall key and executable
name, so it can sit beside the Electron client until that one retires.

### It checks for its own updates

On launch and every four hours the app asks huginn for the newest release,
compares it against its own version, downloads the build for its platform and
checks the file against the SHA-256 the release listing already carries. Then it
stops and says it is ready. Nothing installs itself: these builds are unsigned,
and an application that relaunches into new code without being asked is one you
cannot tell apart from something that went wrong.

Where updates come from is fixed in the program itself and is not the server
address in Settings. That address is editable — it has to be, because which one
reaches huginn depends on which VPN is connected — and an update feed that
followed it would turn one mistyped host into permission to run an executable.
