# Claude Code integration

Huginn does not reimplement Claude Code. It drives the `claude` CLI that is installed on the
server, through three kinds of interface:

| Kind | Examples | How it breaks |
|---|---|---|
| Hooks and files | the hook scripts, `/run/huginn-claude-state/`, transcript JSONL | A renamed event or field. Usually loud in tests. |
| `claude -p` flags and output | `--output-format stream-json`, `--allowedTools`, `--resume` | A renamed flag or event. Loud: the run fails. |
| Reading the tmux pane | prompts, the `/model` picker, the composer | A redrawn dialog. **Silent**: a prompt stops showing up in the apps. |

This page maps each interface to the code that depends on it, lists the checks to run when
Claude Code updates, and names the interfaces that are safe to build on.

> **Rule for pull requests.** If your change reads anything Claude Code writes or draws, or you
> checked Huginn against a new Claude Code release, put the version you verified against
> (`claude --version` on the server) in the PR description.

## Hooks

Four hook scripts are installed into the Claude Code settings of the account that runs the
sessions (`~/.claude/settings.json`; root by default, `HUGINN_HOME` in `server/setup.sh`).

| Script | Events (matcher) | Timeout | Installed by |
|---|---|---|---|
| `server/bin/huginn-claude-title` | `UserPromptSubmit`, `PreToolUse` (`.*`), `PostToolUse` (`.*`), `PostToolUseFailure` (`.*`), `PermissionDenied` (`.*`), `Notification`, `Stop`, `SubagentStop`, `PreCompact`, `PostCompact`, `SessionStart`, `SessionEnd` | 10 s, `async: true` | `server/setup.sh`, which merges `server/claude-hooks.json` with `jq` (re-run it on a server set up before `PostToolUseFailure`/`PermissionDenied` were in the roster) |
| `server/appd/hooks/huginn-headroom-gate` | `SubagentStart` (`*`), `PreToolUse` (`Agent\|Workflow`) | 1800 s | `server/appd/install.sh` through `install-hooks.js` |
| `server/appd/hooks/huginn-permission-hook` | `PermissionRequest` (`*`) | 960 s, never async (it holds the prompt) | same |
| `server/appd/hooks/huginn-modelswitch-hook` | `PostModelSwitch` (`*`) | 10 s | same |

