'use strict';
// The empty-page backstop of the 256 KB earlier-history pages. The window guess
// (drawGuess) counts a record the reader draws nothing for, and that record is too
// big to share a page: the pass stopped above it and the page held nothing. A
// slash command's caveat is such a record: the guess has no case for machine text.
// Scratch files only, no daemon. The builder's reader (2b065286) is the red run.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const u = require('./transcript-page-up-checks-util');

const BUILDER = u.readerAt('2b065286');
after(() => u.cleanup());

const T0 = Date.parse('2026-11-02T08:00:00.000Z');
const empty = (pages) => pages.slice(0, -1).filter((p) => p.windowStart > 0 && p.events.length === 0)
  .map((p) => `${p.windowStart}..${p.nextOffset}`);

test('a 300 KB slash-command caveat, which draws nothing, never makes a page of zero events above the top', () => {
  const file = path.join(u.scratch(), 'caveat.jsonl');
  const recs = [];
  const want = [];
  const rec = (o) => { recs.push({ ...o, isSidechain: false, uuid: `u${recs.length}`, timestamp: new Date(T0 + recs.length * 1000).toISOString() }); };
  const mark = () => { const m = `CK${String(recs.length).padStart(5, '0')}`; want.push(m); return m; };
  for (let i = 0; i < 40; i++) rec({ type: 'user', message: { role: 'user', content: mark() } });
  const caveat = recs.length;
  rec({ type: 'user', message: { role: 'user', content: `<local-command-caveat>Caveat: ${'c'.repeat(300 * 1024)}</local-command-caveat>` } });
  for (let i = 0; i < 400; i++) {
    rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: `${mark()} ${'x'.repeat(1024)}` }] } });
  }
  const starts = [];
  let at = 0;
  for (const r of recs) { starts.push(at); at += Buffer.byteLength(JSON.stringify(r)) + 1; }
  fs.writeFileSync(file, recs.map((r) => `${JSON.stringify(r)}\n`).join(''));

  // The attack is real: the reader draws nothing for the caveat, and the pages
  // before the backstop had one of zero events above the top.
  const alone = u.NEW.readTranscript(file, { offset: starts[caveat], until: starts[caveat + 1] });
  assert.strictEqual(alone.events.length, 0, `the caveat draws ${JSON.stringify(alone.events).slice(0, 200)}`);
  const was = u.walkUp(BUILDER, file, 400);
  assert.ok(!was.error, was.error);
  assert.notDeepStrictEqual(empty(was.pages), [], 'precondition: the builder\'s walk had a page of zero events');

  const now = u.walkUp(u.NEW, file, 400);
  assert.ok(!now.error, now.error);
  const marks = now.pages.flatMap((p) => p.events).map((e) => (e.text || '').match(/CK\d{5}/)).filter(Boolean).map((m) => m[0]);
  assert.deepStrictEqual(marks, want, 'every event once, in order');
  assert.deepStrictEqual(empty(now.pages), [], 'pages of zero events above the top');
});
