'use strict';
// The index of the PERSON's own messages over a whole transcript (lib/personindex.js),
// which the scroll ruler marks before the pages holding them have loaded.
//
// What it has to get right, attacked here:
//  - exactly the bubbles the reader draws as the person's (`kind: 'user'`, not a
//    side chain): never a tool result, a peer note, a slash-command chip, a skill
//    body, the compaction summary or a notification; queued messages delivered by
//    `remove` and by `dequeue` once each, the dequeue's echo swallowed;
//  - each one's `at` is the same byte the reader stamps on that bubble, and paging
//    back until `windowStart <= at` always brings the bubble in;
//  - cheap: a tool-result record is never parsed, a grown file is read from where
//    the last scan stopped, a replaced or shortened one is read again;
//  - bounded, and previews are one clean line of at most 60 characters.
//
// SAFETY: scratch files only.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { readTranscript } = require('../lib/transcript');
const { personIndex, personIndexStats, PREVIEW_CHARS, MAX_ENTRIES } = require('../lib/personindex');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-pidx-'));
process.on('exit', () => { try { fs.rmSync(tmp, { recursive: true, force: true }); } catch { /* gone */ } });

let clock = Date.parse('2026-11-20T10:00:00Z');
const ts = (gap = 1000) => new Date(clock += gap).toISOString();
// Real records lead with `parentUuid`, not `type`: both shapes are exercised.
const rec = (o, real = true) => `${JSON.stringify(real ? { parentUuid: 'p', isSidechain: false, ...o } : o)}\n`;
const human = (text, extra = {}) => rec({ type: 'user', timestamp: ts(), message: { role: 'user', content: text }, origin: { kind: 'human' }, ...extra });
const reply = (text) => rec({ type: 'assistant', timestamp: ts(), message: { role: 'assistant', content: [{ type: 'text', text }] } });
const toolUse = (id) => rec({ type: 'assistant', timestamp: ts(), message: { role: 'assistant', content: [{ type: 'tool_use', id, name: 'Bash', input: { command: 'ls' } }] } });
const toolResult = (id, body) => rec({ type: 'user', timestamp: ts(), message: { role: 'user', content: [{ tool_use_id: id, type: 'tool_result', content: body }] } });
const queueOp = (operation, content) => rec({ type: 'queue-operation', operation, timestamp: ts(), ...(content != null ? { content } : {}) }, false);

let n = 0;
function write(body) {
  const f = path.join(tmp, `t${n++}.jsonl`);
  fs.writeFileSync(f, body);
  return f;
}

/** The person's bubbles as ONE cold read of the whole file draws them, with the byte the reader stamps. */
function readerPeople(file) {
  const size = fs.statSync(file).size;
  const t = readTranscript(file, { until: size, limit: 100000 });
  assert.strictEqual(t.windowStart, 0, 'the fixture fits one window');
  return t.events.filter((e) => e.kind === 'user' && !e.sidechain).map((e) => ({ at: e.at, text: e.text }));
}

