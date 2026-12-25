'use strict';
// After the Enter the daemon looks for a second whether the prompt box has let go of the message. A daemon that was
// held up itself for that long (a disk that stands still) has one picture, from before the hold, and must not say
// "not sent" by it: whoever sends the message again sends it twice.
//
// The daemon's own confirmSubmitted, on a clock of its own. `took` is how long each look at the pane takes, and
// `slept` how long each pause between two looks: 20 ms and 100 ms where nothing is held up.

const { test } = require('node:test');
const assert = require('node:assert');
const { lift } = require('./appd-lift');
const typing = require('../lib/typing');

const TEXT = 'and what about the other two files?';
const RULE = '─'.repeat(80);
const box = (holds) => ['● done', RULE, `❯ ${holds}`, RULE, '  ? for shortcuts'];
const STILL_THERE = box(TEXT);
const GONE = box('');

/** What it answers, how long that took and how many looks. `pictures(n, ms)` is the pane at look n, `ms` after the Enter. */
async function confirm(pictures, { took = () => 20, slept = () => 100, bound } = {}) {
  let now = 1_700_000_000_000;
  const from = now;
  let looks = 0;
  let pauses = 0;
  const { fns } = lift(['confirmSubmitted'], {
    typing,
    Date: class extends Date { static now() { return now; } },
    sleep: async (ms) => { pauses++; now += Math.max(ms, slept(pauses)); },
    capturePaneLines: async () => { looks++; const seen = pictures(looks, now - from); now += took(looks); return seen; },
  });
  const { ok, lines } = await fns.confirmSubmitted('build', TEXT, ...(bound ? [bound] : []));
  return { ok, ms: now - from, looks, lines };
}

test('one hold, however long and wherever it falls, does not make a message that went one that was not sent', async () => {
  // Claude Code had taken it by the end of the hold, or takes it a moment after that.
  for (const hold of [1_200, 8_000, 60_000]) {
    for (const at of [1, 3, 9]) {
      const how = `held ${hold} ms at look ${at}`;
      const inLook = await confirm((n) => (n <= at ? STILL_THERE : GONE), { took: (n) => (n === at ? hold : 20) });
      assert.equal(inLook.ok, true, how);
      const late = await confirm((n) => (n <= at + 3 ? STILL_THERE : GONE), { took: (n) => (n === at ? hold : 20) });
      assert.equal(late.ok, true, `${how}, and Claude Code with it`);
      const inPause = await confirm((n) => (n <= at + 1 ? STILL_THERE : GONE), { slept: (n) => (n === at ? hold : 100) });
      assert.equal(inPause.ok, true, `held ${hold} ms after look ${at}`);
    }
  }
});

test('where nothing is held up, a message that stays in the box is told of after that second', async () => {
  const { ok, ms, looks, lines } = await confirm(() => STILL_THERE);
  assert.equal(ok, false);
  assert.ok(ms >= typing.SUBMIT_CONFIRM_MS && ms < typing.SUBMIT_CONFIRM_MS + 150, `${ms} ms, ${looks} looks`);
  assert.deepEqual(lines, STILL_THERE, 'with the pane as it was then');
  const slow = await confirm(() => STILL_THERE, { bound: 4_000 });
  assert.ok(slow.ms >= 4_000 && slow.ms < 4_150, `a pane slow to draw has its own time: ${slow.ms} ms`);
  // A busy host, not a held one.
  const busy = await confirm(() => STILL_THERE, { took: () => 150 });
  assert.ok(busy.ms < typing.SUBMIT_CONFIRM_MS + 300, `${busy.ms} ms, ${busy.looks} looks`);
  assert.equal((await confirm(() => GONE)).looks, 1, 'and one that went at once at the first look');
});

test('after a hold it is told of too, a few looks later', async () => {
  const { ok, ms } = await confirm(() => STILL_THERE, { took: (n) => (n === 1 ? 3_000 : 20) });
  assert.equal(ok, false);
  assert.ok(ms > 3_300 && ms < 4_000, `${ms} ms`);
});

test('a host that is held up at every look does not keep it for good, nor does a tmux that gives no picture', async () => {
  const held = await confirm(() => STILL_THERE, { took: () => 700 });
  assert.equal(held.ok, false);
  assert.ok(held.looks >= 3 && held.looks <= 6, `${held.looks} looks, ${held.ms} ms`);
  const blind = await confirm(() => null, { took: () => 10_000 });
  assert.deepEqual([blind.ok, blind.looks, blind.lines], [false, 1, null]);
  assert.ok((await confirm(() => null)).ms < typing.SUBMIT_CONFIRM_MS + 150);
});
