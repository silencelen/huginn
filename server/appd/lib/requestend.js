'use strict';
// When is a question over? A parked request (lib/permhook.js) stands until its hook is told, and Claude Code does not tell it
// everything:
//
//   * a question that ran out ("will automatically block this request in 2:00") fires no hook event at all, and the next one of
//     that session came 84 s later in the case that was measured;
//   * a "No" at the keyboard ends the whole turn and fires none either;
//   * the hook goes on waiting in both, for an hour.
//
// What does say it, at once and in every case, is the transcript of whoever asked: the tool call has its RESULT. So this module
// follows that file, the session's own or the helper's, and looks for the call a request was made for.
//
// ⚠ NO PROOF, NO END. A question that is dropped while it stands is one nobody is asked any more. So a call counts only for the
// agent that made it; a result counts only when it came after the question; two calls alike have to have ended both; and where the
// call cannot be found (a hook may change a tool's input) only a later ANSWER of the same agent will do, since that cannot come
// before every call of its last one has a result. Claude Code 2.1.355, measured.
//
// The files run to gigabytes: a first look reads the end, later ones only what was added, and never on the event loop.

const fs = require('fs');
const path = require('path');
const { leadingType } = require('./transcript');
const { deepEqual } = require('./questions');

const FIRST_BYTES = 1024 * 1024;
const MOST_BYTES = 16 * 1024 * 1024;
/** Between the record of a call and the request that its hook parks: up to 70 ms measured, and the clocks are one. */
const SLACK_MS = 1500;
/** A refusal and the note that it ended the turn are two records. So long is the second waited for. */
const SETTLE_MS = 4000;
const INTERRUPTED = '[Request interrupted by user';
const NAME_RE = /^[A-Za-z0-9][A-Za-z0-9_-]{0,99}$/;
const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);

/**
 * The transcript of the agent that asked: the helper's own beside the conversation it belongs to, or that conversation. That of a
 * workflow's helper is not there but one folder further down, which follow() finds.
 */
function fileOf(transcript, { sessionId, agentId } = {}) {
  if (typeof transcript !== 'string' || !path.isAbsolute(transcript) || !transcript.endsWith('.jsonl')) return null;
  if (sessionId != null && !NAME_RE.test(String(sessionId))) return null;
  const main = sessionId ? path.join(path.dirname(transcript), `${sessionId}.jsonl`) : transcript;
  if (agentId == null || agentId === '') return main;
  return NAME_RE.test(String(agentId)) ? path.join(main.slice(0, -'.jsonl'.length), 'subagents', `agent-${agentId}.jsonl`) : null;
}

const HELPER_RE = /^(.*[\\/]subagents)[\\/](agent-[A-Za-z0-9_-]+\.jsonl)$/;
/** Where a helper's transcript is that is not where it belongs: in the folder of one of the workflows of its session, or null. */
async function inWorkflow(file) {
  const [, dir, name] = HELPER_RE.exec(file) || [];
  if (!dir) return null;
  let runs;
  try { runs = await fs.promises.readdir(path.join(dir, 'workflows'), { withFileTypes: true }); } catch { return null; }
  for (const run of runs) {
    if (!run.isDirectory() || !run.name.startsWith('wf_')) continue;
    const f = path.join(dir, 'workflows', run.name, name);
    try { if ((await fs.promises.stat(f)).isFile()) return f; } catch { /* not that one */ }
  }
  return null;
}

/** `rev` counts what was added to it: with the same one, the same question has the same answer (but see SETTLE_MS). */
const fresh = () => ({ ino: null, end: 0, uses: [], results: new Map(), answers: [], said: [], stoppedAt: null, from: null, rev: 0, readAt: 0, file: null });

/**
 * How a call ended that was asked about, by its result: `blocked`, by Claude Code itself after the time it had given its question;
 * `refused`, by a person; `answered`, so that it was run (well or not). Or null: refused by something else, a hook or a rule.
 */
function howIt(r, b) {
  const { decision, source } = isObj(r.permissionDecision) ? r.permissionDecision : {};
  if (r.toolDenialKind === 'user-rejected') return 'refused';
  if (decision === 'reject') return source === 'config' ? 'blocked' : null;
  return r.toolDenialKind || (b.is_error && !r.toolUseResult) ? null : 'answered';
}

/** One record of the file, into what is known of it. */
function take(t, r) {
  const at = Date.parse(r.timestamp);
  if (!Number.isFinite(at)) return;
  if (t.from === null || at < t.from) t.from = at;
  const content = r.message && r.message.content;
  const blocks = Array.isArray(content) ? content.filter(isObj) : [];
  if (r.type === 'assistant') {
    const msg = String((r.message && r.message.id) || r.uuid || at);
    t.stoppedAt = null;
    t.answers.push({ at, msg });
    for (const b of blocks) if (b.type === 'tool_use' && b.id) t.uses.push({ id: b.id, name: b.name, input: b.input, at, msg });
    return;
  }
  if (r.type !== 'user') return;
  const said = typeof content === 'string' ? content : blocks.filter((b) => b.type === 'text').map((b) => String(b.text)).join('');
  if (said.startsWith(INTERRUPTED)) { t.stoppedAt = at; return; }
  let results = 0;
  for (const b of blocks) {
    if (b.type !== 'tool_result' || !b.tool_use_id) continue;
    results++;
    t.results.set(b.tool_use_id, { at, denied: r.toolDenialKind === 'user-rejected', how: howIt(r, b) });
  }
  if (results) return;
  t.stoppedAt = null;
  if (!r.isMeta && said.trim()) t.said.push(at);
}