function mixedSession() {
  let s = '';
  s += human('first: open the parser');
  s += reply('ok');
  s += toolUse('t1');
  s += toolResult('t1', 'x'.repeat(5000));
  s += toolResult('t1b', [{ type: 'text', text: 'a tool answer carrying a text block' }]);
  // A side chain: an old-style subagent prompt in the main file.
  s += rec({ type: 'user', isSidechain: true, timestamp: ts(), message: { role: 'user', content: 'subagent task prompt' } });
  // A peer's message, the compaction summary, a skill body, a slash command, a notification.
  s += rec({ type: 'user', timestamp: ts(), origin: { kind: 'peer', name: 'other' }, message: { role: 'user', content: '<cross-session-message from="other">hello from a peer</cross-session-message>' } });
  s += rec({ type: 'user', timestamp: ts(), isCompactSummary: true, message: { role: 'user', content: 'Summary of everything so far' } });
  s += rec({ type: 'user', timestamp: ts(), sourceToolUseID: 'toolu_skill', message: { role: 'user', content: 'Base directory for this skill: /x\n\n# Skill body' } });
  s += rec({ type: 'user', timestamp: ts(), message: { role: 'user', content: '<command-name>/effort</command-name>\n<command-args>max</command-args>' } });
  s += queueOp('enqueue', '<task-notification><task-id>b1</task-id><status>completed</status><summary>done</summary></task-notification>');
  s += rec({ type: 'user', timestamp: ts(), origin: { kind: 'task-notification' }, message: { role: 'user', content: '<task-notification><task-id>b1</task-id><status>completed</status><summary>done</summary></task-notification>' } });
  // Typed while busy, delivered mid-turn by `remove` (no user record follows).
  s += queueOp('enqueue', 'second: also the lexer');
  s += reply('working');
  s += queueOp('remove', 'second: also the lexer');
  // Typed while busy twice with the same words, drained by `dequeue`; Claude Code
  // then writes each as a user record (the echo), which is not a new message.
  s += queueOp('enqueue', 'ok');
  s += queueOp('enqueue', 'ok');
  s += reply('turn ends');
  s += queueOp('dequeue');
  s += human('ok');
  s += human('ok');
  // ...and the same words typed later ARE a new message.
  s += reply('next');
  s += human('ok');
  // A record written with `type` first, an array with an image and text.
  s += rec({ type: 'user', timestamp: ts(), message: { role: 'user', content: [{ type: 'image', source: { type: 'base64', data: 'AAAA' } }, { type: 'text', text: 'third: what is in this picture' }] } }, false);
  // Still waiting at the end of the file.
  s += queueOp('enqueue', 'fourth: still waiting');
  return s;
}

test('H3: the index holds exactly the bubbles the reader draws as the person\'s, at the bytes it stamps', async () => {
  const f = write(mixedSession());
  const idx = await personIndex(f);
  const want = readerPeople(f);
  assert.ok(want.length >= 6, `the fixture draws the person's messages (${want.length})`);
  for (const w of want) assert.strictEqual(typeof w.at, 'number', `the reader stamps "at" on ${w.text}`);
  assert.deepStrictEqual(idx.messages.map((m) => m.at), want.map((w) => w.at), 'same positions as the reader');
  const texts = idx.messages.map((m) => m.text);
  assert.deepStrictEqual(texts, want.map((w) => w.text), 'same messages as the reader');
  for (const bad of ['subagent task prompt', 'hello from a peer', 'Summary of everything so far', 'a tool answer carrying a text block']) {
    assert.ok(!texts.some((t) => t.includes(bad)), `not a message of the person: ${bad}`);
  }
  assert.strictEqual(texts.filter((t) => t === 'ok').length, 3, 'two drained copies (echoes swallowed) and one typed later');
  assert.strictEqual(idx.size, fs.statSync(f).size, 'the scan covers the whole file');
  for (const m of idx.messages) assert.ok(Number.isInteger(m.ts) && m.ts > 1.7e9, 'each has a time in seconds');
});

test('H1: paging back until windowStart <= at brings each message in, once, with that same at', async () => {
  let s = '';
  for (let i = 0; i < 120; i++) {
    s += human(`message number ${i}`);
    s += toolUse(`u${i}`);
    s += toolResult(`u${i}`, 'y'.repeat(3000));
    s += reply(`answer ${i} ${'z'.repeat(1500)}`);
    if (i % 17 === 5) { s += queueOp('enqueue', `queued ${i}`); s += reply('busy'); s += queueOp('remove', `queued ${i}`); }
  }
  const f = write(s);
  const idx = await personIndex(f);
  assert.strictEqual(idx.messages.length, 120 + 7);
  // A client: a cold tail, then pages with until = windowStart, small pages so seams are many.
  let view = readTranscript(f, { limit: 40 });
  let pages = 1;
  for (const m of idx.messages.slice().reverse()) {
    while (view.windowStart > m.at) {
      const older = readTranscript(f, { until: view.windowStart, limit: 40 });
      assert.ok(older.windowStart < view.windowStart, 'every page makes progress');
      view = { ...view, events: older.events.concat(view.events), windowStart: older.windowStart };
      pages++;
    }
    const hits = view.events.filter((e) => e.kind === 'user' && e.text === m.text);
    assert.strictEqual(hits.length, 1, `"${m.text}" is loaded exactly once once windowStart <= at`);
    // A queued message is indexed at its enqueue; a page split between the
    // enqueue and its delivery draws it at the delivery, which is below.
    if (m.text.startsWith('queued ')) assert.ok(hits[0].at >= m.at, `"${m.text}" is at or below its enqueue`);
    else assert.strictEqual(hits[0].at, m.at, `"${m.text}" carries the index's position`);
  }
  assert.ok(pages > 5, `the walk crossed many seams (${pages} pages)`);
});

