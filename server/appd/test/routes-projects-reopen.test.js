'use strict';
// An archived project can be reopened, with its members on their own
// conversations (2026-11-29).
//
// ⚠ THE NIGHT. After a crash two projects (12 and 4 members) were archived by
// mistake. `archived` was terminal, no route brought a project back, and the
// reconcile had filtered every member out of the record — so recovery was a
// hand edit of the project file: status, endedAt, endedReason, rev, and the
// members rebuilt from the manifest with conversation ids dug out of state
// files a reboot wipes. Now every drop keeps the member's row in
// `formerMembers`, an owner's end keeps the record (archived), and
// POST /v1/projects/:id/reopen brings the project back: active, the roster
// rebuilt from those rows, and the lead and every member that is not running
// restored through the restore loop on its ORIGINAL conversation in the
// project's launch shape.
//
// One daemon on a private tmux server; each test seeds its own project under
// its own slug. SAFETY: see test/lost-restore-harness.js — a stand-in `claude`
// that records where and with what it was started and runs nothing, systemd
// stand-ins, scratch HOME / data / state / Claude folders, no weekly ccusage.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, wait } = require('./lost-restore-harness');

const SOCK = `huginn-preopen-${process.pid}`;
const PFX = `rv${process.pid}`;
const ACT_MS = 60_000;   // a reconcile pass under a loaded box (full suite, Gradle beside it) can take well over 20 s
const esc = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

let h, d;

before(async () => {
  h = harness('preopen', SOCK);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  // A session that belongs to no project and is never killed, so the server is never EMPTY. On an
  // empty server tmux answers has-session with "no current target", which the daemon holds as "not
  // proof" for a name whose registry row is already gone — the lead of ATTACK 1 (the last session
  // killed) then stayed 'missing, holding' for good, 1 run in 4 under load. A real host always has
  // other sessions; the test host must too.
  h.newSession(`${PFX}-keeper`);
  h.meminfo(12);
  d = await h.boot();
});

after(async () => { if (h) await h.cleanup(); });

// ---- fixtures ------------------------------------------------------------------

const nowS = () => Math.floor(Date.now() / 1000);
const projectFile = (id) => path.join(h.dataDir, 'projects', `${id}.json`);
const readRecord = (id) => JSON.parse(fs.readFileSync(projectFile(id), 'utf8'));

/** A member row as the daemon records one it spawned from a manifest. */
function row(slug, role, sessionId, over = {}) {
  return {
    role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId, cwd: h.tmp,
    model: 'sonnet', effort: 'low', mode: null, firstPrompt: `the ${role} part`,
    spawnedAt: nowS() - 800, endedAt: null, ...over,
  };
}

/** A project record written straight into the store. → the record. */
function seed({ slug, status, members = [], formerMembers, roles = [], leadId = crypto.randomUUID(), extra = {} }) {
  const id = crypto.randomUUID();
  const t = nowS();
  const rec = {
    id, name: `Reopen ${slug}`, slug, kind: 'software', status, brief: 'a seeded record', cwd: h.tmp,
    lead: { role: 'lead', name: `${slug}-lead`, claudeName: `${slug}/lead`, sessionId: leadId, spawnedAt: t - 900, endedAt: null },
    members,
    manifest: {
      tag: crypto.randomBytes(5).toString('hex'), rev: 1, receivedAt: t - 850, type: 'software', scope: '', summary: null,
      sessions: roles.map((role) => ({ role, firstPrompt: `the ${role} part`, cwd: null, model: null, effort: null, mode: null })),
      untaggedSeen: false, spawnedRev: 1,
    },
    endedReason: status === 'archived' ? 'the lead session is gone' : null,
    endedAt: status === 'archived' ? t - 60 : null,
    createdAt: t - 900, updatedAt: t - 60, rev: 5,
    ...extra,
  };
  if (formerMembers !== undefined) rec.formerMembers = formerMembers;
  fs.mkdirSync(path.join(h.dataDir, 'projects'), { recursive: true });
  fs.writeFileSync(projectFile(id), JSON.stringify(rec, null, 2));
  return rec;
}