Not a hook but installed into the same file: `server/bin/huginn-statusline` as `statusLine.command`
(by `server/setup.sh`, through `server/claude-settings.jq`). Claude Code runs it on every redraw of
its status line with the status JSON on stdin; see [The status line](#the-status-line).

Every hook script follows the same contract:

- **Always exit 0.** Claude Code reads a non-zero exit as a block, and a block on
  `UserPromptSubmit` or `Stop` stalls the turn.
- **Print nothing**, except the permission hook's well-formed decision. `UserPromptSubmit`
  injects stdout into the prompt.
- **Act only for the top-level interactive `claude` in a Huginn tmux pane.** Headless `claude -p`
  runs, cron jobs and nested `claude` children return at once.

### The title hook and the state directory

`huginn-claude-title` maps each event to a state and records it in
`/run/huginn-claude-state/<session>` (a tmpfs; the directory is 0700, the files 0600):

```json
{"state":"running","sessionId":"<uuid>","transcript":"/root/.claude/projects/-root/<uuid>.jsonl","cwd":"/root","ts":1700000000000}
```

| Event | `state` | Shown as |
|---|---|---|
| `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `PostToolUseFailure`, `PermissionDenied`, `SubagentStop`, `PreCompact`, `PostCompact` | `running` | working |
| `Notification` with `notification_type` other than `idle_prompt` (`permission_prompt`, also for the network access of a sandboxed command, which has no `PermissionRequest`; `elicitation_dialog`; `agent_needs_input`; …) | `attention` | needs you |
| `Notification` that only tells something (`auth_success`, `elicitation_complete`, `elicitation_response`, `agent_completed`, `quota_auto_resume_fired`) | `attention`, with `was: {state, ts}`: the word before it | as before it |
| `Stop`, `SessionStart`, `Notification` with `idle_prompt` | `idle` | waiting |
| `SessionEnd` | file removed | |

What people are told goes by `was` where there is one (`withoutNews` in `huginn-appd.js`); a queued
message goes by `state`, and waits for the next event. A compaction of a session at rest puts an
`attention` from before it back with `was` as well: it may have been answered since, and is no news.
`noted: true` says that there is a note in `.needs/` of that very word.

`ts` is milliseconds. This file is the only link between a tmux session name and its Claude
Code session id and transcript path; without `jq` on the server it degrades to the bare state
word and the apps lose the structured conversation view.

A file the **daemon** wrote carries `seeded: true` and `source` (`argv`, `registry`, `project`
or `transcript`) beside the same fields. An idle session fires no event, so a file untouched for
a week could be swept while its session lived (before 3.17.3, on a listing that came back empty:
2026-11-06), and nothing rewrote it until the next event — eight live sessions sat with no file.
The daemon's state read (`readSessionState` → `derivedSessionState` in `huginn-appd.js`,
`lib/seedstate.js`) therefore derives a missing file from the session's own process: the id from
the `claude` argv under the pane (`--resume <id>`, `--resume=<id>`, `-r <id>`, `--session-id`),
else the registry row, else the project record, else the one transcript in the cwd's project
directory that is newer than the tmux session and no other live session's — an id counts only
with its transcript on disk, because `--resume` of a missing id makes Claude Code start a fresh
conversation under a new id; the cwd from `/proc/<pid>/cwd`; the state from the transcript's turn
boundary (`boundaryFromTail`, the send gate's liveness authority). It is cached per session and
re-read when the pane's process changes, and the file is seeded once the id and a state word are
known. The hook's next event overwrites the seed whole; an existing file always wins.

The same hook keeps four dot-prefixed subdirectories (the leading dot keeps them out of the
session-name namespace):

| Path | Written on | Cleared on |
|---|---|---|
| `.compacting/<session>` (the word to put back, and under it since when an `attention` was there) | `PreCompact` | `PostCompact`, `Stop`, `SessionEnd` |
| `.ask/<session>` | `PreToolUse` for `AskUserQuestion` | that tool's `PostToolUse` or `PostToolUseFailure`, `UserPromptSubmit`, `Stop`, `SessionEnd` |
| `.plan/<session>` | `PreToolUse` for `ExitPlanMode` | same |
| `.needs/<session>` | a `Notification` for which somebody is needed: `{v, sessionId, ts, type, pane?, bg?}`, written before the state file | `SessionEnd` (the daemon decides when it is over, see [below](#questions-as-claude-code-21355-draws-them), and keeps its own `.needs-over/<session>` for that) |
| `.status/<session>` | every redraw of the status line (`huginn-statusline`, not the hook) | the daemon, with the other per-name files, when the name changes hands; ignored after 6 hours |
| `.perm/<session>/<id>.json` | written by `huginn-permission-hook` (below), not by this hook | the tool's `PostToolUse`, `PostToolUseFailure` or `PermissionDenied` (the oldest request for that tool with that exact `tool_input`); `UserPromptSubmit` and `Stop` (the main thread's requests, those with no `agentId`); `SubagentStop` (that agent's); `SessionEnd` (all) |

A sidecar holds `{v, tool, sessionId, ts, input}`, where `input` is the exact `tool_input`. The
daemon fuses it with the pane scrape (`server/appd/lib/ask.js`): labels come from the sidecar,
which is width-independent; liveness and the caret come from the pane. A stale sidecar never
creates buttons on its own, because fusion requires a matching prompt on screen. A sidecar is
deliberately not cleared on another tool's `PreToolUse`: background agents fire that event while a
main-thread question is still waiting.

The hook also sets the terminal tab title (`<glyph> <session>`) by writing an OSC 2 sequence,
wrapped in tmux passthrough, to the pane's tty. That needs `allow-passthrough on`, which
`server/tmux.conf` sets.

Two process-tree rules keep the state file honest:

- **Nested `claude` guard.** A `claude` started by a Bash tool inside a session inherits `TMUX`
  and `TMUX_PANE` and would overwrite the parent's state. The hook walks up to the nearest
  `claude` ancestor (by `comm`, by a `cli.js` argv, or by a `claude.exe` path) and skips if that
  process's environment carries `CLAUDECODE`. A top-level `claude` was started by a shell and
  does not carry it. The hook's own environment cannot tell the two apart.
- **Recovered tmux variables.** Claude Code can host a session's process in a background PTY
  that does not pass `TMUX` and `TMUX_PANE` on. The hook then takes them from the nearest
  ancestor that has them, but only if that pane's own process is one of the hook's ancestors.
  The hook therefore depends on the pane's process tree containing the `claude` that fires it.

The daemon watches the directory with `fs.watch` for sub-second reaction and keeps a 10-second
poll as a floor. The hooks read `HUGINN_CLAUDE_STATE_DIR` and the daemon reads
`HUGINN_APPD_STATE_DIR`; both default to `/run/huginn-claude-state`.

### The status line

`huginn-statusline` is Claude Code's `statusLine.command` on a Huginn Server (verified against
2.1.306). Claude Code runs it, through a shell, on every redraw of the status line, with a JSON
object on stdin whose top-level keys are `context_window{total_input_tokens, total_output_tokens,
context_window_size, current_usage{input_tokens, output_tokens, cache_creation_input_tokens,
cache_read_input_tokens}, used_percentage, remaining_percentage}` (`current_usage` and both
percentages are `null` before the first response), `cost{total_cost_usd, total_duration_ms,
total_api_duration_ms, total_lines_added, total_lines_removed}`, `cwd`, `effort{level}`,
`exceeds_200k_tokens`, `fast_mode` (a boolean), `model{id, display_name}`, `output_style{name}`,
`prompt_id`, `rate_limits{five_hour{used_percentage, resets_at}, seven_day{…}, spend_limit?}`
(`resets_at` in epoch seconds), `scratchpad_dir`, `session_id`, `thinking{enabled}`,
`transcript_path`, `version`, `workspace`. Sample: `server/appd/test/fixtures/statusline-2.1.306.json`.

The script writes that JSON verbatim to `.status/<session>` (0600, a temp file renamed into
place), resolving the tmux session exactly as the title hook does (the same ancestor recovery and
nested-claude guard; the title hook is the canonical copy of that code), and then prints the line:
the output of the status line that was configured before Huginn's, which `setup.sh` keeps as the
argument after `--` (`huginn-statusline -- '<previous command>'`, shell-quoted) and the script runs
with the same JSON on stdin, capped at 3 s; or, with none, `<model display name> · ctx N%` (the
model alone before the first response). It never prints an error and always exits 0.

`server/appd/lib/statusline.js` reads the record into the `context`, `model`, `effort`, `fast`,
`limits` and `cost` objects on every session row and on `/screen`, ignoring a record older than six
hours or whose `session_id` is not the state file's. `fast.available` and `fast.reason` are not in
the JSON: `fastModeUnavailable` in `lib/pane.js` reads Claude Code's own sentence off the bottom of
the pane (`Fast mode disabled · …`, `Fast mode unavailable…`, `Fast mode requires usage credits…`,
`auto mode unavailable while fast mode is on`). The daemon watches `.status/` with `fs.watch` like
the state directory, to wake a parked screen poll; the lists are polled anyway.

**Under `--autocompact` the JSON still describes the model's window.** Measured on 2.1.322
(2026-11-15): launched with `--autocompact 150k`, a session reported `context_window_size:
1000000` and `used_percentage: 4` at 36k tokens, where `/context` said `36.1k/150k tokens (24%)`.
`CLAUDE_CODE_AUTO_COMPACT_WINDOW` behaves the same way. So for a project session, which the
daemon launches with a ceiling it records (`contextCeiling`, written once the launch has happened),
`statuslineLib.effectiveContext` measures `window` and `percent` against the ceiling first
(`windowSource: "ceiling"`, ahead of a `/context` table, which a resume can leave behind from an
earlier run on the same transcript) and keeps the reported window as `modelWindow`.

### The permission hook and the request registry

`huginn-permission-hook` parks **every** tool prompt — `AskUserQuestion`, `ExitPlanMode`, `Bash`,
`Edit`, MCP tools, all of them — where the daemon can answer it through Claude Code's own
`PermissionRequest` hook instead of keystrokes. Verified against Claude Code 2.1.306 (2026-10-23).

1. For a prompt in the top-level session (its `session_id` must equal the one in the state
   file) the hook writes `.perm/<session>/<id>.json` and polls. The record is the hook's whole
   input as the registry needs it: `tool`, the exact `input`, `suggestions`
   (`permission_suggestions`: the permission-update entries an "always allow" would write),
   `mcpServer`, `agentId`/`agentType` (a subagent's prompt), `permissionMode`, `cwd`, `ts`,
   `pid`, and `pane` (false for a background job, which no screen can show). It finds its tmux
   session the way the title hook does — recovered from the nearest ancestor that carries
   `TMUX`/`TMUX_PANE` when Claude Code's bg-pty-host dropped them, or, for a `claude --bg` job
   (`CLAUDE_JOB_DIR` in its hooks' environment), through the one state file naming its session
   id — so a session hosted in a background PTY still binds.
2. The daemon's **request registry** (`server/appd/lib/questions.js`) turns the live request
   files into the list `GET /v1/sessions/:name/questions` serves and `/screen` carries as
   `questions`. A request is live while its file exists and its hook process is alive. An
   `AskUserQuestion` request is additionally confirmed by the `.ask/<session>` sidecar whose
   input deep-equals its own (the sidecar is cleared the moment the question is answered
   anywhere, while the hook lingers). A plan approval comes from `.plan/<session>` as
   `kind: "plan"`, carrying the plan text and file path, bound to the live `ExitPlanMode`
   request when there is one. A request ends when its hook claims an answer, when its file is
   gone, or when the title hook drops it on the tool's `PostToolUse`, `PostToolUseFailure` or
   `PermissionDenied` (plus `UserPromptSubmit`/`Stop` for the main thread's, `SubagentStop` for
   an agent's). A pane-backed permission request older than two seconds while the pane shows
   Claude Code's composer and no dialog is left out: it was answered at the keyboard with "No",
   which interrupts the turn and fires no hook event at all.
3. `POST /v1/sessions/:name/questions/:id` answers one request by id (`fingerprint` required).
   The daemon validates the body against the request (`decisionFor`), writes `<id>.ans`, and the
   hook claims it by renaming it to `<id>.taken` and prints it. If the hook has not claimed it
   within a moment the answer is retracted; the keys then answer only when the dialog on screen
   is demonstrably this request's by its content (an ask by its whole text and option list, a
   Bash prompt by its exact command), else `409 unbound`. Any other tool's dialog has no captured
   shape, so it is never tied to a request by being the only one live: that request's dialog may
   not be the one drawn. The response says `via: "hook"` or `via: "keys"`.

The decisions the daemon writes and the hook prints:

```json
{"hookSpecificOutput":{"hookEventName":"PermissionRequest","decision":{"behavior":"allow"}}}
{"hookSpecificOutput":{"hookEventName":"PermissionRequest","decision":{"behavior":"allow","updatedPermissions":[...]}}}
{"hookSpecificOutput":{"hookEventName":"PermissionRequest","decision":{"behavior":"deny","message":"…","interrupt":false}}}
{"hookSpecificOutput":{"hookEventName":"PermissionRequest","decision":{"behavior":"allow","updatedInput":{...tool_input,"answers":{...},"annotations":{...},"response":"…"}}}}
```

| Kind | Answer body | Decision | Measured on 2.1.306 |
|---|---|---|---|
| `ask` | `answers: {"<question text>": string \| string[]}` for **every** question (an array only for a multi-select); optional `annotations` (`{preview, notes}` per question) and `response` (free text) | `allow` + `updatedInput = tool_input + {answers, annotations?, response?}` | a two-question call resolved with a free-text string for one and an array for the other; the transcript shows `User answered Claude's questions … Allowed by PermissionRequest hook`; an array is recorded joined with `", "` (labels containing `", "` are quoted, which is why arrays, never joined strings, go on the wire). The `kind: "text"` / `"number"` question shapes exist in the binary behind an SDK flag and are not reachable from the interactive CLI; the parser and the cards accept them unverified. |
| `permission` | `behavior: "allow"` (+ `updatedPermissions`, each entry deep-equal to one of the request's `suggestions`) or `behavior: "deny"` (+ `message`) | `allow` / `allow` + `updatedPermissions` / `deny` with the message and `interrupt: false` when there are words, `interrupt: true` (the TUI's own No) when there are none | a Bash prompt approved through the hook ran without the dialog being touched; `permission_suggestions` on a Bash prompt in a fresh directory were `addDirectories` + `setMode: acceptEdits` |
| `plan` | `behavior: "allow"` (+ `mode: "auto"`) or `behavior: "deny"` + `message` | approval is **keystrokes** (the dialog's own "Yes, manually approve edits" row, or the auto-mode row on request); feedback is `deny` + `message` through the live `ExitPlanMode` hook, else typed into the dialog's "Tell Claude what to change" row and sent with Enter | an `allow` for `ExitPlanMode` is accepted and **ignored** (the dialog stays); a `deny` with a `message` **is honoured**: the pane showed `Error: <message>` · `Denied by PermissionRequest hook` and the plan came back revised with the message addressed. The feedback row takes typed text after its digit focuses it; Enter sends it, shift+tab approves with it. |

Behaviour of Claude Code that this design rests on:

- The TUI draws the dialog while the hook waits; whichever answers first wins.
- Answering at the keyboard does not stop a waiting hook. A request file therefore means "a
  hook is alive", never "this prompt is on screen"; the title hook's drops and the `.ask`
  sidecar are what end a request, and the pane only breaks ties on the legacy `/answer` route.
- The hook fires in headless `claude -p` runs too, and the run waits for it. That is why the
  hook acts only for the pane's top-level session (or a background job's own).
- A keyboard "No" on a permission dialog **interrupts** the turn and fires no `PermissionDenied`
  (that event is auto mode's own refusal) and no `Stop`.
- `PermissionRequest` input carries `permission_suggestions`, `permission_mode`, `agent_id`,
  `agent_type` and (for MCP tools) `mcp_server: {name, source}`, but no `tool_use_id`;
  `PostToolUse`/`PostToolUseFailure` carry `tool_use_id`, so a request is matched to its end
  by tool name and exact `tool_input`.
- The hook gives up 60 s before its 960 s timeout (`HUGINN_PERM_WAIT`, default 900) so that
  it always exits on its own, and exits at once when its request file is dropped.

Notifications are built from the registry when it holds exactly one bound request (the exact
option labels of a single single-select question, `Yes`/`No` for a permission, nothing for a
multi-question or multi-select ask or a plan) and from the pane otherwise, with the TUI's own
rows filtered out; `/answer` with a registry fingerprint resolves through that request's hook,
and a pane fingerprint keeps today's path.

### huginn's MCP server and the start_session request

`mcp/huginn-mcp.js` is a stdio MCP server Claude Code runs as a child of the session's `claude` (or
of a chat's `claude -p`, through `--mcp-config`). Its `start_session` tool blocks inside a
`tools/call` for up to an hour: Claude Code keeps the call open (measured 2.1.316: a `claude -p`
run waited for the owner's answer and reported the tool's JSON verbatim), and
`notifications/cancelled` ends the wait. The request parks as `.start/session/<tmux name>/<id>.json`
or `.start/chat/<chat id>/<id>.json` beside the `.perm/` requests; the daemon's registry turns it
into a question of kind `session` (`lib/sessionreq.js`, `lib/questions.js`). The server learns its
tmux session from `TMUX_PANE` (`tmux display-message -p -t $TMUX_PANE '#S'`), which a session hosted
in a background PTY may lack — such a call answers `started: false` rather than asking nobody.

Its `report` and `reports` tools (project members and leads, `lib/projectreports.js`) use a second
spool, `.reports/<tmux name>/<id>.req.json`, answered with `<id>.ans` within the daemon's one-second
tick. The tool keeps its request open while it waits: the daemon files a request only when the
process named in it (`pid`) holds that file open and descends from a pane of the session the path
names (`tmux list-panes -s`, `/proc/<pid>/fd` and the parent chain). It waits up to 10 s for that
answer, then withdraws the request and answers `filed: null`: whether it was filed is not known, since
the daemon may have taken it just before. The watch that adds notices to the lead's digest reads the title hook's state word
(`running`, `idle`, `attention`), the last transcript record (`lastWorkAt`), a `SendMessage`
tool call (`"name":"SendMessage"`) in what a member's transcript gained since its run began, the
session's tmux creation time (another incarnation is a first sight), and the registry's lost marks
(`lostAt`, `lostCause`, `restorePending`).

### The headroom gate

`huginn-headroom-gate` delays agent spawns while the daemon has armed a usage sentinel in
`HUGINN_HEADROOM_DIR` (default `/var/lib/huginn-appd/headroom`). It never denies: it exits 0 and
releases itself 30 s before its timeout, because Claude Code kills a hook at its `timeout`
(seconds) and then allows the spawn silently. It uses coreutils and `sed` only, since it runs on
the spawn path of every agent. Both events are needed: `SubagentStart` is the only one that sees
agents spawned inside a Workflow, and `PreToolUse` is the only one that sees a foreground Agent
or Workflow call before it starts. Its entries must never carry `async: true`; an async hook
cannot hold anything.

### The model-switch hook

`huginn-modelswitch-hook` records each `PostModelSwitch` (`from_model`, `to_model`,
`requested_model`, `source`) to `.modelswitch/<session>`. The headroom ladder accepts it as
confirmation of a session-only switch, next to the confirmation line on the pane.

### How the settings file is edited

`server/appd/install-hooks.js` edits `~/.claude/settings.json` directly; there is no supported
CLI command for it. It parses first and refuses with exit 2 on a file it cannot read, adds
entries by the script's basename so a second run changes nothing, and writes through a temporary
file and a rename with the same 2-space JSON Claude Code uses.

```text
node install-hooks.js [--settings <path>] [--script <abs path>]
                      [--headroom-dir <path>] [--uninstall] [--dry-run]
```

`HUGINN_CLAUDE_SETTINGS` names another settings file; set but empty is an error, so a test
cannot reach the live file by accident.

`install-hooks.js --claude-defaults` writes, only where the key is absent, `fastModePerSessionOptIn:
true`, `feedbackSurveyRate: 0`, `feedbackDrafts: "off"` and `env.CLAUDE_CODE_DISABLE_FEEDBACK_SURVEY:
"1"` (`--keep-feedback` or `HUGINN_KEEP_CLAUDE_FEEDBACK=1` skips the last three), under the same
rules. `server/setup.sh` writes the same four and the `statusLine` entry with `jq`
(`server/claude-settings.jq`); `uninstall.sh` runs that program the other way to put the previous
status line back. The daemon itself writes exactly one key, `fastMode`, for `PATCH
/v1/settings/claude`, through `rewriteClaudeSettings` in `huginn-appd.js` (the same rules again:
parse first, through a link, mode kept, temp file and rename).

### What a session loads at start, and the runtime generation

A `claude` process reads its MCP servers (`mcpServers` in `~/.claude.json`, where `claude mcp add
-s user` registers Huginn's), its hooks and settings (`~/.claude/settings.json`) and its own binary
once, at start. A session started before a deploy or a `claude update` therefore keeps the old
wiring until it is restarted: a session started 2026-10-27 still had no `start_session` tool on
11-07, a tool registered 11-03. `server/appd/lib/runtime.js` hashes exactly those inputs — the
binary's real path, size and mtime (not `claude --version`, which costs a process; the version
string is read from the `package.json` beside the binary and reported, never hashed), the settings
file less `fastMode` (the one key the daemon writes per toggle), the `mcpServers` object alone (the
rest of `~/.claude.json` is rewritten by every running `claude`), and the daemon version — into the
**runtime generation**, re-read every minute. The daemon records it on every session it launches
(`runtimeGen` on the restore registry row) and reports `runtime` on every session row.

A stale session is cycled (`cycleSession` in `huginn-appd.js`): the Claude Code process under the
pane is found by walking the pane process's descendants in `/proc` (comm `claude`, argv[0]
`claude`/`claude.exe`, or node running `claude-code/cli.js`; else the first non-shell), its exact
argv read from `/proc/<pid>/cmdline`, `/exit` typed and submitted, and the pane respawned
(`tmux respawn-pane -k`, which keeps the session, its birth time and any attached client) with
`claude <flags> --resume <id>; exec "$SHELL" -l`, `--resume <id>` replacing any `--resume`, `-r`,
`--continue` or `-c` the process had. A project session is relaunched with
`projectRestoreCommand`, as after a reboot. Verified against 2.1.316.

## Headless runs (`claude -p`)

| Caller | Arguments (after `claude`) | Prompt |
|---|---|---|
| App chats and Rounds (`startRun` in `server/appd/huginn-appd.js`) | `-p --output-format stream-json --verbose --include-partial-messages [--model M] [--effort E] [--settings '{"fastMode":true\|false}'] [--resume <uuid>] [--append-system-prompt <persona>] --allowedTools "<tools>" [--disallowedTools "<tools>"]` | stdin |
| `huginn -p` / `huginn -y` (`server/bin/huginn-ask ask\|act`) | `-p --allowedTools "<tools>" [--disallowedTools "<tools>"] [--append-system-prompt <persona>]` | stdin |
| Device runs (`ArgvFor` in `core/internal/policy`) | `-p --output-format stream-json --verbose --include-partial-messages [--model] [--effort] [--resume <uuid>] --allowedTools ... [--disallowedTools ...]` | stdin |
| Reply suggestions, Round polish | `-p --setting-sources '' --model haiku\|sonnet --max-turns 1 --tools '' -- <prompt>` | argv |
| Keep-awake ping (`server/appd/lib/keepawake.js`) | `-p --setting-sources '' --strict-mcp-config --no-session-persistence --model <id> --max-turns 1 --tools '' -- <prompt>` | argv |

### The tool fence

`--allowedTools` only auto-approves; it does not restrict. In `-p` mode `Read`, `Glob` and
`Grep` are available with no grant, so the line between ask and act is drawn at mutation, and
`--disallowedTools` is the actual fence. Deny is also what makes ask mode deterministic: Claude
Code's safe-Bash classification depends on the command text, so an un-granted Bash is approved
for one command and refused for the next.

| Mode | `--allowedTools` | `--disallowedTools` |
|---|---|---|
| ask (`huginn -p`, ask chats) | `Skill WebFetch WebSearch` + extra tools | `Bash Edit Write NotebookEdit` |
| act (`huginn -y`, act chats) | `Skill Bash Read Edit Write Glob Grep WebFetch WebSearch` + extra tools | none |

Extra tools come from `HUGINN_APPD_EXTRA_TOOLS` (space-separated; anything not shaped like a tool
name is dropped). `huginn-ask` reads the same variables from the daemon's unit, so the terminal
and the apps have one fence. Device runs take their tool lists from `shared/device-policy.json`
instead (see [go-core.md](go-core.md)); the `look` scope also grants `Read Glob Grep` explicitly.

### The persona

When `HUGINN_APPD_PERSONA_FILE` (default `/etc/huginn/persona.md`) exists, its text is passed
with `--append-system-prompt` to app chats, Rounds, `huginn -p` and `huginn -y`. The daemon reads
it on every run, so editing it needs no restart. No file, no persona. It is never sent to device
runs, suggestions, polish or keep-awake pings.

Project sessions are interactive, not `-p`: the daemon starts
`claude --name <project>/<role> [--model M] [--effort E] [--autocompact N] --append-system-prompt-file <role file>`
in tmux, where the role file is the project's own brief under the daemon's data directory.
`--autocompact` is the project's context ceiling (2.1.304 or later only). Measured on 2.1.322: it
reaches the session's subagents (`--debug-file` logs `autocompact: … effectiveWindow=<N-20k>` and
`thresholdSource=settings` for them), a `--resume` does not keep it, and a value outside 100k to
1M makes `claude` exit at launch. An interactive `/autocompact` saves to user settings
(`modelSettings.<model>.autoCompactWindow`), so it reaches every session on that model on the
host.

