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
lead's manifest address it that way, also when the create route or a revive brings back a session
under a member's name; an adopted member keeps the name Claude Code had registered for it at adopt.
An adopted member for which no name was registered holds `<slug>/<role>` only as a label, and that
label may still be the live address of the member it replaced, which keeps running: it is launched
with its tmux name instead, which no other session holds.

- The relaunch replays the old command line, so it strips every spelling of the flag that Claude
  Code's parser takes (`--name X`, `--name=X`, `-n X`, `-nX`, `-cn X`) and passes exactly one.
- Every name a session can have is passed: a tmux name made by hand (spaces, non-ASCII, `+`, `@`,
  quotes, a leading dash), the revive's suffixed names, an adopted member's registered name. The
  value is one shell word, single-quoted when it needs it (`lib/session-names.js` `nameFlag`), and
  a name that starts with a dash goes as `--name=<name>`, so no name can carry shell or a flag.
  Only a name with a control character, nothing but blanks, or over 200 characters launches
  without `--name`. Names come from tmux itself (the create route's names have no `.` or `:`, the
  two characters tmux rewrites; the revive predicts the rewrite), so a rename between launches is
  picked up by the next launch.
- Only on a Claude Code known to take the flag: 2.1.258, the release the peer layer was measured
  on. appd reads the version it already tracks (`lib/runtime.js` `takesName`); unknown means no
  flag. appd and `cc` read the version off the install path the same way: the npm `package.json`,
  or the native installer's `versions/<v>` (the binary itself, or a directory holding it); `cc`
  never runs `claude` for it. An old Claude Code must still start: the pane never
  lands on a bare shell because of a flag.

## Renames, and the drift window

`POST /v1/sessions/<name>/rename` renames the tmux session and then queues `/rename <new name>`
through the send queue's automated lane: it waits for a turn boundary, a closed dialog and an empty
box, exactly like appd's own lines. Not for a project member, and not for a pane without Claude
Code. Until it is delivered the session still answers to its old name; the session row's
`peerName` shows that name, and the status line shows `→ <name>` once it reads it.

The queued `/rename` is a local command, not a message: the person typing in the turn it waits
behind does not drop it, and a `/rename` (or `/context`) does not make an idle session read as
mid-turn (the meta note it leaves for the next turn is stepped over like the command itself). The
wanted address is also kept on the session's registry entry, so it survives a daemon restart: while
Claude Code's live name (its registry row, by session id) is still another one, the registry
reconcile queues `/rename <name>` again, only between turns with nothing in the box and not in shell
mode, at most every few minutes, and only the latest wanted name. The record goes when the live name
matches.

A person's own `/rename` in the pane is not fought. The session answers to the new title until the
next relaunch, which passes `--name` with the tmux name again. Meanwhile `peerName` carries the
title, and the session's description shows it. A `/rename` typed by hand before huginn's own landed
also stands: the reconcile yields to a user-set name that is not one huginn gave the session.

## Titles are descriptions

The description under a session's name is the last `/rename` title (`custom-title.json` beside the
transcript, written by `/rename` only: a fresh `--name` launch writes no transcript and no
`custom-title.json`, and a `--name` resume leaves the file alone; else the transcript's last
`custom-title`) when it is not one of the session's own names, else Claude Code's `ai-title`. The
session's own names are its tmux name, a project member's `<slug>/<role>`, and every name huginn
gave its Claude Code before (its former tmux names, which its launches passed as `--name`, and each
queued `/rename`; the last eight, kept on the registry entry): `custom-title.json` keeps the name huginn's own `/rename` wrote long after the
session moved on, and a `--name` launch records the huginn name as a custom title.

## appd is not a message bus

SendMessage is Claude Code's: process to process over `/tmp/cc-socks`, identity checked by the
kernel. appd routes nothing. It gives sessions their names and shows them; `peerName` is read from
the registry by the session's Claude session id only, never by the registry row's `tmux` field,
which is inherited `$TMUX` and wrong for nested and `-p` runs.
