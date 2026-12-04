'use strict';
// E7 hostile check (untracked): "a transcript with no conversational record,
// read from byte 0, is idle". Pure: no daemon, no tmux, no real file. The
// reader (transcriptTail/transcriptBoundary) is lifted out of huginn-appd.js
// and run against a scripted fs; the eb2b894e rule is compiled from git.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const Module = require('node:module');
const { execFileSync } = require('node:child_process');

const NEW = require('../lib/typing');
const libDir = path.join(__dirname, '..', 'lib');
const repo = path.join(__dirname, '..', '..', '..');
const OLD = (() => {
  const src = execFileSync('git', ['-C', repo, 'show', 'eb2b894e:server/appd/lib/typing.js'], { encoding: 'utf8' });
  const file = path.join(libDir, 'typing-eb2b894e.js');
  const m = new Module(file, module);
  m.filename = file;
  m.paths = Module._nodeModulePaths(libDir);
  m._compile(src, file);
  return m.exports;
})();

// ---------------------------------------------------------------- records
const SID = '0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d';
const L = (o) => JSON.stringify({ sessionId: SID, ...o });
const file = (...recs) => `${recs.map(L).join('\n')}\n`;
const NUL = String.fromCharCode(0);
const BOM = String.fromCharCode(0xFEFF);
const CR = String.fromCharCode(13);

const prompt = (text) => ({ type: 'user', message: { role: 'user', content: text }, promptId: 'p0' });
const answer = { type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'ok' }], stop_reason: 'end_turn' } };
const toolUse = { type: 'assistant', message: { role: 'assistant', content: [{ type: 'tool_use', id: 't1', name: 'Bash', input: {} }], stop_reason: 'tool_use' } };
const toolResult = { type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 't1', content: 'x' }] } };
const apiError = { type: 'assistant', isApiErrorMessage: true, message: { role: 'assistant', content: [{ type: 'text', text: '429' }] } };
const turnEnd = { type: 'system', subtype: 'turn_duration', durationMs: 900 };
const stopHook = { type: 'system', subtype: 'stop_hook_summary' };
const informational = { type: 'system', subtype: 'informational', content: 'hi' };
const cmdName = (cmd) => ({ type: 'system', subtype: 'local_command', level: 'info', isMeta: false,
  content: `<command-name>/${cmd}</command-name>\n            <command-message>${cmd}</command-message>\n            <command-args></command-args>` });
const cmdOut = (cmd) => ({ type: 'system', subtype: 'local_command', level: 'info', isMeta: false,
  content: `<local-command-stdout>${cmd} done</local-command-stdout>`, commandRun: { command: cmd, args: '' } });
const cmdErr = { type: 'system', subtype: 'local_command', content: '<local-command-stderr>no</local-command-stderr>' };
const renameNote = { type: 'user', isMeta: true, promptId: 'p1',
  message: { role: 'user', content: '<system-reminder>\nThe user named this session "w". This may indicate the session\'s focus or intent.\n</system-reminder>' } };
const titles = [{ type: 'custom-title', customTitle: 'w' }, { type: 'agent-name', agentName: 'w' }];
const rename = [...titles, { type: 'mode', mode: 'normal' }, cmdName('rename'), cmdOut('rename'), renameNote];
const caveat = { type: 'user', isMeta: true, message: { role: 'user', content: '<local-command-caveat>Caveat</local-command-caveat>' } };
const oldIn = { type: 'user', message: { role: 'user', content: '<command-name>/model</command-name>' } };
const oldOut = { type: 'user', message: { role: 'user', content: '<local-command-stdout>Set model</local-command-stdout>' } };
const bashIn = { type: 'user', message: { role: 'user', content: '<bash-input>ls</bash-input>' } };
const bashOut = { type: 'user', message: { role: 'user', content: '<bash-stdout>a</bash-stdout><bash-stderr></bash-stderr>' } };
const peer = { type: 'user', isMeta: true, promptSource: 'system', origin: { kind: 'peer', name: 'x' }, turnOrigin: 'queued', turnPosition: 'start',
  message: { role: 'user', content: 'Another Claude session sent a message' } };
