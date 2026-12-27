'use strict';
// How many projects are over their weekly budget, for the buddy: counted from
// what the daemon's own looks at the budgets found, and told as a number.
//
// The real functions, lifted out of huginn-appd.js (./lift-appd). No daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const budgetLib = require('../lib/projectbudget');
const reportsLib = require('../lib/projectreports');
const { lift } = require('./lift-appd');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'buddy-budget-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

const LETS = ['budgetReadSaid', 'budgetUnsaved', 'budgetTooBigSaid', 'budgetSkipSaid'].map((n) => `const ${n} = new Set();`).join('\n')
  + '\nlet budgetSweepBusy = false;\nlet budgetsUsed = [];\nfunction busy() { return budgetSweepBusy; }';

/** Projects, each with one conversation, and the daemon's looks at their budgets. */
function world(projects) {
  const store = fs.mkdtempSync(path.join(tmp, 'store-'));
  const file = (id) => path.join(store, `${id}.jsonl`);
  for (const p of projects) fs.writeFileSync(file(p.id), '');
  const logs = [];
  const box = lift(['loadLedger', 'saveLedger', 'checkBudget', 'checkBudgets', 'budgetsOver'], {
    budgetLib, reportsLib, fs, path, crypto, process, Buffer,
    BUDGET_STORE: store,
    BUDGET_LEDGER_MAX_BYTES: 1 << 20,
    budgetPath: (id) => path.join(store, `${id}.json`),
    log: (l) => logs.push(l),
    listProjects: () => projects,
    loadProject: (id) => projects.find((p) => p.id === id),
    memberTranscripts: async ({ id }) => {
      if (projects.find((p) => p.id === id).torn) throw new Error('cannot be read');
      return { withFiles: [{ sessionId: `conv-${id}`, transcript: file(id) }] };
    },
    addLeadNotices: () => {},
    deliverPush: async () => {},
  }, LETS);
  return {
    logs,
    /** One sweep, brought to its end. */
    sweep: async () => { box.checkBudgets([]); for (let i = 0; i < 500 && box.busy(); i++) await new Promise((ok) => setTimeout(ok, 5)); return box.budgetsOver(); },
    /** The conversation of [id] writes [tokens] more. */
    spend: (id, tokens) => fs.appendFileSync(file(id), `${JSON.stringify({
      type: 'assistant', requestId: `req-${id}-${tokens}`, timestamp: new Date(Date.now() + 5).toISOString(),
      message: { role: 'assistant', model: 'claude-opus-4-8', usage: { input_tokens: 0, output_tokens: tokens } },
    })}\n`),
    box,
  };
}
const project = (id, weeklyUsd, more = {}) => ({ id, slug: id, name: id.toUpperCase(), status: 'active', budget: weeklyUsd ? { weeklyUsd } : null, lead: null, ...more });

test('the projects over their weekly budget are counted, each by its last look', async () => {
  const all = [project('orchard', 1), project('photos', 1000), project('notes', 0), project('old', 1, { status: 'archived' })];
  const w = world(all);
  assert.strictEqual(w.box.budgetsOver(), 0, 'before the first look nobody knows of any');
  assert.strictEqual(await w.sweep(), 0, 'the week begins');
  for (const { id } of all) w.spend(id, 100_000);
  assert.strictEqual(await w.sweep(), 1, 'one of them has spent more than it may');
  assert.strictEqual(await w.sweep(), 1, 'and it is over at every look, not only when it goes over');

  all[1].budget = { weeklyUsd: 1 };
  assert.strictEqual(await w.sweep(), 2);
  all[0].budget = { weeklyUsd: 1000 };
  assert.strictEqual(await w.sweep(), 1, 'more money, and it is not over any longer');
  all[1].budget = null;
  assert.strictEqual(await w.sweep(), 0, 'nor is one without a budget');
});

test('one that cannot be looked at is not counted, and stops nobody else', async () => {
  const all = [project('orchard', 1), project('photos', 1)];
  const w = world(all);
  await w.sweep();
  for (const { id } of all) w.spend(id, 100_000);
  assert.strictEqual(await w.sweep(), 2);
  all[0].torn = true;
  assert.strictEqual(await w.sweep(), 1);
  assert.match(w.logs.at(-1), /project orchard: budget look failed/);
});
