'use strict';
// A LEAD'S PROPOSAL NEVER SPAWNS A DUPLICATE OF A MEMBER ALREADY RUNNING — the
// pure half (lib/projects.js). The daemon half is routes-projects-adopted.test.js.
//
// The case this was written for: three running sessions were adopted into a new
// project, the lead (told the roster was complete) still wrote a block whose
// roles were named after those same sessions, and Spawn made three new sessions
// duplicating lanes that were already members. A proposed role whose role,
// intended session name or description names a running member's tmux name, peer
// name or role is refused for that role, and says which member it duplicates.

const { test } = require('node:test');
const assert = require('node:assert');
const projectsLib = require('../lib/projects');

const SLUG = 'rel1';
const member = (role, name, claudeName = `${SLUG}/${role}`, extra = {}) => ({
  role, name, claudeName, firstPrompt: null, spawnedAt: 1, ...extra,
});
const session = (role, firstPrompt = 'write the user guide for the vault') => ({
  role, firstPrompt, cwd: null, model: null, effort: null, mode: null, context: null,
});
const projectOf = (members) => ({
  id: '00000000-0000-4000-8000-000000000001',
  slug: SLUG,
  status: 'active',
  lead: { role: 'lead', name: `${SLUG}-lead`, claudeName: `${SLUG}/lead` },
  members,
  manifest: { rev: 0, tag: 'x', sessions: [] },
});
// The reported roster: three running sessions adopted under new roles.
const reported = () => projectOf([
  member('iphone-merge', 'appstores', 'appstores'),
  member('hunt-wording', 'appstores2', 'appstores2'),
  member('release', 'andvari-release', 'andvari-release'),
]);

test('a role named after a running member\'s TMUX name is a duplicate, and says which member', () => {
  const p = projectOf([member('iphone-merge', 'appstores', `${SLUG}/iphone-merge`)]);
  const d = projectsLib.duplicateOf(p, session('appstores'));
  assert.ok(d, 'role "appstores" names the running session appstores');
  assert.equal(d.role, 'appstores');
  assert.equal(d.name, 'appstores');
  assert.equal(d.memberRole, 'iphone-merge');
  assert.match(d.reason, /appstores/);
});

test('a role named after a running member\'s PEER name (claudeName) is a duplicate', () => {
  const p = projectOf([member('hunt-wording', 'tmux-hw', 'appstores2')]);
  const d = projectsLib.duplicateOf(p, session('appstores2'));
  assert.ok(d);
  assert.equal(d.member, 'appstores2');
  assert.equal(d.memberRole, 'hunt-wording');
});

test('a role equal to a running member\'s ROLE is a duplicate (the first-spawn reading)', () => {
  const p = projectOf([member('hunt-wording', 'appstores2', 'appstores2')]);
  assert.ok(projectsLib.duplicateOf(p, session('hunt-wording')));
});

test('a role whose INTENDED session name is a running member\'s is a duplicate', () => {
  // A member re-adopted under another role keeps the tmux name its first role gave it.
  const p = projectOf([member('qa', `${SLUG}-ops`, `${SLUG}/qa`)]);
  const d = projectsLib.duplicateOf(p, session('ops'));
  assert.ok(d, `role ops would be ${SLUG}-ops, which is running`);
  assert.equal(d.name, `${SLUG}-ops`);
});

test('a DESCRIPTION naming a running member is a NOTE, never a refusal — case and punctuation variants too', () => {
  const p = projectOf([member('release', 'andvari-release', 'andvari-release')]);
  for (const text of [
    'Continue andvari-release from where it stopped',
    'Continue the Andvari Release lane',
    'continue ANDVARI_RELEASE',
    'continue (andvari.release)',
  ]) {
    assert.equal(projectsLib.duplicateOf(p, session('shipper', text)), null, `"${text}" only mentions andvari-release`);
    const n = projectsLib.mentionOf(p, session('shipper', text));
    assert.ok(n, `"${text}" names andvari-release`);
    assert.deepEqual(n.members, ['andvari-release']);
    assert.equal(n.note, 'mentions andvari-release, already running');
  }
  // By the member's role, a two-word one written with a space.
  const q = projectOf([member('hunt-wording', 'appstores2', 'appstores2')]);
  assert.ok(projectsLib.mentionOf(q, session('words', 'Take over Hunt Wording from here')));
  // By the member's peer name.
  const r = projectOf([member('iphone-merge', 'lane-a', `${SLUG}/iphone-merge`)]);
  assert.ok(projectsLib.mentionOf(r, session('merger', `do what ${SLUG}/iphone-merge does`)));
  // Two members, one note; a name made only of digits is never a mention.
  const two = projectOf([member('a', 'appstores', 'appstores'), member('b', 'appstores2', 'appstores2'), member('c', '0', `${SLUG}/c`)]);
  assert.equal(projectsLib.mentionOf(two, session('qa', 'test what appstores and appstores2 land in 1.0.0')).note,
    'mentions appstores and appstores2, already running');
});

