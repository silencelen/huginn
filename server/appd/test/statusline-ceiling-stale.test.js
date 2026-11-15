'use strict';
// The ceiling source has the sanity guard the settings source has (G5 step 1,
// hostile check): a reading already past a recorded ceiling is not measured by it.
//
// effectiveContext takes the RECORDED ceiling first, ahead of a /context table,
// and had nothing that checked the reading could be running under it. The record is
// keyed by tmux name and written only by appd's own launches, so it goes stale
// whenever the process in the pane was started another way: a member's `claude`
// exits to the `exec "$SHELL" -l` tail and is started again by hand, or a restore
// whose persona could not be written falls back to the plain resume (no flag, and
// recordCeiling(null) is a no-op, so the row keeps the old value). A session at
// 600k of a 1M window then reads 100% of 400k for the rest of its life, and the
// /context table that says otherwise is ignored. main's `settings` source has
// exactly this guard ("only while used is at or under it — a session already
// past it cannot be running under it").
// Run: node --test test/statusline-ceiling-stale.test.js

const { test } = require('node:test');
const assert = require('node:assert');
const statusline = require('../lib/statusline');

test('a reading already past the recorded ceiling is not measured against it', () => {
  const ctx = { used: 600_000, window: 1_000_000, percent: 60 };
  const out = statusline.effectiveContext(ctx, {
    ceiling: 400_000,
    // The session's own newest /context table, on this transcript: a 1M window.
    breakdown: { maxTokens: 1_000_000 },
  });
  assert.notEqual(out.windowSource, 'ceiling',
    `600k used cannot be running under a 400k ceiling, yet it reads ${out.percent}% of ${out.window} (${out.windowSource})`);
});
