'use strict';
// The context ceiling on the restore paths (G5 step 1), against a real daemon on a
// private tmux server. A project session that is brought back (a lost server's
// automatic run, POST /v1/sessions/restore, a reopened project) is launched with
// `--autocompact <ceiling>` as a fresh launch is, because a `--resume` does not
// keep the flag. A plain session never gets it, a project written before the
// field existed is launched as it was, and a Claude Code under 2.1.304 is
// launched as before.
//
// The stand-in claude reports 2.1.322 (harness option claudeVersion), which takes
// the flag; the last test uses the default 2.0.0, which does not.
// SAFETY: see test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lostceil-${process.pid}`;
const PFX = `lc${process.pid}`;
const ACT_MS = 30_000;
const NEW_SLUG = `${PFX}n`;     // a project with a ceiling on its record
const OLD_SLUG = `${PFX}o`;     // a project written before the field existed
const PLAIN = `${PFX}-plain`;
const uuid = () => crypto.randomUUID();

let h, d, ids, newId, oldId;

const projectFile = (hh, id) => path.join(hh.dataDir, 'projects', `${id}.json`);
const readRecord = (hh, id) => JSON.parse(fs.readFileSync(projectFile(hh, id), 'utf8'));
const patchRecord = (hh, id, fn) => {
  const rec = readRecord(hh, id);
  fn(rec);
  fs.writeFileSync(projectFile(hh, id), JSON.stringify(rec, null, 2));
};
const argsOf = (calls, id) => {
  const hits = calls.filter((c) => c.args.split(' ').includes(id));
  assert.equal(hits.length, 1, `one start resumes ${id}: ${JSON.stringify(calls)}`);
  return hits[0].args;
};
const nowS = () => Math.floor(Date.now() / 1000);

/** The context a status line reported, `used` tokens on a 1M window. */
function writeStatus(hh, name, used) {
  const dir = path.join(hh.stateDir, '.status');
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, name), JSON.stringify({
    model: { id: 'claude-sonnet-5-5', display_name: 'Sonnet 5.5' },
    context_window: {
      context_window_size: 1_000_000,
      used_percentage: Math.round(used / 10_000),
      current_usage: { input_tokens: 0, output_tokens: 10, cache_creation_input_tokens: 0, cache_read_input_tokens: used },
    },
  }));
}
async function contextOf(dd, name) {
  const r = await dd.api('/v1/sessions');
  const row = ((r.body || {}).sessions || []).find((x) => x.name === name);
  assert.ok(row, `${name} is listed`);
  return row.context;
}

/** An archived project, as an owner's end or a reconcile leaves it. */
function archived(hh, slug, { contextWindow, leadId, members }) {
  const id = uuid();
  const t = nowS();
  const former = (m) => ({ ...m, droppedAt: t - 30, reason: 'gone' });
  const rec = {
    id, name: `Reopen ${slug}`, slug, kind: 'software', status: 'archived', brief: 'a seeded record', cwd: hh.tmp,
    lead: { role: 'lead', name: `${slug}-lead`, claudeName: `${slug}/lead`, sessionId: leadId, spawnedAt: t - 900, endedAt: null },
    members: [],
    formerMembers: members.map((m) => former({
      role: m.role, name: `${slug}-${m.role}`, claudeName: `${slug}/${m.role}`, sessionId: m.id, cwd: hh.tmp,
      model: 'sonnet', effort: 'low', mode: null, firstPrompt: `the ${m.role} part`, spawnedAt: t - 800, endedAt: null,
    })),
    manifest: {
      tag: crypto.randomBytes(5).toString('hex'), rev: 1, receivedAt: t - 850, type: 'software', scope: '', summary: null,
      sessions: members.map((m) => ({ role: m.role, firstPrompt: `the ${m.role} part`, cwd: null, model: null, effort: null, mode: null })),
      untaggedSeen: false, spawnedRev: 1,
    },
    endedReason: 'the lead session is gone', endedAt: t - 60, createdAt: t - 900, updatedAt: t - 60, rev: 5,
  };
  if (contextWindow !== undefined) rec.contextWindow = contextWindow;
  fs.writeFileSync(projectFile(hh, id), JSON.stringify(rec, null, 2));
  return id;
}

