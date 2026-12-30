'use strict';
// The server is killed at each step of what it does with the messages that wait, with other devices sending, rewording and taking
// back at the same time, and then again while it starts. What the session got is held against what the person was told: nothing
// twice, nothing elsewhere than in the prompt box, nothing lost without a word.
//
// A few kills each time it runs; HG_KILLS=70 for many (half an hour), HG_FROM=12 to begin with that one.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, bashDialog, BOX, RULE } = require('./asks-rig');

const KILLS = Number(process.env.HG_KILLS) || 6;
let R;
before(async () => { R = rig('kills', { HUGINN_APPD_STARTUP_GRACE_MS: '0', NODE_OPTIONS: `--require ${path.join(__dirname, 'fixtures', 'die-at.js')}` }); await R.start(); });
after(() => R.end());

const ask = bashDialog('touch probe.txt');
const fixture = (f) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', f), 'utf8').replace(/\u001b\[[0-9;]*m/g, '').replace(/\n+$/, '').split('\n').filter((l, i, all) => l.trim() || all.slice(0, i).some((x) => x.trim()));
const ACCOUNT = fixture('account-dialog-80.txt');
const SIGN_IN = ['  Login', '', '  Paste code here if prompted', '  >', '', '  esc to go back'];
const REMOTE = [['❯ '], ['', 'Resume this session with:', '  claude --resume 0b6c', '', '❯ '], [RULE, '❯ ', RULE, '  ? for shortcuts', '➜  ~ '], [RULE, '❯ ', RULE, '  ? for shortcuts', 'alex@host:~$ ']];
const seeded = (i) => { let x = (i + 1) * 2_654_435_761 % 4_294_967_296; return (n) => { x = (x * 1_664_525 + 1_013_904_223) % 4_294_967_296; return Math.floor((x / 4_294_967_296) * n); }; };

/** What may stand in the pane: how it is before the kill, what comes while the server is away or about to go, and what a person does then. */
const KINDS = {
  'a prompt box': { title: 'claude', record: true, now: (s) => answered(s), ops: true },
  'a prompt box, no conversation known': { title: '', now: (s) => answered(s), ops: true },
  'a sign-in': { title: 'claude', record: true, first: ACCOUNT, now: (s) => { s.draw(SIGN_IN); s.word('idle'); }, later: (s) => answered(s), ops: true },
  'a shell': { title: 'claude', record: true, then: 'exec bash --norc --noprofile -i', now: (s) => { s.draw(['#exit']); s.word('idle'); }, stays: true },
  'a shell behind ssh': { title: 'ssh', first: ACCOUNT, now: (s, i) => { s.draw(REMOTE[i % REMOTE.length]); s.word('idle'); }, later: (s) => s.draw(['  Welcome', ...BOX]), ops: true },
  'a dialog': { title: 'claude', record: true, now: () => {}, later: (s) => answered(s), ops: true },
  'a half-typed draft': { title: 'claude', record: true, first: BOX, draft: 'delete everything except', now: () => {}, later: (s) => R.tmux('send-keys', '-t', `=${s.name}:`, 'C-u') },
};
const answered = (s) => { s.draw(BOX); s.word('idle'); };
const typing = async (s) => (await R.api(`/v1/sessions/${s.name}/typing`)).body;
const table = {};
const count = (kind, what, n = 1) => { table[kind] = table[kind] || {}; table[kind][what] = (table[kind][what] || 0) + n; };
const steps = new Set();
const bad = [];

