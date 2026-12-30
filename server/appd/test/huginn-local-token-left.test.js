'use strict';
// `huginn local on` and the copy of the server's token it needs: asked first,
// fetched after. A No, Ctrl-C at the question, a closed input or a failure
// before anything is installed leaves no copy of that token on this computer,
// and `status` and `off` remove one that an earlier version left.
//
// The real wrappers (bash, and PowerShell where pwsh is) run the real manager
// with a manifest of tiny files (local-tier-kit.js). ssh is a stand-in that
// notes each time it is asked for the token.
//
// Binds no ports, so no range in the port table.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn, spawnSync } = require('node:child_process');
const { buildKit } = require('./local-tier-kit.js');

const CLIENT = path.join(__dirname, '..', '..', '..', 'client');
const MGR = path.join(CLIENT, 'huginn-local');
const TOKEN = 'stand-in-token-of-the-server';
const LINUX = process.platform === 'linux';
const NOT_HERE = !LINUX && 'the wrappers and stand-ins here are POSIX';
const NO_PWSH = NOT_HERE || (spawnSync('sh', ['-c', 'command -v pwsh']).status !== 0 && 'no pwsh');

let tmp;
let kit;
before(() => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'local-token-'));
  if (LINUX) kit = buildKit(path.join(tmp, 'kit'), { manager: MGR, shim: path.join(CLIENT, 'huginn-llm-shim') });
});
after(() => { if (tmp) fs.rmSync(tmp, { recursive: true, force: true }); });

/** A home whose ~/.huginn holds the kit's manager, and an ssh that hands out the token. */
function home(name) {
  const h = fs.mkdtempSync(path.join(tmp, name));
  const bin = path.join(h, 'bin');
  fs.mkdirSync(path.join(h, '.huginn'));
  fs.mkdirSync(bin);
  fs.copyFileSync(kit.mgr, path.join(h, '.huginn', 'huginn-local'));
  fs.copyFileSync(path.join(CLIENT, 'huginn-llm-shim'), path.join(h, '.huginn', 'huginn-llm-shim'));
  fs.copyFileSync(path.join(CLIENT, 'huginn-device'), path.join(h, '.huginn', 'huginn-device'));
  fs.writeFileSync(path.join(bin, 'ssh'), `#!/bin/sh
for a in "$@"; do c=$a; done
case "$c" in
  *huginn-appd/token*) echo asked >> "$HOME/token-asked"; printf '%s\\n' '${TOKEN}' ;;
  *SSH_CONNECTION*) echo '192.0.2.50 5000 192.0.2.20 22' ;;
esac
exit 0
`, { mode: 0o755 });
  fs.writeFileSync(path.join(bin, 'nvidia-smi'), '#!/bin/sh\nexit 1\n', { mode: 0o755 });
  const env = { ...process.env, HOME: h, PATH: `${bin}:${process.env.PATH}`, HUGINN_HOST: 'huginn' };
  for (const k of ['HUGINN_LOCAL_DIR', 'HUGINN_SEED_TOKEN_FILE', 'HUGINN_LOCAL_REFRESH', 'HUGINN_DEVICE_DIR']) delete env[k];
  return { h, env, tier: path.join(h, '.config', 'huginn-local'), asked: () => fs.existsSync(path.join(h, 'token-asked')) };
}

/** Every file under `dir` that holds the token, by name; the stand-in ssh is not one. */
function copies(dir) {
  const out = [];
  const walk = (d) => {
    for (const e of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, e.name);
      if (e.isDirectory()) walk(p);
      else if (e.isFile() && p !== path.join(dir, 'bin', 'ssh') && fs.readFileSync(p, 'latin1').includes(TOKEN)) out.push(path.relative(dir, p));
    }
  };
  walk(dir);
  return out;
}

const CLIENTS = [
  ['bash', NOT_HERE, (cmd) => ['bash', ['-c', `. "${path.join(CLIENT, 'huginn.sh')}"; ${cmd}`]]],
  ['PowerShell', NO_PWSH, (cmd) => ['pwsh', ['-NoProfile', '-Command', `. '${path.join(CLIENT, 'huginn.ps1')}'; ${cmd}; exit $LASTEXITCODE`]]],
];

