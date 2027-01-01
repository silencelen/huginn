# Changelog — huginn-appd

The daemon versions independently of the clients. Its releases are tagged
`appd-vX.Y.Z` and their notes are cut from **this** file.

Backfilled 2026-08-14 for 2.55.1 → 2.59.1: appd previously had no changelog of its own, so
`scripts/github-release.sh` pointed the `appd` component at `mobile/CHANGELOG.md` — where appd
appeared only as a side-note on the app releases it happened to ship with. Three versions shipped
undocumented, and the notes-cutting matcher could fuse two sections when an app and an appd
version number collided. Entries below are reconstructed from the shipping commits.

## 3.34.0 — 2027-01-01

### Added
- API: a chat message can carry a name of the client's own (`mid`), and `GET /v1/chats/<id>?mid=` says whether the chat
  has had it. One that is said not to be there is not taken afterwards: 409 with `got`.

### Fixed
- A message goes in as soon as nobody has to answer any more: in auto mode right after an answer, also while the command
  that was allowed runs, and after news such as a sign-in.
- A message waits while another view of Claude Code has the keyboard: the transcript view (Ctrl+O), the agents view, an
  agent's own view, or a panel such as `/config`. It was lost there, or went to that agent or to a new session.
- A restart that you ask for closes the transcript view first. With that view open it waited ten minutes and was given up.
- Interrupt, wrapping up, `/compact`, archiving and `/context` are no longer refused while a command runs that was just
  allowed.
- A message that waits for a question of auto mode says so.
- In auto mode, Claude's question about a web page can be answered from the apps, and every question about a page says
  which page it is.
- "Wrap up and end" no longer ends a session in which a question has just come up.
- After a change of the model a session no longer shows the old one for up to a minute.
- A new session that is read before its Claude has started no longer stands without its conversation for up to a minute.
- Sonnet 5 is counted at $2/$10 per million tokens on every day. From 1 September on it was shown at $3/$15, a rise that
  was announced and never came.
- The note about waiting messages that a Stop has dropped has them whole. It had the first 300 letters of each.
- What Claude has said in a chat before a long tool call, and the call itself, are there while the tool runs. They were
  missing until it was done.
- A message that waits in a chat no longer vanishes for a second or more when its turn comes.
- When the link to the model breaks in the middle of an answer, the line with which Claude Code tells itself to go on is
  a note. It stood there as a message of yours.
- The number on the buddy's sign is right as soon as another session asks or is answered. It could be 25 seconds behind.
- After many sessions without Claude Code have been started at once, the server answers as quickly as ever.

## 3.33.1 — 2026-12-31

### Security
- A permission question that only the terminal shows, as when two wait at once, is announced with its command. An answer
  that goes on in the terminal's next row is left out of the notice, and so are all of them where the notice cannot say
  what they are for.
- Claude Code's own warning over a question ("Claude's automatic safety check flagged this action…") is in the notice,
  and `note` carries it to the apps.
- A password that goes over the end of a row in the terminal is hidden in a notice, too.
- Where two commands would look the same in the terminal, or two helpers want the very same one, an answer goes to the one on
  the screen, and to no other request.
- The fingerprints that bind an answer to its question are SHA-256. A notification from before the update may need its
  session opened to be answered.

### Fixed
- The questions, plans and permissions of Claude Code 2.1.355 are read in their new form, in narrow windows too: with all
  of their words, and without its own rows among the answers.
- A question that auto mode asks itself (No first, without numbers) is announced with what it is about and can be answered.
  Its session says that it needs you for as long as it stands, also while helpers go on working or its text is looked
  through (Ctrl O), and no longer once it is answered. This needs the new `huginn-claude-title`, which `server/setup.sh`
  installs.
- An answer given in the first moment of a question reaches it. It was lost, and the next one refused for a minute.
- That a command deletes files is said of a long one, and of one with emoji in it, too.
- One more question that waits behind the first no longer makes that a new one, and the same command asked for twice in a
  row is announced twice and can be answered twice.
- Where a helper's question stands on the screen, the notice and the list name that one, and not the session's own that
  waits behind it.
- What a large project costs, and its tokens, were far too low after a restart: the count stopped when the project's page
  was closed. It is counted to the end now.
- After a No without a note, and while a command runs after a Yes, a session no longer says that it needs you, and its
  notice goes. One whose turn was interrupted no longer reads as working.
- What Claude Code only tells, such as that a sign-in worked, no longer makes a session need you.
- A notice of a permission waits a moment for its question to be drawn, so it says why Claude Code asks. Nothing is sent for
  one that is over by then.
- A session that was moved to another model at the end of its turn could be taken for one that is still on the old one.
- The server no longer stands still for a minute while a backup freezes its disk.
- A session that was archived just before a crash of tmux is not brought back.
- When sessions do not answer, or Claude Code's settings.json is broken, it says so plainly.

## 3.33.0 — 2026-12-30

### Added
- Messages that wait behind a question or a busy session can be seen and taken back on every device. From this
  version on they survive a restart of the server; the update to it still loses what waits at that moment.
- A session's row says what it asks, since when and until when, and a question that is over says how it ended:
  answered, refused, or taken back by Claude Code.
- A plan too long for a card can be read whole. What should change in it reaches Claude for long plans, too.
- "Always allow" comes with words for what it allows, deleting included.
- What the Overview of a session needs: its day (worked, waited, rested, helpers), about how much of the plan's week
  it used, counted from this update on, its cost and its helpers.
- Host tool `huginn-sessions` (list, show, send, answer, wait). `huginn-rounds` can start, pause and resume a round.
- A chat can be opened before Claude Code has named its session.

### Changed
- The buddy no longer worries when a session's context is nearly full or was compacted: that goes by itself.
- Apps load far less: answers are packed, and of a session's map only what is new is sent.
- A notice says what Claude wants, shows the start of the command and until when it waits, and marks what is not
  Huginn's own text. Passwords and keys that can be told as such are hidden in it.
- What you answer in a notice counts only for the question it came with.
- You are told once when a helper's question went unanswered, or when its refusal stopped the session. When one
  question ends and another waits, you hear of the new one.
- Restoring sessions waits for busy disks and brings them back in the folder they were started in. One notice says
  how long the server was down and which answers were cut off.
- Opus 5.6, Sonnet 5.5, Sonnet 5.6 and Haiku 5.5 are priced at their own rates, so what past days have cost changes
  once.
- Errors that people read say what happened and what they can do.
- Setup on a server whose /tmp is on disk: it is no longer emptied at every start. Files older than 30 days go, also
  while the server runs.

### Fixed
- Deleting or compressing the conversations of ended sessions leaves alone those that a chat, a round, a project or
  an archived session still needs. Chats lost theirs before.
- An archived session's original is only deleted when the archive's copy holds every byte of it, and a session is
  only ended for the archive once it is in there.
- A session that could not be archived goes on, and you are told why. An archive cut off by a stop of the server is
  finished or undone at the next start.
- A session you ended or archived no longer comes back empty after a restart. Changing the server's clock no longer
  delays or hastens the end of a session that wraps up.
- The storage cleanup deletes nothing when it cannot tell which chats and sessions there are, and says what to do. A
  chat with a damaged record is listed as "Damaged chat" and can be deleted, and one whose record is too large is
  named. Deleting very many old conversations takes longer than before; an app may stop waiting after a minute while
  the server goes on.
- A chat whose conversation was compressed opens again, without holding up the server.
- "Needs you" ends when the question is over, also when Claude Code took it back itself. An answer during the
  two-minute countdown is no longer refused.
- A verb meant for one session never reaches another that has taken its name.
- A message to a session that is still loading waits instead of blocking its restart, and one that was typed but not
  sent stays in the list with the reason. It is not taken back while it may still stand in a message box that cannot
  be seen.
- A session's numbers stay right when Claude Code removes a message, and helpers that began and ended between two
  looks are counted.
- A device is no longer reported offline for the time the server itself was down.
- A stuck disk no longer holds up answers. Short sessions no longer wait behind long ones.

## 3.32.0 — 2026-12-28

### Added
- What the buddy gets up to of its own accord, in the garden and in its houses, with what is left of it for those who
  come later.
- `GET /v1/sessions/<name>/screen?body=1`: what a session's question is about, such as the command that is to be
  approved.
- `GET /v1/garden/birth`: the birth certificate of any of the family.
- `GET /v1/buddy/sheet`: the garden in layers under one sky (`of=garden&layers=1`), the small pictures for the buddy's
  bubbles (`of=bubbles`), and more bushes that differ. A house says where its door opens, and a book of the library
  what it looks like large.

### Changed
- Snow, rain, leaves and blossom fall without a pattern, the whole moon is to be seen, and the bushes of hide and seek
  stand in the light and the weather of the land.

## 3.31.1 — 2026-12-27

### Fixed
- What the buddy says when a session has waited for an answer for a long time is gone soon after that session has its
  answer, instead of staying up for ten minutes. The same goes for what it says of an account with little left, once
  that has room again. Works with the apps as they are.

## 3.31.0 — 2026-12-26

### Added
- The buddy: `/v1/buddy`, `/v1/buddy/sheet`, its verbs, `/v1/garden`, `/v1/garden/works/<id>` and `/v1/garden/book`, and
  `buddy` in the watch digest. It sees counts and kinds of what happens on the server (tools used, test runs that failed
  or passed), never a name or any text. Its words and works come from sealed `claude -p` calls without tools, on the
  plan. `HUGINN_BUDDY=0` turns it off.
- Its garden goes by the server's time zone, or by a town set for it (`GET /v1/buddy/places`, `place` in `POST
  /v1/buddy/settings`). Towns and weather come from Open-Meteo, which is asked only once somebody looks for a town or
  has set one, and is told that name and roughly where it is.
- A session that Claude Code 2.1.339 or later stopped because the server's account changed reads as one that needs its
  person (`needs: "account"`), and one notice names all that stopped. It read as idle.
- One answer, and the others go on: after "Continue, and don't ask again" in one stopped session, the others that
  stopped over the same account are sent "Go on from where you stopped.", twenty seconds apart. Not where auto-resume is
  off, nor after more than a day, and only into a Claude Code that is known to read it.

### Changed
- A chat goes on by itself after an account switch, and the conversation so far is then sent under the new account
  (Claude Code 2.1.341 or later).
- A message to a session in which only a shell is left is refused with `reason: "shell"`, and nothing is typed. This
  includes a command sent there on purpose; typed without its Enter, or key by key, it still runs.
- A message that comes while `claude` starts waits up to eight seconds for its prompt box.
- The notice of an automatic account switch says which running sessions will stop for it.
- A project that is archived carries `archivedAt`.
- API lane: a call is counted before it is sent, at the most it can cost, so the monthly ceiling holds.
- A login whose token was renewed keeps its plan reading over a restart of the daemon.
- `ccQueue`: `items[].first` is the id a waiting message had before an edit first typed it back, and `changing` says
  that an edit is at work. An id from before an edit is still taken for its message. A parked `/screen` poll is answered
  when an edit begins and when it is over.

### Security
- No message is run by the login shell any more when Claude Code has ended, is just starting, or ends over a question,
  whatever the shell's prompt looks like. Known and left: `busybox sh`, `yash` and `tcsh`, and a shell behind `ssh`,
  `sudo` or an inner tmux.
- The question about another account goes out to push and Telegram without its options and its e-mail addresses, and the
  journal leaves them out as well.

### Fixed
- A message is sent once and whole while Claude Code starts, while an editor with a window of its own is open (Ctrl+G),
  and after a Claude Code was killed with the same message in its box.
- A message that went is not reported as unsent when the daemon itself was held up.
- Editing or deleting one of two waiting messages that say the same changes that one, not the first of them.
- Of two changes to waiting messages asked for at once, the second waits for the first instead of being refused.
- A session asked to wrap up that is stopped over its account first is not ended or archived.
- An answer given with arrow keys is still tracked after its session was renamed.
- Saving the headroom settings without a change does not write their file.
- With `CLAUDE_CODE_ACCESSIBILITY` set, a message that comes while `/fast`, `/effort` or `/mobile` is open is refused
  instead of lost.
- The installer copies every module under `lib/`, also from folders in it and through links.

## 3.30.14 — 2026-12-25

### Fixed
- A message is held back from the login shell when a question ends Claude Code. "No, exit" on the folder-trust
  question, "Exit and stop tasks" or "Move to background and exit" when `/exit` asks about background work, and both
  answers when it asks about a worktree, leave up to a second in which nothing on the screen says that Claude Code is
  ending. A message that had waited on the question was typed then, and the shell ran it as a command. Such a message
  now goes in only once Claude Code's prompt box is back and Claude Code is what reads the terminal. Where a shell came
  back instead, or no box within ten minutes, it is given back with an error.
- Claude Code 2.1.347 and later asks "This session belongs to another account" when a session goes on under another
  login than the one it was started with. The daemon did not know it for a question: a message was lost in it, and the
  Enter behind the message took the highlighted row, "Exit Claude Code". Messages now wait while it is up, and the apps
  offer it like any other question. Nothing answers it by itself.
- An answer given with arrow keys waits until the caret has moved before it presses the next key. On a pane that redrew
  late, the row after the chosen one was taken.
- Tests: the account and worktree questions from Claude Code 2.1.355, a stand-in that asks them and ends the way Claude
  Code ends in both renderers, and the message checked against a real shell after each. Several timing tests are steadier
  on a busy machine.

## 3.30.13 — 2026-12-22

### Fixed
- A restart in the inline renderer relaunches the session again. After the Enter on the
  slash-command menu, Claude Code keeps its last frame (the prompt box and the menu) on screen and
  prints `Resume this session with:` and the resume command under it for about half a second while
  it exits. 3.30.12 read that screen as a dialog and held the restart while the `/exit` ran, so the
  session was left at its shell instead of being relaunched. Those two lines, when they are the last
  thing on the screen, are now read as the exit they are. Any other screen that reads as a dialog
  after the `/exit` is looked at once more about a second later before the restart holds on it, so
  an exit drawn some other way that ends within that second is not taken for one either.
- Tests: captures from Claude Code 2.1.322 and 2.1.355 of the exit frame in both renderers, and of
  the menu at 100x32; the quit path run on them (the exit lines, only the first of them drawn, an
  exit that never ends) and on a real dialog after the Enter, held at the second look; and the test
  stand-in ends `/exit` the same way, so a restart through the menu is checked end to end with the
  exit frame up.

## 3.30.12 — 2026-12-22

### Fixed
- Restarting a session gets past Claude Code's slash-command menu again. In the inline renderer,
  the `/exit` a restart types opens that menu under the prompt box, and its highlighted row read
  as a dialog. Every restart then held with `/exit` left typed in the box, so the automatic
  restart never cycled a session. The menu is now recognised only when the box holds exactly
  `/exit`, the highlighted row is `/exit` and every other row is a command row in the menu's own
  columns; the Enter then runs it from the menu. Any other text under or in the box still holds
  the restart. The restart's other reads after it types `/exit` read the menu the same way: a
  held `/exit` is cleared again, and the menu still drawn just after the Enter is no longer taken
  for a dialog.
- A restart waits for its own `/exit` when Claude Code draws it late. On a busy host the box could
  still read empty when the restart looked; the restart took that for someone else's text, and
  the `/exit` that appeared a moment later stayed in the box for good. The restart now looks again
  in the same attempt for at least five seconds (also when only part of it is drawn) and gives up
  as before if it never shows; an `/exit` drawn even later still stays in the box.
- Tests: captures from Claude Code 2.1.322 and 2.1.355 of the menu `/exit` opens in the inline and
  fullscreen renderers, and of the box after the menu is cleared; the restart's quit path run on
  the inline captures (the menu, a late draw, a turn at the last look, the menu still up after the
  Enter, and guards for a person's own `/exit`, their words, a real dialog and an `/exit` that never
  shows); and the test stand-in draws the inline menu so a restart through it is checked end to end.

## 3.30.11 — 2026-12-22

### Fixed
- Claude Code 2.1.355 redrew several screens the daemon reads. This release reads both the new and the old forms:
  - The `/model` picker is recognised again. Its footer is now lowercase (`esc to cancel`), and a picker that read as
    no picker left the in-session model switch unable to use it.
  - The folder-trust dialog now asks "Trust this folder?", and is recognised as the trust question again.
  - The `← 1 agent` item at the end of the mode line is Claude Code's agent switcher, not background work. Read as
    work, it held every restart without typing `/exit`.
  - Side questions (`/btw`) in the inline view are read again: the footer is lowercase, and a rule carrying the
    session's name now sits under the command's echo. The prompt box coming back under that rule again counts as the
    side question closed.
  - Session previews no longer show the prompt box's top rule, which now carries the session's name, or the `/buddy`
    hint.
- Tests: captures from Claude Code 2.1.355 of the picker, the model-switch confirmation, the trust dialog, the mode
  line with and without a background shell, the exit prompt over background work and the inline side question.

## 3.30.10 — 2026-12-14

### Fixed
- Queued-message bubbles no longer pile up at the bottom of a chat after the messages were sent. Claude Code records a
  message from another session with its hop-chain when it is queued but without it when it is taken mid-turn; the
  queue reader now pairs the two, so it no longer keeps a stand-in that made it lose track of which message Claude took.
- Deleting or editing a queued message that Claude Code no longer holds now answers "This message isn't queued any
  more" (result `gone`) and drops the stale bubbles, instead of "Couldn't tell what's queued; nothing was changed". It
  answers `gone` only when Up visibly recalled an earlier prompt, the prompt was cleared and no message came back;
  every other case answers `unknown` with the reason.
- Editing a queued message now reads the screen before every key it uses to clear the prompt and before typing each
  message back. It presses nothing into a dialog, an unreadable screen or words someone typed, stops when the screen
  does not answer a key, waits for a message that shows up before its record and then edits it normally instead of
  erasing it, and types messages back only into an empty prompt. Messages it could not put back are listed to send
  again; messages still in the prompt are not.
- A quick chat made in the same second as the alert watcher's last look, and already answered when the watcher first
  saw it, now announces its finish; its whole-second creation time was compared with the look's millisecond time.
- A message from another session that was taken mid-turn is drawn once, not twice, when a chat is first opened.
- Tests: new checks for the paths above; the session-list preview memo test again leaves out the usage check's
  off-loop transcript reads, and the push test's first look waits until the watcher has seen its chat.

### Changed
- The API reference lists the queued-message edit and delete route and its results.

## 3.30.9 — 2026-12-14

### Fixed
- After a model switch the daemon could not confirm, its clean-up no longer erases a lone `s` the person typed into
  the input box. It first reads the switch's record again: when Claude Code has recorded the switch, or the read does
  not come back, the `s` is the person's and no key is sent. Only a read that comes back with no record still clears
  the switch's own stray `s`.
- A restart is no longer held by reply text. A row of the progress words Claude Code draws without a glyph
  ("Compacting conversation", "Running 3 Explore agents") counts as working only when its ellipsis was cut onto the
  next row at the pane's width, and the background count reads the mode hint under the input box rather than from
  reply rows above it (the last rows are still read when a dialog replaced the box).
- Tests: new checks for both paths; the rename guard's test session runs the tests' stand-in Claude Code by its path,
  and test patterns built from names escape every special character.

## 3.30.8 — 2026-12-12

### Fixed
- After tmux refuses the Enter of its own `/model`, the model switch presses Escape only when a fresh look shows the
  box holding exactly that `/model` (or the picker or confirmation it opened); on a box it cannot read it types nothing.
  Its clean-up clears a lone `s` only when a look showed its own `s` in the box, and never clears a `/model` the person
  typed after the picker opened.
- A restart no longer presses Enter on its `/exit` while Claude Code is compacting the conversation or running agents
  and draws those rows without a spinner glyph.
- When the daemon cannot read the input box's top line, it no longer takes an older box drawn higher up the screen for
  the current one: a box above counts only when it is in shell mode, where nothing is sent. A shell command is typed
  only into a box the daemon can read, and is refused before anything is typed otherwise.
- Tests: new checks for the paths above; the tests' stand-in model picker now draws what is typed into it.

## 3.30.7 — 2026-12-12

### Fixed
- When Claude Code shows a label in the top line of its input box (fast mode, the effort level, ultracode, or the
  history position while browsing history), the daemon now reads that box as the input box. A message, a queued
  command or a `/context` refresh is no longer typed into it while it is in shell mode (`!`), where Enter would run the
  text as a shell command; a draft in it is held; and a model switch clears only its own `/model` from it. A shell-mode
  box whose top line the daemon cannot read at all gets no message either, and a shell command sent to one is refused
  before anything is typed.
- The push registry (push.json) is kept in memory and saved off the event loop, so sending a push or answering a phone
  no longer waits on a slow disk. A phone's registration is answered once it is saved.
- Tests: new checks for the labelled input box, for a shell-mode box the daemon cannot read and for push.json in
  memory; two push tests now follow the file into memory (one restarts its daemon to read a damaged file, one also
  records background saves).

## 3.30.6 — 2026-12-11

### Fixed
- The usage check no longer reads session transcripts on the main thread. It reads them in the background, at most four
  at a time, and reads a transcript again only when it has changed. A read that does not come back within 5 seconds
  decides nothing for that session. A model switch then types no key; its clean-up presses Escape or Ctrl-U only after a
  fresh look at the screen and never on text a person typed, and a "Switch model?" question it raised is cancelled
  instead of being left open.
- Pressing Stop while a chat or a scheduled Round waits for a usage limit to reset now cancels its automatic re-run, and
  the chat shows a note saying so. Deleting a Round does the same for a run waiting on the reset. Nothing is sent after
  either, also across a restart. A Stop or a delete that cannot be saved says the re-run may still happen and can be
  tried again, and a later turn that meets the limit gets its own full set of re-runs.
- A restart presses Enter on `/exit` only on a screen read taken last, when the input box holds exactly the `/exit` the
  restart typed and Claude Code is running no turn of its own. Its working row is seen at any height above the box, also
  when a narrow pane wraps it, and a row waiting on work to finish counts too. An `/exit` typed by hand is never sent or
  cleared, a read that does not come back presses nothing, a restart types at most two `/exit`, and a diff or a bulleted
  list on screen no longer holds a restart. When a dropped restart leaves its `/exit` in the box, the journal says so once.
- The daily push check no longer overlaps a dead-token cleanup already running for the same phone: it leaves that phone
  to the cleanup and checks again on its next run, so a phone's token is never dropped while its entry is still saved on
  disk.
- Tests: six timing-sensitive tests now wait for the event they check or allow more time on a busy machine, and new
  checks cover the paths above.

## 3.30.5 — 2026-12-11

### Fixed
- A slow disk no longer stalls the daemon through its state files and reads. The session registry and session notes
  are saved off the event loop (one write per file at a time, the newest change wins). The transcript reads behind
  `/suggestions`, `/transcript/index` and the send queue's checks, the recent-directories walk, the archive list and the
  registry read for the session list all run off the event loop too, and the person index is parsed in small pieces.
  A walk that is stuck answers with its last result, marked stale.
- A change to the session list or to session notes is answered once the save that carries it is on disk. When the disk
  takes longer than 5 s the answer is a 503 that says the change is kept and its write is not confirmed yet; the change
  is written as soon as the disk answers. A session list that saved something waits the same way; a list that saved
  nothing never waits, and a list never returns notes older than a save it reported done. On stop the daemon waits up to
  30 s for these saves, answers every request still waiting on one, and names any file it could not write.
- Ending and archiving a session no longer waits for the archive cap. The cap runs right after the answer, one pass at
  a time; it walks again while records change and checks each record on disk before removing it.
- An automated send is never typed over a message the person sent, over transcript lines not yet read, or on a screen
  read made before the send queue's last wait. A transcript that ends in a half-written line holds automated sends
  until the line is whole, and the journal says so. `/suggestions` asks the model once per transcript size, and an older
  answer never replaces a newer one.
- Restarts type more carefully. A restart types nothing into a session whose pane shows background work under the input
  box, the only place it reads that hint: a requested restart waits as `background` until the hint shows none, for up
  to the queue's 10 minutes, and the restart sweep does not wait for it. If work shows only once `/exit` is typed, no
  Enter is pressed: the daemon clears its own `/exit` when the box holds just that and no prompt is up, waits at least
  30 s, and tries again only when the hint shows no work, at most twice per restart. An `/exit` it typed but could not
  clear gets its Enter once a read shows no work, with no new `/exit`.
- When the daemon sends a lost `/rename` again, it no longer types over a name given by hand, even one the session had
  before, as long as it knows the name it is renaming from.
- A queued chat message that gets dropped (a Stop, a finished scheduled run, or a re-run after a usage limit that was
  given up) is now quoted once, as not delivered, on the chat's newest page. A Stop while a chat waits for a usage limit
  to reset still clears its queued messages, and now says so.
- A phone whose push token no longer works no longer holds up alerts to your other phones when the disk is slow or
  full: the token is retired in the background, the phone's listing is saved before its token leaves, and a phone that
  checks in meanwhile keeps its token until the next failed send.
- Tests: many new checks for the paths above; a test's write counter also counts saves made off the event loop, and
  the session-start tests wait until nothing is being delivered before they go on.

## 3.30.4 — 2026-12-10

### Fixed
- The session list no longer freezes the daemon on a slow disk. Each session's background-task directory is read off
  the event loop, with at most four disk reads out at once (two for any one session), so one hung session no longer
  holds the others. A count that is not back within 5 s shows the last one read, marked `bgStale`. A restart never
  quits Claude Code on a count it could not read: it waits as `background-unread`, also when forced, and acts only on a
  count asked for less than 3 s before.
- The `/rename` that makes Claude Code's own name follow a session rename reads Claude Code's session registry off the
  event loop, with a bounded wait, and types only on a check of the session (turn, message box, dialog) made after that
  read. With no read back in time nothing is typed, and a message queued behind it waits at most one bounded read. The
  rename is asked again once reads return, also after a restart. A name typed by hand in Claude Code meanwhile stands,
  an older queued `/rename` is dropped when the session is renamed again, and a session made again under the same name
  never gets the old session's `/rename`.
- An upload over the 128 MB limit gets a readable 413 ("that file is too large (max 128MB)") before the connection
  closes, instead of a bare connection reset that made clients send the whole file again. The daemon reads at most
  8 MiB more (or 5 s) past the limit, keeps none of it, then closes.
- Tests: the load-sensitive speed checks bound the daemon main thread's CPU time instead of wall-clock time and keep
  their slowed-call records; the test-isolation guard checks every daemon a test starts and the values it gets; a test
  file's cleanup and watchdog wait for the processes they stop; several checks wait for events instead of fixed times;
  more test files take a free port in their block, so two checkouts running the same file at once no longer collide.

### Added
- Session rows and transcript responses carry `bgStale: true` when the background-task count shown is the last one
  read rather than a fresh one, and a restart held because that count could not be read reports `background-unread`.

## 3.30.3 — 2026-12-10

### Fixed
- The usage numbers' sweep of transcripts, the read of Claude Code's session registry and the session list's check
  that each session's transcript exists run off the event loop: on a slow disk they no longer hold every other
  request (the sweep read each new agent transcript on the loop, and the list checked each row's transcript on
  every tick).
- A disk read that never returns no longer freezes the session list, the project pages or the usage numbers: a
  registry or transcript read that has not returned in 5 s is set aside and one fresh read starts beside it, and a
  transcript that still cannot be read is left out of the usage count, which is marked stale and says what it
  leaves out, until it can be read. The daemon starts 16 threads for file reads (unless `UV_THREADPOOL_SIZE` is
  set), so reads set aside on such a disk no longer hold up transcript pages and session lists.
- Auto-resume decides a stalled session only on a fresh registry read, never on a registry row kept from before the
  disk stopped answering, and a usage-limit stall is noted and announced once even when two checks see it at the
  same moment. Adding a session to a project takes its name only from a registry read begun after the request:
  while the registry cannot be read it answers 503 instead of recording an address nothing can deliver to, or a
  name the session has since given up.
- The tmux-health tests give every daemon they start a scratch Claude folder (four of them read the folder of the
  machine they ran on), and a test file that is timed out or killed no longer leaves its daemon and tmux server
  running.

## 3.30.2 — 2026-12-09

### Fixed
- Several views of one session at once (its map, its overview, a project's dashboard) share one read of each part
  of its transcripts instead of each reading the whole session again, a read that failed and a last line still
  being written included. A burst of four requests for a session with a large agent history read 2 GB in 14 s
  before, and 0.74 GB in 6.7 s now; an unchanged session that ends in a line being written is not read again.
- The project budget's minute look (its transcripts and each conversation's agents folder) and the live transcript
  page read their bytes off the event loop: a live-tail poll near the end of a long transcript and a small
  transcript's history pages no longer wait for a reader thread, a transcript that grows while a page is read is
  answered as it is now, and an idle poll reads only from its place.
- The headroom tick is named in the daemon's log line about a held event loop.
- After a restart, or when a session's history grew a lot while nobody looked, the daemon reads a large history one
  session at a time and at a measured pace (at most about a quarter of a slow disk's time) instead of at the disk's
  full speed: a read that hangs gives its turn up after 30 s instead of stalling every other large session, a second
  request for the same session joins that read instead of starting another, a project's dashboard shows its small
  members first, and the session-map cache keeps more sessions within a memory bound that matches what it holds.

## 3.30.1 — 2026-12-09

### Fixed
- During a disk stall the daemon reads each state file one read at a time, instead of starting one more read for
  every save while the earlier ones are stuck (they held every worker thread, and queued saves were answered one 2 s
  ceiling after another, the tenth after about 20 s). Saves that arrive meanwhile wait for that read and are answered
  within about 2 s, and still save if the disk answers in time; a read that never returns gets one retry after 5 s.
- A projects folder removed and made again with its inode given back (a restore from a backup) is watched anew: it
  is told apart by its birth time where the filesystem keeps one.
- The session registry, account records, headroom state, fable-sessions list and the budget and usage ledgers are
  written only when they change (session sightings at least every fifth reconcile pass, headroom time stamps at most
  every 5 minutes), and the sentinel heartbeat and the usage ledger are written off the event loop, so a disk stall
  no longer holds the daemon at every tick.
- A usage window's reset time no longer carries the usage endpoint's sub-second jitter: it is rounded up to the next
  whole second, never earlier than the endpoint said.
- A fable-sessions list that something else empties, edits or replaces is written again at the next tick; a stop
  during a slow usage-ledger write waits for it (within the stop's 2 s), and temporary files left by earlier stops
  are removed when the ledger is read.
- The session list, /screen, GET /context, the restart sweep's checks and the project manifest checks read
  transcripts off the event loop, so a slow disk no longer holds the daemon while they read; the session list reads
  every row's transcript side by side.
- A queued message is typed only into the session it was written for: a session ended and made again under the same
  name while the daemon was checking it fails the send (as replaced, or as ended when it is gone) instead of
  receiving it, and a restart or resume is never judged on a transcript the session has left.
- A pipe or a device at a transcript's path no longer stalls a listing, a screen or a queue look, and the queued
  messages shown follow a transcript rewritten shorter instead of listing messages that are no longer in it.

## 3.30.0 — 2026-12-08

### Added
- Project members can have a display name: `PATCH /v1/projects/<id>/members/<role>` with `{label}` sets it
  (trimmed, at most 40 characters, no control, direction, zero-width, separator or tag characters) and `""` or
  `null` clears it, for every member including the lead. Every member row carries `label` (text or null), the
  lead's and former members' rows included. A member's tmux name, peer address and `claudeName` never change, and
  a label is never typed into a session.

### Fixed
- A member edit whose body is not a JSON object answers 400 instead of 500.

## 3.29.2 — 2026-12-07

### Fixed
- The daemon no longer stops answering for seconds while the disk is busy each time a device sends
  its heartbeat: device records are kept in memory and saved in the background, and a save that
  fails (for example on a full disk) is tried again.
- Enrolling or removing a device, or changing whether it is watched, answers only once the change
  is on disk. When it cannot be saved within five seconds, nothing changes and the answer says to
  try again, instead of a success that a restart would undo.
- A device's work poll is saved like its heartbeat, and the record of which device outages were
  announced is saved whenever it changes, so a restart no longer announces a recovery for an
  outage that ended long before.
- A devices.json whose device list is not a map is treated as unreadable, instead of new
  enrolments being kept only in memory.

## 3.29.1 — 2026-12-07

### Fixed
- The daemon no longer stops answering for seconds at a time while the disk is busy because of its
  own state files: the alert settings and their dedupe and the client records are kept in memory
  and saved in the background by one writer, and the alert check, the session list and the project
  list no longer read files on the daemon's main thread.
- A change saved while the disk is full is written again once there is space, and at a stop; it is
  no longer lost at the next restart. A stop that could not save a file says so in the log.
- Saving headroom settings from an app no longer overwrites an edit made by hand to
  headroom-settings.json, and two saves at the same moment no longer undo each other.
- A project file edited by hand shows up again within a few seconds. Creating, renaming, adopting
  into and reopening a project check the project files as they are on disk, and answer "try again"
  when the disk is too busy to read them in time, instead of deciding from an older copy.
- A settings save waiting on a disk that hangs answers within about two seconds instead of waiting
  for good.
- A link, FIFO, device or oversized file in place of a settings or project file is never read; a
  project whose file became one leaves the project list.
- After the tmux server is lost, a session that had ended in the same second as the last session
  listing is no longer brought back, and a session launched just after a listing is no longer
  taken for ended when the system clock steps back: a session's last update and the listing are
  ordered by a clock that cannot step. Data written by earlier versions keeps the previous rule.

## 3.29.0 — 2026-12-06

### Added
- A held event loop is logged: any stretch over a second (`HUGINN_APPD_LOOP_LAG_MS`, default 1000,
  0 turns it off) is logged once with the jobs and requests that were in flight.
- `HUGINN_APPD_PICKER_MOVE_MS` and `HUGINN_APPD_LADDER_FEEDBACK_MS` set the picker-walk step and
  the ladder-feedback timers (defaults unchanged).

### Changed
- The session list sends a queued-message count instead of the items when the client asks for it
  (`?queue=count`), and the screen feed sends the queue's items only when they changed since the
  client's last frame (`ccQueueHash`, `qheld`). Clients that do not ask get the same answers.
- The session list remembers each session's preview until something in that session changes, so
  polling it no longer captures every pane or reads transcripts.
- An unchanged session-map poll is answered without reading the session (agent folders are watched
  instead of re-read), and the overview is worked out without building the whole map.
- Earlier-history pages stop at 256 KB and are found in one pass over the transcript.

### Fixed
- The daemon no longer stops answering for seconds at a time while the disk is busy: transcripts
  that are still being written (project reports, agent lists, the session map, the session list)
  are read off the event loop.
- Claude Code's own queued notifications no longer show as queued messages; queued messages leave
  in Claude Code's own order, and an idle session never hides a message that is still waiting.
- A project member asked to wrap up leaves the project's list within seconds of its session ending.
- A lead's proposal can no longer start a session that duplicates a member already running: such a
  role is listed as not spawned, a description that only mentions a member is shown as a note, and
  adopting a running session into a draft project makes the project active.
- A "stalled" notice about a project member is checked again just before it reaches the lead.
- Far jumps back through a long conversation still land with the smaller history pages, and no
  history page comes back empty.

## 3.28.0 — 2026-12-05

### Added
- `GET /v1/sessions/<name>/agents` rows carry `description`: the agent's own short description from its
  meta file, one clean line of at most 120 characters, or null.

### Changed
- History pages are read on background threads, so scrolling back through a very long session no
  longer stalls other clients' requests, streams and hooks; a page whose client has gone away is
  dropped from the queue.
- Paging up steps over a single record too large to show (over 64 MiB): the page says once that one
  record was too large to show and goes on to the messages above it. Before, every Retry failed there.
- `deploy.sh` runs the test suite at `HUGINN_APPD_TEST_CONCURRENCY` files at once when it is set.
- The install message no longer lists the MCP server's tools.

### Fixed
- A `/rename` the daemon queued is checked against Claude Code's live name just before it is typed, so a
  name the person typed by hand in the meantime is no longer overwritten.
- A subagent's meta file is read only when it is a small regular file: a FIFO or a device in its place
  could hang the daemon or make it read without end.
- A session that has only run local commands (a `/rename` or `/context` before its first prompt)
  reads idle for automated messages, which go out at once instead of waiting ten minutes and being
  dropped; restarts still hold such a session as before.
- Paging no longer hides a record that follows a blank line in a transcript, and a window that
  opens exactly on a record boundary shows that record instead of leaving it to the next page.
- The `claude --version` checks start Claude Code with its input closed, so a wrapper that reads its
  input can no longer hold them to their 5 s limit.
- A lost-session restore stops when the daemon shuts down instead of starting one more session; the
  sessions not yet back are restored at the next start.
- A project whose lead was the last session on its tmux server is archived once that end is proved,
  also when the lead was ended from an app; a lead seen alive again never counts as ended.
- The daemon no longer exits when the system journal closes its log stream.

## 3.27.0 — 2026-12-03

### Added
- A side question (`/btw`) open in a session reaches the apps. Claude Code shows the answer only in
  an overlay on the pane and writes nothing of it to the transcript; appd reads that overlay from
  the screen it already captures for the Screen tab, by the overlay's whole frame and never by its
  words. `/screen` carries `side: {id, question, answer, answering, cut}` while one is open. New
  `POST /v1/sessions/<name>/side/dismiss {id}` closes it with one Esc, checked inside tmux against
  the pane's last row right before the key goes; otherwise 409 (`gone`, `changed`, `pending`,
  `moved`, or `scrolled` while the pane is in tmux copy mode) and no key is sent.
- The person's own messages over a whole session transcript:
  `GET /v1/sessions/<name>/transcript/index` gives each one's place in the paging space, its time
  and a short clean preview. It is cached and read on as the session grows, so the apps can mark
  the whole conversation before its earlier pages load. In transcript pages, the person's own
  messages now carry `at`, the same place.

### Changed
- The restart sweep tries a stale session again soon after what held it back clears (early tries
  do not climb the backoff ladder, at most 3 per rung, and wait 5 minutes after Claude Code's own
  exit prompt), instead of waiting out a backoff of up to six hours. Every hold still stands,
  sessions are still cycled one at a time, and a session that keeps failing still backs off. A
  stale session's runtime carries `auto` (and `autoWhy`: `off`, `attached`, `gaveup` or
  `unpickable`) saying whether the update will happen on its own.
- `?offset=` with `?until=` ends a page at the last whole record when `until` falls inside one, and
  `nextOffset` says where. The person's index also marks a message that stands beside a tool's
  answer in one record.
- A session's huginn name is now its Claude Code name, so a message sent to the name you see
  reaches it. Every session huginn starts, restores, restarts or revives launches with
  `--name <session name>` (project members keep `<project>/<role>`) when Claude Code takes it
  (2.1.258 or later). Renaming a session also queues `/rename <new name>` into it, like a typed
  message. A name set with `/rename` in the session becomes its description and lasts until the
  next restart, when the huginn name comes back; meanwhile the session row carries `peerName`, the
  name messages reach. Renaming keeps sending `/rename <name>` (between turns, with an empty box)
  until the session answers to it. A `/rename` or `/context` typed in a session no longer makes it
  read as working (it held automated sends and restarts before). A restart keeps every option's
  value as Claude Code reads it. Every session name is passed quoted: names with spaces, other
  alphabets, `+`, `@` or a leading dash keep their address; a recreated or revived project member
  comes back as `<project>/<role>`; an adopted member Claude Code never named launches under its
  session name. A name holding `'`, `\` or `!` launches without `--name` (no login shell can
  misread it), and still becomes the address through the queued `/rename`. Renaming a session in
  the apps keeps the description set with `/rename`. appd learns the Claude Code version when it
  starts, so the first launches after a restart carry the name too.

