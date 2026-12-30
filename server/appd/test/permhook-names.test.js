'use strict';
// lib/permhook.js after a rename: the hooks of the old name find their way, and a new session that takes that name has its own.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const permhook = require('../lib/permhook');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'permhook-names-'));
test.after(() => fs.rmSync(dir, { recursive: true, force: true }));
const alive = () => true;
let n = 0;
const park = (name, sessionId, ts, more = {}) => {
  const id = `${ts}${String(n++).padStart(6, '0')}-7`;
  fs.mkdirSync(permhook.permDir(dir, name), { recursive: true });
  fs.writeFileSync(path.join(permhook.permDir(dir, name), `${id}.json`), JSON.stringify({ v: 1, id, pid: 7, sessionId, tool: 'Bash', input: { command: 'x' }, ts, ...more }));
  return id;
};
const ids = (name) => permhook.liveRequests(dir, name, { alive }).map((r) => r.id);

test('a new session of the old name: seen under it, and in a folder of its own once the old hooks are gone', () => {
  const now = Date.now();
  const old = park('one', 'first', now - 5000);
  permhook.moveRequests(dir, 'one', 'two');
  assert.deepEqual(permhook.names(dir), ['two'], 'the link alone is nobody');
  fs.writeFileSync(path.join(dir, 'one'), '{}');
  const mine = park('one', 'second', now + 5000);
  assert.deepEqual(permhook.names(dir).sort(), ['one', 'two']);
  const of = (name, sid) => permhook.ofSession(permhook.liveRequests(dir, name, { alive }), sid).map((r) => r.id);
  assert.deepEqual([of('one', 'second'), of('two', 'first')], [[mine], [old]]);
  const sessionOf = () => 'second';
  permhook.sweepLinks(dir, { alive, sessionOf });
  assert.ok(fs.lstatSync(permhook.permDir(dir, 'one')).isSymbolicLink(), 'the first one\'s hook waits by it still');
  permhook.drop(dir, 'two', old);
  permhook.sweepLinks(dir, { alive, sessionOf });
  assert.ok(fs.lstatSync(permhook.permDir(dir, 'one')).isDirectory() && !fs.lstatSync(permhook.permDir(dir, 'one')).isSymbolicLink());
  assert.deepEqual([ids('one'), ids('two')], [[mine], []]);
  permhook.sweepLinks(dir, { alive, sessionOf });
  assert.deepEqual(ids('one'), [mine], 'twice is once');
});

test('without a new session the link just goes', () => {
  const id = park('three', 'a', Date.now() - 5000);
  permhook.moveRequests(dir, 'three', 'four');
  permhook.drop(dir, 'four', id);
  permhook.sweepLinks(dir, { alive, sessionOf: () => null });
  assert.equal(fs.existsSync(permhook.permDir(dir, 'three')), false);
  assert.equal(permhook.names(dir).includes('four'), true);
});
