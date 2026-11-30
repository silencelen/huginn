'use strict';
// Which systemd unit holds the tmux server, and which one a new server gets
// (2026-11-29).
//
// After an OOM kill, processes stuck in D state kept huginn-tmux.service
// loaded — inactive, no main process, its transient fragment still there — for
// about 45 minutes. A session started from the app ran `systemd-run
// --unit=huginn-tmux`, systemd answered "Unit huginn-tmux.service was already
// loaded or has a fragment file", and the daemon started the server inside
// itself. The server then started by hand as huginn-tmux-2.service was
// invisible to every unit-aware path, because each asked about
// huginn-tmux.service by name. These pin the pure decisions: which name a new
// server gets, which unit a running server is in, and which names may ever
// reach an argv.

const { test } = require('node:test');
const assert = require('node:assert');
const u = require('../lib/tmux-unit');

/** `systemctl show <units…> -p Id -p LoadState -p ActiveState -p MainPID`, laid out as systemd prints it. */
function show(rows) {
  return rows.map(([id, load, active, pid]) => `MainPID=${pid}\nId=${id}\nLoadState=${load}\nActiveState=${active}\n`).join('\n');
}
const NAMES = u.candidates();
/** Every candidate free, except the ones given: { 'huginn-tmux.service': ['loaded', 'failed', 0] }. */
function hostWith(held = {}) {
  return u.parseShow(show(NAMES.map((n) => (held[n] ? [n, ...held[n]] : [n, 'not-found', 'inactive', 0]))));
}

test('the names: huginn-tmux, then huginn-tmux-2 … huginn-tmux-9, and no more', () => {
  assert.equal(NAMES.length, 9);
  assert.equal(NAMES[0], 'huginn-tmux.service');
  assert.equal(NAMES[1], 'huginn-tmux-2.service');
  assert.equal(NAMES[8], 'huginn-tmux-9.service');
  assert.equal(u.DEFAULT_UNIT, 'huginn-tmux.service');
  assert.equal(u.runName('huginn-tmux-2.service'), 'huginn-tmux-2', '`--unit=` takes the name without its suffix');
});

test('attack 1: huginn-tmux.service held (loaded, inactive or failed, no main process) — the pick is huginn-tmux-2', () => {
  // The 2026-11-29 shape: loaded, inactive, MainPID 0, the fragment still there.
  const inactive = u.pickUnit(hostWith({ 'huginn-tmux.service': ['loaded', 'inactive', 0] }), NAMES);
  assert.equal(inactive.ok, true, JSON.stringify(inactive));
  assert.equal(inactive.units[0], 'huginn-tmux-2.service');
  const failed = u.pickUnit(hostWith({ 'huginn-tmux.service': ['loaded', 'failed', 0] }), NAMES);
  assert.equal(failed.units[0], 'huginn-tmux-2.service');
  const masked = u.pickUnit(hostWith({ 'huginn-tmux.service': ['masked', 'inactive', 0] }), NAMES);
  assert.equal(masked.units[0], 'huginn-tmux-2.service', 'a masked name cannot be started either');
  // A dying server (stopping, its main process stuck) is a held name, not a living one.
  const dying = u.pickUnit(hostWith({ 'huginn-tmux.service': ['loaded', 'deactivating', 4242] }), NAMES);
  assert.equal(dying.ok, true, JSON.stringify(dying));
  assert.equal(dying.units[0], 'huginn-tmux-2.service');
  // The control: a host systemd has never run a server on starts at the base name.
  assert.equal(u.pickUnit(hostWith(), NAMES).units[0], 'huginn-tmux.service');
});

test('attack 2: huginn-tmux and huginn-tmux-2 both held — huginn-tmux-3', () => {
  const p = u.pickUnit(hostWith({
    'huginn-tmux.service': ['loaded', 'inactive', 0],
    'huginn-tmux-2.service': ['loaded', 'failed', 0],
  }), NAMES);
  assert.equal(p.ok, true, JSON.stringify(p));
  assert.deepEqual(p.units.slice(0, 2), ['huginn-tmux-3.service', 'huginn-tmux-4.service'],
    'in order, so a name taken in a race falls through to the next');
});

test('every name held is a refusal, bounded at nine — never a tenth name, never the daemon', () => {
  const all = {};
  for (const n of NAMES) all[n] = ['loaded', 'failed', 0];
  const p = u.pickUnit(hostWith(all), NAMES);
  assert.equal(p.ok, false);
  assert.equal(p.reason, 'held');
  assert.match(u.refusal(p), /huginn-tmux\.service.*huginn-tmux-9\.service/);
  assert.match(u.refusal(p), /not starting .*inside this daemon/);
});

