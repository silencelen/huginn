'use strict';
// What a project keeps of the members it lost, and how a reopen rebuilds them.
//
// ⚠ 2026-11-29. Two projects (12 and 4 members) were archived by mistake after
// a crash. `archived` was terminal and the reconcile had already filtered every
// member out of the record, so the members' conversation ids survived only in
// per-session state files a reboot wipes; recovery was a hand edit of the
// project file. Now every drop keeps the member's whole row in
// `formerMembers` (with when and why), and POST /v1/projects/:id/reopen
// rebuilds the roster from it (routes-projects-reopen.test.js).
//
// Pure: no daemon, no tmux, no filesystem.

const { test } = require('node:test');
const assert = require('node:assert');
const projects = require('../lib/projects');

const NOW = 1_789_460_000;
const CWD = '/srv/sensor-board';

function member(role, over = {}) {
  return {
    role, name: `stick-${role}`, claudeName: `stick/${role}`, sessionId: `sid-${role}`, cwd: CWD,
    model: 'sonnet', effort: 'low', mode: null, firstPrompt: `the ${role} part`, spawnedAt: NOW - 600, endedAt: null,
    ...over,
  };
}

function project(over = {}) {
  return {
    id: 'p1', name: 'Stick', slug: 'stick', kind: 'software', status: 'active', cwd: CWD,
    lead: { role: 'lead', name: 'stick-lead', claudeName: 'stick/lead', sessionId: 'sid-lead' },
    members: [member('api'), member('web'), member('db')],
    manifest: { tag: 'a1b2c3d4e5', rev: 1, sessions: [{ role: 'api' }, { role: 'web' }, { role: 'db' }] },
    createdAt: NOW - 900, updatedAt: NOW - 60, rev: 7, ...over,
  };
}

const ROW_KEYS = ['claudeName', 'claudeNameNative', 'context', 'contextCeiling', 'cwd', 'effort', 'endedAt', 'firstPrompt', 'label', 'mode', 'model', 'name', 'role', 'sessionId', 'spawnedAt'];

// ---- keeping what a drop removes --------------------------------------------

test('a drop keeps each removed member\'s WHOLE row, with when and why, and leaves the rest', () => {
  const p = project();
  const removed = projects.dropMembers(p, (m) => m.role !== 'api', 'gone', NOW);
  assert.deepEqual(removed.map((m) => m.role), ['web', 'db']);
  assert.deepEqual(p.members.map((m) => m.role), ['api'], 'the member that is still there stays');
  assert.equal(p.formerMembers.length, 2);
  for (const row of p.formerMembers) {
    assert.deepEqual(Object.keys(row).sort(), [...ROW_KEYS, 'droppedAt', 'reason'].sort());
    assert.equal(row.droppedAt, NOW);
    assert.equal(row.reason, 'gone');
  }
  const web = p.formerMembers.find((r) => r.role === 'web');
  assert.equal(web.sessionId, 'sid-web', 'the ORIGINAL conversation id is what a reopen resumes');
  assert.equal(web.firstPrompt, 'the web part', 'and the first prompt marks it as one appd launched');
  assert.equal(web.cwd, CWD);
  assert.equal(web.spawnedAt, NOW - 600);
});

test('a record written before formerMembers existed takes a drop like any other', () => {
  const p = project();
  assert.equal('formerMembers' in p, false);
  projects.dropMembers(p, () => true, 'removed', NOW);
  assert.deepEqual(p.members, []);
  assert.deepEqual(p.formerMembers.map((r) => [r.role, r.reason]), [['api', 'removed'], ['web', 'removed'], ['db', 'removed']]);
  // A drop that matches nothing writes nothing new and keeps what is there.
  const q = project({ formerMembers: [{ ...member('old'), droppedAt: NOW - 5, reason: 'gone' }] });
  assert.deepEqual(projects.dropMembers(q, () => false, 'gone', NOW), []);
  assert.deepEqual(q.formerMembers.map((r) => r.role), ['old']);
  assert.equal(q.members.length, 3);
});

test('formerMembers is bounded: the newest 50, oldest out first, in the order they left', () => {
  const p = project({ members: [] });
  for (let i = 0; i < 60; i++) {
    p.members.push(member(`m${i}`));
    projects.dropMembers(p, (m) => m.role === `m${i}`, 'gone', NOW + i);
  }
  assert.equal(projects.MAX_FORMER_MEMBERS, 50);
  assert.equal(p.formerMembers.length, 50);
  assert.equal(p.formerMembers[0].role, 'm10');
  assert.equal(p.formerMembers[49].role, 'm59');
  assert.equal(p.formerMembers[49].droppedAt, NOW + 59);
});

