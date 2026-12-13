'use strict';

// The model switch's clean-up and Claude Code's record of the switch coming LATE, on the stub picker
// that draws what is typed into its box as Claude Code does (fixtures/stub-picker.js with
// HG_STUB_ECHO), in a private tmux server, with applyLadder lifted. The stub records nothing itself:
// the test writes the record (the transcript's, or the PostModelSwitch hook's) at the moment it
// chooses, which here is the clean-up's first look, after the wait for the switch stopped reading.
// 1. A switch with no `Switch model?` (the picker takes the daemon's `s` and switches) whose
//    transcript record comes only after a person's lone `s` is in the redrawn box, after the wait's
//    first look at the box took that `s` for the daemon's: no C-u, and the `s` stays.
// 2. The same with the hook's record coming late.
// 3. A clean-up read of the record that does not come back: unsure, so no C-u either.
// 4. GUARD: the daemon's own lone `s`, which missed the picker (the person closed it just before),
//    with no switch recorded at all, still gets C-u.

const { test, after } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const { execFile } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');

const pane = require('../lib/pane');
const typing = require('../lib/typing');
const headroomLib = require('../lib/headroom');
const { lift } = require('./ladder-lift');
const { budget } = require('./load-budget');

const SOCK = `huginn-laterec-${process.pid}`;
const STUB = path.join(__dirname, 'fixtures', 'stub-picker.js');
const SID = 'sid-laterec';
const FILE = '/nonexistent/projects/laterec/sid-laterec.jsonl';
const SIZE = 4096;
const ENV = { ...process.env };
delete ENV.TMUX;
delete ENV.TMUX_PANE;

const WITH_OPUS = [{ label: 'Fable', desc: 'Fable 5.1', current: true }, { label: 'Opus (1M context)', desc: 'Opus 5' }];

/** Claude Code's own transcript record of the switch, as the picker's `s` writes it (stub-picker.js). */
const RECORD = `${JSON.stringify({
  type: 'user',
  message: { role: 'user', content: '<local-command-stdout>Set model to `Opus (1M context)` for this session only</local-command-stdout>' },
  timestamp: '2026-01-01T00:00:00.000Z',
})}\n`;

/** One call to the private tmux server, answered the way huginn-appd.js's run() answers. */
function tmux(args) {
  return new Promise((resolve) => {
    execFile('tmux', ['-u', '-f', '/dev/null', '-L', SOCK, ...args], { env: ENV, timeout: budget(10_000) },
      (err, stdout, stderr) => resolve({ err: err || null, stdout: String(stdout || ''), stderr: String(stderr || '') }));
  });
}
after(async () => { await tmux(['kill-server']); });

/** The box as the stub draws it: the text on its caret row. */
const boxOf = (out) => typing.composerText(out.replace(/\n$/, '').split('\n'), { dropGhost: true });
/** Neither the picker nor `Switch model?` on screen, and the box empty. */
const bare = (out) => boxOf(out) === '' && !/Select model|Switch model\?/.test(out);

/** Wait for the pane to draw what `ok` checks: the stub redraws on its own clock. */
async function drawn(name, ok, what) {
  const by = Date.now() + budget(20_000);
  for (;;) {
    const c = await tmux(['capture-pane', '-p', '-t', `=${name}:`]);
    if (!c.err && ok(c.stdout)) return c.stdout;
    if (Date.now() >= by) assert.fail(`${what} was never drawn; the pane: ${JSON.stringify(c.stdout.slice(-300))}`);
    await new Promise((r) => setTimeout(r, 50));
  }
}
const screen = (name) => drawn(name, () => true, 'the pane');

let made = 0;
async function stub(rows) {
  made += 1;
  const name = `lr${made}`;
  // `normal` with no state directory: a switch draws its line and records nothing (the test does).
  const r = await tmux(['new-session', '-d', '-s', name, '-x', '120', '-y', '40',
    `env HG_STUB_ECHO=1 ${process.execPath} ${STUB} ${JSON.stringify(JSON.stringify(rows))} normal`]);
  assert.equal(r.err, null, r.stderr);
  await drawn(name, (out) => boxOf(out) === '', 'the stub\'s empty box');
  return name;
}

/** The person at the keyboard: keys straight into the pane, none of them the ladder's. */
const person = (name, ...keys) => tmux(['send-keys', '-t', `=${name}:`, ...keys]);