const idleNotice = { type: 'user', isMeta: true, turnOrigin: 'queued', turnPosition: 'start', queuePriority: 'next', message: { role: 'user', content: 'idle now' } };
const taskNotice = { type: 'user', isMeta: true, origin: { kind: 'task-notification' }, message: { role: 'user', content: 'task done' } };
const skillText = { type: 'user', isMeta: true, sourceToolUseID: 't9', turnCompanion: true, message: { role: 'user', content: [{ type: 'text', text: 'skill' }] } };
const hookNote = { type: 'user', isMeta: true, message: { role: 'user', content: '<system-reminder>\nSessionStart hook additional context: hi\n</system-reminder>' } };
const enqueue = { type: 'queue-operation', operation: 'enqueue', timestamp: '2026-12-04T00:00:00.000Z', content: 'first prompt' };
const dequeue = { type: 'queue-operation', operation: 'dequeue', timestamp: '2026-12-04T00:00:00.100Z' };
const attachHook = { type: 'attachment', attachment: { type: 'hook_additional_context', hookName: 'SessionStart:startup', content: ['hi'] } };
const attachPerm = { type: 'attachment', attachment: { type: 'command_permissions', allowedTools: [] } };
const progress = { type: 'progress', data: { type: 'hook_progress', hookEvent: 'SessionStart', hookName: 'SessionStart:startup' } };
const progressUps = { type: 'progress', data: { type: 'hook_progress', hookEvent: 'UserPromptSubmit', hookName: 'UserPromptSubmit' } };
const summary = { type: 'summary', summary: 'Earlier work', leafUuid: '11111111-2222-4333-8444-555555555555' };
const sideUser = { type: 'user', isSidechain: true, message: { role: 'user', content: 'subagent task' } };
const sideTool = { type: 'assistant', isSidechain: true, message: { role: 'assistant', content: [{ type: 'tool_use', id: 's1', name: 'Read', input: {} }], stop_reason: 'tool_use' } };
const snapshot = { type: 'file-history-snapshot', messageId: 'm1', snapshot: { trackedFileBackups: {} }, isSnapshotUpdate: false };
const compactBoundary = { type: 'system', subtype: 'compact_boundary', compactMetadata: { trigger: 'auto', preTokens: 9 } };
const compactSummary = { type: 'user', isCompactSummary: true, message: { role: 'user', content: 'continued' } };

const IDLE0 = { idle: true, lastKind: null, unknown: false };
const UNSEEN = { idle: false, lastKind: null, unknown: true };
const whole = (s) => NEW.boundaryFromTail(s, { fromStart: true });

// ---------------------------------------------------------------- the reader, lifted
const appdSrc = fs.readFileSync(path.join(__dirname, '..', 'huginn-appd.js'), 'utf8');
function grab(marker) {
  const i = appdSrc.indexOf(marker);
  assert.ok(i >= 0, `${marker} not found in huginn-appd.js`);
  return appdSrc.slice(i, appdSrc.indexOf('\n}\n', i) + 2);
}
const readerSrc = `${appdSrc.match(/const TAIL_WIDEN_CAP_BYTES = [^;]+;/)[0]}\n${grab('function transcriptTail(')}\n`
  + `${grab('function transcriptBoundary(')}\nreturn { transcriptTail, transcriptBoundary };`;
// eslint-disable-next-line no-new-func
const reader = (fsImpl) => new Function('fs', 'typing', readerSrc)(fsImpl, NEW);

/**
 * A file that changes between the reader's stat and its read: `stat` sees the
 * file as it was (`atStat`), open/read see it as it is now (`now`), which is a
 * truncation, a rewrite at the same path (new inode) or an append.
 */