test('a member that was asked to wrap up is recorded as ENDED, whatever removed its row', () => {
  const p = project({ members: [member('api', { endedAt: NOW - 30 }), member('web', { endedAt: NOW - 30 }), member('db')] });
  projects.dropMembers(p, (m) => m.role === 'api', 'gone', NOW);
  projects.dropMembers(p, (m) => m.role === 'web', 'project-ended', NOW);
  projects.dropMembers(p, (m) => m.role === 'db', 'project-ended', NOW);
  assert.deepEqual(p.formerMembers.map((r) => [r.role, r.reason]), [['api', 'ended'], ['web', 'ended'], ['db', 'project-ended']]);
  // The owner's record-only remove and a replacement say what they were.
  const q = project({ members: [member('api', { endedAt: NOW - 30 })] });
  projects.dropMembers(q, () => true, 'removed', NOW);
  assert.equal(q.formerMembers[0].reason, 'removed');
});

test('a hand-edited formerMembers with junk in it loads, and the junk goes at the next drop', () => {
  const p = project({ formerMembers: 'nonsense' });
  projects.dropMembers(p, (m) => m.role === 'db', 'gone', NOW);
  assert.deepEqual(p.formerMembers.map((r) => r.role), ['db']);
  const q = project({ formerMembers: [null, 7, { role: 'x' }, { ...member('old'), droppedAt: NOW - 9, reason: 'gone' }, { role: 'lead', name: 'stick-lead' }] });
  projects.dropMembers(q, (m) => m.role === 'db', 'gone', NOW);
  assert.deepEqual(q.formerMembers.map((r) => r.role), ['old', 'db'], 'a row needs a member role and a tmux name; the lead is never a former member');
});

// ---- the reopen's roster -------------------------------------------------------

test('THE 11-29 SHAPE: every member dropped with the lead gone — the reopen rebuilds each from its row', () => {
  const p = project();
  projects.dropMembers(p, () => true, 'gone', NOW);
  const plan = projects.reopenPlan({ ...p, status: 'archived' });
  assert.deepEqual(plan.members.map((m) => [m.role, m.sessionId]), [['api', 'sid-api'], ['web', 'sid-web'], ['db', 'sid-db']]);
  for (const m of plan.members) assert.deepEqual(Object.keys(m).sort(), ROW_KEYS, 'a member row again: no droppedAt, no reason');
  assert.deepEqual(plan.missing, []);
  assert.deepEqual(plan.left, []);
});

test('an adopted member\'s claudeNameNative survives the drop and the reopen, so the roster reads the same after', () => {
  const p = project({
    members: [
      member('api'),
      member('notes', { name: 'scratch-notes', claudeName: 'notes-by-hand', claudeNameNative: true, firstPrompt: null }),
      member('docs', { name: 'scratch-docs', claudeName: 'stick/docs', claudeNameNative: false, firstPrompt: null }),
    ],
  });
  const before = projects.peerNames(p, { role: 'api' });
  assert.deepEqual(before, [{ role: 'notes', name: 'notes-by-hand' }], 'the label (docs) is left out');
  projects.dropMembers(p, () => true, 'gone', NOW);
  const flags = Object.fromEntries(p.formerMembers.map((r) => [r.role, r.claudeNameNative]));
  assert.deepEqual(flags, { api: null, notes: true, docs: false }, 'a spawned row has none; an adopted one keeps which it is');
  const plan = projects.reopenPlan({ ...p, status: 'archived' });
  assert.deepEqual(Object.fromEntries(plan.members.map((m) => [m.role, m.claudeNameNative])), flags);
  assert.deepEqual(projects.peerNames({ ...p, members: plan.members }, { role: 'api' }), before);
});

test('the NEWEST row of a role wins, and a member still on the record beats any former row', () => {
  const p = project({
    members: [member('db', { sessionId: 'sid-db-now' })],
    formerMembers: [
      { ...member('api', { sessionId: 'sid-api-1' }), droppedAt: NOW - 100, reason: 'gone' },
      { ...member('db', { sessionId: 'sid-db-old' }), droppedAt: NOW - 90, reason: 'gone' },
      { ...member('api', { sessionId: 'sid-api-2' }), droppedAt: NOW - 80, reason: 'gone' },
      { ...member('web', { sessionId: 'sid-web-1' }), droppedAt: NOW - 70, reason: 'gone' },
    ],
  });
  const plan = projects.reopenPlan(p);
  const by = Object.fromEntries(plan.members.map((m) => [m.role, m.sessionId]));
  assert.deepEqual(by, { api: 'sid-api-2', web: 'sid-web-1', db: 'sid-db-now' });
  assert.equal(plan.members.length, 3, 'one row per role, never two');
});

