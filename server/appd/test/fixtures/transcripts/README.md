# Transcript fixtures

`limit-429.jsonl` — the last six records of a real session that ran out of
headroom (`~/.claude/projects/-root-projects-app/6304067d-…jsonl`, 2026-08-31, CLI
2.1.227), ending on the record the daemon keys auto-resume off:

```json
{"type":"assistant", …, "message":{"model":"<synthetic>","content":[{"type":"text",
 "text":"You've hit your session limit · resets 3:10am (America/Los_Angeles)"}]},
 "error":"rate_limit","isApiErrorMessage":true,"apiErrorStatus":429}
```

Three things about it are load-bearing and none is obvious enough to invent:
the stall is an **ordinary assistant record**, not an error record type; its
`message.model` is `<synthetic>` because the CLI wrote the text, not a model;
and the five records before it are a perfectly normal turn, so "the session
stopped" is visible ONLY in those three fields.

Scrubbed: thinking signatures emptied, IPs replaced, `sessionId`/`requestId`
replaced, the turn's prompt, command and output replaced with neutral ones. The 429 record's own flags and text are
verbatim.

---

`skill-invocation.jsonl` — two real skill loads, the shape behind "when huginn
calls a skill, the skill is being printed in the session chat tab as a message
from the user". Records 1–6 are
`~/.claude/projects/-root-projects-app/14a27e99-…jsonl` lines 5, 16, 17, 18, 19, 22
(a **project** skill, invoked with args); records 7–10 are
`~/.claude/projects/-root-projects-app/68099091-…jsonl` lines 3589, 3591, 3592, 3593
(a **bundled** skill, no args). Both 2026-09, CLI 2.1.258.

One invocation is four records:

```json
{"type":"assistant", …,"content":[{"type":"tool_use","id":"toolu_018u…","name":"Skill",
 "input":{"skill":"incident-triage","args":"monitor-down alerts …"}}]}
{"type":"user", …,"content":[{"type":"tool_result","tool_use_id":"toolu_018u…",
 "content":"Launching skill: incident-triage"}]}
{"type":"user","isMeta":true,"sourceToolUseID":"toolu_018u…", …,
 "content":[{"type":"text","text":"Base directory for this skill: …"}]}
{"type":"attachment","attachment":{"type":"command_permissions", …}}
```

What is load-bearing, and what a hand-written fixture would miss:

- the third record is an ordinary **`type: "user"`** record whose text is just
  the skill's prose. Nothing in the CONTENT marks it — no wrapper tag, no
  caveat — so every machine-text heuristic sails past it and it renders as a
  multi-KB message the owner appears to have typed. **`sourceToolUseID` is the
  only tell**, and it is exact: across all 891 transcripts on the capturing host every
  one of the 65 records carrying it is a Skill body, all 65 are `user` +
  `isMeta`, and no other record type carries the field at all.
- `isMeta` alone is NOT the tell. It also marks image captions, `/model`
  caveats and a resumed session's "Continue from where you left off." — the
  last of which must keep rendering as a message.
- the body arrives AFTER the tool_result, so by then the tool call is gone from
  `pendingTools`; finding the card it belongs to needs an index that outlives
  the result.
- the two bodies differ: a project skill opens with `Base directory for this
  skill: <path>` (54 of the 65 on the capturing host), a bundled one goes straight into
  its own prose with no marker and carries `turnCompanion: true`.

Scrubbed: thinking signatures emptied, `sessionId`/`requestId` replaced, both
skill bodies clipped to their first lines, the opening message and the
assistant's reply shortened. Every field that classification depends on
(`type`, `isMeta`, `sourceToolUseID`, `turnCompanion`, the tool_use `input`,
the tool_result text) is verbatim.

`slash-command.jsonl` — a slash command the owner actually typed, from
`~/.claude/projects/-root-projects-app/4a82cf98-…jsonl` lines 1915–1918. The command
is a `user` record whose `message.content` is a **string** of
`<command-name>/<command-message>/<command-args>` tags, its stdout is a second
`user` record, and the sentence the owner typed next is a third — three records
that all look alike and of which exactly one is a message. Kept as the
regression guard for that, and as the counterpart to the skill shape: this one
IS the user's intent (it collapses to a chip), the skill body is not.

Scrubbed: `sessionId` replaced, the trailing message shortened,
its `file-history-snapshot` emptied of the tracked-file list it carried.

---

`task-notification-echo.jsonl` — a background-task notification written TWICE,
which is the shape behind the phone review's "pairs of identical system events"
(same `ts`, same text, adjacent `seq`). Records 1–4 are
`~/.claude/projects/-root-projects-app/68099091-…jsonl` lines 5784, 5787, 5788 and
5728 (the echo, lifted from the notification 34 minutes earlier so the pair
matches); record 5 is a second copy of 5784's shape, giving the notification a
turn to start; records 6–7 are lines 266–267 of the same file. 2026-09,
CLI 2.1.258.

The file holds BOTH shapes a notification can take, and the difference between
them is the whole reason the note is drawn from the queue record:

```json
{"type":"queue-operation","operation":"enqueue","content":"<task-notification>…"}
{"type":"queue-operation","operation":"dequeue"}
{"type":"user","origin":{"kind":"task-notification"},"promptSource":"system",
 "message":{"role":"user","content":"<task-notification>…"}}      ← the ECHO
```