### Fixed
- While a side-question overlay is open, sends, restarts and quits now wait for it (it reads as a
  dialog), so a message is never typed into the overlay and Claude Code is never stopped with it
  up.
- A message pulled back out of Claude Code's queue — by Edit or Delete (Up in the pane), by
  selecting one queued message, or dropped by an interrupt or a rewind — now leaves the
  conversation: it no longer shows as queued for good or comes back as sent, and a later message
  with the same words is no longer swallowed. A transcript read resumed from an offset names such
  messages in `pulledQueued`.

### Security
- A project member adopted from an existing session was relaunched with its Claude Code name
  unquoted in the launch command; every name is now quoted on every launch path.

The side-question card, the client half of the queue fix, and the history that loads by itself
with its scroll-bar marks are in Huginn Desktop 2.18.0 and the Android app 3.25.0.

## 3.26.0 — 2026-12-02

### Added
- Screen shares, see only. A Claude Code session can ask to see your screen with five new huginn
  MCP tools: `screen_share_request`, `screenshot`, `watch_start`, `watch_next` and `watch_stop`.
  You accept on one of your clients, and that client sends frames the session receives as image
  results: one screenshot, or a watch that sends a frame only when the screen changed, at most one
  every 3 s. Nothing is captured before an Accept. The first Accept binds the share to that
  client's `X-Huginn-Client` id, and frames are taken only from that client while the share is
  open. The reason is the session's words: at most 200 characters, cleaned, and always shown as a
  labelled line of them, never as huginn's own text. install-hooks allows the five tools without a
  prompt: they only ask, and your Accept is the consent.
- Every stop is your Stop, from any client or from the session: the share ends, and no frame the
  session was not handed yet is ever handed over; those frames are deleted at once. One open share
  per session (409); a request within 60 s of the same session's last Decline or expiry is refused
  (429); an unanswered request expires after 120 s. A screenshot share ends once the session has
  its frame.
- Routes `GET`/`POST /v1/shares`, `POST /v1/shares/<id>/accept`, `decline`, `stop` and `frames`,
  and `GET /v1/shares/<id>/frames/latest`. A client's own "Share screen" is a `POST /v1/shares`
  with its `client`: accepted at once, with no card. A frame is a raw JPEG or PNG of at most
  1.5 MiB and 1568 px on the long edge, one at a time and at most one per 2.5 s per share; its
  magic bytes and real size are checked, and an upload that stalls is cut (408). The watch digest
  carries the open `shares`. New push kind `share_request`, with no buttons and no frame data; it
  goes out even under an alert hold, since a request lives only 120 s.
- Frames are stored in `DATA/shares/<id>/` (0700, files 0600), the last
  `HUGINN_APPD_SHARE_REPLAY_MIN` minutes of them (default 10). A share's folder is deleted 24 h
  after it ended, and the storage cleanup has a `share_replays` rule for it. A daemon restart ends
  every open share (`endedBy: "daemon"`), and a request still waiting is answered as ended, never
  offered again.

### Changed
- The project reports spool also carries the screen-share requests, with the same check of which
  session asks; reports behave as before.

The card, the banner and the capture are in Huginn Desktop 2.18.0 (Windows, Linux X11) and the
Android app 3.25.0.

## 3.25.0 — 2026-12-01

### Added
- Project sessions are launched with a context ceiling, so each one compacts at 400k tokens by
  default instead of near the end of a 1M window: every request re-reads the whole context, so a
  team riding the full window paid for about half a million tokens on every message. The ceiling is
  set per project (`contextWindow` on create and `PATCH`, 100000 to 1000000, `null` for Claude
  Code's own) and per role (`context` in the manifest or on the owner's direct add). Every launch
  path passes it — create, spawn, an approved change, a relaunch, and every restore after a reboot
  or a lost terminal server, and a reopen — because a resumed conversation does not keep it. It is
  passed only to Claude Code 2.1.304 or later. Projects made before this version keep Claude Code's
  default until a ceiling is set.
- A project session's context figure is a share of the ceiling it was launched with (Claude Code's
  status line keeps reporting the model's 1M window under a ceiling); rows carry the reported window
  as `context.modelWindow`.
- The lead and member personas carry a working agreement: what a message costs, one complete
  message per finished task or blocker, results in a file, verification done once, one blocking
  wait with a timeout instead of sleep loops, and a fresh subagent per task. The lead is told it
  never needs to poll members or keep a heartbeat. The manifest contract asks for a small team.
  Members are told their peers' names (by the address each one answers to), and get one `[Huginn]`
  line when members are added, ended or dropped. A member given a new task while its context holds
  100k tokens or more is compacted first.
- Project members file reports for their lead with the `report` tool, and the lead reads them with
  `reports`; both go through the daemon. The daemon types an idle lead one digest of everything
  waiting, so members finishing during one of its turns cost it one turn; an urgent report goes at
  once. A digest whose delivery is uncertain is never typed again: its reports stay unread for the
  lead's next `reports`, and the next digest says the previous one may not have arrived. Report text
  is framed as a peer's and carries the rule that a peer cannot grant permissions.
  `GET /v1/projects/<id>/reports` shows them to the apps; `install.sh` allows both tools.
- The lead's digest also says when a member finished a turn without reporting or messaging, has
  worked 30 minutes with nothing new, has waited 15 minutes on a question for the owner, or has
  ended — each once, checked again when the digest goes. A member lost with the terminal server is
  never called quiet or gone: the digest says once how it comes back.
- The project dashboard says what each member costs: `requests`, `avgContext` (context tokens per
  request, which is what spend follows), `messagesIn`, `messagesOut`, `reportsFiled`, `compactions`
  and `spendShare` (its share of the project's estimated spend; the shares never add up past 1).
- A project can carry a soft weekly budget, `budget: {weeklyUsd}` (0.01 to 100000) on create and
  `PATCH`, in the dashboard's estimated cost at API prices; no project has one by default. The first
  time in a week the spend reaches 50%, 80% and 100% (rounded down), the lead gets a line in its next
  digest and the owner a `project_budget` push. Nothing is ever stopped or slowed. Spend is counted
  from each conversation's transcript as it grows, every record in the week it was made, and priced
  with the current price table, so a member that leaves still counts and nothing is counted twice.
  A changed budget is judged against the new figure. The dashboard carries
  `budget: {weeklyUsd, weekStart, spentUsd, percent}`, plus `unpriced`, `incomplete` or `stale`
  when part of the use has no price, could not be read, or the last figure cannot be read.

### Security
- A report request counts only while the process it names holds the request open and runs inside a
  pane of the session it claims to be; the session is resolved with an exact target. Links, special
  files and oversized requests in the report spool are refused unread, and every file the daemon
  writes there replaces rather than follows a planted link.

## 3.24.0 — 2026-11-30

### Added
- Sessions come back by themselves after the terminal server stops unexpectedly while the daemon
  runs. When the tmux server's systemd unit shows an abnormal end (an out-of-memory kill, a signal,
  a failed exit) or nothing readable, every session that was in it is resumed on its own
  conversation, as after a reboot: project sessions with their project's launch settings, smallest
  conversation first, one at a time, waiting while the machine is short of memory. A push says when
  this starts and how many came back. Only sessions that were alive in that server are brought back,
  each conversation once, and an appd restart in the middle neither forgets the stop nor skips the
  pacing. A server that was ended on purpose (`tmux kill-server`) and a second stop within 30 minutes
  are not restored automatically: those sessions are kept, `GET /v1/sessions/lost` lists them and
  `POST /v1/sessions/restore` brings them back. `GET /v1/status` shows `tmux.lost`; `HUGINN_APPD_LOST_RESTORE=0` turns the automatic restore
  off.
- `POST /v1/projects/:id/reopen` reopens an archived project, whether the daemon archived it or a
  person did: its lead and members come back on their own conversations, each member's last row is
  kept in `formerMembers` for this, and members that left on purpose stay out. A reopen whose lead's
  conversation already runs elsewhere is refused; a member whose conversation does is left out and
  named in `elsewhere`. Ending a project still deletes it.

### Fixed
- A session is no longer counted as ended because a different tmux server has no session of that
  name. A session lost with its server is kept for restore, and a project is no longer archived for
  it; a project's lost members are kept until the project is restored, reopened or ended. A session
  in a server that still runs but no longer answers is held, never resumed a second time, and the
  end of the last session on a server is recognised as an end.