async function round(i, dieAt) {
  const pick = seeded(i);
  const all = [];
  for (const [kind, k] of Object.entries(KINDS)) {
    const transcript = k.record ? path.join(R.tmp, `${i}-${all.length}.jsonl`) : undefined;
    if (transcript) fs.writeFileSync(transcript, '');
    const s = await R.session(k.first || ask, { title: k.title, writes: !!transcript, then: k.then || '', state: k.first === BOX ? 'idle' : 'attention', ...(transcript ? { transcript } : {}) });
    all.push({ kind, k, s, told: new Map(), ids: [] });
  }
  // This daemon dies at that step of its own; the steps are counted from its start.
  const log = path.join(R.tmp, `steps-${i}`);
  await R.kill();
  await R.start({ DIE_AT: dieAt, DIE_LOG: log });
  const gone = new Promise((ok) => R.daemon.once('exit', ok));
  const post = (p, b) => R.post(p, b).then((r) => r.body, () => null);
  const text = (c, n) => (c.kind === 'a shell' ? `touch ${R.tmp}/ran-${i}-${n}` : `kill ${i} ${c.kind} message ${n} end`);
  for (const c of all) {
    if (c.k.draft) await post(`/v1/sessions/${c.s.name}/keys`, { text: c.k.draft });
    for (const n of [0, 1, 2]) {
      const r = await post(`/v1/sessions/${c.s.name}/keys`, { text: text(c, n), keys: ['Enter'] });
      c.told.set(text(c, n), r && r.ok ? { waits: true } : {});
      c.ids.push(r && r.sendId);
    }
  }
  const ops = [];
  for (const c of all) {
    c.k.now(c.s, i);
    if (!c.k.ops) continue;
    const at = (ms, fn) => ops.push(wait(pick(ms)).then(fn));
    if (c.ids[1]) at(900, async () => { const r = await post(`/v1/sessions/${c.s.name}/queued/${c.ids[1]}/delete`, {}); Object.assign(c.told.get(text(c, 1)), r ? { back: r.ok, notSure: !!r.unsure } : { back: null }); });
    if (c.ids[2]) at(900, async () => { const r = await post(`/v1/sessions/${c.s.name}/queued/${c.ids[2]}/edit`, { text: text(c, 'reworded'), was: text(c, 2) }); c.told.get(text(c, 2)).edit = r ? r.ok : null; if (r && r.ok) c.told.set(text(c, 'reworded'), { waits: true }); });
    at(900, async () => { const r = await post(`/v1/sessions/${c.s.name}/keys`, { text: text(c, 'more'), keys: ['Enter'] }); c.told.set(text(c, 'more'), r && r.ok ? { waits: true } : {}); });
  }
  await Promise.race([gone, wait(6_000)]);
  await Promise.allSettled(ops);
  if (R.daemon.exitCode === null && R.daemon.signalCode === null) { if (i % 2) await R.kill(); else await R.stop(); }
  let first = true;
  // And every third time once more, while it starts.
  if (i % 3 === 2) { R.start({ DIE_AT: `${1 + pick(12)} ${i % 2 ? 'before' : 'after'}`, DIE_LOG: log }).catch(() => {}); const again = new Promise((ok) => R.daemon.once('exit', ok)); await Promise.race([again, wait(2_500)]); if (R.daemon.exitCode === null && R.daemon.signalCode === null) await R.kill(); first = false; }
  for (const l of fs.readFileSync(log, 'utf8').split('\n')) { const m = /^died (\w+) \d+ (\w+)/.exec(l); if (m) steps.add(`${m[1]} ${m[2]}`); }
  await R.start();
  await wait(3_500);
  for (const c of all) if (c.k.later) {
    const y = await typing(c.s);
    if (first && c.k.draft && c.s.typed().length) bad.push({ i, dieAt, kind: c.kind, sentWithTheDraft: c.s.typed() });
    if (!y.held.length && ![...c.told.values()].every((t) => !t.waits || t.back) && !c.s.typed().length) bad.push({ i, dieAt, kind: c.kind, gone: y });
    c.k.later(c.s);
  }
  for (const c of all) {
    let y;
    const since = Date.now();
    await R.until('the rest', async () => {
      y = await typing(c.s);
      // Behind one that stands in the box unsent nothing is typed: in the end somebody clears it.
      if (y.held.some((e) => e.inBox) && Date.now() - since > 15_000) { count(c.kind, '(cleared out of the box by hand)'); R.tmux('send-keys', '-t', `=${c.s.name}:`, 'C-u'); await wait(500); }
      return y.queued === 0 && !y.delivering;
    }, 40_000)
      .catch(() => bad.push({ i, dieAt, kind: c.kind, stuck: y, pane: R.tmux('capture-pane', '-p', '-t', `=${c.s.name}:`).trim().split('\n').slice(-6), typed: c.s.typed(), told: [...c.told], log: R.log.split('\n').filter((l) => l.includes(c.s.name) && !/ (GET|POST) /.test(l)).slice(-14) }));
  }
  await wait(300);
  for (const c of all) {
    const list = (await typing(c.s)).held;
    const got = c.s.typed();
    const other = c.s.other();
    for (const [t, told] of c.told) {
      const n = got.filter((x) => x === t).length;
      const inside = got.filter((x) => x !== t && x.includes(t)).length + other.filter((x) => x.includes(t)).length + (c.kind === 'a shell' && fs.existsSync(t.slice(6)) ? 1 : 0);
      const there = list.some((e) => e.text === t);
      const what = inside ? 'elsewhere' : n > 1 ? 'twice' : n && told.back && !told.notSure ? 'sent, and said to be taken back'
        : n ? (there ? 'once, and said not to be known' : 'once') : there ? 'never, and in the list with why' : told.back ? 'never, taken back' : told.back === null ? 'never, taken back, and the kill cut the answer off' : told.edit || told.edit === null ? 'never, reworded' : !told.waits ? 'never, and nobody was told that it waits' : 'lost without a word';
      count(c.kind, what);
      // A change whose answer the kill has cut off is one of which the person knows that it is not known.
      const lost = what === 'lost without a word' || (what === 'never, reworded' && told.edit === null && !got.includes(text(c, 'reworded')) && !list.some((e) => e.text === text(c, 'reworded')));
      if (inside || n > 1 || lost || what.startsWith('sent, and')) bad.push({ i, dieAt, kind: c.kind, text: t, told, what, got, other, list: list.map((e) => [e.text, e.why]) });
    }
    for (const e of list) { const r = await R.post(`/v1/sessions/${c.s.name}/queued/${e.id}/delete`); if (!e.unsure || !e.why || r.body.text !== e.text) bad.push({ i, dieAt, kind: c.kind, e, r: r.body }); }
    R.tmux('kill-session', '-t', `=${c.s.name}`);
  }
}

test('killed at each step: nothing twice, nothing elsewhere, nothing lost without a word', { timeout: 3_600_000 }, async () => {
  // With the last session of a round its tmux server would end, just as the next round asks for one.
  R.tmux('new-session', '-d', '-s', 'between-rounds', 'sleep 36000');
  for (let i = Number(process.env.HG_FROM) || 0; i < KILLS; i++) {
    // The first steps are those of the messages that are written down; then they are typed.
    const k = 2 + Math.round(((i * 0.618_034) % 1) * 170);
    await round(i, `${k} ${i % 2 ? 'before' : 'after'}`);
    if (KILLS > 12) console.log(`# ${i + 1} of ${KILLS}: ${k}, ${bad.length} wrong`);
    if (KILLS > 12 && bad.length) console.log(require('node:util').inspect(bad.at(-1), { depth: 6, maxStringLength: 300 }).replace(/^/gm, '# '));
  }
  console.log(`# kills at: ${[...steps].sort().join(', ')}`);
  for (const [kind, what] of Object.entries(table)) console.log(`# ${kind}: ${Object.entries(what).sort().map(([w, n]) => `${w} ${n}`).join('; ')}`);
  assert.deepEqual(bad, []);
});