/** The whole lines of `buf` from byte `a` on; the place behind the last of them. */
async function takeLines(t, buf, a) {
  let done = 0;
  for (;;) {
    const nl = buf.indexOf(0x0a, a);
    if (nl < 0) return a;
    const type = nl > a ? leadingType(buf, a, nl) : null;
    if (type === null || type === 'assistant' || type === 'user') {
      let r = null;
      try { r = nl > a ? JSON.parse(buf.toString('utf8', a, nl)) : null; } catch { /* the rest of a line whose start was not read */ }
      if (isObj(r)) take(t, r);
      done += nl - a;
      if (done > FIRST_BYTES) { done = 0; await new Promise((ok) => { setImmediate(ok); }); }
    }
    a = nl + 1;
  }
}

async function bytes(file, from, len) {
  let fh;
  try {
    fh = await fs.promises.open(file, 'r');
    const buf = Buffer.alloc(len);
    const { bytesRead } = await fh.read(buf, 0, len, from);
    return buf.subarray(0, bytesRead);
  } catch { return null; } finally { if (fh) await fh.close().catch(() => { /* closed */ }); }
}

/**
 * What `file` says of its calls and their results: `t`, from an earlier look, with what was added since; or null when there is
 * no such file. `since`: the oldest question it is asked about, for which a first look goes back further when it has to.
 */
async function follow(t, file, { since = Infinity, onRead = null } = {}) {
  let st;
  file = (t && t.file) || file;
  try { st = await fs.promises.stat(file); } catch {
    file = await inWorkflow(file);
    if (!file) return null;
    try { st = await fs.promises.stat(file); } catch { return null; }
  }
  if (!st.isFile()) return null;
  const read = async (from, len) => { if (onRead) onRead(len); return bytes(file, from, len); };
  if (t && t.ino === st.ino && st.size >= t.end && st.size - t.end <= MOST_BYTES) {
    if (st.size === t.end) return t;
    const buf = await read(t.end, st.size - t.end);
    if (buf) { t.end += await takeLines(t, buf, 0); t.rev++; t.readAt = Date.now(); }
    return t;
  }
  const rev = t ? t.rev : 0;
  for (let want = FIRST_BYTES; ; want *= 4) {
    const len = Math.min(st.size, want, MOST_BYTES);
    t = { ...fresh(), ino: st.ino, end: st.size - len, file, rev: rev + 1, readAt: Date.now() };
    const buf = len ? await read(st.size - len, len) : null;
    if (!buf) return t;
    // A look that begins in the middle of a line begins with the next one.
    const first = len < st.size ? buf.indexOf(0x0a) + 1 : 0;
    t.end += await takeLines(t, buf, first);
    if (len >= st.size || len >= MOST_BYTES || (t.from !== null && t.from <= since - SLACK_MS)) return t;
  }
}

/**
 * Is `req` over, by what follow() has of the transcript of the agent that asked? null when nothing says so; or `at`, when it
 * ended, `denied`, that a person refused it, and `stopped`, that this ended the agent's turn as well.
 */
function endOf(t, req, now = Date.now()) {
  if (!t) return null;
  const all = t.uses.filter((u) => u.at <= req.ts + SLACK_MS);
  // A call without a result that somebody wrote after, and that others came after then, died with its Claude Code: the
  // conversation was resumed since.
  const newest = all.reduce((a, b) => (a && a.at > b.at ? a : b), null);
  const resumed = newest ? Math.max(...t.said.filter((at) => at <= newest.at)) : -Infinity;
  const then = all.filter((u) => u.at >= resumed || u.msg === newest.msg || t.results.has(u.id));
  const over = (at, denied) => {
    const stopped = t.stoppedAt !== null && t.stoppedAt >= at;
    if (denied && !stopped && now - at < SETTLE_MS && !t.answers.some((a) => a.at > at)) return null;
    return { at, denied, stopped };
  };
  // The same call made again after one of them ended is another question's, however close they are: a request comes after its
  // own call, and before the end of it.
  const alike = then.filter((u) => u.name === req.tool && deepEqual(u.input, req.input));
  const first = Math.min(...alike.map((u) => t.results.get(u.id)).filter((e) => e && e.at >= req.ts).map((e) => e.at));
  const same = alike.filter((u) => u.at < first);
  const ends = (same.length ? same : then).map((u) => t.results.get(u.id));
  if (!ends.length || ends.some((e) => !e)) return null;
  const last = ends.reduce((a, b) => (b.at > a.at ? b : a));
  if (last.at < req.ts) return null;
  if (same.length) return over(last.at, last.denied);
  const before = new Set(t.answers.filter((a) => a.at <= req.ts + SLACK_MS).map((a) => a.msg));
  const later = t.answers.find((a) => a.at >= last.at && !before.has(a.msg));
  return later ? { at: later.at, denied: false, stopped: false } : null;
}

/**
 * How `req`, which endOf() calls over, came to its end: `blocked`, `refused` or `answered` (howIt); null where that is not said, as by a
 * call that is not found, or by two alike that did not end alike.
 */
function howOf(t, req) {
  if (!t) return null;
  // One that had ended before is an earlier question's.
  const alike = t.uses.filter((u) => u.at <= req.ts + SLACK_MS && u.name === req.tool && deepEqual(u.input, req.input))
    .map((u) => ({ at: u.at, end: t.results.get(u.id) || null })).filter((u) => !u.end || u.end.at >= req.ts);
  // The same command again came after the first of them had ended: that one is its own question's.
  const first = Math.min(...alike.filter((u) => u.end).map((u) => u.end.at));
  const how = new Set(alike.filter((u) => u.at < first).map((u) => (u.end ? u.end.how : null)));
  return how.size === 1 ? [...how][0] : null;
}

module.exports = { fileOf, follow, endOf, howOf, SLACK_MS, SETTLE_MS };
