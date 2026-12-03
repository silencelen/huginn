'use strict';
// A renamed session always reaches its new name: the pure half of the address
// reconcile (session-names addressStep), the names a description never is
// (withOwnName), the queued /rename surviving the person speaking in its turn
// (typing.dropReason), and the peer-name join preferring the pane's own Claude
// Code and reading a project member's address as no drift.
//
// SAFETY: pure. No daemon, no tmux, no file.

const { test } = require('node:test');
const assert = require('node:assert');

const names = require('../lib/session-names');
const typing = require('../lib/typing');
const sessreg = require('../lib/session-registry');

const SID = '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b';
const RETRY = 3 * 60 * 1000;

test('the reconcile clears on a match, yields to a name somebody typed, and re-sends at most every few minutes', () => {
  const base = { want: 'api-refactor', from: 'main', own: ['main'], retryMs: RETRY, now: 10 * RETRY };
  assert.equal(names.addressStep({ ...base, live: 'api-refactor', liveSource: 'user' }), 'done');
  assert.equal(names.addressStep({ ...base, live: null }), 'wait', 'nothing known: no guess');
  // Still the old name (the /rename was lost): send, but not twice within the retry window.
  assert.equal(names.addressStep({ ...base, live: 'main', liveSource: 'user', triedAt: 0 }), 'send');
  assert.equal(names.addressStep({ ...base, live: 'main', liveSource: 'user', triedAt: base.now - 1000 }), 'wait');
  // A derived or auto name is Claude Code's own: keep trying.
  assert.equal(names.addressStep({ ...base, live: 'project-8e', liveSource: 'derived' }), 'send');
  assert.equal(names.addressStep({ ...base, live: 'Fix the login page', liveSource: 'auto' }), 'send');
  // A name the person typed with /rename in the pane is not fought.
  assert.equal(names.addressStep({ ...base, live: 'my own name', liveSource: 'user' }), 'yielded');
  // ...but one of this daemon's own former names is not the person's.
  assert.equal(names.addressStep({ ...base, from: null, own: ['main', 'old-api'], live: 'old-api', liveSource: 'user' }), 'send');
  assert.equal(names.addressStep({ ...base, want: null }), 'done');
});

test('only the latest wanted name is kept, and the last eight own names', () => {
  let own = [];
  for (const n of ['a', 'b', 'c', 'b', 'd', 'e', 'f', 'g', 'h', 'i']) own = names.withOwnName(own, n);
  assert.deepStrictEqual(own, ['a', 'c', 'b', 'd', 'e', 'f', 'g', 'h', 'i'].slice(-8));
  assert.equal(own.length, names.OWN_NAMES_KEEP);
  assert.deepStrictEqual(names.withOwnName(['x'], ''), ['x']);
});

test('the registry merge carries the own names and the wanted address', () => {
  const reg = { main: { name: 'main', createdAt: 1, claudeNames: ['old', 'main'], address: { want: 'main', from: 'old', at: 1, triedAt: 0 } } };
  const out = sessreg.mergeLive(reg, [{ name: 'main', createdAt: 1 }], 5);
  assert.deepStrictEqual(out.main.claudeNames, ['old', 'main']);
  assert.deepStrictEqual(out.main.address, { want: 'main', from: 'old', at: 1, triedAt: 0 });
  const fresh = sessreg.mergeLive({}, [{ name: 'new', createdAt: 1 }], 5);
  assert.equal('claudeNames' in fresh.new, false);
  assert.equal('address' in fresh.new, false);
});

test('the queued /rename is a local command: the person speaking in its turn does not drop it; a timeout still does', () => {
  const send = names.renameSend('api-refactor');
  assert.equal(send.opts.localCommand, true);
  const entry = { automated: true, localCommand: true, kind: 'rename', at: 1000 };
  assert.equal(typing.dropReason(entry, { humanSpoke: true, now: 2000 }), null);
  assert.equal(typing.dropReason(entry, { humanSpoke: true, now: 1000 + typing.QUEUE_MAX_WAIT_MS }), 'timeout');
  // Every other automated message still yields to the person.
  assert.equal(typing.dropReason({ automated: true, at: 1000 }, { humanSpoke: true, now: 2000 }), 'human');
});

test('peerName: the pane\'s own Claude Code wins over a newer twin, and a member\'s address is not drift', () => {
  const rows = [
    { pid: 11, sessionId: SID, name: 'mine', entrypoint: 'cli', startedAt: 1 },
    { pid: 22, sessionId: SID, name: 'twin', entrypoint: 'cli', startedAt: 2 },
  ];
  assert.equal(names.peerNameFor(rows, SID, 'main'), 'twin', 'no pid known: the newest');
  assert.equal(names.peerNameFor(rows, SID, 'main', { pid: 11 }), 'mine');
  const member = [{ pid: 33, sessionId: SID, name: 'web/lead', entrypoint: 'cli', startedAt: 1 }];
  assert.equal(names.peerNameFor(member, SID, 'web-lead', { expected: 'web/lead' }), null);
  assert.equal(names.peerNameFor(member, SID, 'web-lead'), 'web/lead');
});
