'use strict';

// The model switch's clean-up keys, on the stub picker that draws what is typed into its box as
// Claude Code does (fixtures/stub-picker.js with HG_STUB_ECHO), in a private tmux server, with
// applyLadder lifted and its off-loop reads stubbed:
// 1. `/model` typed and tmux refused its Enter (fail()'s escapeFirst): the Escape goes only on a
//    look, taken after every await, that shows the box holding exactly `/model`; C-u on a look of
//    its own; never Enter.
// 2. A person's words typed into the box before that look: no key at all, and the words stay.
// 3. A look that does not come back: no key at all.
// 4. A lone `s` is the daemon's own only when this attempt typed it: the person's `s`, typed after
//    the clean-up's Escape closed the picker, gets no C-u;
// 5. the daemon's own `s`, which missed the picker, still does.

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

const SOCK = `huginn-escape-${process.pid}`;
const STUB = path.join(__dirname, 'fixtures', 'stub-picker.js');
const SID = 'sid-escape';
const FILE = '/nonexistent/projects/escape/sid-escape.jsonl';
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
  const name = `esc${made}`;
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
 * (with the box it showed) and every key of the ladder's, in order; a refused Enter is in it too,
 * so a key after it went on a look only when a capture follows it. `onRefused`, `beforeKey` and
 * `afterKey` are the person's moments between the ladder's calls.
 */
function ladderFor({ refuseEnter = false, onRefused = null, beforeKey = null, afterKey = null } = {}) {
  const log = [];
  const io = { unread: false };
  const run = async (cmd, args) => {
    if (cmd !== 'tmux') return { err: new Error(`not tmux: ${cmd}`), stdout: '', stderr: '' };
    if (args[0] === 'capture-pane') {
      const e = { look: true, box: null };
      log.push(e);
      if (io.unread) return { err: new Error('capture-pane did not answer'), stdout: '', stderr: 'no answer' };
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
    if (refuseEnter) {
      log.push({ key: 'Enter', refused: true });
      if (onRefused) await onRefused(io);
      return { failed: { ok: false, code: 500, message: 'tmux: no server running' } };
    }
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
/** The ladder's keys after the log entry `mark`, in order. */
const keysAfter = (log, mark) => log.slice(log.indexOf(mark) + 1).filter((e) => e.key && !e.refused).map((e) => e.key);

test('1. `/model` typed and its Enter refused: Escape on a look that shows the box holding `/model`, then C-u on its own look, never Enter', async () => {
  const name = await stub(WITH_OPUS);
  const { applyLadder, log } = ladderFor({ refuseEnter: true });
  const r = await applyLadder(name, 'opus');
  assert.match(r.reason, /could not submit \/model/, r.reason);
  const refused = log.find((e) => e.refused);
  assert.deepEqual(keysAfter(log, refused), ['Escape', 'C-u'], JSON.stringify(log));
  const rest = log.slice(log.indexOf(refused) + 1);
  for (const k of ['Escape', 'C-u']) {
    const i = rest.findIndex((e) => e.key === k);
    assert.ok(i > 0 && rest[i - 1].look, `${k} goes on a look taken after the refused Enter: ${JSON.stringify(rest)}`);
    assert.equal(rest[i - 1].box, '/model', `the look before ${k} shows the box holding exactly \`/model\``);
  }
  await drawn(name, (out) => boxOf(out) === '', 'the box emptied by C-u');
});

test('2. a person\'s words typed into the box before that look: no Escape, no C-u, and the words stay', async () => {
  const cases = [
    ['words after the daemon\'s `/model`', [['-l', '--', ' and the backup check after']], '/model and the backup check after'],
    ['the box cleared and a message begun', [['C-u'], ['-l', '--', 'fix the flaky test first']], 'fix the flaky test first'],
  ];
  for (const [what, keys, box] of cases) {
    const name = await stub(WITH_OPUS);
    const { applyLadder, log } = ladderFor({
      refuseEnter: true,
      onRefused: async () => {
        for (const k of keys) await person(name, ...k);
        await drawn(name, (out) => boxOf(out) === box, `${what}: the person's draft`);
      },
    });
    const r = await applyLadder(name, 'opus');
    assert.match(r.reason, /could not submit \/model/, `${what}: ${r.reason}`);
    assert.deepEqual(keysAfter(log, log.find((e) => e.refused)), [], `${what}: ${JSON.stringify(log)}`);
    assert.equal(boxOf(await screen(name)), box, `${what}: the draft is untouched`);
  }
});

test('3. a look that does not come back after the refused Enter: no key, and `/model` is left where it is', async () => {
  const name = await stub(WITH_OPUS);
  const { applyLadder, log } = ladderFor({ refuseEnter: true, onRefused: async (io) => { io.unread = true; } });
  const r = await applyLadder(name, 'opus');
  assert.match(r.reason, /could not submit \/model/, r.reason);
  const refused = log.find((e) => e.refused);
  assert.deepEqual(keysAfter(log, refused), [], JSON.stringify(log));
  assert.ok(log.slice(log.indexOf(refused) + 1).some((e) => e.look), 'the clean-up did look');
  assert.equal(boxOf(await screen(name)), '/model', 'nothing reached the box');
});

test('4. a lone `s` the person typed after the clean-up\'s Escape closed the picker gets no C-u', async () => {
  // The picker offers no opus row: fail()'s Escape, on a look that shows the picker, closes it; the
  // person types `s` into the empty box before the look that decides C-u.
  const name = await stub(NO_OPUS);
  let typed = false;
  const { applyLadder, log } = ladderFor({
    afterKey: async (key) => {
      if (key !== 'Escape' || typed) return;
      await drawn(name, (out) => boxOf(out) === '' && !/Select model/.test(out), 'the picker closed by Escape');
      await person(name, '-l', '--', 's');
      await drawn(name, (out) => boxOf(out) === 's', 'the person\'s `s`');
      typed = true;
    },
  });
  const r = await applyLadder(name, 'opus');
  assert.match(r.reason, /offers no opus row/, r.reason);
  assert.ok(typed, 'the person typed `s` after the Escape');
  assert.equal(log.some((e) => e.key === 's'), false, 'the ladder never typed `s`');
  const esc = log.find((e) => e.key === 'Escape');
  assert.equal(log[log.indexOf(esc) - 1].look, true, 'the Escape went on a look');
  assert.deepEqual(keysAfter(log, esc), [], JSON.stringify(log));
  assert.equal(boxOf(await screen(name)), 's', 'the person\'s `s` is still in the box');
});

test('5. the daemon\'s own lone `s`, which missed the picker, still gets C-u', async () => {
  // The person closes the picker between the ladder's last look and its `s`, so the `s` lands in
  // the box; no switch is recorded, and fail() clears the box the daemon typed into.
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
  assert.deepEqual(keysAfter(log, log.find((e) => e.key === 's')), ['C-u'], JSON.stringify(log));
  await drawn(name, (out) => boxOf(out) === '', 'the box emptied by C-u');
});
