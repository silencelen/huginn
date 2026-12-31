'use strict';
// The last review of archiving: a message at any moment of a session's way out, by a wrap-up and by a plain wind-down, with real copies.
// One that was taken is answered before the session ends, and one that was refused was not typed. And what a hundred
// archivings leave in the daemon.
// LATE_REVIEW_ROUNDS: how often (12). LATE_REVIEW_SEED: the same moments again.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { wait } = require('./final-review-rig');
const { world, real } = require('./archiving-rig');

let seed = Number(process.env.LATE_REVIEW_SEED) || Date.now() % 1e9;
const seeded = seed;
const rand = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
const long = (s, n) => fs.appendFileSync(s.file, `${JSON.stringify({ type: 'assistant', uuid: crypto.randomUUID(), sessionId: s.sid, message: { role: 'assistant', content: [{ type: 'text', text: 'x'.repeat(200) }] } })}\n`.repeat(n));

test(`a message at any moment of the way out (seed ${seeded})`, async (t) => {
  const w = world('lrm'); const { r } = w; w.put('go');
  const wrong = []; const tally = {};
  try {
    await w.start();
    for (let n = 0; n < (Number(process.env.LATE_REVIEW_ROUNDS) || 12); n++) {
      const all = await Promise.all([0, 1, 2].map(async (k) => {
        const s = await w.session(); long(s, 60_000);
        s.how = k === 2 ? 'soft-end' : 'archive';
        const a = await r.post(`/v1/sessions/${s.name}/${s.how}`, {}); assert.ok(a.status < 300, a.text);
        return s;
      }));
      await Promise.all(all.map(async (s) => {
        const phrase = s.typed().length;
        s.word('running'); await wait(700); s.word('idle');
        // It would be ended 3 s after this, or at the first look after that.
        await wait(2700 + rand() * 1500);
        const a = await r.post(`/v1/sessions/${s.name}/keys`, { text: `one more ${n}`, keys: ['Enter'] }).catch((e) => ({ status: 0, body: {}, text: String(e) }));
        let typed = false;
        try { typed = s.typed().length > phrase && s.typed().at(-1) === `one more ${n}`; } catch { /* none */ }
        // Claude Code says a moment later that it runs, and then that it is done.
        // What was asked for before is done after that: it is answered first, and may be archived or ended then.
        let answered = false;
        if (typed) { await wait(rand() * 900); if (w.lives(s)) { s.word('running'); await wait(1200); answered = w.lives(s); if (answered) s.word('idle'); } }
        await wait(6000);
        let lives = w.lives(s); let c = await w.card(s);
        if (lives && c) { await wait(4000); lives = w.lives(s); c = await w.card(s); }
        const key = `${s.how} ${a.status}${a.body && a.body.delivered ? ' delivered' : ''}${answered ? ' answered' : ''}${lives ? ' lives' : ' ended'}${c ? ' card' : ''}`;
        tally[key] = (tally[key] || 0) + 1;
        if ((typed || (a.status === 200 && a.body.delivered)) && !answered && !lives) wrong.push([n, s.name, s.how, 'taken, and ended before it was answered', a.text, !!c]);
        if (a.status >= 400 && typed) wrong.push([n, s.name, s.how, 'refused, and typed', a.text]);
        if (s.how === 'archive' && !lives && !(c && c.endedAt)) wrong.push([n, s.name, 'ended without a card']);
        if (lives && c) wrong.push([n, s.name, 'lives, with a card', c.endedAt]);
        if (s.how === 'archive' && lives && a.status === 200 && w.told(s).length > 1) wrong.push([n, s.name, 'told', w.told(s).length]);
        if (lives) await r.api(`/v1/sessions/${s.name}`, { method: 'DELETE' });
        fs.rmSync(s.file, { force: true });
      }));
      if (wrong.length) { t.diagnostic(r.log.split('\n').filter((l) => /archive|soft-end|POST|DELETE/.test(l)).slice(-40).join('\n')); break; }
    }
  } finally { await r.end(); }
  t.diagnostic(JSON.stringify(tally));
  assert.deepEqual(wrong, [], JSON.stringify({ seeded, tally }));
});

test('renamed at the terminal while it is copied: it is archived under that name, or its person reads why not', async () => {
  const w = world('lrn'); const { r } = w;
  try {
    await w.start();
    const s = await w.session();
    await w.copies(s);
    real(r, 'rename-session', '-t', `=${s.name}`, `${s.name}-hand`);
    w.go(s);
    await wait(4000);
    const c = await w.card(s);
    const told = w.told(s).join();
    assert.ok(c ? !w.lives(s) : /renamed|another name|other name/.test(told), JSON.stringify({ lives: w.lives(s), card: !!c, told }));
  } finally { w.put('go'); await r.end(); }
});

test('a hundred archivings and forty that were called off: no handle, no timer, no file stays', async (t) => {
  const w = world('lrh'); const { r } = w; w.put('go');
  fs.writeFileSync(w.at('dump.js'), `process.on('SIGUSR2', () => { if (global.gc) global.gc(); const n = {}; for (const x of process.getActiveResourcesInfo()) n[x] = (n[x] || 0) + 1; require('node:fs').writeFileSync(process.env.DUMP_TO, JSON.stringify({ n, fds: require('node:fs').readdirSync('/proc/self/fd').length, heap: Math.round(process.memoryUsage().heapUsed / 1e6) })); });`);
  w.env.DUMP_TO = w.at('dump');
  w.env.NODE_OPTIONS += ` --require ${w.at('dump.js')} --expose-gc`;
  const dump = async () => { w.take('dump'); r.daemon.kill('SIGUSR2'); return JSON.parse(await r.until('its numbers', () => w.has('dump') && fs.readFileSync(w.at('dump'), 'utf8'))); };
  try {
    await w.start();
    const one = async (off) => {
      const s = await w.session();
      if (off) w.put('nocard', 'ENOSPC');
      const a = await r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
      if (off) { w.take('nocard'); assert.equal(a.status, 507, a.text); await r.api(`/v1/sessions/${s.name}`, { method: 'DELETE' }); assert.equal(w.folder(s), null); } else assert.equal(a.status, 202, a.text);
      return s;
    };
    for (let i = 0; i < 5; i++) await one(false);
    await wait(33_000); const was = await dump();
    for (let i = 0; i < 100; i++) await one(false);
    for (let i = 0; i < 40; i++) await one(true);
    await wait(33_000); const now = await dump();
    t.diagnostic(JSON.stringify({ was, now }));
    const dirs = fs.readdirSync(path.join(r.tmp, 'data', 'archive'));
    const left = dirs.flatMap((d) => fs.readdirSync(path.join(r.tmp, 'data', 'archive', d)).filter((f) => !['record.json', 'transcript.jsonl'].includes(f)));
    assert.deepEqual([dirs.length <= 64, left, fs.readdirSync(r.state).filter((f) => !f.startsWith('.'))], [true, [], []]);
    assert.ok(now.fds <= was.fds + 5, JSON.stringify({ was, now }));
    assert.ok((now.n.Timeout || 0) <= (was.n.Timeout || 0) + 5, JSON.stringify({ was, now }));
  } finally { await r.end(); }
});