const former = (r, reason = 'gone') => ({ ...r, droppedAt: nowS() - 30, reason });
const reopen = (id) => d.post(`/v1/projects/${id}/reopen`, {});
/** The stand-in claude's starts since [from] that name one of [ids]. */
function callsFor(ids, from = 0) {
  return h.claudeCalls().slice(from).filter((c) => ids.some((id) => c.args.split(' ').includes(id)));
}
/**
 * Waits (up to 30 s) until the stand-in has logged [n] starts since [from] — it writes its line a
 * moment after tmux starts it, and on a hosted CI runner that moment ran past a 5 s wait — and
 * then until every pane started on it has logged, so no late line lands in the next test's count.
 */
async function started(n, from = 0) {
  for (let i = 0; i < 600 && h.claudeCalls().length - from < n; i++) await wait(50);
  await h.settledCalls();
}
/** The one start since [from] that names [id], waited for the same way. */
async function callOf(id, from = 0) {
  for (let i = 0; i < 600 && callsFor([id], from).length === 0; i++) await wait(50);
  await h.settledCalls();
  const hits = callsFor([id], from);
  assert.equal(hits.length, 1, `exactly one start resumes ${id}: ${JSON.stringify(h.claudeCalls().slice(from))}`);
  return hits[0];
}

// ---- ATTACK 1 --------------------------------------------------------------------

test('ATTACK 1: the 11-29 shape — archived by the reconcile, reopened: active, rev + 1, every member back on its ORIGINAL conversation', async () => {
  const slug = `${PFX}a`;
  const ids = { lead: crypto.randomUUID(), api: crypto.randomUUID(), web: crypto.randomUUID(), db: crypto.randomUUID() };
  const rec = seed({
    slug, status: 'active', leadId: ids.lead, roles: ['api', 'web', 'db'],
    members: [row(slug, 'api', ids.api), row(slug, 'web', ids.web, { model: 'haiku', effort: 'high' }), row(slug, 'db', ids.db)],
  });
  for (const id of Object.values(ids)) h.transcript(id, h.tmp, 2000);
  const names = ['lead', 'api', 'web', 'db'].map((r) => `${slug}-${r}`);
  for (const n of names) h.newSession(n);
  await wait(800);   // a few reconcile passes see them all running
  // ORDER. Each role's absence is confirmed on its own clock (1.5 s from the pass that first
  // missed it), so killing all four at once lets the lead's clock run out before a member's: the
  // project is archived with that member still on the roster, and an archived project is no
  // longer reconciled, so the row would stay there for good (seen under load, 1 run in 4).
  // The members go first; the lead goes once every one of them has been dropped.
  for (const n of names.slice(1)) h.tmux(['kill-session', '-t', `=${n}`]);
  await h.until(() => {
    const r = readRecord(rec.id);
    return !(r.members || []).length && (r.formerMembers || []).length === 3 ? r : null;
  }, ACT_MS, 'the reconcile to drop the members');
  h.tmux(['kill-session', '-t', `=${names[0]}`]);

  // The reconcile archives the project for its lead.
  const archived = await h.until(() => {
    const r = readRecord(rec.id);
    return r.status === 'archived' && !(r.members || []).length ? r : null;
  }, ACT_MS, 'the reconcile to archive the project');
  assert.equal(archived.endedReason, 'the lead session is gone');
  // Point 1: what the drop removed is KEPT, whole.
  const kept = Object.fromEntries((archived.formerMembers || []).map((r) => [r.role, r]));
  assert.deepEqual(Object.keys(kept).sort(), ['api', 'db', 'web'], JSON.stringify(archived.formerMembers));
  for (const role of ['api', 'web', 'db']) {
    assert.equal(kept[role].sessionId, ids[role]);
    assert.equal(kept[role].reason, 'gone');
    assert.ok(Number.isInteger(kept[role].droppedAt) && kept[role].droppedAt > 0);
    assert.equal(kept[role].firstPrompt, `the ${role} part`);
  }

  const from = (await h.settledCalls()).length;
  const r = await reopen(rec.id);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  const p = r.body.project;
  assert.equal(p.status, 'active');
  assert.equal(p.endedAt, null);
  assert.equal(p.endedReason, null);
  assert.equal(p.rev, archived.rev + 1, 'one write');
  assert.equal('tag' in p.manifest, false, 'the answer is the public projection');
  assert.deepEqual(p.members.map((m) => [m.role, m.name, m.sessionId]),
    [['api', `${slug}-api`, ids.api], ['web', `${slug}-web`, ids.web], ['db', `${slug}-db`, ids.db]]);
  assert.equal(p.members.find((m) => m.role === 'web').model, 'haiku');
  assert.deepEqual([...r.body.restored].sort(), [...names].sort());
  assert.deepEqual(r.body.missing, []);
  assert.deepEqual(r.body.notResumable, []);
  assert.deepEqual(r.body.failed, []);

  // Each one created with --resume <its id>, in the project's launch shape.
  const lead = (await callOf(ids.lead, from)).args;
  assert.match(lead, new RegExp(`^--resume ${ids.lead} --name ${esc(slug)}/lead `), lead);
  assert.ok(lead.includes(`--append-system-prompt-file ${h.persona(rec.id, 'lead')}`), lead);
  assert.match(fs.readFileSync(h.persona(rec.id, 'lead'), 'utf8'), /LEAD session of the Huginn project/);
  for (const role of ['api', 'web', 'db']) {
    const c = await callOf(ids[role], from);
    const effort = role === 'web' ? 'high' : 'low';
    assert.match(c.args, new RegExp(`^--resume ${ids[role]} --name ${esc(slug)}/${role} --effort ${effort} `), c.args);
    assert.ok(c.args.includes(`--append-system-prompt-file ${h.persona(rec.id, role)}`), c.args);
    assert.doesNotMatch(c.args, /--model/, 'a resume keeps the model it was on');
    assert.equal(c.cwd, h.tmp);
  }
  assert.equal((await h.settledCalls()).length - from, 4, 'nothing else was started');
  for (const n of names) assert.ok(h.hasSession(n), `${n} runs`);

  // On disk too, and it stays open: every session is there for the reconcile to see.
  await wait(2500);
  const now = readRecord(rec.id);
  assert.equal(now.status, 'active');
  assert.deepEqual(now.members.map((m) => m.sessionId), [ids.api, ids.web, ids.db]);
  // Restored rows know their conversation, for the next reboot or lost server.
  const reg = h.registry();
  for (const role of ['lead', 'api', 'web', 'db']) {
    const e = reg[`${slug}-${role}`];
    assert.ok(e && e.restoredAt > 0, `${role} is registered as restored: ${JSON.stringify(e)}`);
    assert.equal(e.claudeSessionId, ids[role]);
    assert.equal(e.cwd, h.tmp);
  }
});