function racing(atStat, now) {
  const was = Buffer.from(atStat);
  const cur = Buffer.from(now);
  return {
    statSync: () => ({ size: was.length }),
    openSync: () => 7,
    // The size of the file the open descriptor is on: the file as it is now.
    fstatSync: () => ({ size: cur.length }),
    readSync: (fd, buf, off, len, pos) => {
      const n = Math.max(0, Math.min(len, cur.length - pos));
      if (n > 0) cur.copy(buf, off, pos, pos + n);
      return n;
    },
    closeSync: () => { },
  };
}
const steady = (content) => racing(content, content);

// ============================================================ attack 1: `start` honesty
test('A1 append between open and read: the open file is sized at the descriptor, so start 0 comes with the whole file as it is now', () => {
  const before = file(...rename);
  const after = before + file(prompt('fix the tests'));
  const { transcriptTail, transcriptBoundary } = reader(racing(before, after));
  const t = transcriptTail('/x.jsonl');
  assert.equal(t.start, 0);
  assert.equal(t.text, after, 'the text IS the file as it is now, all of it');
  assert.equal(transcriptBoundary('/x.jsonl').idle, false, 'the prompt that landed before the read is seen');
  assert.equal(reader(steady(after)).transcriptBoundary('/x.jsonl').idle, false, 'the next read sees the prompt');
});

test('A1 truncation between open and read: the open file is sized at the descriptor, so no zero fill and the window is the whole (shorter) file', () => {
  const before = file(...rename, prompt('long'), toolUse);
  const after = file(...rename);
  const t = reader(racing(before, after)).transcriptTail('/x.jsonl');
  assert.equal(t.start, 0);
  assert.ok(!t.text.includes(NUL), 'no NUL padding: every byte of the text is in the file');
  assert.equal(t.text, after);
  assert.equal(reader(racing(before, after)).transcriptBoundary('/x.jsonl').idle, true, 'a rename-only file read whole: no turn ever ran');
});

test('A1 DEFECT: the file rewritten at its path between stat and read, the old size landing on a line end of the new one: a turn reads idle', () => {
  // The old file (at stat): a running turn. The new file at the same path (a
  // rewrite, or truncate-and-regrow): the same turn behind a bigger head of
  // bookkeeping. stat and read are of different files; the reader returns the
  // new file's first old-size bytes with start 0, i.e. "the whole file".
  const turn = file(...rename, prompt('refactor the parser'), toolUse);
  const size = Buffer.byteLength(turn);
  let head = file(...rename);
  const pad = (n) => L({ type: 'ai-title', aiTitle: 'p'.repeat(n) });
  const fill = size - Buffer.byteLength(head) - Buffer.byteLength(`${pad(0)}\n`);
  assert.ok(fill > 0);
  head += `${pad(fill)}\n`;
  assert.equal(Buffer.byteLength(head), size, 'the new head ends exactly where the old file did');
  const now = head + file(prompt('refactor the parser'), toolUse);
  assert.equal(OLD.boundaryFromTail(turn).idle, false, 'the old file: mid-turn');
  assert.equal(NEW.boundaryFromTail(now, { fromStart: true }).idle, false, 'the new file, read whole: mid-turn');
  const b = reader(racing(turn, now)).transcriptBoundary('/x.jsonl');
  assert.equal(b.idle, false, `start 0 promised the whole file; the read was a prefix of another one: ${JSON.stringify(b)}`);
});

