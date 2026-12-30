'use strict';
// The final review: the same twelve scenes of a message on its way into a session, on the released daemon (3.32.0) and on this one.
// What a person or an app sees of each has to be the same within one life of the daemon.
const test = require('node:test');
const assert = require('node:assert');
const { rig, wait, bashDialog, BOX, RULE, OLD, NEW } = require('./final-review-rig');

const known = (b) => { const o = {}; for (const k of ['ok', 'queued', 'position', 'delivered', 'blockedBy', 'submitted', 'duplicate', 'lastError', 'error', 'reason', 'typed', 'result']) if (b && k in b) o[k] = b[k]; return o; };
const ans = (r) => ({ status: r.status, ...known(r.body) });
const snap = async (r, s) => { const t = (await r.api(`/v1/sessions/${s.name}/typing`)).body; return { pending: t.pending, blockedBy: t.blockedBy, lastError: t.lastError, head: t.head && t.head.text }; };
const send = (r, s, text, more = {}) => r.post(`/v1/sessions/${s.name}/keys`, { text, keys: ['Enter'], ...more });
const quiet = async (r, s, n, ms = 20_000) => { const by = Date.now() + ms; while (s.typed().length < n && Date.now() < by) await wait(80); await wait(900); return s.typed(); };

const SCENES = {
  'an empty box': async (r) => {
    const s = await r.session(BOX, { state: 'idle', title: 'claude' });
    return [ans(await send(r, s, 'one message')), await quiet(r, s, 1), await snap(r, s)];
  },
  'behind a dialog, answered at the keyboard': async (r) => {
    const s = await r.session(bashDialog('ls /srv'), { state: 'attention', title: 'claude' });
    const a = ans(await send(r, s, 'first behind it'));
    const b = ans(await send(r, s, 'second behind it'));
    const t = await snap(r, s);
    s.draw(BOX); s.word('running');
    return [a, b, t, await quiet(r, s, 2), await snap(r, s)];
  },
  'behind a dialog, taken back': async (r) => {
    const s = await r.session(bashDialog('ls /srv'), { state: 'attention', title: 'claude' });
    const one = await send(r, s, 'take this back');
    const two = await send(r, s, 'this one stays');
    const del = await r.post(`/v1/sessions/${s.name}/queued/${one.body.sendId}/delete`);
    const again = await r.post(`/v1/sessions/${s.name}/queued/${one.body.sendId}/delete`);
    const edit = await r.post(`/v1/sessions/${s.name}/queued/${two.body.sendId}/edit`, { text: 'this one was changed' });
    s.draw(BOX); s.word('running');
    return [ans(del), ans(edit), await quiet(r, s, 1), known(again.body).result];
  },
  'a draft in the box': async (r) => {
    const s = await r.session(BOX, { state: 'idle', title: 'claude' });
    r.tmux('send-keys', '-t', `=${s.name}:`, '-l', 'half a thought');
    await wait(300);
    const a = ans(await send(r, s, 'behind the draft'));
    const t = await snap(r, s);
    r.tmux('send-keys', '-t', `=${s.name}:`, 'C-u');
    return [a, t, await quiet(r, s, 1)];
  },
  'a question over at the keyboard, the word still says attention': async (r) => {
    const s = await r.session(BOX, { state: 'attention', title: 'claude' });
    return [ans(await send(r, s, 'nothing asks here')), await quiet(r, s, 1), await snap(r, s)];
  },
  'the box keeps the first, a second comes': async (r) => {
    const s = await r.session(BOX, { state: 'idle', title: 'claude' });
    s.stuck('second');
    const a = ans(await send(r, s, 'the first stays in the box'));
    const t = await snap(r, s);
    const b = ans(await send(r, s, 'and a second goes on'));
    return [a, t, b, await quiet(r, s, 1), (await snap(r, s)).pending];
  },
  'renamed while it waits': async (r) => {
    const s = await r.session(bashDialog('ls /srv'), { state: 'attention', title: 'claude' });
    const a = ans(await send(r, s, 'goes to the new name'));
    const to = `${s.name}-b`;
    const n = await r.post(`/v1/sessions/${s.name}/rename`, { name: to });
    const s2 = { ...s, name: to };
    const t = await snap(r, s2);
    s.draw(BOX);
    require('node:fs').writeFileSync(require('node:path').join(r.state, to), JSON.stringify({ state: 'running', sessionId: s.sid, cwd: r.tmp, ts: Date.now() }));
    return [a, n.status, t.pending, (await quiet(r, s, 1)).filter((x) => !x.startsWith('/rename'))];
  },
  'the session ends and another gets its name': async (r) => {
    const s = await r.session(bashDialog('ls /srv'), { state: 'attention', title: 'claude' });
    const a = ans(await send(r, s, 'for the one that ends'));
    r.tmux('kill-session', '-t', `=${s.name}`);
    await wait(2100);
    const s2 = await r.session(BOX, { state: 'idle', title: 'claude', name: s.name });
    await wait(2500);
    const b = ans(await send(r, s2, 'for the new one'));
    return [a, b, await quiet(r, s2, 1)];
  },
  'the same words twice': async (r) => {
    const s = await r.session(bashDialog('ls /srv'), { state: 'attention', title: 'claude' });
    const a = ans(await send(r, s, 'pressed twice by a hurried hand'));
    const b = ans(await send(r, s, 'pressed twice by a hurried hand'));
    s.draw(BOX); s.word('running');
    const typed = await quiet(r, s, 1);
    const c = ans(await send(r, s, 'pressed twice by a hurried hand'));
    return [a, b, typed, c, s.typed().length];
  },
  'keys of the Screen tab while a message waits': async (r) => {
    const s = await r.session(bashDialog('ls /srv'), { state: 'attention', title: 'claude' });
    const a = ans(await send(r, s, 'waits'));
    const k = ans(await r.post(`/v1/sessions/${s.name}/keys`, { keys: ['Down'] }));
    await wait(500);
    const other = s.other();
    s.draw(BOX); s.word('running');
    return [a, k, other, await quiet(r, s, 1)];
  },
  'an answer by its fingerprint with a message behind it': async (r) => {
    const s = await r.session(bashDialog('ls /srv/answer'), { state: 'attention', title: 'claude' });
    const a = ans(await send(r, s, 'after the answer'));
    const scr = await r.api(`/v1/sessions/${s.name}/screen`);
    const fp = scr.body.prompt && scr.body.prompt.fingerprint;
    const p = r.post(`/v1/sessions/${s.name}/answer`, { option: 1, fingerprint: fp });
    await r.until('the digit', () => s.other().length > 0);
    s.draw(BOX); s.word('running');
    return [a, (await p).status, s.other(), await quiet(r, s, 1)];
  },
  'a long text of many lines': async (r) => {
    const s = await r.session(BOX, { state: 'idle', title: 'claude' });
    const text = Array.from({ length: 20 }, (_, i) => `line ${i} of a long text`).join('\n');
    return [ans(await send(r, s, text)), (await quiet(r, s, 1)).map((x) => x.length)];
  },
};

test('twelve scenes, the released daemon and this one', { skip: !OLD && 'no released daemon beside', timeout: 600_000 }, async (t) => {
  const run = async (label, bin) => {
    const r = rig(label, {}, { bin });
    const out = {};
    try {
      await r.start();
      for (const [name, fn] of Object.entries(SCENES)) {
        try { out[name] = JSON.parse(JSON.stringify(await fn(r))); } catch (e) { out[name] = [`THREW ${e.message.slice(0, 300)}`]; }
      }
    } finally { await r.end(); }
    return out;
  };
  const [old, now] = await Promise.all([run('frso', OLD), run('frsn', NEW)]);
  for (const name of Object.keys(SCENES)) {
    await t.test(name, () => { if (process.env.SHOW) console.log(name, JSON.stringify(now[name])); assert.deepStrictEqual(now[name], old[name]); });
  }
});