// ---- ATTACK 2 --------------------------------------------------------------------

test('ATTACK 2: an active, paused, drafting or proposed project is not reopened — 409, the record untouched', async () => {
  const from = (await h.settledCalls()).length;
  for (const status of ['active', 'paused', 'drafting', 'proposed']) {
    const slug = `${PFX}s${status.slice(0, 3)}`;
    const rec = seed({ slug, status, leadId: null });
    h.newSession(`${slug}-lead`);   // a live lead: the reconcile leaves the record alone
    const before2 = fs.readFileSync(projectFile(rec.id), 'utf8');
    const r = await reopen(rec.id);
    assert.equal(r.status, 409, `${status}: ${JSON.stringify(r.body)}`);
    assert.match(r.body.error, new RegExp(`this project is ${status}, not archived`));
    await wait(300);
    assert.equal(fs.readFileSync(projectFile(rec.id), 'utf8'), before2, `${status}: the record is unchanged`);
  }
  assert.equal((await h.settledCalls()).length, from, 'nothing was started');
  // The same auth and routing as every project route.
  const any = seed({ slug: `${PFX}auth`, status: 'archived', leadId: null });
  assert.equal((await d.noAuth(`/v1/projects/${any.id}/reopen`, { method: 'POST', body: '{}' })).status, 401);
  assert.equal((await reopen(crypto.randomUUID())).status, 404);
  assert.equal((await d.api(`/v1/projects/${any.id}/reopen`)).status, 404, 'a GET is no route');
  assert.equal(readRecord(any.id).status, 'archived');
  // And the generic status change still cannot leave archived: reopen is its own path.
  const patch = await d.api(`/v1/projects/${any.id}`, { method: 'PATCH', body: JSON.stringify({ rev: 5, status: 'active' }) });
  assert.equal(patch.status, 409, JSON.stringify(patch.body));
  assert.equal(readRecord(any.id).status, 'archived');
});

// ---- ATTACK 3 --------------------------------------------------------------------

