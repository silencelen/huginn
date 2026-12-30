'use strict';
// What the clean-up says of a chat whose record it cannot read: short, and by what the app calls it, for that is where it is deleted.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const cleanup = require('../lib/cleanup');
const { world, mkfile, ageTree } = require('./cleanup-world');

const setup = (t, tag) => { const w = world(tag); t.after(() => w.cleanup()); return w; };
const talk = (w) => { const id = crypto.randomUUID(); const f = path.join(w.home, '.claude', 'projects', '-srv-work', `${id}.jsonl`); mkfile(f, '{"n":1}\n'); ageTree(f, 40); return f; };
const record = (w, text) => { const f = path.join(w.dataDir, 'chats', crypto.randomUUID(), 'meta.json'); mkfile(f, text); return f; };
const DEL = (w) => cleanup.transcripts(30, 'delete', w.ctx());
const FILL = 'a1b2 '.repeat(7 * 1024 * 1024);   // 35 MB

test('one that is too large is named as the app names it, wherever its title stands, and not by a title that a message quotes', async (t) => {
  const quoted = JSON.stringify('see {"title": "Not this one"}');
  const cases = [
    [`{"title":"The garden: beds. And \\"more\\"","pending":[{"text":"${FILL}"}]}`, /In the app's list of chats it is called "The garden: beds\. And 'more'" or "Damaged chat": delete it there, then try again/],
    [`{"pending":[{"text":${quoted}},{"text":"${FILL}"}],"title":"At the end"}`, /it is called "At the end" or "Damaged chat"/],
    [`{"pending":[{"text":${quoted}},{"text":"${FILL}"}],"title":null}`, /In the app's list of chats it is called "Damaged chat": delete it there/],
    [`{"roundId":"${crypto.randomUUID()}","title":"Night watch · 3 May","x":"${FILL}"}`, /It is the run "Night watch · 3 May" of a round\. Move the file away on the server, then try again: mv '/],
  ];
  for (const [text, says] of cases) {
    const w = setup(t, 'cdlarge');
    const talked = talk(w); const f = record(w, text);
    const r = await DEL(w);
    assert.deepEqual([r.ok, r.count, fs.existsSync(talked)], [false, 0, true]);
    assert.match(r.refused, says);
    assert.ok(r.refused.includes(`${f}: it is too large`) && r.refused.length < 1000, r.refused);
  }
});

test('one that is damaged and names many conversations: all are kept, three are said and how many there are', async (t) => {
  const w = setup(t, 'cdmany');
  const ids = Array.from({ length: 5 }, () => talk(w)).map((f) => path.basename(f, '.jsonl'));
  record(w, `{"claudeSessionId":"${ids[0]}","x":"${ids.slice(1).join(' ')}`);
  const r = await DEL(w);
  assert.deepEqual([r.count, r.kept.chats, r.errors.length], [0, 5, 1]);
  assert.ok(r.errors[0].endsWith(`The 5 conversations it names were kept: ${ids.slice(0, 3).join(', ')} and 2 more`), r.errors[0]);
});
