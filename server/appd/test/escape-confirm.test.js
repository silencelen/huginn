'use strict';

// A hostile check of the model switch's clean-up keys (fail(), keysLook's whose() and ownS) on the
// stub picker that draws what is typed into its box as Claude Code does (fixtures/stub-picker.js
// with HG_STUB_ECHO), in a private tmux server, with applyLadder lifted and its off-loop reads
// stubbed so that no switch record is ever found:
// 1. FINDING: once the `Switch model?` dialog the daemon's `s` raised has been seen and answered,
//    that `s` was the picker's, so a lone `s` in the box is a person's; ownS still counts it as the
//    daemon's, and fail() sends C-u into it.
// 2. FINDING: once the daemon's `/model` was submitted (the picker opened and took the `s`), a box
//    holding exactly `/model` is a person's; whose() still reads it as the daemon's ('model'), and
//    fail() sends C-u into it.
// 3. GUARD: ownS belongs to one attempt: a run in another session that has typed its `s` part way
//    through this one's clean-up does not make a person's lone `s` here the daemon's.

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

const SOCK = `huginn-escconf-${process.pid}`;
const STUB = path.join(__dirname, 'fixtures', 'stub-picker.js');
const SID = 'sid-escconf';
const FILE = '/nonexistent/projects/escconf/sid-escconf.jsonl';
const ENV = { ...process.env };
delete ENV.TMUX;
delete ENV.TMUX_PANE;

const NO_OPUS = [{ label: 'Fable', desc: 'Fable 5.1', current: true }, { label: 'Sonnet', desc: 'Sonnet 5' }];
const WITH_OPUS = [{ label: 'Fable', desc: 'Fable 5.1', current: true }, { label: 'Opus (1M context)', desc: 'Opus 5' }];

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
async function stub(rows, mode = 'normal') {
  made += 1;
  const name = `ec${made}`;
  const r = await tmux(['new-session', '-d', '-s', name, '-x', '120', '-y', '40',
    `env HG_STUB_ECHO=1 ${process.execPath} ${STUB} ${JSON.stringify(JSON.stringify(rows))} ${mode}`]);
  assert.equal(r.err, null, r.stderr);
  await drawn(name, (out) => boxOf(out) === '', 'the stub\'s empty box');
  return name;
}

/** The person at the keyboard: keys straight into the pane, none of them the ladder's. */
const person = (name, ...keys) => tmux(['send-keys', '-t', `=${name}:`, ...keys]);

/**
 * applyLadder, lifted, typing into the stubs through the private server. `log` holds every capture
 * (with its target and the box it showed) and every key of the ladder's, in order. `afterKey(key,
 * target)` and `onLook(target)` (before the capture is taken) are the person's moments, and the
 * other session's, between the ladder's calls.
 */