for (const [client, skip, argv] of CLIENTS) {
  const run = (b, cmd, input) => {
    const [c, a] = argv(cmd);
    return spawnSync(c, a, { env: b.env, cwd: b.h, input, encoding: 'utf8', timeout: 60000 });
  };

  test(`${client}: No to local on leaves no copy of the token, and never fetched it`, { skip }, () => {
    const b = home('no-');
    const r = run(b, 'huginn local on', 'n\n');
    assert.match(r.stdout, /Install all of the above\?/, r.stderr);
    assert.notEqual(r.status, 0);
    assert.deepEqual(copies(b.h), []);
    assert.equal(b.asked(), false, 'the token is fetched after the question');
    assert.equal(fs.existsSync(b.tier), false, 'nor an empty folder');
  });

  test(`${client}: a closed input is a No`, { skip }, () => {
    const b = home('eof-');
    const r = run(b, 'huginn local on', '');
    assert.match(r.stdout, /Install all of the above\?/, r.stderr);
    assert.notEqual(r.status, 0, 'nothing was agreed to');
    assert.deepEqual(copies(b.h), []);
    assert.equal(b.asked(), false);
  });

  test(`${client}: Ctrl-C at the question leaves no copy`, { skip }, async () => {
    const b = home('int-');
    const [c, a] = argv('huginn local on');
    const p = spawn(c, a, { env: b.env, cwd: b.h, detached: true, stdio: ['pipe', 'pipe', 'pipe'] });
    let out = '';
    p.stdout.on('data', (d) => {
      out += d;
      if (/Install all of the above\?/.test(out)) { try { process.kill(-p.pid, 'SIGINT'); } catch { /* it ended */ } }
    });
    await new Promise((res) => { p.on('close', res); });
    assert.match(out, /Install all of the above\?/);
    assert.deepEqual(copies(b.h), []);
    assert.equal(b.asked(), false);
  });

  test(`${client}: Yes, and then the download fails: the copy is gone again`, { skip }, () => {
    const b = home('fail-');
    const r = run(b, 'huginn local on', 'y\n');
    assert.notEqual(r.status, 0, r.stdout);
    assert.equal(b.asked(), true, `the token was fetched after the yes: ${r.stdout}${r.stderr}`);
    assert.deepEqual(copies(b.h), []);
    assert.doesNotMatch(r.stdout + r.stderr, new RegExp(TOKEN), 'and it is never printed');
    assert.equal(r.stdout.match(/Install all of the above\?/g).length, 1, 'asked once');
    assert.equal(r.stdout.match(/The plan:/g).length, 1, 'and the plan is shown once');
  });

  test(`${client}: a manager of an earlier version, which asks after the token is there: No takes it away`, { skip }, () => {
    const b = home('old-');
    fs.writeFileSync(path.join(b.h, '.huginn', 'huginn-local'), `
const fs = require('fs'); const path = require('path');
const t = path.join(process.env.HUGINN_LOCAL_DIR, 'device', 'appd-token');
if (process.argv[2] !== 'on') { console.log('usage'); process.exit(2); }
console.log(fs.existsSync(t) ? 'the token is there' : 'no token');
process.exit(1);
`);
    const r = run(b, 'huginn local on', 'n\n');
    assert.match(r.stdout, /the token is there/, 'the old order still works for it');
    assert.equal(r.status, 1);
    assert.deepEqual(copies(b.h), []);
  });
}

/** Runs the manager itself, as every client does. */
const manager = (b, args, opts = {}) => spawnSync(process.execPath, [path.join(b.h, '.huginn', 'huginn-local'), ...args],
  { env: { ...b.env, ...(opts.env || {}) }, cwd: b.h, input: opts.input ?? '', encoding: 'utf8', timeout: 60000 });

/** The copy an earlier version left, `age` seconds old. */
function leave(b, age = 3600) {
  const f = path.join(b.tier, 'device', 'appd-token');
  fs.mkdirSync(path.dirname(f), { recursive: true });
  fs.writeFileSync(f, TOKEN, { mode: 0o600 });
  const at = Date.now() / 1000 - age;
  fs.utimesSync(f, at, at);
  return f;
}