// ============================================================ attack 2: the first prompt racing the send
// The records 2.1.3xx writes as a prompt is submitted, in file order; an
// automated send reads somewhere in between. Every prefix is read twice: as a
// fresh session (from byte 0) and as eb2b894e read the same records after a
// finished turn (the window every idle session already had).
const submit = [progressUps, enqueue, dequeue, snapshot, prompt('first prompt'), attachPerm, toolUse];
test('A2 once the prompt record is on disk (before the stat), no read from byte 0 says idle; before it, fresh reads as post-turn always did', () => {
  for (let k = 0; k <= submit.length; k++) {
    const part = submit.slice(0, k);
    const fresh = whole(file(...rename, ...part));
    const postTurn = OLD.boundaryFromTail(file(prompt('a'), answer, turnEnd, ...rename, ...part));
    if (k > submit.indexOf(submit.find((r) => r.promptId === 'p0'))) {
      assert.equal(fresh.idle, false, `prefix ${k}: the prompt is on disk`);
    } else {
      assert.equal(fresh.idle, postTurn.idle, `prefix ${k}: fresh ${JSON.stringify(fresh)} vs post-turn ${JSON.stringify(postTurn)}`);
    }
  }
  // The prompt record caught half-written, with or without its newline yet.
  const p = L(prompt('first prompt'));
  for (let cut = 1; cut < p.length; cut += 7) assert.equal(whole(`${file(...rename)}${p.slice(0, cut)}`).idle, false, `cut ${cut}`);
  assert.equal(whole(`${file(...rename)}${p}`).idle, false, 'whole record, newline not yet written');
});

// ============================================================ attack 3: bookkeeping that means a turn is coming or running
test('A3 each record alone from byte 0 (and behind a /rename): what the code says, against eb2b894e after a finished turn', (t) => {
  const cases = [
    ['queue-operation enqueue', [enqueue]], ['queue-operation dequeue', [enqueue, dequeue]],
    ['attachment (SessionStart hook)', [attachHook]], ['attachment (permissions)', [attachPerm]],
    ['progress SessionStart', [progress]], ['progress UserPromptSubmit', [progressUps]],
    ['summary (resumed, turns in another file)', [summary]], ['file-history-snapshot', [snapshot]],
    ['sidechain user', [sideUser]], ['sidechain tool_use', [sideTool]],
    ['isMeta peer message (TURN_FIELDS)', [peer]], ['isMeta idle notice', [idleNotice]], ['isMeta task notice', [taskNotice]],
    ['isMeta skill text', [skillText]], ['isMeta hook note, no TURN_FIELDS', [hookNote]],
    ['compaction (turns ran before it)', [compactBoundary, compactSummary]],
    ['system informational', [informational]], ['bash mode, old shape', [bashIn, bashOut]],
  ];
  const rows = [];
  for (const [what, recs] of cases) {
    const alone = whole(file(...recs));
    const behind = whole(file(...rename, ...recs));
    const old = OLD.boundaryFromTail(file(prompt('a'), answer, turnEnd, ...recs));
    rows.push(`${what}: alone=${alone.unknown ? 'unknown' : alone.idle} behind-rename=${behind.unknown ? 'unknown' : behind.idle} eb2b894e-post-turn=${old.unknown ? 'unknown' : old.idle}`);
    // A record that IS a turn (a user/assistant record nobody steps over) is answered before the new rule runs.
    if ([sideUser, sideTool, peer, idleNotice, taskNotice, skillText, hookNote].includes(recs[0])) {
      assert.equal(alone.idle, false, what);
      assert.equal(behind.idle, false, what);
    } else if (recs[0] === compactBoundary) {
      assert.deepEqual(alone, UNSEEN, what);
    } else {
      // Pure bookkeeping: idle from byte 0 exactly when eb2b894e read it idle after a finished turn.
      assert.equal(alone.idle, old.idle, what);
      assert.equal(behind.idle, old.idle, what);
    }
  }
  t.diagnostic(rows.join('\n'));
});