test('ATTACK 3: a role with no row anywhere is MISSING — named in the answer, never invented', async () => {
  const slug = `${PFX}c`;
  const ids = { lead: crypto.randomUUID(), api: crypto.randomUUID() };
  for (const id of Object.values(ids)) h.transcript(id, h.tmp, 1500);
  const rec = seed({ slug, status: 'archived', leadId: ids.lead, roles: ['api', 'docs'], formerMembers: [former(row(slug, 'api', ids.api))] });
  const from = (await h.settledCalls()).length;
  const r = await reopen(rec.id);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.deepEqual(r.body.missing, ['docs']);
  assert.deepEqual(r.body.project.members.map((m) => m.role), ['api'], 'no docs member was made up');
  assert.deepEqual([...r.body.restored].sort(), [`${slug}-api`, `${slug}-lead`]);
  assert.equal(h.hasSession(`${slug}-docs`), false);
  await started(2, from);
  assert.equal((await h.settledCalls()).length - from, 2);
});

// ---- ATTACK 4 --------------------------------------------------------------------

test('ATTACK 4: a member whose transcript is gone comes back fresh in its own folder, and is named in notResumable', async () => {
  const slug = `${PFX}d`;
  const ids = { lead: crypto.randomUUID(), api: crypto.randomUUID(), web: crypto.randomUUID() };
  h.transcript(ids.lead, h.tmp, 1500);
  h.transcript(ids.api, h.tmp, 1500);   // web's is gone
  const placeW = path.join(h.tmp, 'web-place');
  fs.mkdirSync(placeW, { recursive: true });
  const rec = seed({
    slug, status: 'archived', leadId: ids.lead, roles: ['api', 'web'],
    formerMembers: [former(row(slug, 'api', ids.api)), former(row(slug, 'web', ids.web, { cwd: placeW, model: 'haiku', effort: 'high' }))],
  });
  const from = (await h.settledCalls()).length;
  const r = await reopen(rec.id);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.deepEqual(r.body.notResumable, [`${slug}-web`]);
  assert.deepEqual([...r.body.restored].sort(), [`${slug}-api`, `${slug}-lead`, `${slug}-web`], 'brought back all the same');
  assert.deepEqual(r.body.missing, []);
  // The restore rule: nothing to resume, so a fresh start — in ITS folder, launched as it first was.
  await started(3, from);
  const calls = (await h.settledCalls()).slice(from);
  const fresh = calls.filter((c) => !c.args.includes('--resume'));
  assert.equal(fresh.length, 1, JSON.stringify(calls));
  assert.equal(fresh[0].cwd, placeW);
  assert.match(fresh[0].args, new RegExp(`^--name ${esc(slug)}/web --model haiku --effort high --append-system-prompt-file `), fresh[0].args);
  assert.ok(h.hasSession(`${slug}-web`));
  assert.match((await callOf(ids.api, from)).args, new RegExp(`^--resume ${ids.api} `));
});

// ---- ATTACK 5 --------------------------------------------------------------------

test('ATTACK 5: two reopens at once — one succeeds, the other is 409, and no session is made twice', async (t) => {
  const slug = `${PFX}e`;
  const ids = { lead: crypto.randomUUID(), api: crypto.randomUUID(), web: crypto.randomUUID() };
  for (const id of Object.values(ids)) h.transcript(id, h.tmp, 1500);
  const rec = seed({
    slug, status: 'archived', leadId: ids.lead, roles: ['api', 'web'],
    formerMembers: [former(row(slug, 'api', ids.api)), former(row(slug, 'web', ids.web))],
  });
  const from = (await h.settledCalls()).length;
  const [a, b] = await Promise.all([reopen(rec.id), reopen(rec.id)]);
  assert.deepEqual([a.status, b.status].sort(), [200, 409], `${JSON.stringify(a.body)} / ${JSON.stringify(b.body)}`);
  const ok = a.status === 200 ? a : b;
  const no = a.status === 200 ? b : a;
  // Refused while the first one runs (the lock), or after it (no longer archived): both are the rule.
  assert.match(no.body.error, /this project is being reopened already|this project is active, not archived/);
  t.diagnostic(`the second reopen was refused with: ${no.body.error}`);
  assert.equal(ok.body.restored.length, 3);
  await started(3, from);
  await wait(500);
  for (const id of Object.values(ids)) assert.equal(callsFor([id], from).length, 1, `${id} started once`);
  assert.equal((await h.settledCalls()).length - from, 3);
  assert.equal(readRecord(rec.id).rev, 6, 'one write');
  // And once it is open, it is not archived any more.
  assert.equal((await reopen(rec.id)).status, 409);
  assert.equal((await h.settledCalls()).length - from, 3);
});

