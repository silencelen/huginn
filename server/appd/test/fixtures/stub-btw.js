'use strict';
// A pane for the side-question route tests: draws one captured screen
// (test/fixtures/btw/<HG_BTW_SHOW>.txt) and appends every byte typed at it to
// HG_BTW_KEYS. With HG_BTW_THEN set, an Esc redraws that screen instead, the
// way Claude Code closes its overlay; without it the pane never changes.

const fs = require('node:fs');
const path = require('node:path');
const { screen } = require(path.join(__dirname, '..', 'btw-screens.js'));

const keys = process.env.HG_BTW_KEYS;
const then = process.env.HG_BTW_THEN || '';
const draw = (name) => process.stdout.write('\u001b[H\u001b[2J' + screen(name).join('\r\n'));

if (process.stdin.isTTY) process.stdin.setRawMode(true);
draw(process.env.HG_BTW_SHOW);
let closed = false;
process.stdin.on('data', (b) => {
  fs.appendFileSync(keys, b);
  if (then && !closed && b.includes(0x1b)) { closed = true; draw(then); }
});