function ladderFor({ afterKey = null, onLook = null } = {}) {
  const log = [];
  const run = async (cmd, args) => {
    if (cmd !== 'tmux') return { err: new Error(`not tmux: ${cmd}`), stdout: '', stderr: '' };
    const t = args[args.indexOf('-t') + 1];
    if (args[0] === 'capture-pane') {
      if (onLook) await onLook(t);
      const e = { look: true, t, box: null };
      log.push(e);
      const c = await tmux(args);
      if (!c.err) e.box = boxOf(c.stdout);
      return c;
    }
    if (args[0] === 'send-keys') {
      const key = args[args.length - 1];
      log.push({ key, t });
      const r = await tmux(args);
      if (afterKey) await afterKey(key, t);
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
  const { applyLadder } = lift(['applyLadder', 'paneLines', 'SUBMIT_BEAT_MS', 'PICKER_WAIT_MS', 'LADDER_FEEDBACK_MS', 'MAX_CURSOR_MOVES'], {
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
    parseModelPicker: pane.parseModelPicker,
    modelPickerShown: pane.modelPickerShown,
    detectPrompt: pane.detectPrompt,
    enterAfterLook,
    readSessionState: () => ({ sessionId: SID, transcript: FILE }),
    transcriptPath: () => FILE,
    transcriptSize: () => 0,
    transcriptSlice: () => null,
    transcriptSliceAsync: async () => ({ buf: Buffer.alloc(0), size: 4096, start: 4096 }),
    fs: { promises: { stat: async () => ({ size: 4096 }) } },
    path,
    log: () => { },
    setTimeout,
    clearTimeout,
    BG_SCAN_STUCK_MS: budget(10_000),
    modelswitch: { readSwitch: () => null },
    STATE_DIR: '/nonexistent',
  }, {
    helpers: ['PICKER_LATE_MS', 'PICKER_MOVE_MS', 'PICKER_CLOSE_MS', 'PICKER_ESCAPES',
      'headroomRead', 'ladderSwitchRecorded', 'localCommandOutput', 'LADDER_FEEDBACK_RE'],
  });
  return { applyLadder, log };
}
/** The ladder's keys into the same pane as the log entry `mark`, after it, in order. */
const keysAfter = (log, mark) => log.slice(log.indexOf(mark) + 1).filter((e) => e.key && e.t === mark.t).map((e) => e.key);

test('1. FINDING: a person\'s lone `s`, typed after the `Switch model?` the daemon\'s `s` raised was answered, gets C-u when no switch is recorded', async () => {
  // The dialog on screen proves the picker took the daemon's `s`: an `s` in the box after it is a person's.
  const name = await stub(WITH_OPUS, 'confirm');
  let sent = false;
  let typed = false;
  const { applyLadder, log } = ladderFor({
    afterKey: async (key) => {
      if (key === 's' && !sent) {
        sent = true;
        await drawn(name, (out) => /Switch model\?/.test(out), 'the `Switch model?` the daemon\'s `s` raised');
      } else if (key === 'Enter' && sent && !typed) {
        await drawn(name, bare, 'the box back after the dialog\'s Yes');
        await person(name, '-l', '--', 's');
        await drawn(name, (out) => boxOf(out) === 's', 'the person\'s `s`');
        typed = true;
      }
    },
  });
  const r = await applyLadder(name, 'opus');
  assert.match(r.reason, /recorded no switch/, r.reason);
  assert.ok(typed, 'the person typed `s` after the dialog was answered');
  const s = log.find((e) => e.key === 's');
  const yes = log.slice(log.indexOf(s) + 1).find((e) => e.key === 'Enter');
  assert.ok(yes, `the daemon answered the dialog: ${JSON.stringify(log)}`);
  assert.deepEqual(keysAfter(log, yes), [], `no key on the person's \`s\`: ${JSON.stringify(log)}`);
  assert.equal(boxOf(await screen(name)), 's', 'the person\'s `s` is still in the box');
});

test('2. FINDING: a person\'s own `/model`, typed after the daemon\'s `/model` was submitted and its `s` taken, gets C-u when no switch is recorded', async () => {
  // The picker opened, so the daemon's `/model` left the box: a box holding exactly `/model` after it is a person's.
  const name = await stub(WITH_OPUS);
  let typed = false;
  const { applyLadder, log } = ladderFor({
    afterKey: async (key) => {
      if (key !== 's' || typed) return;
      await drawn(name, bare, 'the picker closed by the daemon\'s `s`');
      await person(name, '-l', '--', '/model');
      await drawn(name, (out) => boxOf(out) === '/model', 'the person\'s `/model`');
      typed = true;
    },
  });
  const r = await applyLadder(name, 'opus');
  assert.match(r.reason, /recorded no switch/, r.reason);
  assert.ok(typed, 'the person typed `/model` after the switch closed the picker');
  assert.deepEqual(keysAfter(log, log.find((e) => e.key === 's')), [], `no key on the person's \`/model\`: ${JSON.stringify(log)}`);
  assert.equal(boxOf(await screen(name)), '/model', 'the person\'s `/model` is still in the box');
});

test('3. GUARD: ownS belongs to one attempt: another session\'s run that typed its `s` part way through this clean-up does not make a person\'s lone `s` here the daemon\'s', async () => {
  // Here the picker offers no opus row: fail()'s Escape closes it and the person types `s`. Before the
  // look that decides C-u, the other session's run starts, has its `s` taken (its ownS), and waits.
  const here = await stub(NO_OPUS);
  const there = await stub(WITH_OPUS);
  const T = { here: `=${here}:`, there: `=${there}:` };
  let thereS = false;
  let thereRun = null;
  let seen = null;
  const thereTyped = new Promise((r) => { seen = r; });
  let done = null;
  const hereOver = new Promise((r) => { done = r; });
  let typed = false;
  let ladder = null;
  ladder = ladderFor({
    afterKey: async (key, t) => {
      if (t === T.there && key === 's') { thereS = true; return; }
      if (t !== T.here || key !== 'Escape' || typed) return;
      await drawn(here, bare, 'the picker here closed by Escape');
      await person(here, '-l', '--', 's');
      await drawn(here, (out) => boxOf(out) === 's', 'the person\'s `s` here');
      typed = true;
      thereRun = ladder.applyLadder(there, 'opus');
      await thereTyped;
    },
    onLook: async (t) => {
      if (t !== T.there || !thereS || !seen) return;
      const go = seen;
      seen = null;
      go();
      await hereOver;
    },
  });
  const { log } = ladder;
  const r = await ladder.applyLadder(here, 'opus');
  done();
  const r2 = await thereRun;
  assert.match(r.reason, /offers no opus row/, r.reason);
  assert.ok(typed, 'the person typed `s` here after the Escape');
  assert.equal(log.some((e) => e.key === 's' && e.t === T.here), false, 'the run here never typed `s`');
  const esc = log.find((e) => e.key === 'Escape' && e.t === T.here);
  const thereAt = log.findIndex((e) => e.key === 's' && e.t === T.there);
  const decides = log.findIndex((e, i) => i > log.indexOf(esc) && e.look && e.t === T.here);
  assert.ok(thereAt > log.indexOf(esc) && thereAt < decides, `the other run's \`s\` went in before the look here decided: ${JSON.stringify(log)}`);
  assert.deepEqual(keysAfter(log, esc), [], JSON.stringify(log));
  assert.equal(boxOf(await screen(here)), 's', 'the person\'s `s` is still in the box here');
  assert.match(r2.reason, /recorded no switch/, r2.reason);
});
