'use strict';
// Everything measurable about typing a message into a live Claude Code pane.
//
// Pure by design — zero I/O, zero tmux, zero clock reads that are not passed in
// — so every rule below can be asserted in `node --test` instead of being
// discovered on a live session. The I/O half (load-buffer / paste-buffer, the
// per-session queue, the routes) lives in huginn-appd.js and calls into here.
//
// The numbers are measured, not guessed: spike `chunked-typing.md`, 2026-09-15,
// against Claude Code v2.1.258 on a 200x50 pane.

const { randomBytes } = require('node:crypto');
const { stripAnsi, detectPrompt, detectTrustDialog, detectUnnumberedSelector, accountDialogUp, SPINNER_GLYPHS, SPINNER_NOW, boxTopRule } = require('./pane');
const { overlayUp: sideOverlayUp } = require('./sidequestion');

/**
 * The `/keys` text cap, raised from 8,000 to match the chat body cap.
 *
 * 8,000 was the old chunked-send ceiling wearing a policy hat: a pane "took
 * 8,000 characters at a time" because that is what fitted in a tmux command
 * line with margin. Delivery is bracketed paste now (stdin, no length limit),
 * so the cap is a product decision about how long a single message may be, and
 * the honest answer is the same as everywhere else in the daemon.
 */
const SESSION_TEXT_MAX = 100_000;

/**
 * The measured tmux command-line ceiling for `send-keys -l -- <text>`.
 *
 * tmux reconstructs a ~16,363-char command line and refuses anything longer
 * with `command too long` (rc=1, nothing typed — it fails safe). The TARGET
 * spelling comes out of the same budget 1:1, so `-t '=a-long-session-name:'`
 * narrows the payload by exactly its own length. Bisected against a throwaway
 * pane: 16,339 usable for a 4-char target, 16,307 for a 36-char one, no
 * escaping inflation for newlines or quotes. 16,340 is the measured usable
 * width before the target is subtracted.
 *
 * Only the FALLBACK path is bound by this. The paste path travels on stdin.
 */
const SENDKEYS_BUDGET = 16_340;

/** Fallback chunk width. 8,000 is 2.9x faster than 2,000 and still ~2x under the ceiling. */
const CHUNK_SIZE = 8_000;

/** How often a queued send re-checks its two gates. */
const TYPING_POLL_MS = 400;

/** How long an AUTOMATED send waits for a turn boundary before it is dropped, loudly. */
const QUEUE_MAX_WAIT_MS = 10 * 60 * 1000;

/**
 * How long a send waits for a freshly launched `claude` to draw its composer.
 *
 * Measured on this host against Claude Code 2.1.258, sampling the pane every
 * 30 ms from the instant `tmux new-session` returns:
 *
 *   t+0.03 s   new-session returns; the pane is COMPLETELY EMPTY
 *   t+0.8 s    (in a repo with startup warnings) plain console text, no box
 *   t+2.1 s    the whole TUI is painted in one write — banner + composer box
 *   t+3.2 s    the placeholder clears and the status line names the session
 *
 * 60 s is that 2-3 s with a very wide margin for a loaded host, an MCP-heavy
 * cwd or a cold node. It is a CEILING, not a delay: the gate opens the moment
 * the composer appears, which is the normal case a couple of seconds in. When
 * it does expire the send goes out anyway — a person's message is delivered or
 * it is an error, never quietly binned, and a `claude` that never drew a
 * composer has fallen through to the shell, which is the same pane appd would
 * have typed into before any of this existed (and is refused as one).
 *
 * ⚠ IT WAS 20 s, AND 20 s LOST MESSAGES. `typing: mcserver: no composer 22s
 * after launch` (2026-09-17) and `typing: rounds: no composer 21s after launch`
 * (2026-09-27): twelve sessions and a gradle build on the box, the hold ended,
 * the first message went into a pane that painted a few seconds later, and it
 * sat in the box unsent. A minute is still a ceiling nobody normally reaches.
 */
const STARTUP_GRACE_MS = 60 * 1000;

/**
 * Does this text fit in ONE `send-keys -l` command line for this target?
 *
 * Computed, never hardcoded: a long session name eats the budget character for
 * character, so the same message fits for `=t:` and does not for
 * `=huginn-verify-1234567:`.
 */
function sendKeysFits(text, target) {
  const room = SENDKEYS_BUDGET - String(target || '').length;
  return String(text || '').length <= room;
}

/**
 * Split text for the fallback path. Never used on the paste path — chunking is
 * what bracketed paste exists to delete.
 *
 * Width is `min(CHUNK_SIZE, budget - target)`, so a pathological session name
 * shrinks the chunks rather than producing chunks tmux will refuse. A target
 * that leaves no room at all yields [] and the caller must 503 rather than
 * send a truncated message.
 */
function chunks(text, target) {
  const s = String(text || '');
  if (!s) return [];
  const width = Math.min(CHUNK_SIZE, SENDKEYS_BUDGET - String(target || '').length);
  if (width <= 0) return [];
  const out = [];
  for (let i = 0; i < s.length; i += width) out.push(s.slice(i, i + width));
  return out;
}

/**
 * The one record Claude Code writes per completed turn.
 *
 * Census over a real session: 15 of these for 15 turns, against 17 assistant
 * records (a tool-use turn emits several). This is the liveness signal — NOT
 * the pane. The pane's busy marker is a randomised spinner verb (`✽
 * Undulating…`, `* Orbiting…`, `✻ Baked for 1s · done`), and matching a
 * randomised string is how a gate silently stops gating.
 */
function isBoundaryRecord(rec) {
  if (!rec) return false;
  if (rec.type === 'system' && rec.subtype === 'turn_duration') return true;
  // A turn that ended on an API ERROR is also over, and a usage-limit stall is
  // the case that matters: the CLI writes the 429 as an ordinary assistant
  // record and then stops — no `turn_duration` ever follows it (verified on the
  // real capture in test/fixtures/transcripts/limit-429.jsonl, whose last record
  // IS the stall). Without this the auto-resume phrase would queue behind a
  // boundary that can never arrive and be dropped ten minutes later as a
  // timeout: the one session appd most needs to speak to would be the one
  // session it cannot.
  if (rec.type !== 'assistant') return false;
  if (rec.isApiErrorMessage === true) return true;
  // ⚠ AND A TURN CAN END WITH NO turn_duration AT ALL. Census over the 25 most
  // recent real transcripts in ~/.claude/projects/-root-projects-app: turn_duration
  // is written 1:1 with system/stop_hook_summary — i.e. ONLY when a Stop hook
  // ran — and 14 of those 25 files contain none at all, 11 of them ending on an
  // assistant record carrying `stop_reason: "end_turn"`. On that kind of session
  // the queue was waiting for a marker nobody would ever write, so every send
  // into one sat for ten minutes and was dropped. `end_turn` is the model
  // saying it has finished and is not calling a tool; mid-turn records say
  // `tool_use` instead, which is what still holds the gate.
  const stop = rec.message && rec.message.stop_reason;
  return stop === 'end_turn';
}

/**
 * Is this record part of the CONVERSATION, as opposed to bookkeeping?
 *
 * ⚠ THE RULE THE 3.0.x QUEUE DID NOT HAVE, AND THE WHOLE BUG. Claude Code
 * appends its own bookkeeping AFTER a turn ends — `last-prompt`, `ai-title`,
 * `mode`, `permission-mode`, `atis-latch`, `cost-state`, `file-history-snapshot`,
 * `queue-operation`, `bridge-session`, `frame-link`, `summary`, `custom-title`,
 * `agent-name`, `pr-link`, `attachment` — and the gate asked only whether the
 * LAST record was the turn marker. On a session that kept working the answer was
 * permanently no.
 *
 * Only three types speak: `user`, `assistant`, and `system` when its subtype is
 * `turn_duration`. Every other system subtype (`stop_hook_summary`, which lands
 * immediately before every turn marker, plus `compact_boundary`,
 * `local_command`, `informational`, `model_refusal_fallback`) is skipped rather
 * than read as a turn in progress. Everything else is invisible.
 */
const CONVERSATIONAL_TYPES = new Set(['user', 'assistant']);
function isConversationalRecord(rec) {
  if (!rec || typeof rec.type !== 'string') return false;
  if (rec.type === 'system') return rec.subtype === 'turn_duration';
  // The compaction summary is a `user` record nobody said: after a compaction
  // while idle it was the last "conversational" record, so the session read as
  // mid-turn and every automated send waited out its ten minutes, then dropped.
  if (rec.isCompactSummary === true) return false;
  return CONVERSATIONAL_TYPES.has(rec.type);
}

/**
 * Which part of a LOCAL command a `user` record is, or null.
 *
 * A command Claude Code runs itself, never sending it to the model (`/model`,
 * `/effort`, `/compact`, a `!` shell line), is written as ordinary `user`
 * records after the turn has ended: `<local-command-caveat>` (isMeta), then
 * `<command-name>` (or `<bash-input>`), then `<local-command-stdout>` (or
 * `<bash-stdout>`). No turn marker follows them, because no turn ran.
 *
 * ⚠ READ AS CONVERSATION THEY HELD EVERY AUTOMATED JOB FOREVER (2026-11-13).
 * The last conversational record was a `user` record, so the session read as
 * mid-turn with no end coming: the restart sweep skipped idle sessions as
 * "running" for days, a queued restart waited out its ceiling, and the headroom
 * ladder's own `/model` moves left every session they moved in that state.
 * Only a command whose OUTPUT is on record is stepped over: a prompt command (a
 * skill, `/loop`) writes `<command-name>` too, but no output record, and the
 * model is working on it — that one still holds the gate.
 *
 * @returns {'output' | 'caveat' | 'input' | null}
 */
function localCommandPart(rec) {
  if (!rec || rec.type !== 'user' || !rec.message) return null;
  const c = rec.message.content;
  let text = null;
  if (typeof c === 'string') text = c;
  else if (Array.isArray(c) && c.length === 1 && c[0] && c[0].type === 'text') text = String(c[0].text || '');
  if (text === null) return null;
  const t = text.trimStart();
  if (/^<(?:local-command-(?:stdout|stderr)|bash-(?:stdout|stderr))>/.test(t)) return 'output';
  if (t.startsWith('<local-command-caveat>')) return 'caveat';
  if (/^<(?:command-name|bash-input)>/.test(t)) return 'input';
  return null;
}

/**
 * Is this record a local command's OUTPUT, in either shape Claude Code writes
 * one: a `system/local_command` record (2.1.3xx: `/rename`, `/context`) or the
 * older `user` record (localCommandPart 'output')?
 */
function isLocalCommandOutput(rec) {
  if (!rec) return false;
  if (rec.type === 'system' && rec.subtype === 'local_command') {
    return typeof rec.content === 'string' && /^<local-command-(?:stdout|stderr)>/.test(rec.content.trimStart());
  }
  return localCommandPart(rec) === 'output';
}

/**
 * The fields Claude Code puts on a meta `user` record that STARTS or belongs to
 * a turn (2.1.3xx, read off real transcripts): a peer's message (`origin.kind:
 * "peer"`, `promptSource`, `turnOrigin`, `turnPosition`, `queueSkip…`), an
 * idle notice (`queuePriority`), a background task's notice (`origin`), a
 * skill's text (`sourceToolUseID`, `turnCompanion`).
 */
const TURN_FIELDS = ['origin', 'promptSource', 'turnOrigin', 'turnPosition', 'turnCompanion', 'sourceToolUseID',
  'queuePriority', 'queueSkipAttachments', 'queueSkipSlashCommands'];

/**
 * Is `rec` a NOTE a local command left for the model's next turn, given `prev`,
 * the record right before it in the file?
 *
 * ⚠ A /rename LEFT EVERY IDLE SESSION READING AS MID-TURN (D13 check, 2.1.322).
 * `/rename` appends, straight behind its `system/local_command` output, a
 * `user` record with `isMeta: true` holding "The user named this session …";
 * `/context` does the same with its report. No turn runs on either, and no Stop
 * hook fires: the note waits for the person's next prompt. Read as the last
 * conversational record it held every automated send until the ten-minute
 * drop, and the restart sweep read the session as running.
 *
 * ⚠ AND A META RECORD IS OFTEN A TURN. A peer's message, an idle notice, a
 * background task's notice and a scheduled prompt all arrive as meta `user`
 * records that the model then answers (counted on real transcripts: hundreds,
 * once straight behind a `/model`'s output), and a skill's text or a hook's
 * reminder rides with a prompt. So a note is stepped over only when it is
 * provably the command's: it is the very next record after a local command's
 * output (nothing between, and a cut first line proves nothing), and it carries
 * none of the fields a turn's record carries (TURN_FIELDS). A real prompt after
 * it is still the last conversational record, so it still reads as a turn start.
 */
function localCommandNote(rec, prev) {
  if (!rec || rec.type !== 'user' || rec.isMeta !== true) return false;
  if (TURN_FIELDS.some((k) => Object.prototype.hasOwnProperty.call(rec, k))) return false;
  return isLocalCommandOutput(prev);
}

/** The record on the nearest non-blank line above `i`, or null when it is not a whole record. */
function recordAbove(lines, i) {
  for (let j = i - 1; j >= 0; j--) {
    const s = lines[j].trim();
    if (!s) continue;
    try {
      const rec = JSON.parse(s);
      return rec && typeof rec === 'object' ? rec : null;
    } catch { return null; }
  }
  return null;
}

/** The record kind a caller can log or assert on: `user`, `system/turn_duration`, … */
function kindOf(rec) {
  if (!rec || typeof rec.type !== 'string') return null;
  return rec.subtype ? `${rec.type}/${rec.subtype}` : rec.type;
}

/**
 * Is this record a command's INPUT line, in either shape: a `system/local_command`
 * record that is not its output (2.1.3xx), or the older `user` record
 * (localCommandPart 'input')?
 */
function isLocalCommandInput(rec) {
  if (!rec) return false;
  if (rec.type === 'system' && rec.subtype === 'local_command') {
    return typeof rec.content === 'string' && !isLocalCommandOutput(rec)
      && /^<(?:command-name|command-message|bash-input)>/.test(rec.content.trimStart());
  }
  return localCommandPart(rec) === 'input';
}

/**
 * Do these lines, the WHOLE transcript from byte 0 with no conversational record
 * that answered, show that no turn has ever run?
 *
 * ⚠ A /rename BEFORE THE FIRST PROMPT HELD EVERY AUTOMATED SEND (D13 item 5).
 * A session that has only run local commands (`/rename`, `/context`) has
 * nothing conversational on record, so the tail rule can only say `unknown`;
 * the caller widened to the whole file and still got `unknown`, and that read
 * as mid-turn for good: every automated send waited out its ten minutes and
 * dropped, and the restart sweep read the session as running. Read from byte
 * 0, the absence is the evidence: no turn has run.
 *
 * Not when anything says otherwise: a line that does not parse (a record
 * nobody could read: an append caught half-written), no record at all (an
 * empty file reads as it always has), a compaction (turns ran before it, and
 * one compacted mid-turn goes on after it), or a command whose input is on
 * record without its output (a prompt command, a skill or `/loop`, that the
 * model is working on; another command answered after it does not answer it).
 */
function noTurnEverRan(lines) {
  let records = 0;
  let open = 0;
  for (const raw of lines) {
    const s = raw.trim();
    if (!s) continue;
    let rec;
    try { rec = JSON.parse(s); } catch { return false; }
    if (!rec || typeof rec !== 'object' || Array.isArray(rec)) return false;
    records += 1;
    if (rec.isCompactSummary === true || (rec.type === 'system' && rec.subtype === 'compact_boundary')) return false;
    if (isLocalCommandOutput(rec)) open = Math.max(0, open - 1);
    else if (isLocalCommandInput(rec)) open += 1;
  }
  return records > 0 && open === 0;
}

/**
 * Is the session between turns, judged from the tail of its jsonl transcript?
 *
 * `idle` iff the last CONVERSATIONAL record is a boundary — the turn marker, an
 * api-error stall, or an assistant record that ended its turn. Bookkeeping is
 * stepped over rather than answered, because Claude Code writes plenty of it
 * after a turn ends and a gate that reads the last LINE never opens on a session
 * that keeps working (measured live 2026-09-15: 43 messages queued behind a tail
 * of `[turn_duration, last-prompt, ai-title, mode, permission-mode, atis-latch]`,
 * every one of them dropped ten minutes later).
 *
 * A tail read from the middle of a file starts mid-line; that first fragment is
 * dropped by the same rule that drops any unparseable line. An empty or
 * all-unparseable tail is `idle: false` — never assume idle from an absence.
 *
 * `opts.fromStart === true` is the READER saying the window starts at byte 0,
 * so it holds the whole file: there, and only there, a window with no
 * conversational record is a session no turn has run on (noTurnEverRan), which
 * is idle. Never guessed from the text: a tail can start on a whole line.
 */
function boundaryFromTail(jsonlTail, opts = null) {
  const lines = String(jsonlTail || '').split('\n');
  // A local command's output was stepped over, so the command line that
  // produced it (the record before it, reading back) is stepped over too.
  let commandDone = false;
  for (let i = lines.length - 1; i >= 0; i--) {
    const line = lines[i].trim();
    if (!line) continue;
    let rec;
    try { rec = JSON.parse(line); } catch { continue; }
    if (!rec || typeof rec !== 'object') continue;
    // 3.0.2's inline test, lifted into a named rule with the census behind it.
    if (!isConversationalRecord(rec)) continue;
    // A local command ran between turns and is not one (localCommandPart).
    // Stepping over it lands on whatever was there before it: a turn marker
    // (idle), or — a command typed while a turn ran — that turn's tool_use.
    const part = localCommandPart(rec);
    if (part === 'output') { commandDone = true; continue; }
    if (part === 'caveat') continue;
    if (part === 'input' && commandDone) { commandDone = false; continue; }
    // A note the command left for the next turn (/rename, /context) is part of
    // the command: stepping over it lands on the command's output.
    if (localCommandNote(rec, recordAbove(lines, i))) continue;
    return { idle: isBoundaryRecord(rec), lastKind: kindOf(rec), unknown: false };
  }
  // ⚠ `unknown` IS NOT "NOT IDLE" (#5). A window with no conversational record
  // in it at all means the reader could not SEE the boundary, not that there
  // isn't one — measured on 66 of 716 of this host's own transcripts (9.2%), all
  // demonstrably idle, and in none of them because the last MESSAGE was huge: a
  // large non-conversational record (a 94 KB `attachment`) had been appended
  // after the turn ended, so the post-boundary bookkeeping inside the 64 KB
  // window parsed fine while the fragment of the big record did not. Reported as
  // plain `idle:false` it blocked every automated send on 'turn' until the
  // ten-minute drop. The caller widens the window on this flag.
  // Once the window is the whole file, an absence is an answer (noTurnEverRan).
  if (opts && opts.fromStart === true && noTurnEverRan(lines)) return { idle: true, lastKind: null, unknown: false };
  return { idle: false, lastKind: null, unknown: true };
}

/**
 * The SECOND boundary source: the title hook's per-session state file.
 *
 * The Stop hook writes `{state:"idle", ts}` the instant a turn ends, and
 * UserPromptSubmit writes `running` when one starts — so an `idle` stamped after
 * a send was queued is a turn boundary that has demonstrably happened, whatever
 * the transcript tail looks like. `ts` is epoch SECONDS (the hook's `now|floor`),
 * `queuedAtMs` is milliseconds.
 *
 * `attention` is the opposite verdict and outranks everything: a numbered prompt
 * is on screen, and prose typed into one is lost or misread. The entry is HELD,
 * never dropped — the caller reports `blockedBy: 'attention'` so a client can
 * say which question is in the way.
 */
function stateVerdict(st, queuedAtMs) {
  if (!st || typeof st.state !== 'string') return null;
  if (st.state === 'attention') return 'hold';
  if (st.state !== 'idle') return null;
  const stamp = stateStampMs(st);
  const at = Number(queuedAtMs);
  if (stamp == null || !Number.isFinite(at) || !at) return null;
  return stamp > at ? 'release' : null;
}

/**
 * The state file's stamp, in milliseconds, whatever unit it was written in.
 *
 * ⚠ #7: the hook stamped `ts: now|floor` — SECONDS — and this gate compared
 * `sec * 1000` against a millisecond `at`, so an `idle` written in the same
 * wall-clock second as the enqueue could never release that entry. The miss
 * window was `999 - (at mod 1000)` ms and one-directional (it could hold
 * wrongly, never release wrongly), and when the transcript gate was blind at
 * the same moment the automated send was dropped as 'timeout' ten minutes on.
 *
 * The hook writes milliseconds now. The unit is read off the MAGNITUDE rather
 * than from a version field, because a state file written by an older hook
 * survives a deploy and sits in /run until that session's next event: a stamp
 * past 1e11 cannot be seconds (that is the year 5138), and one below it cannot
 * be milliseconds (1973). A seconds stamp keeps the old conservative reading.
 */