test('a message pulled back out of the queue has no mark: it was never sent, and the reader draws none', async () => {
  const f = write(human('first') + queueOp('enqueue', 'never sent') + queueOp('enqueue', 'sent') + reply('working'));
  assert.deepStrictEqual((await personIndex(f)).messages.map((m) => m.text), ['first', 'never sent', 'sent'], 'it waits');
  fs.appendFileSync(f, queueOp('popAll', 'never sent') + queueOp('remove', 'sent') + queueOp('enqueue', 'edited') + queueOp('popOne', 'edited') + queueOp('popAll', 'of nobody'));
  const drawn = readTranscript(f, { until: fs.statSync(f).size, limit: 1000 }).events.filter((e) => e.kind === 'user').map((e) => e.text);
  assert.deepStrictEqual(drawn, ['first', 'sent']);
  assert.deepStrictEqual((await personIndex(f)).messages.map((m) => m.text), drawn);
  assert.strictEqual((await personIndex(f)).dropped, 0);
});

test('a page says when each message was delivered that an earlier page had waiting, and the index has that time', async () => {
  const f = write(human('first') + queueOp('enqueue', 'one') + queueOp('enqueue', 'two'));
  let at = readTranscript(f, { limit: 1000 }).nextOffset;
  const more = (text) => { fs.appendFileSync(f, text); const p = readTranscript(f, { offset: at, limit: 1000 }); at = p.nextOffset; return p; };
  assert.ok(!('deliveredAt' in more(reply('working'))), 'nothing is said when nothing was delivered');
  const into = more(queueOp('remove', 'one'));
  const drained = more(queueOp('dequeue') + human('two'));
  const marks = (await personIndex(f)).messages;
  assert.deepStrictEqual([into.deliveredQueued, drained.deliveredQueued], [['one'], ['two']]);
  assert.deepStrictEqual([...into.deliveredAt, ...drained.deliveredAt], [marks[1].ts, marks[2].ts]);
});

test('H3: cheap — tool results are never parsed, growth reads only the new bytes', async () => {
  let s = '';
  for (let i = 0; i < 400; i++) { s += toolUse(`c${i}`); s += toolResult(`c${i}`, 'w'.repeat(20000)); }
  s += human('the only message');
  const f = write(s);
  const first = await personIndex(f);
  assert.deepStrictEqual(first.messages.map((m) => m.text), ['the only message']);
  const st1 = personIndexStats(f);
  assert.ok(st1.parsed <= 2, `tool-result records skipped unparsed (parsed ${st1.parsed})`);
  assert.strictEqual(st1.bytesScanned, fs.statSync(f).size);
  const before = fs.statSync(f).size;
  fs.appendFileSync(f, reply('sure') + human('a second message'));
  const grown = await personIndex(f);
  const st2 = personIndexStats(f);
  assert.strictEqual(st2.bytesScanned, fs.statSync(f).size - before, 'only the appended bytes were read');
  assert.deepStrictEqual(grown.messages.map((m) => m.text), ['the only message', 'a second message']);
  // A half-written line at the end is left for next time, not lost.
  const half = human('third, being written');
  fs.appendFileSync(f, half.slice(0, 30));
  const partial = await personIndex(f);
  assert.strictEqual(partial.messages.length, 2);
  fs.appendFileSync(f, half.slice(30));
  assert.deepStrictEqual((await personIndex(f)).messages.map((m) => m.text).slice(-1), ['third, being written']);
});

