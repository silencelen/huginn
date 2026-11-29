'use strict';
// The per-account reading the accounts list carries: reset times, token expiry,
// last-active — and never any token material.
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { AccountStore } = require('../lib/accounts');
const { accountPlanFields } = require('../lib/autoswitch');

const NOW = Date.parse('2026-11-28T12:00:00Z');
const iso = (ms) => new Date(ms).toISOString();
const H = 3600e3;

const limits = (wReset, sReset) => [
  { kind: 'weekly_all', percent: 62, resetsAt: wReset },
  { kind: 'session', percent: 40, resetsAt: sReset },
];

function newStore() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'acct-pf-'));
  const credPath = path.join(root, '.credentials.json');
  return { store: new AccountStore(path.join(root, 'accounts'), credPath), credPath, root };
}
const creds = (r, extra = {}) => ({ claudeAiOauth: { accessToken: `at-${r}`, refreshToken: r, expiresAt: 1785187450640, scopes: ['x'], ...extra } });

test('live plan: percents and future resets in epoch seconds', () => {
  const f = accountPlanFields({ pl: { limits: limits(iso(NOW + 50 * H), iso(NOW + H)) }, rec: null, now: NOW });
  assert.strictEqual(f.weeklyPercent, 62);
  assert.strictEqual(f.sessionPercent, 40);
  assert.strictEqual(f.weeklyResetsAt, Math.floor((NOW + 50 * H) / 1000));
  assert.strictEqual(f.sessionResetsAt, Math.floor((NOW + H) / 1000));
  assert.strictEqual(f.planLive, true);
  assert.strictEqual(f.planAgeSec, 0);
});

test('aged plan whose weekly window rolled: percent 0, no reset, never a past reset', () => {
  const rec = { lastPlan: { at: Math.floor(NOW / 1000) - 3 * 3600, limits: limits(iso(NOW - H), iso(NOW + H)) } };
  const f = accountPlanFields({ pl: null, rec, now: NOW });
  assert.strictEqual(f.weeklyPercent, 0);
  assert.strictEqual(f.weeklyResetsAt, null);
  assert.strictEqual(f.sessionPercent, 40);
  assert.strictEqual(f.sessionResetsAt, Math.floor((NOW + H) / 1000));
  assert.strictEqual(f.planLive, false);
  assert.strictEqual(f.planAgeSec, 3 * 3600);
});

test('missing, unparsable or past resetsAt on a LIVE reading gives null, not a crash', () => {
  for (const bad of [undefined, null, '', 'not a date', iso(NOW - 5 * H), 12345, {}]) {
    const f = accountPlanFields({ pl: { limits: limits(bad, bad) }, rec: null, now: NOW });
    assert.strictEqual(f.weeklyResetsAt, null, String(bad));
    assert.strictEqual(f.sessionResetsAt, null, String(bad));
    assert.strictEqual(f.weeklyPercent, 62);
  }
});

test('no lastPlan at all: nulls only, no age claim', () => {
  for (const rec of [null, {}, { lastPlan: null }]) {
    const f = accountPlanFields({ pl: null, rec, now: NOW });
    assert.strictEqual(f.weeklyPercent, null);
    assert.strictEqual(f.sessionPercent, null);
    assert.strictEqual(f.weeklyResetsAt, null);
    assert.strictEqual(f.sessionResetsAt, null);
    assert.strictEqual(f.planLive, false);
    assert.strictEqual(f.planAgeSec, null);
  }
});

test('list(): tokenExpiresAt is seconds and the serialized body holds no token material', () => {
  const { store } = newStore();
  store.save('a@example.com', creds('refresh-secret-1', { expiresAt: 1785187450640 }));
  const body = JSON.stringify({ accounts: store.list() });
  assert.ok(!/accessToken|"refreshToken"|at-refresh|refresh-secret/.test(body));  // refreshTokenExpiresAt is a time, not a token
  const [a] = store.list();
  assert.strictEqual(a.tokenExpiresAt, 1785187450);
});

test('list(): no expiry on the credentials means null', () => {
  const { store } = newStore();
  store.save('a@example.com', { claudeAiOauth: { accessToken: 'x', refreshToken: 'r9' } });
  assert.strictEqual(store.list()[0].tokenExpiresAt, null);
});

test('lastActiveAt: active reports now, persists across a restart, updates on switch', () => {
  const { store, credPath, root } = newStore();
  fs.writeFileSync(credPath, JSON.stringify(creds('r-a')));
  store.save('a@example.com', creds('r-a'));
  store.save('b@example.com', creds('r-b'));
  const before = Math.floor(Date.now() / 1000);
  let list = store.list();
  const a = list.find((x) => x.email === 'a@example.com');
  const b = list.find((x) => x.email === 'b@example.com');
  assert.ok(a.isActive);
  assert.ok(a.lastActiveAt >= before - 1, 'the active account reports now');
  assert.strictEqual(b.lastActiveAt, null, 'never active: null');

  assert.ok(store.markActive(a.slug));
  // switch to b: the outgoing a is stamped at the switch
  assert.ok(store.activate(b.slug, 'a@example.com').ok);
  const reopened = new AccountStore(path.join(root, 'accounts'), credPath);   // "restart"
  list = reopened.list();
  const a2 = list.find((x) => x.email === 'a@example.com');
  const b2 = list.find((x) => x.email === 'b@example.com');
  assert.ok(b2.isActive);
  assert.ok(b2.lastActiveAt >= before - 1);
  assert.ok(!a2.isActive);
  assert.ok(a2.lastActiveAt >= before - 1 && a2.lastActiveAt <= Math.floor(Date.now() / 1000), 'persisted stamp for the outgoing login');
});

test('lastActiveAt survives a token rotation rewrite and markActive on an unknown slug is false', () => {
  const { store } = newStore();
  const slug = store.save('a@example.com', creds('r-a'));
  assert.ok(store.markActive(slug, 1000));
  store.save('a@example.com', creds('r-a'), { keepSlug: slug });
  assert.strictEqual(store.readProfile(slug).lastActiveAt, 1000);
  assert.strictEqual(store.markActive('nope-nope'), false);
});