function stateStampMs(st) {
  for (const v of [st && st.stateSinceMs, st && st.stateSince]) {
    const n = Number(v);
    if (!Number.isFinite(n) || !n) continue;
    return n > 1e11 ? n : n * 1000;
  }
  return null;
}

/**
 * What Claude Code writes as a `user` record about ITSELF: a command's output,
 * its caveat, a background task's notification. The OUTPUT of `!cmd` and of a
 * slash command, never the command — the `<bash-input>` and `<command-name>`
 * records before them are what somebody typed, and are read as such.
 */
const CLAUDE_CODE_OWN_RE = /^\s*<(?:local-command-stdout|local-command-stderr|local-command-caveat|bash-stdout|bash-stderr|task-notification)\b/;

/**
 * A prompt, in the spelling two copies of it can be compared in.
 *
 * Whitespace-free (`squashPane`), because Claude Code trims what it records and a
 * paste can arrive with its line ends changed. And a slash command is put back
 * the way it was TYPED: Claude Code records `/model` as
 * `<command-name>/model</command-name>…<command-args></command-args>`.
 *
 * ⚠ AND A LONG PASTE IS RECORDED WRAPPED. One Claude Code collapsed in the box
 * (`[Pasted text #1 …]`) is stored as `<pasted_content id="d842">\n…\n
 * </pasted_content id="d842">` — every long brief or relay appd sends. The tags
 * are dropped (PASTED_CONTENT_TAG_RE, a plain linear match: the body is not
 * needed, only the words around it); the whitespace they leave goes with the rest.
 */
const PASTED_CONTENT_TAG_RE = /<\/?pasted_content id="[0-9a-f]+">/g;
function promptSpelling(text) {
  let s = String(text == null ? '' : text);
  // By the places and not by a pattern: one with a gap in it goes through the rest again from every opening there is.
  const inside = (tag) => {
    const from = s.indexOf(`<${tag}>`);
    const to = from < 0 ? -1 : s.indexOf(`</${tag}>`, from + tag.length + 2);
    return to < 0 ? null : s.slice(from + tag.length + 2, to);
  };
  const name = inside('command-name');
  if (name !== null) s = `${name} ${inside('command-args') || ''}`;
  return squashPane(s.replace(PASTED_CONTENT_TAG_RE, ''));
}

/**
 * Did a HUMAN speak in this slice of transcript?
 *
 * Used for the automated-send drop rule: an automated message queued behind a
 * turn boundary must not land after the owner has taken the conversation
 * somewhere else. `user` records also carry tool_result blocks (Claude Code
 * handing a tool's output back to the model) and meta records; neither is a
 * person typing, so both are skipped — the same distinction transcript.js
 * makes at `case 'user'`.
 *
 * ⚠ AND TWO MORE KINDS OF `user` RECORD THAT NO PERSON WROTE. Read as the owner,
 * each one dropped an automated send with "you typed first" that nobody had:
 *   - Claude Code's own: a background task's notification draining into an idle
 *     session (`origin.kind: "task-notification"`, `promptSource: "system"` —
 *     every one of the 364 on the author's host), and the output of a command
 *     (CLAUDE_CODE_OWN_RE) — the ladder's own `/model` leaves one of those.
 *     Keyed on the harness's fields first, as transcript.js does: `origin.kind`
 *     other than `human` is never a person; no origin at all is an older
 *     transcript or a slash command, and the content decides.
 *   - appd's own: Claude Code records a message appd pasted EXACTLY as it
 *     records one the owner typed (`origin.kind: "human"`, `promptSource:
 *     "typed"`), so no field can tell them apart. `ours` is the caller's
 *     memory of what it typed (a `promptSpelling` → true); the second of two
 *     queued automated messages was dropped as soon as the first one's record
 *     was written, every time.
 */
function hasHumanUserRecord(jsonlSlice, { ours = null } = {}) {
  for (const raw of String(jsonlSlice || '').split('\n')) {
    const line = raw.trim();
    if (!line) continue;
    let rec;
    try { rec = JSON.parse(line); } catch { continue; }
    if (!rec || rec.type !== 'user' || rec.isMeta === true) continue;
    // Claude Code's own summary after a compaction, not a person.
    if (rec.isCompactSummary === true) continue;
    const kind = rec.origin && rec.origin.kind;
    if ((typeof kind === 'string' && kind !== 'human') || rec.promptSource === 'system') continue;
    const c = rec.message && rec.message.content;
    let text;
    if (typeof c === 'string') {
      if (!c.trim()) continue;
      text = c;
    } else if (Array.isArray(c)) {
      const blocks = c.filter((b) => b && typeof b === 'object');
      // A record made only of tool_result blocks is plumbing, not a person.
      if (!blocks.some((b) => b.type !== 'tool_result')) continue;
      // Anything but words (an image) was attached by somebody; appd sends text.
      if (blocks.some((b) => b.type !== 'text' && b.type !== 'tool_result')) return true;
      text = blocks.filter((b) => b.type === 'text').map((b) => b.text || '').join('\n');
    } else continue;
    if (CLAUDE_CODE_OWN_RE.test(text)) continue;
    if (typeof ours === 'function' && ours(promptSpelling(text))) continue;
    return true;
  }
  return false;
}

/**
 * The most one drop check may read of a held entry's transcript.
 *
 * Generous on purpose: a person's message with a pasted image is one record of
 * several MB of base64, and it has to fit whole to be read as a person. A record
 * longer than this is a tool's output, never something somebody typed.
 */
const HUMAN_SCAN_MAX_BYTES = 8 * 1024 * 1024;

/**
 * Has a person spoken in the part of the transcript not looked at yet?
 *
 * ⚠ ONLY WHAT IS NEW, AND NEVER MORE THAN A BOUNDED READ OF IT. The drop check
 * runs on every 400 ms poll while an automated send is held, and it used to read
 * and decode EVERYTHING from the moment the entry was queued — so a send held
 * behind a long agent turn re-read the whole growing turn, tool output and all,
 * twice and a half times a second for up to ten minutes. Now `cursor.at` moves
 * past every complete line once it has been read, each check reads only what
 * was appended since (at most `max` bytes), and a line still being written is
 * left for the next check.
 *
 * @param cursor { at } — byte offset of the first unread byte; advanced here
 * @param read   (from, max) => { buf, start } | null, raw bytes of the file
 * @param opts   { ours } — handed to hasHumanUserRecord
 */
function scanForHuman(cursor, read, max = HUMAN_SCAN_MAX_BYTES, opts = {}) {
  const text = takeCompleteLines(cursor, read, max);
  return text != null && hasHumanUserRecord(text, opts);
}

/**
 * The complete lines appended since `cursor.at`, at most `max` bytes of them, as
 * text — and the cursor moved past them. Null when there is nothing new to read.
 */
function takeCompleteLines(cursor, read, max) {
  const slice = read(cursor.at, max);
  if (!slice || !slice.buf || !slice.buf.length) return null;
  const nl = slice.buf.lastIndexOf(0x0a);
  if (nl < 0) {
    // No complete line: one still being written — or one longer than a whole
    // read, which nobody typed. Step over that; wait for the other.
    if (slice.buf.length >= max) cursor.at = slice.start + slice.buf.length;
    return null;
  }
  const done = slice.buf.subarray(0, nl + 1);
  cursor.at = slice.start + done.length;
  // A read that began inside a line it stepped over starts with that line's
  // tail; it does not parse, and is skipped like any fragment.
  return done.toString('utf8');
}

/**
 * How long the transcript may show nothing of a delivery before its tail is
 * trusted again (DELIVERY_SHOW_MAX_MS), unless the title hook says a turn is
 * running.
 *
 * ⚠ BOUNDED, BECAUSE NOT EVERY PANE WRITES A TRANSCRIPT. Claude Code writes the
 * prompt's record within a flush (100 ms) plus its synchronous hooks, and its
 * title hook marks the session `running` sooner still — while that mark stands
 * the wait is not cut short at all. A pane that will never write anything (a
 * shell left with a stale state file, a stand-in) would otherwise hold every
 * automated send to it until the ten-minute drop.
 */
const DELIVERY_SHOW_MAX_MS = 5_000;

/**
 * Has the conversation moved past the point a delivery was made at?
 *
 * ⚠ THE TAIL CANNOT SEE A TURN THAT HAS NOT BEEN WRITTEN YET. Claude Code
 * flushes its transcript in batches (every 100 ms in 2.1.302, after any
 * synchronous UserPromptSubmit hook), so for a moment after appd submits a
 * message the last record is still the boundary that released it — and the next
 * automated send, read against that tail, was released into the turn the first
 * one had just started. One boundary, one automated message; the state file's
 * stamp already said so (`q.deliveredAt` in the pump), the transcript did not.
 *
 * So after a delivery the tail's `idle` counts only once a conversational record
 * that is NOT a boundary has been written after it: the delivered prompt, or —
 * for a message Claude Code absorbed into a running turn, which gets no record
 * of its own — that turn going on. A turn marker flushed late for the turn that
 * ended before the delivery is a boundary, and does not count.
 *
 * Incremental and bounded like scanForHuman: `cursor.at` starts at the size the
 * transcript had when the delivery was released.
 */
function scanForTurnStart(cursor, read, max = HUMAN_SCAN_MAX_BYTES) {
  const text = takeCompleteLines(cursor, read, max);
  if (text == null) return false;
  for (const raw of text.split('\n')) {
    const line = raw.trim();
    if (!line) continue;
    let rec;
    try { rec = JSON.parse(line); } catch { continue; }
    if (rec && typeof rec === 'object' && isConversationalRecord(rec) && !isBoundaryRecord(rec)) return true;
  }
  return false;
}

// The composer's input line: a bare caret, or a caret with typed text after it.
const CARET_EMPTY_RE = /^\s*❯\s*$/;
const CARET_TYPED_RE = /^\s*❯\s+\S/;
// The highlighted row of ANY selector dialog: the cursor glyph, then a number.
// Deliberately narrower than "a numbered line": a pane echoing a numbered list
// (a shell, a page of notes, Claude's own prose) must not read as a dialog, or
// every send into it would block forever on a modal that is not there.
const SELECTOR_ROW_RE = /^\s*[❯>]\s*\d{1,2}[.)]\s+\S/;
// ANY numbered option row, cursored or not — the second row that turns a lone
// numbered line into a RUN. See the ≥2 rule in `dialogWhy`.
const OPTION_ROW_RE = /^\s*(?:[❯>]\s*)?\d{1,2}[.)]\s+\S/;
// The selector's own help line, drawn under the options while it is live and
// nowhere else. It is the only thing left to go on when the pane is too short
// to have captured the cursored row at all (#13's 24-row case).
const DIALOG_FOOTER_RE = /enter to (?:select|confirm|set|choose)|esc to cancel|(?:↑\/↓|tab\/arrow(?:s| keys)?|arrow keys) to navigate/i;
// The trust dialog, which is the one modal whose DESTRUCTIVE option is
// pre-selected ("No, exit"): a blind Enter here kills the session.
const TRUST_RE = /Yes,\s+I\s+trust\s+this\s+folder|trust\s+the\s+files\s+in\s+this\s+folder|Is\s+this\s+a\s+project\s+you\s+created\s+or\s+one\s+you\s+trust/i;
// One of the trust dialog's own ROWS, numbered or not, caret or not.
const TRUST_ROW_RE = /^\s*(?:[❯>]\s*)?(?:\d{1,2}[.)]\s*)?(?:Yes, I trust this folder|Yes, proceed|No, exit)\s*$/;
// How far up from the bottom a dialog's own furniture may reach.
const DIALOG_LOOKBACK = 20;

/**
 * Is the folder-trust dialog the thing on screen — as a DIALOG, not as words?
 *
 * ⚠ THE SENTENCE IS NOT THE DIALOG. This used to be "the trust sentence appears
 * anywhere on the pane", and a reply that merely QUOTED it — Claude explaining
 * the dialog, a pasted capture, a doc being edited — read as a trust prompt on a
 * pane that had a live composer under it. That holds every person's message to
 * the session with no ceiling and drops appd's own after ten minutes. So it is
 * recognised the way `detectTrustDialog` recognises it: by its rows and its place.
 *
 *   - the unnumbered 2.1.296 dialog: `detectTrustDialog`'s structural match
 *     (having no numbers does not make it one: auto mode's questions have none)
 *   - the numbered one: a live selector (`detectPrompt`: one caret, a contiguous
 *     run, nothing of the composer under it) whose rows are the trust rows
 *   - a layout neither reads: the dialog's own footer is the last thing on the
 *     pane, with the sentence AND one of its rows in the block above it. Prose
 *     never ends a pane while a composer is drawn below it, which is what keeps
 *     the belt from closing on the conversation again.
 */
function trustDialogUp(arr, plain, last, prompt) {
  const p = prompt === undefined ? detectPrompt(arr) : prompt;
  if (p && Array.isArray(p.options)) {
    const labels = p.options.map((o) => String(o.label || ''));
    if (labels.some((l) => /^No, exit$/i.test(l))
        && (TRUST_RE.test(p.question || '') || labels.some((l) => TRUST_RE.test(l)))) return true;
  }
  if (detectTrustDialog(arr)) return true;
  if (last < 0 || !DIALOG_FOOTER_RE.test(plain[last])) return false;
  const block = plain.slice(Math.max(0, last - DIALOG_LOOKBACK), last);
  return block.some((l) => TRUST_RE.test(l)) && block.some((l) => TRUST_ROW_RE.test(l));
}

/**
 * Is a selector dialog up? Three nets, in order of how much they know.
 *
 * ⚠ THE TWO HOLES THIS REPLACED, one at each end of the pane:
 *
 *   #1  ONE numbered line is a person typing, not a dialog. The owner's own
 *       "1. rebuild the index" sitting unsent in the composer read as a modal
 *       and held every send into that session forever, while the client said
 *       "a dialog is open on the screen" about an idle pane. `pane.js
 *       detectPrompt` has always refused to call a single cursored numbered
 *       row a dialog; this one did not, so the daemon's two detectors
 *       contradicted each other on the same capture.
 *   #13 A dialog TALLER than the 20-row lookback was not seen at all — the
 *       cursored row of `ask-tall-desc-64.txt` is line 19 of 44 — and a
 *       person's message was pasted and submitted into a live question, lost
 *       with no transcript trace and the highlighted option answered for them.
 *       `lib/pane.js` dropped its own fixed lookback for exactly this capture
 *       in 2.59.1 (commit 384abc3); this module was left behind.
 *
 * So: ask the structural detector first (it reads the WHOLE pane and knows that
 * ordinary chrome drawn below a numbered run means the run is history), then
 * the footer marker for the clipped case, then the old cursored-row rule with
 * the missing ≥2-rows requirement as belt and braces for a dialog shaped in a
 * way `detectPrompt` is too strict to admit.
 */
function dialogWhy(arr, plain, last) {
  // ⚠ NOTHING ABOVE OR INSIDE A LIVE COMPOSER BOX IS A DIALOG (2026-10-02).
  // Claude Code draws a selector INSTEAD of the composer, never above one, so a
  // box drawn at the bottom means every numbered run and every footer phrase
  // over it is conversation: the person's own echoed `❯ 1. fix the backup job`
  // / `  2. then rerun the audit`, Claude's prose saying "press esc to cancel",
  // or a numbered draft still sitting in the box. Nets 2 and 3 read all of them
  // as a live selector, and since a modal hold has no ceiling every later send
  // — the Screen tab's typing included — waited until enough output scrolled
  // the history out of the lookback, which after a short reply is never. Net 1
  // (the structural detector) and the trust check still read the whole pane.
  //
  // ⚠ BUT FIRST CLAUDE CODE'S SIDE-QUESTION OVERLAY (`/btw`, 2026-12-02). It
  // holds the keyboard with no composer at all — c copies, f FORKS the
  // conversation, x clears its history, Esc closes it — and it read as 'busy',
  // which holds nothing: a message from the Conversation tab was pasted and
  // Entered into it, lost, and its letters acted on the overlay. Read by its
  // frame (lib/sidequestion overlayUp), and before the box rule, because the
  // inline TUI leaves the typed `❯ /btw …` above it, and that echo is no box.
  if (sideOverlayUp(plain)) return 'modal';
  // And the question which account the session goes on with (2.1.339 and later): no composer under
  // it either, and its highlighted row is "Exit Claude Code", so an Enter behind a pasted message
  // ends the session. Held whatever its rows say (pane.js accountDialogUp).
  if (accountDialogUp(plain)) return 'modal';
  const box = composerBox(plain, last);
  const regionFrom = box && box.bottom >= 0 ? box.bottom + 1 : Math.max(0, last - DIALOG_LOOKBACK);
  const region = plain.slice(regionFrom, last + 1);
  const prompt = detectPrompt(arr);
  // Trust first: it is a modal too, but it is the one with a destructive
  // default, and a caller that logs `why` should be able to say so. Recognised
  // by its rows, never by its sentence alone (see trustDialogUp).
  if (trustDialogUp(arr, plain, last, prompt)) return 'trust';
  // 1 — the sibling detector, whole pane, structural.
  if (prompt) return 'modal';
  // 2 — a live selector's footer near the bottom, with a numbered row ABOVE it.
  // (2026-10-02: "above", not "anywhere on the pane" — a footer phrase with a
  // numbered line somewhere below it is not drawn the way a selector draws.)
  const footer = region.findIndex((l) => DIALOG_FOOTER_RE.test(l));
  if (footer >= 0 && plain.slice(0, regionFrom + footer).some((l) => OPTION_ROW_RE.test(l))) return 'modal';
  // 3 — a cursored row backed by a second option row, in the bottom region.
  if (region.some((l) => SELECTOR_ROW_RE.test(l))
    && region.filter((l) => OPTION_ROW_RE.test(l)).length >= 2) return 'modal';
  // 4 — a selector drawn with no numbers at all (Claude Code's `hideIndexes`:
  // EnterPlanMode, the decline-first permission ask). Every net above needs a
  // numbered row, so a message sent while one was up was pasted into it and
  // lost. Read by its frame, never its words (pane.js detectUnnumberedSelector).
  // Not under a shell prompt: that is a dead claude's last frame, and the send
  // is the shell refusal's to answer, not a hold with no end.
  if (!shellPromptRow(plain[last]) && detectUnnumberedSelector(arr)) return 'modal';
  return null;
}

/**
 * Is this pane willing to accept a typed message right now?
 *
 * `ready` is the strict reading: the last non-blank line is the composer's
 * caret AND no dialog is up. `why` says which of the three reasons it is not:
 *
 *   'trust'  the fresh-cwd trust dialog (pre-selects "No, exit")
 *   'modal'  any other selector dialog — /model, a permission ask, a plan approval
 *   'busy'   no caret at all: a plain shell, a pane mid-redraw, an empty pane
 *
 * ⚠ 'busy' is NOT a liveness verdict and the send queue must not treat it as
 * one. The pane is for MODAL detection; the jsonl is the liveness signal
 * (spike: the busy marker is a randomised spinner verb). A session mid-turn
 * draws its caret exactly like an idle one, which is why this returns ready for
 * a spinning pane on purpose.
 *
 * An empty pane is 'busy', not ready — but again, only a modal blocks.
 */
function paneReadyForInput(lines) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let last = -1;
  for (let i = plain.length - 1; i >= 0; i--) { if (plain[i].trim()) { last = i; break; } }
  if (last < 0) return { ready: false, why: 'busy' };

  const dialog = dialogWhy(arr, plain, last);
  if (dialog) return { ready: false, why: dialog };

  const tail = plain[last];
  if (CARET_EMPTY_RE.test(tail) || CARET_TYPED_RE.test(tail)) return { ready: true, why: null };
  return { ready: false, why: 'busy' };
}

/** Does this pane state block a send outright? Only a dialog does. */
function paneBlocks(why) {
  return why === 'modal' || why === 'trust';
}

/** Whether a dialog is up that asks something now. The last frame of one, over the lines with which Claude Code has ended, does not. */
function dialogAsks(lines) {
  return !exitLinesShown(lines) && paneBlocks(paneReadyForInput(lines).why);
}