// ---- ATTACK 6 --------------------------------------------------------------------

test('ATTACK 6: a member already running under its tmux name is kept, not created twice', async () => {
  const slug = `${PFX}f`;
  const ids = { lead: crypto.randomUUID(), api: crypto.randomUUID(), web: crypto.randomUUID() };
  for (const id of Object.values(ids)) h.transcript(id, h.tmp, 1500);
  const rec = seed({
    slug, status: 'archived', leadId: ids.lead, roles: ['api', 'web'],
    formerMembers: [former(row(slug, 'api', ids.api)), former(row(slug, 'web', ids.web))],
  });
  h.newSession(`${slug}-web`);
  const from = (await h.settledCalls()).length;
  const r = await reopen(rec.id);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.deepEqual([...r.body.restored].sort(), [`${slug}-api`, `${slug}-lead`]);
  assert.deepEqual(r.body.project.members.map((m) => m.role), ['api', 'web'], 'it is a member again');
  await started(2, from);
  assert.equal(callsFor([ids.web], from).length, 0, 'web was not started');
  assert.match(h.startCommand(`${slug}-web`), /cat >\/dev\/null/, 'the session running is the one that was there');
  assert.equal((await h.settledCalls()).length - from, 2);
});

// ---- ATTACK 7 --------------------------------------------------------------------

const patchProject = (id, body) => d.api(`/v1/projects/${id}`, { method: 'PATCH', body: JSON.stringify(body) });

test('ATTACK 7a: a project ended with DELETE ?end=now is GONE, as before: GET 404, reopen 404', async () => {
  const slug = `${PFX}g`;
  const ids = { lead: crypto.randomUUID(), api: crypto.randomUUID() };
  for (const id of Object.values(ids)) h.transcript(id, h.tmp, 1500);
  const rec = seed({ slug, status: 'active', leadId: ids.lead, roles: ['api'], members: [row(slug, 'api', ids.api)] });
  const names = ['lead', 'api'].map((x) => `${slug}-${x}`);
  for (const n of names) h.newSession(n);
  await wait(600);
  const end = await d.api(`/v1/projects/${rec.id}?end=now`, { method: 'DELETE', body: '{}' });
  assert.equal(end.status, 200, JSON.stringify(end.body));
  assert.equal(end.body.mode, 'now');
  assert.deepEqual([...end.body.ended].sort(), [...names].sort());
  assert.equal('archived' in end.body, false, 'the answer is the old one');
  assert.equal(fs.existsSync(projectFile(rec.id)), false, 'the record is deleted');
  assert.equal((await d.api(`/v1/projects/${rec.id}`)).status, 404);
  assert.equal((await reopen(rec.id)).status, 404);
});

test('ATTACK 7b: a project the person ARCHIVED through PATCH reopens, its members rebuilt from the record', async () => {
  const slug = `${PFX}g2`;
  const ids = { lead: crypto.randomUUID(), api: crypto.randomUUID(), web: crypto.randomUUID() };
  for (const id of Object.values(ids)) h.transcript(id, h.tmp, 1500);
  const rec = seed({
    slug, status: 'active', leadId: ids.lead, roles: ['api', 'web'],
    members: [row(slug, 'api', ids.api), row(slug, 'web', ids.web)],
  });
  const names = ['lead', 'api', 'web'].map((x) => `${slug}-${x}`);
  for (const n of names) h.newSession(n);
  const arch = await patchProject(rec.id, { rev: rec.rev, status: 'archived' });
  assert.equal(arch.status, 200, JSON.stringify(arch.body));
  assert.equal(readRecord(rec.id).status, 'archived');
  for (const n of names) h.tmux(['kill-session', '-t', `=${n}`]);

  const from = (await h.settledCalls()).length;
  const r = await reopen(rec.id);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.equal(r.body.project.status, 'active');
  assert.deepEqual(r.body.project.members.map((m) => [m.role, m.sessionId]), [['api', ids.api], ['web', ids.web]]);
  assert.deepEqual(r.body.missing, []);
  assert.deepEqual([...r.body.restored].sort(), [...names].sort());
  for (const [role, id] of Object.entries(ids)) {
    assert.match((await callOf(id, from)).args, new RegExp(`^--resume ${id} --name ${esc(slug)}/${role} `));
  }
  for (const n of names) assert.ok(h.hasSession(n));
});