test('an earlier wrapper put the token there first: No takes it away, here too', { skip: NOT_HERE }, () => {
  const b = home('oldwrap-');
  leave(b, 1);
  const r = manager(b, ['on', '--url', 'https://192.0.2.20:8787'], { input: 'n\n' });
  assert.equal(r.status, 1, r.stdout + r.stderr);
  assert.deepEqual(copies(b.h), []);
});

test('off and status remove the copy an earlier version left where nothing is set up', { skip: NOT_HERE }, () => {
  for (const verb of ['off', 'status']) {
    const b = home(`left-${verb}-`);
    leave(b);
    fs.writeFileSync(path.join(b.h, '.huginn', '.seed-abc123.xyz'), TOKEN);
    const old = Date.now() / 1000 - 3600;
    fs.utimesSync(path.join(b.h, '.huginn', '.seed-abc123.xyz'), old, old);
    const r = manager(b, [verb]);
    assert.equal(r.status, 0, `${verb}: ${r.stderr}`);
    assert.match(r.stdout, /removed .*copy of the server's token/i, verb);
    assert.doesNotMatch(r.stdout + r.stderr, new RegExp(TOKEN));
    assert.deepEqual(copies(b.h), [], verb);
    assert.equal(fs.existsSync(b.tier), false, `${verb}: the empty folder goes with it`);
  }
});

test('status --json stays one line of JSON while it removes one', { skip: NOT_HERE }, () => {
  const b = home('json-');
  leave(b);
  const r = manager(b, ['status', '--json']);
  assert.equal(JSON.parse(r.stdout).setup, false);
  assert.deepEqual(copies(b.h), []);
});

test('status leaves a token that a set-up is about to use, and one of a tier that is set up', { skip: NOT_HERE }, () => {
  const fresh = home('fresh-');
  leave(fresh, 1);   // the core or the desktop app wrote it a moment ago; `on` follows
  manager(fresh, ['status']);
  assert.equal(copies(fresh.h).length, 1);

  const running = home('running-');
  leave(running);
  fs.writeFileSync(path.join(running.tier, 'setting-up'), `${process.pid}\n`);   // this process is alive
  assert.equal(manager(running, ['status']).status, 0);
  manager(running, ['off']);
  assert.equal(copies(running.h).length, 1, 'an `on` that is downloading keeps its token');

  for (const f of ['local.json', path.join('device', 'device.json')]) {
    const set = home('set-');
    leave(set);
    fs.writeFileSync(path.join(set.tier, f), f === 'local.json' ? '{ not json' : '{"id":"x"}');
    manager(set, ['status']);
    assert.equal(copies(set.h).length, 1, `${f} says something is set up here`);
  }
});

test('a second on beside one at work is refused, and leaves the first one its token', { skip: NOT_HERE }, () => {
  const b = home('twice-');
  leave(b, 1);
  fs.writeFileSync(path.join(b.tier, 'setting-up'), `${process.pid}\n`);
  for (const [client, skip, argv] of CLIENTS) {
    if (skip) continue;
    const [c, a] = argv('huginn local on --yes');
    const r = spawnSync(c, a, { env: b.env, cwd: b.h, input: '', encoding: 'utf8', timeout: 60000 });
    assert.notEqual(r.status, 0, client);
    assert.match(r.stderr, /another .*at work/, client);
    assert.equal(copies(b.h).length, 1, client);
    assert.equal(fs.readFileSync(path.join(b.tier, 'setting-up'), 'utf8'), `${process.pid}\n`, client);
  }
  // Its process is gone (killed, a power cut): then what it left is a leftover.
  const gone = spawnSync('sh', ['-c', 'echo $$'], { encoding: 'utf8' }).stdout.trim();
  fs.writeFileSync(path.join(b.tier, 'setting-up'), `${gone}\n`);
  assert.equal(manager(b, ['off']).status, 0);
  assert.deepEqual(copies(b.h), []);
});

test('a copy that cannot be removed is named, with its place', { skip: NOT_HERE || (process.getuid() === 0 && 'root can remove anything') }, () => {
  const b = home('stuck-');
  const f = leave(b);
  fs.chmodSync(path.dirname(f), 0o500);
  const r = manager(b, ['off']);
  fs.chmodSync(path.dirname(f), 0o700);
  assert.match(r.stderr, /delete .*appd-token/);
  assert.notEqual(r.status, 0);
});