/**
 * Has Claude Code drawn its composer yet — i.e. is there an application in this
 * pane that will READ what we paste?
 *
 * ⚠ THE CARET IS NOT THE LAST LINE, and that is why this is a separate function
 * rather than `paneReadyForInput(...).ready`. On 2.1.258 the box is followed by
 * one to three status lines, every real session on this host included:
 *
 *   ────────────────────────────────────────
 *   ❯                                            <- the composer
 *   ────────────────────────────────────────
 *     [jotter] Fable 5.1 · ctx 43% · main ~5     <- statusline
 *     ⏵⏵ auto mode on (shift+tab to cycle)       <- mode hint
 *
 * `paneReadyForInput` reads the LAST non-blank line, so on this build its
 * `ready` is false for every live Claude pane there is. That costs nothing
 * where it is used — the daemon consumes only `.why`, and 'busy' blocks nothing
 * — but it means the existing verdict cannot answer "is Claude up yet", which
 * is the question the startup race turns on. So this scans the bottom REGION,
 * the same window the dialog rules already use.
 *
 * Deliberately generous about what counts: a dialog's own cursored row is a
 * caret too, and a pane showing the trust dialog has demonstrably got a running
 * Claude in it. Being sure the app is THERE is this function's whole job;
 * whether it may be typed into is `paneBlocks`', and that check comes first.
 */
function composerDrawn(lines) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let last = -1;
  for (let i = plain.length - 1; i >= 0; i--) { if (plain[i].trim()) { last = i; break; } }
  if (last < 0) return false;   // an empty pane has drawn nothing at all
  // ⚠ A SHELL PROMPT UNDER THE FRAME OUTRANKS THE CARET IN IT. When `claude`
  // dies without cleaning up — killed, crashed, out of memory — its last frame
  // stays on screen and the login shell `cc` falls through to prints its prompt
  // BELOW it. The caret row in that dead frame is still inside the lookback, so
  // this said "Claude is up", `submitRefusal` stood aside, and a chat message
  // was pasted and submitted to a root shell: the #15 class, by a second door.
  // Claude Code draws nothing under its own box at column 0, so a prompt there
  // is the shell's, and everything above it is history.
  if (shellPromptRow(plain[last])) return false;
  if (shellModeBox(plain, last)) return true;      // the box with `!` for its caret
  const from = Math.max(0, last - DIALOG_LOOKBACK);
  return plain.slice(from, last + 1).some((l) => CARET_EMPTY_RE.test(l) || CARET_TYPED_RE.test(l));
}

/**
 * Whether Claude Code's prompt box is drawn here whole, and not from rows that were on the lines [before] already. An
 * earlier run may have left its box; and a shell's prompt may be a caret too, with a line over it, under which a question
 * draws one of its own. What was there is there still, or has scrolled up.
 */
function boxDrawn(lines, before = null) {
  const [plain, was] = [lines, before || []].map((of) => of.map((l) => stripAnsi(String(l)).replace(/\s+$/, '')));
  const box = composerBox(plain, plain.findLastIndex((l) => l !== ''));
  if (!box || box.bottom < 0) return false;
  const over = plain.slice(0, box.caret + 1);
  return !was.some((_, up) => over.every((l, i) => l === was[up + i]));
}

/** What the row of the transcript view says, and what may stand at its right edge: that it shows all, or which hit of a search it is at. */
const VIEW_SAYS = 'Showing detailed transcript';
const VIEW_ENDS_RE = /^(?:verbose|\d+ of \d+)$/;
/**
 * The transcript view (ctrl+o), by its one row under the last rule, and what that says: Claude `works` on under it, or a dialog `waits` there. Its keys may be
 * shown in place of the row, which say neither. All above that is text, and may well be a dialog or a box. Or null.
 */
function transcriptView(lines) {
  const rows = lines.map((l) => stripAnsi(String(l)).trim()).filter(Boolean);
  const rule = rows.findLastIndex((l) => /^─{3}/.test(l));
  const [row = '', under = '', ...more] = rule < 0 ? [] : rows.slice(rule + 1);
  if (/^q\/ctrl\+o to exit\b/.test(row) && /^\? to close\b/.test(under)) return { works: false, waits: false };
  // As much of it as fits: what stands at the right edge is behind the cut then, and in a very narrow window the end of that has a row of its own.
  const [left, cut] = row.split('…').map((t) => t.replace(/[\s·]+$/, ''));
  const ends = cut !== undefined && (under ? [cut + under, `${cut} ${under}`] : [cut]).some((t) => VIEW_ENDS_RE.test(t));
  if (more.length || (under && !ends)) return null;
  if (/^dialog waiting\b/.test(row)) return { works: false, waits: true };
  // A status line can say that it shows something, too, and be cut: the less of this is known, the more of it has to stand there.
  const parts = left.split(' · ');
  const [goes, says = ''] = parts[0].startsWith('Show') ? ['', parts[0]] : parts;
  const enough = goes === 'working' ? 1 : ends ? 4 : goes ? 9 : Infinity;
  const view = says === VIEW_SAYS || (cut !== undefined && (ends || !cut) && says.length >= enough && VIEW_SAYS.startsWith(says));
  return view ? { works: goes === 'working', waits: false } : null;
}

/** What stands right under the box of the agents view; no row of a session's own says any of these first. */
const AGENTS_KEYS_RE = /^\s*enter to (?:collapse|create|expand|open|return|save)\b/;
/**
 * What of Claude Code's has the keyboard, and is no question, so that a message typed there would not come to the session: the `transcript` view;
 * a `helper`'s view, whose box writes to that helper; the `agents` view, whose box starts a new session; or another `panel`, with no box, by the key
 * that closes it. Or null.
 */
function viewUp(lines) {
  if (transcriptView(lines)) return 'transcript';
  const plain = lines.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const last = plain.findLastIndex((l) => l !== '');
  const box = composerBox(plain, last);
  if (!box || box.bottom < 0) {
    const [over = '', keys = ''] = plain.slice(0, last + 1).filter(Boolean).slice(-2);
    if (/^\s*enter to open · space to /.test(keys)) return 'agents';
    // In the last row, or begun in the one over it where the window is narrow.
    const closes = /\besc to (?:cancel|clear|close|exit|go back|quit|return)\b/.exec(`${over} ${keys.trimStart()}`);
    return closes && closes.index + closes[0].length > over.length ? 'panel' : null;
  }
  const under = plain.slice(box.bottom + 1, last + 1);
  const words = plain[box.caret].replace(/^❯\s*/, '');
  if (AGENTS_KEYS_RE.test(under.find(Boolean) || '') || words === 'describe a task for a new session') return 'agents';
  // Its hint is drawn dim. In the list under the box the one that is shown is filled; and where a low window has no room for that, Escape stops a helper that
  // is at work, and would interrupt the session.
  const hint = /^Message @\S+…$/.test(words) && stripAnsi(stripGhost(lines[box.caret])).trim() === '❯';
  return hint || listMark(under) === '◯' || under.some((l) => MODE_RE.test(l) && / · esc to stop\b/.test(l)) ? 'helper' : null;
}

/** The first row of the list of helpers under the box, which is the session itself. What does not fit is counted. */
const LIST_RE = /^(?:❯| ) ([◯●⏺]) main(?:\s+[↑↓] \d+ more)?$/;
/** A helper's row in it, with the time that it has taken; or how many are left out. */
const HELPER_RE = /^(?:❯| ) [◯●⏺] \S.*\s\d+[dhms]\b|^\s+[↑↓] \d+ more$/;
/** The row that says the mode, and which of vim's is on before that. */
const MODE_RE = /^\s*(?:-- [A-Z ]+ -- )?[⏵⏴⏸⏹▶]{1,2}\s/;
/** What stands over the list where it is not the mode: the keys for it. */
const LIST_KEYS_RE = /\bto (?:select|stop|view)\b/;
/**
 * The mark of the session itself in the list of helpers, filled where its own conversation is the one that is shown; or null where no list is. A status line can
 * read like a row of it, but the mode stands under that one and not over it. In a low window the helpers do not fit, and that first row is all there is.
 */
function listMark(under) {
  const at = under.findLastIndex((l) => LIST_RE.test(l));
  if (at < 0) return null;
  const over = under.slice(0, at).findLast(Boolean) || '';
  const behind = under.slice(at + 1).filter(Boolean);
  if (behind.some((l) => MODE_RE.test(l))) return null;
  return MODE_RE.test(over) || LIST_KEYS_RE.test(over) || (behind.length > 0 && behind.every((l) => HELPER_RE.test(l))) ? LIST_RE.exec(under[at])[1] : null;
}

/**
 * Whether the message box stands there, and so nothing that asks in its place. Under it is nothing but rows of its own (promptBackAfterMs): over a
 * question that nobody here can read may be the box of an earlier frame. And a row that says how to cancel, or two in a narrow window, is a
 * dialog's: with Tab pressed that is not known for one, and the command it asks about may have a box drawn in it. A helper's box is as good for that;
 * the one of the agents view says nothing of this session.
 */
function boxBack(lines) {
  const after = promptBackAfterMs(lines);
  return after !== null && (after === PROMPT_BACK_MS || statusAtEdge(lines)) && ['helper', null].includes(viewUp(lines))
    && !/\b(?:esc|again) to cancel\b/i.test(underBox(lines).map((l) => l.trim()).filter(Boolean).slice(-6).join(' '));
}

/** The rows under the box that is read, or all. */
function underBox(lines) {
  const plain = lines.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const last = plain.findLastIndex((l) => l !== '');
  const box = composerBox(plain, last);
  return plain.slice(box && box.bottom >= 0 ? box.bottom + 1 : 0, last + 1);
}

/** Whether the box on these lines is that of an earlier frame: it is there whole, and what stands under it is not what stands under the live one. A `❯` alone, with no rules, says neither. */
function boxPast(lines) {
  const plain = lines.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const box = composerBox(plain, plain.findLastIndex((l) => l !== ''));
  return !!box && box.bottom >= 0 && !boxBack(lines);
}

/** A rule, as over whatever else is drawn, or a row of the conversation. */
const NO_STATUS_RE = new RegExp(`^(?:[─━═▔╌┄]{3}|[●⏺❯>${SPINNER_NOW}] )`);

/**
 * Whether the rows at the edge under a box that is read are its status line's, which can be set to begin there (`"padding": -2`), or the one that is chosen
 * in the list of helpers, which begins with the session itself.
 */
function statusAtEdge(lines) {
  const plain = lines.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const last = plain.findLastIndex((l) => l !== '');
  const box = composerBox(plain, last);
  const under = box ? plain.slice(box.bottom + 1, last + 1) : [];
  const list = listMark(under) !== null;
  return !!box && !under.some((l) => NO_STATUS_RE.test(l) && !(list && /^❯ [◯●⏺] \S/.test(l)));
}

/**
 * Is this (last, right-trimmed) row a SHELL's prompt rather than Claude Code's
 * own furniture?
 *
 * Stricter than `shellPrompt` on purpose, because it has to be safe to read under
 * a LIVE composer: Claude Code's status line can end in `%` (`ctx 43%` with no
 * branch after it) and its other rows end in anything, but every row it draws
 * below the box is indented — `  [name] Fable 5.1 · ctx 43%`, `  ⏵⏵ auto mode
 * on…`, `  ? for shortcuts` — while a shell prints its prompt from column 0.
 * The rules, the caret row and a dialog's own rows are never a prompt.
 */
function shellPromptRow(row) {
  const s = String(row || '');
  if (!s || /^\s/.test(s)) return false;
  if (!SHELL_PROMPT_RE.test(s)) return false;
  if (CARET_ROW_RE.test(s) || RULE_RE.test(s)) return false;
  return true;
}

/**
 * Whether the pane's last row is such a prompt and nothing else: the cursor stands on it, behind a blank. After a row
 * that was printed and only ends like one (a banner's `#####`, a reply's `Coverage is now 85%`) it is on the next one,
 * and right behind it while a progress bar is drawn. `cursor` is tmux's, from the same moment as `lines`.
 */
function atShellPrompt(lines, { x, y }) {
  const plain = lines.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const last = plain.findLastIndex((l) => l !== '');
  return last >= 0 && y === last && x > signsIn(plain[last]) && shellPromptRow(plain[last]);
}
/**
 * For how long after its start a Claude Code may have drawn nothing yet, going by the cursor, which the Enter at a shell's
 * prompt leaves at the start of a row. In ms, and 0 when it is not there: one that has drawn its box has it in that.
 * In sight, under everything else, and with no box there, that has no end: with CLAUDE_CODE_ACCESSIBILITY it is there under
 * a few dialogs, too (`/fast`, `/effort`, `/mobile`), which take no message; in the last row, where one fills the pane.
 * Out of sight, or with other rows under it, it says so for half a minute: a shell goes on like that in the last frame of one
 * that was killed. On a very busy machine a start takes up to ten seconds; any puts it out of sight 0.04 s before it draws.
 * A box there may be an earlier run's, or its own after all, if it leaves the cursor like that. A row between them that
 * begins at the edge or names `claude` is most likely the prompt that this was typed at. Any other may be either's: that says
 * something for ten times as long as a box takes to be drawn (2.1.355: 0.52 s at worst), and for less than a message waits
 * for one.
 */
function asEnterLeftItMs(lines, { x, y, shown }) {
  if (x !== 0) return 0;
  const plain = lines.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const last = plain.findLastIndex((l) => l !== '');
  const under = shown && (y > last || y === lines.length - 1);
  if (promptBackAfterMs(lines) === null) return under ? Infinity : 30_000;
  if (!under) return 5_000;
  const box = composerBox(plain, last);
  const between = plain.slice((box ? box.bottom : unreadBoxBottom(plain, last)) + 1, last + 1);
  return between.some((l) => /^\S/.test(l) || startsClaude(l)) ? 30_000 : 5_000;
}
const SIGNS = new Intl.Segmenter('en', { granularity: 'grapheme' });
/** How many signs of a row take up room: an accent that is a character of its own (`e\u0301`) stands on the letter before it. */
function signsIn(row) { return [...SIGNS.segment(row)].filter(({ segment }) => segment.replace(INVISIBLE_RE, '')).length; }

/**
 * ─── PASTE SETTLED ─────────────────────────────────────────────────────────
 *
 * ⚠ THE P1 THIS SECTION EXISTS FOR (reported 2026-09-16, after 3.0.7 shipped
 * the `starting` gate): "im still seeing some errors with the first chat sent
 * during a new session being stuck in the screen views text box but not sent".
 *
 * Swept against the REAL `claude` 2.1.258 in the daemon's own WORKDIR, launched
 * exactly the way `POST /v1/sessions` launches it, pasting exactly the way
 * `sendTextToPane` pastes (load-buffer | paste-buffer -p -d, 50 ms, Enter), 30 ms
 * pane samples, outcome read from the transcript rather than the pane. 53 runs:
 *
 *   paste AFTER the composer, +0 ms to +3000 ms      31/31 submitted, clean
 *   paste ~2.0 s to ~0.85 s BEFORE the composer       6/6  STUCK IN THE BOX
 *   paste ~0.6 s to ~0.3 s BEFORE the composer        4/4  lost without trace
 *
 * So the bug is not a window AFTER the composer — there is none. It is the
 * middle band, and it is the owner's screenshot exactly: the bytes sit in the
 * pty until the TUI starts reading, the TUI renders them into the composer the
 * instant it paints, and the `\r` that rode with them is dropped. Text in the
 * box, no turn, no transcript record, and nothing on fire anywhere.
 *
 * The gate alone cannot close that band, because a send can reach a pane with no
 * composer three ways it does not control: the 20 s startup grace expiring on a
 * loaded host (measured in production 2026-09-17 23:54:49Z — `typing: mcserver:
 * no composer 22s after launch`, then the owner's first message 82 ms later), a
 * session created by `cc`/`huginn <name>` rather than by the route (never marked
 * at all), and a rename inside the grace. So the delivery path itself checks:
 * after pasting, WAIT until the pane visibly holds what was pasted, and only
 * then press Enter. Re-swept with that check in place, the stuck band is gone
 * (0/9 stuck; the four sends with bytes left to catch all submitted).
 */

/** How long a paste may take to become visible before Enter goes anyway. */
const PASTE_SETTLE_MS = 3_000;
/** How often the settle check re-reads the pane. One capture-pane each. */
const PASTE_SETTLE_POLL_MS = 50;
/** How long after Enter the composer has to empty before that is worth logging. */
const SUBMIT_CONFIRM_MS = 1_000;
const SUBMIT_CONFIRM_POLL_MS = 100;
/** A look this long after the one before was held up, and its picture may be as old: so many more are needed then. */
const SUBMIT_CONFIRM_HELD_MS = 500;
const SUBMIT_CONFIRM_LOOKS = 4;

/**
 * ─── THE GHOST IS NOT A DRAFT ──────────────────────────────────────────────
 *
 * ⚠ P-14 (2026-09-19). Claude Code draws an inline SUGGESTION in an empty
 * composer — the last thing you typed here, offered back in dim text, taken
 * with →. The raw row is
 *
 *   '\x1b[39m❯\xa0\x1b[2mrun sleep 10 in the background then say doneB\x1b[0m'
 *
 * with the cursor still at column 2: the box is EMPTY and Claude Code is
 * proposing something. Strip the escapes and it is indistinguishable from
 * somebody's half-typed sentence, which is exactly what `composerHoldsDraft`
 * said about it (verified against a live pane: `composerText` = the suggestion,
 * `composerEmpty` = false, `composerHoldsDraft` = true). The 3.5.1 belt-and-
 * braces — text AND a live-view keypress inside 60 s — saves it only for
 * somebody who has NOT just used the Screen tab, which is the one person the
 * guard is for. A phantom `blockedBy:"draft"` holds their next message for a
 * minute over a suggestion nobody typed.
 *
 * The tell is the dim attribute itself (SGR 2), so the pane has to be captured
 * WITH its escapes (`tmux capture-pane -e`) and the dim runs dropped before the
 * text is read. `\x1b[0m` and `\x1b[22m` end a run; a multi-parameter SGR is
 * read parameter by parameter, because `\x1b[2;37m` is one sequence saying two
 * things.
 *
 * ⚠ THE CARET AND THE WHITESPACE ARE NEVER DROPPED, whatever they are drawn in.
 * `composerText` finds the box by its `❯`, and a build that dimmed the caret
 * would make this function delete the composer — turning the draft guard off
 * silently, which is worse than the bug it fixes. Whitespace is kept for the
 * same structural reason; `squashPane` removes it from the comparison anyway.
 *
 * ⚠ AND CLAUDE CODE DOES DIM ITS CARETS: BOTH OF THEM, WHILE IT IS WORKING
 * (read from the 2.1.316 bundle, 2026-11-03: the prompt char is drawn
 * `dimColor: isLoading`, and the shell-mode one `{color: "bashBorder",
 * dimColor: isLoading, children: "!\xA0"}`). The `❯` was kept already; the `!`
 * was not, so a box in shell mode read while Claude was busy lost its caret
 * here, `composerBox` could not find it, and the composer was read off whatever
 * `❯` row sat higher up. So a `!` that is the FIRST thing on its row — column 0,
 * where the shell-mode caret is drawn and a ghost never starts — is kept too.
 *
 * The SGR parameters are read by `sgrDim`, which skips a colour's operands: a
 * truecolor foreground is `38;2;R;G;B`, and its `2` is not the dim attribute.
 *
 * A capture taken WITHOUT `-e` carries no escapes at all, so this is a no-op on
 * one — every existing caller and fixture reads exactly as it did.
 */
const ESC = '\u001B';
function stripGhost(line) {
  const s = String(line || '');
  if (!s.includes(ESC)) return s;
  let out = '';
  let dim = false;
  let i = 0;
  while (i < s.length) {
    if (s[i] === ESC && s[i + 1] === '[') {
      let j = i + 2;
      while (j < s.length && !(s[j] >= '@' && s[j] <= '~')) j++;
      if (j < s.length && s[j] === 'm') dim = sgrDim(s.slice(i + 2, j), dim);
      i = j < s.length ? j + 1 : s.length;
      continue;
    }
    const ch = s[i];
    if (!dim || ch === '❯' || /\s/.test(ch) || (ch === '!' && out === '')) out += ch;
    i++;
  }
  return out;
}

/**
 * Whether text is dim after one SGR sequence (its parameters, `params`), given
 * whether it was dim before.
 *
 * ⚠ A COLOUR'S OPERANDS ARE NOT ATTRIBUTES (2026-11-03). tmux 3.6b writes a
 * truecolor cell as `\x1b[38;2;253;93;177m` and a 256-colour one as
 * `\x1b[38;5;2m` (captured on a private socket), and the old reading took every
 * parameter on its own: the truecolor selector `2`, or colour index 2, turned
 * dim ON, and the `\x1b[39m` that follows a coloured caret never turned it off.
 * On a host whose panes draw in truecolor, the shell-mode caret's `bashBorder`
 * colour made everything typed after it read as a ghost — an EMPTY box to the
 * check that a shell command may only go into an empty one. So 38/48/58 take
 * their operands with them (`5;n`, `2;r;g;b`), and a colon-form parameter
 * (`38:2::r:g:b`, `4:3`) is one parameter, never the dim attribute.
 */
