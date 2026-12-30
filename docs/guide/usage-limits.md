# Usage limits

A Claude plan has usage windows, and work stops when one is full. Huginn reads those windows
for you and acts before and after a limit, so long-running and unattended work loses as little
as possible:

- it **warns** a session that is about to run out, inside the session itself;
- it **moves a session down a model**, for that session only, when its model's weekly window
  is nearly full;
- it **holds new subagents** while the account is short of room, and lets them start when room
  comes back;
- it **resumes stalled work** after the limit resets;
- with more than one saved Claude login, it can **switch logins** for new work.

Huginn calls this *headroom*. All of it runs in the daemon on the server, and its settings are
in the desktop app and the Android app under **Settings → Usage & headroom**.

## The windows

Huginn reads the plan's usage once a minute while anything is running, and every half hour for
saved logins that are not active. It watches three windows:

| Window | What it limits |
|---|---|
| Session | the 5-hour window, shared by every model |
| Week, all models | the weekly window across all models |
| Week, Fable | the weekly window for the Fable model |

A window counts as *reset* only when its reset time has passed **and** a fresh reading shows it
low again (below **A limit counts as free again below**, default 50 %). A reset time on the
calendar alone is not enough.

## Warn, then step down

These two act on sessions running on Fable, using the Fable weekly window.

**Heads-up** (default 85 %). Huginn types a note into the session asking it to write a short
handoff (what is done, what is next, which files matter) and then continue. Each session gets
one heads-up per week. A session that is showing a question or a permission prompt is skipped.

**Step down** (default 92 %). Huginn moves the session to the next model on the ladder
(default `fable → opus → sonnet`), using the `/model` picker's **use this session only**
choice. Your default model in Claude Code's settings is not changed, and other sessions and new
sessions are not affected. A notification tells you which session moved, with **Undo**. Undo
sent while the session is mid-turn takes effect at the next turn boundary.

Huginn holds back from a move when:

- you set that session's model yourself (with `/model`) in the last 10 minutes;
- Claude Code itself already switched the session to another model (Huginn never reverses
  that; after the weekly window resets it offers, once, to move the session back);
- it moved a session in the last 30 minutes (one move at a time, so sessions do not all change
  model at once);
