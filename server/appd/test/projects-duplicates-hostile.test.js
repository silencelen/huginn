'use strict';
// HOSTILE CHECK of "a proposal never spawns a duplicate of a running member"
// (lib/projects.js duplicateOf / pendingChangeFor) — the pure half. The daemon
// half is routes-projects-adopted-hostile.test.js.
//
// Over-refusal: a NEW role whose description only mentions a running peer is
// refused, and so is every description that happens to contain a short or
// common member name. Under-refusal: a role that IS a running member's name
// with a suffix or a prefix is not refused at all, while the same name in a
// description is.

const { test } = require('node:test');
const assert = require('node:assert');
const projectsLib = require('../lib/projects');

const S = (role, firstPrompt) => ({ role, firstPrompt, cwd: null });

/** The reported project: three running lanes adopted under roles of their own. */
function reported() {
  return {
    slug: 'andvari-1-0-0',
    manifest: { rev: 1 },
    members: [
      { role: 'iphone-merge', name: 'appstores', claudeName: 'appstores' },
      { role: 'hunt-wording', name: 'appstores2', claudeName: 'appstores2' },
      { role: 'release', name: 'andvari-release', claudeName: 'andvari-release' },
    ],
  };
}

/** Every session the pure rule refuses, as `role -> reason`. */
function refusedOf(project, sessions) {
  const out = {};
  for (const s of sessions) {
    const d = projectsLib.duplicateOf(project, s);
    if (d) out[s.role] = d.reason;
  }
  return out;
}

const NEW_ROLES = [
  S('docs', 'Write the user guide for the vault. Check every fact with release before each cut.'),
  S('store-listing', 'Prepare the store listing text for the andvari release.'),
  S('qa', 'Test every build that iphone-merge lands and report what breaks to the lead.'),
  S('wording-check', 'Review what hunt-wording wrote and flag anything that reads wrong.'),
  S('translations', 'Translate the app strings into German.'),
];

test('OVER-REFUSAL: a realistic block of five NEW roles that name their peers loses four of them', () => {
  const refused = refusedOf(reported(), NEW_ROLES);
  assert.deepEqual(refused, {},
    `${Object.keys(refused).length} of ${NEW_ROLES.length} genuinely new roles were refused as duplicates: `
    + JSON.stringify(refused, null, 1));
});

test('OVER-REFUSAL: the same block restating the running roster keeps every new role on the card', () => {
  // The lead's normal roster change: the three running members by their roles
  // (re-stated, so "changed" at most), plus five new roles that coordinate with them.
  const block = {
    type: 'software', scope: 'the 1.0.0 release', summary: 'five more lanes',
    sessions: [
      S('iphone-merge', 'Keep merging the iPhone lane'),
      S('hunt-wording', 'Keep hunting the wording'),
      S('release', 'Cut the release'),
      ...NEW_ROLES,
    ],
  };
  const pc = projectsLib.pendingChangeFor(reported(), block, 1_700_000_000);
  assert.deepEqual((pc.duplicates || []).map((d) => d.role), [],
    `refused as duplicates: ${(pc.duplicates || []).map((d) => `${d.role} (${d.reason})`).join('; ')}`);
  assert.deepEqual(pc.added.map((a) => a.role), NEW_ROLES.map((s) => s.role));
});

test('OVER-REFUSAL: a short or common member name refuses any description holding that word', () => {
  // A default-numbered tmux session ("0") adopted as a member, and a spawned
  // member whose role is a common word.
  const project = {
    slug: 'vault',
    manifest: { rev: 1 },
    members: [
      { role: 'spare', name: '0', claudeName: 'vault/spare' },
      { role: 'web', name: 'vault-web', claudeName: 'vault/web' },
    ],
  };
  const refused = refusedOf(project, [
    S('notes', 'Write the 1.0.0 release notes.'),
    S('api', 'Serve the JSON that the web client reads.'),
  ]);
  assert.deepEqual(refused, {}, `refused: ${JSON.stringify(refused, null, 1)}`);
});

test('UNDER-REFUSAL: a role that is a running member\'s name with a suffix or a prefix is not refused', () => {
  const neutral = 'Keep the lane moving.';
  const missed = [];
  for (const role of ['appstores-2', 'new-appstores', 'appstores-lane', 'appstores-merge']) {
    if (!projectsLib.duplicateOf(reported(), S(role, neutral))) missed.push(`${role} (vs session appstores)`);
  }
  // appstores2 spelled with the digit apart: the punctuation variant the rule
  // claims to fold (andvari-release == andvari release) but does not here.
  if (!projectsLib.duplicateOf(reported(), S('appstores-2', 'Hunt the wording.'))) {
    missed.push('appstores-2 (vs session appstores2)');
  }
  // The member's name minus the project's own word: andvari-release adopted as
  // `rel` into project andvari-1-0-0, and the lead proposes `release`.
  const rel = { slug: 'andvari-1-0-0', manifest: { rev: 1 }, members: [{ role: 'rel', name: 'andvari-release', claudeName: 'andvari-1-0-0/rel' }] };
  if (!projectsLib.duplicateOf(rel, S('release', 'Cut the build and ship it.'))) missed.push('release (vs session andvari-release)');
  assert.deepEqual(missed, [], `not refused, though each names a running member: ${missed.join('; ')}`);
});

test('UNDER-REFUSAL is asymmetric: the description refuses what the role lets through', () => {
  // The same words, once as the role and once in the description.
  const asDescription = projectsLib.duplicateOf(reported(), S('helper', 'Run appstores-2 beside the first one.'));
  const asRole = projectsLib.duplicateOf(reported(), S('appstores-2', 'Run beside the first one.'));
  // The rule changed (owner, 12-05): a description that names a member is a NOTE on the card, never a refusal;
  // only the role or its session name refuses. Both sides of the old asymmetry are now judged on purpose.
  assert.ok(!asDescription, 'a description naming appstores is not refused');
  assert.ok(projectsLib.mentionOf(reported(), S('helper', 'Run appstores-2 beside the first one.')), 'it is noted on the card');
  assert.ok(asRole, 'the ROLE appstores-2 is refused');
});

test('GUARD: case and punctuation in a description are noted, and a clash only by claudeName is refused', () => {
  // A description mention is a note, not a refusal (owner, 12-05); case and punctuation still fold.
  assert.ok(projectsLib.mentionOf(reported(), S('continue', 'Continue the ANDVARI.RELEASE lane')));
  assert.ok(projectsLib.mentionOf(reported(), S('continue', 'continue the Andvari Release lane')));
  assert.equal(projectsLib.duplicateOf(reported(), S('continue', 'continue the Andvari Release lane')), null);
  const byPeer = { slug: 'p', manifest: { rev: 1 }, members: [{ role: 'merge', name: 's-17', claudeName: 'iphone-lane' }] };
  const d = projectsLib.duplicateOf(byPeer, S('iphone-lane', 'Merge the phone builds.'));
  assert.ok(d, 'a role named after a member\'s peer name is refused');
  assert.match(d.reason, /iphone-lane/);
});

test('GUARD: a winding-down member and the lead are never matched', () => {
  const p = reported();
  p.members[2].endedAt = 1_700_000_000;
  assert.equal(projectsLib.duplicateOf(p, S('andvari-release', 'Cut the release')), null);
  const withLead = { slug: 'x', manifest: { rev: 1 }, members: [{ role: 'lead', name: 'x-lead', claudeName: 'x/lead' }] };
  assert.equal(projectsLib.duplicateOf(withLead, S('helper', 'Ask x-lead before merging.')), null);
});