```json
{"type":"queue-operation","operation":"enqueue","content":"<task-notification>…"}
{"type":"queue-operation","operation":"remove","reason":"absorbed_mid_turn",
 "content":"<task-notification>…"}                                ← no echo, ever
```

What is load-bearing, and what a hand-written fixture would miss:

- the echo is an ordinary **`type: "user"`** record carrying the notification
  element verbatim, 45 ms after the enqueue. Nothing in the CONTENT separates it
  from the queue copy — they are byte-identical — so the pairing lives entirely
  in `origin.kind === "task-notification"`. Exact on the capturing host: of 955
  transcripts, 386 records carry that origin, every one has an identical enqueue
  above it, and they are exactly the 386 whose text opens `<task-notification`.
- **only a `dequeue` produces an echo.** A notification that lands while Claude
  is still working is `remove`d into the running turn with
  `reason: "absorbed_mid_turn"` and no `user` record is ever written — 645 of
  the 1031 notification enqueues on the capturing host. A reader that drew the note from
  the echo instead would therefore lose two notifications in three, which is why
  the queue record is the copy that draws and the echo is the copy suppressed.
- the `remove` record repeats the **whole content** verbatim; the `dequeue`
  carries none at all. The two operations are read apart for that reason.
- the second notification carries no `<result>`/`<usage>` at all — a background
  command's notification is four tags, an agent's is eight.

Scrubbed: `sessionId`/`uuid`/`parentUuid`/`promptId`/`requestId`/`slug` replaced,
task ids and tool-use ids replaced, the `<output-file>` paths shortened, both
`<result>` bodies cut to one line, and the two assistant records reduced to a
short sentence each. Every field classification depends on (`type`,
`operation`, `origin`, `promptSource`, `reason`, the timestamps and the
notification elements themselves) is verbatim.

---

`context-local-command.jsonl` — the two records Claude Code **2.1.306** writes for `/context`,
captured 2026-10-23 from a throwaway session (not the owner's). Unlike `/model` or `/effort`,
which arrive as `user` records of command tags (see `slash-command.jsonl`), `/context` writes
`type: "system", subtype: "local_command"`: first the `<command-name>/context</command-name>`
record, then the whole table, ANSI-coloured, inside `<local-command-stdout>…</local-command-stdout>`:

```text
 Context Usage
⛁ ⛁ ⛁ ⛁ ⛁ ⛀ ⛀ ⛀ ⛀ ⛶ …   Haiku 5.5
⛶ ⛶ ⛶ ⛶ ⛶ ⛶ ⛶ ⛶ ⛶ ⛶ …   claude-haiku-5-5
⛶ ⛶ ⛶ ⛶ ⛶ ⛶ ⛶ ⛶ ⛶ ⛶ …   28.7k/1m tokens (3%)
⛶ …                        Estimated usage by category
⛶ …                        ⛁ System prompt: 3.7k tokens (0.4%)
                           ⛶ Free space: 938.3k (93.8%)
                           ⛝ Autocompact buffer: 33k tokens (3.3%)
Auto-compact window: 1m tokens
MCP tools · /mcp (loaded on-demand)   Loaded  ├ name: 165 tokens   Available  ├ name
Skills · /skills                      Built-in  ├ dataviz: ~480 tokens
```

What is load-bearing: the record type (a `system` record short enough to draw as a note used to
render the first one as raw tags in the conversation), the `Context Usage` heading
(`lib/contextusage.js` decodes only lines carrying it and `<local-command-stdout>`), the glyphs in
front of the category rows (⛁/⛀ used, ⛶ free, ⛝ buffer), the `k`/`m` suffixes, `Free space` with no
`tokens` word, and the `~N tokens` of the skills list. Both records are verbatim except `cwd`.

---

`queue-operations-2.1.322.jsonl` and `queue-remove-absorbed.jsonl` — the
`queue-operation` records Claude Code 2.1.322 writes while a message waits in its
own input queue (lib/ccqueue.js). The first: `queued two` enqueued then taken by
`dequeue`; `queued three`, `queued four` and a `<task-notification>` enqueued;
the two typed ones pulled back into the input with Up (one `popAll` record per
message, same timestamp; the notification stays queued); then the notification
taken by `dequeue`. The second: one message taken into the running turn
(`remove`, `reason: "absorbed_mid_turn"`). Scrubbed: `sessionId`, `commandUuid`,
`deliveryId` zeroed, the notification's output path replaced.

---

`account-refused.jsonl` — a turn that Claude Code (2.1.347 and later) ends in its middle because the host is signed
in to another account than the one the session was started with: a prompt, a tool call, its result, and in place of
the next answer this record, the last in the file:

```json
{"type":"assistant", …, "message":{"model":"<synthetic>","content":[{"type":"text","text":"This session belongs
 to another account, so nothing was sent. Send a message to choose which account to use."}]},
 "error":"invalid_request","isApiErrorMessage":true,"apiError":"stored_login_refused"}
```

What is load-bearing: an ordinary assistant record again, as with the usage limit above, and nothing else says that
the session stopped: no question is on its screen, and none of Huginn's hooks fires. `apiError` and the opening of
the text are what tell it from the other API errors (`lib/accountstop.js`). The first line is Claude Code's own note
of the login a session was started with (`session-owner`), which it writes among its bookkeeping.

The flags, the text and the fields of the note are verbatim. The turn before it, the ids and the times are made up,
in the shape of `limit-429.jsonl`.
