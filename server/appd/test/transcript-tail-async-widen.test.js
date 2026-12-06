'use strict';
// readTranscriptTailAsync over a tail whose last bytes hold too few events (base64 image lines):
// the read-ahead widens off the loop until the window probe finds what it needs (up to the whole
// file here), no sync open of the transcript happens meanwhile, and the answer is the one
// readTranscript gives over the file.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { readTranscript, readTranscriptTailAsync } = require('../lib/transcript');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'tail-widen-'));
after(() => fs.rmSync(dir, { recursive: true, force: true }));
const L = (o) => `${JSON.stringify(o)}\n`;
let n = 0;
const ts = () => new Date(Date.parse('2026-10-01T09:00:00.000Z') + (n++) * 1000).toISOString();
const user = (text) => L({ type: 'user', timestamp: ts(), message: { role: 'user', content: text } });
const answer = (text) => L({ type: 'assistant', timestamp: ts(), message: { role: 'assistant', model: 'm', content: [{ type: 'text', text }] } });
const image = (bytes) => L({ type: 'user', timestamp: ts(), message: { role: 'user', content: [
  { type: 'image', source: { type: 'base64', media_type: 'image/png', data: 'A'.repeat(bytes) } }] } });

const cases = {
  // The last MiB is part of one line: one widening (to 2 MiB) for a head, the whole file for a page.
  oneImage: () => [L({ type: 'permission-mode', permissionMode: 'default' }), user('q'), answer('a'),
    L({ type: 'ai-title', aiTitle: 'T' }), image(1_300_000)],
  // Six images and fewer than a tail's worth of events: widened 1, 2, 4, 8 MiB, the last the whole file.
  sixImages: () => [user('q'), answer('a'), ...Array.from({ length: 6 }, () => image(1_100_000)), answer('after'), image(1_200_000)],
  // Guard: a small file is answered from the first read-ahead.
  small: () => [user('q'), answer('a'), L({ type: 'ai-title', aiTitle: 'S' })],
};

test('a tail of image lines is widened off the loop and answered as readTranscript answers it', async () => {
  const real = fs.openSync;
  const opened = [];
  const problems = [];
  try {
    fs.openSync = function spy(p, ...a) { opened.push(String(p)); return real.call(fs, p, ...a); };
    for (const [name, make] of Object.entries(cases)) {
      const file = path.join(dir, `${name}.jsonl`);
      fs.writeFileSync(file, make().join(''));
      for (const limit of [1, 600]) {
        opened.length = 0;
        const got = await readTranscriptTailAsync(file, fs.statSync(file), { limit });
        const sync = opened.filter((p) => p === file).length;
        if (sync) problems.push(`${name} limit ${limit}: ${sync} sync opens of the transcript`);
        const want = readTranscript(file, { limit });
        if (JSON.stringify(got) !== JSON.stringify(want)) problems.push(`${name} limit ${limit}: answered differently (${got.events.length} events, ${want.events.length} over the file)`);
      }
    }
  } finally { fs.openSync = real; }
  assert.deepStrictEqual(problems, []);
});
