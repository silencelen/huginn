'use strict';
// The last review of archiving: sessions on their way into the archive, with real copies of long conversations, and the daemon ended
// at any moment of it, as a kill and as a stop. Afterwards each of them lives and has no card, or it has ended and has a finished one,
// with a copy that holds every byte that was said; whoever's goes on is told so once, and nothing is left lying about.
// LATE_REVIEW_ROUNDS: how often (8). LATE_REVIEW_SEED: the same moments again.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { wait } = require('./final-review-rig');
const { world } = require('./archiving-rig');

let seed = Number(process.env.LATE_REVIEW_SEED) || Date.now() % 1e9;
const seeded = seed;
const rand = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };

test(`ended at any moment of it (seed ${seeded})`, async (t) => {
  const w = world('lrs');
  const { r } = w;
  w.put('go');   // the copies are real ones
  const rounds = Number(process.env.LATE_REVIEW_ROUNDS) || 8;
  const tally = { archived: 0, on: 0, told: 0 };
  const wrong = [];
  try {
    await w.start();
    for (let n = 0; n < rounds; n++) {
      const all = [];
      for (let k = 0; k < 3; k++) {
        const s = await w.session();
        fs.appendFileSync(s.file, `${JSON.stringify({ type: 'assistant', uuid: crypto.randomUUID(), sessionId: s.sid, message: { role: 'assistant', content: [{ type: 'text', text: 'x'.repeat(200) }] } })}\n`.repeat(60_000));
        all.push(s);
      }
      const from = r.log.length;
      const asked = all.map((s) => r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' }).catch(() => null));
      await wait(rand() * 900);
      const kill = rand() < 0.6;
      if (kill) await r.kill(); else await r.stop();
      await Promise.all(asked);
      await w.start();
      for (const s of all) {
        const ok = async () => {
          const c = await w.card(s); const lives = w.lives(s); const left = w.folder(s);
          if (lives) return !c && !left;
          return !!(c && c.endedAt) && !left.some((f) => /tmp|unpacked/.test(f));
        };
        const by = Date.now() + 40_000;
        while (!await ok() && Date.now() < by) await wait(200);
        const c = await w.card(s); const lives = w.lives(s);
        const told = w.told(s).length;
        if (!await ok()) wrong.push([n, kill ? 'kill' : 'stop', s.name, { lives, card: c && { endedAt: c.endedAt, bytes: c.transcriptBytes }, folder: w.folder(s), told }]);
        else if (lives) { tally.on++; if (told) tally.told++; if (told > 1) wrong.push([n, s.name, 'told', told]); }
        else {
          tally.archived++;
          const copy = path.join(r.tmp, 'data', 'archive', s.sid, 'transcript.jsonl');
          if (!fs.existsSync(copy) || !fs.readFileSync(copy).equals(fs.readFileSync(s.file))) wrong.push([n, s.name, 'its copy is not whole', c.transcriptBytes, fs.statSync(s.file).size]);
          if (told) wrong.push([n, s.name, 'archived, and told that it is not']);
        }
        // Nobody's session is brought back, and those that live are listed.
        const rows = (await r.api('/v1/sessions')).body.sessions.filter((x) => x.name.startsWith(s.name));
        if (rows.length !== (lives ? 1 : 0)) wrong.push([n, s.name, 'rows', rows.length, { lives }]);
      }
      if (wrong.length) { t.diagnostic(r.log.slice(from).split('\n').filter((l) => /archive|soft-end|SIGTERM|listening/.test(l)).slice(-30).join('\n')); break; }
      for (const s of all) { if (w.lives(s)) await r.api(`/v1/sessions/${s.name}`, { method: 'DELETE' }); fs.rmSync(s.file, { force: true }); }
    }
  } finally { await r.end(); }
  t.diagnostic(JSON.stringify(tally));
  assert.deepEqual(wrong, [], JSON.stringify({ seeded, tally }));
});