- On a systemd host the terminal server is never started inside the daemon. When the unit's name is
  still held by a server that died, a numbered unit is used; if none can start, the request is
  refused with the reason. The daemon finds the server's unit from the server itself. `GET
  /v1/status` shows `tmux.unit`, `tmux.inDaemon` and `tmux.error`. Every tmux server the daemon uses
  keeps running when its last session ends.
- Long jobs the daemon starts (the weekly usage comparison, storage cleanup runs, chat and Round
  runs, polish, keep-awake) run in their own process group and end with their job and with the
  daemon; after a daemon crash, the next start ends what is left. A weekly comparison that fails is
  tried at most twice that Sunday, two hours apart, instead of every ten minutes (#43).
- The weekly ccusage comparison runs in its own memory-capped scope (6 GiB by default,
  `HUGINN_CCUSAGE_MEMORY_MAX`) and says so when the cap stopped it. It runs by default only for the
  installed daemon (`HUGINN_USAGE_CCUSAGE=1` turns it on elsewhere).
- The terminal server's memory cap is the machine's memory minus a reserve (15 %, between 1 and
  8 GiB), not 90 % of it.
- A resumed session no longer shows as stopped because Claude Code's session registry still holds a
  row from an earlier process with the same session id.
- `huginn-cleanup list | head` ends quietly instead of printing an error.
- A change to an archived project other than reopening it is refused; a manifest change used to move
  it back to proposed without the status check.

### Changed
- The test suite never reads or writes the Claude folder of the machine it runs on, and a guard test
  keeps it that way.

### Security
- A single transcript read holds at most 64 MiB, so a request's offset can no longer make the daemon
  allocate a whole transcript at once. A reader catching up on a long gap gets it in steps, with
  nothing skipped.

## 3.23.0 — 2026-11-29

### Added
- Server storage. `GET /v1/cleanup` returns the latest storage report: how full the disk is, what
  the daily cleanup removed on its own, and what could be freed with the person's approval. `POST
  /v1/cleanup/scan` starts a fresh scan in the background. `POST /v1/cleanup/delete` removes approved
  items, `POST /v1/cleanup/transcripts` deletes or compresses transcripts of ended sessions older than
  7, 14, 30, 60 or 90 days, and `PATCH /v1/cleanup/settings` turns automatic cleaning off or on.
  Every deletion checks the item again first and refuses anything protected: credentials, system
  folders, appd's own data, a running session's files, git trees with uncommitted work, and the
  paths on the server's keep list. Archived sessions are listed too and are removed through appd's
  own archive code. Deleting and compressing work through open folder handles, so a folder swapped
  for a symbolic link while the cleanup runs is refused, never followed; scratch folders are cleaned
  only when they belong to the account, and only a proven linked worktree of the repository that
  lists it is removed, through the same safe delete, then pruned; a nested repository inside it
  keeps its history. Inside anything it deletes, files that belong to another account are left
  alone. Nothing reached through a link is deleted. The tools the cleanup runs for a folder
  another account owns (git, go, npm, pip) run as that account, with its own group, and not at all
  when it has no account here; what runs as root gets root's own home and no inherited environment,
  so nobody's config files run as root. A compressed transcript that would restore larger than 8 GB
  (256 MB in memory) is refused.
- A `storage` push, at most once a day, when the disk is 85% full or more than 10 GB could be
  freed.
- A transcript compressed by the cleanup is restored before a session is revived, restarted or
  resumed.

### Fixed
- One process running out of memory no longer ends every session. The tmux server's unit is
  started with `OOMPolicy=continue`, so when the kernel kills a process the other sessions keep
  running. It also gets a memory cap, 90% of the machine's memory by default
  (`HUGINN_TMUX_MEMORY_MAX`), so a kill lands on a session's process and not on the daemon or the
  rest of the machine. A server that is already running keeps its old settings until it is
  restarted.
- The weekly ccusage run reads the daemon's own Claude folder (`HUGINN_APPD_CLAUDE_DIR`), not the
  home folder's. Only one ccusage run happens on a machine at a time: any other daemon's run is
  skipped until the next check, even if the earlier run outlived the daemon that started it.
  Before this, test daemons ran the real ccusage over the real transcripts, eight at a time.

## 3.22.0 — 2026-11-28

### Added
- Pairing a phone by QR code. `POST /v1/pair/code` (authenticated) makes a one-time code that lasts
  ten minutes and works once, and returns a `huginn://pair` link carrying the code, this server's
  addresses and its certificate fingerprint. `POST /v1/pair/redeem` trades a live code for the token.
  It answers without a token, only over TLS, at most 5 tries a minute per address and 30 overall, and
  gives the same answer for every unknown, used or expired code. Codes are kept only as hashes and
  never logged. Every pairing sends "A new device paired with Huginn" to the paired apps.
- Saved logins report when their weekly and 5-hour usage windows reset, when their access token
  expires and when each was last the active login (`weeklyResetsAt`, `sessionResetsAt`,
  `tokenExpiresAt`, `lastActiveAt` on `GET /v1/accounts`, epoch seconds). Only the token's expiry
  time is sent, never the token.
- `ccQueue` on the session list and `/screen`: the messages still waiting in Claude Code's own input
  queue, read from the session's transcript, and whether each one can be edited.
- Editing or deleting a message before Claude takes it: `POST /v1/sessions/<name>/queued/<id>/delete`
  and `.../edit`, and the same for a chat's pending messages under `/v1/chats/<id>/pending/<id>/`. A
  message in Claude Code's queue is changed the way a person does it at the keyboard: Up brings the
  queued messages back into the input, and the others are typed back unchanged. A message Claude
  has already taken is reported as delivered and left alone. The send answer carries `sendId`, and a
  chat's queued messages carry `pendingId`.

### Fixed
- The context reading counted a session's tokens against the model's whole window (for example 1M)
  even when Claude Code compacts the session earlier because an auto-compact window is set. The
  window is now the one the session compacts at: from the session's latest `/context` reading, or
  else from the auto-compact settings while the session is still under them. `context` carries
  `modelWindow` and `windowSource` (`context`, `settings` or `model`), and `percent` and
  `contextPercent` follow the corrected window. A `/context` reading taken under another model is
  not used after a `/model` switch.
- After Claude Code's Fable consent dialog saved another model as the default, appd could miss
  putting the old default back: when it looked between the dialog's record reaching the transcript
  and Claude Code saving its settings, it found nothing to change and did not look again, so the
  dialog's model became the default for every new session. appd now looks again until the save has
  happened.
- Claude Code's "Press up to edit queued messages" hint was read as text in the input box, so a job
  waiting for an empty box was held for as long as anything was queued. It is now read as the
  placeholder it is.

## 3.21.1 — 2026-11-13

### Fixed
- A session whose last entry was a command Claude Code runs itself, such as `/model`, `/effort` or a
  `!` shell line, was read as being in the middle of a turn that would never end. Every automatic
  action waited on it: the restart that moves a session onto a new Claude Code version, the sweep
  that does it for every session, and the usage ladder's move back to Fable. Each session the ladder
  had moved to another model was left in that state by its own `/model`. These commands are now
  passed over when appd decides whether a turn is running. A command that hands the model a prompt,
  such as a skill or `/loop`, still counts as a turn. Messages a person sends were never held.
- The default model shown in the apps could disagree with the one new sessions actually start on.
  appd copied Claude Code's default once, the first time it ran, and never looked again, so a
  `/model` typed in any session, which Claude Code saves as the default for new sessions, left the
  apps showing the old model. A default picked in the apps was stored only in appd's own settings,
  so new sessions ignored it. A default picked in the apps is now written to
  `~/.claude/settings.json` as well, and only when it changed, so saving another setting leaves that
  file alone. A default changed in Claude Code is taken up within two usage checks, which can be up
  to ten minutes when every session is idle.
- When Claude Code's Fable consent dialog saved another model as the default, appd put the old
  default back on every usage check for as long as the dialog's record stayed in the session's
  recent history. That also undid any `/model` typed afterwards. The default is now put back once
  per dialog.

## 3.21.0 — 2026-11-13

### Added
- Announcements can be held while a display that mirrors a phone's notifications, such as smart
  glasses, is showing Huginn itself, so a notification no longer lands on top of the page being
  read there. `POST /v1/alerts/hold` with `{seconds, by?}` begins a hold of up to 120 seconds or
  extends the live one, and `DELETE /v1/alerts/hold` ends it. During a hold, session, project and
  chat alerts are kept back, and a phone registered for push sees `GET /v1/watch` as it stood when
  the hold began, so it posts nothing of its own either. When the hold ends, what was kept back is
  sent if it is still true: a question answered meanwhile is dropped, and so is a finish whose
  session is working again. The answer to each hold request lists what is kept back, so the
  display can show it in its own way, and `GET /v1/alerts` reports `hold` and `held`. A hold lasts
  at most 10 minutes of unbroken renewals before what it kept back goes out. Account switch, usage
  limit, project change and round notifications are not held.

## 3.20.1 — 2026-11-12

### Added
- `POST /v1/chats` takes `notify: false`, for a client that shows a chat's answers itself. The
  finished runs of such a chat are not announced: no `chat_finished` alert is sent, and the chat
  is left out of `GET /v1/watch`, so a watching phone posts nothing for it either. It is listed,
  read and continued like any other chat, and the setting is fixed when the chat is made.

## 3.20.0 — 2026-11-10

### Added
- A background agent's permission request can be answered from the apps.
  `GET /v1/sessions/<name>/agent-requests` lists the requests that have no dialog on the session's
  screen; `POST /v1/sessions/<name>/agent-requests/<id>` with `{decision}` answers one. Each
  request carries a `digest`, and an Allow must send it back, so it approves exactly the request
  the app showed; one without it, or with another request's, is refused with `412`. Session rows
  carry `agentRequests` while any are waiting.

### Fixed
- A background agent waiting on an approval no longer marks its session as needing an answer, and
  messages sent to that session are no longer held behind it. The request used to wait up to an
  hour with nothing able to answer it; one left unanswered now goes back to Claude Code after 10
  minutes, which declines it and lets the agent carry on.

## 3.19.5 — 2026-11-10

### Changed
- Picking a model in a session's model menu changes that session only. Claude Code's
  `/model <name>` also saves the name as the default for new sessions; when a client sends that
  line to a session, the daemon now puts the previous default back once Claude Code has written
  it. The running session keeps the model it was set to. Typing `/model` at the session's own
  keyboard is unchanged.

## 3.19.4 — 2026-11-10

### Added
- `GET /v1/models` also lists the models Anthropic's Models API offers the signed-in account,
  merged with the ones found in the installed Claude Code. A new model reaches the menus when the
  server offers it, as it reaches Claude Code's own `/model` picker, instead of waiting for a Claude
  Code update. The list is cached for 30 minutes and never delays the response beyond the first
  call; a failed refresh keeps the last good list. Without a signed-in account nothing changes.

## 3.19.3 — 2026-11-09

### Added
- Claude Fable 5.2 and Claude Mythos 5.2 are priced at their own published rate ($8 / $40 per
  MTok, cache reads at 2.5 %) instead of the Fable family card. The model menus already offer
  Fable 5.2 once Claude Code 2.1.322 or newer is installed; they are read from the installed CLI.
- `GET /v1/models` carries `pending`: models that a newer published Claude Code offers and the
  installed one does not, each with the version that brings it (`needs`). It is read from an
  optional update-watcher state file (`HUGINN_CC_UPDATE_STATE`, default
  `/var/lib/huginn-cc-update/state.json`), present only when non-empty, and kept out of `models`
  so that older clients never offer a row the installed CLI cannot run.

## 3.19.2 — 2026-11-09

### Fixed
- A live session with no state file (the hook has had no event since the state sweep took an
  aged file on a bad listing) no longer reads `state: null`, `claudeSessionId: null`,
  `hasTranscript: false` for good, and the restart sweep no longer passes it over. The daemon
  derives what the file would say — the Claude session id from the pane's `--resume` /
  `--session-id` argv, else the registry row, else the project record, else the one transcript
  in its working directory that is newer than the session and nobody else's (an id counts only
  with its transcript on disk; two candidates are nobody's); the cwd from `/proc`; the state from
  the transcript's own turn boundary — through the same read every row, gate, reconcile and the
  sweep use, and seeds the state file once the id is known (`seeded: true`, `source`), one log
  line per session. An existing file always wins. A session with nothing to resume stays `null`
  and is still never cycled.

## 3.19.1 — 2026-11-08

### Fixed
- The restart sweep moves on. It takes the stale session that is at a safe point now (the
  transcript's turn, no dialog, an empty prompt, no background work, no terminal) rather than the
  oldest, reads candidates in order until it finds one, and a job that still cannot cycle its
  session yields at once instead of waiting the lane's ten minutes: the session is backed off (10
  min, then 30, 60, 2 h, 4 h, 6 h; a new generation resets it) and goes to the back of the line,
  and the next candidate is taken in the same pass. A sweep job waits at most a minute for a turn
  boundary. One journal line per decision (picked, held and backed off, cycled), a summary at most
  hourly.
- `/exit` over background work: Claude Code answers with its "Background work is running" prompt
  instead of quitting. The cycle now reads the pane while it waits, backs out of that prompt with
  Esc (never answers it) and holds the restart as `background`; a dialog of any other kind holds it
  as `dialog`; `/exit` taken with nothing happening is tried once more, and a second no-op leaves
  the process running — no signal while a prompt is drawn. Before, the prompt was left on the pane
  and held every later restart as `dialog` until a person dismissed it.
- Background work is counted the way Claude Code counts it: the mode hint under the prompt
  (`⏵⏵ auto mode on · 1 shell, 1 monitor · ↓ to manage`) is read beside the tasks directory, so a
  Monitor — which leaves nothing there until its first event and never holds its file open — holds
  a restart. Session rows carry `bgMonitors` (preview list); `bgShells` and `bgAgents` take the
  larger of the two counts.

## 3.19.0 — 2026-11-07

### Added
- Every session row carries `runtime: {stale, gen, current, claude, currentClaude, restarting}`: the
  runtime generation the session's Claude Code was launched under — a hash of the `claude` binary,
  `~/.claude/settings.json` less `fastMode`, the user-scope MCP registrations and the daemon version —
  against the current one, re-read every minute. A session launched before generations were recorded
  reads stale once. `/v1/watch` hashes `stale` and `restarting` and carries them as `runtime`;
  `/v1/status` reports the current generation (`runtime`) and `cycleOnDeploy`.
- `POST /v1/sessions/<name>/restart`: quit the session's Claude Code with `/exit` at a safe point and
  relaunch it in the same tmux session with its captured flags and `--resume <id>`; a project session
  as the reboot restore launches it. `202 {queued, blockedBy}` with `blockedBy` one of `running`,
  `dialog`, `draft`, `background`, `attached`, `load`; `409 {reason: "restarting"}` while one is queued
  or running, `409 {reason: "no-claude"}` with nothing to resume, `404`, `503`. `{force: true}` skips
  the `attached` hold and the load gate. Messages queued meanwhile wait; nothing is dropped. A failed
  relaunch is retried once after 60 s, then the session stays stale.
- `HUGINN_APPD_CYCLE_ON_DEPLOY` (on by default): stale sessions are cycled on their own, one at a time,
  oldest first, 30 s apart, only inside the host's `cpu.pressure` lull; an attached session is left
  for a manual restart. A session under restart is exempt from the project reconcile, the registry
  prune, the state sweep and the alert watcher.

### Changed
- A person's message or keystroke queued behind a held send-queue job (a restart, the usage ladder)
  is delivered ahead of it instead of waiting with it.

### Fixed
- `GET /v1/projects/<id>/dashboard` no longer waits for its members' transcripts one after another:
  cold members are read four at a time, and the answer leaves within 1 s with the numbers that are
  ready. A member still being read carries `pending: true` with its last known numbers (or zero), the
  dashboard counts them in `pending`, and the next poll has the rest; a warm member is not re-read.
  One such read serves every client polling the project. The route had a median of 38 ms and a tail
  to 8.6 s, during which the page showed "Nothing to show yet.".

## 3.18.0 — 2026-11-06

### Added
- A `project_idle` push, once per working burst of a project: sent when every session of the project
  has been quiet (not running, not waiting on you) for 5 minutes after a burst that worked at least
  5 minutes. Subject the project id, title `<project name> is idle`, text
  `Worked <duration>; <roles> ran.`, `payload.projectId`, no buttons; Telegram carries it when no push
  is delivered, as for a finished session.

### Changed
- A project session, lead or member, no longer sends `session_finished`.
- A project session's `session_attention` title is `<project name> · <role> needs you`.

### Fixed
- An empty session list needs tmux to report no server and systemd to answer that
  `huginn-tmux.service` has no main process. When `systemctl show` failed, timed out or answered
  something unreadable, the list read as empty (`200` with no sessions) and one reconcile pass
  could drop every project member and archive every project; it is unknown now (`503`), and
  nothing is pruned, dropped or archived on it. Each such decision is logged once, when it changes.
- A project member is dropped, or a project archived for its lead, only after its session has been
  missing from every listing for 55 s and `tmux has-session` reports no such session. A probe that
  cannot reach tmux holds the change. Restore-registry rows are pruned by the same rule.
- The state sweep and the reboot restore read an unreachable tmux by the same rule: nothing is swept
  or restored on it, and the sweep checks each session with `tmux has-session` before removing its
  files.
- A session list that could not be read no longer prunes the usage ladder's per-session records.
- A session tmux cannot be shown to lack is not reported gone. tmux's "no server" counts as an
  absent session only when systemd answers that `huginn-tmux.service` has no main process; until
  then the session routes answer `503`, not `404`, a queued message waits instead of failing as
  "the session it was sent to has ended", and a `DELETE` whose kill may not have reached tmux
  answers `503` and keeps the session's state file and restore entry. A rename onto such a name,
  a message or new task for such a project member, and the sign-in routes answer `503` too; a
  project delete lists such a member under `refused`.
- Creating a session, a project lead or member, a revived session or the sign-in session answers
  `503` instead of running `tmux new-session` when tmux reports no server and systemd cannot
  confirm there is none: `new-session` would start a second, empty server beside the running
  one. When only the server's socket is gone, the server is asked to recreate it, and a retry
  lands on that server.

## 3.17.2 — 2026-11-05

### Fixed
- The usage ladder moves sessions whose `/model` picker shows a window of the list, as it does in
  an 80x24 pane (any session no client has open): it reads the `↑`/`↓` rows, `… +N models` and
  wrapped descriptions, walks to a row hidden above or below the window, sets the newest row of the
  family and confirms it. Such a picker read as never having appeared, or as offering no such model.
- The usage ladder no longer leaves the `/model` picker open. One it cannot read, one that opens
  after the wait (8 s, was 3 s, then watched 10 s more) and one still on screen after a failed
  switch are closed with Escape and looked at again until they are gone; an open picker held every
  message sent to the session until it was closed on the Screen tab. A pane that does not show the
  picker still gets no key.
- The usage ladder waits for the picker's highlight to move after each key. On a pane that redrew
  late it could set a different model of the same family from the one on screen.

## 3.17.1 — 2026-11-04

### Added
- A chat waiting on its `start_session` request sends a `chat_attention` push (subject the chat id,
  title `<chat title> needs you`, the request's line as text, no buttons), once per request; Telegram
  carries it when no push is delivered.

### Changed
- A `shell: true` send takes no key but its Enter: any other key in `keys` is refused with `400`.

### Fixed
- `shell: true` sends were refused (`409`, "the prompt already holds text") whenever Claude Code showed
  its dim suggested reply in the empty prompt. The empty-prompt check and the look before the Enter
  read the prompt without dim ghost text now, so neither a suggestion nor the rest of an earlier
  command that shell mode draws after the typed one blocks a command; typed text still refuses.
- Dim text next to a colour is read correctly: a truecolor or 256-colour code (`38;2;…`, `38;5;2`) no
  longer reads as dim, and the shell-mode `!`, drawn dim while Claude is working, is still found.
- A `shell: true` send without `keys`, as the apps send it, was taken for typing in the live view and
  held for 5 s as unsent text; it is a submit and goes at once.
- A session waiting on its own `start_session` request reads `attention` in `GET /v1/sessions`,
  `/v1/watch` and the alerts, so it sends the `session_attention` push; the request could wait an
  hour and expire with nobody told. The send queue still treats the session as working.
- `GET /v1/sessions/recent-dirs` lists the newest session's directory first, by when it was created;
  the registry's `updatedAt` is the same for every live entry, so the newest came last or was cut.
- A `STOP` or `STOP-FABLE` hold armed for one login is decided again from the next login's own
  windows when another login becomes active (an account switch, or a sign-in made outside Huginn):
  it stays only if that login is at a hold level itself, else it clears at once. It waited for the
  new login to fall below the clear level, holding every Agent/Workflow spawn until that login's
  reset. The sentinel records the login it was armed for, also across a restart; a hand-armed
  hold is never cleared.

## 3.17.0 — 2026-11-02

### Added
- A session can be created in a directory of your choice: `POST /v1/sessions` takes `cwd`, which
  must be an existing directory on the server, else the create is refused with the reason.
  `GET /v1/sessions/recent-dirs` lists the directories recent sessions used, for the dialog.
- A running project's roster can change. The lead writes its manifest block again and the
  difference against the running members becomes `pendingChange` on the project (added, removed,
  re-roled roles, with a rev); `POST /v1/projects/<id>/approve-change` with `{rev}` spawns the
  added roles, asks the removed ones to wrap up (the soft-end, never a kill) and types the re-roled
  ones their new task, `POST .../decline-change` drops it; the lead is told either way. Only the
  lead's own transcript is read, and only a block carrying the project's tag counts.
- The owner edits members directly: `POST /v1/projects/<id>/members` with
  `{role, description, spawn: true}` creates a new member in a running project;
  `PATCH .../members/<role>` with `{description}` gives a member a new task;
  `DELETE .../members/<role>?end=1` asks it to wrap up and end (`end=now` is refused). Without `end`
  the delete stays the record-only drop it was.
- Claude can ask for a new session: the `start_session` tool (directory, prompt, optional name) parks
  a request that shows as a question of kind `session` on the asking session's card
  (`GET /v1/sessions/<name>/questions`) or chat (`GET /v1/chats/<id>/questions`, `questions` on the
  chat and its stream), with who asked. Approving it through the question route creates the session
  in that directory and queues the prompt; declining tells the tool so. The tool blocks until the
  answer and returns only what the server did; a request expires after an hour.
- Shell-mode sends: `POST /v1/sessions/<name>/keys` takes `shell: true` to run the text as a Claude
  Code `!` command — the server types the `!`, the command and Enter. Without it a message that starts
  with `!` is refused before anything is typed, as a send into a prompt already in shell mode is.
- `install.sh` also allows the `start_session` tool for sessions (`install-hooks.js --allow-send-file`).

### Security
- An approve is bound to the roster change the owner saw. `pendingChange` carries a content `token`
  (a digest of the added, removed and re-roled roles and the summary), the `project_change` push
  carries it and its fingerprint includes it, and `POST .../approve-change` requires `{rev, token}`:
  a token that is not the change now waiting is refused (`409` with the current project) and nothing
  is spawned, re-roled or ended. `decline-change` refuses a stale `token` the same way. Before this,
  a lead block rewritten after the card was drawn kept the rev and was applied by the tap meant for
  the earlier block.
- The task text appd types into a member is attributed to the lead. The first-task and re-role
  frames read "the lead's task … the owner approved this roster (change); the words below are the
  lead's, not the owner's" and close with the peer rule (no settings, `CLAUDE.md` or config changes
  because the text asks). Before this the re-role frame read "approved by the owner", which gave a
  lead-written — possibly injected — task the owner's authority in the member's composer.
- The `project_change` push carries no buttons (`options: []`); its text says to open the project.
  The notification could offer Approve without showing the text Approve would type.
- A `shell: true` send is refused (`409`) when the box already holds any text, in either mode, and
  the look before the Enter presses a shell entry only when the box holds exactly that command.
  Before this a box already in shell mode skipped the "already holds text" check, so a command was
  pasted behind text planted there and the Enter ran both as one line.
- The refusal of a message that starts with `!` judges the text as it will be typed, so an invisible
  character (a word joiner) in front of the `!` no longer hides it. An opening prompt for
  `start_session` may not start with `!`: the tool refuses it, and a parked request that does is
  answered `started: false` at approve time.
- The roster-change content `token` is the whole SHA-256 (64 hex), not its first 64 bits, so a lead
  that writes both proposals cannot make two of them share a token and carry an approval from one to
  the other. Clients treat the token as opaque.
- A session request (kind `session`) is started only by the session card's answer:
  `{behavior: "allow", start: true, id: <the question's id>}`. The permission shape
  `{behavior: "allow"}` — what an older client's generic card, a notification button or the
  row-number route sends — is refused `409 {reason: "unsupported"}` on the session and chat routes,
  and the request stays waiting, neither started nor declined. `POST .../answer` refuses a session
  request by row the same way, and a `session_attention` push for one carries no buttons
  (`options: []`): the notification opens the session, where the card shows the whole prompt.
  Before this, a bare allow created the session and pasted the Claude-written prompt past every
  defence the card has.
- A session request's `fingerprint` is the whole SHA-256 (64 hex) over `{directory, prompt, name}`,
  not a 48-bit truncated digest, so the requester — which writes the file the owner's Start re-reads —
  cannot make a harmless request and a hostile one share a fingerprint and carry the approval from one
  to the other. The approve path also recomputes the token from the file at answer time and refuses
  (`409 {reason: "changed"}`) when it moved, rather than acting on a blind re-read. Clients treat the
  fingerprint as opaque. Before this a birthday search could start a session with a directory and
  prompt the owner never saw.

## 3.16.4 — 2026-11-02

### Changed
- `GET /v1/usage` is computed from the server's own incremental reading of the transcripts (a per-day ledger under `usage/`, fed by sweeps that read only new bytes) and carries `source: "huginn"`; ccusage runs once a week, at the lowest CPU and I/O priority, and its totals are kept beside the ledger's as `correlation` (`HUGINN_USAGE_CCUSAGE=0` turns it off).

### Fixed
- The `/context` result no longer appears in the Conversation tab as a 9 KB "## Context Usage" message
  from you: Claude Code 2.1.316 records it twice, and the second copy is now folded into the same
  context card, which also refreshes from every record shape Claude Code has used for it.
