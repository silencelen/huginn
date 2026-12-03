# Session names

**Status:** Implemented in the appd release after 3.27.0, and in `cc`.

**Summary:** A session has one name. The tmux session name is what the apps, tmux, the status
line, Claude Code's ListAgents and its SendMessage all use, and the name `start_session` starts a
session under is its messaging address. A title somebody gives a session with `/rename` is its
description, not its address.

## Why

Claude Code's peer layer registers every interactive session in `~/.claude/sessions/<pid>.json`
under a name, and SendMessage finds a peer by that name. Without `--name` it names the session
itself: first `<cwd basename>-<2 hex>` (`nameSource: "derived"`), later the session's AI title
(`"auto"`). So a message sent to `api-refactor`, the name every huginn screen shows, bounced. A
name given with `--name` or `/rename` is `nameSource: "user"` and is never replaced by Claude Code.

## Where `--name` is passed

Every launch into a huginn session: the create route (and so `start_session`), the reboot and
lost-server restore, the restart's relaunch, the archive revive, the archive card's command, and
`cc`. A project member keeps `--name <slug>/<role>` on all of them, because its persona and the
lead's manifest address it that way; an adopted member keeps the name recorded at adopt.

- The relaunch replays the old command line, so it strips every spelling of the flag that Claude
  Code's parser takes (`--name X`, `--name=X`, `-n X`, `-nX`, `-cn X`) and passes exactly one.
- The value is a literal checked against one rule (`lib/session-names.js` `LAUNCH_NAME_RE`: one
  plain word, or `<slug>/<role>`, never a leading dash), so no name can carry shell or a flag. A
  name that fails the rule launches without `--name`. Names come from tmux itself (the create
  route's names have no `.` or `:`, the two characters tmux rewrites; the revive predicts the
  rewrite), so a rename between launches is picked up by the next launch.
- Only on a Claude Code known to take the flag: 2.1.258, the release the peer layer was measured
  on. appd reads the version it already tracks (`lib/runtime.js` `takesName`); unknown means no
  flag. `cc` reads the version off the install path (the npm `package.json` or the native
  `versions/<v>`), never by running `claude`. An old Claude Code must still start: the pane never
  lands on a bare shell because of a flag.

## Renames, and the drift window

`POST /v1/sessions/<name>/rename` renames the tmux session and then queues `/rename <new name>`
through the send queue's automated lane: it waits for a turn boundary, a closed dialog and an empty
box, exactly like appd's own lines. Not for a project member, and not for a pane without Claude
Code. Until it is delivered the session still answers to its old name; the session row's
`peerName` shows that name, and the status line shows `→ <name>` once it reads it.

A person's own `/rename` in the pane is not fought. The session answers to the new title until the
next relaunch, which passes `--name` with the tmux name again. Meanwhile `peerName` carries the
title, and the session's description shows it.

## Titles are descriptions

The description under a session's name is the last `/rename` title (`custom-title.json` beside the
transcript, which a `--name` resume leaves alone; else the transcript's last `custom-title`) when it
is not one of the session's own names, else Claude Code's `ai-title`. A `--name` launch and the
queued `/rename` both record the huginn name as a custom title, which is why the session's own
names are never a description.

## appd is not a message bus

SendMessage is Claude Code's: process to process over `/tmp/cc-socks`, identity checked by the
kernel. appd routes nothing. It gives sessions their names and shows them; `peerName` is read from
the registry by the session's Claude session id only, never by the registry row's `tmux` field,
which is inherited `$TMUX` and wrong for nested and `-p` runs.