function sgrDim(params, dim) {
  const parts = String(params).split(';');
  for (let k = 0; k < parts.length; k++) {
    const part = parts[k];
    if (part.includes(':')) continue;
    const n = Number(part === '' ? '0' : part);
    if (n === 38 || n === 48 || n === 58) {
      const mode = Number(parts[k + 1]);
      k += mode === 5 ? 2 : mode === 2 ? 4 : 0;
      continue;
    }
    if (n === 2) dim = true;
    else if (n === 0 || n === 22) dim = false;
  }
  return dim;
}

/**
 * The composer's own content, as opposed to anything else with a caret on it.
 *
 * ⚠ AND IT IS THE **LAST** CARET, NOT THE FIRST. Claude Code echoes a SUBMITTED
 * message above the box with the same `❯` glyph, so a rule that reads the bottom
 * REGION — which is what `composerDrawn` and the dialog rules correctly do —
 * sees every successful send as text still sitting in the composer. That cost a
 * whole sweep: nine runs came back "submitted AND reappeared in the box" when
 * the box was empty in every one of them. Scanning UP from the bottom finds the
 * composer first, because the echo is above it and the status lines below carry
 * no caret.
 *
 * Wrapped input continues on the rows beneath the caret with no caret of their
 * own, so they are joined in, stopping at the box's closing rule.
 *
 * Returns null when there is no composer at all — a plain shell, a pane still
 * booting — which is a different answer from "the composer is empty" and the
 * callers below rely on the difference.
 */
//
// ⚠ A RULE IS A ROW THAT STARTS AT COLUMN 0 (2026-10-02). This used to be
// tested on the TRIMMED row, and the trim is what removed the only thing that
// tells the box's own rule from a line of the message: Claude Code draws its
// rules from column 0 and every continuation row of the composer indented by
// two. A short message with a markdown rule or a setext underline in it —
// `## Plan` / `---` / `step one…`, `Status` / `======` / `all green` — was cut
// at the `---`, neither probe was found in what was left, the recovery called
// the box "somebody's draft" and chose 'leave', and the message sat in the box
// unsent while the POST answered delivered:true.
const RULE_RE = /^[─━—–_=-]{3,}$/;
const CARET_ROW_RE = /^\s*❯/;
// The composer's input row in SHELL MODE. A `!` typed into an empty box (or a
// paste that starts with one) switches Claude Code 2.1.302 into it: the box's
// `❯` is drawn as `!` (`mode==="bash" ? "!\xA0" : [pointer, "\xA0"]`), the
// footer reads `! for shell mode`, and Enter runs the box as a shell command.
const SHELL_CARET_ROW_RE = /^!(?:\s|$)/;

/**
 * Where the live composer BOX is: its top rule, its caret row, its closing rule.
 *
 * ⚠ FOUND BY ITS STRUCTURE, NOT BY THE LAST CARET GLYPH (2026-10-02). The box
 * is a column-0 rule with the caret row directly under it — every real capture
 * in test/fixtures/prompts draws it that way, and neither an echoed message
 * (a blank row above it) nor a dialog's cursored row (a title or blank above
 * it) does. The bottom-most caret was the old rule, and a message with a line
 * of its own that starts with `❯` — a terminal snippet pasted in, drawn as the
 * continuation row `  ❯ hello world` — moved "the composer" down onto that row.
 * The probes were never found in what it read, the recovery chose 'leave', and
 * the person's retry was then swallowed as a duplicate of a message that had
 * never been sent.
 *
 * Null when no such box is drawn in the bottom region; callers fall back to
 * what they did before, so a pane shaped some other way reads as it always did.
 *
 * ⚠ AND THE BOX IN SHELL MODE IS THE SAME BOX (`shellMode`). Its caret row
 * starts with `!` instead of `❯`, and a rule for the box that only knew the `❯`
 * saw no composer at all once the last echoed `❯` had scrolled out of the
 * lookback: no draft to hold for, no shell refusal, a paste that "landed" in
 * the bottom rows — and an Enter that ran the message as a root shell command.
 * The `!` row counts only with the box's closing rule under it as well.
 *
 * ⚠ AND THE TOP RULE MAY CARRY LABELS (Train N, lib/pane boxTopRule). Claude Code 2.1.322 writes
 * fast mode, the effort, "ultracode" or "History n/m" into it (`────── ◉ xhigh · /effort ─`), and
 * cuts them at a narrow width into a row that starts with a space. Read as no rule, the box was
 * not seen at all: a `!` box under such a top was no shell mode, and the pump typed a message and
 * its Enter into it, the slash queue `/context`. A labelled top counts only over the box's plain
 * closing rule; a top read neither way is no box, as before (`labelled` says which it was).
 *
 * ⚠ AND A BOX NO READING KNOWS ENDS THE SEARCH (Train N, unreadTop). Skipped, a box under a top in
 * any other shape let the scan go on up to an OLDER box, a frame the renderer left higher on the
 * screen after a resize (top rule, `❯`, closing rule), and that old box was read as THE box: under
 * a `!` box no reading knows the old `❯` said "no shell mode", the pump typed a message and its
 * Enter into shell mode, the shell path a stray `!`. So an input row over a plain closing rule, whose
 * row above looks like a top rule boxTopRule does not take, is a box nothing can read (`unread`).
 * The scan notes it and goes on up, and past it a box is returned ONLY in shell mode: a `!` box,
 * where the pump and the slash queue type nothing, read as 3.30.7 read it (a person's `!` box over
 * rows that only look like a box, a diff or a table row over a menu's `❯ /model`, stays the box and
 * keeps its shell mode). A `❯` box above it, or none, is no box: never more typing than before.
 * (lib/pane boxBottomRow keeps its own scan: it only finds where the footer's mode hint is, and a
 * hint that counts work holds the restart's first /exit, a hold no box would drop.)
 */
function composerBox(plain, last) {
  const from = Math.max(1, last - DIALOG_LOOKBACK);
  let unread = false;
  for (let i = last; i >= from; i--) {
    const shellMode = SHELL_CARET_ROW_RE.test(plain[i]);
    if (!(shellMode || CARET_ROW_RE.test(plain[i]))) continue;
    let bottom = -1;
    for (let j = i + 1; j <= last; j++) { if (RULE_RE.test(plain[j])) { bottom = j; break; } }
    const top = boxTopRule(plain[i - 1], bottom >= 0 ? plain[bottom] : undefined);
    if (!top) {
      if (bottom >= 0 && unreadTop(plain[i - 1], plain[bottom])) unread = true;
      continue;
    }
    if (shellMode && bottom < 0) continue;
    if (unread && !shellMode) return null;
    return { top: i - 1, caret: i, bottom, shellMode, labelled: top === 'labelled' };
  }
  return null;
}

/**
 * Does `row`, over an input row, LOOK like the top rule of the box `closing` closes, in a shape
 * boxTopRule does not take (composerBox asks only then)? A run of rule characters anywhere in it,
 * or the cut shape: one space, then text, the row about as wide as the closing rule (a wide
 * character on screen is one character in a capture). Never a row that opens with two spaces (the
 * draft's own next row: Claude Code indents the box's text under its caret, so a `❯` quoted in a
 * draft has a row of the draft over it) nor an input row (the draft's first row): such a `❯` lets
 * the scan go on up to the box's real caret row, as before.
 */
function unreadTop(row, closing) {
  const r = String(row === undefined || row === null ? '' : row);
  if (!r.trim() || /^\s\s/.test(r) || CARET_ROW_RE.test(r) || SHELL_CARET_ROW_RE.test(r)) return false;
  if (RULE_RUN_RE.test(r)) return true;
  return /^ \S/.test(r) && r.length <= closing.length && r.length >= closing.length - UNREAD_TOP_SLACK;
}
// How much narrower than the closing rule a cut top may be in a capture and still look like one.
const UNREAD_TOP_SLACK = 8;

/**
 * The glyphs Claude Code's working row opens with, as a character class: lib/pane's SPINNER_GLYPHS,
 * the one list its SPINNER_RE is built from (the sparkles and asterisks its spinner turns through,
 * `·` among them, and the clock glyphs ◴◵◶◷), and its live notice row's (Train N, N4): `∴`, the
 * thinking row's (`∴ Thinking…`), and `∷` and `∵`, the frames that row turns through with it
 * (∴ ∷ ∵ ∷, `∷` alone when motion is reduced), as the compacting row drawn in place of the spinner
 * does (`∵ Compacting conversation…`, read in Claude Code 2.1.322).
 */
const WORK_GLYPH = `[${SPINNER_GLYPHS}∴∷∵]`;
/**
 * Claude Code's working row: a glyph, then a verb that ends in an ellipsis (`✻ Thinking…`, or a
 * task's own words, `✶ Running the quit tests…`), whatever follows on the row, since a narrow pane
 * wraps the parenthesis (`(3m 52s · ↓ 9.1k tokens)`) anywhere.
 */
const WORKING_ROW_RE = new RegExp(`^\\s*${WORK_GLYPH}\\s+\\S[^…]*…`);
/**
 * Any row that opens with a glyph, alone or with a space after it. It is Claude Code's working row
 * with no ellipsis too (`✧ Running 2 agents`, `✧ Spawning 3 agents`, a verb the pane's width cut
 * before its ellipsis), unless it is a finished row (FINISHED_ROW_RE).
 */
const GLYPH_ROW_RE = new RegExp(`^\\s*${WORK_GLYPH}(?:\\s|$)`);
/**
 * A finished row: a past-tense word, "for" and a duration, whatever follows (`✻ Worked for 6s · 1
 * shell still running`, `✻ Baked for 1m 3s`, `✻ Waited for 6s`, `∴ Thought for 3s (ctrl+o to show
 * thinking)`), the one finished shape the captured screens show. Past tense is a word that ends in
 * "ed", or "Thought"; any other word is no finished row, and the restart holds.
 */
const FINISHED_ROW_RE = new RegExp(`^\\s*${WORK_GLYPH}\\s+(?:\\p{L}+ed|Thought)\\s+for\\s+\\d+(?:ms|[smhd])(?:\\s+\\d+(?:ms|[smhd]))*(?:\\s|$)`, 'iu');
/**
 * `*`, `+` and `·` double as text: they open a markdown list's rows (`* item`, `+ item`, `· item`)
 * and a diff's (`+    return x;`, and `+` alone for an added blank line, in a Bash tool's git
 * diff), and `·` is also the separator Claude Code puts inside its rows (`⎿  Monitor started · task
 * … · timeout 600s`), which a narrow pane's wrap can move to a row's start. A row one of them opens
 * (TEXT_GLYPH_ROW_RE) counts by itself only with an ellipsis (WORKING_ROW_RE), a "Waiting for"
 * start (WAITING_ROW_RE) or a first word that ends in "ing" (`· Running 2 agents`,
 * TEXT_GLYPH_COUNTS_RE). Any other, the glyph alone included, counts only when the rows under it
 * carry it on to an ellipsis, as a finished row's do, so a verb the width split still holds. Every
 * other glyph row counts unless it is a finished row.
 */
const TEXT_GLYPH_ROW_RE = /^\s*[*+·∷](?:\s|$)/;
const TEXT_GLYPH_COUNTS_RE = /^\s*[*+·∷]\s+\S*ing(?:\s|$)/i;
// `∷` keeps the text glyphs' rule (Train N, N4): it is also the glyph of a notice that is no longer
// live, which may stay above an idle box, so it counts only as they do.
/**
 * Progress rows Claude Code draws with no working glyph (Train N, N4, read in Claude Code 2.1.322):
 * the compacting row with its notice glyph hidden (`  Compacting conversation…`, in place of the
 * spinner), and the agents row, whose tool bullet blinks to a space while they run (`● Running 2
 * agents…`, `  Running 3 Explore agents…`). Only the row's start is read: the words and their
 * ellipsis.
 */
const NO_GLYPH_WORK_RE = /^\s*(?:[●⏺]\s+)?(?:Compacting conversation|Running \d+ (?:\S+ )?agents)…/;
/**
 * The same words with nothing after them (Train O, O3): the row as the terminal cuts it at the
 * pane's width right before its ellipsis. Claude Code draws the ellipsis glued to the last word
 * (`agents…`, `conversation…`), so its own word wrap never parts them, and a row of its that ends on
 * the word is that cut: the ellipsis starts the very next row (NO_GLYPH_TAIL_RE), and only then does
 * the row count. Read on its own, the row's end matched a reply's prose that wraps right after the
 * word, or a reply line that ends there, whose next row holds its next word, a blank or nothing, and
 * the restart held for as long as that text stayed on the screen.
 */
const NO_GLYPH_CUT_RE = /^\s*(?:[●⏺]\s+)?(?:Compacting conversation|Running \d+ (?:\S+ )?agents)$/;
const NO_GLYPH_TAIL_RE = /^\s*…/;
/**
 * A row that cannot carry on the row above it cut by the width: a blank row, another glyph row, `⎿`
 * (a tool's result or a tip under a row) in any column, Claude Code's own screen at column 0 (the
 * `❯` caret, the `●` message bullet, the `⏵` mode hint, a box edge), or a row that is a rule and
 * nothing else. The same characters further in may be the verb's next part, indented under it, as
 * code and punctuation may.
 */
const NOT_VERB_TAIL_RE = new RegExp(`^(?:\\s*$|\\s*${WORK_GLYPH}(?:\\s|$)|\\s*⎿|[❯●⏵─-╿]|\\s*[─-╿]+$)`);
/**
 * A glyph row that waits on work to finish (`✧ Waiting for 1 dynamic workflow to finish`, captured
 * live), with or without an ellipsis: a turn still runs. Only the row's start is read, since a
 * narrow pane wraps the rest away; when in doubt, the restart holds.
 */
const WAITING_ROW_RE = new RegExp(`^\\s*${WORK_GLYPH}\\s+Waiting for\\b`, 'i');

/**
 * Does Claude Code's working row show anywhere above the composer box, from the box's top rule up
 * to the top of the screen? The restart's quit asks it of the read that goes with an /exit's Enter
 * (Train M, M3): a turn Claude Code starts on its own (a task's notification fires no prompt hook,
 * so the session's state word stays idle) shows there before any transcript says so.
 *
 * Any row WORKING_ROW_RE or WAITING_ROW_RE matches counts, at any height: a task list under the
 * row put it 13 rows up, past the 12 rows this once read, and a 44-column pane wrapped the real
 * row after "9.1k", which a pattern for the whole row refused. So does any other glyph row
 * (GLYPH_ROW_RE) but a finished one (FINISHED_ROW_RE) or one `*`, `+` or `·` opens without an
 * "-ing" first word (TEXT_GLYPH_COUNTS_RE); those count when the rows under them, down to a row
 * that cannot carry them on (NOT_VERB_TAIL_RE), bring a verb the width cut on to its ellipsis. A row counted wrongly only holds the restart; a
 * row missed lets an Enter go while Claude Code runs a turn. No lines, or no box drawn: true,
 * since no read says that no turn runs.
 *
 * The progress rows drawn with no glyph count by NO_GLYPH_WORK_RE, and such a row cut right before
 * its ellipsis (NO_GLYPH_CUT_RE) only when the ellipsis starts the row under it (Train O, O3): a
 * reply row that ends on the same words is no turn.
 */
function workingRowShows(lines) {
  if (!lines) return true;
  const arr = Array.isArray(lines) ? lines : String(lines).split('\n');
  // Rows as the `-e` capture gives them carry colour escapes around the glyph, and may carry them
  // inside the verb: they are stripped here, before any pattern reads a row.
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let last = -1;
  for (let i = plain.length - 1; i >= 0; i--) { if (plain[i].trim()) { last = i; break; } }
  const box = last >= 0 ? composerBox(plain, last) : null;
  if (!box) return true;
  for (let i = 0; i < box.top; i++) {
    const row = plain[i];
    if (WORKING_ROW_RE.test(row) || WAITING_ROW_RE.test(row) || NO_GLYPH_WORK_RE.test(row)) return true;
    // A row with no glyph cut right before its ellipsis: the ellipsis starts the next row, still above the box.
    if (NO_GLYPH_CUT_RE.test(row) && i + 1 < box.top && NO_GLYPH_TAIL_RE.test(plain[i + 1])) return true;
    if (!GLYPH_ROW_RE.test(row)) continue;
    if (TEXT_GLYPH_ROW_RE.test(row) ? TEXT_GLYPH_COUNTS_RE.test(row) : !FINISHED_ROW_RE.test(row)) return true;
    // A finished row, or a `*`, `+` or `·` row with no -ing verb: the width may have cut a verb before its ellipsis.
    for (let j = i + 1; j < box.top && !NOT_VERB_TAIL_RE.test(plain[j]); j++) {
      if (plain[j].includes('…')) return true;
    }
  }
  return false;
}

/** Is the composer box drawn, and in shell mode? (`plain` rows, `last` non-blank.) */
function shellModeBox(plain, last) {
  const box = last >= 0 ? composerBox(plain, last) : null;
  return !!(box && box.shellMode);
}

/**
 * ⚠ A `!` BOX NO READING FINDS (Train N). composerBox reads a top rule only in the shapes lib/pane
 * boxTopRule knows. Under a top in any other shape (a label five columns in, a wide character in a
 * label, two rule characters after it, a cut row too narrow) a box in shell mode was no box at all,
 * so no shell mode: the pump typed a message and its Enter into it, the slash queue `/context`, and
 * shell mode RUNS what its Enter submits. So when composerBox finds no box, a `!` row at column 0
 * over a plain rule that no caret row follows (the closing rule of the box it could not read, with
 * only the `!` row's own lines between them) is shell mode to every send gate (composerShellMode,
 * enterRefusal). It never lends composerDrawn a box, but an empty caret row in the lookback above
 * (a cut box in the history) does, through composerDrawn's caret-row fallback, and composerText
 * then reads that row's empty box: so sendTextToPane's shell-command path asks this itself, and
 * answers 409 before anything is typed, rather than pasting the command into a box no reading
 * knows. A `!` echoed in the history above a box composerBox does find is never asked.
 *
 * Called with a capture alone (the export), it reads that capture as composerShellMode does.
 */
function unreadShellBox(plain, last) {
  if (last === undefined) {
    const arr = Array.isArray(plain) ? plain : String(plain || '').split('\n');
    const rows = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
    let end = -1;
    for (let i = rows.length - 1; i >= 0; i--) { if (rows[i].trim()) { end = i; break; } }
    return unreadShellBox(rows, end);
  }
  if (last < 0 || composerBox(plain, last)) return false;
  const from = Math.max(0, last - DIALOG_LOOKBACK);
  for (let j = last; j >= from; j--) {
    if (SHELL_CARET_ROW_RE.test(plain[j]) || CARET_ROW_RE.test(plain[j])) return false;
    if (!RULE_RE.test(plain[j])) continue;
    // The lowest plain rule, with no caret row under it: the box it closes is the `!` row's when the
    // nearest caret row above it, with no rule between them, is a `!` row.
    for (let i = j - 1; i >= Math.max(0, j - DIALOG_LOOKBACK); i--) {
      if (RULE_RE.test(plain[i]) || CARET_ROW_RE.test(plain[i])) return false;
      if (SHELL_CARET_ROW_RE.test(plain[i])) return true;
    }
    return false;
  }
  return false;
}

/**
 * Is the session's composer in SHELL MODE, where Enter runs what is in the box
 * as a shell command? (See composerBox, and unreadShellBox for a `!` box under
 * a top no reading knows.) Nothing may be submitted into it: the message would
 * run as a command in the session's directory.
 */
function composerShellMode(lines) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let last = -1;
  for (let i = plain.length - 1; i >= 0; i--) { if (plain[i].trim()) { last = i; break; } }
  return shellModeBox(plain, last) || unreadShellBox(plain, last);
}

// A RULE ROW WITH OR WITHOUT WORDS IN IT: a run of the rule's characters anywhere
// in the row (`───── ◐ medium · /effort ─`). composerBox takes a labelled top
// rule only in the shapes lib/pane boxTopRule knows; any other such row is a
// box this reading does not recognize.
const RULE_RUN_RE = /[─━—–_=-]{3,}/;

/**
 * Is the last caret row composerText's fallback found the caret row of a pane
 * that draws NO box (`boxless`, applyLadder's keysLook, Train M)? Not when a rule
 * row sits under it: a box is drawn that composerBox did not recognize (a top
 * rule in a shape it does not know, or a box taller than the lookback), and the row is a line of the
 * draft in it. Nor when the lookback did not reach the top of the box it opens:
 * the nearest rule row above it lies above the lookback, or is not the row right
 * over it (a `❯` quoted inside a taller draft). A pane with no rule row at all
 * reads as before.
 */
