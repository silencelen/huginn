'use strict';
// A dead registry row left over from an older boot must never shadow the live
// row that carries the same sessionId (Claude Code never cleans such rows).
const { test } = require('node:test');
const assert = require('node:assert');
const projects = require('../lib/projects');

const SID = '6f0f7d85-a883-4d93-8d93-2082670c7dbc';
const dead = (extra = {}) => ({ sessionId: SID, pid: 111, alive: false, startedAt: 1000, entrypoint: 'cli', ...extra });
const live = (extra = {}) => ({ sessionId: SID, pid: 222, alive: true, startedAt: 2000, entrypoint: 'cli', ...extra });

test('pickNativeRows: alive row wins in both readdir orders', () => {
  for (const order of [[dead(), live()], [live(), dead()]]) {
    const m = projects.pickNativeRows(order);
    assert.strictEqual(m.get(SID).pid, 222);
  }
});
test('pickNativeRows: a dead row that is NEWER than the live one still loses', () => {
  for (const order of [[dead({ startedAt: 9000 }), live()], [live(), dead({ startedAt: 9000 })]]) {
    assert.strictEqual(projects.pickNativeRows(order).get(SID).pid, 222);
  }
});
test('pickNativeRows: two live rows -> the newer one, any order', () => {
  const a = live({ pid: 5, startedAt: 3000 });
  const b = live({ pid: 6, startedAt: 4000 });
  for (const order of [[a, dead(), b], [b, a, dead()], [dead(), b, a]]) {
    assert.strictEqual(projects.pickNativeRows(order).get(SID).pid, 6);
  }
});
test('pickNativeRows: newest falls back to procStart then updatedAt', () => {
  const a = live({ pid: 5, startedAt: undefined, procStart: '100' });
  const b = live({ pid: 6, startedAt: undefined, procStart: '200' });
  assert.strictEqual(projects.pickNativeRows([b, a]).get(SID).pid, 6);
  const c = live({ pid: 7, startedAt: undefined, updatedAt: 10 });
  const d = live({ pid: 8, startedAt: undefined, updatedAt: 20 });
  assert.strictEqual(projects.pickNativeRows([d, c]).get(SID).pid, 8);
});
test('pickNativeRows: only dead rows -> the newest dead one', () => {
  const a = dead({ pid: 1, startedAt: 10 });
  const b = dead({ pid: 2, startedAt: 20 });
  for (const order of [[a, b], [b, a]]) {
    const r = projects.pickNativeRows(order).get(SID);
    assert.strictEqual(r.pid, 2);
    assert.strictEqual(r.alive, false);
  }
});
test('pickNativeRows: rows without a sessionId are ignored; no input is fine', () => {
  assert.strictEqual(projects.pickNativeRows(null).size, 0);
  assert.strictEqual(projects.pickNativeRows([null, {}, { pid: 1 }]).size, 0);
});

const project = (names) => ({
  id: 'p', name: 'p',
  members: names.map((n, i) => ({ role: 'r' + i, name: n, sessionId: 'sid-' + i })),
});
test('joinMembers: live sdk-cli row does not rescue a dead cli row (entrypoint rule kept)', () => {
  const p = { members: [{ role: 'a', name: 'a', sessionId: SID }] };
  const out = projects.joinMembers(p, [{ name: 'a', claudeSessionId: SID }],
    [dead(), live({ entrypoint: 'sdk-cli' })]);
  const row = (out.members || out.rows || out)[0];
  assert.strictEqual(row.alive, false);
});
test('joinMembers: 11-29 shape, stale dead row beside live row, 3 of 3 alive', () => {
  const ids = ['s1', 's2', 's3'];
  const p = { members: ids.map((s, i) => ({ role: 'r' + i, name: 'm' + i, sessionId: s })) };
  const sessions = ids.map((s, i) => ({ name: 'm' + i, claudeSessionId: s }));
  const rows = [];
  ids.forEach((s, i) => {
    rows.push({ sessionId: s, pid: 10 + i, alive: false, startedAt: 100, entrypoint: 'cli' });
    rows.push({ sessionId: s, pid: 20 + i, alive: true, startedAt: 200, entrypoint: 'cli' });
  });
  for (const order of [rows, rows.slice().reverse()]) {
    const out = projects.joinMembers(p, sessions, order);
    const list = out.members || out.rows || out;
    assert.strictEqual(list.filter((m) => m.alive).length, 3);
  }
});