/**
 * applyLadder, lifted, typing into the stub through the private server. `log` holds every capture
 * (with the box it showed, and whether it was taken with escapes: keysLook's are, and so is the look
 * before `/model`; the wait's paneLines are not) and every key of the ladder's, in order. `rec` is
 * what Claude Code has recorded: the transcript's record, the hook's, or a transcript read that never
 * comes back. `beforeKey`, `afterKey` and `onCleanupLook` (before a capture with escapes is taken:
 * after the ladder's `s`, the clean-up's) are the person's moments, and the record's, between the
 * ladder's calls.
 */
function ladderFor({ beforeKey = null, afterKey = null, onCleanupLook = null, stuckMs = budget(10_000) } = {}) {
  const log = [];
  const rec = { transcript: false, hook: null, hang: false };
  const run = async (cmd, args) => {
    if (cmd !== 'tmux') return { err: new Error(`not tmux: ${cmd}`), stdout: '', stderr: '' };
    if (args[0] === 'capture-pane') {
      const e = { look: true, escapes: args.includes('-e'), box: null };
      if (e.escapes && onCleanupLook) await onCleanupLook(rec);
      log.push(e);
      const c = await tmux(args);
      if (!c.err) e.box = boxOf(c.stdout);
      return c;
    }
    if (args[0] === 'send-keys') {
      const key = args[args.length - 1];
      if (beforeKey) await beforeKey(key);
      log.push({ key });
      const r = await tmux(args);
      if (afterKey) await afterKey(key);
      return r;
    }
    return tmux(args);
  };
  // The look before `/model`'s Enter, once the stub has drawn the `/model` the ladder typed.
  const enterAfterLook = async (name) => {
    await drawn(name, (out) => boxOf(out) === '/model', 'the typed `/model`');
    await run('tmux', ['capture-pane', '-p', '-t', `=${name}:`]);
    const en = await run('tmux', ['send-keys', '-t', `=${name}:`, 'Enter']);
    if (en.err) return { failed: { ok: false, code: 500, message: `tmux: ${en.stderr.trim()}` } };
    return {};
  };
  const { applyLadder, ladderSwitchRecorded } = lift(['applyLadder', 'paneLines', 'SUBMIT_BEAT_MS', 'PICKER_WAIT_MS', 'LADDER_FEEDBACK_MS', 'MAX_CURSOR_MOVES'], {
    run,
    sleep: (ms) => new Promise((r) => setTimeout(r, ms)),
    Date,
    process: {
      env: {
        HUGINN_APPD_PICKER_WAIT_MS: String(budget(10_000)),
        HUGINN_APPD_PICKER_MOVE_MS: String(budget(10_000)),
        HUGINN_APPD_LADDER_FEEDBACK_MS: '600',
      },
    },
    typing,
    headroomLib,
    paneLib: pane,
    parseModelPicker: pane.parseModelPicker,
    modelPickerShown: pane.modelPickerShown,
    detectPrompt: pane.detectPrompt,
    enterAfterLook,
    readSessionState: () => ({ sessionId: SID, transcript: FILE }),
    transcriptPath: () => FILE,
    transcriptSize: () => 0,
    transcriptSlice: () => null,
    transcriptSliceAsync: async () => {
      if (rec.hang) return new Promise(() => { });
      return rec.transcript ? { buf: Buffer.from(RECORD), size: SIZE + Buffer.byteLength(RECORD), start: SIZE }
        : { buf: Buffer.alloc(0), size: SIZE, start: SIZE };
    },
    fs: { promises: { stat: async () => ({ size: SIZE }) } },
    path,
    log: () => { },
    setTimeout,
    clearTimeout,
    BG_SCAN_STUCK_MS: stuckMs,
    modelswitch: { readSwitch: () => rec.hook },
    STATE_DIR: '/nonexistent',
  }, {
    helpers: ['PICKER_LATE_MS', 'PICKER_MOVE_MS', 'PICKER_CLOSE_MS', 'PICKER_ESCAPES',
      'headroomRead', 'ladderSwitchRecorded', 'localCommandOutput', 'LADDER_FEEDBACK_RE'],
  });
  // The transcript read the wait and the clean-up make, as it reads now.
  return { applyLadder, log, recorded: () => ladderSwitchRecorded(FILE, SIZE, 'opus') };
}
/** The ladder's keys after the log entry `mark`, in order. */
const keysAfter = (log, mark) => log.slice(log.indexOf(mark) + 1).filter((e) => e.key).map((e) => e.key);