test('a name with a LIVING main process stops the pick: a server is alive there that tmux cannot reach', () => {
  const p = u.pickUnit(hostWith({ 'huginn-tmux-4.service': ['loaded', 'active', 4242] }), NAMES);
  assert.equal(p.ok, false, 'a second server would strand every session in the first (2026-10-27)');
  assert.equal(p.reason, 'running');
  assert.equal(p.unit, 'huginn-tmux-4.service');
  assert.equal(p.pid, 4242);
  assert.match(u.refusal(p), /huginn-tmux-4\.service .*pid 4242.*not starting a second/);
});

test('a systemd that did not answer for a name is no pick at all', () => {
  assert.equal(u.pickUnit(new Map(), NAMES).reason, 'unknown', 'no answer');
  assert.equal(u.pickUnit(u.parseShow(''), NAMES).reason, 'unknown');
  assert.equal(u.pickUnit(u.parseShow('Failed to connect to bus'), NAMES).reason, 'unknown');
  // Eight answers out of nine: the ninth is not "free".
  const partial = u.parseShow(show(NAMES.slice(0, 8).map((n) => [n, 'not-found', 'inactive', 0])));
  assert.equal(u.pickUnit(partial, NAMES).reason, 'unknown');
  const p = u.pickUnit(new Map(), NAMES);
  assert.match(u.refusal(p, 'systemctl failed: Failed to connect to bus'), /could not say .*Failed to connect to bus/);
});

test('parseShow reads systemd\'s layout whatever the property order, and only whole numbers as pids', () => {
  const text = 'Id=huginn-tmux.service\nActiveState=failed\nMainPID=0\nLoadState=loaded\n\n'
    + 'LoadState=not-found\nMainPID=0\nId=huginn-tmux-2.service\nActiveState=inactive\n';
  const m = u.parseShow(text);
  assert.deepEqual(m.get('huginn-tmux.service'), { load: 'loaded', active: 'failed', pid: 0 });
  assert.deepEqual(m.get('huginn-tmux-2.service'), { load: 'not-found', active: 'inactive', pid: 0 });
  assert.equal(u.unitState(m.get('huginn-tmux.service')), 'held');
  assert.equal(u.unitState(m.get('huginn-tmux-2.service')), 'free');
  assert.equal(u.unitState({ load: 'loaded', active: 'active', pid: 77 }), 'running');
  assert.equal(u.unitState({ load: 'not-found', active: 'failed', pid: 0 }), 'held',
    'a failed unit whose file is gone is still loaded as far as systemd-run is concerned');
  assert.equal(u.unitState({ load: 'loaded', active: 'active', pid: null }), null);
  assert.equal(u.unitState(undefined), null);
  assert.equal(u.parseShow('Id=x.service\nLoadState=loaded\nActiveState=active\nMainPID=12abc\n').get('x.service').pid, null);
});

test('runHeld: systemd-run\'s own words for a taken name, and nothing else', () => {
  assert.equal(u.runHeld('Failed to start transient service unit: Unit huginn-tmux.service was already loaded or has a fragment file.\n'), true,
    'verbatim, 2026-11-29');
  assert.equal(u.runHeld('Failed to start transient service unit: Unit huginn-tmux.service already exists.\n'), true, 'older systemd');
  assert.equal(u.runHeld('Failed to connect to bus: No such file or directory\n'), false);
  assert.equal(u.runHeld('System has not been booted with systemd as init system (PID 1). Can\'t operate.\n'), false);
  assert.equal(u.runHeld(''), false);
  assert.equal(u.runHeld(undefined), false);
  assert.match(u.runFailure('huginn-tmux.service', 'Failed to connect to bus: No such file or directory\nmore\n'),
    /could not start the server as huginn-tmux\.service \(Failed to connect to bus: No such file or directory\) — not starting it inside this daemon/);
});

// ---- attack 7: no hostile name reaches an argv -----------------------------

test('validUnit: a plain <name>.service only — never a path, an option, a space or a newline', () => {
  for (const ok of ['huginn-tmux.service', 'huginn-tmux-2.service', 'user@0.service', 'a_b.c-d.service']) {
    assert.equal(u.validUnit(ok), true, ok);
  }
  for (const bad of ['--foo.service', '-x.service', '../x.service', 'a/b.service', '/x.service',
    'evil name.service', 'evil\nname.service', 'huginn-tmux-2.service\n', ' huginn-tmux.service',
    '.service', '..service', '.hidden.service', 'huginn-tmux.scope', 'system.slice', 'huginn-tmux',
    'huginn-tmux.service;id', 'huginn-tmux.service\0', `${'x'.repeat(260)}.service`, '', null, undefined, 12, ['huginn-tmux.service']]) {
    assert.equal(u.validUnit(bad), false, JSON.stringify(bad));
  }
});