### The caged calls

Suggestions, polish and keep-awake run with `--setting-sources ''` (no `CLAUDE.md`, no user
settings, therefore none of Huginn's hooks), `--tools ''` and `--max-turns 1`, in the daemon's
data directory. Keep-awake must not use `--bare`: with it, Claude Code reads only
`ANTHROPIC_API_KEY` or `apiKeyHelper` and never the subscription login whose window the ping
exists to start.

### The stream-json events the daemon consumes

| Event | Fields used |
|---|---|
| `system`, subtype `init` | `session_id`, stored for `--resume` only if it is a UUID (a value starting with `--` would become the next flag) |
| `stream_event` | `content_block_delta` with `text_delta`; `content_block_start` with a `tool_use` block |
| `assistant` | `message.content[]` blocks `text` and `tool_use`; `message.model` (which model answered) |
| `result` | `is_error`, `result`, `duration_ms`, `total_cost_usd`, `num_turns` |

A usage-limit failure in a `-p` run arrives as a `result` with `is_error` and the reason in
`result`, not as a transcript record.

A chat whose `fast` is `true` or `false` is spawned with `--settings '{"fastMode":…}'`, a JSON
string layered over the account's `settings.json` for that run only; `null` passes nothing and the
host's `fastMode` decides. Device runs do not carry it.

### Other CLI calls

| Call | Used for |
|---|---|
| `claude; exec "$SHELL" -l` in `tmux new-session` | every interactive session (`server/bin/cc`, `POST /v1/sessions`) |
| `claude auth status` | parsed as JSON: `loggedIn`, `email`, `orgName`, `subscriptionType`, `authMethod`, `apiProvider` |
| `claude auth login` in a tmux session named `login` | sign-in from the apps; the pane is read for the URL and the result |
| `claude auth logout` | sign-out from the apps |
| `claude --version` | reported in `GET /v1/status`, cached for an hour; and the runtime generation's `currentClaude` where no `package.json` sits beside the binary |
| `/exit` typed at the composer | ends a session's Claude Code for a restart (`POST /v1/sessions/<name>/restart`, the sweep). Measured on 2.1.316 (2026-11-07, and again 2026-11-08 with background work): the slash-command menu opens on the typed text with `/exit` highlighted and Enter runs it. With nothing running in the background the process exits at once, no confirmation, and the pane falls through to what follows `claude` in its command. With background work — a `run_in_background` shell, a `Monitor`, an agent — it draws a numbered selector in place of the composer instead: `Background work is running` / `The following will stop when you exit:` / one row per task (`shell · sleep 900`, `monitor · r5 probe`) / `❯ 1. Exit and stop tasks` / `2. Move to background and exit` / `3. Stay` / `Enter to confirm · Esc to cancel` (fixture `exit-background-work-80.txt`, `lib/pane.js exitDialog`). Enter takes the highlighted row, which kills the work; Esc is `Stay` — the composer comes back empty, the process stays. The transcript records the command (`<local-command-stdout>(no content)</local-command-stdout>`) only when the prompt ends, and Claude Code's own message queue holds behind it. Typed and submitted through the same look-before-Enter path a message takes (`enterAfterLook`); the cycle reads the pane while it waits, backs out of the prompt with Esc and holds as `background`; a pane with no composer gets `SIGTERM` instead. |
| the mode hint under the composer | `⏵⏵ auto mode on · 1 shell, 1 monitor · ↓ to manage` while background work runs (fixture `statusline-background-80.txt`), `⏵⏵ auto mode on (shift+tab to cycle) · ← for agents` while none does (2.1.355 draws that item as `← 1 agent` on every row, the agent switcher, not work: fixture `agent-switcher-idle-80.txt`; parseBackgroundHint drops a count after `←`): Claude Code's own count of what `/exit` would refuse to leave (`lib/pane.js parseBackgroundHint`). It is the only place a `Monitor` shows — one leaves nothing under `tasks/` until its first event, and the `<id>.output` it then writes is the claude process's own, never held open by a shell (the fd rule in `lib/tasks.js` cannot see it). Read for the restart safe point and the preview list's `bgMonitors`. |

## Files Huginn reads

| Path | Read by | What is relied on |
|---|---|---|
| `~/.claude/projects/<slug>/<session-id>.jsonl` (slug = the cwd with `/` replaced by `-`) | `lib/transcript.js`, `lib/typing.js`, `lib/limits.js`, `lib/accountstop.js`, `lib/accountswitch.js` | Record types `user`, `assistant`, `system`, `queue-operation`, `ai-title`, `permission-mode`, `session-owner`; block types `text`, `thinking`, `tool_use`, `tool_result`. |
| `<projects>/<slug>/<session-id>/subagents/agent-<id>.jsonl` and `.meta.json`; workflow runs under `subagents/workflows/` and `<session-id>/workflows/` | `lib/agents.js` | One transcript per subagent or workflow member. |
| `~/.claude/settings.json` | `install-hooks.js`, `server/setup.sh`, `uninstall.sh`, `GET/PATCH /v1/settings/claude` | The `hooks` object, `statusLine`, and the keys named under [How the settings file is edited](#how-the-settings-file-is-edited) (`fastMode`, `fastModePerSessionOptIn`, the three feedback keys). Written, nothing else touched. |
| `/run/huginn-claude-state/.status/<session>` | `lib/statusline.js` | Claude Code's status-line JSON, as `huginn-statusline` recorded it; the keys listed under [The status line](#the-status-line). |
| `~/.claude.json` | `cwdIsTrusted`, `lookAtRunning` and `lookForAnswer` in `huginn-appd.js`, `lib/accounts.js` | `projects[<dir>].hasTrustDialogAccepted`, read up the directory tree; `approvedAccountMoves` (the pairs of accounts answered with "don't ask again"), where a new one is taken for a person's answer; `oauthAccount`, the one block that is written, on a switch of accounts. |
| `~/.claude/sessions/<pid>.json` | `readNativeRegistryAsync` in `huginn-appd.js` | Claude Code's own list of what runs: `sessionId`, `pid`, `procStart`, `name`, `status`, `version`, `parkedJobId`. By `sessionId` and `pid` a message that goes out by itself is typed only where its own conversation is open (`claudeAtPrompt`); without a row there it waits, and also while that row has a `parkedJobId`: the conversation was put into the background (`←` in its empty box), and another one may be open in its pane while the row still names the first. |
| `~/.claude/.credentials.json` | `lib/accounts.js` | The active login (`claudeAiOauth`). |
| `~/.claude/shell-snapshots/` in a process's argv | `lib/tasks.js` | The `source <snapshot> && eval '<command>'` wrapper Claude Code puts around Bash tool calls. |
| The `claude` executable | `lib/models.js` | Model ids appear as literal strings (`strings -n 6`, `claude-(fable\|opus\|sonnet\|haiku)-…`). |

Notes:

- **Turn boundaries.** The send queue releases a message only at a real turn boundary
  (`isBoundaryRecord` in `lib/typing.js`): a `system` record with subtype `turn_duration`, an
  `assistant` record with `isApiErrorMessage: true`, or an `assistant` record whose
  `message.stop_reason` is `end_turn`. Only `user`, `assistant` and `system`/`turn_duration`
  count as conversation; every other record type is bookkeeping. After the queue submits a
  message, the tail's boundary counts again only once a later non-boundary record appears
  (`scanForTurnStart`): Claude Code writes the prompt's record about 100 ms after the Enter, after
  any synchronous UserPromptSubmit hook. The wait lapses after `DELIVERY_SHOW_MAX_MS` unless the
  title hook has marked the turn `running`.
- **Who wrote a `user` record.** A paste is recorded exactly like typing (`origin.kind: "human"`,
  `promptSource: "typed"`), so the automated-send drop rule (`hasHumanUserRecord`) tells appd's
  own messages apart only by remembering what it typed (`promptSpelling`, which also drops a long
  paste's `<pasted_content>` tags). A record with any other `origin.kind` (a task notification, a
  peer), `promptSource: "system"`, or command or bash output never counts as the owner.
- **Invisible characters.** Since 2.1.30x Claude Code will not submit a prompt holding characters
  its classifier calls invisible: it removes them, puts the text back in the box and shows
  `Removed N invisible characters · review and press Enter to send`. `sendable` in
  `lib/typing.js` removes, before a message is pasted, the ones it removes in every context, and
  every pane comparison ignores the whole set (`INVISIBLE_RE`, read from the binary). A classifier
  change in a later build shows up as messages answered `submitted: false`. Tests:
  `invisible-characters.test.js`, `routes-invisible-characters.test.js`.
- **Usage-limit stalls.** An interactive session stalled on a limit ends on an `assistant` record
  with `isApiErrorMessage: true` and `apiErrorStatus: 429`. `parseLimitError` reads the window
  and reset time from its text (`You've hit your session limit · resets …`,
  `You're out of usage credits …`).
- **A session stopped over its account.** Since 2.1.339 a session in a terminal is bound to the login
  it was started with (its release notes; `claude -p` since 2.1.341, item 29, and VS Code and
  background sessions since 2.1.347), which its transcript names
  (`{"type":"session-owner","accountUuid":…,"via":"login"}`).
  Once `~/.claude/.credentials.json` has been written anew under another account, its next request is
  refused and the turn ends on an `assistant` record with `isApiErrorMessage: true`,
  `apiError: "stored_login_refused"`, `error: "invalid_request"` and the text "This session belongs
  to another account, so nothing was sent. Send a message to choose which account to use." None of
  Huginn's hooks fires and nothing is asked on the screen, so that record is all there is
  (`lib/accountstop.js`, read by the look that finds the last work, `lastWorkAt`). The rest of the
  family opens with `Nothing was sent: `. The code decides, or either opening where there is none: a
  Claude Code that words it differently and drops the code makes such a session read `idle` again.
- **Injected text.** `machineText` in `lib/transcript.js` holds a list of known bracketed
  openings (`[SYSTEM NOTIFICATION - NOT USER INPUT]`, image captions and others) that Claude Code
  writes into `user` records. A new wording not on the list shows up as a message the person
  appears to have typed.
- **Slash commands.** A command typed at the keyboard or by the daemon (`/model`, `/effort`,
  `/fast on|off`, `/compact`) is recorded as `user` records of command tags: a
  `<local-command-caveat>`, the `<command-name>…<command-args>` record, and a
  `<local-command-stdout>`. `/context` (2.1.306) is the exception: it writes two `system` records
  of `subtype: "local_command"`, the `<command-name>` one and then the whole table, ANSI-coloured,
  inside `<local-command-stdout>` (`28.7k/1m tokens (3%)`, `Estimated usage by category`, rows like
  `⛁ System prompt: 3.7k tokens (0.4%)`, `⛶ Free space: 938.3k (93.8%)`, `⛝ Autocompact buffer: 33k
  tokens (3.3%)`, `Auto-compact window: 1m tokens`, then `MCP tools · /mcp` with `├ name: N tokens`
  rows and `Skills · /skills` with `├ name: ~N tokens` rows; the model's display name and id sit
  beside the first grid rows). `lib/contextusage.js` parses that record for
  `GET /v1/sessions/<name>/context`, finding the latest one by reading the transcript forward from
  where it last looked and decoding only lines that carry both `<local-command-stdout>` and
  `Context Usage`. Both record kinds draw as a `/…` chip in the conversation and never as a
  message (`describeMachineText`; the table draws nothing). Neither is conversation to the send
  queue (`isConversationalRecord`). Sample: `test/fixtures/transcripts/context-local-command.jsonl`.
- **Compaction.** A `system`/`compact_boundary` record is followed by a `user` record with
  `isCompactSummary: true` and `isVisibleInTranscriptOnly: true` and no `isMeta` ("This session is
  being continued from a previous conversation…"). It is drawn as a folded `compact` note, the send
  queue skips it (`isConversationalRecord`, `hasHumanUserRecord`), and the Overview does not count
  it as a message. A compaction while idle adds `system`/`informational` "Compacted while idle,
  before the prompt cache expired", and its hooks are PreCompact, SessionStart (source `compact`)
  and PostCompact with no turn and no Stop. Its `trigger` is `auto`, the same as one mid-turn, so
  the title hook keeps the state PreCompact found and PostCompact restores it.
- **Subagent hand-back.** A subagent's report is queued as a bare `<agent-message from="<id>">`
  whose first line is the harness frame (`[Subagent hand-back] … The report follows:`) and whose
  report lines are indented two spaces. Absorbed into a running turn it leaves `enqueue`, the Agent
  `tool_result`, a `queued_command` attachment and `remove`, with no `user` record after it.
  `peerNoteFromQueue` reads it on both queue operations; `peerBody` removes the frame and indent.
- **Pulled queue messages.** Edit and Delete press Up, which writes one `popAll` record; selecting one
  waiting message writes `popOne`. Both, and a `remove` whose reason is in `QUEUE_DISCARD_REASONS`
  (`lib/ccqueue.js`, read from 2.1.322), take a message out unsent: it leaves the conversation.
  Known limit: `popOne` pulls the message the person SELECTED, but its record carries no id. With two
  waiting messages in the same words, appd cannot tell which one was pulled (twins are
  indistinguishable) and drops the older one.
- **Pastes.** A long paste is stored as `<pasted_content id="d842">\n…\n</pasted_content id="d842">`
  in a `user` record with `origin.kind: "human"`. The id is four hex digits and repeats across
  messages. The clients fold it (`WrappedText`); `unwrapPasted` drops the tags from chat titles
  and Overview labels.
- **Last activity.** A session's `activityAt` is the timestamp of the transcript's last `user`,
  `assistant` or `system` record (`lastWorkAt`). tmux `window_activity` moves on every redraw and
  every title the state hook writes, and the transcript's mtime moves without a record being
  added, so neither is used except for a session with no transcript.
- **Model discovery.** The scan reads `HUGINN_CLAUDE_BIN`, default
  `/usr/lib/node_modules/@anthropic-ai/claude-code/bin/claude.exe` (the global npm install that
  `server/setup.sh` performs). It is cached on the file's size and modification time, so it
  follows `claude update`. If it finds nothing, callers fall back to the family aliases
  `fable`, `opus`, `sonnet`, `haiku`.

### Account endpoints

The daemon also calls the endpoints Claude Code itself uses for subscription logins:
`https://api.anthropic.com/api/oauth/usage` and `/api/oauth/account` for usage and identity, and
`https://platform.claude.com/v1/oauth/token` to keep saved but inactive logins signed in (the
active login is Claude Code's to refresh and is never touched). These are not a published API.
A change there shows up as empty usage bars or `GET /v1/headroom` errors, not as a failed session.

## Reading the pane

The daemon reads sessions with `tmux capture-pane` and types into them with `tmux send-keys`.
What it reads off the screen:

| What | Code | Used for |
|---|---|---|
| Numbered selectors (permission prompts, `AskUserQuestion`, plan approval) | `detectNumberedPrompt` in `lib/pane.js` | The link bar's fallback prompt, notification actions, `/answer`, the registry's keystroke fallback and plan approval |
| The composer drawn with no dialog over it | `composerDrawn` in `lib/typing.js` with `detectPrompt` | The registry leaves out a pane-backed permission request that was answered at the keyboard |
| The folder-trust dialog (unnumbered) | `detectTrustDialog` | Answered with arrow keys |
| A permission without numbers, the No first and chosen (auto mode could not decide, or flagged the action) | `detectBarePermission` | As any other permission, answered with arrow keys |
| The rows of a command, a path or a question that Claude Code broke to fit the window | `lib/drawn.js` | The text as it was: for notices, for the row of a session, and to tell whose dialog it is |
| The account question (unnumbered, framed by `▔`; "Exit Claude Code" is pre-selected) | `accountDialogUp`, `detectAccountDialog`, `typing.promptBackAfterMs` | Holds a send until the prompt box is back, answered with arrow keys |
| Any other unnumbered selector (`❯` indented under a column-0 rule, no `N.`) | `detectUnnumberedSelector` | Holds a send as a dialog; not offered as a prompt |
| The usage-credits consent dialog | `consentRecommended` | A prompt card with a recommended row |
| The `/model` picker and the `Switch model?` confirmation | `parseModelPicker`, `modelPickerShown`, `LADDER_*_RE` in `huginn-appd.js` | The headroom ladder's session-only switch, and closing a picker it cannot use |
| The composer (`❯` between `─` rules) and a settled paste | `composerDrawn`, `pasteLanded` and others in `lib/typing.js` | The send queue |
| The message box drawn whole, whatever is in it, with no dialog, no `Esc to cancel` under it and not in the transcript or the agents view | `boxBack` in `lib/typing.js` | A question is over. A person's message no longer waits for the hook's `attention`, which stands until the next event: for as long as a command runs that was just allowed in auto mode, and after a notification that only tells something. Not seen, the word holds the message, for ten minutes at most |
| What else has the keyboard, with nothing asked: the transcript view (`Showing …` under a rule), the agents view (`enter to return · …` or its hint under or in its box), a helper's own view (dim `Message @…`, or `◯ main` in the list under the box), a panel with no box (`esc to …` last) | `viewUp` in `lib/typing.js` | What is typed there goes to a new session or a helper, or is lost, also while Claude works: messages and commands wait until it is closed. Only in a session with a state file |
| The composer in shell mode (`!` where the `❯` was; Enter runs the box as a command) | `composerShellMode` | Nothing is submitted into it (409) — except a send with `shell: true`, which puts it there itself (below) |
| Spinner, progress rows, `N/M agents done` | `parseSpinner`, `parseStatusExtras` | Working status in the apps |
| Mode hint (`⏵⏵ accept edits on`, `⏸ plan mode on`) | `MODE_HINT_RE`, `parseStatusLine` | Live mode |
| A status line `[<session>] <model> · ctx <N>% · <branch>` | `parseStatusLine` | Live model, context percentage, branch, where no status-line record exists |
| `Fast mode disabled · …`, `Fast mode unavailable…`, `Fast mode requires usage credits…`, `auto mode unavailable while fast mode is on` | `fastModeUnavailable` | `fast.available` and `fast.reason` |
| The sign-in pane | `extractLoginUrl`, `loginPaneState` | Sign-in from the apps |

### Questions as Claude Code 2.1.355 draws them

Measured on 2.1.355 (2026-12-31), at widths from 40 to 120 columns. The screens are in
`server/appd/test/fixtures/prompts/asks-2.1.355/`; tests `asks-2-1-355.test.js`,
`routes-asks-2-1-355.test.js`, `drawn-rows.test.js` (its fixture, `drawn-commands-2.1.355.json`, has the
rows of 15 commands at several widths).

- **A dialog takes no answer in its first 200 ms.** A digit only moves its caret then, and Enter does
  nothing. The daemon waits `DIALOG_FRESH_MS` and looks again before its first key.
- **In auto mode a question of Claude Code's own calls no `PermissionRequest` hook.** There is no
  request in the registry then, only the screen has it, and the session's word that it needs somebody
  comes with the `Notification` hook, six to nine seconds later. Such a question has no numbers, `No`
  first and chosen, and says over itself why it is asked. Before the first one of a session Claude Code
  explains itself (`enter to stay in auto mode · …`): that screen has no answers.
- **A page of the web in auto mode** (`WebFetch`) is asked about in the same way, with other words: its answers are
  `No, and tell Claude what to do differently` and `Yes`, its last row is `enter to confirm · esc to cancel`. That No
  opens no box for words: Enter on it ends the turn, as Escape does, and Tab does nothing. The same words stand behind
  the No of a command once Tab is pressed there, over ` esc to cancel` alone; that is not taken for a question with
  two answers, as somebody writes there.
- **`Notification` with `permission_prompt`** comes 6 s after a dialog appears, if no key is pressed (12 s where
  it follows the screen on which auto mode explains itself); every key in the dialog puts it off. A question that is
  answered in time has none, the next one has its own, and one of a helper's has one too: 6 s after it was asked,
  also while it still waits behind another one, and once more when it has come to the front (12 s after a key brought it
  there). While a question stands no other comes for it, but for one 12 s after somebody comes back from the transcript
  view. Keys, focus and another size of the window bring none.
- **The state file says nothing true of a question that has no request.** The next tool of any helper writes
  `running` over the `attention` (2 s later, measured), and the `Stop` of a turn that left helpers at work writes
  `idle`; nothing writes `attention` again. After a Yes nothing is written before the command has ended, and after a
  No nothing at all. So the hook leaves a note of its own (`.needs/<session>`), and `lib/stillasks.js` says until
  when it counts: **Claude Code's notification begins a need, and the screen only ever ends one.** The daemon looks at
  the screens of such sessions alone (`screenTick`, every 4 s, all in one `tmux`). The message box in the dialog's
  place ends it, the transcript view's `working ·` too, and another question in the same place, which is told of when
  its own note comes. Words behind an answer (Tab), the transcript view's `dialog waiting ·`, a small window and a
  shell say nothing: it goes on. A dialog that stands in a file which somebody reads begins nothing.
  Another note while a question stands is another question's, unless the same one can be seen standing there or comes
  back from the transcript view: one taller than its window cannot be told from the next by its words. The screen is
  that of the `pane` in the note; the window may show another one. An answer from the apps ends the need at once, and a
  look 8 s later or more says whether it was to this question.
  Tests: `still-asks.test.js`, `routes-still-asks.test.js`, `title-hook-needs.test.js`.
- **The word that somebody is needed can come before the dialog is drawn** (about 0.6 s). A notice that
  finds no question on the screen looks once more, `DIALOG_LATE_MS` later.
- **The title** says at its right end which of the waiting ones it is (`1 of 2`). The first number stays while
  its question stands, and the next question has the next number; the second goes up whenever another helper
  asks. Once nobody waits it begins again at 1. Two helpers may ask for the very same, so the place is a part
  of the fingerprint. Where the title leaves less than 14 columns the count is not drawn, and a question
  that is alone has none.
- **Two helpers that ask for the very same look the same where the count is not drawn**, as in a window as wide as a
  phone. A dialog that stands writes nothing at all, and when the next one takes its place not a row of a command's
  differs; only tmux's `window_activity` moves on. `lib/alike.js` says when it is the next one: at once when the
  request of the first is over while another one waits, or else 8 s after an answer, as an answer closes its dialog at
  once. While Claude Code stands still and has written nothing since, it waits up to a minute: a second key would go to
  the next question. tmux has one `window_activity` for all panes of a window; where there are more, the modification
  time of the pane's own terminal says it, in steps of 8 s. The next one has another fingerprint then, and nobody is
  told of it before: a notice would have the name of the one that was answered. What is asked anew after a look has seen
  the first one gone, with nobody else waiting for the same, keeps the old one. Tests: `alike.test.js`,
  `routes-alike.test.js`, `routes-alike-told.test.js`.
- **Who asks** stands beside the title (`· from the general-purpose agent`). In a window without room for both,
  each goes on under itself, in two columns.
- **A command** goes on in the next row with the blank before the word that had no room. It stands
  behind a margin (` │ `) when it has several lines or more than 80 columns. `lib/drawn.js` has all of it.
  **Two rows may be one line or two, and nothing on the screen says which**: a remark that ends at the edge
  over a line that begins with a blank looks like one long remark. A notice shows the rows as they are drawn,
  and which request a dialog belongs to is told by drawing that request (`isDrawnAs`), never by reading.
- **A question** loses the blank where it is broken, and that takes its column all the same.
- **An answer** goes on in the next row, too. Its label is only the beginning then, and no notice offers it: a
  permission keeps the others where a plain Yes and a No are among them, any other question has none.
- **A permission that is taller than its window** says so under its answers (`↑ 5 more lines`), over the footer.
- **A question of the model's own** stands a column in, under `Ask · <header>`, or `Ask  <header> ✔  …  Submit`
  for one of several parts. Its own rows are `Type something else` and, with boxes to tick, `Submit`; the
  last part ends in `Submit answers` / `Cancel`.
- **A plan** stands right under the row of `▔`, without a rule of its own.

### Shell mode (`!`)

Measured on Claude Code 2.1.316 (2026-11-02), in a throwaway tmux session:

- `tmux send-keys -l '!'` into the **empty** composer switches it into shell mode: the `❯` is drawn
  as `!` + NBSP, the footer reads `! for shell mode`. A bracketed paste that *starts* with `!` into
  an empty box does the same and holds the rest of the paste as the command.
- Enter runs the box as a shell command in the session's directory; the transcript gets `user`
  records with `<bash-input>` and `<bash-stdout>` / `<bash-stderr>`, and a model turn follows
  (the output is handed to Claude).
- `C-u` clears the box but keeps the mode; Backspace on the empty box leaves it. A newline in the
  box is an Enter, so a shell command is one line.
- The stdout and stderr in those records are HTML-escaped (`&amp;`, `&lt;`, `&gt;` only); the
  `<bash-input>` line is not. "(Bash completed with no output)" stands for empty output.
- Both carets (`❯` and the shell `!`) are drawn dim while Claude works (`dimColor: isLoading`), and
  the empty box often holds Claude Code's dim SUGGESTED reply. In shell mode the rest of an earlier
  command that starts with the box text (2+ characters) is drawn dim after it; Enter runs only what
  was typed. None of the dim text is in the box, so every shell-path read is an `-e` capture with the
  ghost stripped — a capture without escapes reads the suggestion as somebody's draft, which refused
  most `!` sends on appd 3.17.0. tmux `-e` truecolour cells are `38;2;R;G;B`: an SGR parser must
  skip colour operands, or the `2` reads as dim.

The send route's `shell: true` (feature 10) relies on exactly this: `sendTextToPane` types the `!` as
its own keystroke, waits for `composerShellMode` to read true, pastes the command, and the
`submitRefusal` / `enterRefusal` gates accept shell mode for that entry (`shellEntry`, `shell`). A
shell send is always a submit and never live-view typing, with or without `keys` (a key other than
`Enter` is refused). A plain message that begins with `!` is refused before anything is typed,
because the paste alone would switch the mode. Fixture: `test/fixtures/fake-claude.js` models the
mode (`HG_FAKE_CLAUDE_SHELL_OUT`, and `HG_FAKE_CLAUDE_BUSY`, `HG_FAKE_CLAUDE_SHELL_GHOST`,
`HG_FAKE_CLAUDE_TRUECOLOR` for the dim carets, the history ghost and truecolour cells). Tests:
`typing-shell-mode.test.js`, `routes-send-guards.test.js`.

### The `/model` picker in a short pane

Measured on Claude Code 2.1.316 (2026-11-05) in an 80x24 pane, the size of every session no client
has open, which includes every project member appd spawns:

- The picker draws a **window** of the list, not the list: two rows, the highlight and one
  neighbour. It opens on the session's current model (the `✔` row), so the window starts at row 2
  or 3 as readily as at row 1. Every capture fits `clamp(cursor - floor(rows / 2), 0, length - rows)`
  for the window's first row: the highlight sits on the lower row everywhere but row 1.
- The neighbour is marked `↑` when rows are hidden above it (`↑ 2.` over `❯ 3.`), `↓` when rows are
  hidden below it (`❯ 1.` over `↓ 2.`, after Down wrapped from the last row), and not at all at the
  top of the list (`  1.` over `❯ 2.`). Under the window, `… +N models` (`… +1 model`) counts the rows
  hidden below; the last row has no such line. Rows hidden above are implied only by the first
  number.
- Numbers run to two digits (`12. Opus 4.6`); `N.` takes four columns and the name column 23. A
  description too long for the pane wraps onto lines indented to its own column.
- Up and Down are cyclic: Down on the last row goes to row 1, Up on row 1 to the last.
- Under the window: the effort line, which changes with the highlighted model (`● High effort ←/→ to
  adjust`, `◐ Medium effort (default) …`, `○ Effort not supported for Haiku 4.5`), `Use /fast to turn
  on Fast mode (…)`, and the footer `Enter to set as default · s to use this session only · Esc to
  cancel`. Escape closes the picker cleanly. Enter would rewrite the host default and is never
  pressed.

Why it matters: `parseModelPicker` wanted the rows numbered from 1 with nothing but a caret before
the number. A window opened on row 2 or 3 read as no picker at all, the ladder returned "the model
picker never appeared" without pressing anything, and the picker stayed open. Four project sessions
sat behind an open `/model` picker for a week (2026-10-29 to 11-05): every message the apps sent
queued behind it as a dialog (`blockedBy: modal`) until somebody pressed Escape on the Screen tab,
and one of those Claude Code processes burned two cores the whole time. A window that did start at
row 1 parsed, but the row to set was hidden under `… +N models`, so the move never happened.

What the daemon does now:

- `parseModelPicker` reads the window: `↑`/`↓` where the caret goes, a contiguous run that need not
  start at 1, wrapped description lines skipped. It returns the rows as before, with two
  non-enumerable counts: `more` (rows hidden below) and `total` (the list's length). A run that does
  not start at 1 is believed only with the picker's footer at the bottom of the pane.
- `modelPickerShown` is the one test that licenses an Escape: the `Select model` heading and the
  `Esc to cancel` footer, the footer among the last three non-blank lines, no rule between them. The
  same lines quoted in an answer have the composer, which opens with a rule, under them.
- The ladder walks to the first row of the family, which is the newest (the list is newest first):
  a window that does not show row 1 is walked up to row 1 first, then down. After every key it
  waits for the highlight to move before choosing the next one. On a pane that redraws late, a
  fixed pause read old frames and `s` set a row the pane had not shown.
- No exit after `/model` leaves a picker open. A picker on screen that cannot be read is closed
  with Escape; one that has not opened after `PICKER_WAIT_MS` (8 s) is watched `PICKER_LATE_MS`
  (10 s) longer and closed if it comes; every failure path's Escape is followed by another look, and
  another Escape while the picker is still on screen (not measured, but Escape on `Switch model?` may
  well go back to the picker, as its "No, go back" row does). A pane that does not show the picker gets no key at all:
  Escape on a busy Claude interrupts the turn, and on a dialog it answers it.

Fixtures: `model-picker-window-80x24.txt` and `model-picker-window-frames-80.txt` (captured),
`model-picker-window-wrapped-80.txt` (assembled from the lines quoted from the live wedge). The
stub picker draws the layout with `HG_STUB_WINDOW=<rows>` and opens late with `HG_STUB_LATE_MS`;
`test/fixtures/picker-frame.js` is the one drawer both it and the in-process tests use. Tests:
`pane.test.js`, `pane-fixtures.test.js`, `ladder-picker-window.test.js`,
`routes-ladder-window.test.js`.

The context window, model and effort come from the status-line record (see
[The status line](#the-status-line)) wherever one exists; the `parseStatusLine` scrape is the
fallback for a server whose `statusLine` was not installed by `setup.sh` but prints the shape above.

## Fragility checklist

Run this whenever Claude Code updates on a server you develop against. Most items are places
where Huginn reads the TUI's shape; when Claude Code redraws one, it fails silently. Tests run
from `server/appd` with `node --test test/<file>`; the whole suite is `node --test` there (see
[testing.md](testing.md)).

1. **Prompt detection** (`detectNumberedPrompt`): the option-row regex, the `❯` caret anchored
   at the line start, the `[ ]`/`[✔]` checkboxes, a footer of at most 4 unrecognised lines, 2 to
   9 options numbered contiguously from 1 with exactly one caret, the stop at option 1 that keeps
   a numbered plan body out, and the `☐ ☑ ☒ ←` tab-strip headers. Tests: `pane.test.js`,
   `pane-fixtures.test.js`, `ask.test.js`. How it breaks rows, its titles and the questions without
   numbers are listed under [Questions as Claude Code 2.1.355 draws them](#questions-as-claude-code-21355-draws-them):
   capture each kind anew at 80 and at 46 columns, and compare. Tests: `asks-2-1-355.test.js`,
   `drawn-rows.test.js`.
2. **Spinner glyphs** (`SPINNER_RE`): must match the running spinner and must not match the
   progress-row glyphs `◯ ◐ ◑ ◒ ◓ ⧉`, or a workflow row under a plan approval reads as chrome and
   the prompt is discarded. Test: `pane-fixtures.test.js` (`plan-approval-with-task-80.txt`).
3. **Mode hint** (`MODE_HINT_RE`, `⏵ ⏴ ⏸ ⏹ ▶`) and the multi-word mode parse in
   `parseStatusLine` (`accept edits on` has no "mode"). Test: `pane-fixtures.test.js`.
4. **Status line** (`parseStatusLine`): the `[<session>] <model> · …` contract. If you change the
   status line you draw, change the parser with it.
5. **Spinner and progress rows** (`parseSpinner`, `parseStatusExtras`): the spinner glyph class,
   the `N/M agents done` phrasing, and the durable/transient row split. The Kotlin side re-parses
   `N/M agents done` in `TranscriptGroups.plannedAgents` (`mobile/core`). Tests: `pane.test.js`,
   `PlannedAgentsTest.kt`.
6. **Chrome markers** used by `previewLines` and the prompt detector's chrome test: `❯`, `⏵⏵`,
   the `[name]` bracket.
7. **The composer and the send queue** (`lib/typing.js`): the empty and typed caret lines
   (`CARET_EMPTY_RE`, `CARET_TYPED_RE`) within the bottom 20 lines, paste-settled detection, and
   bracketed paste. Nothing is typed into the pane of a Claude Code that has just been started before
   its box is drawn (2.1.355: 0.36 to 0.52 s after the start), for eight seconds at most
   (`boxOfStart`): what it has not read is run by the shell if that start ends again. It waits for that
   at the head of the queue (`pumpQueue`, `blockedBy: "starting"`), where it can be deleted or reworded.
   After that wait, which a question ends, too (folder trust, the list of `--resume`), the queue looks at
   the pane again before it types, and holds the message for the question; also for one that has come up
   between that look and the one before the first key (`dialogAsks`). It counts as starting while the
   cursor is at the start of a row under the last one, as the Enter at the shell's prompt left it
   (`asEnterLeftItMs`), or the terminal still echoes (`startingIn`, which asks `stty`; 2.1.355 turns that
   off after 0.03 to 0.17 s, and on again while an editor with a window of its own is open). At the start
   of any other row, or out of sight, the cursor counts until 30 s after the start, or 5 s when a box is
   there: a shell goes on like that in the last frame of a Claude Code that was killed, and 2.1.355 puts
   it out of sight up to 0.04 s before it draws anything. Over one that was typed at a shell's prompt, a
   box is an earlier run's when the cursor is at the start of a row, or in sight and not in it
   (`liveBox`); what the pane itself was made to run has none over it. So on every screen that takes a
   message, a new version has to hide the cursor, and somewhere else, or, with
   `CLAUDE_CODE_ACCESSIBILITY`, have it in its box. With the cursor in sight under everything else a
   message waits: under a box until 5 s after such a start, or 30 s with a row there that begins at the
   edge or names `claude`, and with no box, as under `/fast`, `/effort` and `/mobile` then, for as long
   as that is up (the cursor is in the pane's last row, where one of them fills it). It is refused after
   eight seconds.
   Where only a shell is left in the pane it is refused at once: before the queue holds it for a
   question (`shellAlone`), as the last frame of one that was killed asks nothing any more, before the
   first key, before the paste and before the Enter. The processes tell that, and not the prompt, which
   may look like Claude Code's (`onlyShell`): a shell of `runtime.js`'s list is in front and takes its
   commands from the terminal, and neither a Claude Code nor another program reads there. Any other
   program in front gets the message, and the shell runs what that does not read. One that the login
   shell's start files run after Claude Code has ended cannot be told from one that was typed there. What
   is behind `ssh`, in a container or in a tmux inside the pane cannot be told, either, and is judged by
   its prompt alone (`submitRefusal`).
   A session brought back on its conversation shows nothing at all while it reads that, for minutes when
   it is long. `resumestart.js` holds its messages (`blockedBy: "starting"`) until its box is drawn, 3 to
   10 minutes by the size of the conversation; a question holds them as `modal` and does not count as the
   box. What the pane draws and no reading knows, as another caret would be, ends the hold after 15 s.
   When the time is over with nothing drawn, a waiting message is refused once, and later ones go by the
   rules above. Tests: `resumestart.test.js`, `review-resume-hold.test.js`, `resume-hold-ways-out.test.js`.
   Tests: `typing.test.js` (it sweeps every fixture and asserts each still reads as a dialog),
   `routes-typing.test.js`, `routes-paste-delivery.test.js`, `routes-paste-settle.test.js`,
   `paste-echo.test.js`, `bare-shell.test.js`, `routes-paste-echo.test.js`,
   `routes-queue-boundary.test.js`.
8. **Turn-boundary records** (`isBoundaryRecord`): `system`/`turn_duration`,
   `isApiErrorMessage`, `stop_reason: "end_turn"`. A change here holds every queued message until
   it times out. Tests: `typing.test.js`, `routes-queue-boundary.test.js`.
9. **Sign-in wording** (`extractLoginUrl`, `loginPaneState`): `Paste code here`,
   `Login successful` and the other success phrases. Test: `pane.test.js`.
10. **`/answer` key sequences**: a single answer is the digit alone, which the selector answers
    on; an `Enter` follows only when a look after the digit shows it merely moved the caret onto
    an input row (`No, keep planning`, `Type something.`). A multi-select answer toggles digits
    (120 ms apart), presses `Right` for the review tab, waits 250 ms, then `Enter`. The trust
    dialog and a permission without numbers are answered with arrow keys. No key goes in before the
    dialog has stood for 400 ms: 2.1.355 takes none in its first 200. Tests: `pane.test.js`
    (`multiToggleDigits`), `routes-permhook.test.js`, `routes-answer.test.js`,
    `routes-answer-keystrokes.test.js`, `routes-asks-2-1-355.test.js`.
11. **Injected-text list** (`machineText`). Test: `transcript.test.js`.
12. **Bash wrapper argv** (`lib/tasks.js`): the `~/.claude/shell-snapshots` source plus
    `eval '…'` shape. Test: `tasks.test.js`.
13. **Model discovery** (`lib/models.js`): model ids as literal strings in the executable, and
    the global npm install path. Check `GET /v1/models` on a running daemon.
14. **The `/model` picker** (`parseModelPicker`, `modelPickerShown`), the ladder's only in-session
    lever. Load-bearing copy: the `Select model` heading (the gate that stops a numbered list in an
    answer from being walked with arrow keys), the footer ending `Esc to cancel` (the only thing
    that licenses an Escape, and what a window not starting at row 1 is believed by), the row
    labels, matched by family name because row numbers shift as models come and go, the list's
    newest-first order, and the `✔`/`❯` glyphs for the current model and the highlight. In a short
    pane also the window (see [The `/model` picker in a short pane](#the-model-picker-in-a-short-pane)):
    the `↑`/`↓` neighbour marks, the `… +N models` count, wrapped description lines, and Up/Down
    wrapping round the list. Then the `s` key ("use this session only"), the optional
    `Switch model?` dialog with its `❯ 1. Yes, switch to <model>` row, and the confirmation line
    `Set model to <model> … for this session only`. If any of these change, the ladder stops moving
    sessions, and the symptom is `delivery_unconfirmed` in `GET /v1/headroom`, not an error. A
    picker the ladder leaves OPEN shows instead as every send to that session held as `modal`;
    check an 80x24 pane, not only a tall one. Tests: `pane.test.js`, `pane-fixtures.test.js`
    (`model-picker-80.txt`, `model-picker-v2-80.txt`, `model-picker-window-*.txt`,
    `switch-model-confirm-80.txt`), `ladder-picker-window.test.js`, `routes-ladder-window.test.js`,
    `routes-headroom.test.js`. **2.1.355 (2026-12-22):** every footer it draws is lowercase
    (`… · enter to save · esc to cancel`), the list ends in a `▸ More models` row instead of
    `… +N models`, and at 80x24 the whole top list shows (no window). The footer test is
    case-blind since appd 3.30.11; `cc-update-apply.sh` rolled 2.1.355 back on 3.30.10 because
    of it. Fixtures `model-picker-v3-80.txt`, `switch-model-confirm-v2-80.txt`, test
    `claude-code-2-1-355.test.js`.
15. **The trust dialog** (`detectTrustDialog`): its two row labels (`No, exit`,
    `Yes, I trust this folder`), its question text and the `Enter to confirm` footer. Test:
    `pane-fixtures.test.js` (`trust-dialog-unnumbered-80.txt`). 2.1.355 asks `Trust this folder?`
    and lowercases the footer (`trust-dialog-v3-80.txt`); both questions are accepted.
16. **The usage-credits consent dialog** (`consentRecommended`). Its fixture
    `fable-consent-80.txt` is assembled from the dialog's known wording, not captured from a live
    session; replace it with a real capture the first time you see the dialog. The transcript side
    (the 429 record and the `out of usage credits` text) is real. Tests: `pane.test.js`,
    `routes-headroom.test.js`, `headroom.test.js`, `transcript.test.js`.
17. **Hook roster and payloads**: the event names in the hook table above and the input fields
    listed under [Stable interfaces](#stable-interfaces). A renamed event or field drops a sidecar
    back to the pane-only path without an error; a renamed `permission_suggestions` costs the
    "Always allow" button, a lost `PostToolUseFailure` leaves a failed tool's request listed until
    the hook's deadline. Tests: `install-hooks.test.js`, `hook-gate.test.js`,
    `permission-hook-script.test.js`, `permhook.test.js`, `routes-permhook.test.js`,
    `questions.test.js`, `routes-questions.test.js`, `scripts/test-claude-title.sh` (cases P1 to P6).
18. **Permission-hook behaviour**: that the dialog and the hook still race, that a keyboard
    answer still leaves the hook waiting, that an `allow` with `updatedInput.answers` still
    resolves an `AskUserQuestion` (arrays for a multi-select), that `updatedPermissions` still
    applies, that `ExitPlanMode` still ignores `allow` and still honours `deny` + `message`, that
    the plan dialog's feedback row still takes typed text, and that `-p` runs still wait on the
    hook. These are behaviours, not shapes; verify them on a throwaway session. Payload fixtures:
    `bash-permission.hook.json`, `exitplanmode-2.1.306.hook.json`, `posttoolusefailure-read.hook.json`,
    `ask-3q-preview.input.json`.
19. **The title hook's process tree**: the nested-claude guard and the tmux-variable recovery.
    Test: `scripts/test-claude-title.sh`, which must run inside a tmux pane (it skips otherwise).
20. **Device argv**: `cd server/appd && HUGINN_DEVICE_BIN=<path to huginn> node --test
    test/device-policy-cases.test.js` runs the shared policy matrix against the Go runner's
    `huginn device print-argv`.
21. **Compaction, hand-back and paste shapes** (see the notes under
    [Files Huginn reads](#files-huginn-reads)): the `isCompactSummary` record, the idle-compaction
    hook order, the `<agent-message>` hand-back frame and indent, and the `<pasted_content>` tags.
    A change draws the summary or a report as something the person typed, or leaves an idle
    session reading as working. Tests: `transcript.test.js`, `peer-transcript.test.js`,
    `typing.test.js`, `sessiongraph.test.js`, `scripts/test-claude-title.sh` (cases 8 to 10), and
    `WrappedTextTest.kt`.
22. **The status-line JSON** (`lib/statusline.js`): the keys listed under
    [The status line](#the-status-line), in particular `context_window.used_percentage` and
    `current_usage`, `model.display_name`, `effort.level`, `fast_mode`, `rate_limits.*.resets_at`
    in seconds, and `session_id` (the record is matched against the state file's). A renamed key
    empties the context card on every session with no error; a status line Claude Code stops
    running leaves every `.status` file to go stale. Also the shell contract of `huginn-statusline`
    itself: JSON on stdin, `statusLine.command` run through a shell (which is what lets the previous
    command ride as an argument after `--`), and the pane's redraw on every write. Tests:
    `statusline.test.js`, `statusline-script.test.js`, `routes-context-fast.test.js`,
    `scripts/test-home-writes.sh`.
23. **The `/context` record** (`lib/contextusage.js`): `system`/`local_command` with the table in
    `<local-command-stdout>`, the `Context Usage` heading, the `N/M tokens (P%)` header, the
    glyphs `⛁ ⛀ ⛶ ⛝` in front of the category rows, the category names (mapped to ids in
    `CATEGORY_IDS`; an unknown name is slugged), `Auto-compact window:`, the `MCP tools` /
    `Loaded` / `Available` and `Skills` lists with `├`/`└` rows, and the `k`/`m` suffixes. A
    redrawn table answers `GET /context` with `breakdown: null` or missing categories, silently;
    a change of record type draws the table into the conversation again. Tests:
    `contextusage.test.js`, `transcript.test.js`, `routes-context-fast.test.js`.
24. **Fast mode** (`fastModeUnavailable`, the `/fast on|off` record): the four sentences above,
    and that `/fast` is recorded as `user` command tags like `/effort`. Its fixture
    `fast-mode-unavailable-80.txt` is assembled from the known wording, not captured; replace it
    with a real capture the first time a `/fast on` is refused on a live session. The `--settings
    '{"fastMode":…}'` flag on a chat run, and `fastModePerSessionOptIn`, are behaviours: verify on
    a throwaway session that a `/fast on` in one session leaves another alone. Tests:
    `statusline.test.js`, `transcript.test.js`, `routes-context-fast.test.js`.
25. **`/exit` and the relaunch** (`cycleSession`, `quitClaude`): that `/exit` typed at the
    composer still quits the process at once when nothing runs in the background, that over
    background work it still draws the `Background work is running` selector with `Exit and stop
    tasks` highlighted and `Stay` as its last row and Esc as `Stay` (`lib/pane.js exitDialog`; a
    reworded or unnumbered prompt would be backed out of as nothing and left on the pane, holding
    every later restart as `dialog`), that the mode hint still counts the background work as
    `N shell[s], N monitor[s], N agent[s]` (`parseBackgroundHint`; a Monitor counted nowhere else
    means `/exit` meets that prompt every time), that `--resume <id>` still takes the conversation
    back in the same working directory, that the process in the pane is still found by the names
    under [What a session loads at start](#what-a-session-loads-at-start-and-the-runtime-generation)
    (comm `claude`, `claude.exe`, `claude-code/cli.js`), and that the generation's inputs are
    still what a session loads at start — a new per-session file Claude Code reads at launch
    belongs in `lib/runtime.js`. Tests: `runtime.test.js`, `pane-background-exit.test.js`,
    `routes-restart.test.js`, `routes-restart-sweep.test.js` (a stand-in `claude` that quits on
    `/exit`, or draws the prompt, or ignores the command, and records its argv:
    `test/fixtures/fake-claude.js`). **2.1.355 (measured 2026-12-22):** the hint row always ends
    in `← 1 agent` (the agent switcher; counted as work it held every restart), a running
    background subagent shows as `↓ to manage` and an agent panel under the hint, not as a count,
    and the `/exit` prompt over work is unchanged but for its lowercase footer
    (`exit-background-work-v2-80.txt`). A resume with no `--model` still comes back on the model
    of the conversation's last reply, not the settings file's `model`; `--name`, `--effort`,
    `--autocompact` and `--append-system-prompt-file` are still taken on a resume.
    **The menu the typed `/exit` opens** (appd 3.30.12; 2.1.322 and 2.1.355 alike): the inline
    renderer (most long-running sessions, `CLAUDE_CODE_DISABLE_ALTERNATE_SCREEN=1` in a throwaway)
    draws Claude Code's slash-command menu UNDER the box, taking the mode hint's rows, and its
    highlighted `  ❯ /exit   Exit the CLI` row is a dialog's to `dialogUnderBox`. Until 3.30.12 every
    restart held there with `/exit` left in the box. The fullscreen renderer (`"tui": "fullscreen"`)
    draws it above the box, where it never mattered. Enter on the menu runs the highlighted row,
    `/exit` itself. The quit's reads AFTER it types `/exit` blank exactly that menu
    (`typing.withoutSlashMenu`: its look's two through `enterAfterLook`'s `menuOf`, the clear's,
    and awaitQuit's): the lowest head row only, the box exactly `/exit` over it, every later row a
    command row or wrapped line in the head's description column, no caret, option or footer text.
    C-u with the menu up clears the box (checked on both versions, `exit-inline-cleared-*`). Every
    other Enter reads the pane as before, so a bare command a client or appd types (the apps'
    `/context` refresh, the ladder's `/model`) can still be held by it. ⚠ **An `/exit` left in the
    box between polls stays there:** the queue holds a job while the box holds anything
    (`typing.jobHold`, and the menu reads `modal` to its gate), so no later attempt runs; the reads
    before the typing (restartHold, quitClaude's first, submitExit's first) are as they were.
    **A late draw:** on a loaded host the typed `/exit` can be drawn after the look's capture; an
    empty box (or a part of `/exit`) before any read showed it is looked at again in the same
    attempt (20 more whole looks, 250 ms apart), then held as a draft as before; an `/exit` drawn
    after that still stays in the box. Once a look read it absent, a later lost read, dialog or
    failed Enter forgets it (`left` false) unless a read showed it. The window where a person who
    erased the restart's `/exit` and typed exactly `/exit` themselves (at once or a character a
    look) gets the Enter widens from the 150 ms beat to those looks (an attached terminal already
    holds a restart unless forced; the apps' keys queue behind the job). Not handled: a part of
    `/exit` drawn with its own menu under it (inline) reads as a dialog, as in 3.30.11.
    **The exit frame** (appd 3.30.13; measured on both versions at 80x24 and 100x32, with a full
    settings file and its hooks on): after the Enter, the inline view keeps its last frame (the box and the menu) and
    Claude Code prints `Resume this session with:` and the `claude … --resume <id>` line under it,
    from about 0.1 s until the shell's prompt half a second later. The menu is no longer one
    `withoutSlashMenu` takes (those rows end it), so read as it is the screen is a dialog: 3.30.12's
    awaitQuit held its restart there while the `/exit` ran, and the session was left at its shell,
    never relaunched (every inline restart; the stand-in exited at once, so no test saw it).
    `typing.exitLinesShown` names that screen only when the two lines are the last thing on it: at
    most five rows that are not blank under `Resume this session with:` (the command over up to
    four, a shell prompt), the first `claude `, `--resume` in them, no caret, option, footer or
    trust row. It cannot tell a wrapped command row from plain text, so a one-row command with up
    to four rows of plain text under it passes too (with one or two such rows the dead frame still
    reads as a dialog); what keeps a real dialog out is that every dialog Claude Code draws has a
    caret, numbered option, footer or trust row, all refused, while plain rows under the command
    come from the exit itself (a shell's prompt). awaitQuit reads no dialog there. Any other
    screen that reads as a dialog is waited out once (up to 2 x `QUIT_LOOK_MS` with no read, then
    a fresh look), so an exit drawn some other way that ends within that second is an exit. The
    binary also carries other resume hints (an environment-variable one, a cloud one), never
    captured: one whose first row is not `claude …` is refused and is covered only if the process
    ends within that wait; one printed under a `claude … --resume` row passes as exit lines. A
    real dialog is held at the second look, about a second later than before, or at the quit's
    deadline when that comes first. Fullscreen leaves its screen first and shows only the two
    lines, which never read as a dialog. ⚠ **An exit that prints its lines and then never ends:**
    with the dead frame's box within `composerDrawn`'s 20-row look-back it is held as a dialog on
    the second attempt's first read (nothing typed, no signal; the journal says `still running
    with its prompt back; trying /exit once more`, then `a dialog is on screen`, neither of which
    describes the screen); when the menu's highlighted row sits more than 20 rows above the
    screen's last row that is not blank (with the captured content, from 31 rows at 80 columns or
    35 at 100; a fuller screen keeps it near the bottom at any height) the box is out of reach, so
    the process gets the SIGTERM any quit whose prompt is gone gets. ⚠ **A held
    quit whose process ends later still leaves the session at its shell:** the queue's
    `typing.jobHold` reads the dead frame's box and menu as a draft, so no later attempt runs
    until the 10-minute drop (unchanged; this release makes that hold rarer). Fixtures
    `slash-menu/exit-*-exiting-*`; the world's `exiting` stand-in (tests 6, 6b, G8, G9; 5H holds the permission question at the second look) and the
    restart route's `exitlines` session (`HG_FAKE_CLAUDE_EXIT_LINES_MS`, which passes through
    either way past the frame). Fixtures `slash-menu/`, tests
    `quit-slash-menu.test.js`, `quit-slash-menu-world.test.js` (the quit path lifted, on the real
    inline captures) and the restart route's `slashmenu` session (`HG_FAKE_CLAUDE_SLASH_MENU`,
    `<argv>.menu`). On `resume`, the effort is the model's `modelSettings` entry in
    the settings file, not a level typed earlier; `/effort max` is session-only, any lower level is
    saved to that model's entry for every session.
    **The side question** (`lib/sidequestion.js`) is drawn inline with a lowercase footer
    (`c to copy · f to fork · esc to close`) and a rule carrying the session's name between the
    `/btw` echo and the questions (`btw/inline-answered-v3-80x24.txt`); the box's top rule carries
    the session's name on every named session, which `previewLines` and `overlayGone` now read.
    **A new dialog:** `Teach auto mode about your environment?` (`1. Yes` / `2. Not now` /
    `3. Don't show again`) comes up after a turn in auto mode on a session that sees no auto-mode
    entries (seen with `--setting-sources ''`; not seen with this host's settings). Its Yes starts
    a setup that offers to scan shell history and other repositories; appd reads it as a question
    and must never answer it on its own.
26. **`--autocompact` on project sessions** (`claudeLaunchCommand`, `runtimeLib.takesAutocompact`):
    that the flag still takes a token count from 100k to 1M, still reaches the session's
    subagents, still needs passing again on a `--resume`, that `/compact` typed at an idle
    composer still writes a `compact_boundary` system record (`awaitCompaction`; without it a
    re-role waits its full three minutes), and that the status-line JSON still reports the model's
    window under a ceiling (`effectiveContext`; if Claude Code starts reporting the ceiling itself
    the division is a no-op, since a ceiling at or over the reported window is left alone). A
    flag the CLI stops taking makes every project session exit at launch. Tests:
    `routes-projects-context.test.js`, `project-restore.test.js`, `lost-restore-ceiling.test.js`,
    `lost-restore-adopted-ceiling.test.js`, `routes-restart.test.js`,
    `routes-projects-reopen-ceiling.test.js`, `statusline-effective.test.js`, `statusline.test.js`,
    `statusline-ceiling-stale.test.js`, `runtime.test.js`, `projects.test.js`.
27. **The account question** (`accountDialogUp`, `detectAccountDialog`): since 2.1.339 a session
    started with one login asks before it goes on with another, `This session belongs to another
    account`, under a border of `▔`: four rows (`Exit Claude Code`, `Change login`,
    `Copy to … and continue`, `Continue, and don't ask again for … → …`), one caret, the footer
    `enter to confirm · esc to exit`. Enter on the first row and Escape both end the session, so a
    layout this no longer reads costs a session its next message and its process: a message is held
    while that footer is the last thing on the pane, and the question is offered only when it is
    whole. "Change login" opens a sign-in. Not captured yet: the question when it opens a resumed
    session, in a short pane, with the caret on another row, and its sign-in.
    **Any question whose title or rows say "exit"** (this one, the folder trust one, `/exit`'s own over
    background work or in a worktree) can leave about half a second with nothing on the pane to tell by,
    and then the login shell, which runs what was typed meanwhile. So after one (`exitQuestionUp`), and
    once Claude Code's exit lines show, a message waits until the prompt box is back (`promptSettling`):
    it has stood there for 2 s, or for 10 s where it might be an earlier run's
    (`typing.promptBackAfterMs`), and a Claude Code reads what is typed into the pane (`paneReader`,
    from `/proc`: known by its name, in front on its terminal, and with one to read from; a script is a
    shell, whatever it is called). Another program (`ssh`,
    `docker exec`, a wrapper with a name of its own) may be a shell that nobody listed. It counts only if
    it is the very one that asked, which is noted while the question is up (`noteAsker`), or once the exit
    lines were seen, which stay under every box from before them; and then only a box with nothing but
    indented rows under it does. The question takes the live box's place, so one that stood above it is an
    earlier run's (`typing.oldBoxOver`) and says nothing there: with anything new under it, that may be a
    shell's prompt. A pane's login shell is known by the `SHELL` tmux gave it. A shell's prompt ends the
    wait too, and the message is refused by name there. Other rows end like one, a banner's `#####` as
    that shell starts or the last words of the conversation, so it takes the cursor behind it
    (`typing.atShellPrompt`); under any other the message at hand is refused, and the wait goes on. The
    apps' looks at the pane count too, so it is mostly over before the next message. With no box in ten
    minutes the message is given back as an error, and only those sent after that, until the next such
    question, are typed into a prompt box this no longer reads. The
    sign-in's field is known by its `Paste code here` row. An answer given with arrow keys that gave up
    waiting for the caret leaves its arrow on the way: the next answer waits for that one first
    (`arrowOwed`), unless a look at the pane has shown it arrived.
    Tests: `account-dialog.test.js`, `routes-account-dialog.test.js`, `exit-wait-*.test.js`.
28. **The stop before that question** (`lib/accountstop.js`, `lib/accountswitch.js`): in the
    transcript of a session that was refused, the record's `apiError` and the opening of its text
    (above, under "Files Huginn reads"); the `session-owner` record with `accountUuid` and `via`;
    `version` in `~/.claude/sessions/<pid>.json`; and the keys of `approvedAccountMoves` in
    `~/.claude.json`, `<kind>:<account>:<organization>><kind>:<account>:<organization>`. The file
    names people's addresses: look at the keys only. Without the first the stop goes unseen;
    without the second or third the notice of a switch counts sessions that "may" stop instead of
    naming those that will, and without the second the daemon restarts such a session after an update
    (`hasToChoose`), which then asks; without the last it names some that go on, as it does one for which
    that was chosen alone: such a choice is written nowhere. A pair that turns up among those keys is taken
    for a person's answer, and sends the other sessions on that stopped over it (`lookForAnswer`,
    `lib/accountgoon.js`; "One answer sets the others going" in the API reference). In 2.1.355 the one
    text about saving a pair is of that question, and `--allow-account-switch` (item 29) is described
    as good for its own run only. If anything else came to write one, sessions would go on that nobody
    answered for: look at this when the format moves. The organization counts for Claude Code and not
    here, where a session's own is not known, so one from another organization asks all the same.
    What sends them on is typed with nobody watching, so it is typed only where Claude Code is known to
    read it (`claudeAtPrompt`, `typeIntoClaude`). Who reads is told by the processes (`claudeReads`):
    Claude Code is taken for it by its program (`lib/runtime.js looksLikeClaude`), and nothing else may read
    the pane's terminal beside it. Where in Claude Code the keys go is told by the picture: the box between
    its rules with nothing in it but dim words, no `!` in front, no question, and not the dim
    `Message @<name>…` of a subagent's box, which looks the same otherwise. Which conversation it has
    open is told by its own list, `sessions/<pid>.json`, as long as the row there has no `parkedJobId`. If
    those words change, a message could go to a subagent, and if that field does, to another conversation
    that somebody has opened in the same pane; if the box, the program's path or that list does, nobody
    is sent on, and the sessions stay shown as stopped.
    Read from 2.1.355. Not known:
    whether the question itself makes a `Notification`, or whether the message that brings it up is
    in the transcript while it stands. So the pane is looked at (`accountWait`): from the message
    after a stop to its first answer, and after a switch in every session that has the choice to make
    (`accountChoice`, made by `lookAtRunning` from the same three facts, and by `openedAgain` for a
    conversation brought back since), when it has drawn something
    and Claude is not in the middle of a turn. An answer after the switch does not end that by
    itself: a session was seen to work on for forty minutes, on the login it held in memory. A question
    that is still up when the session's own account is in use again is over once the prompt box is in its
    place (`typing.promptBackAfterMs`); with a box this no longer reads, once Claude answers.
    Tests: `account-stop.test.js`, `routes-account-stop.test.js`, `alert-account-stop.test.js`,
    `routes-account-stop-notice.test.js`, `account-switch-notice.test.js`,
    `routes-account-switch-notice.test.js`, `routes-account-choice.test.js`,
    `routes-account-opened-again.test.js`, `routes-account-sweep.test.js`, `resume-account-choice.test.js`,
    `account-go-on.test.js`, `routes-account-go-on.test.js`, `alert-account-go-on.test.js`.
29. **The apps' chats after an account switch.** A headless `claude -p --resume` does not ask: since
    2.1.341 it stops before it sends anything, unless `--allow-account-switch` is passed, an option on
    which an older one ends at once. So a chat's turn passes it where it resumes and the version is
    known to take it (`takesAccountSwitch`); the one-shots never resume, and a device builds its own
    command line without it. The stop is told by what it says: a result event with `is_error` whose
    `errors` (or, without one, stderr) name that option or say that the run `would send its history
    using` another sign-in, and in the middle of a run the text of item 28 on an event with
    `is_api_error_message` (`refusesRun`). Those words name the accounts, and their advice is for a
    terminal, so the chat says it in its own (`noteRefused`). All this is from the release notes and
    the program's text, with the shape of the event from another resume that could not begin (2.1.355):
    the stop itself is still being rolled out, and could not be brought about. Tests:
    `chat-account-switch.test.js`, `routes-chat-account-switch.test.js`.

### Capturing a new fixture

Pane fixtures under `server/appd/test/fixtures/prompts/` are real `tmux capture-pane -p -e`
output; do not edit them by hand. Capture from a throwaway session on its own tmux socket, so
nothing touches your real sessions, and name the file after the shape and the width:

```bash
tmux -L huginn-capture new-session -d -s cap -x 80 -y 24 "claude --setting-sources ''"
# drive the session to the dialog you need, then:
tmux -L huginn-capture capture-pane -p -e -t '=cap:' > server/appd/test/fixtures/prompts/<shape>-80.txt
tmux -L huginn-capture kill-server
```

`--setting-sources ''` keeps your own settings and Huginn's hooks out of the throwaway session.
Check the capture contains the dialog before you commit it.

## Stable interfaces

These are structured, and Huginn builds on them freely:

- **Hook input** (JSON on stdin): `hook_event_name`, `session_id`, `transcript_path`, `cwd`,
  `permission_mode`, `notification_type`, `tool_name`, `tool_input`; for `PermissionRequest`
  also `permission_suggestions`, `agent_id`, `agent_type`, `mcp_server`; for `PostToolUse`,
  `PostToolUseFailure` and `PermissionDenied` also `tool_use_id`; for `PostModelSwitch` also
  `from_model`, `to_model`, `requested_model`, `source`.
- **Hook output**: the `PermissionRequest` decision objects above (`allow` with `updatedInput`
  and `updatedPermissions`, `deny` with `message` and `interrupt`).
- **Huginn's own files** under `/run/huginn-claude-state/`, whose schema Huginn defines.
- **Transcript JSONL** record and block types listed above.
- **`--output-format stream-json`** events: `system`/`init`, `stream_event`, `assistant`,
  `result`.
- **The status-line JSON** on `statusLine.command`'s stdin: the keys under
  [The status line](#the-status-line).
- **CLI flags in use**: `-p`, `--output-format`, `--verbose`, `--include-partial-messages`,
  `--model`, `--effort`, `--settings`, `--resume`, `--name`, `--append-system-prompt`,
  `--append-system-prompt-file`, `--allowedTools`, `--disallowedTools`, `--setting-sources`,
  `--strict-mcp-config`, `--no-session-persistence`, `--tools`, `--max-turns`; the subcommands
  `auth status`, `auth login`, `auth logout`; `--version`.
- **Settings keys**: `hooks`, `statusLine`, `fastMode`, `fastModePerSessionOptIn`,
  `feedbackSurveyRate`, `feedbackDrafts`, `env`.

## What Huginn deliberately does not use

- **The Agent SDK inside the daemon.** `huginn-appd` is a zero-dependency daemon running as root;
  an SDK would add a dependency update cycle to the most privileged component.
- **stream-json for interactive sessions.** It exists only for `-p` children. The transcript JSONL
  is the only history an interactive session has.
- **Checkpoints and `/rewind`, and preview features.** No client surface consumes them, and
  adopting preview features would bring TUI-scrape-style churn into the structured interfaces.

## Related

- [architecture.md](architecture.md): where the daemon, the hooks and the clients sit.
- [testing.md](testing.md): running the suites and the count floors.
- [../reference/server-config.md](../reference/server-config.md): `HUGINN_APPD_PERSONA_FILE`,
  `HUGINN_APPD_EXTRA_TOOLS` and the other daemon settings.