test('a block whose new roles mention running members: every role on the card, each mention a note, in the token', () => {
  const p = reported();
  const block = { type: 'software', scope: 's', summary: 'two more', sessions: [
    session('qa', 'Test every build that iphone-merge lands.'), session('translations', 'German strings.')] };
  const pc = projectsLib.pendingChangeFor(p, block, 1);
  assert.deepEqual(pc.added.map((a) => a.role), ['qa', 'translations']);
  assert.deepEqual(pc.duplicates, []);
  assert.deepEqual(pc.mentions, [{ role: 'qa', members: ['appstores'], note: 'mentions appstores, already running' }]);
  assert.deepEqual(projectsLib.pendingChangeRow(pc).mentions, pc.mentions);
  assert.equal(pc.token, projectsLib.changeToken(pc));
  assert.notEqual(pc.token, projectsLib.changeToken({ ...pc, mentions: [] }), 'the note is part of what the card shows');
  const plain = projectsLib.pendingChangeFor(p, { ...block, sessions: [block.sessions[1]] }, 1);
  assert.equal(plain.mentions, undefined, 'no mention, no field: the change spells as before');
});

test('a waiting change judged again keeps the lead\'s removals: a newcomer is never one, an ended member frees its role', () => {
  const p = projectOf([member('merge', 'wf-a', 'wf-a')]);
  const block = { type: 'software', scope: 's', summary: null, sessions: [session('merge'), session('ship', 'pack it')] };
  const pc = projectsLib.pendingChangeFor(p, block, 1);
  // A member adopted after the block: not a removal, and the token is unchanged (nothing it shows moved).
  p.members.push(member('helper', 'wf-helper', 'wf-helper'));
  const again = projectsLib.redrawChange(p, pc);
  assert.deepEqual(again.removed, []);
  assert.deepEqual(again.added.map((a) => a.role), ['ship']);
  assert.equal(again.token, pc.token);
  // A newcomer the block's new role names: refused, and the token moves.
  p.members.push(member('packer', 'ship', 'ship'));
  const clash = projectsLib.redrawChange(p, pc);
  assert.deepEqual(clash.duplicates.map((d) => d.role), ['ship']);
  assert.deepEqual(clash.removed, []);
  assert.notEqual(clash.token, pc.token);
  // That member ends: its role is offered again, in the block's order, with the block's words.
  p.members[2].endedAt = 9;
  const freed = projectsLib.redrawChange(p, clash);
  assert.deepEqual(freed.duplicates, []);
  assert.deepEqual(freed.added, pc.added);
  assert.equal(freed.token, pc.token);
});

test('a genuinely new role is not a duplicate; the lead and a member winding down are never matched', () => {
  const p = reported();
  assert.equal(projectsLib.duplicateOf(p, session('docs')), null);
  // Words that merely CONTAIN a name are not the name.
  assert.equal(projectsLib.duplicateOf(p, session('docs', 'the appstoresque page')), null);
  assert.equal(projectsLib.duplicateOf(p, session('docs', `report to ${SLUG}-lead and ${SLUG}/lead`)), null,
    'the lead is not a member, so naming it is not a duplicate');
  const ended = projectOf([member('release', 'andvari-release', 'andvari-release', { endedAt: 5 })]);
  assert.equal(projectsLib.duplicateOf(ended, session('andvari-release')), null,
    'a member asked to wrap up is not running on; its replacement is legitimate');
});

test('the reported block: every role is refused, NOTHING is removed, and there is nothing to approve', () => {
  const p = reported();
  const manifest = {
    type: 'software', scope: null, summary: 'the release cluster',
    sessions: [
      session('appstores', 'Keep merging the iPhone lane'),
      session('appstores2', 'Hunt the wording'),
      session('andvari-release', 'Cut the release'),
    ],
  };
  const pc = projectsLib.pendingChangeFor(p, manifest, 100);
  assert.ok(pc, 'the block becomes a roster change the card can show');
  assert.deepEqual(pc.added, []);
  assert.deepEqual(pc.removed, [], 'a running member the block names under another name is not asked to wrap up');
  assert.deepEqual(pc.duplicates.map((d) => [d.role, d.name, d.memberRole]), [
    ['appstores', 'appstores', 'iphone-merge'],
    ['appstores2', 'appstores2', 'hunt-wording'],
    ['andvari-release', 'andvari-release', 'release'],
  ]);
  assert.match(pc.problem || '', /nothing/i, 'Approve has nothing to do, and says so');
  const row = projectsLib.pendingChangeRow(pc);
  assert.equal(row.duplicates.length, 3, 'the wire row carries the refusals');
  assert.match(row.duplicates[0].reason, /appstores/);
});

test('a new role beside clashing ones is still added; the token covers the refusals', () => {
  const p = reported();
  const manifest = {
    type: 'software', scope: null, summary: 'one more',
    sessions: [session('appstores', 'Keep merging'), session('docs', 'write the user guide for the vault')],
  };
  const pc = projectsLib.pendingChangeFor(p, manifest, 100);
  assert.deepEqual(pc.added.map((a) => a.role), ['docs']);
  assert.deepEqual(pc.duplicates.map((d) => d.role), ['appstores']);
  assert.deepEqual(pc.removed.map((r) => r.role), ['hunt-wording', 'release'],
    'only the member the refused role names is kept; the others the block left out are still removals');
  assert.equal(pc.problem, null);
  assert.equal(pc.token, projectsLib.changeToken(pc));
  assert.notEqual(pc.token, projectsLib.changeToken({ ...pc, duplicates: [] }),
    'a card drawn without the refusals cannot approve the change that has them');
  // A change with no refusals tokens exactly as before this rule.
  const plain = projectsLib.pendingChangeFor(projectOf([]), { summary: 's', sessions: [session('docs')] }, 100);
  assert.deepEqual(plain.duplicates, []);
  assert.equal(plain.token, projectsLib.changeToken({
    added: plain.added, removed: plain.removed, changed: plain.changed, summary: plain.summary,
  }));
});
