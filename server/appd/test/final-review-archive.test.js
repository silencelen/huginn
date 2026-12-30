'use strict';
// The final review: a session that was asked to wrap up and be archived. The copy of its conversation is made off the loop now and may
// take a while (a busy disk): what others do in that time. A copy that takes 4 s is stood in for by a delay before it.
const { test } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, BOX, OLD, NEW } = require('./final-review-rig');

const SLOW_MS = 4000;
const both = [['this one', NEW], ...(OLD ? [['the released one', OLD]] : [])];
let n = 0;

async function world(bin, fn, { slowed = true, bytes = 0, before = () => { } } = {}) {
  const r = rig(`frar${n++}`, {}, { bin });
  try {
    const slow = path.join(r.tmp, 'slow.js');
    fs.writeFileSync(slow, `const M = require('node:module'); const load = M._load; let done = null;
M._load = function (what, ...more) { const it = load.call(this, what, ...more);
  if (typeof what === 'string' && what.endsWith('archive-copy') && !done) { done = { ...it, keepCopy: async (...a) => { await new Promise((ok) => setTimeout(ok, ${SLOW_MS})); return it.keepCopy(...a); } }; }
  return typeof what === 'string' && what.endsWith('archive-copy') ? done : it; };`);
    r.env = slowed ? { NODE_OPTIONS: `--require ${slow}` } : {};
    await r.start(r.env);
    const file = path.join(r.tmp, 'claude', 'projects', '-srv-x', 'x.jsonl');
    const sid = crypto.randomUUID();
    const mine = path.join(path.dirname(file), `${sid}.jsonl`);
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(mine, ['one', 'two'].map((t) => JSON.stringify({ type: 'user', uuid: crypto.randomUUID(), sessionId: sid, timestamp: new Date().toISOString(), message: { role: 'user', content: t } })).join('\n') + '\n');
    for (let left = bytes; left > 0; left -= 1e6) fs.appendFileSync(mine, JSON.stringify({ type: 'user', uuid: crypto.randomUUID(), sessionId: sid, timestamp: new Date().toISOString(), message: { role: 'user', content: crypto.randomBytes(37e4).toString('hex').padEnd(1e6 - 300, 'x') } }) + '\n');
    const s = await r.session(BOX, { state: 'idle', title: 'claude', sid, transcript: mine });
    before(r, sid);
    const other = await r.session(BOX, { state: 'idle', title: 'claude' });
    const a = await r.post(`/v1/sessions/${s.name}/archive`, {});
    assert.equal(a.status, 202, a.text);
    s.word('running'); await wait(700);
    s.word('idle'); await wait(700);
    const there = () => { try { r.tmux('has-session', '-t', `=${s.name}`); return true; } catch { return false; } };
    const row = async () => ((await r.api('/v1/archive')).body.archives || []).find((x) => x.id === sid) || null;
    await fn({ r, s, other, sid, there, row });
  } finally { await r.end(); }
}

for (const [label, bin] of both) {
  test(`its card is written before it is ended, whatever the other sessions do meanwhile: ${label}`, async (t) => {
    await world(bin, async ({ r, s, other, there, row }) => {
      // The other session works on: its state file is written at each of its tool calls.
      let k = 0;
      const works = setInterval(() => other.word(k++ % 2 ? 'running' : 'idle'), 300);
      try {
        await r.until('its end', () => !there(), 40_000);
        const card = await row();
        t.diagnostic(JSON.stringify({ cardAtTheEnd: !!card, log: r.log.split('\n').filter((l) => /soft-end|archive:/.test(l)).map((l) => l.slice(25)) }));
        await wait(SLOW_MS + 1500);
        const later = await row();
        t.diagnostic(JSON.stringify({ later: later && { endedAt: later.endedAt, live: later.live, bytes: later.transcriptBytes }, log: r.log.split('\n').filter((l) => /soft-end|archive:/.test(l)).map((l) => l.slice(25)) }));
        assert.ok(card, `${s.name} was ended and there is no card of it`);
      } finally { clearInterval(works); }
    });
  });

  test(`what the person writes while it is copied is heard, and not cut off: ${label}`, async (t) => {
    await world(bin, async ({ r, s, there }) => {
      await r.until('that it settled', () => /settled, archiving/.test(r.log), 40_000);
      const alive = there();
      if (!alive) { t.diagnostic('ended at once: nobody can write any more'); return; }
      const sent = await r.post(`/v1/sessions/${s.name}/keys`, { text: 'wait, one more thing', keys: ['Enter'] });
      s.word('running');
      await wait(SLOW_MS + 3000);
      t.diagnostic(JSON.stringify({ sent: [sent.status, sent.body && sent.body.delivered, sent.body && sent.body.error], typed: s.typed().slice(-1), there: there() }));
      if (sent.status === 200 && sent.body.delivered) assert.ok(there(), 'the message was taken, and the session was ended while it worked on it');
    });
  });
}

test('nothing stood in for: a conversation of 30 MB on this disk, while another session works', async (t) => {
  await world(NEW, async ({ r, s, other, there, row }) => {
    let k = 0;
    const works = setInterval(() => other.word(k++ % 2 ? 'running' : 'idle'), 100);
    try {
      let at = 0; let gone = 0; let card = 0;
      for (const end = Date.now() + 40_000; Date.now() < end && !card; await wait(15)) {
        if (!at && /settled, archiving/.test(r.log)) at = Date.now();
        if (at && !gone && !there()) gone = Date.now() - at;
        if (at && await row()) card = Date.now() - at;
      }
      t.diagnostic(JSON.stringify({ endedAfterMs: gone || null, cardAfterMs: card, endedTwice: /settled, ending/.test(r.log) }));
      assert.ok(!/settled, ending/.test(r.log), `${s.name} was ended by a second look while its copy was made`);
    } finally { clearInterval(works); }
  }, { slowed: false, bytes: 30e6 });
});

for (const [label, bin] of both) {
  test(`where its card cannot be written the session is left as it is: ${label}`, async (t) => {
    await world(bin, async ({ r, other, there, row }) => {
      let k = 0;
      const works = setInterval(() => other.word(k++ % 2 ? 'running' : 'idle'), 100);
      try { await r.until('that it was tried', () => /could not be archived on settle/.test(r.log), 40_000); await wait(1000); } finally { clearInterval(works); }
      const at = { there: there(), card: !!(await row()) };
      t.diagnostic(JSON.stringify({ ...at, log: r.log.split('\n').filter((l) => /soft-end|archive:/.test(l)).map((l) => l.slice(25)) }));
      assert.ok(at.there || at.card, 'the session was ended, and there is no card of it');
    }, { slowed: false, bytes: 30e6,
      // Something stands where the card has to go: as good as a full disk.
      before: (r, sid) => fs.mkdirSync(path.join(r.tmp, 'data', 'archive', sid, 'record.json', 'x'), { recursive: true }) });
  });
}

test('the server is stopped in the middle of the copy: the session is there, or its card is', async (t) => {
  await world(NEW, async ({ r, other, there, row }) => {
    let k = 0;
    const works = setInterval(() => other.word(k++ % 2 ? 'running' : 'idle'), 300);
    try { await r.until('that it settled', () => /settled, archiving/.test(r.log), 40_000); await wait(1500); } finally { clearInterval(works); }
    await r.kill();
    await r.start(r.env);
    const at = { there: there(), card: !!(await row()) };
    t.diagnostic(JSON.stringify(at));
    assert.ok(at.there || at.card, 'neither the session nor a card of it');
  });
});
