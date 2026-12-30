'use strict';
// The last review of archiving: a card without an end, read by the release before this one (after going back) and by this one again;
// and what a start says of a finished one whose copy was being topped up when the daemon ended.
// The first part needs FINAL_REVIEW_OLD (final-review-rig.js) and is left out without it.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { wait, OLD } = require('./final-review-rig');
const { world, real } = require('./archiving-rig');

const scene = (name, tag, fn) => test(name, async (t) => { const w = world(tag); w.put('go'); try { await fn(w, w.r, t); } finally { w.take('keep'); w.take('refuse'); await w.r.end(); } });
const NEW = path.join(__dirname, '..', 'huginn-appd.js');
const record = (w, s) => { try { return JSON.parse(fs.readFileSync(path.join(w.r.tmp, 'data', 'archive', s.sid, 'record.json'), 'utf8')); } catch { return null; } };
/** Its card is written, and the daemon is killed before the session is; [lives]: that kill never comes. */
const cut = async (w, r, s, lives) => {
  w.take('killing'); w.put('keep');
  const a = r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' }).catch(() => null);
  await r.until('the kill', () => w.has('killing') && record(w, s));
  await r.kill(); await a;
  if (lives) w.put('refuse');
  w.take('keep'); await wait(600); w.take('refuse');
  assert.equal(w.lives(s), lives);
};

if (OLD) {
  for (const had of [false, true]) {
    scene(`its card is written and it lives${had ? ', and the archive had one of it before' : ''}: 3.32.0 in between ends nothing, and this one takes the card back and says so once`, had ? 'lbb' : 'lba', async (w, r, t) => {
      await w.start();
      const s = await w.session();
      if (had) {
        const d = path.join(r.tmp, 'data', 'archive', s.sid); fs.mkdirSync(d, { recursive: true });
        fs.copyFileSync(s.file, path.join(d, 'transcript.jsonl'));
        fs.writeFileSync(path.join(d, 'record.json'), JSON.stringify({ id: s.sid, tmuxName: 'earlier', title: 'the one before', archivedAt: 1700000000, endedAt: 1700000001, revivedAt: 1700000100, revivedAs: s.name, transcriptBytes: 10 }));
      }
      await cut(w, r, s, true);
      r.use(OLD); await w.start(); await wait(3000);
      const there = record(w, s); const row = (await r.api('/v1/sessions')).body.sessions.find((x) => x.name === s.name);
      t.diagnostic(JSON.stringify({ lives: w.lives(s), inList: !!row, old: there && { endedAt: there.endedAt, revivedAt: there.revivedAt, before: !!there.before } }));
      assert.equal(w.lives(s), true);
      await r.stop(); r.use(NEW); await w.start(); await wait(4000);
      const now = record(w, s);
      assert.deepEqual([w.lives(s), now ? now.title : null, w.told(s).length], [true, had ? 'the one before' : null, 1], JSON.stringify({ now, told: w.told(s) }));
    });
  }
  scene('its card is written and it ended: 3.32.0 and this one again leave one finished card, and nobody is told that it goes on', 'lbc', async (w, r, t) => {
    await w.start();
    const s = await w.session(); await w.session();   // with none left it is a reboot, and 3.32.0 brings it back
    await cut(w, r, s, false);
    r.use(OLD); await w.start(); await wait(3000);
    t.diagnostic(JSON.stringify(record(w, s)).slice(0, 300));
    await r.stop(); r.use(NEW); await w.start(); await wait(3000);
    const c = await w.card(s);
    assert.deepEqual([!!(c && c.endedAt), c && 'before' in c, w.told(s).length], [true, false, 0], JSON.stringify(c));
  });
}

scene('the daemon ended while the copy of an archived one was topped up, and that conversation is open again: nobody is told that it was not archived', 'lbd', async (w, r) => {
  await w.start();
  const s = await w.session();
  assert.equal((await r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' })).status, 202);
  await w.archived(s);
  await r.stop();
  fs.writeFileSync(path.join(r.tmp, 'data', 'archive', s.sid, 'transcript.jsonl.tmp'), 'a part of it');
  const b = await w.session({ sid: s.sid });
  await w.start(); await wait(3000);
  assert.deepEqual([w.lives(b), !!record(w, s), w.folder(s).sort(), w.told(b)], [true, true, ['record.json', 'transcript.jsonl'], []]);
});
