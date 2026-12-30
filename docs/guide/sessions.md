# Sessions

A session is Claude Code running in a tmux session on the server. It keeps running when you close
the laptop, lose Wi-Fi or switch devices, and you can attach to it again from any computer with
the `huginn` command, or watch and answer it from the desktop app and the Android app.

Every session has a name. You can run as many as you like side by side; each one is independent.

<img src="../../assets/screenshots/desktop-waiting.png" alt="The desktop app with a session open whose Claude Code is asking permission to run a command; a bar says Claude is asking a question" width="760">

## Open a session

```bash
huginn main                 # the session called main, created on first use
huginn api-refactor         # a separate session called api-refactor
huginn attach update        # a session whose name is also a huginn verb
```

| Command | What it does |
|---|---|
| `huginn main` | Attach to the `main` session, creating it if it does not exist. |
| `huginn <name>` | Attach to the session `<name>`, creating it if it does not exist. |
| `huginn attach <name>` | The same, but `<name>` is always read as a session name, never as a verb. Use it for a session called `update`, `list`, `solo`, `console` or any other verb. |
| `huginn` | In a terminal, opens [the console](console.md). Set `HUGINN_CONSOLE=0`, or pipe the command, to attach to `main` instead. |

A new session starts Claude Code for you. When you exit Claude Code, the session stays open with
a login shell in it, where you can run `claude` again or `claude --resume` to pick up an earlier
conversation. Attaching to a session that already exists drops you into it exactly as it is.

<img src="../../assets/screenshots/demo.gif" alt="A terminal: huginn ls lists three sessions; huginn opens the console; the sessions screen opens the one waiting on a permission prompt; Alt-d detaches back to the console while the session keeps running" width="760">

Attaching needs SSH access to the server (the `Host huginn` entry the client installer writes).
On a computer set up from the desktop app, run `huginn setup ssh` once first; see
[Install the clients](../install/clients.md).

### From the desktop app

Right-click a session row, or a project member, and choose **Open in terminal** (on Windows,
**Open in PowerShell** when PowerShell is the terminal that opens): a terminal window attaches to
that session through the `huginn` command, so it needs the command installed on that computer.
The same verb is in the palette (`Ctrl+K`) as **Open <session> in terminal** for the session that
is open, and on the session's name in the header. **Settings > Appearance & behaviour > Terminal**
chooses the terminal: **Auto** takes Windows Terminal, then PowerShell 7, then Windows PowerShell;
on Linux `$TERMINAL`, then `xdg-terminal-exec`, then the first terminal found. When a terminal
cannot be opened, the command to type is copied to the clipboard and the status line says why.

### Where a new session starts

- A session created from a terminal starts in `$HUGINN_WORKDIR` as the server's SSH login sees
  it, or in the home directory of the SSH user when that is unset or the directory is missing.