test('unitFromCgroup: the unit a server is in, from its /proc/<pid>/cgroup', () => {
  assert.deepEqual(u.unitFromCgroup('0::/system.slice/huginn-tmux-2.service\n'), { kind: 'service', unit: 'huginn-tmux-2.service' });
  assert.deepEqual(u.unitFromCgroup('12:pids:/system.slice/huginn-tmux-3.service\n1:name=systemd:/system.slice/huginn-tmux-3.service\n'),
    { kind: 'service', unit: 'huginn-tmux-3.service' }, 'a cgroup v1 host');
  assert.deepEqual(u.unitFromCgroup('0::/system.slice/huginn-tmux.service/sub\n'), { kind: 'service', unit: 'huginn-tmux.service' });
  // A `cc` over SSH: the server is in a login scope, and no unit holds it.
  assert.equal(u.unitFromCgroup('0::/user.slice/user-0.slice/session-12.scope\n').kind, 'outside');
  assert.equal(u.unitFromCgroup('0::/\n').kind, 'outside', 'the root cgroup');
  assert.equal(u.unitFromCgroup('0::/system.slice\n').kind, 'outside');
  assert.equal(u.unitFromCgroup('').kind, 'unreadable');
  assert.equal(u.unitFromCgroup(null).kind, 'unreadable');
});

test('attack 7: hostile cgroup text is REJECTED — not a unit, and not "outside" either', () => {
  for (const text of [
    '0::/system.slice/--foo.service\n',
    '0::/system.slice/-x.service\n',
    '0::/system.slice/../x.service\n',
    '0::/system.slice/./huginn-tmux.service\n',
    '0::/system.slice/evil name.service\n',
    '0::/system.slice/evil\nname.service\n',          // a newline in the name splits the line
    '0::/system.slice/evil\tname.service\n',
    'garbage\n',
    '0::/system.slice/huginn-tmux.service\nnot a cgroup line\n',
  ]) {
    const v = u.unitFromCgroup(text);
    assert.equal(v.kind, 'rejected', `${JSON.stringify(text)} → ${JSON.stringify(v)}`);
    assert.equal(v.unit, undefined, 'no name comes out of a rejected reading');
  }
});

test('rememberedUnit: the file\'s name only when it is a plain unit name', () => {
  assert.equal(u.rememberedUnit(JSON.stringify({ unit: 'huginn-tmux-3.service', pid: 12 })), 'huginn-tmux-3.service');
  for (const text of [
    JSON.stringify({ unit: '--foo.service' }), JSON.stringify({ unit: '../x.service' }),
    JSON.stringify({ unit: 'evil name.service' }), JSON.stringify({ unit: 'a\nb.service' }),
    JSON.stringify({ unit: null }), JSON.stringify({ unit: ['huginn-tmux.service'] }), JSON.stringify(['huginn-tmux.service']),
    'huginn-tmux-2.service', 'not json', '', null,
  ]) {
    assert.equal(u.rememberedUnit(text), null, JSON.stringify(text));
  }
});

test('learned: a service unit is the server\'s only when systemd says the server IS its main process', () => {
  const svc = { kind: 'service', unit: 'huginn-tmux-2.service' };
  assert.deepEqual(u.learned(svc, 4242, 4242), { unit: 'huginn-tmux-2.service' });
  // A server started from an SSH login on a host without logind sits in
  // ssh.service's cgroup, whose main process is sshd: signalling THAT on a lost
  // socket would take sshd down. The daemon's own unit is the same trap.
  assert.deepEqual(u.learned({ kind: 'service', unit: 'ssh.service' }, 811, 4242), { unit: null });
  assert.deepEqual(u.learned({ kind: 'service', unit: 'huginn-appd.service' }, 900, 4242), { unit: null });
  assert.deepEqual(u.learned(svc, 0, 4242), { unit: null }, 'in its cgroup, but the unit has no main process');
  assert.deepEqual(u.learned(svc, null, 4242), { keep: true }, 'systemd did not answer: learn nothing');
  assert.deepEqual(u.learned({ kind: 'outside' }, null, 4242), { unit: null }, 'a login scope: no unit, as before');
  assert.deepEqual(u.learned({ kind: 'rejected', why: 'x' }, null, 4242), { keep: true });
  assert.deepEqual(u.learned({ kind: 'unreadable' }, null, 4242), { keep: true });
});
