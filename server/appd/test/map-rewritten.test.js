'use strict';
// A transcript, or an agent's, that is shortened in place and written on while the
// daemon runs: Claude Code takes a message back like that. By the next look it is
// longer than it was and has its inode, and yet it is another file. Every answer is
// held to a walk from the start, at once and not only after a restart.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { KB, MB, freshLib, tmp, lines, store, watchReads, graph, lone } = require('./walk-help');

const libs = [];
const start = (dir, env = {}) => { const l = freshLib({ HUGINN_APPD_MAPS_KEEP_FROM: 4, ...env }); l.keepMapsIn(dir); libs.push(l); return l; };
test.after(() => { for (const l of libs) l.keepMapsIn(null); });
const wire = (g) => JSON.parse(JSON.stringify(g));

/** Takes the last line of `file` but `skip` away in place; what stood after it moves up, and `more` follows. */
function takeBack(file, more = '', skip = 0) {
  const all = fs.readFileSync(file);
  const { ino } = fs.statSync(file);
  let end = all.length;
  for (let i = 0; i < skip; i++) end = all.lastIndexOf(10, end - 2) + 1;
  const at = all.lastIndexOf(10, end - 2) + 1;
  fs.truncateSync(file, at);
  fs.appendFileSync(file, Buffer.concat([all.subarray(end), Buffer.from(more)]));
  assert.strictEqual(fs.statSync(file).ino, ino);
}
const more = (tag, bytes = 20 * KB, from = 501) => lines(tag, bytes, { each: 1 * KB, from });

test('the next answer is right already, for the map and the overview, the transcript and an agent, on the loop and off it', async () => {
  for (const what of ['file', 'agent']) {
    for (const sync of [false, true]) {
      for (const skip of [0, 1, 3]) {
        const s = store(tmp('sess'), 1, 60 * KB, [40 * KB], { each: 2 * KB });
        const lib = freshLib();
        const ask = () => (sync ? lib.sessionGraph(s.file, s.sid, { now: Date.parse('2026-12-09T13:00:00Z') }) : lib.sessionGraphAsync(s.file, s.sid, { now: Date.parse('2026-12-09T13:00:00Z') }));
        await ask();
        takeBack(what === 'file' ? s.file : s.agentFiles[0], more('z'), skip);
        const got = wire(await ask());
        lib.resetCache();
        assert.deepStrictEqual(got, wire(await ask()), `${what}, ${sync ? 'on' : 'off'} the loop, ${skip} lines after it`);
        const o = wire(sync ? lib.sessionOverview(s.file, s.sid) : await lib.sessionOverviewAsync(s.file, s.sid));
        assert.deepStrictEqual(o.totals.tokens, got.totals.tokens);
      }
    }
  }
});

test('again and again, with short lines of one length, asked between or not', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 1, [1]);
  let lib = start(dir);
  let n = 0;
  const T = Date.parse('2026-12-09T10:00:00Z');
  const one = () => { n++; return `${JSON.stringify({ type: 'assistant', uuid: `u${n % 7}`, requestId: `r${String(n).padStart(5, '0')}`, timestamp: new Date(T + (n % 9) * 1000).toISOString(), message: { role: 'assistant', content: [{ type: 'text', text: 'ok' }], usage: { input_tokens: 1 + (n % 5), output_tokens: 3 } } })}\n`; };
  for (let i = 0; i < 160; i++) {
    const f = i % 3 ? s.file : s.agentFiles[0];
    if (i % 4 === 3) takeBack(f, one() + one(), i % 2); else fs.appendFileSync(f, one());
    if (i % 5 === 1) continue;
    if (i % 23 === 0) { await lib.mapsKept(); lib.keepMapsIn(null); lib = start(dir); }
    assert.deepStrictEqual(wire(await graph(lib, s)), await lone(s), `after change ${i}`);
  }
});

test('forty at once after it: one reading, the same right answer', async () => {
  const s = store(tmp('sess'), 1, 2 * MB, [300 * KB]);
  const lib = freshLib();
  await graph(lib, s);
  takeBack(s.file, more('z', 100 * KB));
  takeBack(s.agentFiles[0], more('y', 100 * KB));
  const w = watchReads(s.files);
  const got = await Promise.all(Array.from({ length: 40 }, () => graph(lib, s)));
  w.restore();
  const want = await lone(s);
  for (const g of got) assert.deepStrictEqual(wire(g), want);
  assert.ok(w.of() < 1.2 * s.size(), `${w.of()} read of ${s.size()}`);
});

test('taken back while a step of the walk is reading, before and after its bytes came', async () => {
  for (const when of ['before', 'after']) {
    const s = store(tmp('sess'), 1, 60 * KB, [40 * KB], { each: 2 * KB });
    const lib = freshLib();
    await graph(lib, s);
    for (const [k, f] of [s.file, s.agentFiles[0]].entries()) {
      fs.appendFileSync(f, more(`a${k}`));
      const real = fs.promises.open;
      let done = false;
      fs.promises.open = async (p, ...rest) => {
        const fh = await real.call(fs.promises, p, ...rest);
        if (String(p) !== f) return fh;
        const read = fh.read.bind(fh);
        fh.read = async (...a) => {
          const now = !done;
          done = true;
          if (now && when === 'before') takeBack(f, more(`b${k}`), 21);
          const r = await read(...a);
          if (now && when === 'after') takeBack(f, more(`b${k}`), 21);
          return r;
        };
        return fh;
      };
      try { await graph(lib, s); } finally { fs.promises.open = real; }
      assert.ok(done);
      fs.appendFileSync(f, more(`c${k}`, 3 * KB, 901));
      assert.deepStrictEqual(wire(await graph(lib, s)), await lone(s), `${when}, ${path.basename(f)}`);
    }
  }
});

