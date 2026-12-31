'use strict';
// A conversation that is opened again after the host's account has changed: brought back from the archive, or restored
// after its tmux server was lost. It did not run at the switch, and Claude Code opens it with the question of how it
// goes on. So it has the choice to make like those that ran (routes-account-choice.test.js): it needs its person, who
// hears of it once. One that belongs to the account in use is asked nothing, and its pane is not looked at.
//
// SAFETY: test/lost-restore-harness.js. The accounts are made up and nothing here signs in; the `claude` that opens a
// conversation is fixtures/fake-account-dialog.js, and the relay is a script in the test's own folder.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness } = require('./lost-restore-harness');
const { budget } = require('./load-budget');

const SOCK = `huginn-again-${process.pid}`;
const PFX = `again${process.pid}`;
const uuid = (n) => `00000000-0000-4000-8000-0000000000${n}`;
const [NOW, BEFORE] = [uuid('b2'), uuid('a1')];   // the account in use, and the one before it
const conversation = (suffix, account) => ({ name: `${PFX}-${suffix}`, id: crypto.randomUUID(), account });
const ARCHIVED = conversation('archived', BEFORE);
const LOST = conversation('lost', BEFORE);
const OWN = conversation('own', NOW);
const HOUR = 3600_000;

let h, d;
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const until = (what, is) => h.until(is, budget(30_000), what);
const row = async ({ name }) => ((await d.api('/v1/sessions')).body.sessions || []).find((s) => s.name === name);
const pane = ({ name }) => h.tmux(['capture-pane', '-p', '-t', `=${name}:`]);
const notices = () => readOr(path.join(h.tmp, 'relayed')).split('\0').filter((t) => t.includes('asks how to go on'))
  .map((t) => t.split('\n').at(-1));

/** Its transcript: the account it was started with, and a turn that was over before the switch. */
function written({ id, account }) {
  const at = new Date(Date.now() - 3 * HOUR).toISOString();
  const dir = path.join(h.claudeDir, 'projects', h.tmp.replace(/\//g, '-'));
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, `${id}.jsonl`), [
    { type: 'session-owner', accountUuid: account, via: 'login' },
    { type: 'user', message: { role: 'user', content: 'go on' } },
    { type: 'assistant', message: { role: 'assistant', model: 'claude-opus-5', stop_reason: 'end_turn', content: [{ type: 'text', text: 'Done.' }] } },
  ].map((r) => `${JSON.stringify({ ...r, timestamp: at, sessionId: id, cwd: h.tmp })}\n`).join(''));
}

before(async () => {
  h = harness('again', SOCK, { claudeVersion: '2.1.355' });
  fs.writeFileSync(path.join(h.tmp, 'bin', 'claude'), [
    '#!/bin/sh',
    "case \"$1\" in --version|-v) echo '2.1.355 (Claude Code)'; exit 0;; --resume) ;; *) exit 1;; esac",
    `exec ${process.execPath} ${path.join(__dirname, 'fixtures', 'fake-account-dialog.js')} "$@"`,
    '',
  ].join('\n'), { mode: 0o755 });
  fs.writeFileSync(path.join(h.tmp, 'relay.sh'), `printf '%s\\0' "$2" >> ${path.join(h.tmp, 'relayed')}\n`);
  fs.writeFileSync(path.join(h.tmp, 'claude.json'), '{}');
  // The server has looked before: what waits at its very first look is announced to nobody, and on a fast machine these ask before that.
  fs.writeFileSync(path.join(h.dataDir, 'alerts.json'), JSON.stringify({ enabled: true, sent: {}, prev: { sessions: {}, chats: {} }, prevAt: Date.now() }));
  // A switch two hours ago, when none of these ran.
  fs.writeFileSync(path.join(h.dataDir, 'account-choice.json'), JSON.stringify({ slug: NOW, account: NOW, at: Date.now() - 2 * HOUR, open: {} }));
  for (const c of [ARCHIVED, LOST, OWN]) written(c);
  for (const { id, name } of [ARCHIVED, OWN]) {
    const dir = path.join(h.dataDir, 'archive', id);
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(path.join(dir, 'record.json'), JSON.stringify({ id, tmuxName: name, cwd: h.tmp, archivedAt: Math.floor(Date.now() / 1000) - 7200 }));
  }
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([{
    name: LOST.name, createdAt: now - 400, claudeSessionId: LOST.id, cwd: h.tmp, updatedAt: now - 400,
    lostAt: now - 330, lostServer: { pid: 4444, start: now - 90_000 }, lostCause: 'normal',
  }]);
  h.rememberUnit('huginn-tmux.service');
  h.units.unit('huginn-tmux.service', 'loaded', 'active', h.startServer().pid);
  h.meminfo(12);
  d = await h.boot({ HUGINN_APPD_TELEGRAM_SCRIPT: path.join(h.tmp, 'relay.sh'), HUGINN_APPD_STARTUP_GRACE_MS: '0' });
});

after(async () => { if (h) await h.cleanup(); });

test('one from the archive, and one of a lost server, need their person as soon as they ask', async () => {
  for (const { id } of [OWN, ARCHIVED]) {
    const back = await d.post(`/v1/archive/${id}/revive`);
    assert.deepEqual([back.status, back.body.resumed], [201, true], JSON.stringify(back.body));
  }
  assert.equal((await d.post('/v1/sessions/restore', { names: [LOST.name] })).status, 202);
  for (const c of [OWN, ARCHIVED, LOST]) await until(`the question of ${c.name}`, () => h.hasSession(c.name) && pane(c).includes('enter to confirm'));

  for (const c of [ARCHIVED, LOST]) {
    const { state, needs } = await until(`${c.name} to need its person`, async () => { const r = await row(c); return r.state === 'attention' && r; });
    assert.deepEqual([state, needs], ['attention', undefined], c.name);
  }
  assert.equal((await row(OWN)).state, 'idle', 'it would not be asked, and is not looked at');
  await until('both notices', () => notices().length >= 2);
  assert.deepEqual(notices().sort(), [ARCHIVED, LOST].map(({ name }) => `Claude Code session ${name} was started with another account, and asks how to go on.`));
});
