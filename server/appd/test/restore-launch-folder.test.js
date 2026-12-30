'use strict';
// A session comes back in the folder it was STARTED in, not in the one it last
// worked in (#93). Claude Code keeps a conversation under the folder it was
// launched from, so a relaunch from a subfolder is another launch folder, and
// the transcript path its hook then names does not exist.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const seedstate = require('../lib/seedstate.js');
const sessreg = require('../lib/session-registry.js');

const ID = '11111111-2222-4333-8444-555555555555';
const under = (slug) => `/home/alex/.claude/projects/${slug}/${ID}.jsonl`;
const find = (o) => seedstate.launchFolder({ isDir: () => true, ...o });

test('the folder the transcript lives under, found from where the session works now', () => {
  assert.equal(find({ transcript: under('-srv-site'), cwd: '/srv/site/backups/recovered' }), '/srv/site');
  assert.equal(find({ transcript: under('-srv-site'), cwd: '/srv/site' }), '/srv/site');
  assert.equal(find({ transcript: under('-srv--site-v2'), cwd: '/srv/.site_v2/a' }), '/srv/.site_v2', 'every other sign is a dash there');
  assert.equal(find({ transcript: under('-'), cwd: '/etc' }), '/');
});

test('what was recorded at the launch goes first, but only while the transcript is under it', () => {
  assert.equal(find({ transcript: under('-srv-a-b'), recorded: '/srv/a-b', cwd: '/srv/a/b/c' }), '/srv/a-b', 'two folders with one key: the recorded one');
  // Claude was ended and started again elsewhere, by hand, in the same session.
  assert.equal(find({ transcript: under('-srv-other'), recorded: '/srv/site', cwd: '/srv/other/x' }), '/srv/other');
});

test('a session that left its folder altogether: the folders its transcript names', () => {
  assert.equal(find({ transcript: under('-srv-site'), cwd: '/tmp/x', seen: ['/srv/site/deep', '/srv/site'] }), '/srv/site');
  assert.deepEqual(seedstate.cwdsIn([
    '{"type":"summary"}', 'not json', '{"type":"user","cwd":"/srv/site"}', '{"type":"user","cwd":"/srv/site"}', '{"cwd":7}',
    '{"type":"user","cwd":"/srv/site/deep"}', '{"type":"user","cwd":"/srv/cu',
  ].join('\n')), ['/srv/site', '/srv/site/deep']);
});

test('nothing matches, or the folder is gone', () => {
  const gone = (...d) => ({ isDir: (p) => !d.includes(p) });
  assert.equal(seedstate.launchFolder({ transcript: under('-srv-site'), recorded: '/srv/site', cwd: '/srv/site/a', ...gone('/srv/site', '/srv/site/a') }), null);
  assert.equal(find({ transcript: null, recorded: '/srv/site', cwd: '/srv/site/a' }), null, 'no transcript says nothing');
  assert.equal(find({ transcript: under('-srv-site') }), null);
  assert.equal(find({ transcript: 'x', cwd: 'relative' }), null);
  assert.equal(find({}), null);
  // A very long path: Claude Code cuts its key, which then fits a folder and all in it.
  const long = `/srv/${'a'.repeat(260)}`;
  assert.equal(find({ transcript: under(`${long.replace(/\//g, '-').slice(0, 200)}-1x2y3z`), cwd: `${long}/b` }), null);
});

test('the registry keeps the launch folder once it is known', () => {
  const now = 1_800_000_000;
  const row = (cwd, slug) => [{ name: 'a', createdAt: now, claudeSessionId: ID, cwd, transcript: slug && under(slug) }];
  let reg = sessreg.mergeLive({}, row('/srv/site/a', '-srv-site'), now);
  assert.equal(reg.a.launchCwd, '/srv/site');
  reg = sessreg.mergeLive(reg, row('/srv/site/b', null), now + 60);
  assert.equal(reg.a.launchCwd, '/srv/site');
  assert.equal(reg.a.cwd, '/srv/site/b', 'the working folder still moves');
  reg = sessreg.mergeLive(reg, row('/srv/site/b', '-srv-site-b'), now + 120);
  assert.equal(reg.a.launchCwd, '/srv/site', 'once');
  const old = sessreg.mergeLive({}, [{ name: 'b', createdAt: now, cwd: '/w' }], now);
  assert.ok(!('launchCwd' in old.b), 'not known, not written');
});