function boxlessCaret(plain, caret, last, from) {
  for (let i = caret + 1; i <= last; i++) { if (RULE_RUN_RE.test(plain[i])) return false; }
  let r = caret - 1;
  while (r >= 0 && !RULE_RUN_RE.test(plain[r])) r--;
  return r < 0 || (r === caret - 1 && r >= from);
}

// `drawnOnly`: the text of a DRAWN box (composerBox) or null, never the fallback
// to the last caret row below, which reads a dialog's or the `/model` picker's
// cursored row as a box (applyLadder's clean-up decides on the box first).
// `boxless`: the fallback only where no box is drawn around its caret row
// (boxlessCaret), else null: a person's draft in a box composerBox does not
// recognize, whose last row quotes `❯` or `❯ s`, is not read as the daemon's
// own text. composerBox and every other caller read as before.
function composerText(lines, { dropGhost = false, drawnOnly = false, boxless = false } = {}) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  const plain = arr.map((l) => stripAnsi(dropGhost ? stripGhost(l) : String(l)).replace(/\s+$/, ''));
  let last = -1;
  for (let i = plain.length - 1; i >= 0; i--) { if (plain[i].trim()) { last = i; break; } }
  if (last < 0) return null;
  // The side question's overlay replaces the composer: the inline TUI's echo of
  // the typed `❯ /btw …` above it is history, not somebody's draft (dialogWhy).
  if (sideOverlayUp(plain)) return null;
  const from = Math.max(0, last - DIALOG_LOOKBACK);
  // The box is found on the rows as drawn, the way every other reader finds it: `dropGhost` drops
  // dim text, and Claude Code draws the labels in a top rule dim (the effort, "History n/m").
  const drawn = dropGhost ? arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, '')) : plain;
  let drawnLast = -1;
  for (let i = drawn.length - 1; i >= 0; i--) { if (drawn[i].trim()) { drawnLast = i; break; } }
  const box = composerBox(drawn, drawnLast);
  let caret = box ? box.caret : -1;
  if (caret < 0 && !drawnOnly) {
    for (let i = last; i >= from; i--) { if (CARET_ROW_RE.test(plain[i])) { caret = i; break; } }
    if (caret >= 0 && boxless && !boxlessCaret(plain, caret, last, from)) return null;
  }
  if (caret < 0) return null;
  // The `!` of shell mode is the box's mode, like the `❯`, not text in it.
  const out = [plain[caret].replace(box && box.shellMode ? /^!\s?/ : /^\s*❯\s?/, '')];
  const end = box && box.bottom >= 0 ? Math.min(last, box.bottom - 1) : last;
  for (let i = caret + 1; i <= end; i++) {
    if (RULE_RE.test(plain[i])) break;   // column 0 only — see RULE_RE
    out.push(plain[i]);
  }
  return out.join('\n');
}

/**
 * The characters Claude Code 2.1.302 calls invisible — `k()` in the classifier
 * its prompt submit runs (read from the binary), less TAB and LF. Some it always
 * removes, some only out of context (a joiner inside an emoji or an Indic word
 * stays); either way a pane may not show them.
 */
const INVISIBLE_RE = /[\u0000-\u0008\u000B-\u001F\u007F-\u009F\u00AD\u034F\u061C\u115F\u1160\u17B4\u17B5\u180B-\u180F\u200B-\u200F\u2028-\u202E\u2060-\u206F\u3164\uFE00-\uFE0F\uFEFF\uFFA0\uFFF0-\uFFFB\u{1107F}\u{13430}-\u{1343F}\u{16FE4}\u{1BCA0}-\u{1BCA3}\u{1D173}-\u{1D17A}\u{E0000}-\u{E0FFF}]/gu;

/**
 * Comparison spelling for pane text: ANSI stripped and ALL whitespace removed.
 *
 * Whitespace goes because tmux wraps a long line at the pane width with no
 * separator at all, so a 200-character message arrives as three rows split
 * mid-word. Removing whitespace from both sides of the comparison makes the
 * wrap invisible instead of making the match impossible.
 *
 * ⚠ AND THE INVISIBLE CHARACTERS GO TOO (INVISIBLE_RE). Claude Code 2.1.30x will
 * not submit a prompt holding them: it removes them, puts the rest back in the
 * box, and sends nothing — and its renderer draws some of them not at all. With
 * them left in, a message carrying one either never "landed" (the recovery left
 * it in the box, and every retry pasted another copy) or "left the box" the
 * moment Claude Code cleaned it (a refused message reported submitted, and the
 * person's retry swallowed as its duplicate). Judged without them on both sides,
 * the box is read as a person would read it.
 */
function squashPane(s) {
  return stripAnsi(String(s || '')).replace(/\s+/g, '').replace(INVISIBLE_RE, '');
}

/**
 * What a COLLAPSED paste looks like in the composer — and it is most of them.
 *
 * A long multi-line paste renders as `[Pasted text #1 +29 lines]` and the text
 * itself is never on screen at all (measured: a 40-line paste shows the marker
 * 60 ms after paste-buffer and nothing else, forever). A rule that looked only
 * for the text would time out on every multi-line message there is, which is
 * most of what a person sends from a phone. Matched against the squashed
 * spelling, hence no spaces; `#N` is the paste index and is optional because it
 * is not in every build.
 *
 * ⚠ AND THE SUFFIX IS OPTIONAL TOO (2026-10-01). Measured on 2.1.280: a ONE-LINE
 * paste of ~850 characters or more — a brief typed as a single paragraph on the
 * phone, which is how the owner writes them — collapses to `[Pasted text #1]`
 * with no line count at all, while a short three-line paste is not collapsed at
 * all. A pattern that demanded `+N lines` called every long paragraph "never
 * appeared", the recovery found the box non-empty and chose 'leave', and the
 * message sat there unsent (`devxapp`, 2026-09-28: `❯ [Pasted text #1]` in
 * the journal line itself). `\w+` rather than `lines?` so a future `+N chars`
 * reads the same way.
 */