/**
 * The gap: the picker takes the daemon's `s` and switches with no dialog, a person types a lone `s`
 * into the redrawn box before the wait's first look at it, and Claude Code's record of the switch
 * (`late(rec)`) comes only at the clean-up, once the wait has stopped reading.
 */
async function personsSAfterLateRecord(late, opts = {}) {
  const name = await stub(WITH_OPUS);
  let typed = false;
  let came = false;
  const { applyLadder, log, recorded } = ladderFor({
    ...opts,
    afterKey: async (key) => {
      if (key !== 's' || typed) return;
      await drawn(name, bare, 'the box back after the picker took the daemon\'s `s`');
      await person(name, '-l', '--', 's');
      await drawn(name, (out) => boxOf(out) === 's', 'the person\'s `s`');
      typed = true;
    },
    onCleanupLook: async (rec) => {
      if (!typed || came) return;
      came = true;
      late(rec);
    },
  });
  const r = await applyLadder(name, 'opus');
  assert.ok(typed, 'the person typed `s` after the switch');
  assert.ok(came, 'the record came at the clean-up');
  const s = log.find((e) => e.key === 's');
  const first = log.slice(log.indexOf(s) + 1).find((e) => e.look);
  assert.equal(first.escapes, false, `the wait looked before the clean-up did: ${JSON.stringify(log)}`);
  assert.equal(first.box, 's', `the wait's first look at the box saw the person's \`s\`: ${JSON.stringify(log)}`);
  assert.match(r.reason, /recorded no switch/, r.reason);
  assert.deepEqual(keysAfter(log, s), [], `no key on the person's \`s\`: ${JSON.stringify(log)}`);
  assert.equal(boxOf(await screen(name)), 's', 'the person\'s `s` is still in the box');
  return recorded;
}

test('1. a switch with no `Switch model?` whose transcript record comes after a person\'s lone `s` is in the box: no C-u, and the `s` stays', async () => {
  const recorded = await personsSAfterLateRecord((rec) => { rec.transcript = true; });
  // The record reads as the switch, not as a read that did not come back (that is 3.).
  assert.equal(await recorded(), true, 'the late transcript record reads as Claude Code\'s record of the switch');
});

test('2. the same with the hook\'s record of the switch coming late: no C-u, and the `s` stays', async () => {
  const recorded = await personsSAfterLateRecord((rec) => {
    rec.hook = { v: 1, sessionId: SID, from: null, to: 'Opus (1M context)', source: 'picker', ts: Date.now() };
  });
  // The transcript holds no record here: the hook's record alone decided.
  assert.equal(await recorded(), false, 'the transcript holds no record of the switch');
});

test('3. a clean-up read of the record that does not come back: unsure, no C-u, and the `s` stays', async () => {
  await personsSAfterLateRecord((rec) => { rec.hang = true; }, { stuckMs: budget(1_500) });
});

test('4. GUARD: the daemon\'s own lone `s`, which missed the picker, with no switch recorded, still gets C-u', async () => {
  // The person closes the picker between the ladder's last look and its `s`, so the `s` lands in
  // the box; no record ever comes, and the clean-up clears the box the daemon typed into.
  const name = await stub(WITH_OPUS);
  const { applyLadder, log } = ladderFor({
    beforeKey: async (key) => {
      if (key !== 's') return;
      await person(name, 'Escape');
      await drawn(name, (out) => boxOf(out) === '' && !/Select model/.test(out), 'the picker closed by the person');
    },
    afterKey: async (key) => {
      if (key === 's') await drawn(name, (out) => boxOf(out) === 's', 'the daemon\'s `s` in the box');
    },
  });
  const r = await applyLadder(name, 'opus');
  assert.match(r.reason, /recorded no switch/, r.reason);
  const s = log.find((e) => e.key === 's');
  assert.deepEqual(keysAfter(log, s), ['C-u'], JSON.stringify(log));
  await drawn(name, (out) => boxOf(out) === '', 'the box emptied by C-u');
});
