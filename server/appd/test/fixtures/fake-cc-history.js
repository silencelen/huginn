#!/usr/bin/env node
'use strict';
// A stand-in for Claude Code mid-turn with NOTHING typed in its own input
// queue, for test/routes-queue-gone.test.js: what a queue edit meets when the
// message it was asked about has already left.
//
//   Up       in an empty input, recalls the last prompt from the history (and
//            writes no queue record, as Claude Code does); otherwise nothing
//   C-u      clears the line the cursor is on (the last)
//   BSpace   on an empty line joins it to the one before, else deletes a character
//
// Every byte typed at it is appended to HG_CCH_KEYS, so "nothing was typed" is
// what that file holds. HG_CCH_HISTORY is the prompt Up recalls.
//
// HG_CCH_DIALOG opens a permission dialog over the prompt, which then takes
// every key and changes nothing: `up` right after Up has recalled the line,
// `clear` right after the first C-u has cleared one.
const fs = require('node:fs');

const KEYS = process.env.HG_CCH_KEYS;
const HISTORY = process.env.HG_CCH_HISTORY || 'an earlier prompt';
const DIALOG = process.env.HG_CCH_DIALOG || '';
const ESC = String.fromCharCode(27);
const C_U = String.fromCharCode(21);
const DEL = String.fromCharCode(127);
const BS = String.fromCharCode(8);
const RULE = '─'.repeat(60);

let input = [''];
let buf = '';
let dialog = false;
const bare = () => input.length === 1 && input[0] === '';

function draw() {
  const rows = dialog
    ? ['● working on it', '', 'Do you want to create probe.txt?', '', '❯ 1. Yes', '  2. Yes, and do not ask again',
      '  3. No', '', 'Enter to select · Esc to cancel']
    : ['● working on it', '', RULE, ...input.map((l, i) => (i ? `  ${l}` : `❯ ${l}`)), RULE,
      '  [x] Fable 5.2 · ctx 5%', '  esc to interrupt'];
  process.stdout.write(`${ESC}[2J${ESC}[H${rows.join('\r\n')}\r\n`);
}

function feed(d) {
  fs.appendFileSync(KEYS, d, 'latin1');
  buf += d;
  while (buf) {
    if (buf.startsWith(`${ESC}[A`) || buf.startsWith(`${ESC}OA`)) {
      if (!dialog && bare()) input = HISTORY.split('\n');
      if (DIALOG === 'up') dialog = true;
      buf = buf.slice(3);
      continue;
    }
    if (buf[0] === ESC && buf.length < 3) break;   // the rest of a sequence is coming
    const ch = buf[0];
    buf = buf.slice(1);
    if (dialog) continue;   // the dialog takes the key
    if (ch === C_U) {
      input[input.length - 1] = '';
      if (DIALOG === 'clear') dialog = true;
    } else if (ch === DEL || ch === BS) {
      const last = input.length - 1;
      if (input[last] === '' && last > 0) input.pop();
      else input[last] = input[last].slice(0, -1);
    }
  }
  draw();
}

process.stdin.setRawMode(true);
process.stdin.setEncoding('latin1');
process.stdin.on('data', feed);
draw();