- A session created from the desktop app, the Android app or the console starts in the daemon's
  working directory, `HUGINN_APPD_WORKDIR` (default: the daemon user's home); see
  [Server configuration](../reference/server-config.md).

## Session names

Names are lowercase letters, digits, `_` and `-`:

- up to 50 characters;
- must start with a letter, a digit or `_` (not `-`);
- no dots, spaces or `*` (tmux would turn a `.` into `_`, so the session you got would not have
  the name you asked for);
- case-insensitive: `Test` and `test` are the same session.

The same rule applies everywhere: the CLI, the server, the desktop app and the Android app. A name
that breaks it is refused before anything is sent to the server, with the reason.

## List sessions

```bash
huginn list                 # or: huginn ls
```

```text
  ! build-box  needs you  12m  (attached) Fix the login page
  * docs       working     2m  Rewrite the install guide
  o garden     waiting     3h  Water the tomatoes

  3 sessions, 1 needs you: huginn show build-box
```

Those that need you stand first, the longest wait on top, then those that work, then those that
wait for you to go on, then plain shells. After the name come the state, how long it has been so,
`(attached)` when a device is attached, and the title. Into a pipe or a file, `huginn ls` prints
exactly what `tmux ls` prints. For scripts that want the state there are `huginn ls --plain` (one
line each, with tabs) and `huginn ls --json`; both are in the
[CLI reference](../reference/cli.md#session-verbs-for-scripts).

`huginn status` adds the server's health: uptime, Claude Code sign-in, sessions and disk.

Tab completion in bash and PowerShell completes verbs, sub-verbs and the names of live sessions.

The console's sessions screen shows the same list with each session's state and title, and the
last lines of the one that needs you:

<img src="../../assets/screenshots/console-sessions.png" alt="The console sessions screen: three sessions marked needs you, working and waiting, with the waiting prompt's last two lines below" width="760">

## Without opening it

```bash
huginn show build-box          # the last lines of its conversation, and what it asks
huginn answer build-box 2      # shows the question and asks you before it sends the answer
huginn send build-box "use the staging server"
huginn wait build-box          # until it is done or needs you
```

`show` prints the last 40 lines (`-n 200` for more) as plain text: what you said, what Claude said,
and one line for each tool. A question stands whole below them, with a number for each choice.
What others wrote stands behind a `|`, and anything invisible in it is written out, such as
`\u{200b}`. A session without Claude Code shows its terminal.

`answer` takes the number. In a terminal it shows the question once more and asks
`Send 2 (No: it stops and waits for you)? [y/N]`. If the question is over by then, or is another
one, nothing is sent. When a question has several parts, give one number for each; where several
choices are allowed, `1,3`. A choice in your own words asks you for them. To allow something, or to
send a choice, you type the two-digit number that stands below the question; a refusal takes `y`. So
a key you pressed before the question was on your screen never allows anything. Some dialogs can only
be answered in the session itself; `show` says so.

`send` types one message into the session, as the apps do, and says what became of it: `sent`,
`queued` with the reason (a question waits there, somebody has begun to write), or `not sent` with
the server's reason. When it was typed but nothing shows that Claude Code took it, it says that
instead of `sent`. The same text twice in a row is sent once.
Nothing is typed into a session where no Claude Code runs. `huginn send build-box - < notes.txt`
sends a file. The text is read to its end first and sent whole or not at all: Ctrl-C while you type,
or a connection that breaks on the way, sends nothing.

`wait` ends when the session is done or needs you, and prints which. It gives up after 30 minutes
(`--timeout 2h`). For example, `huginn wait build-box && notify-send "build-box is done"`. The exit
codes are in the [CLI reference](../reference/cli.md#session-verbs-for-scripts).

## Inside a session

| Key | Action |
|---|---|
| `Alt-d` | Detach: leave the session running and return to your shell (or to the console, if you came from there). `Ctrl-b d` does the same. |
| `Alt-o` | Detach every other device attached to this session, so this one gets the full screen. |
| `Ctrl-b [` | Scroll mode: `PageUp`, `PageDown` and the arrow keys move through the scrollback (50,000 lines); `q` leaves it. |
| `Ctrl-b c` | A new window inside the session. `Ctrl-b n` and `Ctrl-b p` move between windows; `Ctrl-b ,` renames one. |
| `Ctrl-b w` | Pick a window or another session from a list. |

The status bar at the bottom shows the session name and the three keys you need most.

Mouse scrolling is off by default. To turn it on, uncomment `set -g mouse on` in `~/.tmux.conf` of
the server's session user (selecting text with the mouse then needs `Shift`). Running the server
installer again replaces that file and keeps your previous copy beside it: as
`~/.tmux.conf.pre-huginn` the first time, then as `~/.tmux.conf.pre-huginn.1`, `.2` and so on. No
earlier copy is overwritten.

On Termux, `Ctrl-b d` takes three taps. This adds a one-tap `DTACH` key to Termux's extra-keys row
(it backs up your current `~/.termux/termux.properties` first):

```bash
curl -fsSL https://raw.githubusercontent.com/silencelen/huginn/main/client/termux-detach-button.sh | bash
```

## Several devices on one session

When two devices attach the same session, both show it live: what you type on one appears on the
other. tmux sizes the session to the **smallest** attached screen, so both see all of it. On a
large monitor that can mean a small window with empty space around it.

To give one device the full screen:

- `huginn solo` (or `huginn solo <name>`) attaches and detaches every other device in the same
  step;
- `Alt-o` does the same when you are already attached.

The other devices are only detached; the session keeps running, and they can attach again at any
time. Sessions with different names are never mirrored, so use separate names for separate work.

## Staying connected

The session runs on the server, so a dropped link only ends the SSH connection on your side. The
work carries on, and the client reconnects you:

- Any SSH exit other than a clean detach counts as a dropped link. Keepalives make a connection
  that died during sleep fail within about 45 seconds instead of hanging.
- It retries after 2 seconds, doubling the wait up to 15 seconds, with a little random jitter so
  several tabs do not all reconnect at the same instant.
- When it reconnects, it mirrors if another device is still attached, and otherwise takes the
  session full screen (which also clears the stale connection the dropped link left behind).
- It does not recreate a session that was ended from another device while you were away; it says
  the session no longer exists.
- If the connection fails three times in a row within 5 seconds each, the client stops and leaves
  the error on screen.
- A first connection that never came about is not called a dropped link: the client tries three
  times, and stops at once when SSH is not set up on this computer (`huginn setup ssh` does that).

Press `Ctrl-C` during the wait to stop reconnecting. Set `HUGINN_NO_RECONNECT=1` to turn the
behaviour off.

Restarting or updating the daemon (`huginn-appd`) does not touch running sessions: tmux runs as its
own service on the server. After the server itself reboots, the daemon recreates the sessions that
were running and resumes each conversation with `claude --resume`. A project's sessions come back
with their project name and instructions, as they were first started.

## Terminal tab titles

While you are attached, the terminal tab is named after the session, and the title it had before
is put back when you detach. (bash asks the terminal to save and restore its own title, which
xterm, Windows Terminal, iTerm2, GNOME Terminal and other VTE terminals, kitty, alacritty and foot
support; a terminal without that keeps the session name. PowerShell saves and restores the window
title itself.)

While Claude Code runs, a state mark leads the title:

| Mark | 7-bit | State |
|---|---|---|
| `●` | `*` | working |
| `▲` | `!` | needs you: a question or a permission prompt is waiting for an answer |
| `○` | `o` | waiting: the turn is finished and Claude Code is ready for your next prompt |

The marks come from Claude Code hooks that the server installer sets up for the session user;
the 7-bit marks are used when the server's locale is not UTF-8. Set `HUGINN_NO_TITLE=1` to leave
your tab titles alone. If a tab does not rename, check that your terminal allows applications to
set the title and that the tab title is not pinned.

## Context window and fast mode

The desktop and Android apps show, on every session, what Claude Code's own status line reports:
how full the context window is (tokens used of the window, as a percentage), the model, the effort
level, whether fast mode is on, the account's five-hour and weekly usage, and what the session has
cost so far. The figures come from the status line the server installer sets up
(`huginn-statusline`; a status line you had before keeps printing after it), so they are as current
as the bottom of the pane. Before the first response of a session there is no context figure yet.

A session's context card can also show the breakdown by category, system prompt, tools, skills,
messages, free space and the auto-compact buffer, as Claude Code's `/context` prints it. The apps
ask the session to run `/context` for that (it goes through the same queue as a message, so it
waits for a question on screen to be answered and never lands after text you left unsent), and the
table is read from the conversation, never shown in it.

Fast mode can be switched per session from the apps (`/fast on` or `/fast off`, typed for you), and
a default for every new session and chat is kept in Claude Code's settings. The installer sets
`fastModePerSessionOptIn`, so switching one session never changes another. When your account
cannot use fast mode, the apps show Claude Code's own sentence saying so.

## Rename a session

```bash
huginn rename main payments          # or: huginn mv main payments
```

A common use is to give `main` a real name once the work has one, which frees `main` for the next
thing.

## End a session

There are three ways to end a session, from gentlest to hardest.

### Wrap up: `huginn end`

```bash
huginn end payments
```

Types a wrap-up message into the session ("Finish outstanding items, commit your work, and prepare
to end the session.") so Claude Code can finish and commit. With auto-end on, which is the
default, the session then ends by itself once Claude Code settles.

- If a question is waiting in the session, `huginn end` refuses: answer it first.
- If the session's message box holds text nobody has sent, the wrap-up message waits until the box
  is empty, so it is never sent along with that text. If the box is still not empty after 10
  minutes, nothing is sent, the session is not ended, and the session's send status says why.
- If Claude Code asks a question while it wraps up, or stops because the server's account changed,
  auto-end is cancelled and the session stays open for you.
- If Claude Code exits before it settles, or the session is ended another way, auto-end stands
  down. A new session you start under the same name is never ended by it.
- `--force` sends the message even when the server has no record of Claude Code running in the
  session. Where only a shell is left in the session, it is still refused: the shell would run it.

`huginn end` needs the daemon: there is no fallback. The wrap-up message and auto-end are server
settings (`HUGINN_APPD_SOFT_END_PHRASE`, `HUGINN_APPD_SOFT_END_AUTO`); see
[Server configuration](../reference/server-config.md).

### Archive: `huginn archive`

```bash
huginn archive payments              # wrap up, then archive
huginn archive payments --now        # archive without the wrap-up
huginn archive                       # what has been archived
huginn revive payments               # bring it back (by name or archive id)
```

Archiving ends a session for good but keeps the way back: its title, its working directory, the
last thing said, a copy of the transcript, and the exact `claude --resume` command. Like
`huginn end`, it sends the wrap-up message first and refuses while a question is waiting.

`huginn revive` recreates the session in its directory and resumes the conversation, restoring the
transcript from the archive if Claude Code has since removed its own copy. If nothing resumable is
left, you get a fresh Claude Code in the right directory, and the command says so. Attach with
`huginn <name>` afterwards. A conversation you bring back yourself, with its resume command or
Claude Code's `/resume`, is listed as a session again and its archive entry shows where it runs.

### Hard end: `huginn kill`

```bash
huginn kill payments
```

Stops the session now, with no wrap-up. Unsaved work in it is lost. The daemon also clears what it
knew about the session, so a killed session is not brought back after a server reboot. If the
daemon cannot be reached at all, the client ends the tmux session directly.

## Questions from the apps

When Claude Code stops to ask — a permission for a command or a file change, a question with
options, a plan to approve — the session reads **needs you**, and the desktop app and the Android
app show the question on the session's Conversation tab:

- **A compact card** when the server has the request itself (Claude Code hands it over as the
  dialog opens). It shows what the terminal shows, whatever its width: every question of a
  multi-part ask one at a time ("1 of 2"), the options with their explanations and previews,
  an **Other…** line for your own words, a multi-select as a checklist; for a permission, the
  command or file and **Yes** / **Always allow** / **No**, where **No** takes a note for Claude;
  for a plan, the plan text and **Yes** / **No, tell Claude what to change** with your feedback.
  The answer goes to Claude Code the way its own dialog would deliver it, so the dialog closes by
  itself; the Screen tab is never typed into unless the server can see that the dialog on screen
  is this very request.
- **A one-line bar** ("Claude is asking a question · Answer on Screen") when there is no request
  behind the dialog: a server from before this version, a dialog Claude Code draws without a
  hook (the folder-trust dialog), or a question the server could not bind. The bar and the dot on
  the Screen tab take you to the live pane, where every dialog can be answered by hand.

Nothing is ever drawn over the Screen tab: there the pane is the dialog. An answer that no longer
applies — the question was answered in a terminal, or replaced by another — is refused with a
sentence, never typed somewhere else. "Always allow" grants only what Claude Code itself offered
for that prompt, never a rule the app made up. A notification's buttons answer the same way; see
[The apps](apps.md) and [Notifications](notifications.md).

## See also

- [The console](console.md): the same session actions from a full-screen menu.
- [The apps](apps.md): watch and answer sessions from the desktop app and the Android app.
- [CLI reference](../reference/cli.md) and [Environment variables](../reference/environment.md).