- Claude Code's note after a usage-limit reset ("[Earlier usage-limit notes no longer apply…]") is
  no longer shown as a message from you.
- When an automated send is dropped after waiting ten minutes for a turn boundary, the log now says
  what the gate last saw, so the cause can be read rather than guessed.
- The Usage tab showed an error or a timeout when the transcript tree was large: ccusage walked every transcript on each request.

## 3.16.3 — 2026-10-31

### Security
- An image a session's answer names is served from that session's folder only when the folder is a
  real project folder: never when the session runs at `/` or in a system folder, and never a hidden
  file or folder under it (such as `.ssh` or `.cache`), even through a link.

## 3.16.2 — 2026-10-31

### Fixed
- The note Claude Code writes after it reads an attached image ("[Image: original …, displayed at …
  Multiply coordinates …]") no longer shows in the Conversation tab as a message you sent.

## 3.16.1 — 2026-10-30

### Fixed
- Installing registers the send_file tool for the server's Claude Code sessions. 3.16.0 passed the
  server name after the environment option, which the Claude CLI read as one more variable and
  refused, so sessions never got the tool (chats did).

## 3.16.0 — 2026-10-30

### Added
- Claude can send you files. A `send_file` tool (huginn's own MCP server, given to every chat and
  registered for the server's Claude Code sessions) copies a file into the server's outbox; the apps
  show an image inline and any other file as a card with Download and Open. Files are copies, kept
  like uploads, served only by the id the server gave them (`GET /v1/outbox/<id>`).

### Security
- `send_file` refuses credentials by place and by name after resolving symlinks (`~/.ssh`, `.env`
  files, keys and keystores, the server's own state and tokens, `/proc`, `/etc/ssh`…), directories,
  and anything over 50 MB. A file that is not an image is only ever served as a download.

## 3.15.2 — 2026-10-27

### Fixed
- A tmux socket unlinked under a running `huginn-tmux.service` (a `/tmp` sweep) no longer reads
  as "no sessions": the daemon asks the living server to recreate its socket (SIGUSR1) and treats
  the gap as a failure to observe, so no session is dropped from the registry, no project is
  archived for a "gone" lead, and no second, empty server is started inside the daemon.

### Added
- The installer lays a `RefuseManualStart` drop-in for `systemd-tmpfiles-setup.service`: it still
  runs at boot, but a manual start, which empties `/tmp` and with it the tmux socket, is refused.

## 3.15.1 — 2026-10-26

### Fixed
- Upgrading rewrites a hook's timeout when a release changes it. A server that ran 3.14 kept the
  permission hook at its old 960 s limit, so the hook was stopped before its hour-long wait and a
  question lost its card after sixteen minutes.

## 3.15.0 — 2026-10-26

### Added
- A request registry: every Claude Code tool prompt is parked by the permission hook and listed at
  `GET /v1/sessions/:name/questions` (and as `questions` on `/screen`) with its exact input, the
  CLI's own permission suggestions, which agent asked, and a fingerprint of the request.
- `POST /v1/sessions/:name/questions/:id` answers one request through Claude Code's hook: an
  AskUserQuestion whole (strings, arrays for a multi-select, free text, annotations), a permission
  with allow / always allow (the prompt's own suggestions only) / deny with a message, a plan with
  approval by its dialog's keys or feedback through the hook (`deny` + message, honoured by
  Claude Code 2.1.306). `409 gone | changed | unbound`; `via: hook | keys`. Once a request's
  hook has gone, the keys answer only a question or a Bash prompt whose dialog is the one on
  screen; any other tool's approval is answered on the Screen tab.
- The permission hook parks every tool, records `permission_suggestions`, `agent_id`,
  `agent_type`, `mcp_server` and the mode, and binds a session hosted in a background PTY or a
  `claude --bg` job the way the title hook does.
- The title hook drops a parked request on the tool's `PostToolUse`, `PostToolUseFailure` or
  `PermissionDenied`, the main thread's on a new prompt or `Stop`, an agent's on `SubagentStop`;
  the two new events are in `claude-hooks.json` (re-run the server installer to merge them).

### Changed
- Notification buttons come from the registry when it holds one bound request (exact labels,
  never the TUI's own rows); `/answer` with a registry fingerprint resolves through the hook.
- `/screen`'s hash moves when a question arrives or leaves, so a parked poll wakes for it.
- The ask sidecar parser accepts option previews and the `text` / `number` question kinds.

### Fixed
- A multi-question AskUserQuestion is answerable from the apps.
- A question whose dialog the pane could not read is still answerable through its hook.
- Option labels containing `, ` travel as array elements, never joined.
- A question stays answerable from the compact card for an hour rather than fifteen minutes (the
  permission hook's wait and the registry's request age moved together). After its first minute
  the hook polls once a second, so the longer wait costs about what the old one did.

## 3.14.1 — 2026-10-25

### Fixed
- The `/context` usage breakdown now appears as a collapsed card in the conversation, like the compaction summary, instead of a message.

## 3.14.0 — 2026-10-24

### Added
- Every session row and `/screen` carry the context window, model, effort, fast mode, rate limits
  and cost Claude Code's status line last reported, read from `.status/<session>` (written by
  `huginn-statusline`); `contextPercent` is filled from it, falling back to the pane.
- `GET /v1/sessions/<name>/context`: the last `/context` table in the transcript, parsed by
  category, MCP tool and skill. `POST /v1/sessions/<name>/context/refresh` types `/context`
  through the send queue; `409 {reason: shell|dialog|busy}` when it cannot.
- `POST /v1/sessions/<name>/fast {on}` types `/fast on` or `/fast off` through the send queue.
- `GET`/`PATCH /v1/settings/claude`: fast mode as the host default, per-session opt-in, the
  feedback keys and whether the status line is installed; PATCH writes `fastMode`.
- Chats take `fast: true|false|null` at creation and on PATCH; a pinned value reaches the run as
  `--settings '{"fastMode":…}'`.
- `install-hooks.js --claude-defaults`: `fastModePerSessionOptIn` and the three feedback-off keys,
  each only where absent or `null`; `--keep-feedback` or `HUGINN_KEEP_CLAUDE_FEEDBACK=1` skips the feedback
  keys. `install.sh` runs it.
- The pane's fast-mode refusal (`Fast mode unavailable…` and its siblings) is served as
  `fast.available` and `fast.reason`.

### Changed
- `/context`'s `system`/`local_command` records draw as a `/context` chip and the table never
  appears as a message; a `/fast on|off` record updates the reported fast mode at once, like
  `/effort`.
- The default-model repair and the settings PATCH share one settings.json writer.

## 3.13.10 — 2026-10-23

### Security
- A folder handed to tmux is taken literally. A project member's folder, a session's recorded folder
  or an archive card's could carry a tmux format that ran a command when the session was created.
- A project member starts only in a folder that exists inside its project once links are resolved;
  any other is reported as that member's failure instead of starting it in the home folder.
- A tap on a question is never taken as approval of a Bash permission request. While a question is
  on screen or waiting, a Bash prompt is answered by keystroke.
- Over HTTPS the challenge answers with the certificate-bound proof only. The older proof is given
  over plain HTTP alone, which by default means this host.

### Fixed
- A transcript record with a long run of spaces or many unclosed tags no longer stalls the daemon
  each time the transcript is read.

## 3.13.9 — 2026-10-22

### Fixed
- A session running a background shell costs the daemon less while the apps are open. Whether its
  shells are still running is read from one process listing, which now serves for five seconds, and
  the session list reads it once for all of its rows instead of once per row. A shell that has just
  finished can show as running for up to five seconds longer.

## 3.13.8 — 2026-10-22

### Fixed
- A screen left open on a quiet session costs the daemon far less. While a screen read waits for a
  change, it checks the pane every 1.5 s once the pane has been quiet for 10 seconds, as fast as
  before just after a change, and input sent through huginn or a change in the session's state
  wakes it at once. Output that appears on a long-quiet pane without either can take up to 1.5
  seconds to show.

## 3.13.7 — 2026-10-22

### Fixed
- With the apps open on an idle host, the daemon starts far fewer tmux processes. The apps'
  live-update streams, the alert checks and the read-only polls (history, agents, map) share one
  session listing for up to 3 seconds instead of each asking tmux. The session list, and anything
  that changes or sends to a session, still asks tmux directly; a session started in a terminal is
  found by the next request.

## 3.13.6 — 2026-10-22

### Fixed
- A working session's tool calls no longer each cost the daemon a full alert check. The state
  watcher still checks at once when a session's state changes, and otherwise at most every 3
  seconds.

## 3.13.5 — 2026-10-21

### Fixed
- Opening a session no longer stalls every other request while the daemon lists the session's
  subagents: each subagent's transcript is read once and reused until it changes, and the session
  map and overview are built without blocking.
- History pages, the history poll and the session and chat lists skip, unread, the large request
  record that Claude Code 2.1.300 and later write before each API call, and a history page reads
  each part of a transcript once.
- The session and chat lists reuse each transcript's title and mode until the file changes.
- A screen read, a history poll and the session list start one tmux process each instead of
  several, and a session's background work is looked up only when it has some.
- `/v1/status` answers at once with its last memory node and Claude Code version checks while one
  refresh runs behind it.
- New connections no longer wait on Nagle's algorithm: with some TLS clients each one took about
  40 ms longer.

## 3.13.4 — 2026-10-20

### Changed
- Soft end, graceful archive and a project's graceful delete no longer send the wrap-up message
  along with unsent text in the session's message box: they wait until the box is empty, and after
  10 minutes they give up without ending the session and say why.

## 3.13.3 — 2026-10-20

### Changed
- `/answer` and the consent backstop type the option's digit and press Enter only when the
  question is still on screen with the caret on that row. A draft left under a dialog stays unsent.
- A message held for a session that was then killed or replaced outside the app fails with `410`
  and a reason, instead of being typed into the new session. Messages still queued when a session
  ends, or when its name is reused, fail the same way.
- A rename waits for a message being typed, and answers `409` if one is still being typed after
  15 s.
- A send into Claude Code's shell mode (`!`) is refused with `409`; a message that starts with `!`
  is refused rather than run.
- Graceful archive sends its wrap-up phrase through the send queue, like soft end: it can answer
  `202` with `queued` and `blockedBy`, and `409` on a shell.
- The model ladder waits for an empty message box; a move is reported once Claude Code confirms
  it, never while it is queued; a stalled session is not moved; a failed move back is retried
  after the cooldown.
- Headroom settings load on hosts whose Claude Code default model is written like `opus[1m]` or
  `opusplan`. An account-switch preference carried over from 2.x starts acting there.
- On a spring-forward night a Round set for a time that does not exist runs at the later hour, in
  every zone.
- Round reports and "did not run" notices go to Telegram unless a push actually reached a device.
  While a Round run waits for a usage-limit reset, slots that come due are recorded as "did not
  run", and the re-run gets its full budget.
- `GET /v1/watch` answers `503` while tmux does not answer, instead of an empty session list.
- Self-signed HTTPS apps can be added and read as up; their icons still verify the certificate.
- A reported route is renewed while its device keeps talking to the server.

### Fixed
- An auto soft end or graceful archive no longer ends, or archives, the next session to take the
  same name, and stands down if Claude Code exits first.
- A recreated session no longer answers "already sent"; a new project member never wipes a live
  session's state under the same name; a conversation resumed by hand from its archive is listed.
- Project sessions come back from a reboot with their name, effort and persona.
- A second automated message for a busy session waits for the turn the first one started, and
  appd's and Claude Code's own records no longer count as the owner typing.
- Messages carrying invisible characters go through in one press, with those characters removed.
- Unnumbered selectors and the shell-mode prompt are recognised, so nothing is pasted into them;
  a page sent with Enter goes with the page; a lone option on a multi-select question is refused.
- A repeated question can be answered from a notification straight away.
- The live login is no longer marked dead after the CLI rotates its token; a background refresh
  keeps MCP logins; a login signed back in starts clean; a stolen OAuth lock is left alone;
  expiry warnings come once per expiry and retry when nobody was reached; an unswitchable login
  is skipped.
- Ladder records settle from the next read, a picker move is read back correctly, and a native
  "Back to Fable" undo moves the session once.
- Round reports cut by the cap keep the wrap-up's report; history prunes its transcripts; same-name
  local models resolve; a stalled chat's queue waits for the reset across a restart.
- Device events after a run settled are refused; replays are detected per line, so repeated tokens
  are kept; local run output keeps characters split across reads.
- The daemon starts on a full or read-only data disk, logging what it skipped.
- An upload onto a full store returns its `507` promptly.
- The project dashboard updates agent spend and goes quiet with its members.
- "Load earlier" and drain seams no longer duplicate a message.
- `~/` image mentions and image folders reached through a symlink draw.
- Hand-edited or newer stored app rows survive a start; a sweep never writes back a stale result.
- A hand-armed STOP reports when it was really armed.
- The unit keeps restarting the daemon after a burst of failed starts.

### Security
- A connection that never finishes its request headers is closed after 60–90 s, and a refused
  request whose body is still arriving 10 s later is cut.
- The relay script is started from its own call with a fixed argument list, and the model scan
  passes the Claude Code binary's path to `sh` as an argument.

### Removed
- The legacy seed machinery: rows that older builds pre-filled are ordinary rows now.

## 3.13.2 — 2026-10-19

### Added
- `PUT /v1/apps/routes` takes the client's `name`. A failing address that clients saved is listed
  with `pinnedBy`, the clients that saved it, and the add refusal names them and how to forget the
  address.
- `DELETE /v1/apps/routes/<addr>` forgets an address every client reported, so apps no longer have
  to answer there. For a retired address; a client that still saves it reports it again at launch.

### Security
- The two-minute consent backstop answers only the usage-credit dialog, recognised by its own
  rows, and never while a permission prompt is on screen. Text the model printed could make it
  answer a real permission prompt.
- An approval from a phone or the desktop goes to the Bash request with exactly the command shown;
  only the dialog's line wrapping is ignored, and case and spaces count.
- The favicon scan reads only a page's head, with a bounded tag search, so a hostile page cannot
  stall the daemon.
- The installer's health check pins the daemon's key before it sends the token. It used plain
  HTTP right after the restart, while any account could take the port.
- A malformed request target gets `400` instead of stopping the daemon.
- A send is held, not entered, when a dialog appears between the paste and Enter.
- An answer is bound to the dialog's whole body as drawn. If the dialog has been redrawn since,
  after a resize for example, the answer gets `409`.
- The trust dialog is recognised by its rows, not by its sentence.
- A session whose Claude Code exited to the shell reads as a shell, even with Claude's last frame
  still on screen, so a message is not typed into the shell.
- A model ladder move is confirmed from Claude Code's own records, not from text on the screen.
- The persona, prompts and relay text stay off child processes' command lines.
- Pasted blocks are unwrapped in one linear pass, and a held send's transcript is read
  incrementally and bounded, so crafted text cannot stall the daemon.

## 3.13.1 — 2026-10-18

### Added
- Transcript notes carry `body` and `fold` (`peer` or `compact`): the whole message from another
  session or a subagent, and the summary written after a compaction, for clients that fold them.
- `DELETE /v1/chats/:id?ifEmpty=1` deletes a chat only when nothing was sent in it, and answers
  409 otherwise. The clients send it when the person leaves an empty chat.

### Changed
- A session's `activityAt` is its transcript's last message, tool call or turn end, and also the
  pane's output while it is running. It was the pane's last output, which every redraw moved.
  `paneActivityAt` carries that value.

### Fixed
- **The summary after a compaction is a folded note, not a message from the person.** The send
  queue no longer counts it as the person typing, which held automated sends after a compaction
  and then dropped them.
- A subagent's report absorbed into a running turn is a note, not its raw `<agent-message>` text
  in a bubble. Its harness frame and indent are removed.
- Chat titles and Overview labels drop `<pasted_content>` tags. The Overview no longer counts the
  compaction summary as a message.

## 3.13.0 — 2026-10-17

### Added
- `server/appd/install.sh` installs or updates the daemon in one step: files, access token,
  systemd unit, hardening drop-in, a `site.conf` written once, Claude Code hooks, and a loopback
  HTTP and HTTPS check. `server/setup.sh` runs it on a new server; `deploy.sh` runs it after its
  test gate.
- `HUGINN_APPD_EXTRA_TOOLS`: tools this server adds to every chat and round (for example an MCP
  server's tools).
- `HUGINN_APPD_PERSONA_FILE`: an optional persona appended to the system prompt of chats and
  rounds. Defaults to `/etc/huginn/persona.md`; the pre-3.13 path is still read.
- `HUGINN_APPD_FIREWALL` (`generic` or `proxmox`), with `HUGINN_APPD_FIREWALL_HOST` and
  `HUGINN_APPD_FIREWALL_FILE`, sets how the Apps fix lines write firewall rules.

### Changed
- The tmux server, when the daemon has to start it, runs as its own transient service
  (`huginn-tmux.service`). Sessions started from the apps can now write to `/usr`, `/etc` and
  `/opt` like sessions started over SSH, and they no longer share the daemon's cgroup. A server
  that is already running is left where it is; it moves after its last session ends.
- The unit sets `KillMode=process`, so restarting or updating the daemon never ends sessions,
  and no longer names a working directory specific to one deployment.
- With `HUGINN_APPD_BIND` unset the daemon listens on every interface. It used to pick the
  Tailscale address when Tailscale was running, which left loopback unanswered.
- Chats and rounds no longer grant a memory server's tools by default; set
  `HUGINN_APPD_EXTRA_TOOLS` to add them.
- The Apps fix lines write neutral firewall rules by default instead of one deployment's
  Proxmox file.
- A new server's Apps list starts empty. Earlier builds pre-filled it with four pages from one
  development host, which could never answer anywhere else.
- Alerts are on for a new server, so a waiting session reaches the apps by push without any
  setup. The alert relay script is an optional extra channel. A saved choice is kept.
- The hardening drop-in keeps the kernel, module and cgroup protections and no longer makes the
  filesystem read-only or filters socket families: act chats can install packages and edit
  `/etc` as a session can, and `ip` and `ss` work in them. Add your own drop-in for a stricter
  sandbox.

### Fixed
- Sessions list correctly on a server whose system locale is not UTF-8 (a stock Debian
  container sets `LANG=C`). Every session used to come back under a mangled name the apps could
  not open. Sessions the daemon starts now get a UTF-8 locale.

### Upgrading
- To keep extra tools, a persona at a custom path, or Proxmox-style fix lines, set the matching
  variable in `/etc/systemd/system/huginn-appd.service.d/site.conf`.

## 3.12.1 — 2026-10-17

### Added
- **`/v1/status` lists the host's own addresses** (`addresses`: not loopback, not link-local,
  IPv4 first). A client that knows huginn by one address can find another that its network lets
  ssh through. On a Windows laptop, `192.168.1.20` carries only huginn's port from the laptop's VLAN, and
  `192.168.10.20` carries ssh. `huginn setup ssh` (CLI 2.5.8) uses it. Behind the token, like the
  rest of status: huginn is single-user, and whoever sets up a client has the same authority over
  the host.

## 3.12.0 — 2026-10-13

### Changed
- **Telegram leads with the state table's glyphs, not emoji.** Every message the daemon sends
  opens with one of the seven glyphs from `server/lib/state-table.json` (BRAND.md sections 4 and
  8), and the head is lowercase: `▲ main needs you`, `× usage limit reached`,
  `■ weekly audit · all clear`, `○ laptop offline`, `● laptop back`. A Round report now says its
  verdict after the title (all clear, worth a look, needs you, unclear). The ✅ ⚠️ 🔴 ❓ 🔔 🛑 🔄 📉
  🆙 🔁 that used to lead are gone. Only the words and the leading mark changed: what is sent,
  when, to whom, and whether push wins over Telegram are as before.
- **Chat titles and snippets use words for attachments.** `humanizeUserText` now writes `photo`,
  `file` and `page <name>` where it wrote 📷 📎 📝. The apps' own attachment rendering
  (`AttachmentText`, `ScratchpadRules`) is unchanged.
- The table reaches the daemon as `lib/state-table.js`, generated from the JSON by
  `scripts/gen-state-table.js`; `test/state-table.test.js` fails if the copy drifts.

## 3.11.0 — 2026-10-12

### Security
- **The daemon speaks TLS, on by default, with no setup and no certificate authority.** Before
  this release the bearer token, which is root-equivalent on the host, crossed the network in
  plain HTTP. That was only safe for people whose network was already encrypted (Tailscale, a mesh
  VPN). appd now mints its own self-signed certificate on first start
  (`$HUGINN_APPD_DATA/tls/`, P-256, key `0600`) and serves https and http on the same port, so
  clients move to `https://` on the address they already have. Clients verify the certificate with
  a proof bound to the token: `/v1/challenge` over TLS returns
  `HMAC(token, "huginn-tls-v1:" + nonce + ":" + certificate fingerprint)`. A client checks it
  against the fingerprint its own handshake saw, then pins it. Someone intercepting the connection
  cannot produce that proof for their own certificate without the token. Full contract:
  `docs/TLS.md`.
- **Plain HTTP is honoured only from the host itself.** Under the new default
  `HUGINN_APPD_PLAINTEXT=local`, a plain-HTTP request from any other address gets `426` and no
  answer, the challenge included, so a client older than 3.11 can't prove the address in the clear
  and then hand over its token. Hooks, host scripts and the CLI over ssh use loopback and are
  unaffected. `HUGINN_APPD_PLAINTEXT=any` restores the old behaviour for a migration window and is
  logged at every start while set.
- To serve a CA-issued certificate instead, set `HUGINN_APPD_TLS_CERT` and `HUGINN_APPD_TLS_KEY`.
  A certificate that cannot be loaded stops the daemon; it never falls back to plain HTTP.

### Changed
- `/v1/ping` reports `secure` for the connection it answered.
- `deploy.sh` health-checks over loopback on both protocols. The old tailnet-address ping would
  now get a `426`.

### Upgrading
Update the clients first (Android, desktop, CLI). They upgrade `http://` routes to `https://` on
their own, or a 3.11 daemon refuses them. To deploy the daemon before every client has updated, set
`HUGINN_APPD_PLAINTEXT=any` in a drop-in and remove it once they have.

## 3.10.3 — 2026-10-11

### Fixed
- **A device that restarts mid-run is free again on its next poll, not two hours later.** A run that
  rebooted its own machine (an act chat on a Linux laptop that said "reboot the machine", and did) could never
  report back, and nothing else ended it: every heartbeat from the restarted runner refreshed the
  orphan's liveness, so the silence timer never fired, and Stop was carried on that heartbeat to a
  runner that had never heard of the run. The device answered *"laptop is already running something"*
  to every new job until the 2-hour hard cap. Both runners take one job at a time and ask for work
  only while idle, so the daemon now treats a poll from a device that still holds a handed-over run
  as the device saying it no longer has it: the run settles with a readable reason
  (*"laptop: it asked for new work while this run was still with it — the runner restarted (or the
  machine rebooted) mid-run"*), and a pending Stop lands at the same moment. A heartbeat alone still
  settles nothing, and a run that is queued but not yet handed over is left alone.

## 3.10.2 — 2026-10-11

### Fixed
- **The API lane actually serves suggestions.** Haiku 5.5 thinks by default: on the 200-token
  suggestion budget it spent ~175 tokens thinking and returned a truncated line or no text at all,
  so a charged call fell back to the CLI anyway (seen live the first hour the lane was on). Requests
  now send `thinking: {type: "disabled"}`.

### Added
- **The ladder takes Claude Code's own word for a model switch.** A new hook,
  `hooks/huginn-modelswitch-hook` (installed by `deploy.sh` as `PostModelSwitch` `*`, timeout 10),
  records each completed switch of a huginn session's top-level claude to
  `$STATE_DIR/.modelswitch/<session>` (`from`, `to` as the full model id, `source`, `ts`). After pressing
  `s` the ladder accepts either proof — the pane's `… for this session only` line, or a switch to the
  target family recorded after the keypress by the same claude — so a reworded or missing feedback line
  no longer strands a move as `delivery_unconfirmed` (it reports `via: "hook"`). Measured live on
  2.1.296: the picker's session-only switch fires PostModelSwitch with `source:"picker"`, after the
  `Switch model?` confirmation.
- **The folder-trust dialog is a card again.** Claude Code 2.1.296 draws it with no option numbers and
  `No, exit` pre-selected, which the numbered detector rightly refused, so the phone showed nothing.
  `detectTrustDialog` recognises exactly that dialog (its two rows, its question, the `Enter to confirm`
  footer, one caret) and marks it `unnumbered`; `/answer` then walks the caret with arrow keys,
  re-reading the pane after every key and once more before Enter, and replies `via: "arrows"`. The send
  gate still holds typed messages off it, since its default ends the session.

## 3.10.1 — 2026-10-10

### Added
- **Answers through Claude Code's own hook, not keystrokes.** A new `PermissionRequest` hook
  (`hooks/huginn-permission-hook`, installed by `deploy.sh` as matcher `*`, timeout 960) parks each
  Bash prompt and single AskUserQuestion of a huginn tmux session under `$STATE_DIR/.perm/<session>/`.
  When a tap reaches `/answer`, the daemon (`lib/permhook.js`) binds it to EXACTLY ONE waiting request —
  the whole command equal to the dialog's own command block, or the whole question and option list
  equal to the AskUserQuestion on screen; zero or several matches and it does nothing — and hands the
  decision to that hook instead of typing: **Yes** → allow, **No** → deny
  with interrupt (identical to the TUI's "What should Claude do instead?"), an AskUserQuestion pick →
  `updatedInput.answers` (multi-select joined `", "`). No digits, no Right/Enter choreography, no
  timing. The response carries `via: "hook"`. Everything it is not sure of goes to the keystroke path
  unchanged: file / MCP / every other tool prompt, "always allow" / "switch to auto mode" rows, "Type something." / "Chat about this", tabbed
  multi-question dialogs, plan approval (the CLI ignores a hook allow there — measured), a request for a
  different prompt or an earlier claude in the same tmux name, and any hook that does not claim the
  answer within 2.5 s (the answer is withdrawn by rename so a late hook cannot act on it). The hook acts
  only for the pane's top-level interactive claude (its session id must match the title hook's state
  file): a PermissionRequest hook ALSO fires in headless `claude -p`, which then waits on it, so cron
  runs and nested children return at once. Measured on Claude Code 2.1.296: answering at the keyboard
  does not stop a waiting hook, so a request file proves only that a hook is alive; matching is exact and
  must be unique. (A pre-release security review found that a first cut matching a
  40-character prefix or a file basename, with newest-wins, could hand a Yes to an unseen twin request
  from a parallel subagent — fixed before release.)
- **API lane for suggested replies** (`lib/apilane.js`). Claude Platform API
  credit pays for the Messages API but not for Claude Code, so the caged
  `claude -p --tools ''` call behind suggestions was spending subscription headroom on work that needs
  no harness. With `HUGINN_API_KEY_FILE` set (a file holding the key, or with
  `HUGINN_API_KEY_VAR=NAME` an env-file read in place), suggestions go to `claude-haiku-5-5` on the
  Messages API first — about $0.00004 a call, measured. The daemon keeps its own monthly ledger
  (`api-lane-spend.json`) from the usage each response reports and stops at
  `HUGINN_API_MONTHLY_USD` (default $5), whatever the Console allows. Any failure — off, over the cap,
  network, non-2xx — falls back to the CLI call exactly as before. Off by default. The key is never
  put in the environment, and never as `ANTHROPIC_API_KEY`, which would move `claude` children off the
  subscription.

### Fixed
- **The headroom model ladder moves sessions again.** On a session whose prompt cache is warm — which
  is every live session the ladder ever acts on — Claude Code now answers the picker's `s` key with a
  `Switch model?` cache-cost confirmation (`❯ 1. Yes, switch to <model>` / `2. No, go back`) before it
  changes anything. The ladder waited only for the `… for this session only` line, timed out, pressed
  Esc and recorded `delivery_unconfirmed`: all 7 ladder moves recorded on the reference box failed
  that way, the last on 2026-10-05. The ladder now presses Enter on that dialog, and only when it names
  the row it chose; a confirmation naming any other model aborts as before.

### Tests
- Live Claude Code 2.1.296 captures added as fixtures: the new picker (versioned labels such as
  `Opus 5.5` / `Haiku 4.5`, several rows per family, newest first — the ladder's first-row-per-family
  pick still lands on the newest), the `Switch model?` confirmation, plan approval, a single
  AskUserQuestion, and the trust dialog, which has **lost its option numbers** and now pre-selects
  `No, exit`. The send gate still holds every send off it (asserted); `detectPrompt` does not card it
  for the phone (pinned as a known gap).

## 3.10.0 — 2026-10-03

### Added
- **Watched devices.** `PATCH /v1/devices/:id {"watch": true}` marks a machine you expect to be
  always on. When a watched device has not checked in for ten minutes the daemon sends one Telegram
  statement through the existing outbound-only path, and one more when it checks in again; a machine
  that flaps is not reported again for six hours, and what has been said survives a restart
  (`device-watch.json`). Watched rows are never pruned. `huginn devices watch <name> on|off` sets it
  from either CLI. Until now nothing anywhere said a device had gone: a Windows desktop's local-AI row sat
  offline for a week pointed at a retired address while its Windows service read "Running".

### Changed
- **Bind default.** With `HUGINN_APPD_BIND` unset and no tailnet address, the daemon binds `0.0.0.0`
  and says so in the log, instead of exiting and being restarted forever by systemd
  (`StartLimitIntervalSec=0`) on a host without tailscaled. The unit no longer orders itself after
  `tailscaled.service`. Every route is bearer-gated either way.

## 3.9.1 — 2026-10-02

Message delivery, from a breaker round against 3.9.0 (2026-10-02): ten ways a message from the
app could be left unsent, doubled, held for no reason or merged into somebody's draft, each
reproduced end to end against a stand-in that handles bracketed paste the way Claude Code does.

- **A message the daemon left unsent no longer answers "delivered".** When the paste was typed
  into the box and not submitted (the "leaving it alone" case), `/keys` said `delivered: true`
  and every client showed the message as sent. It now answers `delivered: false` with a new
  `submitted: false` field and a `lastError` saying the message is in the box but was not sent;
  `GET /typing` carries the same `lastError`. `delivered` is still a boolean, so older clients
  read it as before. `submitted` is `true`, `false`, or `null` when the pane cannot say.
- **Short messages with a `---` or `======` line are sent.** A markdown rule or a heading
  underline in a short message was read as the bottom edge of the input box, the rest of the
  message went unseen, and the message sat in the box unsent.
- **A message with a line starting with `❯` is sent.** A pasted terminal snippet moved the
  daemon's idea of where the input box starts, with the same result. And pressing Send again
  on a message that was never sent is no longer swallowed as a duplicate.
- **Your own earlier messages no longer read as a dialog.** A numbered list you sent, or a
  message or reply that mentions "esc to cancel" or "enter to confirm", could hold every later
  message, including Screen-tab typing, as "a dialog is open" until enough output scrolled it
  away. A live input box at the bottom of the screen now rules out a dialog above it.
- **Two quick presses of Send deliver one message.** A second identical send 15 to 40 ms after
  the first slipped past both duplicate checks while the first was being pasted.
- **Your unsent draft is safer.** Three ways the draft guard mistook a person's half-typed text
  for the daemon's own and pasted the next message onto the end of it: a short reply such as
  `ok` or `yes` that happens to occur inside the draft, a `[Pasted text]` marker from your own
  paste, and a draft that happens to be part of the message sent just before it.
- **A slow session gets the message once.** When Claude Code was more than three seconds behind
  its input, the daemon took the empty box for a lost paste, pasted again, and the message was
  submitted twice in one prompt. It now waits for the first copy instead of pasting a second.
- **A message that contains a paste-end escape is sent whole.** The sequence ended the paste
  early, the first half was submitted on its own and the rest was left in the box. The
  daemon now removes bracketed-paste markers from the text before pasting it.
- **A message already sitting in the box is sent with Enter.** Pressing Send again on a
  message that was left in the box now submits that copy rather than pasting a second one
  behind it.

Fixes to the Apps address model from the 2026-10-02 breaker round.

- **Removing a route withdraws it.** A device's route report now replaces that device's own
  earlier report (keyed by `X-Huginn-Client`), so a route you unpin stops being required on
  the next report, and an empty report clears that device. Before, a report could only add:
  a dead or unpinned route stayed required of every app for 30 days, which turned every row
  red and made every add a 422, with no way to remove it. A route another device still
  reports stays.
- **A route the daemon will not check is refused by name.** `PUT /v1/apps/routes` answers 400
  with `refused: [{addr, why}]` for a host outside the app-URL host rule (for example
  `huginn.example.net`) and changes nothing. Before, the host was dropped from a 200 without a
  word. Dotted names the rule allows (`*.ts.net`, `*.localhost`) are accepted.
- **One device cannot push out another's routes.** The cap is now 8 routes per device (the
  phone's own pin limit; a report over it is a 400) and 16 devices, rather than one pool of
  32 that a single client could fill.
- **Addresses are bare hosts, written one way.** An address with a path, query, fragment,
  user or port (`127.0.0.3#`, `10.0.0.1/x`) is refused instead of being spliced into the
  probe URL, where it dialled port 80 with a path the caller chose. IPv6 spellings, case and
  international names are canonicalised, so one address is one entry. The 8-address limit for
  a row is counted after that, the way the row is stored.
- **Two adds at once both stay.** An add re-reads the list after its reachability probe before
  saving. Before, overlapping adds lost all but the last, and a delete made during an add came
  back.
- **An unreadable `consoles.json` is kept, never re-seeded.** A store that does not parse (a
  hand edit with a trailing comma, say) used to be treated as missing and overwritten with the
  four seeds. Now it is left exactly as it is, a copy is set aside as
  `consoles.json.unreadable-<time>`, the journal says so, and the Apps routes answer 503 with
  that sentence until the file reads again. Nothing is written over it meanwhile.
- **A rollback to appd 3.8 no longer erases routes and "Also check from" lists.** Both now also
  live in `apps-addresses.json` beside `consoles.json`, which 3.8 never touches; 3.8 rewrites
  `consoles.json` from its own record shape and dropped them for good. Fields this version
  does not know now survive its own rewrites of the store too. Routes reported before the
  store first existed are written down as well, so a restart no longer forgets them.
- **An app on another host is checked at its own address.** The probe used to swap this host's
  loopback into every row's URL, so an app on another machine passed when an unrelated local
  service answered on the same port, and was refused with "fix the bind first" when nothing
  local did. A row whose host is not this host is now required to answer at its own URL (plus
  any addresses it lists), gets no rebind lines, and its note says huginn checks it only there.
- **"Reachable" says when only loopback was checked.** When no device has reported a route,
  the note says loopback is all that was required, rather than letting the row vouch for your
  devices. This corrects 3.9.0's "an old client loses nothing": a phone still on app 3.8 never
  reports its route, so an add is no longer refused on the address that phone arrived on.
- **A JSON `null` body is a 400.** `POST`/`PATCH /v1/apps`, `PUT /v1/apps/routes` and
  `POST /v1/rounds/:id/ack` answered 500 for a body that was not an object. The ack also
  refuses an `acknowledged` that is not true or false; the string "false" used to mark the
  report read.

- **A route report with one bad host still applies the good ones.** An all-or-nothing refusal was
  tried first in this round and caught in review: 3.9.0 phones and desktops send every pinned host
  unfiltered and never read the reply, so one name like `huginn.example.net` would have cost such a
  device every route it has. The valid hosts are applied and the refused ones are named in the 200.
- **The four built-in apps are judged as this host's apps wherever their address points.** The live
  rows still carry the retired Tailscale address `100.64.0.20`; the new "app on another host"
  rule would otherwise have checked them as some other machine's pages once that address aged out.

## 3.9.0 — 2026-10-01

A second report of a first message that "sits in the Screen tab's box unsent"
(the first was 3.0.7 / 3.1.x). Measured against claude 2.1.280 on the pane sizes the live
sessions actually have, with the daemon's own paste path and no Enter: it is a function of
message LENGTH, which is why it did not always happen.

- **A long one-paragraph paste is seen to land.** Two shapes the settle check could not read.
  A brief of ~850 characters or more collapses to `❯ [Pasted text #1]` — no `+N lines` on a
  single-line paste — and the marker pattern demanded the suffix. A shorter brief that wraps
  past the box's ~7 rows scrolls the box, so the caret row shows the middle of the text and the
  first 32 characters the probe looked for are off screen. Both read as "pasted text never
  appeared"; the recovery then found a non-empty box, chose 'leave' and pressed no Enter.
  Four of the five such journal lines in five days are these. The suffix is optional now, and the probe is both ends of the
  message — the box may be showing either. `lib/typing.js` `pasteProbes` / `probeSeen`;
  the four readers (`pasteLanded`, `pasteIndistinguishable`, `composerCleared`,
  `composerHoldsDraft`) share it. Fixtures are the real captures.
- **The startup hold is a minute.** `no composer 21s after launch` (`rounds`, 2026-09-27)
  joined the `22s` line from September: on a loaded box the 20 s grace expired, the first
  message went into a pane that painted a few seconds later, and it sat there unsent. The
  ceiling is 60 s — still a ceiling; the hold ends the instant the composer appears, and a
  launch that died to the shell is refused as one when it expires. `HUGINN_APPD_STARTUP_GRACE_MS`
  still overrides.
- **Apps: required addresses are loopback + reported routes + the row's own list; arrivals are
  advisory** (decided 2026-10-01). `PUT /v1/apps/routes {addrs}` is how a client reports
  the hosts of its pinned routes (kept 30 days, with who reported each, `reportedAddresses` in the
  envelope); `GET /v1/apps` adds `requiredAddresses` and `reportedRoutes`; a row carries
  `addresses` (its own extras, ≤8, `addresses` on POST/PATCH, 400 on nonsense). The probe plans
  `{required, advisory}` per row: `reachable.ok` and the fix lines come from the required set
  alone, every address on the wire says `required`, and an advisory miss is one sentence in
  `note`. `clientAddresses` is unchanged on the wire (the arrival set) so an old client loses
  nothing. The arrival set no longer refuses an add — the 422 is for loopback, a reported route
  or a listed address that does not answer; a row that stops answering is marked, never deleted,
  as before.

## 3.8.0 — 2026-09-27

Both Sunday Rounds came back this morning as `run failed: cancelled`. Neither had crashed:
the media pipeline check passed its 900 s cap and the Telegram health check its 1200 s cap
while the last checks were in flight, and `roundsTick` answered the cap with SIGTERM — so
fifteen and twenty minutes of gathered evidence were filed as nothing, and the phone was
woken to say so.

- **The cap asks before it kills.** A run that passes `timeoutSec` is still cancelled, but the
  daemon now resumes the same conversation once (`--resume`, so everything the run read is
  still in front of it) with a wrap-up turn — `lib/rounds.js` `wrapUpPrompt`: TIME IS UP, no
  more tools, write the huginn-report block from what you already have, say what was not
  covered. The wrap-up has a 3 min grace of its own; only overrunning that ends the run, and
  then the record says so: `ran out of time (15 min budget); the wrap-up turn produced no
  report either`, rather than a bare `cancelled` that reads like a Stop button. A report the
  wrap-up writes beats the cancel it followed, and the run is filed ONCE, with a duration that
  covers both turns. Device runs get no wrap-up (the daemon cannot interrupt a far machine)
  and say so in their record.
- **The contract admits the follow-up.** It promised "there is no second message coming";
  a run holding that promise would treat the wrap-up as noise. It now names the one message
  that can follow and what it means.
- Test knobs `HUGINN_APPD_ROUNDS_TICK_MS` and `HUGINN_APPD_ROUND_WRAPUP_S`, so the cap is
  testable at all: the tick was a fixed 30 s and the floor on a cap is 60 s.

## 3.7.1 — 2026-09-22

Claude Opus 5.5 shipped today and the picker offered it as soon as the CLI knew the name —
model discovery reads the installed binary, so nothing in the daemon had to learn it. The price
table did.

- **Per-model rate cards in the cost estimate.** `lib/pricing.js` priced every model at its
  family's card, and the current models no longer fit one: Opus 5.5 is $4/$20 per MTok with
  cache reads at 5 % of input (the opus card says $5/$25 at 10 % — a quarter high on fresh
  tokens and double on the reads that dominate a long session), and Fable 5.1 / Mythos 5.1
  read cache at 2.5 % (the fable card charged 10 %, four times the published rate, on the model
  most sessions run). A card matches the id exactly — plus the `[1m]`, dated and Bedrock forms
  that reach a transcript — and sits between an era and the family card; a sibling with no card
  of its own (Opus 5, Opus 4.8, Fable 5) is unchanged. `matchFamily` still answers with the
  family, so the headroom ladder and the picker read nothing new. Rates cached 2026-09-22.

## 3.7.0 — 2026-09-20

The first evening a project was run from the phone and the desktop together, and the two
things it showed.

- **`GET /v1/sessions` rows say which project they belong to.** Each row carries `project` —
  `{id, name, slug, role, lead}` for a lead or a member, `null` for a session outside every
  project. The join is the daemon's (the store, by tmux name; an archived project claims
  nothing), so a client can keep project sessions off its Sessions page without reading every
  project's detail first — which is what app 3.8 and desktop 1.8 do. A project's lead sat in
  the desktop's Sessions list between two hand-made sessions and read as a third, unrelated one
  that had failed to do something.
- **The lead is told to say where the user approves.** The manifest contract now asks for one or
  two plain sentences before the block — the proposal is ready, and nothing starts until it is
  approved from Projects (Spawn) or `huginn projects spawn <slug>` — because the clients draw the
  block itself as a card and nobody reads it as prose. The first lead ended its turn with the
  JSON and the user was left to guess what came next.
- **A project with no directory gets its own.** `POST /v1/projects` without `cwd` makes
  `<projects dir>/<slug>` (default `~/projects`; `HUGINN_APPD_PROJECTS_DIR`) and starts the lead
  there, and `GET /v1/projects` reports the directory as `dir` so a client can say the path before
  the project exists. The first project ever run defaulted to the daemon's working directory —
  a project repo — and its lead made a nested repo there. The trust check now reads up the
  tree the way Claude Code does (a subdirectory of a trusted directory opens with no dialog,
  checked on 2.1.258), so the projects directory is trusted once and every project under it is
  covered; the daemon still never writes `~/.claude.json`.

## 3.6.2 — 2026-09-20

- **`GET /v1/files/image?session=` now holds the session name to the grammar** every
  other route enforces. It was the one name that reached `readSessionState`'s
  `path.join` with nothing but a `.trim()`, and tmux keeps a slash verbatim — so a
  live session named `a/b` resolved a state file below the state dir and made
  whatever `cwd` it named servable. A name that fails the grammar is a 403 now,
  with a test that gets 200 against the old daemon (CodeQL alert #12).

## 3.6.1 — 2026-09-19
The low-severity half of the round-two release review, plus the one finding that only ever showed
up in CI. Nothing here changes a wire contract; every one of them is a sentence, a status or a file
that was telling a reader something untrue.

- **`/v1/ping` is authenticated, and the source finally says so.** `authorized()` has run above the
  ping route with no exemption since the route existed — but the comment at the auth check, thirty
  test files and `deploy.sh` all justified the leaked-daemon guard with "ping needs no token". The
  guard works for the opposite reason: a foreign daemon on the port refuses OUR token, so the
  caller's start loop never sees a 200 at all. The route that genuinely answers without a token is
  `/v1/challenge` (3.6.0), which returns before the auth check, and that is what a client's route
  probe uses. The README's auth paragraph, which still said the token is required "on every route",
  names the one exception now. A new test refuses to let the claim back in.
- **An app `kind` the caller got wrong is a 400.** `POST /v1/apps {"kind":"nope"}` answered 201 and
  stored `other`, while the same mistake on `POST /v1/projects` has always been a 400. The list body
  publishes `kinds` precisely so an editor is not a second copy of the vocabulary, and quietly
  rewriting the word undoes that: a row with a chip nobody asked for, and nothing to say the value
  was discarded. An absent kind still means `other`; a kind read off DISK is still coerced, so a row
  written by a later daemon that learned a sixth kind renders with the wrong label rather than not
  at all.
- **The apps 422 fix block stops sending readers to the wrong machine.** Two defects in one block.
  It printed a header naming the hypervisor and the guest's Proxmox firewall file, and then had nothing to put under it
  whenever every failing address was loopback — which is every fresh install and every daemon
  reached through an ssh tunnel; the header now appears only when a line belongs in that file. And
  an address that TIMED OUT was handed `bind 0.0.0.0`: a timeout means the connection was not
  refused, so `ss -ltn` will show the port listening and the reader follows the instruction to a
  unit already bound the way they were just told to bind it. Refused, no-route and unresolvable
  addresses keep the rebind story; timed-out and 5xx ones get their own sentence and `systemctl
  status` / `journalctl` instead. The 422's own words stop saying "fix the bind first" when nothing
  was refused.
- **A project create refusal names the field the caller actually left out.** `{"name":"x"}` was
  answered "kind is one of software, infra, …" — a sentence about a field they never touched, while
  the brief they forgot went unmentioned; `{name, brief, cwd}` against an untrusted directory got
  the same answer, so the 409 whose sentence IS the fix was unreachable until they guessed. Kind is
  the one field nobody can leave blank (the create sheet preselects a chip, the CLI defaults it), so
  a kind that is PRESENT and wrong is still answered in its place in the form, quoting what was
  sent, and a MISSING one is checked after brief and cwd.
- **The lead's rename 409 names a fix that works.** It said "drop it from the project first (DELETE
  /v1/projects/<id>/members/<role>)" — to the lead as well, and that route answers the lead with its
  own 409, "the lead is the project — delete the project instead". The only instruction the daemon
  gave pointed at a door the daemon holds shut. The lead now gets its own sentence (delete the
  project, which leaves the session running; or PATCH it if the display name was all they wanted),
  and both sentences carry the project's real id instead of a `<id>` placeholder.
- **A raw-key send answers `delivered:true`, because it was.** `POST …/keys {"keys":["Escape"]}`
  reported `delivered:false`. Raw keys never go through the queue — they are a person at a keyboard
  and cannot wait — so the key was in the pane before the response was written; the `false` belonged
  to the text branch a key-only body never enters. Both clients seed their send-queue note from this
  object, so an Escape read back as "not sent yet" on the one send that can never be waiting.
- **`/run/huginn-claude-state` is swept at startup and daily.** `clearSessionState` runs on create
  and on end, THROUGH the daemon, so a session killed at a terminal or by a reboot leaks its state
  file: 40-odd on this host on 2026-09-19, the oldest dead since July, beside a 0-byte `.tmp` from an
  interrupted hook write and both spellings of the sidecar directories. The sweep is timid on
  purpose — a tmux read that FAILS sweeps nothing (a failure to observe is not an observation), and a
  file is taken only when its session is gone AND it has not been touched for a week, which is long
  enough that a conversation somebody meant to revive still has its transcript mapping. A `*.tmp`
  older than the window goes whoever owns it, and an EMPTY legacy sidecar directory goes with it.
- **The refresher stops calling the active login dead.** `refresh <uuid>: known_dead_refresh_token`
  sat in the journal against the account the arbiter had just switched TO — which reads as a DR
  problem and is not one: the marker was written months earlier while that profile was inactive, and
  the active guard sat below it. The guard moves above every verdict, because a profile this daemon
  has decided not to touch has no opinion to give about how refreshable it is. `active_skipped` is
  still the wire word; the journal now reads "active profile — skipped, Claude Code refreshes it
  live".
- **The revive route stops quoting the pre-1.3.0 name rule.** "letters, digits, underscore" has not
  described session names since the dash became legal, and says nothing about the dot (refused
  because tmux rewrites it to `_` and exits 0) or the reserved names. It asks `nameProblem` now, like
  the create route.
- **CI: the hook-gate startup test is hermetic.** `a gate bound to a different sentinel directory is
  called out at startup (#28)` passed on this host and failed on every GitHub Actions run. Both
  halves named the real `/var/lib/huginn-appd/headroom`, and the second spawn set no
  `HUGINN_APPD_DATA` at all — so on a hosted runner it died at module load with `EACCES: mkdir
  '/var/lib/huginn-appd/chats'` and never reached "listening on", and on this host it was a test
  writing into the LIVE daemon's store. What is under test is whether the daemon notices a gate bound
  where it does not arm, which is a comparison between two paths; neither has to be a real one. Both
  spawns are scratch now, ~/.claude included. The assertion is unchanged and gained one: the warning
  must name where the gate IS watching.

## 3.6.0 — 2026-09-19
- **A message is never welded to a person's draft again.** 3.5.0's guard held a send while somebody
  had unsent text in the live view, and 3.5.1 keyed it on keystrokes the daemon itself had relayed —
  but every paste was written down as the daemon's OWN, and the Screen tab types by pasting. The
  clients coalesce a burst of keypresses into one text op (`LiveInput.merge()`), an IME commit and a
  clipboard paste each arrive whole, so the daemon recorded the person's entire draft as its
  leftovers, decided the box was already its own, and released the next message into their sentence
  after five seconds instead of holding it for a minute. It happened to a walker's session on the
  live daemon the day it was found. A paste is now remembered only when it was a SEND.
- **Claude Code's dim ghost suggestion is no longer read as a draft.** The inline suggestion it
  offers in an EMPTY composer is ordinary text drawn in SGR-2, indistinguishable from a half-typed
  sentence once the escapes are stripped — so a phone user who had just used the Screen tab (i.e.
  inside the keystroke window the guard turns on) got a phantom `blockedBy:"draft"` over words
  nobody typed. The pane is captured with its attributes now and dim runs are dropped from the
  draft read alone; the caret is never dropped, whatever it is drawn in.
- **The daemon says when a message went into a draft anyway.** The hold is still bounded — sixty
  seconds after the last live-view keystroke — and until now the only trace was a journal line.
  `GET /v1/sessions/:name/typing` carries `intoDraft`: `{at, waitedMs, composer}` for the last
  delivery to that session that landed in somebody's unsent text, or null, cleared by the next
  ordinary delivery. `POST …/keys` carries the same object when the delivery happened
  synchronously, so whoever pressed Send is told in the answer to their own request.
- **A client can prove it is talking to this daemon before it hands over the token.** New
  UNAUTHENTICATED `GET /v1/challenge?nonce=<16-64 hex>` answers `{proof, version}`, where `proof` is
  HMAC-SHA256 with the bearer token as key over the nonce. Auto-switch used to adopt any address
  that answered with a non-blank `X-Huginn-Appd` header and then authenticate against it — 129
  authenticated requests to a fake in two minutes on the review bench. A header anybody can print is
  a fingerprint, not proof. Safe to answer in the clear: HMAC is a pseudo-random function of its
  key, the key is 256 bits, and the nonce is the caller's own. 20/s per client address.
- **`blockedBy: "trust"` reaches a client.** The folder-trust dialog — the one whose pre-selected
  answer is "No, exit", and whose options `/screen` cannot see — was reported as a generic `modal`,
  so the app said "a dialog is open on the screen" about the one dialog where the default keystroke
  kills the session. The pane's own verdict is passed through; every other selector is still
  `modal`.
- **A project message relayed by huginn arrives as a system note.** `POST /v1/projects/:id/message`
  pastes a frame rather than using Claude Code's native peer channel, so the member's transcript
  drew the USER'S relay as the member's own bubble, safety paragraph and all. The frame now names
  the project and the reader recognises it: `kind:"system"` with `project:{id, name, from}`. Frames
  written by 3.5.x still render as notes, with a null id.
- **A brand-new session stops saying its transcript "is gone".** The state file carries a transcript
  path before the hook has written to it, so every session created in the last few seconds — on
  both clients, on three routes that disagreed with each other — reported a loss that had not
  happened. A path this daemon has read once can be gone; everything else has simply not been
  written yet.
- **`/v1/account` cannot reach past `HUGINN_APPD_CLAUDE_DIR`.** It shelled out to `claude auth
  status`, which resolves its own home and cannot be redirected, so a daemon pointed at a scratch
  directory reported the host's real login while `/v1/plan` reported the stub. With the knob set the
  credentials are the only identity the route will have — the same source `/v1/plan` reads, so the
  two can no longer disagree about who is signed in.
- **Timestamps say which unit they are in.** Three fields sit outside this daemon's epoch-seconds
  convention with nothing on the wire to say so: `lastSeen`/`registeredAt` on `/v1/devices`,
  `Round.nextRunAt` (beside `createdAt`/`updatedAt` in seconds), and `serverTime`, which means
  seconds on `/typing`, `/clients`, `/watch` and `/agents` and milliseconds on `/headroom`. The
  units are unchanged — the shipped clients read them — and each now has a correctly-named seconds
  sibling: `lastSeenSec`, `registeredAtSec`, `nextRunAtSec`, `serverTimeSec`. ⚠ The old spellings
  are DEPRECATED for one release.
- **The daemon's journal is readable again.** `journalctl -u huginn-appd` was mostly PowerShell
  ScriptBlock bodies — whole scripts, hundreds of lines a run. Not this daemon's output: pwsh logs
  to syslog, journald files a syslog message under the sender's cgroup, and a tmux server first
  started by this daemon daemonises into this daemon's cgroup, so every Claude Code session and
  everything it runs lands in this unit. The unit sets `SyslogIdentifier=huginn-appd`, so
  `journalctl -u huginn-appd -t huginn-appd` is the daemon's own log while a child's real errors
  stay in the unit's journal under their own identifier; and the daemon now says once, with the
  remedy, when the running tmux server is in its cgroup.
- Docs: the README API table gains Projects, Apps, the Consoles alias, Archive, soft-end/compact,
  quick-actions, `/v1/models?local=1` and `/v1/challenge`; `/v1/ping` is documented as REQUIRING the
  token (it always did, and four comments said otherwise); `/keys` says that `keys:["Enter"]` is
  what makes a text send a send and that `{text}` alone types into the composer without submitting;
  the timestamp-unit rule is written down. Five overstated claims in this file are corrected in
  place — the draft hold's "10-minute bound", the project relay's transcript rendering, the app
  icons "rows show the app's own mark", the member-adopt body shape, and `blockedBy: "trust"`, which
  is advertised in 3.5.1 and only became emittable here.

## 3.5.2 — 2026-09-19
- **Two of huginn's own messages waiting on one session no longer arrive as one prompt** — each
  automated relay waits for its own turn to end (a person's messages still go at once, 3.5.1).
- **Ending a project leaves a session that is sitting on a question alone**, goes through the send
  queue like `/soft-end`, and tells you which members it could not wind down (`refused[]`).
- **Switching accounts keeps a `~/.claude.json` that is a symlink a symlink**, permissions unchanged.
- **App icons prefer a real PNG over a `.ico`** (a typed `<link rel="icon">`, then `apple-touch-icon`,
  then `/favicon.ico` last); `iconAt` on the row moves only when the cached bytes change, and the
  icon route's ETag is keyed on it. (Corrected in 3.6.0: this said "so rows show the app's own mark
  on the phone". None of the four apps this host ships with serves a favicon at all, so every live
  row reads `icon:false` — the mechanism works, there is nothing yet for it to fetch.)
- **Apps — the fix lines name the client, not the address it arrived on.** A row that could not be
  reached printed `IN ACCEPT -source <huginn's own address>`, a rule that can never match an inbound
  packet. huginn now records which clients arrive on each of its addresses and names those instead,
  collapsing three or more in one /24; a loopback address asks for no rule at all (it passes on its
  own once the unit binds 0.0.0.0), and an address nobody has arrived on gets a comment rather than
  a guess. `clientRemotes` is additive on `GET /v1/apps`.
- **A session you already have open can be added to a project** — `POST /v1/projects/:id/members`
  with `{"name":"<tmux session>","role":"…"}`; omit `name` and the route derives `<slug>-<role>`
  instead, which is a DIFFERENT session and 404s if it does not exist. (Clarified in 3.6.0: the
  body shape was not written down and `{"session":…}` is not it.) Dropped again without ending it
  (`DELETE …/members/:role`); renaming a project member answers 409 naming the project.

## 3.5.1 — 2026-09-18
- **Sends stopped stalling.** 3.5.0's draft guard trusted a screen capture, and Claude Code draws its
  own queued messages and its "Press up to edit queued messages" hint exactly where a draft would
  be — so on a busy session every send was held for minutes as "unsent text in the live view", and
  the queue filled. The guard now keys on what a capture cannot fake: live-view keystrokes the
  daemon itself relayed. A box holding text is the person's for a minute after their last key; a box
  reading empty for five seconds; nobody typing means no hold.
- **A person's messages never wait for a turn again.** The one-per-boundary rule from 3.4.0 made
  follow-up messages wait out whole turns — fifty-five deep on one session behind a turn
  that ran for minutes. Restored to the 3.0.3 contract: a person's message is delivered at once and
  Claude Code queues it, as it always did.
- **A message pressed again just after it was delivered is still the same press.** The duplicate
  check now also covers a copy delivered within the last thirty seconds, for messages long enough
  to be one specific message (twenty characters) — `yes` twice remains two answers.
- ⚠ Queued sends live in memory: the fifty-five held on that session are dropped by this
  restart rather than delivered in a burst.

## 3.5.0 — 2026-09-18
- **Consoles are now Apps** — the things huginn makes and hosts itself. `/v1/apps`, `/v1/apps/:id`,
  `/v1/apps/:id/probe` and the new `/v1/apps/:id/icon`; `/v1/consoles*` stays for one release and
  answers the 3.4 body, so an un-updated app 3.5.x or desktop 1.5.x still draws its Consoles page.
  The store file and the retrofit marker keep their names.
- **Every app gets its favicon.** Fetched on probe from `/favicon.ico` or the page's own
  `<link rel="icon">`, same origin only, one redirect, 2 s and 256 KB per request, `image/*` only,
  cached and re-fetched at most hourly; served with ETag/304 and `nosniff`.
- **Reachability is a prerequisite.** If a device can reach huginn to see the Apps page, it must be
  able to reach the app: adding one probes it at every address a client of this daemon has arrived
  on plus huginn's own, and refuses with 422 and the exact lines that would fix it when any fails.
  Existing rows that fail are marked "needs retrofit" and never deleted; the rebind and firewall
  lines moved onto the row that needs them, computed from what the probe saw (this app's unit, this
  app's port, one firewall line per failing address). The list-wide approval card is gone. Apps can
  name the systemd unit behind them; the four this host ships with do.
- **A message is never pasted into somebody's unsent draft.** The gate reads the composer before
  every paste and holds the send with `blockedBy: "draft"` when what is in the box is not ours,
  releasing when the person sends or clears it; live-view keystrokes keep the box theirs for a
  minute after the last one, and for five seconds when the box reads empty. (Corrected in 3.6.0:
  this said "10-minute bound like the other holds", which is the OUTER bound only — the keystroke
  window always fires first.) The same message pressed
  again while the first copy is still queued no longer queues twice — `/keys` answers
  `duplicate: true` with the first copy's place. Fixes the 2026-09-19 incident where one message
  arrived three times and one arrival was submitted welded to the user's half-typed draft.
- **A device may keep acting while its screen is locked** (`actWhileLocked`, on registration and on
  the beat): `effectiveScope` and the can-run check honour it, and the "is locked" refusal is only
  said when unlocking would help. Absent stays absent.
- Fixed: the client-address set was overwritten on the first request after a restart instead of
  being read first; a duplicate app id is 409 with the row it collided with.

## 3.4.1 — 2026-09-18
- **Only a client in live view resizes the pane.** `GET /v1/sessions/:name/screen` used to take a
  pane-size lease — and resize the operator's real tmux pane — for every viewer, so two clients
  watching one session flapped it between their two shapes. The lease is now taken only with
  `?live=1`; a plain read renders the pane as it is. One holder per session, keyed on
  `X-Huginn-Client`: a second live client is answered with `leaseHeldBy` instead of taking the
  window, and only the holder's `DELETE …/size` releases it. Older clients stop resizing panes.
- **Consoles probe the address the host actually answers on.** The seeded rows carried the name
  `huginn`, which resolves to a LAN interface none of the four units listen on, so every row read
  "not answering from the host" forever. Seeds are written with the daemon's own address (the bind,
  or the tailnet address when the bind is a wildcard); an existing store is re-pointed on the next
  start for rows still carrying the old literal, never for a row the user edited. The rebind card
  lists all four units — it used to exempt one as "already binds 0.0.0.0" while opening its port in
  the firewall step anyway — and says where the probe runs, so `up` cannot be read as "your phone
  can open this".
- **A background task reports back once.** A task-notification is written to the transcript twice —
  as the queue record that enqueues it and, when the queue drains into an idle Claude, as a `user`
  record carrying the same element 40 ms later — and the reader drew a note for each. The note is
  drawn from the queue record only (a notification absorbed into a running turn never gets a
  `user` record at all: 645 of 1031 on this host) and the echo is dropped. Replayed over 955
  transcripts: exactly the 386 echoes gone, nothing else moved.

## 3.4.0 — 2026-09-18

Wave 3 — Projects and Consoles — and the daemon's share of a 99-finding edge-case hunt.

- **Projects.** `POST /v1/projects` makes a cluster: a lead session and, once the lead writes a
  tagged manifest, members it proposes — each spawned through the create path with a native peer
  name (`<slug>/<role>`) and the startup hold, so a member's first prompt is never lost. `GET
  /v1/projects` lists rows with live counts (alive, busy, waiting), `GET …/:id` answers
  `{project, row, live}`, `…/dashboard` rolls up state, needs-you, headroom, pending sends, turns,
  tokens and cost per member with a cursor that does not re-walk twelve spines on every poll,
  `…/spawn {approve, manifestRev}` answers per role with HTTP 200 even when part of it failed,
  `…/message` relays one member's words to another THROUGH the send queue (turn, modal and
  startup holds all apply). (Corrected in 3.6.0: this also claimed "the transcript reader draws the
  arrival as a system note with the sender's name, never as your own bubble" — true of Claude
  Code's NATIVE peer channel, and not of this route, whose pasted frame was drawn as the reader's
  own bubble until 3.6.0 taught the reader to recognise it.) An untrusted project folder is refused rather than
  pre-trusted behind Claude Code's back; spawning is refused with the arbiter's reason while STOP
  is armed; `MAX_MEMBERS` is 12. The manifest's tag — the anti-injection secret a proposal is
  checked against — never leaves the daemon: seven send sites strip it.
- **Consoles.** `GET /v1/consoles` lists the host's internal pages from a hand-edited registry with a
  liveness probe as seen FROM THE HOST — bounded at 2 s, so a page that accepts connections and
  never answers reads as down instead of hanging the request; `up` is null until the first probe.
  `POST`/`PATCH`/`DELETE` edit the list (per-row `version`, 409 with the current row),
  `POST …/:id/probe` checks one on demand. The rebind and the four hypervisor firewall rules that
  would make these openable from a phone ride the list as an approval card the app shows and
  nothing executes; it says `applied: false` until the user runs them and touches
  `consoles-rebind-applied`.
- **A send never goes where it should not.** Composer text that starts "1." no longer reads as a
  dialog (it held every send forever); a tall question dialog is a modal at any pane height; a
  human send is held behind a waiting question (`blockedBy: "attention"`) until somebody answers,
  and two messages queued behind a dialog go out one per boundary instead of spliced into one
  turn; text with Enter is refused with a 409 rather than typed into a login shell — the shell was
  RUNNING chat messages; `/soft-end`, `/compact` and a graceful archive refuse to type their phrase
  into a live dialog and arm their auto-end only from the send's own settle.
- **Session names and tmux.** Dots are banned (tmux silently rewrites them to `_`, and the rename
  route was migrating another session's state onto the rewritten name); `login`, `ask`, `plan` and
  `compacting` are reserved; every readback comes from tmux itself and a rename that cannot be read
  back is a 500, never a guess; the hook's sidecar dirs are dotted so a session named `ask` no
  longer collides with them; "tmux is not answering" is a 503, not a 404 that ends a session;
  `/answer` is serialised per session so two answers cannot both type a digit.
- **Transcripts, chats, uploads.** A message the queue drained between polls no longer appears
  twice; the newest record no longer vanishes when the tail window opens mid-character; a queued
  Round message is delivered or explained when its run finishes, never dropped; a stalled chat does
  not spawn a second run; a store error on an upload answers 507 with the errno instead of 413;
  a spawn failure never renders as a negative exit code; every JSON body is validated (400) and an
  unhandled error answers a generic 500; an agent's task label survives a very large first prompt.
- **Headroom and hooks.** A hand-armed STOP sentinel survives the tick and shows on `/v1/status`;
  the heads-up fires for a second Fable window; the hook gate is installed bound to the daemon's
  real sentinel dir and the daemon warns at startup if they disagree; DST no longer misdates a
  reset; the settings file is rewritten through a `realpath`, keeping its mode.
- **`X-Huginn-Appd: <version>` on every response, including the 401.** A client can prove it is
  talking to huginn before it offers a bearer.

## 3.3.0 — 2026-09-18
- **`GET /v1/files/image`** — a host image Claude named by path, served to the client instead of
  printed as a path. Roots are the uploads dir, the scratchpad render dir, Claude's own scratch dir,
  and — only with `?session=` — that session's cwd. Containment is checked twice, lexically and then
  against `realpath` on both sides; a root that cannot be realpath'd is dropped rather than matched
  as a string. `nosniff`, `private, max-age=300` and an `ETag`/`304` on every response; 403, 404,
  415 and 413 for outside-root, missing, non-image and oversize. SVG is refused by name:
  `image/svg+xml` is the correct type for those bytes, which is precisely the problem.
- **`?session=` widens nothing unless the session is live on tmux.** A state file outlives the
  session that wrote it, so liveness is asked of tmux and the cwd of the state; an ended session
  and a killed one both stop widening the roots, and they fail in opposite directions.
- **`pruneUploads` sweeps at most once a minute.** A ten-file attach was ten full readdir+stat
  sweeps of the same directory on the event loop streaming those ten uploads to disk. Retention is
  measured in days; the sweep only has to beat a burst. Images are still never pruned.

## 3.2.1 — 2026-09-18
- **A STOP the session window armed now clears when that window resets.** The hook gate's STOP
  sentinel arms at `stopPct` of the 5-hour window and was meant to clear once it dropped under
  `clearBelowPct` — but the clear also required the WEEK to be under that number, so a sentinel
  armed at "session 71%" stayed up after the window reset to 4% because the week read a perfectly
  normal 69%, and every spawn on the host was held for hours. The clear now asks only the window
  that armed it; a week-armed STOP keeps the week's own hysteresis (red arms it, low clears it),
  and a red week still arms regardless.

## 3.2.0 — 2026-09-17
- **Archive a session: fully ended, with the way back kept.** `POST /v1/sessions/:name/archive`
  ends a session gracefully by default (the wind-down phrase, a 409 while a question is waiting,
  the kill once it settles; `mode:"now"` is the escape hatch) and keeps a card: title, folder,
  model, last message, the exact `cd '<cwd>' && claude --resume <uuid>`, and a COPY of the
  transcript — Claude Code clears its own after `cleanupPeriodDays`, so without the copy a stored
  resume command would silently expire. `POST /v1/archive/:id/revive` recreates the session under
  its old name (`<name>2` when taken), restoring the kept transcript first when Claude Code no
  longer has one, and marks it launching so the startup hold covers its first message. Archived
  conversations never appear in `/v1/sessions`, so the picker, the palette and the widget inherit
  nothing. 64 rows, oldest evicted first; rows never time-expire; `DELETE` is the only remover.
- **Keep-awake (off by default).** Optionally send one tiny request when no 5-hour usage window is
  running, so a work session never starts on a cold window. Between windows the usage endpoint
  reports the session row with no reset time; that one field is the trigger. Haiku 4.5 pinned by
  dated id, at most once per window, persisted before the spawn so a restart cannot double it,
  optional local quiet hours. Vetoed by a red or exhausted window, an armed STOP/STOP-FABLE, an
  account switch in flight or cooling down, an unreadable usage endpoint, and by having already
  fired inside the current window. `/v1/status` reports whether a window is running, when it ends,
  and why keep-awake last did or did not fire. Nothing activates on upgrade: Settings → Usage &
  headroom → "Keep a window rotating".
- **A first message the pane swallowed is now sent, not merely logged.** Bytes pasted in the last
  second before Claude Code paints are discarded before the TUI attaches, so waiting for them could
  only time out — and the Enter that followed went into a composer that was by then up and empty.
  On a timeout the daemon looks once more: a composer drawn and holding nothing gets the message
  re-pasted once, then Enter; a composer holding anything else is left strictly alone (a bare Enter
  there submitted somebody's half-written line — it did); a pane with no composer keeps the old
  behaviour. Six sends made ~800 ms before the paint against the real binary: six delivered, each
  exactly once.
- **The startup hold covers the sessions `cc` makes, which is most of them.** The gate was keyed on
  a mark only the create route set. A session with no mark is now held when tmux says its window
  was born seconds ago, the pane has no composer and no shell prompt, and the pane was started with
  a command that runs `claude`. A plain shell is never held, nor an empty pane running something
  else. `HUGINN_APPD_STARTUP_GRACE_MS` widens the 20 s ceiling.
- **Renaming a session no longer strands the messages queued for it.** The rename moved everything
  but the send queue and the startup mark; both move now, the queue's timer with them, and a rename
  to the name it already has stops erasing the row it was meant to move.
- **A held send says what it is waiting for.** `POST /v1/sessions/:name/keys` answers `blockedBy`
  beside the queue position, in the words `GET /typing` uses.

## 3.1.1 — 2026-09-17
- **A skill Claude loads is a card, not a message from you.** Claude Code writes a skill's whole
  instruction body into the transcript as a `user` record with nothing in the text to mark it, so
  the Conversation tab showed it as a multi-kilobyte message you appeared to have typed (16.6 KB
  of one skill, in one real session). The `Skill` card is now the whole of a skill load and names
  the skill instead of dumping its input; the body folds into it, or shows as one compact chip when
  the call itself has scrolled off. The record's `sourceToolUseID` is the tell — `isMeta` alone also
  marks image captions and a resumed run's "continue" line, which must stay messages. Replayed over
  891 transcripts: 65 user bubbles reclassified, nothing else moved.
- **A paste is confirmed on screen before Enter is pressed.** Measured against the real Claude Code:
  bytes that arrive 0.8–2 s before the composer paints sit in the box unsent, and 3.0.7's 20-second
  grace could expire and deliberately paste into a pane it had just found empty (it did, on a
  live session at 23:54:49). Every send now waits — 50 ms polls, 3 s bound — until the
  composer visibly holds the text or a `[Pasted text]` marker, then presses Enter, then confirms
  the composer let go within a second; otherwise it writes a grep-able journal line with the pane's
  bottom rows. The composer is the LAST caret on screen, never the bottom region: a submitted
  message is echoed above the box with the same `❯`.

## 3.1.0 — 2026-09-16
- **A serving device says whether it serves while nobody is logged in.** The generate-scope device
  row carries a `persistent` facet, accepted at enrolment and on the 60-second beat, so Devices
  can tell a machine that serves 24/7 from one that serves only while somebody is logged in.
  Nullable on the wire: a runner that never said carries no field at all (older CLIs are
  unaffected, and a client can tell "no" from "never said").
- **`/v1/ping` says which of the daemon's addresses answered you** — `via: {addr, port}`, the
  local end of the caller's own socket and nothing else. Clients with pinned routes use it to
  label the route they are actually on.

## 3.0.7 — 2026-09-15
- **Your first message no longer prints under the answer to it.** Claude Code writes the opening
  prompt of a run three ways — a queue `enqueue`, a `dequeue` when it drains, and the ordinary
  `user` record — and the transcript reader treated the `dequeue` as nothing. The prompt stayed
  "queued", floated to the bottom, and the real record was dropped as its duplicate. Every chat and
  every session did this; escalating a local chat to Claude made it obvious, because there the whole
  conversation is one long message and one reply. A drained queue is now DELIVERED at the point it
  drained, in send order, and each delivered message swallows exactly one later copy of itself.
  Replayed over all 907 transcripts on the host: 838 reorder, nothing gained, nothing lost.
- **A message sent the instant a session is created is held until Claude is up, then delivered.**
  `POST /v1/sessions` answers ~30 ms after tmux starts; Claude Code draws its composer about two
  seconds later, in one write. A paste in that window vanished, or submitted and came back typed
  but unsent. The send queue now knows a third reason to wait — `blockedBy: "starting"` — for a
  session the daemon launched whose composer has not appeared; it releases the moment the caret
  draws (20 s grace, then delivers anyway and says so in the journal). Only sessions appd started
  are ever held; a plain shell pane is never. Clients that show the wait should render
  `starting` as "waiting for Claude to start", not as a turn finishing.

## 3.0.6 — 2026-09-15

- **A session held up by a question says so again.** "Huginn needs you" went quiet: a session
  sitting on an AskUserQuestion or a plan approval kept reporting `running`, so both clients drew
  it as *working* — no red row, no notification, and the send queue's modal gate opened straight
  into the dialog. The state word comes from the one flat file `huginn-claude-title` keeps per
  session, and that file is last-writer-wins across the whole session: the PreToolUse that RAISES
  the dialog writes `running`, the `Notification` that corrects it to `attention` arrives about
  six seconds later (measured against a live dialog on Claude Code 2.1.258) — and fires exactly
  once, so the next tool call from any background agent of that session puts `running` back and
  nothing ever takes it off again. Wave 1 made background agents ordinary, which is when a
  long-standing race became the normal case. The fix reads the marker the hook already keeps for
  this and only this thread: the AskUserQuestion / ExitPlanMode sidecar, which is deliberately not
  cleared by another tool's PreToolUse. A `running` session with a live sidecar for its own
  session id now reports `attention`, dated from when the dialog was raised; `idle` is never
  promoted, so a sidecar whose clear was missed cannot pin a session at "needs you".

## 3.0.5 — 2026-09-15

- **The push counter survives a restart and carries an epoch.** The phone decides how often to
  wake itself by comparing the host's tally of pushes sent to this install against what actually
  arrived — and on 2026-09-15 that page read "1274 of 916 pushes arrived — nothing dropped". Both
  numbers were honest; neither was comparable. The tally lived on the token row, and a Firebase
  token reissue rebuilt that row from zero, so the host restarted counting in August while the
  phone kept counting from July. A retired registration and an unreadable `push.json` lose it the
  same way. The count now carries across a rotation, and every count carries a `pushEpoch` — a
  per-install string minted when the counter is created and reissued whenever it genuinely has to
  restart, returned on `GET /v1/push` beside each device and on `/v1/watch` (long poll and stream)
  beside `pushesSent`. A client compares only within an epoch and rebaselines when it changes,
  which is the difference between a deficit check that works and one that answers "nothing is
  ever dropped" forever. Additive: a client that does not read the field is unaffected.

## 3.0.4 — 2026-09-15

- **The daemon's own lines stop waiting on a boundary that will never come.** With a person's
  message out of the turn queue (3.0.3), what is left in it is headroom's heads-up, the model
  ladder and the resume phrase — and on plenty of real sessions the marker they wait for is never
  written at all: `system/turn_duration` appears only when a Stop hook ran, and 14 of the 25 most
  recent transcripts on this host contain none. So an assistant record that ended its turn now
  counts as a boundary too, and the title hook's own state file is read as a second source: an
  `idle` stamped after the line was queued releases it, an `attention` holds it, because prose
  typed into a numbered prompt is lost or misread.
- **A held message can say how long it has been held.** `GET /v1/sessions/:name/typing` reports
  `waitedMs` beside `blockedBy`, so a client showing a send queued behind a dialog can say "held
  for 90 s" rather than looking like nothing happened.
- **Nothing leaves the queue undelivered in silence.** Every drop writes one journal line naming
  the origin, kind, session and reason. The reason used to live only in a struct that `GET
  /typing` reads, which is why the 43 messages 3.0.2 fixed left no trace anywhere — that was half
  the bug, and it is the half a log would have caught in a minute.

## 3.0.3 — 2026-09-15

- **A person's message lands at once, busy session or not.** 3.0.0 held a message sent into a
  running session in the daemon's queue until the turn ended — nothing showed in the pane, and on
  a session inside a long agent turn the sender saw the message vanish. 2.x typed it immediately
  and Claude Code's own queue showed it under the composer and took it up after the turn; that is
  back. Only a dialog on screen still holds a message (text typed into a selector is swallowed
  with no trace). The turn-boundary queue now serves the daemon's own automated lines only —
  headroom's heads-up, the model ladder and the resume phrase, which must not land mid-turn.

## 3.0.2 — 2026-09-15

- **A message sent into a busy session is never lost.** 3.0.0's turn-boundary queue only opened
  when the transcript's LAST record was the turn marker, but Claude Code writes bookkeeping
  records after it (last-prompt, ai-title, mode, permission-mode, atis-latch, cost-state), so on
  a session that kept working a queued message waited ten minutes and was dropped without a
  word — 43 of them on one session. The boundary is now read from the last CONVERSATIONAL record,
  and a person's message is never dropped on timeout: it waits for the turn to end, however long
  that takes. Automated lines (headroom's heads-up, ladder and resume sends) keep their timeout.

## 3.0.1 — 2026-09-15

- **Quick-action templates are host-owned.** The wording the clients put in front of a quoted
  selection (Explain · Execute · Ask in new chat · Quote) now lives on this host, is served on
  `/v1/status` beside the soft-end phrase, and is editable from either client through
  `PATCH /v1/quick-actions` — so the two clients cannot drift into two different prompts for the
  same button. Control characters are stripped and each template is capped at 400 characters,
  because these strings get typed into a terminal.

## 3.0.0 — 2026-09-15

Huginn 3. The daemon becomes usage-aware: one subsystem, one arbiter, and every automated line it
types into a session goes through the same turn-boundary queue.

- **Headroom.** `lib/headroom.js` keeps a per-account model of the three windows Claude's `/usage`
  shows (session, week, week-Fable) with their reset times, polled every minute while anything is
  running, and notices a window resetting — which nothing did before. `GET /v1/headroom` is the
  whole picture; `/v1/status` carries a one-line summary; `/v1/plan` now says WHOSE usage it is
  (email, account id, plan), cached together with the numbers so a switch cannot label the new
  account's bars with the old name.
- **A long message reaches a session in one piece.** `POST /v1/sessions/:name/keys` accepted
  8,000 characters and typed them with a single `tmux send-keys -l`; the cap is now 100,000, the
  same as a chat body. Delivery switched from typing to **bracketed paste** (`tmux load-buffer`
  on stdin, then `paste-buffer -p -d`), measured at 0.011s for 20KB against 1.7s for the same
  text in 2KB chunks, with no length limit at all because the payload never touches the tmux
  command line — which has a hard ~16,340-character budget that a long session name eats into
  1:1. The pane shows ONE "[Pasted text]" placeholder instead of one per chunk. `-p` is not
  optional: plain `paste-buffer` silently rewrites every newline to a carriage return, and the
  pane renders correctly while the transcript stores the wrong bytes. `send-keys` with the
  150ms submit beat survives as the fallback when the pane buffer cannot be reached.
- **A message is no longer delivered into a turn that is still running.** The CLI queues a
  mid-turn message and then splices it into the turn in flight — recorded in the transcript as
  `"reason":"absorbed_mid_turn"` — so the message that was already running never finishes what
  it was asked to do. Session sends are now queued in the daemon and released only at a real
  turn boundary (one `system`/`turn_duration` record per completed turn) with the pane also
  checked for an open dialog, which the transcript cannot see. New `GET
  /v1/sessions/:name/typing` reports what is waiting and why; `pendingSends` joins the session
  list rows. Interrupt keys are never queued. This is also the road every automated line takes:
  the heads-up, the `/model` step-down and the resume phrase below are queued sends, which is
  why none of them can land mid-answer. New pure module `lib/typing.js` with its own suite.
- **One arbiter.** Account auto-switch (unchanged rules, now `settings.accountSwitch`), the Fable
  model ladder for LIVE sessions (a framed heads-up at 85 % so Fable writes its own handoff note,
  a session-only switch to Opus at 92 % at the next turn boundary — the `/model` picker's
  "this session only" choice, so the host's default model is never rewritten — and back up when the
  week resets, only for sessions the daemon itself moved), and the sentinels are decided in one place with one cooldown. A switch
  helps new runs only — a running session keeps its token — which is why the ladder exists. If the
  CLI moves a session off Fable by itself the daemon records it and never fights it.
- **Auto-resume.** A session stalled on a usage limit is deterministic in its transcript (an API
  error with status 429 and the reset time). Claude Code's own auto-continue handles the simple
  case; the daemon watches it and covers what it cannot: sessions it restored after a reboot or
  restart, a wait that was cancelled, a reset more than a day out, headless chats and rounds
  (re-run the turn), and — through the hook gate — workflow subagents. Only if nothing was typed
  since the error, at most three times, and it says which sessions resumed and how. Default on;
  per-session override.
- **The Fable consent dialog is a prompt card.** When Fable hits its cap the CLI asks whether to
  bill usage credits, switch for this session, or cancel — and an unanswered dialog loses the turn.
  The pane detector now recognises it and both clients offer its rows as buttons, the session-only
  switch recommended; left unanswered for two minutes on a session with auto-resume on, the daemon
  picks that row itself. The 92 % step-down exists so the dialog rarely appears at all.
- **A hook gate for workflows.** `deploy.sh` installs a `SubagentStart` (and `PreToolUse
  Agent|Workflow`) hook that HOLDS new agent spawns while `headroom/STOP` or `STOP-FABLE` exists —
  verified to hold agents spawned inside a Workflow script while the parent keeps working. The
  daemon arms the sentinels at 70 % session / 88 % Fable-week and clears them below 50 %. The gate
  delays and never denies: a hook that times out fails open in Claude Code, so the hold self-releases
  30 s before its own timeout.
- **Idle logins stay signed in.** Saved accounts that are NOT active are refreshed on a timer
  (five minutes before their access token expires) with the same grant, client id and lock file the
  CLI uses, written back under the account's own id, never touching the live credentials file — the
  active login is the CLI's to refresh, and refreshing it out from under a running `claude` is how
  it signs itself out. A switch to a login whose refresh token has expired is refused with the
  reason instead of failing on the next run. `activate()` now takes the CLI's refresh lock.
- **Subagents are streams.** `GET /v1/sessions/:name/agents?all=1` lists every agent and workflow
  member of a session, and `GET /v1/sessions/:name/agents/:agentId/transcript` reads one agent's own
  transcript with the same paging as the parent's.
- `GET/POST /v1/autoswitch` are kept as aliases for one release and go in 3.1.

## 2.85.0 — 2026-09-01

- **Sessions survive a reboot / power cut.** Until now, when huginn lost power or
  the box rebooted, the tmux server died with it and every live Claude Code session
  was gone — the conversations were still on disk (Claude Code can `--resume` any of
  them) but nothing knew which tmux session held which id. The daemon now keeps a
  durable registry of live sessions in `DATA_DIR/active-sessions.json`: a session is
  recorded when it is created, its Claude session id is filled in by a reconcile
  timer once the title hook writes it (and sessions started outside the daemon, e.g.
  interactive `cc`, are picked up the same way), and it is dropped when the session
  is killed or an auto wind-down settles. On startup, if the tmux server is GONE
  (the tell of a real reboot, since the server otherwise lives in its own systemd
  scope and outlives an ordinary `systemctl restart huginn-appd`), each recorded
  session is recreated running `claude --resume <id>`, so the conversations come
  back where they left off. An appd-only restart changes nothing — the sessions
  never died, and the restore is a deliberate no-op when the server is still there,
  so nothing is ever double-created. A session with no resumable transcript on disk
  comes back as a fresh `claude` in the same directory rather than being lost. The
  id is validated as uuid-shaped before it reaches the shell tmux runs, so a
  malformed id degrades to a fresh session instead of injecting. New pure module
  `lib/session-registry.js` with its own suite.

## 2.84.0 — 2026-09-01

- **Test sessions no longer surface in the desktop as phantom sessions.** The
  route/lifecycle test suites create throwaway tmux sessions (`life-<pid>-*`,
  `ident-<pid>-*`, `ov*_<pid>`, …) on the same default tmux socket the live
  daemon and the interactive `cc` sessions share. When a test child was SIGKILLed
  (a spend-limit kill, a wedged run) before its `after()` cleanup could fire, those
  sessions leaked and appeared in the client's session list as backend noise. The
  daemon now accepts `HUGINN_APPD_TMUX_SOCKET`: when set, every tmux call is pinned
  to a private `-L <name>` server, and the tests point it at a per-pid socket
  nobody reads. Production leaves it unset — behaviour on the default socket is
  unchanged. `-L`, not `TMUX_TMPDIR`, because an inherited `$TMUX` from the pane
  that launched the suite overrides the latter but never the former.

## 2.83.0 — 2026-08-31

Fixes from the 2026-08-30 program-wide audit.

- **Remote runs are no longer killed during a long, quiet tool call.** A device
  `/beat` now refreshes its in-flight run's liveness (runners beat every 60s, well
  inside the 5-minute silence window), so a build that streams nothing for minutes is
  not mistaken for a dead device — and the beat carries a `cancel` flag so a Stop
  reaches a run sitting in a quiet tool.
- **The "Auto-switch is stuck" push fires again.** It had been dead at the default
  threshold: the gate read an undefined value, so `percent >= undefined` was always
  false and the once-a-day warning never fired. It now uses the effective threshold.
- **A crash mid-write no longer silently destroys a chat or a scheduled Round.** Chat
  `meta.json` and round files are written atomically (tmp+rename, `0o600`), and the chat
  directory is `0o700` so a transcript stays off other users even if the data dir is
  loosened.
- **A missed Round slot is recorded as a skipped run** (and can notify) instead of only
  logging, and one corrupt round file no longer stalls every later round in the tick.
- **A project-level FCM 404 no longer unregisters the whole fleet** — a dead token is
  decided by the error code, never the bare HTTP status.
- Auto-switch no longer reverts a settings change made while its tick was running, and
  account activation reports `identityRestored` honestly.

## 2.82.0 — 2026-08-28

Tokens bill at the rate that was in force when they were spent.

- **The session estimate learned that a price is a fact about a moment.** Claude
  Sonnet 5 launched on an introductory rate — $2/$10 per MTok against the $3/$15
  sticker — and the table priced every sonnet-5 token at sticker, overstating any
  session that touched that model by a third. `lib/pricing.js` now carries a
  `RATE_ERAS` table beside the family cards, and each record reaches the pricer
  with its own timestamp. On two real transcripts on this host the model's line
  moves $0.3463 → $0.2309 and $0.5045 → $0.3363.
- **This is permanent, not a four-day patch.** The window closes on 2026-08-31,
  but a session from August priced next March still bills what August cost — the
  era is a property of the tokens, not of today's date, and nothing here expires
  when the window does. It is the rule the unsplit cache write already followed:
  price what the record says happened.
- **The era is Sonnet 5's alone.** A family is matched on a loose substring
  because families are disjoint out there; an era lives *inside* one, next to
  siblings that were never on it. `claude-sonnet-4-6` has been $3/$15 its whole
  life, so the era's marker is anchored — the id must end at the model or at one
  of the date suffixes that really reach a transcript. A leak there would have
  understated every 4-6 session by a third with a perfectly renderable number.
- **A record with no timestamp takes the cheaper of the two cards it might have
  been**, read off the cards rather than assumed. An undated record was written
  on one side of the boundary or the other and nothing says which; an estimate
  put in front of a person should under-state what it cannot evidence rather
  than invent spend it has no record of.
- **The wire shape is unchanged.** `totals.estCost.byModel` is still one row per
  model *name*: a session spanning the boundary shows a single `claude-sonnet-5`
  row whose dollars are the era-correct sum. The eras are an accounting detail of
  the pricer, and no client decodes them. `usd`, `agentEstCostUsd` and
  `unpricedTokens` keep their contracts, and rounding still happens once per
  rendered row.
- **Both accumulation paths carry the timestamp** — the spine and the per-agent
  one, which calls the pricer separately. That second one is the failure nothing
  on screen would have looked wrong for: with the timestamp dropped, an agent's
  sonnet-5 spend silently lands on the undated fallback, which is *correct* for a
  record inside the window and wrong for one after it.

## 2.81.0 — 2026-08-27

The Electron desktop client is deleted, and its update channel with it.

- **`/v1/desktop` is gone** — not emptied, not deprecated: unrouted. A GET to it
  falls through to the ordinary 404, like any path that was never a route at
  all. `DATA_DIR/desktop` is no longer read, joined or created, so a directory
  of that name left on a deployed host is stale bytes nothing can reach.
- **`/v1/desktop-kt` is untouched**, and deliberately stays under its own name
  rather than being promoted into the vacancy: the 0.5.x clients still
  installed poll THAT path, and a retired route is better left a 404 than
  quietly re-pointed at a different application's feed.
- **Why the split existed, and why removing it is safe.** Two channels, two
  directories, two manifests, a release-script assertion that the Electron feed
  was still intact after every Compose release, and a test that neither channel
  could reach the other's files — all of it protected one thing: a running
  program being handed an "update" that replaced it with a different
  application. That program no longer exists in the repo, by maintainer decision on
  2026-08-27 — strictly Compose. A guard with nothing behind it stops being a
  guard and becomes a rule that fails a release for the wrong reason.
- Installed Electron copies are not migrated, and now never will be: the
  graceful handover that was planned — a final notice release, then a Compose
  installer taking over the Windows install path and uninstall key — was
  superseded by the directive. Those copies simply go stale where they sit, and
  should be uninstalled by hand.

## 2.80.0 — 2026-08-27

The session overview learns what the run would have cost.

- **`totals.estCost`**: the session's tokens priced at Anthropic's published
  API list rates, broken down **per model** — a session that ran opus for the
  work and haiku for a subagent has no single blended rate, so one figure over
  both would be a number about nothing. Cache writes bill by TTL, read from the
  nested `usage.cache_creation` split (1.25× input at five minutes, 2× at an
  hour); a write whose TTL nothing recorded takes the cheaper of the two rather
  than inventing spend it has no record of. A model the table has never seen —
  the local tier, the CLI's own `<synthetic>` records — is never rounded to a
  neighbouring family: its tokens come back as `estCost.unpricedTokens`, said
  out loud instead of quietly dropped. `totals.agentEstCostUsd` is the share of
  the total that came from agent files, so a fan-out can say how much of the
  bill it was. Both are null when no record carried usage at all, and both ride
  `totals` — so the cheap `/overview` route carries them, not just `/graph`.
- ⚠ **It is an estimate, and none of it was charged.** This account is on a
  subscription; the figure answers "what would this session have billed on the
  API", and the clients caption it as exactly that. Rates live in a static
  table in `lib/pricing.js`, cached 2026-08-27 — nothing asks the network what
  anything costs, so a transcript prices the same way on a box with no route
  out, and that date is the only thing that says when the table was true.

## 2.79.0 — 2026-08-27

The devnotes wave, server side: pages, the session map, honest budgets, and
rows that leave when their machine does.

- **Scratchpads**: `/v1/scratchpads` CRUD — Main minted on first list and
  protected, rev-guarded saves that answer a 409 with the current page, and
  the reference lane: `scratchpadId` on a chat message quotes the page into
  the text server-side (composed at queue-receipt, so the transcript shows
  what was actually sent), on session keys it rides as a marker to a per-send
  snapshot file. A page whose own content contains the closing marker gets a
  tag on both ends, report-tag style. Never in the watch digest.
- **Session overview**: `lib/sessiongraph` walks a session's whole transcript
  incrementally — turns become blocks, subagents join the spine through their
  `.meta.json` tool-use id (both workflow directories now scanned; one was
  invisible), token totals are summed once per API call after measuring that
  per-record summing overcounts cache reads 2.7×. Three routes: `/overview`,
  `/graph` with a two-number cursor (`unchanged` still carries the meta, so
  goals typed on one device reach the other on an idle session), `/meta` into
  a per-`claudeSessionId` store the tmux name can never corrupt.
- **`/v1/rounds/polish`**: the caged one-shot, aimed at a Round's own runtime
  frame — sonnet, no tools, no persona, one turn, input-hashed single-flight;
  failures degrade and are never cached.
- **Plan**: the `spend` block is parsed (minor units + exponent, percent,
  severity, disabled reason) and extra usage shows for any account that EVER
  enabled credits — the old `is_enabled` gate hid a paused month's real spend.
- **Devices**: `devices.json` writes are atomic+0600 like the other stores; an
  FCM UNREGISTERED verdict retires the client row with the token; a daily
  validate-only push sweep discovers uninstalled phones on a quiet host; and
  device views carry `lastSeen` so "not reachable" can say since when.
- **A seal landing inside a request's own body window is refused** instead of
  the stale pre-read waving the message through to reopen the chat — the one
  interleave settleRun's single-turn shape cannot cover.
- Session previews filter terminal DA/DSR replies (a `❯ 4;21;…c` echo was
  presented as the session's last line).
- Removed: `POST /v1/push/test` and `POST /v1/alerts/test` — nothing real
  called them.

## 2.78.0 — 2026-08-25

- Refusals and host badges name the MACHINE a person knows ("DESKTOP"),
  never the "-llm" serving credential the UI no longer shows anywhere:
  hostNameFor, canServe, canRun and the wrong-model refusal all resolve
  through the machine key when a claude sibling names the box.

## 2.77.0 — 2026-08-25

- An UNSTARTED chat (no turns, no claude session, nothing running) may
  re-decide its model freely — including onto a local machine, between
  machines, and back to Claude. The pin protects HISTORY, which an empty
  chat does not have; before this, both clients' "New chat, then pick the
  model" flow was refused with an instruction to start the new chat the
  user was already looking at. Crossing onto a machine runs the same
  checks as creation (resolution, serving state, forced ask); a STARTED
  chat keeps every existing pin.

## 2.76.0 — 2026-08-25

- One box, ONE device. Every row now carries a `machine` key — reported by
  current runners, derived from the name for older rows (`<host>-llm` rejoins
  its host) — so every renderer folds a machine's claude and serving
  enrolments into one object with capability facets. The rows themselves stay
  separate where authority is decided: the serving credential can never gain
  claude reach, and nothing about routing changed.
- Catalog rows are titled by the machine's own name ("Qwen3 8B - DESKTOP"),
  not the serving credential's - the `-llm` names are internal labels.

## 2.75.0 — 2026-08-25

### Added
- **The local-model family.** A generate-scope enrolment may advertise a model
  catalog (display-only, cleaned at ingest); the daemon mints it a stable
  `llmSlug` and echoes it — every local row id is `local-<llmSlug>-<modelSlug>`.
  `GET /v1/models?local=1` unions those rows (`family:"local"`, `available`,
  `host`), opt-in so old clients never see rows they would 400 on. Picking a
  local row IS the host choice: the chat is forced ask-mode, pinned to its
  machine for life, and refused at the button when the machine cannot serve.
  The work item rides as mode `generate`; Rounds refuse the family at create,
  patch AND fire; a local-family run can never record spend, whatever its
  result frame claims.

## 2.74.0 — 2026-08-25

### Added
- **The `generate` policy rung** (the local-AI tier, ahead of the feature).
  `generate` joins the scope lattice as an EXCLUSIVE rung: it matches only
  itself, in both directions — so a claude device can never be offered
  local-model work, and a serving device can never be offered ask or act. A
  locked generate device keeps serving (a generate run mutates nothing, and
  dropping it to look would sideways-grant ask). Junk scopes at registration
  now floor to generate; an absent scope still enrols at look. `scopeCovers`
  replaces raw lattice comparison everywhere.

### Changed
- A pre-check refusal blames the lock only when unlocking would actually help;
  otherwise it names the scope, because the scope is what somebody would change.
- Registration scopes are normalised (trim + lowercase), matching the runners.

No generate work can be produced yet — chats and Rounds cannot reach the mode
until the local tier ships. This release is the fence, ahead of the field.

## 2.73.0 — 2026-08-25

### Changed
- **An unknown model or effort id is refused loudly.** `POST`/`PATCH` on
  `/v1/chats` and `/v1/rounds` used to treat any unrecognised model id as
  "use the host default" — a typo or a foreign id silently changed which model
  answered, and nothing said so. Absent, null or empty still means the default;
  an unknown non-empty id is now a 400 naming the id and pointing at
  `/v1/models`. Effort gets the identical matrix. A refused PATCH no longer
  half-applies the rest of the body.

## 2.72.0 — 2026-08-25

### Fixed — a broken transcript no longer kills the daemon

Found while writing a test for something smaller. `handleClaudeEvent` was called
from a stdout `data` handler with **no try/catch** — the device path at
`/work/:id/events` already had one; the local spawn did not. That function appends
to the transcript, so a disk that is full, read-only, or holding a file where a
directory should be turned one broken chat into an **unhandled exception and a dead
process**: every tmux session's reader, every other chat, every Round. The `close`
handler called `settleRun` unguarded for the same reason. Both are guarded now.

### Fixed — a run that cannot write its ending still gives back its slot

`settleRun` does several disk writes before `run_.finish()`, and a throw abandoned
the entry in `activeRuns` forever. That set IS the local run pool
(`MAX_CONCURRENT_RUNS = 3`), so each leak permanently cost a slot; after three,
every locally-hosted chat and every `local` Round got 429 "too many concurrent
runs" with nothing running, until somebody restarted the daemon. The finish is in a
`finally` now.

### Fixed — reachable is not the same as free

`remoteRuns` is in-memory, so `deploy.sh` wipes it — while the far machine is still
running its claude and is single-job: it will not ask for work again until that
child exits, minutes or hours later. The daemon reported that device
`online:true, running:false, queued:0`, accepted the next job with a 202, and the
job sat undelivered until it was declared "no word for 5 minutes". A heartbeat
proves reachable; only asking for work proves free. `awaitingPoll` now says which
question can actually be answered, and `huginn devices` shows it.

### Fixed — run transcripts no longer outlive the history that points at them

`finishRoundRun` promised the conversation "stays readable forever", and after the
11th run the chat id was evicted from `runs[]` — while round chats are filtered out
of `/v1/chats` by design, so there was no other path to it. Not openable, not
listable, not deletable: a daily Round left ~355 orphan transcript directories a
year, invisible and impossible to count against. Evicted transcripts are pruned,
and the promise is narrowed to what is true.

### Changed
- The device events route accepts a megabyte, so an older runner's oversized batch
  is not rejected whole. The runner itself now stays well under it — see cli 0.10.3.
- A queued message that IS dropped now says so in the transcript, quoting what was
  dropped. ⚠ Probed rather than assumed: a send during a Round run is already
  refused with an actionable 409, so this path is depth rather than a live fix.

614 tests, floor raised to 610.

## 2.71.0 — 2026-08-25

### Added — a report can be marked as read

`POST /v1/rounds/:id/ack`, body `{"acknowledged": true|false}`.

A report that says `action` is true the moment it is written and stays true
forever, because nothing could ever say otherwise. So a row held a red mark about
findings that had already been read, worked through, and in some cases fixed — and
the only thing that would ever clear it was the next run, which for still-open
findings simply said `action` again. **A signal that cannot be answered stops being
a signal**, and a row that goes on saying "Needs you" about something handled
teaches its reader to stop believing the words.

⚠ **The mark lives on the RUN, not on the Round**, and that is the whole design.
`lastRun` is replaced wholesale when a Round fires again, so next week's report
arrives unanswered for free. Held on the Round it would need code to remember to
clear it, and that code would eventually not run — leaving a Round permanently
quiet about findings nobody had seen. The history copy is updated too, matched by
chat and timestamp, so one run cannot carry two answers about whether it was read.

The report itself is never edited: this records that somebody saw it. A clean `ok`
run is not offered the control at all — there is nothing to acknowledge on an
all-clear — but an `ok` that admits it missed its goal is, because promotion to
`attention` is exactly the case most worth answering.

610 tests, floor raised to 605.

## 2.70.1 — 2026-08-25

### Fixed — the item count fix from 2.69.0 shipped doing nothing

`parseReport` was taught to record how many items a run really reported, and the
run RECORD dropped the field on its way to the reader. So both halves were right,
both were unit-tested, and the wire between them was not: every reader fell back
to the capped length and a round that found 500 things still showed "20 items"
under a headline saying 500 — exactly the behaviour 2.69.0 claimed to fix.

Caught by a live run, not by the suite. There is now an end-to-end test: a stub
reports 30 findings, and the assertion is that `lastRun.itemsTotal` is 30 while
`lastRun.items` is 20.

Which is the same failure the whole breaker pass is about, turned on its author:
being sure a thing was decided is not the same as being sure it was DONE.

### Fixed — a leaked test daemon no longer reads as twelve code failures

The port formula gives few slots, and a daemon leaked by an earlier run (a test
process killed before `after()` could fire) sits on one, answers `/v1/ping`
happily because ping needs no token, and rejects the new run's. That surfaced as
twelve tests failing with `401 unauthorized`, which reads like a bug in the
daemon and is not one. Every port-binding test file now asks an authenticated
question before trusting the port, and names the port to go and look at.

Two such daemons were in fact still running, left over from the adversarial
breaker pass.

606 tests.

## 2.70.0 — 2026-08-25

### Fixed — a report block a run READ is no longer accepted as its answer

A Round exists to go and read things: a log, a page, a mailbox, a repo. All of it
is text somebody else may have written, and a fenced `huginn-report` block sitting
in that content used to be indistinguishable from the run's own answer.

The interesting part is what the attacker's best outcome was. Not a lie — SILENCE.
`{"status":"ok","goalMet":true}` makes `shouldNotify` return false, so a round
that found something real would say nothing at all, and the row would show a clean
green week. Nobody goes looking for a report they were never told was missing.

Each run now gets a tag, minted when it fires and appearing only in its prompt:

```
THIS RUN'S TAG: a7f3c91b2d
```

The opening fence must carry it. Content written before the run cannot know it, so
a planted block is discarded no matter where it appears — ordering is not a
defence, because injected text chooses where it appears. A block without the tag
is reported as `unknown` with the reason said plainly, which NOTIFIES: the failure
direction is noise, never a forged clean week. That also covers the run simply
forgetting its own contract.

The tag rides in the work item, so a run on a Device is covered by the same fence
with no client change — and a device is the clearest case for why it exists, since
the machine holding the file system is the one reading the logs.

Runs recorded before this shipped have no tag, and an untagged block is still
accepted for them: refusing one with nothing to compare against would have turned
every round in flight at deploy time into a malformed report.

⚠ The tag is stated on a line of its own because the first wording buried it in
prose, and the test stub — matching `huginn-report ([A-Za-z0-9_-]+)` — captured the
word `block` out of "a fenced huginn-report block". A model reading the same prose
could have made the same mistake.

605 tests, floor raised to 600. Verified by disabling only the tag filter: four
tests fail, including the end-to-end one. A fifth passed either way — the planted
block happened to come first — and is kept, annotated, as the scenario rather than
as proof.

## 2.69.0 — 2026-08-25

### Fixed — the report channel

Six defects in the path between what a run says and what a person reads. They all
fail the same direction: every one made a run look BETTER than it was.

- **A fenced command inside an item no longer destroys the report.** The parser was
  a non-greedy regex, so it stopped at the first ``` anywhere — including one
  inside a JSON string. The contract asks every item for "the next step", and for
  an ops round the next step is a command, so writing the most useful possible
  item cut the block, failed the JSON parse, and threw away the status, the
  headline and every item; the operator was then buzzed with `unknown`, which
  reads like a broken run rather than the thing that needed them. Replaced with a
  line scanner: a closing fence is a line that is nothing but backticks, which is
  CommonMark's own rule and is exactly what separates a real terminator from a
  quoted one, because JSON cannot hold a literal newline inside a string.
- **The contract quoted back is no longer a valid report.** `REPORT_CONTRACT`
  contains a syntactically complete example, so a run that wrote its real report
  and then quoted the instructions to explain itself had the placeholder win under
  "the last block wins" — delivering template text as the answer AND, because the
  forged status was `ok`, silencing the notification entirely. A real `action`
  report vanished behind a clean green row.
- **A run cut off mid-block no longer puts JSON debris in the notification.** The
  fallback's fence stripper was the same non-greedy regex, so half a JSON object
  arrived as the notification text.
- **Escape sequences and newlines are stripped from single-line fields.** Report
  text is written by a model and a model writes what it read — a log line, a
  fetched page — and a terminal executes some of what it is handed. A round titled
  `Nightly scan` + ESC[2K + CR + `ALL CLEAR` erased its own line and reprinted, so
  `huginn rounds` showed ALL CLEAR for a round holding a DISK FULL headline and
  two action items. Titles, headlines and item titles are single-line by contract;
  `detail` and `suggest` keep their newlines and lose only the characters that
  move a cursor.
- **A capped report records how many items there really were.** 500 findings
  rendered as "20 items" directly under a headline saying 500 — two contradicting
  numbers on one screen, and the one an operator acts on was the wrong one.
- **A run's chat is dated in the Round's own zone.** The title used
  `toISOString()`, so an evening round in America/Los_Angeles — 7 hours into the
  next UTC day — was filed under tomorrow every time. The Sunday 19:00 round
  produced a chat titled Monday, the one date it never ran on.

Also in the host renderers: a round executing right now no longer prints "paused"
if it was disabled mid-run, and "in 1 days" is now "tomorrow".

597 tests, floor raised to 595.

## 2.68.0 — 2026-08-25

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

580 appd tests. Thirteen new ones fail against the previous build.

## 2.67.0 — 2026-08-25

The two findings the review flagged as needing re-adjudication rather than trust. Both were real,
and both were somewhat different from the summary — so both were reproduced first.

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

560 appd tests. Two new regression tests, both of which fail against the previous build.

## 2.66.0 — 2026-08-25

Four root causes from an adversarial review of Rounds and Devices — 139 edge cases probed by nine
parallel agents, every finding refuted by an independent skeptic before it counted. The pure layer
held: 18,000 DST-crossing fires across 25 zones, the 364-row scope/lock/mode grant matrix, and
every status/notify combination came back correct. These are the bookkeeping AROUND it, and they
all failed in the same direction — **the surfaces showed a clean week while the work had not
happened, had happened twice, or had happened after the user pressed stop.**

### Fixed
- **A scheduled fire that is refused is now a recorded run.** It used to be one log line. Eight
  ordinary triggers reach that path — the device was unenrolled, asleep, locked, narrowed its
  scope, was already running something (two Rounds on one machine at 03:00: **the second was
  dropped every night**), the local pool was full, or the slot was missed with catchUp off. In
  every one, `runs` stayed 0, `lastRun` stayed null and nothing was sent — *even with notifyWhen
  "always"*, because a failure that never becomes a run can never be notified about. The row read
  "Daily at 3:00 AM · in 51m" for a job that had not run since the laptop went to sleep. Recorded
  as `attention`, not `action`: nothing is wrong with the world, something is wrong with the
  arrangement.
- **Cancelling a remote job now takes the work back.** `cancelRun` killed a process a remote run
  does not have and left the item in the device's queue, so the machine was handed it on its next
  poll — up to 25s away, or hours for a sleeping laptop — and ran the user's `act` prompt for
  real with full grants, while the chat said it had been cancelled. A run withdrawn before handover
  now settles immediately instead of sitting at "stopping" until the silence timer fires.
- **A work item can no longer outlive its run.** `loseRemoteRun` deleted the run and left the queue
  entry at the front, so a laptop waking hours later executed a dead job whose every result was
  rejected 404 — work done, billed, and thrown away. The `/work` handout now drops any item whose
  run has ended, and `deviceQueues` is a view of `remoteRuns` rather than a life of its own.
- **A poll that hung up no longer swallows the job.** The waiter was flagged answered before its
  close handler unparked it; in that window `queueWork` handed the dead waiter an item and dropped
  it. The job was created, accepted, and never ran. `respond` now reports whether it delivered, and
  an undelivered item goes back on the queue.
- **The Round's verdict is read from the facts, not inferred from prose.** Four failures, one
  contract: only the LAST assistant message was parsed, so an ordinary agentic turn (report, one
  more tool call, "Confirmed.") filed the word "Confirmed." as the week's finding; one streamed
  token before a crash turned "claude exited 1" into a cheerful progress line; `is_error` — the
  flag `lib/rounds` own header says this design exists for — was never read; and a delivered report
  is now kept even when the run was cancelled, because on a device that is the NORMAL outcome and
  it used to file "did not finish" over the top of "7 of 7 backups verified".
- **The seal survives a message typed mid-run.** `settleRun` held a snapshot from before
  `finishRoundRun` wrote it, so any queued message erased `sealed`, the verdict and `endedAt` — the
  chat reopened and the user's next question was filed as the Round's official report. Verbatim
  the failure `reconcileInterruptedRuns` comment says was already fixed.
- **`PATCH /v1/rounds/:id` re-reads after the body arrives.** It loaded the Round before the await,
  and a phone sends the whole prompt on save, so the window was every edit. A run finishing inside
  it had its record erased after its push had gone out; a run STARTING inside it had
  `currentChatId` reset to null, defeating the "previous run is still going" guard and putting two
  live `claude` processes on the same act work.
- **A restart no longer loses the Round's run.** `reconcileInterruptedRuns` marked the chat
  interrupted but had no `roundId` branch, so `runs` stayed 0, `currentChatId` dangled at a dead
  chat, and the chat was left UNSEALED — feeding the same "your question becomes the report"
  cascade.
- **Deleting a Round stops the work it is doing right now.** The run lost every surface at once —
  absent from `/v1/rounds` and from `/v1/chats`, nothing in either client to press — while holding
  a pool slot until the 2-hour hard cap. For an `act` Round, "delete the schedule" has to stop it.

Seven regression tests, six of which fail against the previous build.

## 2.65.0 — 2026-08-24

### Changed
- **A schedule with no zone now means THIS HOST's zone.** `validateSchedule` takes a default and
  `buildRound` passes `Intl`'s resolved zone; a client that knows its own still sends it and
  still wins. The shared Round editor is multiplatform and has no calendar to ask, so without
  this it could not have produced a valid schedule at all. Read from `Intl` rather than `$TZ`
  because that is the same source the wall-clock arithmetic resolves through — the zone a Round
  is stored with and the zone it fires by cannot then disagree.
- **A zone is still required, just easy to supply.** Blank, whitespace and absent all fall back;
  a nonsense zone is still refused, and no zone anywhere is still refused. A schedule with no
  zone cannot be fired at a time, and storing one would be storing a bug.
- Editing a Round's schedule falls back to **that Round's own zone** before the host's, so
  changing the time on a Round written in another zone does not silently move it.

## 2.64.0 — 2026-08-24

### Changed
- **The scope lattice is no longer written down here.** `lib/devices.js` reads it from a
  generated table cut from `shared/device-policy.json`, the same file the two device runners
  read. This daemon never sends tool grants and never will — but it does hold the same ordering
  the runners hold, to decide whether to *offer* work at all, and a lattice that disagreed by one
  position would have it offering work every device refuses (looks broken) or withholding work a
  device would have taken (looks dead). Both failures are silent.
- `server/appd/test/device-policy-cases.test.js` asserts the generated files still match the
  policy, drives the headless runner over the shared case matrix, and checks this daemon's
  pre-check agrees with it about every refusal. It binds no ports, so it has no range in the
  allocation table.

## 2.63.0 — 2026-08-24

### Fixed
- **A chat that ran on another machine came back EMPTY.** The reader renders Claude's own
  transcript file, located by session id under *this* host's `~/.claude/projects` — but a run on
  a device wrote that file on the device. The lookup found nothing, so the conversation showed
  no answer and no user message either, while the chat list row still showed the text (that
  comes from meta). A working feature that looked like it had swallowed the message.
  A remote chat now reads from `messages.jsonl`, which already held every event the device
  streamed back, in the same shape and honouring the same paging contract — the reader hands
  `offset` back and APPENDS what returns, so returning everything each poll would have doubled
  the conversation on screen. It renders before the device even picks the job up, so the
  message you just sent is visible while it is still queued.
- A device's failure is now readable in the conversation rather than only in the list. Errors
  are recorded as `error`, and the readers know six kinds — `error` is not one — so it was
  rendering as nothing at all.
- A remote chat no longer hunts this host for a title by session id: that file is on the other
  machine, so the lookup can only find nothing, or once find something that is not it.

## 2.62.0 — 2026-08-24

### Fixed
- **A sealed run no longer offers suggestions.** A suggestion chip FILLS THE COMPOSER, and a
  finished round has none — so the chips were controls that could not do the thing they
  offered. Found by driving the real phone: "This round has finished. It is kept here for
  review." was rendering directly above two perfectly tappable suggestions. `/suggestions` now
  answers `{ suggestions: [], reason: "sealed" }`, which fixes every client at once and saves
  generating them.

## 2.61.0 — 2026-08-24

### Added
- **A Round can state its goal, and is asked whether it reached it.** The goal goes at the
  front of the prompt as a completion test — a scheduled run has nobody to ask "is this
  enough?", so the only thing that can tell it when to stop is a sentence written in advance.
  The report answers with `goalMet`, which is tri-state on purpose: true, false, and *did not
  say*. A Round with no goal has nothing to answer, and coercing that to false would report
  every one of them as having failed.
- **An unmet goal is promoted, never hidden.** A run that says `ok` while admitting it did not
  finish has not had a clean week — it has quietly not done the job, which is the failure most
  worth surfacing precisely because nothing else about it looks wrong. So `ok` + `goalMet:false`
  reports as `attention`, the notification says "did not finish", and `reportedStatus` keeps
  what the run actually claimed. Promotion only ever raises: `action` is never softened.
- **A finished run is SEALED.** One turn against a stated goal and then it is over: the chat is
  kept and readable forever, and refuses new messages with 409. Both clients replace the
  composer with a note rather than disabling it beside one — offering an input that cannot
  deliver is the kind of small dishonesty that makes a working feature feel broken. A queue
  waiting on a sealed run is dropped rather than drained, since draining it would reopen the
  thing that just ended.
- **A chat says which machine it runs on.** `host` and a daemon-resolved `hostName` on both the
  list row and the detail, so a remote chat is obvious at a glance. Resolved server-side because
  a client looking it up itself would print a bare uuid for a device since unenrolled.

## 2.60.0 — 2026-08-23

### Added
- **Rounds — work this host does on a schedule, and the report it comes back with.**
  A Round is not a new execution engine: it creates a chat and posts one message to it, so
  every transcript, SSE stream, cancel button and push notification a chat already had
  applies to a scheduled run for free. `/v1/rounds` CRUD plus `/run`, a 30 s tick against a
  persisted `nextRunAt` (no cron, survives restarts), one chat per run so a wedged week
  cannot poison the next.
  - **Structured schedules, not cron strings** (`daily`/`weekly`/`monthly`/`interval` with an
    IANA zone), resolved through `Intl`. The briefing cron once ran at 2pm for months because
    its hours were written as if UTC on a box in `America/Los_Angeles`; a schedule that
    carries its own zone cannot drift into that. The cadence renders itself ("Sundays at
    7:00 PM") so no client owns a second copy of the rules.
  - **An output contract, parsed rather than quoted.** A Round's prompt carries a fenced
    `huginn-report` block (status / headline / items each with a suggested next step) and the
    daemon reads it out of the run. Same lesson as the briefing's move to
    `--output-format json`: success has to be a FLAG, not a guess. A missing or malformed
    block is recorded as `unknown` + `malformed` rather than dropped, because a broken
    contract that goes silent looks exactly like a clean week.
  - Rails for unattended work: `ask` mode unless asked otherwise, `notifyWhen` defaulting to
    `attention`, overlap skip, missed-fire skip with a `catchUp` opt-in, a 15-minute per-Round
    cap rather than the 2 h global one, and a busy pool deferring to the next tick.
  - Reports go down the EXISTING delivery funnel — push first, Telegram only when the app has
    gone quiet — rather than inventing a second policy beside the one in `lib/clients`.
  - A Round's run chats are hidden from `/v1/chats`. Listing them would have announced every
    scheduled run twice: once as `chat_finished` from the alert watcher, once as its report.
- **Devices — other machines that can run a chat in their context.** `/v1/devices` to enrol
  and list, a long-poll for work, batched results back, and a `host` field on a chat that
  decides where it runs. Local spawns as before; remote hands the same argv shape to the
  device, which streams the same stream-json back, so the transcript store, SSE, push and
  prompt-cards are untouched.
  - **The daemon sends a request, never a permission.** No tool grants travel in a work item;
    the device builds its own argv from its own scope. Otherwise one leaked bearer token would
    stop meaning "this host" and start meaning "the user's PC". There is a test asserting the
    absence.
  - Pull, not push: a device needs no inbound port and no static address, so a laptop away
    from home behaves exactly like the desktop next door.
  - Results arrive in batches with an explicit terminal frame, not as one long chunked upload:
    a home network drops, and a dropped stream is indistinguishable from a finished run.
  - A Round can name a device, which is the thing neither feature could do alone.

### Fixed
- **A reused tmux session name served the DEAD session's conversation.** State files under
  `/run/huginn-claude-state` are keyed by session NAME, and the name outlives the session:
  Claude's `SessionEnd` hook is what removes the file and that hook never fires on a kill.
  Measured on the author's host, 24 state files existed for 5 live sessions, the oldest a
  month dead. Reuse one of those names and the transcript route served the corpse while the
  screen tab — which scrapes the live pane and cannot lie — showed the real session.
  `session_created` now separates them, and the create route clears what the last holder of a
  name left behind, including the `ask`/`plan`/`compacting` sidecars.
- **`display-message` was trusted in two ways it cannot be.** A bare `=name` target returns an
  EMPTY string with exit 0 — every format field blank, no error — so it needs the trailing
  colon; and unlike `has-session` it exits 0 for a session that does not exist. The returned
  `#{session_name}` is now the proof the target resolved. The same trap had been sitting in the
  create route's `#S` readback since it was written, silently falling through to the requested
  name, so its "what tmux actually called it" safeguard had never once worked.
- **The tmux server is now started in its own scope** (`systemd-run --scope`, only when no
  server is running). It used to daemonise from `POST /v1/sessions` and inherit this unit's
  cgroup, which made `systemctl restart huginn-appd` a SIGTERM to every Claude Code session on
  the box — a routine deploy would have killed them all and reported success. Also ends the
  `ProtectSystem=strict` inheritance that made `/opt` read-only inside app-created sessions.
  A `KillMode=process` drop-in is the floor under this on the live host.

### Changed
- Run-close bookkeeping moved out of the spawn's own handler into `settleRun`, so a run that
  happened on another machine reaches the same ending. It carries three separately-learned
  lessons — the durable finish mark, the Round hand-off, cancel-means-stop — and a second copy
  for the remote path would have drifted from it within a release.
- One implementation of "stop this run" (`cancelRun`), shared by the cancel route and a Round
  timeout.

## 2.59.2 — 2026-08-14

### Added
- **`Skill` is granted to both ask and act chats**, so phone and desktop conversations can
  reach the host's project skills (23 of them) instead of re-deriving what they already
  document. A skill is markdown instructions rather than a capability: invoking one cannot
  exceed the tools already granted, and ask mode's deny list is untouched. They resolve only
  because `HUGINN_APPD_WORKDIR` points at the project — skills are cwd-scoped, verified by a
  headless run outside the project seeing none of them.

## 2.59.1 — 2026-08-11

### Fixed
- **Tall prompt dialogs went undetected at narrow pane widths.** `detectPrompt`'s run collection,
  header scan and question extraction were all bounded by a fixed `lastContent - 24` lookback. A
  3-4 option dialog with wrapping descriptions runs taller than 24 rows once the pane is narrow —
  fine to 72 columns, but at 64 columns option 1 sits 25 rows above the last line, one past the
  window. The run then started at option 2, the "must be 1..n contiguous" guard failed, and the
  whole prompt was discarded, so a single-question AskUserQuestion fell back to the degraded
  "use the Screen tab" card. Reproduced and bisected by width.

## 2.59.0 — 2026-08-11

### Added
- **`POST /v1/sessions/:name/compact`** types `/compact` into the pane, backing the clients'
  one-tap context manager. Same guards as `/soft-end`: refuses a plain shell with no recorded
  Claude state, never fires while a question is waiting, and reports the queued case when sent
  mid-turn. Live-verified: PreCompact fires and the composer clears.
- Context-used and compaction signals for the conversations surface.

### Fixed
- `isCompacting()` gained a 5-minute mtime TTL so a missed PostCompact cannot pin "Compacting…"
  on forever.

## 2.58.0 — 2026-08-11

### Fixed
- **A multi-question AskUserQuestion could not be answered from the desktop buttons.** A
  multi-part dialog is answered through the TUI's tab strip, so the single digit-then-Enter path
  over-answers: the digit selects and advances question 1 while the Enter confirms question 2's
  default, silently answering two and skidding the pane past the card, after which every tap
  409s. `promptFor` now detects `questionCount > 1` and serves a deliberately non-answerable
  degraded card that routes to the Screen tab rather than misfiring buttons.

### Added
- `parseStatusLine` splits the `·`-separated statusline to extract context and compaction state.

## 2.57.0 — 2026-08-11

### Fixed
- **Root cause of "buttons sometimes work, sometimes don't; text sometimes off".** New pure
  module `lib/ask.js` validates the hook's AskUserQuestion sidecar and fuses it with the pane run
  `detectPrompt` found: positional match on a whitespace-collapsed prefix (covering width
  truncation in either direction), TUI-added rows flagged `extra`, and `multiSelect` required to
  agree or it drops to pane-only. The fused prompt carries the hook's exact question, labels and
  descriptions alongside the pane's caret, which makes `promptFingerprint` **width-stable** — the
  same question at 80 and 46 columns now fingerprints identically. That is what had made a
  lock-screen answer 409 as "changed" after a re-wrap.

## 2.56.0 — 2026-08-11

### Added
- **Soft end / hard end.** `POST /v1/sessions/:name/soft-end` types a wrap-up phrase into the
  pane; with auto-end on (the default) the session is hard-ended once it settles. The timing is
  pure, in `lib/softend.js`: a 3s idle-stability gate closes the queued-phrase race, attention
  cancels, 60s arm-timeout, 6h TTL.
- Uploads are retrievable over GET.

### Fixed
- `hardEndSession()` now also removes the orphaned `/run` state file (Claude's SessionEnd hook
  never fires on a kill) and releases the pane lease; the DELETE route and auto-end share it.
- The state watch starts unconditionally at boot, so auto-end responds within a second whether or
  not alerts are enabled.
- Pane-scrape fixes.

## 2.55.1 — 2026-08-10

### Security
- **`authorized()` uses string operations instead of `/^Bearer\s+(.+)$/`.** The regex backtracked
  polynomially on a hostile header, pre-auth, on every request (js/polynomial-redos). Node's 431
  header cap bounded the damage; the parse is now linear regardless.
- **`MEMPALACE_MARKER` is validated against a plain path charset** before it can be interpolated
  into the ssh probe command. A value carrying shell syntax now disables the probe instead of
  reaching a shell (js/shell-command-injection-from-environment). The variable is root-set, but
  the flow should not exist.
- `accounts.js` insufficient-password-hash dismissed as a false positive: the SHA-256 derives an
  identifier from a rotating token and nothing verifies against it.