- an account switch is going out at the same time;
- the session is stalled on a usage limit (it is resumed after the reset instead; see
  [Resume after a limit resets](#resume-after-a-limit-resets)).

**Moving back up.** After the Fable week resets and reads below **Change back below** (default
50 %), Huginn moves each session it moved back to its own model, one at a time, while the
session is idle. It moves back only the sessions it moved.

A chat or round that names no model and starts while the Fable week is at or past the step-down
level runs on the next model down, and the chat says which model it ran on.

> Typing `/model <name>` in a session yourself saves that model as Claude Code's default on the
> server. That is Claude Code's behavior, not Huginn's. Huginn only ever uses the
> session-only choice.

### Model prompts nobody answers

When Fable reaches the point where further use would bill usage credits, Claude Code shows a
choice in the session, and an unanswered choice loses the turn. Huginn shows the question in
the apps like any other prompt. If nobody answers within 2 minutes and the session's
auto-resume is on, Huginn picks the recommended option, which is a session-only model change.

## Let new helpers wait

Huginn installs a small hook into Claude Code on the server that runs whenever a helper (a
subagent or a workflow) is about to start. While the account is short of room, the hook makes the new agent
wait; when room comes back, the agent starts. Agents already running are not touched.

| Hold | Starts at | Holds |
|---|---|---|
| Session hold | the 5-hour window at **Let new helpers wait at** (default 70 %), or the all-models week at the step-down level | new agents in every session |
| Fable hold | the Fable week at **Let new helpers on Fable wait at** (default 88 %) | new agents in sessions running on Fable |

A hold clears when its window drops below **A limit counts as free again below** (default 50 %).
The gap between the two numbers keeps a hold from switching on and off while a percentage
wobbles.

A hold belongs to the login whose window started it. When another login becomes active, through
an account switch or a sign-in made outside Huginn, the hold is decided again from that login's
own windows: it stays only if that login is at a hold level itself, and otherwise clears at once.

The hook only delays; it never refuses. A held agent starts after about 30 minutes even if the
hold is still on. If the daemon stops while a hold is on, the hold lapses by itself after
15 minutes. `huginn headroom` shows how many agents are waiting.

The hook applies to every Claude Code session on the server, including ones Huginn did not
start. To remove it:

```bash
sudo node /opt/huginn-appd/install-hooks.js --uninstall
```

Updating the server installs it again.

Huginn also refuses to [spawn a project's members](projects.md) while the session hold is on.

## Resume after a limit resets

Claude Code continues a session by itself when a limit resets, as long as it is still running,
in the foreground, and the reset is less than 24 hours away. Huginn covers what that does not:

| What stalled | What Huginn does after the reset |
|---|---|
| A session where Claude Code's own wait is armed | waits for it, and steps in only if it has not continued 90 seconds after the reset |
| A session with no wait armed (Claude Code exited or restarted, or the reset is more than 24 hours away, as a weekly one usually is) | types the resume phrase into the session |
| A chat or a round | re-runs the stalled turn in the same conversation |
| Work on a [device](devices.md) | puts the work back in the device's queue |

Huginn resumes only when the window has really reset (see [The windows](#the-windows)), only if
nothing has been typed since the limit hit (your own message cancels it), and at most three
times per stall. The default resume phrase is:

```text
Your usage limit has reset. Continue the task you were working on when the limit was reached; do not repeat work that is already complete.
```

If the server is on another account by then, that message brings up Claude Code's question of how
the session goes on (see [Saved logins and switching](#saved-logins-and-switching)). Huginn notifies
you of the question, and the session continues once you have answered it.

Auto-resume is on by default. The global setting is the default for every session, and each
session's control bar in the apps has its own switch, so one long unattended session can resume
itself while an attended one waits for you.

## Saved logins and switching

The server can keep more than one Claude login. Manage them in the apps under
**Settings → Host & sign-in**: **Saved accounts** lists them, shows which one is active and how
usable each token is, and **Add an account** signs another Claude account in on the server through
the browser. The daemon keeps saved logins that are not active signed in by refreshing their
tokens shortly before they expire. It never refreshes the active login, which belongs to Claude
Code.

**Account switching** is off by default, and shown only when the server has more than one
saved login. When it is on:

- Huginn switches when the active login's fullest window reaches **Switch at** (default 95 %),
- only to a login whose fullest window is at least **Only to an account with this much more left**
  (default 20 points) below that, preferring one with Fable room left,
- never to a login that needs a fresh sign-in, or whose token refresh is failing and waiting
  to retry,
- and at most once every 30 minutes.

A switch changes the login for new work, not for a session that is already running, which is why
the model step-down exists. On Claude Code 2.1.339 or later such a session stops at one of its
next steps after the switch, in the middle of its work, and Huginn shows it as needing you and
notifies you. Send it a message: Claude Code then asks how it goes on, and you answer in the app
or in the terminal. "Continue, and don't ask again" holds for every session that goes from the
one account to the other. Those that have stopped already then go on by themselves: Huginn sends
each of them "Go on from where you stopped.", one after the other, unless its auto-resume is off
or it stopped more than a day ago. It types that only where Claude Code itself is in front in the
session, at its empty prompt box; any other waits for that. Each reads its conversation again, on
the new account's plan. If you switch back to the account they were started with instead, Claude
Code asks nothing, so there is no answer that sets the others going: send each of them a message.
A session that is idle at the switch is not stopped, but it asks the same with its next message,
and Huginn notifies you of that question. On an older Claude Code a session keeps the old account
until it restarts.

Claude Code can refuse a session's sign-in for another reason, too: it is gone, or could not be
confirmed. The session stops in the same way then, and the last line of its conversation says what
to do.

## Keep the 5-hour limit running

The 5-hour window starts with the first request after it lapses. **Keep the 5-hour limit running**
(off by default) sends one tiny request whenever no window is running, at most once per window,
so a window is always under way and its reset tends to land while nobody is working. It costs a
fraction of a cent and a sliver of the weekly pool each time. With it on you can pick the model
for that request (default Claude Haiku 4.5) and **Quiet hours** during which nothing is sent.

## Settings

All of these are under **Settings → Usage & headroom** in the desktop app and the Android app.
They are stored on the server and apply to every client.

| Setting | Default | What it sets |
|---|---|---|
| Ask for a handoff note at | 85 % | Fable week level for the heads-up note |
| Change to the next model at | 92 % | Fable week level for the step-down |
| Change back below | 50 % | level the Fable week must fall below before a moved session goes back |
| Let new helpers wait at | 70 % | 5-hour window level for the session hold |
| Let new helpers on Fable wait at | 88 % | Fable week level for the Fable hold |
| A limit counts as free again below | 50 % | level at which a window counts as reset and holds clear |
| Order of the models | `fable → opus → sonnet` | order a session steps through; any of `fable`, `opus`, `sonnet`, `haiku` |
| Sessions go on by themselves when the limit resets | on | whether stalled work resumes after a reset |
| What Huginn writes after a limit | see above | up to 300 characters; may not start with `/` |
| Default model | your Claude Code default | the model Claude Code defaults to on the server. Stepping a session down never changes it: if Claude Code's saved default moves, Huginn puts this one back. Chats that choose no model use it |
| Asking for the handoff note | see above | up to 600 characters; must contain `{pct}`; may not start with `/` |
| Account switching | off | see [Saved logins and switching](#saved-logins-and-switching) |
| Switch at | 95 % | |
| Only to an account with this much more left | 20 | |
| Keep the 5-hour limit running | off | see above |

Heads-up must be below step-down, the cleared level below the subagent hold, and the move-back
level below step-down.

## `huginn headroom`

```bash
huginn headroom          # the report
huginn headroom --json   # the daemon's answer, unformatted
```

```text
(o> huginn - headroom

  Headroom: warn   (Current week (Fable) at 87%, resets Thu 09:00)

  * alex@example.com
    Current week (Fable)  .  87%  .  resets Thu 09:00
    Current session 41%  .  Current week, all models 63%
    live  .  read just now

  Moved by huginn
    api-rework: fable -> opus  (confirmed, 2h ago)

  Holding 2 new agents: general-purpose x2
    oldest held 4m ago

  Arbiter: ladder down  .  on api-rework  .  -> opus  .  2h ago
    why: handed docs-site a heads-up at 87% of the Fable week

  Settings: heads-up 85%  .  step down 92%  .  hold agents 70% session / 88% Fable week  .  ladder fable -> opus -> sonnet  .  auto-resume on  .  account switch off

  1 account
```

It shows, per saved login, the fullest window and when it resets (the active login is marked
`*`; a saved login's numbers can be old), the sessions Huginn moved, sessions waiting for a
reset, agents being held, the last thing Huginn did, and **why** it did or did not act. The
`why` line is usually the answer to "why is this session still on Fable at 94 %".


| Exit status | Meaning |
|---|---|
| `0` | Printed. |
| `1` | No access token on the server, or the daemon cannot report headroom. |
| `2` | The daemon is not answering. |

`huginn headroom` runs on the server over SSH. On a computer set up from the desktop app, run
`huginn setup ssh` once first.

## Headless one-shots

When the Fable week is full, Claude Code runs a `-p` one-shot on the next model down rather
than failing. If a wrong model is worse than no answer for some job (a scheduled script whose
output feeds something else), set Claude Code's `CLAUDE_CODE_NO_MODEL_FALLBACK=1` for that job,
and it fails instead.

## Related

- [Sessions](sessions.md)
- [Rounds](rounds.md)
- [Projects](projects.md)
- [Security](../security.md): what the headroom hook and token refresh touch on the server
