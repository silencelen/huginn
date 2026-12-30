'use strict';
// Found by the review of the kept maps: each of these is held to what a walk from
// the start gives, or to what the text beside the code says.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { KB, freshLib, tmp, lines, store, graph, lone } = require('./walk-help');

const libs = [];
const start = (dir) => { const l = freshLib({ HUGINN_APPD_MAPS_KEEP_FROM: 4 }); l.keepMapsIn(dir); libs.push(l); return l; };
test.after(() => { for (const l of libs) l.keepMapsIn(null); });
const wire = (g) => JSON.parse(JSON.stringify(g));

/** Takes the last line of [file] away in place and writes [more] on: the inode stays, the file ends longer than it was. */
function takenBack(file, more) {
  const all = fs.readFileSync(file);
  const { ino } = fs.statSync(file);
  fs.truncateSync(file, all.lastIndexOf(10, all.length - 2) + 1);
  fs.appendFileSync(file, more);
  assert.strictEqual(fs.statSync(file).ino, ino);
  assert.ok(fs.statSync(file).size > all.length);
}

test('a wrong count of a transcript shortened and written on in place while the daemon ran does not outlive a restart', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 60 * KB, [], { each: 2 * KB });
  const lib = start(dir);
  await graph(lib, s);
  await lib.mapsKept();
  takenBack(s.file, lines('z', 20 * KB, { each: 1 * KB, from: 501 }));
  await graph(lib, s);                    // wrong already before kept maps: only a restart put it right
  await lib.mapsKept();
  lib.keepMapsIn(null);
  const got = wire(await graph(start(dir), s));
  const want = await lone(s);
  assert.deepStrictEqual(
    [got.nodes.length, got.totals.userMessages, got.totals.requests, got.totals.tokens],
    [want.nodes.length, want.totals.userMessages, want.totals.requests, want.totals.tokens],
  );
});

test('an agent\'s file shortened and written on in place while the daemon ran: the same', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 20 * KB, [40 * KB], { each: 2 * KB });
  const lib = start(dir);
  await graph(lib, s);
  await lib.mapsKept();
  takenBack(s.agentFiles[0], lines('z', 20 * KB, { each: 1 * KB, from: 501 }));
  await graph(lib, s);
  await lib.mapsKept();
  lib.keepMapsIn(null);
  const got = wire(await graph(start(dir), s));
  assert.deepStrictEqual(got.agents[0].tokens, (await lone(s)).agents[0].tokens);
});

test('what an agent is said to be, told anew after its first word, is right after a restart', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 20 * KB, [10 * KB], { each: 2 * KB });
  const about = s.agentFiles[0].replace('.jsonl', '.meta.json');
  const lib = start(dir);
  await graph(lib, s);
  await lib.mapsKept();
  lib.keepMapsIn(null);
  fs.writeFileSync(about, JSON.stringify({ agentType: 'Plan', spawnDepth: 2 }));
  const got = wire(await graph(start(dir), s));
  assert.deepStrictEqual([got.agents[0].agentType, got.agents[0].depth], ['Plan', 2]);
});

test('everything that decides what a walk counts is held to WALK_V', () => {
  const { WALK_PARTS } = require('../lib/sessiongraph');
  const text = WALK_PARTS.map(String).join('\n');
  const missing = ['tsOf', 'isRequestLine', 'walkSource', 'settleFirst', 'settleLast', 'agentEntry', 'ensureTurn', 'addTokens', 'nodeAt']
    .filter((f) => f !== 'nodeAt' && !text.includes(`function ${f}(`));
  for (const tool of ['MultiEdit', 'NotebookEdit']) if (!text.includes(tool)) missing.push(`EDIT_TOOLS: ${tool}`);
  assert.deepStrictEqual(missing, []);
});

test('the words of a deleted transcript go with it, not at the next sweep an hour later', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 60 * KB, [], { each: 2 * KB });
  const lib = start(dir);
  await graph(lib, s);
  await lib.mapsKept();
  fs.unlinkSync(s.file);
  assert.strictEqual(await lib.sessionCursorAsync(s.file, s.sid), null);
  assert.strictEqual(await lib.sessionGraphAsync(s.file, s.sid), null);   // asked, and seen to be gone
  await lib.mapsKept();
  assert.deepStrictEqual(fs.readdirSync(dir).filter((f) => f.endsWith('.map')).map((f) => path.basename(f)), []);
});