test('H3: cheap — a tool result whose answer is text blocks is not parsed either, and the index still matches the reader', async () => {
  let s = '';
  for (let i = 0; i < 200; i++) {
    s += toolUse(`d${i}`);
    s += toolResult(`d${i}`, [{ type: 'text', text: 'w'.repeat(20000) }, { type: 'text', text: 'more' }]);
  }
  s += human('the one message');
  s += rec({ type: 'user', timestamp: ts(), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'x', content: [{ type: 'text', text: 'other key order' }] }] } });
  const f = write(s);
  const got = await personIndex(f);
  assert.deepStrictEqual(got.messages.map((m) => m.text), ['the one message']);
  assert.ok(personIndexStats(f).parsed <= 2, `tool results with text blocks skipped unparsed (parsed ${personIndexStats(f).parsed})`);
  assert.deepStrictEqual(got.messages.map((m) => m.at), readerPeople(f).map((w) => w.at), 'same positions as the reader');
});

test('H3: a replaced or shortened transcript is read again from the start', async () => {
  const f = write(human('one') + human('two'));
  assert.strictEqual((await personIndex(f)).messages.length, 2);
  fs.writeFileSync(f, human('different'));
  assert.deepStrictEqual((await personIndex(f)).messages.map((m) => m.text), ['different']);
  const g = path.join(tmp, 'replaced.jsonl');
  fs.writeFileSync(g, human('a') + human('b') + human('c'));
  await personIndex(g);
  fs.renameSync(write(human('a') + human('b') + human('c') + human('d')), g);
  assert.strictEqual((await personIndex(g)).messages.length, 4, 'a new file under the same name');
});

test('H3: previews are one clean line, at most 60 characters, no control, bidi or zero-width characters', async () => {
  const nasty = `line one\nline\ttwo ${String.fromCharCode(0x202e)}evil${String.fromCharCode(0x2066)} ${String.fromCharCode(0x200b)}zero ${String.fromCharCode(0x1b)}[31mred ${String.fromCharCode(0x2028)} ${String.fromCodePoint(0xe0041)}tag ${'long '.repeat(40)}`;
  const f = write(human(nasty));
  const [m] = (await personIndex(f)).messages;
  assert.ok(m.text.length <= PREVIEW_CHARS + 1, `bounded (${m.text.length})`);
  for (const ch of m.text) {
    const c = ch.codePointAt(0);
    const bad = c < 0x20 || (c >= 0x7f && c <= 0x9f) || (c >= 0x200b && c <= 0x200f) || (c >= 0x2028 && c <= 0x202e)
      || (c >= 0x2060 && c <= 0x206f) || c === 0xfeff || c === 0x061c || (c >= 0xe0000 && c <= 0xe007f);
    assert.ok(!bad, `no U+${c.toString(16)} in the preview`);
  }
  assert.ok(m.text.startsWith('line one line two'), `one line, whitespace collapsed: ${m.text}`);
});

test('H3: bounded — past the cap the newest are kept and the rest counted', async () => {
  let s = '';
  for (let i = 0; i < MAX_ENTRIES + 25; i++) s += human(`m${i}`);
  const f = write(s);
  const idx = await personIndex(f);
  assert.strictEqual(idx.messages.length, MAX_ENTRIES);
  assert.strictEqual(idx.dropped, 25);
  assert.strictEqual(idx.messages[idx.messages.length - 1].text, `m${MAX_ENTRIES + 24}`);
});

test('H2: callers at once share one scan', async () => {
  const f = write(human('x') + human('y'));
  const [a, b] = await Promise.all([personIndex(f), personIndex(f)]);
  assert.deepStrictEqual(a, b);
  assert.strictEqual(personIndexStats(f).scans, 1);
});