// ---- the old hole: a PATCH on an archived project --------------------------------

test('an archived project refuses a manifest PATCH, and any other change: 409, the record untouched', async () => {
  const slug = `${PFX}k`;
  const rec = seed({ slug, status: 'archived', leadId: null, roles: ['api'] });
  const before = fs.readFileSync(projectFile(rec.id), 'utf8');
  const manifest = { type: 'software', scope: '', summary: null, sessions: [{ role: 'web', firstPrompt: 'the web part' }] };
  for (const body of [
    { rev: rec.rev, manifest },
    { rev: rec.rev, manifest, status: 'archived' },
    { rev: rec.rev, brief: 'a new brief' },
    { rev: rec.rev, name: 'Another name' },
    { rev: rec.rev, status: 'active' },
  ]) {
    const r = await patchProject(rec.id, body);
    assert.equal(r.status, 409, JSON.stringify(body) + ' -> ' + JSON.stringify(r.body));
    assert.equal(fs.readFileSync(projectFile(rec.id), 'utf8'), before, 'the record is untouched');
  }
  assert.equal((await d.api(`/v1/projects/${rec.id}`)).body.project.status, 'archived');
});

test('a DELETE that ends nothing still deletes the record, and so does any DELETE of an archived one', async () => {
  const keep = seed({ slug: `${PFX}h`, status: 'active', leadId: null });
  h.newSession(`${PFX}h-lead`);
  const r1 = await d.api(`/v1/projects/${keep.id}`, { method: 'DELETE', body: '{}' });
  assert.equal(r1.status, 200, JSON.stringify(r1.body));
  assert.equal(r1.body.mode, 'none');
  assert.equal((await d.api(`/v1/projects/${keep.id}`)).status, 404, 'only the record goes, as before');
  assert.ok(h.hasSession(`${PFX}h-lead`), 'and the session runs on');

  const old = seed({ slug: `${PFX}i`, status: 'archived', leadId: null });
  const r2 = await d.api(`/v1/projects/${old.id}?end=now`, { method: 'DELETE', body: '{}' });
  assert.equal(r2.status, 200, JSON.stringify(r2.body));
  assert.equal((await d.api(`/v1/projects/${old.id}`)).status, 404, 'an archived record is history: ending it again deletes it');
});

test('point 1: the owner\'s record-only remove keeps the row too, and a reopen does not bring that member back', async () => {
  const slug = `${PFX}j`;
  const ids = { lead: crypto.randomUUID(), api: crypto.randomUUID(), web: crypto.randomUUID() };
  for (const id of Object.values(ids)) h.transcript(id, h.tmp, 1500);
  const rec = seed({
    slug, status: 'active', leadId: ids.lead, roles: ['api', 'web'],
    members: [row(slug, 'api', ids.api), row(slug, 'web', ids.web)],
  });
  for (const x of ['lead', 'api', 'web']) h.newSession(`${slug}-${x}`);
  await wait(600);
  const drop = await d.api(`/v1/projects/${rec.id}/members/web`, { method: 'DELETE', body: '{}' });
  assert.equal(drop.status, 200, JSON.stringify(drop.body));
  const r1 = readRecord(rec.id);
  assert.deepEqual(r1.members.map((m) => m.role), ['api']);
  assert.deepEqual(r1.formerMembers.map((m) => [m.role, m.sessionId, m.reason]), [['web', ids.web, 'removed']]);
  assert.ok(Number.isInteger(r1.formerMembers[0].droppedAt));

  // The person archives the project (PATCH); the removed member was not part of it any more.
  const arch = await patchProject(rec.id, { rev: r1.rev, status: 'archived' });
  assert.equal(arch.status, 200, JSON.stringify(arch.body));
  for (const x of ['lead', 'api']) h.tmux(['kill-session', '-t', `=${slug}-${x}`]);
  h.tmux(['kill-session', '-t', `=${slug}-web`]);
  const from = (await h.settledCalls()).length;
  const r = await reopen(rec.id);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.deepEqual(r.body.project.members.map((m) => m.role), ['api']);
  assert.deepEqual(r.body.missing, [], 'it left on purpose: not missing either');
  await h.settledCalls();   // a start that should not have happened has logged by now, if there was one
  assert.equal(callsFor([ids.web], from).length, 0);
  assert.equal(h.hasSession(`${slug}-web`), false);
});