const PASTED_MARKER_RE = /\[Pastedtext(?:#\d+)?(?:\+\d+\w+)?\]/i;

/** The needle: enough of the message to be unmistakable, short enough to fit a row. */
function pasteProbe(text) { return squashPane(text).slice(0, 32); }

/**
 * BOTH ends of the message, because the composer may be showing either.
 *
 * ⚠ THE BOX SCROLLS (2026-10-01). On the 23-25 row panes the live sessions
 * actually have, Claude Code's input box caps at about seven rows and then
 * scrolls to keep the cursor — the END of the paste — in view, so the caret row
 * shows the middle of a 700-character brief and its first 32 characters are
 * nowhere on screen. The head probe alone read that as "never appeared"; the
 * recovery saw a non-empty box and chose 'leave'; no Enter was pressed. Three
 * of the five journal lines in five days (`homead`, `tailscale`,
 * `bursarxledger`) show the tail of the person's own message in the box.
 *
 * The tail is as unmistakable as the head for the same reason, and a message
 * short enough for the two to overlap yields one probe, not two.
 */
function pasteProbes(text) {
  const squashed = squashPane(text);
  const head = squashed.slice(0, 32);
  if (!head) return [];
  const tail = squashed.slice(-32);
  return tail === head ? [head] : [head, tail];
}

/** Is any spelling of this message — head, tail, or the collapsed marker — in the region? */
function probeSeen(region, text) {
  const probes = pasteProbes(text);
  return probes.some((p) => region.includes(p)) || PASTED_MARKER_RE.test(region);
}

/**
 * Where a settle check looks: the composer if there is one, else the bottom of
 * the pane.
 *
 * The fallback is not a shortcut. A pane that is still booting has no composer
 * yet — that is the whole case — and a plain shell never will; both are panes
 * appd legitimately types into, and both echo at the bottom when they echo at
 * all. The composer is preferred when present because it is the precise answer.
 */
function settleRegion(lines) {
  const c = composerText(lines);
  if (c !== null) return squashPane(c);
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  return squashPane(arr.slice(Math.max(0, arr.length - (DIALOG_LOOKBACK + 4))).join('\n'));
}

/**
 * Has the paste visibly LANDED — i.e. is there now an application holding it?
 */
function pasteLanded(lines, text) {
  if (!pasteProbe(text)) return true;            // nothing was sent; nothing to wait for
  return probeSeen(settleRegion(lines), text);
}

/**
 * Was the probe ALREADY on screen before the paste went out?
 *
 * Then the check above cannot speak: a pane that already showed the text (a
 * resend of the same message, a collapsed-paste marker left over from an earlier
 * one) is indistinguishable from one that has just received it. The caller
 * treats that as landed immediately, which is exactly what the daemon did before
 * this check existed — no worse, and never a wait that cannot end.
 */
function pasteIndistinguishable(beforeLines, text) {
  if (beforeLines == null) return false;
  if (!pasteProbe(text)) return true;
  return probeSeen(settleRegion(beforeLines), text);
}

/**
 * After Enter: has the composer let go of the message?
 *
 * Composer-ONLY, never the region — see `composerText`. A pane with no composer
 * (a shell) returns null rather than false: there is nothing here that can
 * answer, and reporting a stall for every shell send would make the journal line
 * below worthless.
 */
function composerCleared(lines, text) {
  const c = composerText(lines);
  if (c === null) return null;
  if (!pasteProbe(text)) return true;
  return !probeSeen(squashPane(c), text);
}

/**
 * The journal lines for the two ways delivery can go wrong quietly.
 *
 * Both carry the bottom of the pane, because the question a reader has is "what
 * was in the pane instead" and the answer is never in a counter. One grep-able
 * shape, like `dropLogLine` — the rule since the 43 messages that vanished
 * without a trace is that anything short of a delivered message says so on disk.
 */
function paneTail(lines, rows = 6) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  return arr.map(rowForJournal).filter((l) => l.trim()).slice(-rows).join(' | ');
}
/** A row of a pane without the addresses in it: one may be cut by the pane's edge. */
function rowForJournal(row) { return withoutAddresses(stripAnsi(String(row)).replace(/\s+$/, '')).replace(/[^\s@]+@[^\s@:/]*$/, '…'); }
/** The same of what a box holds (composerText), on one row. A question's rows are read as a box, too. */
function holdsForJournal(holds) { return String(holds || '').split('\n').map(rowForJournal).join(' ').replace(/\s+/g, ' ').trim().slice(0, 120); }
/**
 * `text` for the journal, with `…` in the place of each e-mail address: the account question's rows are made of the
 * person's. `me@host:~$` and `tool@1.2.3` are none. What is cut to a length is cut after this, or a part of an address
 * is left at the cut.
 */
const ADDRESS_RE = /[^\s@]+@(?:[^\s@.:/]+\.)+\p{L}{2,}/gu;
function withoutAddresses(text) { return String(text || '').replace(ADDRESS_RE, '…'); }
function pasteLostLogLine(name, waitedMs, lines) {
  return `typing: ${name}: pasted text never appeared in the pane after ${waitedMs}ms; `
    + `pressing Enter anyway | pane: ${paneTail(lines)}`;
}
function submitStalledLogLine(name, waitedMs, lines) {
  return `typing: ${name}: composer still holds the message ${waitedMs}ms after Enter; `
    + `it may be sitting there unsent | pane: ${paneTail(lines)}`;
}

/**
 * ─── THE LOST BAND, RECOVERED ──────────────────────────────────────────────
 *
 * ⚠ WHAT THE SETTLE CHECK ALONE STILL LOSES. The 2026-09-17 sweep against the
 * real 2.1.258 found TWO pre-composer bands, and 3.1.1 only closed one of them:
 *
 *   pasted ~2.0 s to ~0.85 s before the paint   the bytes SURVIVE in the pty and
 *                                               are rendered at paint time minus
 *                                               their `\r` — the settle wait sees
 *                                               them, presses Enter after the
 *                                               paint, and the message goes.
 *   pasted ~0.95 s to ~0.3 s before the paint   the bytes are READ AND DISCARDED
 *                                               by whatever is draining the pty
 *                                               before the TUI attaches. No
 *                                               composer text, no turn, no
 *                                               transcript record, nothing.
 *
 * For the second band the settle wait can only ever time out. 3.1.1 logged that
 * ("pasted text never appeared…") and pressed Enter anyway — into a composer
 * that by then is up and EMPTY, so the Enter submits nothing and the person's
 * message is gone with a journal line as its only trace. Detected, not fixed.
 *
 * The recovery is a re-paste, and it is safe in exactly one state: the composer
 * is now DRAWN and holds nothing. Then there is no message to double (ours never
 * arrived, and nothing was submitted because our Enter has not been pressed yet)
 * and nothing of anybody else's to trample. Any other state is left alone:
 *
 *   'blind'   there is no composer at all — a plain shell, a pane that echoes
 *             nothing (`stty -echo`), a pane tmux stopped answering for. Nothing
 *             here can say whether the bytes arrived, so the Enter goes as it
 *             always did and the pane keeps the behaviour it had before any of
 *             this existed.
 *   'resend'  a composer, empty. Re-paste ONCE, wait for it the same bounded way,
 *             then press Enter.
 *   'leave'   a composer with something in it that is not ours. A person may be
 *             mid-sentence, and a bare Enter would submit THEIR half-written
 *             message. Nothing is typed and nothing is pressed; the journal line
 *             carries the pane's own bottom rows so a reader can see what was
 *             there instead.
 *
 * ⚠ AND "EMPTY" INCLUDES THE PLACEHOLDER. For its first ~500 ms the box holds a
 * dim hint — `❯ Try "refactor status-page"` — measured in the sweep captures
 * (r2-abs-12: present at composer+0 ms, gone by composer+500 ms). Reading that as
 * "somebody is typing" would refuse to recover exactly the sends that arrived
 * earliest, which are the ones this exists for.
 */
// ⚠ Matched against the SQUASHED spelling (squashPane: no whitespace at all), so
// the words of the queued-messages hint may not need their spaces. Spelled with
// them, that half never matched, and Claude Code's own hint read as text in the
// box: a job waiting for a bare caret was held by it for as long as anything was
// queued.
const COMPOSER_PLACEHOLDER_RE = /^(Try".*"|Press ?up ?to ?edit ?queued ?messages.*)$/i;

/**
 * Is the composer drawn, and is it holding anything?
 *
 *   null   no composer here at all — a different answer from "it is empty", and
 *          every caller below turns on the difference.
 *   true   drawn and holding nothing a person would miss (blank, or the hint).
 *   false  drawn and holding something.
 */
function composerEmpty(lines) {
  const c = composerText(lines);
  if (c === null) return null;
  const squashed = squashPane(c);
  if (!squashed) return true;
  return COMPOSER_PLACEHOLDER_RE.test(squashed);
}

/**
 * ─── WHOSE TEXT IS IN THE BOX ──────────────────────────────────────────────
 *
 * ⚠ THE P1 THIS EXISTS FOR (2026-09-19 04:04:01Z, the owner's own session).
 * A message queued behind a turn boundary was released into a composer that
 * already held the owner's half-typed draft — `❯  was think ask againaskada` —
 * and the daemon did what it has always done: pasted after it, watched the
 * probe appear (it WAS on screen, amid their words), and pressed Enter. The
 * transcript recorded one `user` record holding both:
 *
 *   " was think ask againaskadaask questions again, side note: i was thinking…"
 *
 * Their draft was submitted, as part of a sentence they never wrote. `composerEmpty`
 * was the only rule that could have spoken and nothing on the DELIVERY path asked
 * it: the whole composer-is-theirs question lived in the lost-paste RECOVERY, which
 * only ever runs when a paste failed to appear. A paste that lands perfectly on
 * top of somebody's draft never went near it.
 *
 * So the question is asked BEFORE the paste, by the gate, for every send there is:
 *
 *   null   no composer here at all (a shell, a pane still booting). This rule
 *          cannot speak, and `draftHold` below turns on the difference — a
 *          session appd types into blind keeps the behaviour it has always had.
 *   false  empty, the placeholder hint, or the very text we are about to paste
 *          (a resend, or a collapsed-paste marker left by our own first try —
 *          the same reading `pasteIndistinguishable` makes).
 *   true   somebody else's. A draft, or live-view keystrokes still in flight.
 *
 * ⚠ THE PROBE, NOT THE WHOLE MESSAGE, on the "ours" half. A pane 100 columns wide
 * shows the first rows of a long paste and a `[Pasted text +40 lines]` marker for
 * the rest, so comparing the full text would read every long resend as a stranger's
 * draft and hold it for ten minutes.
 */
/**
 * Does THIS text explain everything in the box?
 *
 * ⚠ FROM THE BOX TO THE MESSAGE, NEVER THE OTHER WAY ROUND (2026-10-02). The
 * old test asked whether the message's probe appeared somewhere in the box, and
 * a message of 32 characters or fewer IS its own probe — so `ok` was "already
 * in" a draft reading `look at the token cost`, `yes` in `yesterday`, `no` in
 * `not`. The draft guard called the person's sentence ours, the hold collapsed
 * from the 60 s keys window to the 5 s quiet, and the reply was pasted onto the
 * end of their draft and submitted with it (`look at the token cost xok`), with
 * no intoDraft notice because nothing thought it had been a draft.
 *
 * So the box is ours only when the message accounts for ALL of it: the whole
 * message (a resend), or a contiguous piece at least a probe long (a long paste
 * scrolled in the box, SCROLLED_PANE). A short draft that merely occurs inside
 * a longer message is still a person's.
 */
function boxExplainedBy(squashed, text) {
  const msg = squashPane(text);
  if (!msg || !squashed) return false;
  if (squashed === msg) return true;
  return squashed.length >= 32 && msg.includes(squashed);
}

/**
 * Could this text have been drawn as a collapsed `[Pasted text …]` marker?
 *
 * Measured on 2.1.280 (PASTED_MARKER_RE): a one-line paste of ~850 characters
 * collapses, a short three-line paste does not. Generous on both counts, because
 * this is only ever asked about appd's OWN last paste.
 */
function wouldCollapse(text) {
  const s = String(text || '');
  return s.length >= 800 || s.split('\n').length > 3;
}
const PASTED_MARKER_ALL_RE = new RegExp(PASTED_MARKER_RE.source, 'gi');

/**
 * The paste-safe spelling of a message: no bracketed-paste markers inside it.
 *
 * ⚠ THE TEXT COULD END THE PASTE ITSELF (2026-10-02). tmux wraps the buffer in
 * ESC[200~ … ESC[201~ and passes markers already INSIDE it through untouched
 * (verified byte for byte on tmux 3.6b), so a message carrying ESC[201~ closed
 * the paste early and everything after it reached the TUI as typed keys — a CR
 * there is an Enter. `first part ESC[201~ CR second part` submitted `first part`
 * on its own and left `second part` in the box, and the POST said delivered.
 * Any automated or scratchpad-derived text can carry an escape like that.
 *
 * Removed until none is left, because taking one out can splice another one
 * together. Nothing else is touched: inside a bracketed paste every other byte
 * is literal, which is the reason the paste is bracketed at all.
 */
const PASTE_MARKER_RE = /\u001b\[20[01]~/g;
function pasteSafe(text) {
  let s = String(text == null ? '' : text);
  for (;;) {
    const next = s.replace(PASTE_MARKER_RE, '');
    if (next === s) return s;
    s = next;
  }
}

/**
 * The spelling of a MESSAGE that Claude Code 2.1.30x will submit as it is: what
 * pasteSafe leaves, minus what its prompt submit would take out at the Enter.
 *
 * ⚠ A PROMPT WITH INVISIBLE CHARACTERS IS NOT SUBMITTED. On Enter, Claude Code
 * removes them, puts the cleaned text back in the box, says `Removed 1 invisible
 * character · review and press Enter to send`, and sends nothing — and the
 * person who pressed Send in the app is not looking at that box. A soft hyphen or
 * a zero-width joiner copied off a web page was enough to make a message
 * impossible to send from the app at all.
 *
 * So the characters it would remove are removed here first, and the prompt it
 * receives is the one it would have sent after that second Enter. Only where the
 * removal is certain, so this never takes out a character Claude Code keeps:
 *   - line breaks it rewrites (VT, FF, NEL, LS, PS, a lone CR) become the LF it
 *     would make of them; CRLF becomes LF;
 *   - ALWAYS_REMOVED_RE, which its classifier removes in every context (the
 *     tag characters too, except the three flag sequences it keeps);
 *   - the rest of INVISIBLE_RE — joiners, ZWSP, LRM/RLM, variation selectors,
 *     CGJ — only on a line that is otherwise plain ASCII. Each of those is kept
 *     only beside a particular script, an emoji or a combining mark, none of
 *     which an ASCII line has; anywhere else Claude Code decides, and whatever it
 *     refuses is reported honestly (squashPane) and goes on the person's retry.
 *
 * Messages only. The Screen tab's own typing is a person at the box, who sees
 * the notice and answers it; it keeps pasteSafe.
 */
const LINE_BREAK_RE = /\r\n|[\r\u000B\u000C\u0085\u2028\u2029]/g;
const ALWAYS_REMOVED_RE = /[\u0000-\u0008\u000E-\u001F\u007F-\u0084\u0086-\u009F\u00AD\u115F\u1160\u202A-\u202E\u2060-\u206F\u3164\uFE03-\uFE0D\uFEFF\uFFA0\uFFF0-\uFFFB\u{16FE4}\u{1D173}-\u{1D17A}]/gu;
// The subdivision flags (England, Scotland, Wales) are the one use of tag
// characters it keeps; every other one goes.
const TAG_RE = /\u{1F3F4}\u{E0067}\u{E0062}(?:\u{E0065}\u{E006E}\u{E0067}|\u{E0073}\u{E0063}\u{E0074}|\u{E0077}\u{E006C}\u{E0073})\u{E007F}|[\u{E0000}-\u{E0FFF}]/gu;
function sendable(text) {
  const s = pasteSafe(text)
    .replace(LINE_BREAK_RE, '\n')
    .replace(ALWAYS_REMOVED_RE, '')
    .replace(TAG_RE, (m) => (m.codePointAt(0) === 0x1F3F4 ? m : ''));
  return s.split('\n').map((line) => {
    const bare = line.replace(INVISIBLE_RE, '');
    return /^[\x00-\x7F]*$/.test(bare) ? bare : line;
  }).join('\n');
}

/**
 * Is the box holding exactly this message already — so the send is an Enter?
 *
 * The 'leave' recovery strands a message in the box on purpose, and the person's
 * natural move is to press Send again. Pasting a second copy behind the first
 * and pressing Enter submits the message twice, run together (2026-10-02). The
 * caller passes the GHOST-FREE composer (`gate.composerHolds`): a dim
 * suggestion of the same words is an empty box, and an Enter there sends nothing.
 */
function boxHoldsExactly(composerHolds, text) {
  if (composerHolds == null) return false;
  const squashed = squashPane(composerHolds);
  return !!squashed && squashed === squashPane(text);
}

/**
 * Is what the box holds the message appd typed into it — and nothing else?
 *
 * Broader than `boxHoldsExactly` in the two ways a box legitimately shows a
 * message that is in it: a long paste collapsed to its `[Pasted text …]` marker,
 * and a long one scrolled so only a piece of it is on screen (`boxExplainedBy`).
 * Never true for a box with somebody else's words in it as well.
 */
function boxIsOurs(composerHolds, text) {
  if (composerHolds == null) return false;
  const squashed = squashPane(composerHolds);
  if (!squashed) return false;
  if (boxExplainedBy(squashed, text)) return true;
  return PASTED_MARKER_RE.test(squashed) && !squashed.replace(PASTED_MARKER_ALL_RE, '')
    && wouldCollapse(text);
}

/**
 * Whether [text], typed there by a daemon that ended in the middle, stands in the box, alone or among other words. A short
 * one only at an end of it: `y` is in many a word.
 */
function boxHasText(composerHolds, text) {
  const box = squashPane(composerHolds || '');
  const mine = squashPane(text);
  if (!box || !mine) return false;
  if (PASTED_MARKER_RE.test(box) && wouldCollapse(text)) return true;
  if (mine.length < 8) return box.startsWith(mine) || box.endsWith(mine);
  return box.includes(mine.slice(0, 32)) || (box.length >= 32 && mine.includes(box));
}

/** Whether there is surely more in the box than [text]: an Enter would send the two as one. */
function boxHasMore(composerHolds, text) {
  const box = squashPane(composerHolds || '');
  const mine = squashPane(text);
  if (!box || !mine || box === mine) return false;
  const marks = (box.match(PASTED_MARKER_ALL_RE) || []).length;
  return box.includes(mine) || marks > 1 || (marks === 1 && !mine.includes(box) && !!box.replace(PASTED_MARKER_ALL_RE, ''));
}

/**
 * ─── LOOK BEFORE THE ENTER ─────────────────────────────────────────────────
 *
 * ⚠ THE ENTER THAT SUBMITS A MESSAGE IS ALSO THE KEY THAT ANSWERS A DIALOG.
 * A send is released off one capture, pasted, given a settle wait and a beat —
 * and the Enter went out with no fresh look at the pane. A permission prompt or
 * an AskUserQuestion that a background subagent or a hook raised in that gap
 * takes the Enter on its highlighted row, and on a tool prompt that row is Yes:
 * the owner approves a tool call they never saw, by sending a chat message. The
 * same is true of the Enter that resubmits a message already in the box, and of
 * the Enter the lost-paste recoveries press.
 *
 * So the pane is captured once more immediately before every such Enter, and
 * the Enter goes only to the composer:
 *
 *   null                       press — the composer holds exactly our message,
 *                              or nothing on screen is a dialog (a pane with no
 *                              composer keeps the blind behaviour it always had)
 *   {blockedBy:'modal'|'trust'} a dialog is up: the message stays in the box,
 *                              unsent, and the send is HELD until it is answered
 *   {blockedBy:'shell'}        claude died under the paste and a shell prompt is
 *                              on the last row: nothing is run, nothing is pressed
 *   {blockedBy:'shell',        the box is in shell mode (a `!` typed before the
 *    shellMode:true}           paste, or a paste that starts with one), where the
 *                              Enter runs the box as a command: nothing is pressed
 *                              — unless `shell` says this send is such a command
 *   {blockedBy:'shell',        a `shell` send found the box OUT of shell mode:
 *    shellExpected:true}       the Enter would hand the command to Claude as a
 *                              prompt, so nothing is pressed
 *   {blockedBy:'shell',        a `shell` send found the box in shell mode but
 *    shellMode:true,           holding something OTHER than exactly our command
 *    foreign:true}             (text planted there before the paste): the Enter
 *                              would run the two as one line, so nothing is pressed
 *   {blockedBy:'modal'}        a composer was drawn before the paste and none is
 *                              now — something with no caret of its own replaced
 *                              it, and an Enter there answers whatever it is
 *
 * The composer holding our text is checked FIRST because a message is allowed
 * to look like a dialog: `1. fix the backup` / `2. rerun` in a box with no status
 * line under it reads as a selector run to `detectPrompt`, and must still go.
 */
function enterRefusal(lines, text, { hadComposer = false, shell = false } = {}) {
  if (lines == null) return null;    // nothing could be read: the blind rule, as before
  const arr = Array.isArray(lines) ? lines : String(lines).split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let last = -1;
  for (let i = plain.length - 1; i >= 0; i--) { if (plain[i].trim()) { last = i; break; } }
  if (last >= 0 && shellPromptRow(plain[last])) {
    return { blockedBy: 'shell', why: 'Claude Code has ended in this session. The Screen tab shows a plain shell' };
  }
  // Before "the box holds our message", which shell mode does too: there the
  // Enter is a command, whoever's text it is.
  //
  // UNLESS THIS SEND IS A SHELL COMMAND ON PURPOSE (`shell`, the route's
  // `shell: true`): then the box in shell mode is exactly what the daemon put
  // there (the `!` it typed first), and the Enter runs the owner's own command
  // — that is the feature. The opposite surprise is refused instead: a box that
  // LEFT shell mode between the paste and the Enter would send the command to
  // Claude as a prompt.
  const inShellMode = shellModeBox(plain, last);
  // And a `!` box no reading finds (unreadShellBox) is shell mode for a message all the same; a shell
  // command's Enter there stays refused below, as a box that left shell mode.
  if ((inShellMode || unreadShellBox(plain, last)) && !shell) {
    return { blockedBy: 'shell', shellMode: true, why: 'the message box on the Screen tab is in shell mode (!), where Enter would run it as a command. Clear it first' };
  }
  const leftShellMode = shell && !inShellMode
    ? { blockedBy: 'shell', shellMode: false, shellExpected: true, why: 'the prompt left shell mode before the Enter, so the command was not run' }
    : null;
  // ⚠ GHOST-FREE (2026-11-03). In shell mode Claude Code 2.1.316 draws the rest
  // of a command run before, dim, after what is in the box (its history
  // completion: `git status` typed, ` --short` offered), and the Enter runs only
  // what was typed. Read with that ghost in it, our own command looked like
  // somebody else's text and the `foreign` refusal below kept it from running.
  // The shell path hands this an `-e` capture so the ghost can be told apart; a
  // plain capture carries no escapes, and reads exactly as it did.
  const c = composerText(arr, { dropGhost: true });
  if (c !== null && boxIsOurs(c, text) && !dialogUnderBox(plain, last)) return leftShellMode;
  const why = paneReadyForInput(arr).why;
  if (paneBlocks(why)) {
    return { blockedBy: why === 'trust' ? 'trust' : 'modal', why: 'a dialog opened before the Enter' };
  }
  if (hadComposer && (c === null || viewUp(arr))) {
    return { blockedBy: 'modal', why: 'the composer was replaced by something with no caret' };
  }
  // ⚠ A SHELL ENTRY PRESSES ENTER ONLY ONTO EXACTLY ITS OWN COMMAND (security
  // scan 2026-11-02, F2). Everything above let a shell send through on "the box
  // is in shell mode", whoever's text was in it — and a box can hold text that
  // is not ours: a `!`-headed message a prompt-injected start_session left
  // parked there, a draft the owner began. Pasted behind it and Entered, the
  // owner's `git status` ran as `<planted>git status`. So a box in shell mode
  // that is not explained by our command is refused, and the command stays
  // where it is for the Screen tab to clear.
  if (shell && inShellMode) {
    return { blockedBy: 'shell', shellMode: true, foreign: true, why: 'the prompt holds text that is not the command, so the Enter was not pressed' };
  }
  return leftShellMode;
}

/**
 * Is a dialog drawn BELOW the composer box `composerText` found?
 *
 * A frame that left an old box on screen with a selector painted under it reads,
 * to `composerText`, as a box holding our message — the structural box is found
 * first. The rows under its closing rule are the status lines and nothing else
 * while the box is live; a cursored option row, a selector footer or a whole
 * dialog there means the box is history and the selector has the keyboard.
 */
function dialogUnderBox(plain, last) {
  const box = composerBox(plain, last);
  if (!box || box.bottom < 0) return false;
  const below = plain.slice(box.bottom + 1, last + 1);
  if (!below.length) return false;
  return below.some((l) => SELECTOR_ROW_RE.test(l) || DIALOG_FOOTER_RE.test(l)
    || (TRUST_ROW_RE.test(l) && /❯/.test(l))) || !!detectPrompt(below)
    || detectUnnumberedSelector(below);
}

/** A bare slash command: what slashMenuUnderBox is asked about (`/exit`), never one with arguments. */
const BARE_COMMAND_RE = /^\/[a-z][a-z0-9:_-]*$/;
/** A command row of the menu after its highlighted one: four spaces, the command, the gap, its description. */
const SLASH_MENU_ROW_RE = /^ {4}(\/[a-z][a-z0-9:_-]*)( {2,})(\S.*)$/;
/** What no row of the menu ever holds: a caret, a numbered option, a dialog's footer or trust row. */
const notMenuText = (t) => /❯/.test(t) || /^\s*\d{1,2}[.)]\s/.test(t) || DIALOG_FOOTER_RE.test(t) || TRUST_ROW_RE.test(t);
const escapeRe = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * Claude Code's slash-command menu, drawn UNDER the box by the bare command typed into it.
 *
 * ⚠ ONLY THE INLINE RENDERER DRAWS IT THERE (measured 2026-12-22 on 2.1.322 and 2.1.355,
 * fixtures slash-menu/exit-inline-*): the box sits under the last message and the menu takes the
 * rows below it, the mode hint's among them. The fullscreen renderer draws it ABOVE the box, where
 * nothing reads it as a dialog (slash-menu/exit-fullscreen-*). Under the box, its highlighted row
 * (`  ❯ /exit   Exit the CLI`) is a cursored selector row to dialogUnderBox, so the restart's quit
 * held every time with its /exit left in the box, and never pressed the Enter that on this menu
 * runs the highlighted command, which is /exit itself.
 *
 * The rows the menu takes, `{from, to}` (indices into `lines`), only when ALL of this holds: `cmd`
 * is a bare command; the box right above the menu holds exactly `cmd` (`❯ /exit`, nothing else)
 * between a top rule (plain or labelled) and a plain bottom rule; the row under that rule is the
 * highlighted `cmd` with a description; every row after it is blank, another command row whose
 * description starts in the head's description column, or a wrapped line starting in exactly
 * that column; and no description holds a caret, a numbered option, a dialog's footer or a trust
 * row. Anything else (a footer, an option row at any indent, a row that is not a command, a box
 * holding more than `cmd`) is not this menu: null, and the screen is read as before.
 *
 * ⚠ THE LOWEST SUCH HEAD, NEVER THE FIRST (hostile review, 2026-12-22): the menu is the bottom of
 * an inline screen. A head-shaped row higher up (a reply quoting a pane, an older frame left above
 * after a redraw) is not the live menu, and taking it read the live one as a dialog.
 */
function slashMenuUnderBox(lines, cmd) {
  if (lines == null || typeof cmd !== 'string' || !BARE_COMMAND_RE.test(cmd)) return null;
  const arr = Array.isArray(lines) ? lines : String(lines).split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const head = new RegExp(`^ {2}❯ ${escapeRe(cmd)}( {2,})(\\S.*)$`);
  const caret = new RegExp(`^❯[ \\u00a0]${escapeRe(cmd)}$`);
  let from = -1;
  for (let k = plain.length - 1; k >= 0; k--) if (head.test(plain[k])) { from = k; break; }
  if (from < 3) return null;
  if (!RULE_RE.test(plain[from - 1]) || !caret.test(plain[from - 2])) return null;
  if (!boxTopRule(plain[from - 3], plain[from - 1])) return null;
  const m = head.exec(plain[from]);
  if (notMenuText(m[2])) return null;
  // The column every description starts in, the head's; a wrapped line starts in it too.
  const col = 4 + cmd.length + m[1].length;
  const wrap = new RegExp(`^ {${col}}(\\S.*)$`);
  let to = from;
  for (let k = from + 1; k < plain.length; k++) {
    const l = plain[k];
    if (!l) continue;
    const row = SLASH_MENU_ROW_RE.exec(l);
    const w = row ? null : wrap.exec(l);
    const text = row ? (4 + row[1].length + row[2].length === col ? row[3] : null) : (w ? w[1] : null);
    if (text === null || notMenuText(text)) return null;
    to = k;
  }
  return { from, to };
}

/**
 * Claude Code's own lines as /exit ends a session that had a conversation: `Resume this session
 * with:` and, as the next row that is not blank, the `claude …` command that resumes it (2.1.322
 * and 2.1.355).
 *
 * ⚠ ON THE INLINE VIEW THEY COME UNDER ITS LAST FRAME (measured 2026-12-22 at 80x24 and 100x32,
 * fixtures slash-menu/exit-inline-exiting-*): the /exit menu stays drawn above them from about
 * 0.1 s after the Enter until the shell's prompt replaces the process half a second later. Read as
 * it is, that screen is a dialog, and appd 3.30.12's restart held on it while the /exit ran: the
 * session was left at its shell, never relaunched. The fullscreen view leaves its screen first and
 * shows only these lines, which read as no dialog.
 *
 * ⚠ TRUE ONLY WHEN THEY ARE THE LAST THING ON THE SCREEN: under the lowest `Resume this session
 * with:` row, at most five rows that are not blank (the command wrapped over up to four, a shell's
 * prompt), the first beginning `claude `, the first four joined holding `--resume`, and none of
 * them a caret, option, footer or trust row. That is the rule as coded: it does not tell a wrapped
 * command row from other text, so up to four rows of plain text under a one-row command pass too,
 * and with one or two of them the dead frame still reads as a dialog. What keeps a real dialog out
 * is that every dialog Claude Code draws has a caret, a numbered option, a footer or a trust row,
 * all refused; plain rows under the command come from the exit itself (a shell's prompt). An older
 * exit's lines with the box or a dialog drawn below them (a session resumed in the same pane) are
 * not this. The binary also carries other resume hints (an environment-variable one, a cloud one),
 * never captured: one whose first row is not `claude ` is refused and is covered only if the
 * process ends within awaitQuit's one wait; one printed under a `claude … --resume` row passes.
 */
function exitLinesShown(lines) {
  if (lines == null) return false;
  const arr = Array.isArray(lines) ? lines : String(lines).split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let k = plain.length - 1;
  while (k >= 0 && plain[k] !== 'Resume this session with:') k -= 1;
  if (k < 0) return false;
  const rest = plain.slice(k + 1).filter((l) => l.trim() !== '');
  if (!rest.length || rest.length > 5 || !/^claude\s\S/.test(rest[0])) return false;
  if (rest.some((l) => notMenuText(l))) return false;
  const command = rest.slice(0, 4).join('');
  return /--resume/.test(command);
}

/** `lines` with slashMenuUnderBox's rows blanked, or `lines` itself when there is no such menu. */
function withoutSlashMenu(lines, cmd) {
  const menu = slashMenuUnderBox(lines, cmd);
  if (!menu) return lines;
  const arr = Array.isArray(lines) ? lines : String(lines).split('\n');
  return arr.map((l, k) => (k >= menu.from && k <= menu.to ? '' : l));
}

function enterHeldLogLine(name, held, lines) {
  return `typing: ${name}: not pressing Enter — ${held.why}; the message is in the box, unsent `
    + `(${held.blockedBy}) | pane: ${paneTail(lines)}`;
}

function composerHoldsDraft(composerHolds, text, ours = null) {
  if (composerHolds === null || composerHolds === undefined) return null;
  const squashed = squashPane(composerHolds);
  if (!squashed) return false;
  if (COMPOSER_PLACEHOLDER_RE.test(squashed)) return false;
  if (boxExplainedBy(squashed, text)) return false;
  // ⚠ A `[Pasted text …]` MARKER IS OURS ONLY IF OUR LAST PASTE MADE IT
  // (2026-10-02). The marker says nothing about WHOSE paste collapsed: the
  // person's own long Screen-tab paste draws the same one. Read as ours
  // whatever it stood for, `[Pasted text #1 +40 lines] summarise this x` was
  // released after the 5 s quiet and the next message was submitted welded to
  // it. So: a box holding nothing but marker(s), and only when appd's own
  // remembered paste was long enough to be drawn that way.
  if (PASTED_MARKER_RE.test(squashed) && !squashed.replace(PASTED_MARKER_ALL_RE, '')
      && ours && wouldCollapse(ours)) return false;
  // ⚠ AND OUR OWN LEFTOVERS ARE NOT A DRAFT. A pane can strand a piece of the
  // LAST thing appd pasted into it: the recovery's 'leave' branch deliberately
  // presses no Enter, and a frame whose final line carries no newline sits in
  // the box afterwards (`❯ [End brief. Size this project…]`, seen in the
  // projects suite). Reading that as a person mid-sentence would hold every
  // later message to that session for the full ten minutes, one after another —
  // a deadlock built out of a guard. What is left of our own paste is ours to
  // join; the stalled-submit line above is what owns that problem.
  //
  // A SUBSTRING, because what survives is a fragment of what went in — and
  // never the other way round: a draft that has GROWN past our last paste (the
  // Screen tab typing character by character, which is exactly how the owner's
  // draft was built) is not contained in it and stays a draft.
  const mine = squashPane(ours || '');
  if (mine && mine.includes(squashed)) return false;
  return true;
}

/** How long a queued message may be held by somebody's unsent draft. */
const DRAFT_HOLD_MAX_MS = QUEUE_MAX_WAIT_MS;

/**
 * How long after a live-view keypress the composer still belongs to the person.
 *
 * ⚠ BECAUSE THE PANE IS A PICTURE AND KEYSTROKES ARE IN FLIGHT. The Screen tab
 * sends one `/keys` per keypress; between the POST landing and the TUI painting
 * the character there is a window in which `composerHoldsDraft` truthfully
 * answers "empty" about a box somebody is actively typing into. On the night of
 * the incident the burst ran 03:58:25→03:59:11Z at up to nine posts a second.
 * Five seconds is two orders over the paint and short enough that a person who
 * stopped typing is not kept waiting for a message they can see is queued.
 */
const LIVE_KEYS_WINDOW_MS = 60_000;

/**
 * Should this send be held because the composer is somebody's, not ours?
 *
 * Two ways the box is theirs, and the second is the one a capture cannot see:
 * text is in it, or a keystroke reached this session in the last few seconds.
 * Held, never dropped, and BOUNDED — a hold a person cannot see the end of is
 * the same bug as a message that vanishes, so after `maxMs` the message goes.
 * The ceiling is the one the attention hold uses, for the same reason: one
 * number to remember.
 *
 * `draft === null` — no composer at all — never holds. A plain shell has no box
 * to own, and refusing to type into one would break every non-Claude pane the
 * app can open.
 */
function draftHold({ draft = null, keysAgoMs = null, waitedMs = 0,
  maxMs = DRAFT_HOLD_MAX_MS, keysWindowMs = LIVE_KEYS_WINDOW_MS } = {}) {
  if (draft === null) return false;
  const waited = Number(waitedMs);
  if (Number.isFinite(waited) && waited >= maxMs) return false;
  // ⚠ 3.5.1: A CAPTURE ALONE IS NOT ENOUGH. On 3.5.0 the guard held every send
  // on the owner's session for minutes at a time because Claude Code draws its
  // OWN queued messages and its "Press up to edit queued messages" hint where
  // the composer is, and a screen read cannot tell those from a person's
  // draft. What a capture cannot see, the keystroke stream can: a draft is a
  // thing somebody TYPED here, and the daemon saw every key of it. So a hold
  // needs both — text in the box AND a live-view keypress inside the window.
  // A pane with no composer is never held by this rule (draft === null); a box
  // that LOOKS empty or full decides nothing on its own — only the keys do.
  // ⚠ `== null` FIRST, because `Number(null)` is 0 and 0 ms ago is the most
  // recent keypress there is. Read as a number, "nobody has ever typed here"
  // became "somebody is typing right now" and held every send on every session
  // for the width of the window.
  if (keysAgoMs == null) return false;
  const ago = Number(keysAgoMs);
  if (!Number.isFinite(ago) || ago < 0) return false;
  // Text in the box: theirs for the whole window after the last key. A box that
  // reads empty: theirs only while keys are still in flight (a keypress accepted
  // by the route but not yet painted), so clearing a draft frees the send in
  // seconds rather than a minute.
  return ago < (draft === true ? keysWindowMs : LIVE_KEYS_QUIET_MS);
}
const LIVE_KEYS_QUIET_MS = 5_000;

/**
 * Should a pane SCRIPT (a queue job) wait because the box is not a bare caret?
 *
 * ⚠ A JOB TYPES TOO. The draft guard left every job out on the grounds that "a
 * pane script types no text" — and the one job there is, the ladder's picker
 * walk, starts by typing `/model` and pressing Enter. Into a box holding the
 * owner's half-written sentence that is `please check the backup and then/model`
 * submitted as a prompt: the picker never opens, and their draft is sent for
 * them, which is the 2026-09-19 harm the guard exists to prevent.
 *
 * Stricter than `draftHold`, on purpose: no live-keys condition and no "our own
 * leftovers" exemption. A message may be joined to what is in the box (decision
 * 59 says when); `/model` only means anything typed into an EMPTY box, so
 * anything a person could see in it holds the job — a draft typed in an attached
 * terminal, a message appd stranded there, Claude Code's own queued messages.
 * `composerHolds` is the ghost-free read, so the dim suggestion is not text, and
 * the placeholder hint is not either.
 *
 * Bounded like every other hold. An automated job is dropped at the same ten
 * minutes before this lets go; one a person asked for (Undo) is released, and
 * applyLadder looks again before typing and refuses rather than type into text.
 * `composerHolds === null` — no composer at all — never holds, as above.
 *
 * The wrap-up phrases that end a session are held by this same rule (the pump's
 * `bareCaret`), and give up unsent when the wait runs out.
 */
function jobHold({ composerHolds = null, waitedMs = 0, maxMs = DRAFT_HOLD_MAX_MS } = {}) {
  if (composerHolds === null || composerHolds === undefined) return false;
  const waited = Number(waitedMs);
  if (Number.isFinite(waited) && waited >= maxMs) return false;
  const squashed = squashPane(composerHolds);
  return !!squashed && !COMPOSER_PLACEHOLDER_RE.test(squashed);
}

function draftHeldLogLine(name, holds) {
  return `typing: ${name}: holding a send — there is unsent text in the live view `
    + `| composer: ${holdsForJournal(holds)}`;
}
/** A wrap-up phrase waiting for an empty box — wherever the text in it was typed. */
function emptyBoxHeldLogLine(name, holds) {
  return `typing: ${name}: holding the wrap-up phrase until the message box is empty — it ends the `
    + `session, and is never submitted with somebody's unsent text `
    + `| composer: ${holdsForJournal(holds)}`;
}
function draftClearedLogLine(name, waitedMs) {
  return `typing: ${name}: the live view's composer is free again after ${waitedMs}ms; sending`;
}
function draftOverdueLogLine(name, waitedMs, holds) {
  return `typing: ${name}: unsent text has been in the live view for ${Math.round(waitedMs / 1000)}s `
    + `and a message cannot wait forever; sending into it anyway `
    + `| composer: ${holdsForJournal(holds)}`;
}

/**
 * What a paste that never appeared may do about it.
 *
 *   'blind'   no composer at all — press Enter as this always did.
 *   'resend'  a composer, empty. Re-paste ONCE.
 *   'landed'  our text IS there after all, in a box that held nothing of anybody
 *             else's before the paste — it simply arrived after the bound ran
 *             out. Press Enter; re-pasting would put the message in twice.
 *   'leave'   a composer holding something that is not ours. Nothing is typed
 *             and nothing is pressed.
 *   'stalled' a composer, empty, that was ALREADY DRAWN before the paste: the
 *             TUI is behind its input, not deaf to it. Press Enter behind the
 *             queued bytes; never re-paste (2026-10-02, see below).
 *
 * ⚠ 'landed' IS THE ANSWER THE TIMEOUT COULD NOT GIVE. `pasteLanded` is read
 * once more on a FRESH capture here, so "absent" and "present, late" stop being
 * the same verdict — and `before` is what separates "present, late, alone" from
 * "present, late, on top of a draft", which must never be submitted. When the
 * pane could not be read before the paste the doubt goes to the message: it is
 * on screen and a reader can see it, which is better than stranding it.
 */
function recoveryDecision(lines, opts = {}) {
  const { text = null, before = null } = opts;
  const empty = composerEmpty(lines);
  if (empty === null) return 'blind';
  const was = composerText(before);
  // ⚠ THE CARET MAY BE A LINE OF THE MESSAGE: of a terminal's log, in a box too tall to be found. Where there was no box
  // before the paste, all that is in this one is ours: it lacks its Enter, and pasted again it would be there twice.
  if (text != null && was === null && !boxDrawn(lines) && squashPane(text).endsWith(`❯${squashPane(composerText(lines))}`)) return 'blind';
  // ⚠ AN EMPTY BOX IS PROOF OF LOSS ONLY IF THERE WAS NO BOX TO PASTE INTO
  // (2026-10-02). The lost band is bytes pasted BEFORE the TUI attached, and
  // `before` shows that: no composer yet. When `before` already showed a drawn
  // composer, a running TUI was reading the pty, and a running TUI does not
  // discard input — it is merely late (an event loop stalled on a loaded host).
  // The empty box at 3 s is a stale frame, the first paste is still queued, and
  // a re-paste lands behind it: measured with a TUI 3.6 s behind its stdin,
  // `summarise the overnight backup reportsummarise the overnight backup report`
  // was submitted as one prompt. 'stalled' presses Enter behind the queued
  // bytes and never pastes again.
  if (empty) return was !== null ? 'stalled' : 'resend';
  if (text != null && pasteLanded(lines, text)
      && composerHoldsDraft(was, text) !== true) return 'landed';
  return 'leave';
}

/**
 * The same message, POSTed again while the first copy is STILL WAITING.
 *
 * ⚠ WHAT ACTUALLY DOUBLED THE OWNER'S MESSAGE (2026-09-19). The daemon did not
 * re-paste anything and Claude Code did not duplicate anything: the app posted
 * the same text three times — 04:00:16.419Z, 04:00:28.379Z, 04:00:32.818Z — into
 * a queue that was held, and the queue faithfully delivered three copies. There
 * is no retry in the client; a person pressing Send again at a composer that
 * emptied and then said nothing for forty-seven seconds is the whole mechanism.
 *
 * ⚠ AND ONLY AGAINST A COPY THAT HAS NOT GONE YET. "the same words twice in
 * thirty seconds" is a perfectly ordinary thing to mean — `yes`, `continue`, a
 * retried one-word answer — so a delivered message is never an excuse to swallow
 * the next one. A copy still sitting in the queue is different in kind: nothing
 * the sender could see has happened yet, and pressing Send again asks for the
 * message to arrive, not to arrive twice. The window caps it so that a send held
 * behind a ten-minute dialog can still be deliberately repeated.
 */
const DUPLICATE_WINDOW_MS = 30 * 1000;
const DUPLICATE_MIN_CHARS = 20;   // a re-press is a specific message; `yes` twice is two answers
function duplicatePending(entries, text, nowMs, windowMs = DUPLICATE_WINDOW_MS) {
  if (!Array.isArray(entries) || typeof text !== 'string' || !text) return null;
  const now = Number(nowMs);
  if (!Number.isFinite(now)) return null;
  for (const e of entries) {
    if (!e || e.automated || typeof e.run === 'function' || e.submit === false) continue;
    if (e.text !== text) continue;
    const at = Number(e.at);
    if (!Number.isFinite(at) || at <= 0 || now - at > windowMs) continue;
    return e;
  }
  return null;
}

function pasteResentLogLine(name, waitedMs, lines) {
  return `typing: ${name}: pasted text never appeared in ${waitedMs}ms and the composer is now `
    + `up and empty; re-pasting it once | pane: ${paneTail(lines)}`;
}
function pasteLeftAloneLogLine(name, waitedMs, lines) {
  return `typing: ${name}: pasted text never appeared in ${waitedMs}ms and the composer holds `
    + `something else; leaving it alone rather than submitting somebody's draft `
    + `| pane: ${paneTail(lines)}`;
}

/**
 * Is this session still coming UP, so that anything pasted into it is lost?
 *
 * ⚠ THE P1 THIS EXISTS FOR (reported 2026-09-15): "a user creates a session and
 * can send a message before claude is brought up in the background, the text
 * seems to still generate paste into the claude code session box, but it forces
 * the user to switch to the session tab and enter live view to hit enter".
 *
 * `POST /v1/sessions` answers 201 the instant `tmux new-session -d` returns —
 * about 30 ms — and `claude` needs a couple of SECONDS after that before
 * anything in the pane is reading stdin. A send in between is not merely early.
 * Measured against 2.1.258 (bracketed paste + Enter, exactly as the daemon
 * sends it):
 *
 *   pasted at t+1.1 s  the pane is empty; the message and its Enter VANISH —
 *                      no composer text, no turn, no transcript, no trace
 *   pasted at t+1.8 s  the message submits AND a copy of it reappears in the
 *                      composer seconds later, typed but unsent
 *   pasted at t+2.1 s  normal
 *
 * Either way the sender sees a composer that emptied and a session that did
 * nothing, which is the same screen a DROPPED message draws — the very thing
 * the send queue was built to stop.
 *
 * `launching` is the discriminator and it is deliberately narrow: appd sets it
 * only for the sessions it started `claude` in itself (the create route and the
 * reboot restore). A tmux session somebody else made is never held here, which
 * matters because a plain shell has no composer and never will — holding those
 * would break every non-Claude pane the app can open.
 */
function startingUp({ launching = false, composer = false, ageMs = null,
  graceMs = STARTUP_GRACE_MS } = {}) {
  // ⚠ NOT `|| shell`. The MARK outranks the shell heuristic on purpose: while
  // `claude` boots, plain console text scrolls past and a line of it can end in
  // a prompt character, which is all `shellPrompt` looks for — the unmarked
  // rule has nothing better, this one does. Tried 2026-10-01 and caught by
  // `routes-session-start` ("the MARK holds it even though the pane looks like
  // a shell") and the projects suite's `shellish` role; a dead launch is held
  // for the whole grace and then refused as a shell, which is the right order.
  if (!launching || composer) return false;
  // ⚠ `ageMs == null`, NOT `Number.isFinite(Number(ageMs))`. `Number(null)` is 0
  // and 0 is a perfectly good age, so the coercing spelling reads "I have no
  // idea when this launched" as "it launched this instant" and holds a send on
  // a session nothing knows anything about. The same trap cost the overview
  // route a first fetch (`Number(null)` is also an empty transcript's cursor).
  if (ageMs == null) return false;
  const age = Number(ageMs);
  if (!Number.isFinite(age)) return false;
  return age < graceMs;
}

/**
 * ─── THE SESSIONS NOBODY MARKED ────────────────────────────────────────────
 *
 * ⚠ THE GATE COVERED THE ROUTE AND NOTHING ELSE. `startingUp` asks `launching`,
 * and only two places ever set it: `POST /v1/sessions` and the reboot restore.
 * But `server/bin/cc` — which is what `cc`, `huginn <name>` and every phone/laptop
 * client's "open a session" really run — starts tmux ITSELF:
 *
 *     exec tmux new-session -A -s "$SESSION" -c "$WORKDIR" 'claude; exec "$SHELL" -l'
 *
 * so the daemon learns about that session only when somebody asks it something,
 * `launchingAt` never has an entry, and the two-second window is wide open for
 * exactly the send a person makes the moment their session appears. Same shape,
 * same loss, no gate at all.
 *
 * The mark is not the only evidence available. tmux knows when the session was
 * BORN (`#{session_created}`, which the daemon already reads and caches for the
 * stale-state rule), and a pane inside the grace with no composer in it is the
 * very state the mark was standing in for. So: hold it, with no mark.
 *
 * ⚠ AND THE ONE THING THAT MUST NOT BE HELD IS A SHELL. A shell has no composer
 * and never will, so "no composer yet" is a permanent state there and a rule that
 * read it as a startup would put a 20-second wait under every send into every
 * non-Claude pane the app can open — for the first 20 seconds of that pane's life,
 * which is when somebody is most likely to be typing into it. A shell says what
 * it is: its last line is a PROMPT. That is the discriminator, and it is the
 * pane-content check the dialog rules already read the same region for.
 *
 * Deliberately NOT part of the shell test: whether a Claude banner is on screen.
 * `cc` runs `claude; exec "$SHELL" -l`, so a `claude` that exits — a bad flag, a
 * crash, a version check — leaves a pane holding BOTH the banner and a live shell
 * prompt, and that pane is a shell now. Requiring "no banner" to call it one would
 * hold every one of those sends for the rest of the grace.
 *
 * ⚠ AND "NO COMPOSER AND NOT A SHELL" IS NOT ENOUGH ON ITS OWN. A pane running
 * anything that neither echoes nor prompts — `cat > file`, a `stty -echo` reader,
 * a picker stub, any of the dozens of panes the app can be pointed at — is EMPTY,
 * and an empty pane is byte for byte what a booting `claude` looks like at t+0.5 s.
 * Inferring from absence alone held fourteen such panes in this daemon's own test
 * suite, every one of them for the full grace. So the rule wants POSITIVE evidence,
 * and tmux keeps exactly the right fact: `#{pane_start_command}`, the command the
 * pane was created with, which for every session `cc` makes is literally
 * `claude; exec "$SHELL" -l`. A pane that was told to run `claude` and has not
 * painted a composer yet is starting up. A pane that was told to run `cat` is not,
 * however empty it looks.
 *
 * Erring is cheap in one direction and not the other, and the rule leans that
 * way on purpose: a pane wrongly called a shell — or wrongly judged not to be
 * running claude — is simply delivered into the way it always was, and the
 * settle-and-recover path above is the backstop. A pane wrongly called a startup
 * is a person waiting with no idea why.
 */
// tmux hands the start command back re-quoted (`"claude; exec \"$SHELL\" -l"`),
// so this reads it as text rather than parsing it: the question is only whether
// `claude` is the program this pane was told to run. Bounded by word edges so a
// path like `/opt/claude-tools/serve` does not answer yes.
const CLAUDE_START_RE = /(?:^|[^A-Za-z0-9_.-])claude(?:[^A-Za-z0-9_-]|$)/;
function startsClaude(startCommand) {
  return CLAUDE_START_RE.test(String(startCommand || ''));
}
// A shell prompt ends in one of the classic terminators: `$` (sh/bash/zsh user),
// `#` (root), `%` (zsh/csh), `>` (a continuation, or a REPL). Read off the LAST
// non-blank line — a prompt is the bottom of the pane by definition, and looking
// anywhere else would match the `$` at the end of any line of prose.
const SHELL_PROMPT_RE = /[$#%>]$/;
function shellPrompt(lines) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  for (let i = plain.length - 1; i >= 0; i--) {
    if (!plain[i].trim()) continue;
    return SHELL_PROMPT_RE.test(plain[i]);
  }
  return false;   // an empty pane has drawn nothing, and nothing is not a prompt
}

/**
 * ─── AFTER A QUESTION THAT CAN END CLAUDE CODE ─────────────────────────────
 *
 * ⚠ GONE FROM THE SCREEN IS NOT ANSWERED "GO ON". "Exit Claude Code" on the account question, "No,
 * exit" on the folder trust one and "Exit and stop tasks" on `/exit`'s own leave about half a second
 * with no dialog, no box and no shell prompt on the pane, and then the login shell, which runs what
 * was typed meanwhile (#15): a message that had waited on the question was run as a command. "Change
 * login" opens a sign-in, whose field took the message for its code. So a message that waited goes in
 * only once Claude Code's prompt box is there and stays there.
 *
 * @returns how long the box on this pane has to have stood there to be taken for the live one, or
 *   null when there is none. Nothing is under a live one but Claude Code's own rows, which are
 *   indented; the picture of an earlier run has what came after it, a command or a prompt, under it.
 *   A status line can be set to start at the edge too, so that only asks for more time, and so does
 *   a box under a top rule no reading knows (unreadTop). Claude Code's exit lines under a box are an
 *   end, however long they stand, and a sign-in or any other panel under one has the keyboard.
 */
const PROMPT_BACK_MS = 2_000;
const PROMPT_BACK_UNSURE_MS = 10_000;
function promptBackAfterMs(lines) {
  const plain = (Array.isArray(lines) ? lines : String(lines || '').split('\n')).map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let last = plain.length - 1;
  while (last >= 0 && !plain[last].trim()) last--;
  if (last < 0) return null;
  const box = composerBox(plain, last);
  const bottom = box ? box.bottom : unreadBoxBottom(plain, last);
  if (bottom < 0) return null;
  const under = plain.slice(bottom + 1, last + 1);
  if (under.includes('Resume this session with:') || shellPromptRow(plain[last])) return null;
  if (codeFieldUp(under) || under.some((l) => /^▔{3}/.test(l))) return null;
  return !box || under.some((l) => /^\S/.test(l)) ? PROMPT_BACK_UNSURE_MS : PROMPT_BACK_MS;
}

/**
 * Whether the prompt box on this pane is that of a Claude Code that runs: nothing but indented rows is under it, and the
 * [cursor] is out of sight, or in it. Under an earlier run's box a shell's prompt may be such a row as well, but there the
 * cursor is behind that, or where what was started there has found it: at the start of a row, and out of sight where that
 * box is one's that was killed. Where no shell's prompt can be, [cursor] is null.
 */
function liveBox(lines, cursor) {
  if (promptBackAfterMs(lines) !== PROMPT_BACK_MS) return false;
  if (!cursor) return true;
  if (!cursor.shown) return cursor.x > 0;
  const plain = lines.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const { caret, bottom } = composerBox(plain, plain.findLastIndex((l) => l !== ''));
  return cursor.x > 1 && cursor.y >= caret && cursor.y < bottom;
}

/**
 * All that stands above the frame of the question on these lines, if a prompt box is among it, or null. A question
 * takes the live box's place, so that one is an earlier run's, and it stays there whatever is answered.
 */
function oldBoxOver(lines) {
  const plain = lines.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const above = plain.slice(0, Math.max(0, plain.findLastIndex((l) => /^[─▔]{3}/.test(l))));
  while (above.length && !above.at(-1)) above.pop();
  const box = above.length ? composerBox(above, above.length - 1) : null;
  return box && box.bottom >= 0 ? { above, bottom: box.bottom } : null;
}

/**
 * How many rows have come under all that ([old], oldBoxOver's) while its box is the lowest on these lines, or null when
 * it is not: another box is under it, or what stood above the question is no more as it was. It may have scrolled up.
 */
function rowsUnderOldBox(lines, old) {
  if (!old) return null;
  const plain = lines.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const last = plain.findLastIndex((l) => l !== '');
  const box = last < 0 ? null : composerBox(plain, last);
  const gone = box ? old.bottom - box.bottom : -1;
  if (gone < 0 || !old.above.slice(gone).every((l, i) => l === plain[i])) return null;
  return plain.slice(old.above.length - gone).filter(Boolean).length;
}

/** Whether a sign-in waits for its code here. It is no dialog to any reading, and takes a message for the code. */
function codeFieldUp(lines) {
  return lines.some((l) => /^\s*Paste code here\b/i.test(stripAnsi(String(l))));
}

/** The closing rule of a `❯` box whose top rule composerBox does not know, or -1. */
function unreadBoxBottom(plain, last) {
  for (let i = last; i >= Math.max(1, last - DIALOG_LOOKBACK); i--) {
    if (!CARET_ROW_RE.test(plain[i])) continue;
    const bottom = plain.findIndex((l, j) => j > i && j <= last && RULE_RE.test(l));
    if (bottom >= 0 && unreadTop(plain[i - 1], plain[bottom])) return bottom;
  }
  return -1;
}

/**
 * Is a session NOBODY marked still coming up?
 *
 * `ageMs` is the age of the tmux session itself (`#{session_created}`), not of a
 * mark — that is the whole point. Same `ageMs == null` rule as `startingUp` and
 * the same reason: `Number(null)` is 0, and "I have no idea when this was born"
 * must never read as "it was born this instant".
 */
function startingUnmarked({ composer = false, shell = false, claudeStart = false,
  ageMs = null, graceMs = STARTUP_GRACE_MS } = {}) {
  if (!claudeStart) return false;   // nothing was told to run claude here
  if (composer || shell) return false;
  if (ageMs == null) return false;
  const age = Number(ageMs);
  if (!Number.isFinite(age)) return false;
  return age >= 0 && age < graceMs;
}

/**
 * A per-send tmux buffer name.
 *
 * Unique per send, not per session and never a constant: two sessions pasting
 * at once through one buffer name is a message delivered into the wrong pane,
 * and `paste-buffer -d` on a shared name is a race with a second load.
 */
// A random 24-bit name collided (birthday odds ~0.7 % per 500 sends — and it
// did, twice, in the release gate). A buffer is deleted right after its paste,
// so a per-process counter from a random start is unique for 16.7 M sends and
// keeps the hg-<6hex> shape.
let bufferSeq = randomBytes(3).readUIntBE(0, 3);
function bufferName() {
  bufferSeq = (bufferSeq + 1) & 0xffffff;
  return `hg-${bufferSeq.toString(16).padStart(6, '0')}`;
}

/**
 * How long a PERSON's message may be held by the hook's `attention` verdict when
 * the pane shows no dialog at all.
 *
 * The state file is written by an EVENT, and no event fires when a question is
 * answered at the keyboard — so `attention` can outlive the question that set
 * it. The pane is the corroborating witness (see `humanAttentionHold`); this is
 * the backstop for the case where the pane cannot answer either. Matched to the
 * automated lane's ceiling so there is one number to remember, with the crucial
 * difference that a person's message is RELEASED here, never dropped.
 */
const ATTENTION_HOLD_MAX_MS = QUEUE_MAX_WAIT_MS;

/**
 * Should a PERSON's message be held because a question is waiting?
 *
 * ⚠ 3.0.3 made a human send skip the TURN gate, and `state` was then passed to
 * `releaseDecision` on the automated lane only — so the hook's `attention`, the
 * one authoritative "a numbered prompt is on screen", never reached a person's
 * message at all. The pane gate was the only thing in the way, and a pane is a
 * picture: #13's tall dialog, a frame captured mid-redraw, a selector nobody
 * has a rule for yet.
 *
 * Held, but not on the state file's word alone. `composerEmpty === true` means
 * the pane has drawn a composer holding nothing — which no live selector does
 * (every committed dialog capture reads `false` or `null`) — and that is proof
 * enough that the question is gone whatever the state file still says. So is
 * the box itself, whatever it holds (`box`, see boxBack): Claude Code draws a
 * suggestion or a hint in it while a command runs that was just allowed, and no
 * hook tells of that answer. Plus a ceiling, because a hold a person cannot see
 * the end of is the same bug as a message that vanishes.
 */
function humanAttentionHold({ state, composerEmpty = null, box = false, waitedMs = 0,
  maxMs = ATTENTION_HOLD_MAX_MS } = {}) {
  if (state !== 'hold') return false;
  if (composerEmpty === true || box === true) return false;
  const waited = Number(waitedMs);
  return !(Number.isFinite(waited) && waited >= maxMs);
}

/**
 * May this queued text be SUBMITTED into the pane as it is now?
 *
 * ⚠ THE P1 THIS EXISTS FOR (#15). `claude` exits — a broken install, a node
 * upgrade, ENOSPC, or the owner's own /exit in a `cc`-style session whose start
 * command is `claude; exec "$SHELL" -l` — and what is left in the pane is a
 * ROOT LOGIN SHELL. The chat composer sends text and Enter together, so bash
 * ran the owner's message as a command: measured, `please rewrite > notes.txt
 * tomorrow` truncated notes.txt to zero bytes, because bash performs the
 * redirections before it fails to find the command. The route answered 200,
 * `/typing` reported no error, and the message was gone as well as executed.
 *
 * The discriminator is the PANE, not the state file — a session whose Claude
 * exited after running still has one — and it is narrow on purpose:
 *
 *   shell mode       the composer's caret is a `!` (composerShellMode): Claude
 *                    is up, and its Enter runs the box as a shell command — the
 *                    same harm by a second door. Refuse the SUBMIT.
 *   composer drawn   Claude is up. Nothing to refuse.
 *   shell prompt     the pane's last line ends in $ # % >. Refuse the SUBMIT.
 *   neither          a pane mid-redraw, an empty pane, a TUI that is not
 *                    Claude: say nothing. Refusing here would break every
 *                    non-Claude pane the app can open.
 *
 * Only the submit is refused. Text without an Enter still goes (the Screen
 * tab types into whatever is there and sends its Enter as a raw key), and raw
 * keys have never come through the queue at all.
 */
function submitRefusal({ submit = true, composer = false, shell = false, shellMode = false, shellEntry = false, text = '' } = {}) {
  if (!submit) return null;
  // `shellEntry`: this send IS a shell-mode command (`shell: true` on the
  // route), so a box already in shell mode is where it belongs; the daemon
  // types the `!` itself when the box is not. A real shell prompt (claude gone)
  // is still refused below — `!` is Claude Code's mode, not bash's.
  if (shellMode && !shellEntry) {
    return "this session's prompt is in shell mode (it starts with !), where Enter runs it as a "
      + 'shell command, so the message was not typed. Leave shell mode in the Screen tab '
      + '(Backspace on the empty prompt), then send it again.';
  }
  // A MESSAGE that starts with `!` would put the empty box into shell mode by
  // itself (measured 2.1.316: a bracketed paste beginning with `!` switches the
  // mode and holds the rest), where its Enter runs the rest as a command — or,
  // caught by the look before the Enter, sits there unsent with no clear word
  // why. Refused before anything is typed, with the way to mean it.
  //
  // ⚠ JUDGED ON THE TEXT AS IT WILL BE TYPED (`sendable`), not as it arrived
  // (security scan 2026-11-02, F2): a word joiner or any other invisible
  // character in front of the `!` is stripped before the paste, so the raw text
  // did not start with `!` while the pasted bytes did.
  if (composer && !shellEntry && /^!/.test(sendable(String(text || '')))) {
    return 'a message that starts with "!" puts Claude Code\'s prompt into shell mode, where Enter runs '
      + 'it as a shell command, so it was not typed. Send it as a shell command to run it, or reword it.';
  }
  if (composer || !shell) return null;
  // Read in the Screen tab, too: its Send is one of the ways here, and what is typed there with Live on is not.
  return 'claude is not running in this session, only a shell, which would run this message, so it was not typed. '
    + 'To give the shell a command, such as claude, turn on Live in the Screen tab and type it there.';
}

/**
 * Every gate, folded into one verdict.
 *
 * `idle` comes from the transcript (the liveness authority), `paneWhy` from
 * `paneReadyForInput`, and `state` from `stateVerdict` — the title hook's state
 * file, the second boundary source. Since 3.0.3 only the daemon's own automated
 * lines and pane scripts come through here with `idle` as read; a person's text
 * passes `idle: true` because only a dialog may hold it.
 *
 * Order is the order of harm:
 *   modal      a dialog SWALLOWS a message with no trace anywhere, and nothing
 *              overrides that.
 *   trust      the SAME hold, named. It is the one dialog whose pre-selected
 *              answer is destructive ("No, exit"), and `/screen` reports no
 *              prompt and no options for it either, so "a dialog is open on the
 *              screen" sends a reader looking for buttons that are not there.
 *              ⚠ M2 (round-2 review): `dialogWhy` has told the two apart since
 *              3.5.0 and its comment said "a caller that logs `why` should be
 *              able to say so" — and then this line flattened both to 'modal',
 *              so the word the 3.5.1 changelog advertises could never reach a
 *              client. It is the pane's own verdict, passed through.
 *   starting   there is no application in the pane yet, so the paste and its
 *              Enter go nowhere at all. Outranks everything below, and unlike
 *              the turn gate it holds a PERSON's message too — 3.0.3's rule is
 *              that a human send never waits for CLAUDE to finish, not that it
 *              may be thrown at a pane where Claude has not started.
 *   attention  a question is waiting; prose typed into a numbered prompt is
 *              lost or misread. Held, never dropped, for as long as it takes.
 *   draft      there is unsent text in the live view. Pasting in front of it
 *              merges two people's sentences into one and submits the result
 *              (2026-09-19; see `composerHoldsDraft`). LAST of the holds on
 *              purpose: a dialog pane has no ordinary composer, so `modal` and
 *              `attention` keep the words they always reported for it, and only
 *              a plain box with somebody's words in it reaches this line.
 *   then either boundary — the transcript's or the hook's — lets it go.
 */
function releaseDecision({ idle, paneWhy, state = null, starting = false, draft = false }) {
  if (paneBlocks(paneWhy)) return { release: false, blockedBy: paneWhy === 'trust' ? 'trust' : 'modal' };
  if (starting) return { release: false, blockedBy: 'starting' };
  if (state === 'hold') return { release: false, blockedBy: 'attention' };
  if (draft) return { release: false, blockedBy: 'draft' };
  if (idle || state === 'release') return { release: true, blockedBy: null };
  return { release: false, blockedBy: 'turn' };
}

/**
 * Should this queued entry be thrown away instead of delivered?
 *
 * Three ways a send stops being the right thing to say (W1 §3 + W2 timeout):
 *
 *   'human'   an AUTOMATED message queued behind a boundary, and meanwhile the
 *             owner typed. Their turn is the conversation now; appd talking
 *             over it is the failure this rule exists to prevent.
 *   'family'  a `kind:'model'` job whose session already changed family — the
 *             native consent swap beat us to it, and appd never fights a
 *             native switch.
 *   'timeout' an AUTOMATED send waited QUEUE_MAX_WAIT_MS for a boundary that
 *             never came. A line about a usage limit is worse than useless ten
 *             minutes late, so appd's own messages still give up.
 *
 * ⚠ A HUMAN-ORIGINATED SEND HAS NO DROP REASON AT ALL — not 'human', not
 * 'family', and as of 3.0.2 not 'timeout' either. The person pressed send; a
 * message they typed is delivered or it is an error, never quietly binned. The
 * timeout half of that promise was missing and cost 43 messages on one session.
 * Since 3.0.3 a person's text does not wait on a turn at all, so the only thing
 * that can hold one is a dialog — and a dialog is answered, not waited out.
 */
function dropReason(entry, ctx = {}) {
  if (!entry) return null;
  // A LOCAL command (`localCommand`: the rename route's `/rename <name>`) says
  // nothing to the model, so the person speaking in that turn does not make it
  // stale: it still goes at the boundary (D13 fix: dropped as 'human', the
  // session's address silently never followed its name).
  if (entry.automated && ctx.humanSpoke && entry.localCommand !== true) return 'human';
  if (entry.automated && entry.kind === 'model' && entry.family && ctx.family
      && ctx.family !== entry.family) return 'family';
  if (!entry.automated) return null;
  const now = Number(ctx.now) || 0;
  // 3.0.2 made the timeout automated-only; the early return above says it once.
  // An entry may carry a shorter ceiling of its own (`maxWaitMs`): the restart
  // sweep's job waits a minute for a boundary, not the lane's ten, because a
  // sweep that sits behind one busy session is not sweeping (2026-11-08).
  if (now && entry.at && now - entry.at >= entryCeilingMs(entry)) return 'timeout';
  return null;
}

/** The boundary ceiling this entry waits under: its own, or the lane's. */
function entryCeilingMs(entry) {
  const own = Number(entry && entry.maxWaitMs);
  return Number.isFinite(own) && own > 0 ? own : QUEUE_MAX_WAIT_MS;
}

/** `10 minutes`, `1 minute`, `45 seconds`: the ceiling, for a journal line. */
function waitWords(ms) {
  const n = Number(ms);
  if (!Number.isFinite(n) || n <= 0) return '10 minutes';
  if (n >= 60_000 && n % 60_000 === 0) {
    const m = n / 60_000;
    return `${m} minute${m === 1 ? '' : 's'}`;
  }
  const s = Math.max(1, Math.round(n / 1000));
  return `${s} second${s === 1 ? '' : 's'}`;
}

/**
 * The one journal line a drop must write.
 *
 * ⚠ WHY 43 MESSAGES VANISHED WITHOUT A TRACE. The drop wrote its reason into
 * `lastError` on an in-memory struct that only `GET /typing` reads, and nobody
 * was polling a session they had stopped expecting an answer from. journalctl
 * had nothing. Whatever else changes, a message leaving the queue undelivered
 * says so on disk.
 */
function dropLogLine(name, entry = {}, reason = 'unknown', gate = null) {
  const line = `typing: dropped ${entry.origin || 'unknown'}/${entry.kind || 'text'} for ${name}: ${reason}`;
  if (!gate || reason !== 'timeout') return line;
  // ⚠ WHICH GATE HELD IT. A line that said only "timeout" could not tell a
  // session that was genuinely mid-turn from one sitting idle at its prompt
  // whose boundary this reader could not see (2026-11-02: the same ladder on
  // one session queued and dropped every half hour all evening, cause unknown).
  // The last gate reading goes on the line, so the next such evening is a grep.
  const bits = [`idle=${gate.idle === true}`, `tail=${gate.lastKind || 'none'}`];
  if (gate.paneWhy) bits.push(`pane=${gate.paneWhy}`);
  if (gate.shellMode) bits.push('shellMode');
  if (gate.starting) bits.push('starting');
  return `${line} (last gate: ${bits.join(' ')})`;
}

/** What `typingState.lastError` says about a drop. Never silent — that is the point. */
function dropMessage(reason, entry = {}) {
  const what = entry.origin ? `${entry.origin} message` : 'message';
  switch (reason) {
    case 'human':
      return `dropped an automated ${what}: you typed first`;
    case 'family':
      return `dropped an automated ${what}: the session already changed model`;
    case 'timeout':
      return `waited ${waitWords(entry.maxWaitMs)} for a turn boundary and gave up`;
    default:
      return `dropped a queued ${what}`;
  }
}

/**
 * What a client is owed when a message went into somebody's draft anyway.
 *
 * ⚠ DECISION 59 (2026-09-19). The ceiling stays where `draftHold` puts it — 60 s
 * after the last live-view keystroke — because a hold a person cannot see the end
 * of is the same bug as a message that vanishes. But the daemon KNOWS when it
 * pasted in front of somebody's sentence (`draftOverdueLogLine` is written from
 * exactly that verdict) and until now the only place it said so was the journal.
 * A person who was typing deserves to be told that their next message went in on
 * top of it, in the app, where they are.
 *
 *   at        epoch SECONDS, like every other timestamp outside /v1/headroom
 *   waitedMs  how long the message had been held when it went
 *   composer  the first 120 characters of the draft it went into, so the notice
 *             can show what it landed on rather than asserting it abstractly
 *
 * Stored in ms and rendered here, so the caller keeps one clock.
 */
function intoDraftView(rec, max = 120) {
  if (!rec || !rec.at) return null;
  return {
    at: Math.floor(rec.at / 1000),
    waitedMs: Math.max(0, Math.round(Number(rec.waitedMs) || 0)),
    composer: String(rec.composer || '').replace(/\s+/g, ' ').trim().slice(0, max),
  };
}

/**
 * The `GET /v1/sessions/:name/typing` body, from in-memory state only.
 *
 * `waitedMs` is how long the HEAD of the queue has been waiting — the client's
 * half of "late beats lost": a message held ninety seconds behind a turn can say
 * so, instead of looking to its sender like nothing happened. Zero when nothing
 * is queued, and never negative however the clock moves.
 *
 * `intoDraft` is the LAST delivery to this session that landed in somebody's
 * draft, or null. It deliberately outlives the queue struct — that is reaped the
 * moment the queue empties, which is the same moment the notice becomes worth
 * reading — so the caller passes it in separately.
 *
 * `view` is there only while the head waits for another view to be closed (viewUp):
 * a `modal` like any other to whoever does not know it.
 */
function typingSnapshot(q, nowMs = Date.now(), intoDraft = null) {
  const head = q && Array.isArray(q.entries) && q.entries.length ? q.entries[0] : null;
  return {
    queued: q && Array.isArray(q.entries) ? q.entries.length : 0,
    delivering: !!(q && q.delivering),
    lastError: (q && q.lastError) || null,
    blockedBy: q && q.entries && q.entries.length ? (q.blockedBy || null) : null,
    ...(head && q.blockedBy === 'modal' && q.inView ? { view: q.inView } : {}),
    waitedMs: head && head.at ? Math.max(0, nowMs - head.at) : 0,
    intoDraft: intoDraftView(intoDraft),
    serverTime: Math.floor(nowMs / 1000),
    // 3.6.0: the same instant in SECONDS under a name that says so. `serverTime`
    // above is already seconds HERE and milliseconds on /v1/headroom, which is
    // the trap M3 is about; this field means the same thing on every route.
    serverTimeSec: Math.floor(nowMs / 1000),
  };
}

module.exports = {
  SESSION_TEXT_MAX, SENDKEYS_BUDGET, CHUNK_SIZE, TYPING_POLL_MS,
  QUEUE_MAX_WAIT_MS, STARTUP_GRACE_MS,
  PASTE_SETTLE_MS, PASTE_SETTLE_POLL_MS, SUBMIT_CONFIRM_MS, SUBMIT_CONFIRM_POLL_MS, SUBMIT_CONFIRM_HELD_MS, SUBMIT_CONFIRM_LOOKS,
  composerText, pasteProbe, pasteProbes, pasteLanded, pasteIndistinguishable, composerCleared,
  squashPane, composerEmpty, recoveryDecision, stripGhost, pasteSafe, sendable, boxHoldsExactly, boxIsOurs, boxHasText, boxHasMore,
  enterRefusal, enterHeldLogLine, slashMenuUnderBox, withoutSlashMenu, exitLinesShown,
  composerHoldsDraft, draftHold, jobHold, DRAFT_HOLD_MAX_MS, LIVE_KEYS_WINDOW_MS,
  duplicatePending, DUPLICATE_WINDOW_MS, DUPLICATE_MIN_CHARS, LIVE_KEYS_QUIET_MS,
  paneTail, withoutAddresses, pasteLostLogLine, submitStalledLogLine, pasteResentLogLine, pasteLeftAloneLogLine,
  draftHeldLogLine, emptyBoxHeldLogLine, draftClearedLogLine, draftOverdueLogLine, holdsForJournal,
  sendKeysFits, chunks,
  isBoundaryRecord, isConversationalRecord, localCommandPart, boundaryFromTail, stateVerdict,
  humanAttentionHold, ATTENTION_HOLD_MAX_MS, submitRefusal, stateStampMs,
  hasHumanUserRecord, kindOf, scanForHuman, scanForTurnStart, DELIVERY_SHOW_MAX_MS, promptSpelling,
  HUMAN_SCAN_MAX_BYTES,
  promptBackAfterMs, PROMPT_BACK_MS, PROMPT_BACK_UNSURE_MS, liveBox, oldBoxOver, rowsUnderOldBox, codeFieldUp,
  paneReadyForInput, paneBlocks, dialogAsks, composerDrawn, boxDrawn, boxBack, boxPast, transcriptView, viewUp, composerShellMode, unreadShellBox, unreadTop, workingRowShows, shellPrompt, shellPromptRow, atShellPrompt, asEnterLeftItMs, startsClaude,
  startingUp, startingUnmarked, bufferName,
  releaseDecision, dropReason, dropMessage, dropLogLine, typingSnapshot, intoDraftView,
};