test('a role with nothing recorded is MISSING — named, never invented', () => {
  const p = project({
    members: [],
    manifest: { rev: 2, sessions: [{ role: 'api' }, { role: 'docs' }, { role: 'web' }] },
    formerMembers: [{ ...member('api'), droppedAt: NOW, reason: 'gone' }],
  });
  const plan = projects.reopenPlan(p);
  assert.deepEqual(plan.members.map((m) => m.role), ['api']);
  assert.deepEqual(plan.missing, ['docs', 'web']);
});

test('a member that LEFT on purpose (removed, wound down) does not come back, and is not missing either', () => {
  // A roster change removed `db` (it was asked to wrap up, then dropped); the
  // owner removed `web` from the record; `api` died with the crash. Reopening
  // the project as it was brings back api — not the two that had left it.
  const p = project({
    members: [member('ops', { endedAt: NOW - 50 })],
    manifest: { rev: 3, sessions: [{ role: 'api' }, { role: 'web' }] },
    formerMembers: [
      { ...member('db'), droppedAt: NOW - 400, reason: 'gone' },
      { ...member('db', { endedAt: NOW - 300 }), droppedAt: NOW - 200, reason: 'ended' },
      { ...member('web'), droppedAt: NOW - 100, reason: 'removed' },
      { ...member('api'), droppedAt: NOW - 10, reason: 'gone' },
    ],
  });
  const plan = projects.reopenPlan(p);
  assert.deepEqual(plan.members.map((m) => m.role), ['api']);
  assert.deepEqual(plan.missing, []);
  assert.deepEqual([...plan.left].sort(), ['db', 'ops', 'web']);
  // A member that came back after it left is the newest row again, and comes back.
  p.formerMembers.push({ ...member('web', { sessionId: 'sid-web-2' }), droppedAt: NOW - 5, reason: 'gone' });
  const again = projects.reopenPlan(p);
  assert.deepEqual(again.members.map((m) => [m.role, m.sessionId]), [['api', 'sid-api'], ['web', 'sid-web-2']]);
});

test('a project ended by the owner comes back whole: project-ended is not leaving', () => {
  const p = project();
  projects.dropMembers(p, () => true, 'project-ended', NOW);
  const plan = projects.reopenPlan(p);
  assert.deepEqual(plan.members.map((m) => m.role), ['api', 'web', 'db']);
  assert.deepEqual(plan.left, []);
});

test('a record from before this change: no formerMembers, no members — every member role is missing', () => {
  const p = project({ status: 'archived', members: [], endedReason: 'the lead session is gone' });
  delete p.formerMembers;
  const plan = projects.reopenPlan(p);
  assert.deepEqual(plan.members, []);
  assert.deepEqual(plan.missing, ['api', 'web', 'db']);
});

test('the lead is never rebuilt from formerMembers, and the roster stays within the member limit', () => {
  const former = [{ role: 'lead', name: 'stick-lead', claudeName: 'stick/lead', sessionId: 'x', droppedAt: NOW, reason: 'gone' }];
  for (let i = 0; i < 15; i++) former.push({ ...member(`r${i}`), droppedAt: NOW - 100 + i, reason: 'gone' });
  const plan = projects.reopenPlan(project({ members: [], manifest: { rev: 1, sessions: [] }, formerMembers: former }));
  assert.ok(!plan.members.some((m) => m.role === 'lead'));
  assert.equal(plan.members.length, projects.MAX_MEMBERS);
  // The most recently dropped are the ones kept.
  assert.deepEqual(plan.members.map((m) => m.role), Array.from({ length: 12 }, (_, i) => `r${i + 3}`));
  assert.deepEqual(plan.overflow, ['r0', 'r1', 'r2']);
});

test('the generic transition table is unchanged: archived is left only through the reopen path', () => {
  assert.deepEqual(projects.TRANSITIONS.archived, []);
  assert.match(projects.transitionProblem('archived', 'active'), /cannot become active/);
});