test('a member that was winding down when the project was archived stays out of the reopen, and keeps its row', async () => {
  // The reconcile archives for the lead and leaves a member that had not gone
  // yet on the record; this one had been asked to wrap up. It is not part of
  // the project as it was — and the reopen that leaves it out must not lose it.
  const slug = `${PFX}n`;
  const ids = { lead: crypto.randomUUID(), api: crypto.randomUUID(), ops: crypto.randomUUID() };
  for (const id of Object.values(ids)) h.transcript(id, h.tmp, 1500);
  const rec = seed({
    slug, status: 'archived', leadId: ids.lead, roles: ['api', 'ops'],
    members: [row(slug, 'ops', ids.ops, { endedAt: nowS() - 120 })],
    formerMembers: [former(row(slug, 'api', ids.api))],
  });
  const from = (await h.settledCalls()).length;
  const r = await reopen(rec.id);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.deepEqual(r.body.project.members.map((m) => m.role), ['api']);
  assert.deepEqual(r.body.missing, []);
  assert.deepEqual([...r.body.restored].sort(), [`${slug}-api`, `${slug}-lead`]);
  await h.settledCalls();   // a start that should not have happened has logged by now, if there was one
  assert.equal(callsFor([ids.ops], from).length, 0);
  const ops = readRecord(rec.id).formerMembers.filter((m) => m.role === 'ops');
  assert.deepEqual(ops.map((m) => [m.sessionId, m.reason]), [[ids.ops, 'ended']], 'its row is kept, as one that left');
});

test('a reopen that would give a session to two projects is refused, and changes nothing', async () => {
  const slug = `${PFX}k`;
  const shared = `${PFX}-shared`;
  const ids = { lead: crypto.randomUUID(), notes: crypto.randomUUID() };
  for (const id of Object.values(ids)) h.transcript(id, h.tmp, 1500);
  // An adopted member of the archived project is now a member of an open one.
  const rec = seed({
    slug, status: 'archived', leadId: ids.lead,
    formerMembers: [former(row(slug, 'notes', ids.notes, { name: shared, claudeName: 'notes-by-hand', firstPrompt: null }))],
  });
  const other = seed({ slug: `${PFX}l`, status: 'active', leadId: null, members: [row(`${PFX}l`, 'notes', null, { name: shared })] });
  h.newSession(`${PFX}l-lead`);
  h.newSession(shared);
  await wait(400);
  const before2 = fs.readFileSync(projectFile(rec.id), 'utf8');
  const from = (await h.settledCalls()).length;
  const r = await reopen(rec.id);
  assert.equal(r.status, 409, JSON.stringify(r.body));
  assert.match(r.body.error, new RegExp(`'${esc(shared)}' is the notes session of the project "Reopen ${esc(other.slug)}"`));
  assert.equal(fs.readFileSync(projectFile(rec.id), 'utf8'), before2);
  assert.equal((await h.settledCalls()).length, from);
});

// ---- ATTACK 8 --------------------------------------------------------------------

test('ATTACK 8: a record from before this change (no formerMembers) — the lead comes back, every member role is missing', async () => {
  const slug = `${PFX}m`;
  const leadId = crypto.randomUUID();
  h.transcript(leadId, h.tmp, 1500);
  const rec = seed({ slug, status: 'archived', leadId, roles: ['api', 'web'] });
  assert.equal('formerMembers' in readRecord(rec.id), false);
  const from = (await h.settledCalls()).length;
  const r = await reopen(rec.id);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.equal(r.body.project.status, 'active');
  assert.deepEqual(r.body.restored, [`${slug}-lead`]);
  assert.deepEqual(r.body.missing, ['api', 'web']);
  assert.deepEqual(r.body.notResumable, []);
  assert.deepEqual(r.body.project.members, []);
  assert.match((await callOf(leadId, from)).args, new RegExp(`^--resume ${leadId} --name ${esc(slug)}/lead `));
  assert.equal((await h.settledCalls()).length - from, 1);
});