// ============================================================ attack 4: line-level hostility at byte 0
test('A4 partial first line, CRLF, BOM, and a last line with no newline that is a prompt', () => {
  const r = file(...rename);
  assert.deepEqual(whole(L(rename[0]).slice(0, 20)), UNSEEN, 'the first record half-written');
  assert.deepEqual(whole(`${L(rename[0]).slice(0, 20)}\n${r}`), UNSEEN, 'a fragment at byte 0 is a record nobody could read');
  assert.deepEqual(whole(r.split('\n').join(`${CR}\n`)), IDLE0, 'CRLF: the same records, the same answer');
  assert.deepEqual(whole(`${BOM}${r}`), IDLE0, 'a BOM before the first record (trim drops U+FEFF)');
  assert.equal(whole(`${BOM}${L(prompt('x'))}`).idle, false, 'a BOM before a prompt does not hide it');
  assert.equal(whole(`${r}${L(prompt('typed'))}`).idle, false, 'a last prompt line with no newline');
  assert.equal(whole(`${r.split('\n').join(`${CR}\n`)}${L(prompt('typed'))}${CR}`).idle, false, 'CRLF, last line a prompt');
  assert.deepEqual(whole(`${r}${NUL}${NUL}`), UNSEEN, 'zero fill after the records');
  assert.deepEqual(whole(`${r}{}\n`), IDLE0, 'an empty object is a record (noted: it counts as bookkeeping)');
});

// ============================================================ attack 6: old behaviour preserved
function rng(seed) {
  let s = seed >>> 0;
  return () => { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; };
}
const POOL = [prompt('x'), { type: 'user', message: { role: 'user', content: [{ type: 'text', text: 'y' }] } }, answer, toolUse, toolResult,
  apiError, turnEnd, stopHook, informational, cmdName('rename'), cmdOut('rename'), cmdErr, renameNote, caveat, oldIn, oldOut, bashIn, bashOut,
  peer, idleNotice, taskNotice, skillText, hookNote, enqueue, dequeue, attachHook, attachPerm, progress, progressUps, summary, sideUser,
  sideTool, snapshot, compactBoundary, compactSummary, ...titles, { type: 'mode', mode: 'plan' }, { type: 'last-prompt', lastPrompt: 'x' }];
const JUNK = ['not json', '42', '[]', 'null', '{}', '"s"', '{"type":"user","message":{"ro', ''];
function sample(r) {
  const lines = [];
  const n = Math.floor(r() * 12);
  for (let i = 0; i < n; i++) {
    const x = r();
    if (x < 0.08) lines.push(JUNK[Math.floor(r() * JUNK.length)]);
    else lines.push(L(POOL[Math.floor(r() * POOL.length)]));
  }
  let s = lines.join(r() < 0.2 ? `${CR}\n` : '\n');
  if (r() < 0.3) { const f = L(POOL[Math.floor(r() * POOL.length)]); s = `${f.slice(Math.floor(r() * f.length))}\n${s}`; }
  if (r() < 0.7) s += '\n';
  if (r() < 0.15) { const f = L(POOL[Math.floor(r() * POOL.length)]); s += f.slice(0, Math.floor(r() * f.length)); }
  if (r() < 0.05) s = `${BOM}${s}`;
  return s;
}

test('A6 property: without fromStart (absent, null, false, {}, non-true) the answer is exactly eb2b894e\'s; with it, only an `unknown` may change, and only to idle', () => {
  const r = rng(0xE7);
  let changed = 0;
  let unknowns = 0;
  for (let i = 0; i < 20000; i++) {
    const s = sample(r);
    const old = OLD.boundaryFromTail(s);
    assert.deepEqual(NEW.boundaryFromTail(s), old, `no opts: ${JSON.stringify(s)}`);
    for (const o of [undefined, null, false, {}, { fromStart: false }, { fromStart: 1 }, { fromStart: 'true' }]) {
      assert.deepEqual(NEW.boundaryFromTail(s, o), old, `opts ${JSON.stringify(o)}: ${JSON.stringify(s)}`);
    }
    const w = whole(s);
    if (!old.unknown) assert.deepEqual(w, old, `fromStart changed a seen answer: ${JSON.stringify(s)}`);
    else {
      unknowns += 1;
      if (w.idle) { changed += 1; assert.deepEqual(w, IDLE0); } else assert.deepEqual(w, old);
    }
  }
  assert.ok(unknowns > 500 && changed > 50, `the generator reaches the new rule: ${unknowns} unknown, ${changed} changed`);
});