before(async () => {
  h = harness('lostceil', SOCK, { claudeVersion: '2.1.322' });
  ids = {
    plain: uuid(), newLead: uuid(), newMember: uuid(), oldLead: uuid(), oldMember: uuid(),
    rNewLead: uuid(), rNewMember: uuid(), rOldLead: uuid(), rOldMember: uuid(),
  };
  const now = nowS();
  const names = {
    newLead: `${NEW_SLUG}-lead`, newMember: `${NEW_SLUG}-docs`, oldLead: `${OLD_SLUG}-lead`, oldMember: `${OLD_SLUG}-docs`,
  };
  h.seedRegistry([
    { name: PLAIN, createdAt: now - 500, claudeSessionId: ids.plain, cwd: h.tmp, updatedAt: now - 60 },
    { name: names.newLead, createdAt: now - 400, claudeSessionId: ids.newLead, cwd: h.tmp, updatedAt: now - 60 },
    { name: names.newMember, createdAt: now - 300, claudeSessionId: ids.newMember, cwd: h.tmp, updatedAt: now - 60 },
    { name: names.oldLead, createdAt: now - 200, claudeSessionId: ids.oldLead, cwd: h.tmp, updatedAt: now - 60 },
    { name: names.oldMember, createdAt: now - 100, claudeSessionId: ids.oldMember, cwd: h.tmp, updatedAt: now - 60 },
  ]);
  for (const k of ['plain', 'newLead', 'newMember', 'oldLead', 'oldMember', 'rNewLead', 'rNewMember', 'rOldLead', 'rOldMember']) {
    h.transcript(ids[k], h.tmp, 2000 + 100 * Object.keys(ids).indexOf(k));
  }
  newId = h.seedProject({ slug: NEW_SLUG, lead: names.newLead, leadId: ids.newLead, member: { role: 'docs', name: names.newMember, sessionId: ids.newMember, firstPrompt: 'the docs part', effort: 'low' } });
  patchRecord(h, newId, (r) => { r.contextWindow = 400000; });
  oldId = h.seedProject({ slug: OLD_SLUG, lead: names.oldLead, leadId: ids.oldLead, member: { role: 'docs', name: names.oldMember, sessionId: ids.oldMember, firstPrompt: 'the docs part', effort: 'low' } });
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of [PLAIN, ...Object.values(names)]) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot();
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

const NAMES = () => [PLAIN, `${NEW_SLUG}-lead`, `${NEW_SLUG}-docs`, `${OLD_SLUG}-lead`, `${OLD_SLUG}-docs`];
const unmarked = (hh, names) => names.every((n) => { const r = hh.registry()[n]; return r && r.restoredAt > 0 && !hh.marked(r); });

test('A1a + A2 + A3 + A6: the automatic restore after a lost server passes the ceiling to a project session only, and the figure divides by it', async () => {
  const X = h.serverNow();
  await h.until(() => NAMES().every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'every session recorded in its server');
  h.killServer({ unit: 'failed' });
  h.startServer();
  await h.until(() => h.claudeCalls().length >= 5, ACT_MS, 'all five started again');
  const calls = await h.settledCalls();
  assert.equal(calls.length, 5, JSON.stringify(calls));
  await h.until(() => unmarked(h, NAMES()), ACT_MS, 'every row restored and unmarked');

  // A1: a project with a ceiling.
  assert.match(argsOf(calls, ids.newLead), new RegExp(`^--resume ${ids.newLead} --name ${NEW_SLUG}/lead .*--autocompact 400000 `));
  assert.match(argsOf(calls, ids.newMember), new RegExp(`^--resume ${ids.newMember} --name ${NEW_SLUG}/docs --effort low .*--autocompact 400000 `));
  // A2: a plain session is resumed with no ceiling, under its own name (D13: every launch passes --name).
  assert.equal(argsOf(calls, ids.plain), `--resume ${ids.plain} --name ${PLAIN}`);
  // A3: a record written before the field existed.
  assert.doesNotMatch(argsOf(calls, ids.oldLead), /--autocompact/);
  assert.doesNotMatch(argsOf(calls, ids.oldMember), /--autocompact/);

  // The record says what each was launched with, and an old one is left alone.
  await h.until(() => readRecord(h, newId).members[0].contextCeiling === 400000 && readRecord(h, newId).lead.contextCeiling === 400000, ACT_MS, 'the ceilings recorded');
  const old = readRecord(h, oldId);
  assert.equal(old.lead.contextCeiling ?? null, null);
  assert.equal(old.members[0].contextCeiling ?? null, null);
  assert.equal(old.rev, 1, 'a restore that changed nothing writes nothing');

  // A6: the figure is a percentage of the ceiling the session was launched with.
  const lead = `${NEW_SLUG}-lead`;
  writeStatus(h, lead, 100_000);
  writeStatus(h, `${OLD_SLUG}-lead`, 100_000);
  const c = await contextOf(d, lead);
  assert.equal(c.window, 400000);
  assert.equal(c.percent, 25);
  assert.equal(c.modelWindow, 1000000);
  const o = await contextOf(d, `${OLD_SLUG}-lead`);
  assert.equal(o.percent, 10, 'no ceiling: the model\'s window');
  assert.notEqual(o.window, 400000);
});

test('A6: a PATCH of contextWindow leaves a running session\'s figure alone; POST /v1/sessions/restore brings it back on the new one (A1b, A2, A3)', async () => {
  const lead = `${NEW_SLUG}-lead`;
  const patch = await d.api(`/v1/projects/${newId}`, { method: 'PATCH', body: JSON.stringify({ rev: readRecord(h, newId).rev, contextWindow: 250000 }) });
  assert.equal(patch.status, 200, JSON.stringify(patch.body));
  assert.equal(readRecord(h, newId).contextWindow, 250000);
  // Unchanged until it relaunches.
  const same = await contextOf(d, lead);
  assert.equal(same.window, 400000);
  assert.equal(same.percent, 25);
  assert.equal(readRecord(h, newId).lead.contextCeiling, 400000, 'the record still says what the process runs on');

  // The server is lost again; a second loss inside the window is not restored by itself.
  const pushes0 = h.pushes().length;
  const calls0 = (await h.settledCalls()).length;
  h.killServer();
  h.startServer();
  await h.until(() => NAMES().every((n) => h.registry()[n] && h.registry()[n].lostCause), ACT_MS, 'every row lost');
  await h.until(() => h.pushes().length > pushes0, ACT_MS, 'the push that says nothing came back');
  assert.equal((await h.settledCalls()).length, calls0, 'nothing started by itself');
  const go = await d.post('/v1/sessions/restore', {});
  assert.equal(go.status, 202, JSON.stringify(go.body));
  await h.until(() => h.claudeCalls().length >= calls0 + 5, ACT_MS, 'all five started again');
  const calls = (await h.settledCalls()).slice(calls0);
  assert.equal(calls.length, 5, JSON.stringify(calls));

  assert.match(argsOf(calls, ids.newLead), /--autocompact 250000 /, 'the ceiling as the project stands now');
  assert.match(argsOf(calls, ids.newMember), /--autocompact 250000 /);
  assert.equal(argsOf(calls, ids.plain), `--resume ${ids.plain} --name ${PLAIN}`);
  assert.doesNotMatch(argsOf(calls, ids.oldLead), /--autocompact/);
  assert.doesNotMatch(argsOf(calls, ids.oldMember), /--autocompact/);

  await h.until(() => readRecord(h, newId).lead.contextCeiling === 250000, ACT_MS, 'the new ceiling recorded');
  const r = await contextOf(d, lead);
  assert.equal(r.window, 250000, 'a restored session uses the ceiling it was restored with');
  assert.equal(r.percent, 40);
  assert.equal(r.modelWindow, 1000000);
});

test('A1c + A3: a reopened project passes the ceiling; a project with no contextWindow reopens with no flag and no field written', async () => {
  const slugN = `${PFX}rn`;
  const slugO = `${PFX}ro`;
  const withCeiling = archived(h, slugN, { contextWindow: 300000, leadId: ids.rNewLead, members: [{ role: 'api', id: ids.rNewMember }] });
  const noField = archived(h, slugO, { leadId: ids.rOldLead, members: [{ role: 'api', id: ids.rOldMember }] });
  assert.equal('contextWindow' in readRecord(h, noField), false);
  const from = (await h.settledCalls()).length;

  const a = await d.post(`/v1/projects/${withCeiling}/reopen`, {});
  assert.equal(a.status, 200, JSON.stringify(a.body));
  const b = await d.post(`/v1/projects/${noField}/reopen`, {});
  assert.equal(b.status, 200, JSON.stringify(b.body));
  await h.until(() => h.claudeCalls().length >= from + 4, ACT_MS, 'four sessions started');
  const calls = (await h.settledCalls()).slice(from);
  assert.equal(calls.length, 4, JSON.stringify(calls));

  assert.match(argsOf(calls, ids.rNewLead), /--autocompact 300000 /);
  assert.match(argsOf(calls, ids.rNewMember), /--autocompact 300000 /);
  assert.doesNotMatch(argsOf(calls, ids.rOldLead), /--autocompact/);
  assert.doesNotMatch(argsOf(calls, ids.rOldMember), /--autocompact/);

  await h.until(() => readRecord(h, withCeiling).lead.contextCeiling === 300000, ACT_MS, 'the reopened lead\'s ceiling recorded');
  await wait(500);
  const rec = readRecord(h, noField);
  assert.equal(rec.status, 'active');
  assert.equal(rec.lead.contextCeiling ?? null, null);
  assert.equal(rec.members.every((m) => (m.contextCeiling ?? null) === null), true);
  assert.equal('contextWindow' in rec, false, 'the reopen does not invent a window');
});

test('A5: a Claude Code under 2.1.304 (the default stand-in, 2.0.0) is launched as before on a restore', async () => {
  const sock = `${SOCK}-old`;
  const g = harness('lostceil-old', sock);
  try {
    const lead = uuid();
    const member = uuid();
    const slug = `${PFX}v`;
    const now = nowS();
    g.seedRegistry([
      { name: `${slug}-lead`, createdAt: now - 400, claudeSessionId: lead, cwd: g.tmp, updatedAt: now - 60 },
      { name: `${slug}-docs`, createdAt: now - 300, claudeSessionId: member, cwd: g.tmp, updatedAt: now - 60 },
    ]);
    g.transcript(lead, g.tmp, 3000);
    g.transcript(member, g.tmp, 2000);
    const id = g.seedProject({ slug, lead: `${slug}-lead`, leadId: lead, member: { role: 'docs', name: `${slug}-docs`, sessionId: member, firstPrompt: 'the docs part', effort: 'low' } });
    patchRecord(g, id, (r) => { r.contextWindow = 400000; });
    g.rememberUnit('huginn-tmux.service');
    const X = g.startServer();
    g.newSession(`${slug}-lead`);
    g.newSession(`${slug}-docs`);
    g.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
    g.journal(OOM_JOURNAL);
    g.meminfo(12);
    await g.boot();
    await g.until(() => [`${slug}-lead`, `${slug}-docs`].every((n) => g.stampedWith(g.registry()[n], X)), ACT_MS, 'recorded');
    g.killServer({ unit: 'failed' });
    g.startServer();
    await g.until(() => g.claudeCalls().length >= 2, ACT_MS, 'both started again');
    const calls = await g.settledCalls();
    assert.equal(calls.length, 2, JSON.stringify(calls));
    for (const c of calls) {
      assert.match(c.args, /^--resume /, 'still the project\'s launch shape');
      assert.doesNotMatch(c.args, /--autocompact/, c.args);
    }
    await g.until(() => unmarked(g, [`${slug}-lead`, `${slug}-docs`]), ACT_MS, 'restored');
    assert.equal(readRecord(g, id).lead.contextCeiling ?? null, null, 'no ceiling was passed, none is on record');
  } finally { await g.cleanup(); }
});