test('in the middle of a cold walk, and while one waits for it to be counted', { timeout: 60_000 }, async () => {
  const env = { HUGINN_APPD_COLDWALK_MIN: MB, HUGINN_APPD_COLDWALK_BPS: 40 * MB };
  const s = store(tmp('sess'), 1, 12 * MB, [2 * MB]);
  const lib = freshLib(env);
  const far = await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 150 });
  assert.ok(far && far.readBytes > 0 && far.readBytes < 12 * MB, JSON.stringify(far));
  const map = graph(lib, s);
  fs.truncateSync(s.file, 70 * KB);
  fs.appendFileSync(s.file, lines('z', 14 * MB, { from: 5001 }));
  while (await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 500 }));
  assert.deepStrictEqual(wire(await map), await lone(s));
  assert.deepStrictEqual(wire(await graph(lib, s)), await lone(s));
});

test('a transcript deleted in the middle of a cold walk: whoever waits is told, and nothing more of its agents is read', { timeout: 60_000 }, async () => {
  const dir = tmp('kept');
  const lib = start(dir, { HUGINN_APPD_COLDWALK_MIN: MB, HUGINN_APPD_COLDWALK_BPS: 10 * MB });
  const s = store(tmp('sess'), 1, 3 * MB, [8 * MB, 8 * MB]);
  const map = graph(lib, s);
  await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 600 });
  const w = watchReads(s.agentFiles);
  fs.unlinkSync(s.file);
  assert.strictEqual(await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 5000 }), null);
  assert.strictEqual(await map, null);
  await new Promise((r) => { setTimeout(r, 500); });
  w.restore();
  assert.ok(w.of() <= 4 * MB, `${w.of()} of 16 MB read for nobody`);
  await lib.mapsKept();
  assert.deepStrictEqual(fs.readdirSync(dir), []);
});

test('only what was written anew is read again: the agents are not, and of the transcript no more than since it was last kept', async (t) => {
  const s = store(tmp('sess'), 1, 1 * MB, [2 * MB, 2 * MB]);
  for (const dir of [null, tmp('kept')]) {
    const lib = dir ? start(dir) : freshLib();
    await graph(lib, s);
    await lib.mapsKept();
    fs.appendFileSync(s.file, more('q', 300 * KB, 7001));
    await graph(lib, s);
    takeBack(s.file, more('z', 60 * KB, 9001));
    const w = watchReads(s.files);
    const got = wire(await graph(lib, s));
    w.restore();
    assert.deepStrictEqual(got, await lone(s));
    t.diagnostic(`${dir ? 'kept' : 'not kept'}: ${w.of([s.file])} of ${fs.statSync(s.file).size} read, of the agents ${w.of(s.agentFiles)}`);
    assert.strictEqual(w.of(s.agentFiles), 0);
    if (dir) assert.ok(w.of([s.file]) < 500 * KB);
  }
});

test('an agent whose file is written anew from its first line has its new task, and keeps it over a restart', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 20 * KB, [40 * KB], { each: 2 * KB });
  let lib = start(dir);
  await graph(lib, s);
  const { ino } = fs.statSync(s.agentFiles[0]);
  fs.writeFileSync(s.agentFiles[0], more('n', 90 * KB, 600));
  assert.strictEqual(fs.statSync(s.agentFiles[0]).ino, ino);
  for (let i = 0; i < 2; i++) {
    const got = wire(await graph(lib, s));
    assert.match(got.agents[0].description, /^Ask 600 /);
    await lib.mapsKept();
    lib.keepMapsIn(null);
    lib = start(dir);
  }
});

test('an agent\'s task read off a first line that had not ended is read again when it has', async () => {
  const s = store(tmp('sess'), 1, 20 * KB, [1], { each: 2 * KB });
  const lib = freshLib();
  const line = (text) => JSON.stringify({ type: 'user', timestamp: '2026-12-09T10:00:00.000Z', message: { role: 'user', content: text } });
  fs.writeFileSync(s.agentFiles[0], line('Look at one'));
  assert.strictEqual(wire(await graph(lib, s)).agents[0].description, 'Look at one');
  fs.appendFileSync(s.agentFiles[0], `${line('Look at two')}\n${line('Look at three')}\n`);
  assert.deepStrictEqual(wire(await graph(lib, s)), await lone(s));
  assert.strictEqual(wire(await graph(lib, s)).agents[0].description, null);
});

test('whoever holds the map from before gets the whole, not what is new to it', async () => {
  const s = store(tmp('sess'), 1, 60 * KB, [10 * KB], { each: 2 * KB });
  const lib = freshLib();
  const a = await lib.sessionMapAsync(s.file, s.sid);
  takeBack(s.file, more('z'));
  const b = await lib.sessionMapAsync(s.file, s.sid, { since: a.rev });
  assert.strictEqual(b.delta, undefined);
  assert.notStrictEqual(b.rev.split('-')[0], a.rev.split('-')[0]);
  takeBack(s.agentFiles[0], more('y'));
  const c = await lib.sessionMapAsync(s.file, s.sid, { since: b.rev });
  assert.deepStrictEqual([c.delta, c.nodes.length, c.agents.length], [true, 0, 1], 'an agent is sent anew like any that worked on');
});
