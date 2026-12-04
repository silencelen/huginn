'use strict';
// registryAdd stamps a freshly launched session with the tmux server last seen,
// so a session launched less than one reconcile before its server dies is
// judged LOST with that server (kept for restore), never pruned by the old rule
// for rows with no server. That is exactly the session a restore during a crash
// has just brought back.

const { test } = require('node:test');
const assert = require('node:assert');
const sessreg = require('../lib/session-registry');
const { lift } = require('./lift-appd');

function box(seen, initial = {}) {
  let reg = JSON.parse(JSON.stringify(initial));
  const logs = [];
  const b = lift(['registryAdd'], {
    sessreg,
    recentEnds: sessreg.endMemory(),   // a launch forgets the name's end note
    loadRegistry: () => JSON.parse(JSON.stringify(reg)),
    saveRegistry: (s) => { reg = JSON.parse(JSON.stringify(s)); },
    log: (l) => logs.push(l),
  }, `let tmuxServerSeen = ${JSON.stringify(seen)};`);
  return { b, reg: () => reg, logs };
}

test('a new row is stamped with the server last seen', () => {
  const { b, reg } = box({ pid: 4100, start: 1796000000 });
  b.registryAdd('fresh', { cwd: '/w' });
  const r = reg().fresh;
  assert.strictEqual(r.serverPid, 4100);
  assert.strictEqual(r.serverStart, 1796000000);
  assert.strictEqual(r.cwd, '/w');
});

test('no server seen yet: no stamp (the next reconcile stamps it)', () => {
  const { b, reg } = box(null);
  b.registryAdd('fresh', {});
  assert.strictEqual(reg().fresh.serverPid, undefined);
});

test('a lost row launched again: marks cleared, stamped with the current server, not the dead one', () => {
  const { b, reg, logs } = box({ pid: 5200, start: 1796100000 }, {
    back: { name: 'back', createdAt: 1, claudeSessionId: null, cwd: null, serverPid: 4100, serverStart: 1796000000,
      lostAt: 1796050000, lostServer: { pid: 4100, start: 1796000000 } },
  });
  b.registryAdd('back', {});
  const r = reg().back;
  assert.strictEqual(r.lostAt, undefined);
  assert.strictEqual(r.lostServer, undefined);
  assert.strictEqual(r.serverPid, 5200);
  assert.strictEqual(r.serverStart, 1796100000);
  assert.ok(logs.some((l) => /back runs again/.test(l)));
});

test('a live row keeps the server it was stamped with by the listing', () => {
  const { b, reg } = box({ pid: 5200, start: 1796100000 }, {
    live: { name: 'live', createdAt: 1, claudeSessionId: null, cwd: null, serverPid: 4100, serverStart: 1796000000 },
  });
  b.registryAdd('live', { restoredAt: 7 });
  assert.strictEqual(reg().live.serverPid, 4100, 'only a row with no server is stamped here');
});

test('stamped at launch, then the server dies before any listing: the next server finds it lost, not ended', () => {
  const { b, reg } = box({ pid: 4100, start: 1796000000 });
  b.registryAdd('young', {});
  const v = sessreg.endedVerdict({ gone: true, why: "can't find session: young" }, { pid: 6300, start: 1796200000 }, reg().young);
  assert.strictEqual(v.gone, null);
  assert.strictEqual(v.lost, true);
});
