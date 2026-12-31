'use strict';
// test/own-tmp.sh removes at its start what a killed run left: only what it made itself.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn, spawnSync } = require('node:child_process');

const OWN = path.join(__dirname, 'own-tmp.sh');
/** Has a shell run [lines] in a run of its own whose temp folder is in [p]. */
const inRun = (p, lines, ...args) => {
  const file = path.join(p, 'lines.sh'); fs.writeFileSync(file, lines);
  return spawnSync('bash', [OWN, 'sh', file, ...args], { encoding: 'utf8', env: { ...process.env, TMPDIR: p } });
};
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

// Some tests run a program as `nobody`, with its files in a temp folder of theirs. In a folder that only root may enter, every one of them fails.
const nobody = (flag) => Number(spawnSync('id', [flag, 'nobody'], { encoding: 'utf8' }).stdout) || 0;
const SKIP = (process.platform !== 'linux' && 'Linux only') || (process.getuid() !== 0 && 'needs root') || (!nobody('-u') && 'needs a `nobody` account');
test('another account gets to what a test lets it have, but does not see what else is there', { skip: SKIP }, (t) => {
  const p = parent(t); fs.chmodSync(p, 0o711);
  const as = `spawnSync(process.execPath, ['-e', code], { uid: ${nobody('-u')}, gid: ${nobody('-g')}, cwd: '/', encoding: 'utf8' }).stdout`;
  const run = (code) => spawnSync('bash', [OWN, process.execPath, '-e', `
    const fs = require('fs'), path = require('path'); const { spawnSync } = require('child_process');
    const d = fs.mkdtempSync(path.join(process.env.TMPDIR, 'one-')); fs.chmodSync(d, 0o755); fs.writeFileSync(path.join(d, 'f'), 'let in', { mode: 0o644 });
    const code = ${JSON.stringify(code)}.replaceAll('DIR', d).replaceAll('TOP', process.env.TMPDIR); process.stdout.write(${as});`],
  { encoding: 'utf8', env: { ...process.env, TMPDIR: p } }).stdout;
  assert.equal(run("process.stdout.write(require('fs').readFileSync('DIR/f', 'utf8'))"), 'let in');
  assert.equal(run("try { require('fs').readdirSync('TOP'); process.stdout.write('listed') } catch (e) { process.stdout.write(e.code) }"), 'EACCES');
  assert.equal(run("try { require('fs').writeFileSync('TOP/x', ''); process.stdout.write('written') } catch (e) { process.stdout.write(e.code) }"), 'EACCES');
});

/** A test whose daemon has no Claude Code of its own would find the machine's: the run says so, and does not pass. */
test('a run in which Claude Code was asked for does not pass, and its version may be asked', (t) => {
  const run = (lines) => inRun(parent(t), lines);
  const version = run('claude --version');
  assert.deepEqual([version.status, /Claude Code/.test(version.stdout)], [0, true]);
  const asked = run('claude -p hello; exit 0');
  assert.equal(asked.status, 1);
  assert.match(asked.stderr, /1 time\(s\) a test started Claude Code[\s\S]*-p hello/);
  assert.equal(run('claude -p hello; exit 7').status, 7, 'what the command itself says stays');
});

test('what outlives the run, and what runs as another account, finds no other Claude Code either', { skip: SKIP }, async (t) => {
  const p = parent(t); fs.chmodSync(p, 0o711);
  const env = { ...process.env, TMPDIR: p };
  const late = path.join(p, 'late'); const go = path.join(p, 'go');
  assert.equal(inRun(p, '(while [ ! -e "$1" ]; do sleep 0.05; done; command -v claude > "$2.new"; mv "$2.new" "$2") > /dev/null 2>&1 & exit 0', go, late).status, 0);
  assert.deepEqual(fs.readdirSync(p).filter((f) => f.startsWith('huginn-test.')), [], 'the folder of the run is gone');
  fs.writeFileSync(go, '');
  for (let i = 0; i < 200 && !fs.existsSync(late); i++) await new Promise((ok) => setTimeout(ok, 25));
  assert.equal(fs.readFileSync(late, 'utf8').trim(), path.join(__dirname, 'no-claude', 'claude'));
  const other = spawnSync('bash', [OWN, process.execPath, '-e', `require('child_process').spawnSync('claude', ['-p', 'hello'], { uid: ${nobody('-u')}, gid: ${nobody('-g')}, cwd: '/' })`], { encoding: 'utf8', env });
  assert.deepEqual([other.status, /1 time\(s\) a test started Claude Code/.test(other.stderr)], [1, true], other.stderr);
});
