'use strict';
// An ADOPTED project member comes back from a restore with its project's context
// ceiling too (G5 step 1, fix round 1).
//
// appd did not launch an adopted member, so it has no persona and no first prompt
// for it, and a restore brings it back on the plain resume. A resumed conversation
// does not keep `--autocompact`, so that resume carries the ceiling as every other
// project launch does: under the same version gate, recorded once the launch has
// happened. A plain session, and an adopted member of a project written before the
// field existed, are resumed exactly as before.
//
// The figure of that member is then a share of the ceiling, and stops being one
// the moment the member leaves the project: the ceiling lookup behind `/screen`
// and `GET /context` is memoised, and every project write must clear the memo.
// SAFETY: see test/lost-restore-harness.js (stand-in claude, private tmux socket).
// Run: node --test test/lost-restore-adopted-ceiling.test.js

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL } = require('./lost-restore-harness');

const SOCK = `huginn-lostadopt-${process.pid}`;
const PFX = `la${process.pid}`;
const ACT_MS = 30_000;
const NEW_SLUG = `${PFX}n`;      // a project with a ceiling on its record
const OLD_SLUG = `${PFX}o`;      // a project written before the field existed
const PLAIN = `${PFX}-plain`;
const HAND = `${PFX}-byhand`;    // adopted into NEW_SLUG as `notes`
const OLD_HAND = `${PFX}-oldhand`; // adopted into OLD_SLUG as `notes`
const NAMES = [PLAIN, `${NEW_SLUG}-lead`, HAND, `${OLD_SLUG}-lead`, OLD_HAND];
const uuid = () => crypto.randomUUID();
const nowS = () => Math.floor(Date.now() / 1000);

let h, d, ids, newId, oldId;

const projectFile = (id) => path.join(h.dataDir, 'projects', `${id}.json`);
const readRecord = (id) => JSON.parse(fs.readFileSync(projectFile(id), 'utf8'));
const patchRecord = (id, fn) => {
  const rec = readRecord(id);
  fn(rec);
  fs.writeFileSync(projectFile(id), JSON.stringify(rec, null, 2));
};
const argsOf = (calls, id) => {
  const hits = calls.filter((c) => c.args.split(' ').includes(id));
  assert.equal(hits.length, 1, `one start resumes ${id}: ${JSON.stringify(calls)}`);
  return hits[0].args;
};
const unmarked = (names) => names.every((n) => { const r = h.registry()[n]; return r && r.restoredAt > 0 && !h.marked(r); });

/** The context a status line reported, `used` tokens on a 1M window. */
function writeStatus(name, used) {
  const dir = path.join(h.stateDir, '.status');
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

/** A member the owner adopted: recorded under the name Claude Code knows it by, with no first prompt. */
function adopted(rec, name) {
  rec.members[0] = { ...rec.members[0], name, claudeName: 'notes-by-hand', firstPrompt: null };
}

before(async () => {
  h = harness('lostadopt', SOCK, { claudeVersion: '2.1.322' });
  ids = { plain: uuid(), newLead: uuid(), hand: uuid(), oldLead: uuid(), oldHand: uuid() };
  const now = nowS();
  const rows = [[PLAIN, ids.plain], [`${NEW_SLUG}-lead`, ids.newLead], [HAND, ids.hand], [`${OLD_SLUG}-lead`, ids.oldLead], [OLD_HAND, ids.oldHand]];
  h.seedRegistry(rows.map(([name, id], i) => ({ name, createdAt: now - 500 + 100 * i, claudeSessionId: id, cwd: h.tmp, updatedAt: now - 60 })));
  rows.forEach(([, id], i) => h.transcript(id, h.tmp, 2000 + 100 * i));
  newId = h.seedProject({ slug: NEW_SLUG, lead: `${NEW_SLUG}-lead`, leadId: ids.newLead, member: { role: 'notes', name: HAND, sessionId: ids.hand, firstPrompt: null } });
  patchRecord(newId, (r) => { r.contextWindow = 400000; adopted(r, HAND); });
  oldId = h.seedProject({ slug: OLD_SLUG, lead: `${OLD_SLUG}-lead`, leadId: ids.oldLead, member: { role: 'notes', name: OLD_HAND, sessionId: ids.oldHand, firstPrompt: null } });
  patchRecord(oldId, (r) => { adopted(r, OLD_HAND); });
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of NAMES) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot();
});

after(async () => { if (h) await h.cleanup(); });

test('the restore after a lost server resumes an adopted member with its project\'s ceiling; a plain session and an old project\'s adopted member as before', async () => {
  const X = h.serverNow();
  await h.until(() => NAMES.every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'every session recorded in its server');
  h.killServer({ unit: 'failed' });
  h.startServer();
  await h.until(() => h.claudeCalls().length >= 5, ACT_MS, 'all five started again');
  const calls = await h.settledCalls();
  assert.equal(calls.length, 5, JSON.stringify(calls));
  await h.until(() => unmarked(NAMES), ACT_MS, 'every row restored and unmarked');

  // The plain resume plus the ceiling: no persona; the name is the one the member is known by in Claude Code (D13: every launch passes --name).
  assert.equal(argsOf(calls, ids.hand), `--resume ${ids.hand} --autocompact 400000 --name notes-by-hand`);
  assert.match(argsOf(calls, ids.newLead), / --autocompact 400000 /, 'the lead, as before');
  // A plain session, and every session of a project with no contextWindow: exactly as before.
  assert.equal(argsOf(calls, ids.plain), `--resume ${ids.plain} --name ${PLAIN}`);
  assert.equal(argsOf(calls, ids.oldHand), `--resume ${ids.oldHand} --name notes-by-hand`);
  assert.doesNotMatch(argsOf(calls, ids.oldLead), /--autocompact/);

  await h.until(() => readRecord(newId).members[0].contextCeiling === 400000, ACT_MS, 'the adopted member\'s ceiling recorded');
  const old = readRecord(oldId);
  assert.equal(old.members[0].contextCeiling ?? null, null);
  assert.equal(old.rev, 1, 'a restore that changed nothing writes nothing');
});

test('the adopted member\'s figure divides by that ceiling, and stops at once when it leaves the project', async () => {
  writeStatus(HAND, 100_000);
  const before = await d.api(`/v1/sessions/${HAND}/context`);
  assert.equal(before.status, 200, JSON.stringify(before.body));
  assert.equal(before.body.context.windowSource, 'ceiling', JSON.stringify(before.body.context));
  assert.equal(before.body.context.percent, 25);
  // A record-only drop (the session keeps running), read again at once: inside any memo's life.
  const drop = await d.api(`/v1/projects/${newId}/members/notes`, { method: 'DELETE' });
  assert.equal(drop.status, 200, JSON.stringify(drop.body));
  const now = await d.api(`/v1/sessions/${HAND}/context`);
  assert.equal(now.status, 200, JSON.stringify(now.body));
  assert.equal(now.body.context.windowSource, 'model', `a session outside every project has no ceiling: ${JSON.stringify(now.body.context)}`);
  assert.equal(now.body.context.percent, 10);
});
