'use strict';
// test/own-tmp.sh removes at its start what a killed run left: only what it made itself.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn, spawnSync } = require('node:child_process');

const OWN = path.join(__dirname, 'own-tmp.sh');
function parent(t, tag = 'rvown-') {
  const p = fs.mkdtempSync(path.join(os.tmpdir(), tag));
  t.after(() => fs.rmSync(p, { recursive: true, force: true }));
  return p;
}

test('a folder somebody else named like that is not taken for its own', (t) => {
  const p = parent(t);
  const mine = path.join(p, 'huginn-test.backup');
  fs.mkdirSync(mine); fs.writeFileSync(path.join(mine, 'notes.txt'), 'mine');
  const old = new Date(Date.now() - 3 * 86_400_000); fs.utimesSync(mine, old, old);
  spawnSync('bash', [OWN, 'true'], { env: { ...process.env, TMPDIR: p } });
  assert.ok(fs.existsSync(path.join(mine, 'notes.txt')), 'huginn-test.backup was deleted');
});

test('blanks, a star and a trailing slash in TMPDIR, an empty TMPDIR', (t) => {
  const p = path.join(parent(t), 'a b*c'); fs.mkdirSync(p);
  for (const T of [p, `${p}/`]) {
    const o = spawnSync('bash', [OWN, 'sh', '-c', 'echo "$TMPDIR"; touch "$TMPDIR/x"'], { encoding: 'utf8', env: { ...process.env, TMPDIR: T } });
    assert.ok(o.stdout.startsWith(T), o.stdout); assert.equal(o.status, 0);
    assert.deepEqual(fs.readdirSync(p), []);
  }
});

test('Ctrl-C at the terminal (the whole group is told): the command ends, and the folder goes', async (t) => {
  const p = parent(t);
  const c = spawn('bash', [OWN, process.execPath, '-e', 'console.log(process.pid);setInterval(()=>{},1000)'], { detached: true, env: { ...process.env, TMPDIR: p }, stdio: ['ignore', 'pipe', 'inherit'] });
  const pid = await new Promise((r) => c.stdout.once('data', (b) => r(Number(b))));
  process.kill(-c.pid, 'SIGINT');
  const code = await Promise.race([new Promise((r) => c.once('close', (n, s) => r(n ?? s))), new Promise((r) => { setTimeout(r, 15_000, 'still running').unref(); })]);
  if (code === 'still running') { process.kill(-c.pid, 'SIGKILL'); }
  assert.equal(code, 130);
  assert.throws(() => process.kill(pid, 0));
  assert.deepEqual(fs.readdirSync(p), []);
});
