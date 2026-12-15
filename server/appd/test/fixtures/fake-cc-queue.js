#!/usr/bin/env node
'use strict';
// A stand-in for Claude Code 2.1.322 mid-turn, with messages in its own input
// queue — just enough of it for the queue-edit pane script to run end to end
// through the real daemon (test/routes-queued-edit.test.js):
//
//   a bracketed paste   goes into the input (tmux sends its line ends as CR)
//   Enter               submits the input: mid-turn, that QUEUES it (an
//                       `enqueue` record), and the input empties
//   Up                  pulls every typed queued message into the input, one
//                       per line, with one `popAll` record each (same stamp);
//                       system items stay queued
//   C-u                 clears the line the cursor is on (the last)
//   BSpace              on an empty line joins it to the one before
//   Escape              would interrupt the turn: logged as INTERRUPTED
//
// The turn never ends. The `Press up to edit queued messages` hint is drawn,
// NOT dim, in an empty input while anything is queued.
//
// Env: HG_CCQ_TRANSCRIPT  the transcript the queue records are appended to
//      HG_CCQ_QUEUED      JSON array of texts queued at start
//      HG_CCQ_LOG         file each submitted message is appended to, as JSON
//      HG_CCQ_KEYS        (optional) file every byte typed at it is appended to
const fs = require('node:fs');

const TRANSCRIPT = process.env.HG_CCQ_TRANSCRIPT;
const LOG = process.env.HG_CCQ_LOG;
const KEYS = process.env.HG_CCQ_KEYS || '';
const SID = '00000000-0000-4000-8000-000000000002';
const RULE = '─'.repeat(60);
const SYSTEM = /^<(task-notification|cross-session-message)[\s>]/;

let queue = [];
let input = [''];
let pasting = false;
let buf = '';

function rec(operation, content, at = new Date().toISOString()) {
  fs.appendFileSync(TRANSCRIPT, `${JSON.stringify({
    type: 'queue-operation', operation, timestamp: at, sessionId: SID, ...(content === undefined ? {} : { content }),
  })}\n`);
}
function enqueue(text) { queue.push(text); rec('enqueue', text); }
const bare = () => input.length === 1 && input[0] === '';

function draw() {
  const box = queue.length && bare() ? ['Press up to edit queued messages'] : input;
  const rows = ['● working on it', '', RULE, ...box.map((l, i) => (i ? `  ${l}` : `❯ ${l}`)), RULE,
    '  [x] Fable 5.2 · ctx 5%', '  esc to interrupt'];
  process.stdout.write(`\u001b[2J\u001b[H${rows.join('\r\n')}\r\n`);
}

function key(k) {
  if (k === 'up') {
    const typed = queue.filter((t) => !SYSTEM.test(t));
    if (!typed.length) return;
    queue = queue.filter((t) => SYSTEM.test(t));
    const at = new Date().toISOString();
    for (const t of typed) rec('popAll', t, at);
    const lines = typed.join('\n').split('\n');
    input = bare() ? lines : [...input, ...lines];
  } else if (k === 'cu') {
    input[input.length - 1] = '';
  } else if (k === 'bs') {
    const last = input.length - 1;
    if (input[last] === '' && last > 0) input.pop();
    else input[last] = input[last].slice(0, -1);
  } else if (k === 'enter') {
    const text = input.join('\n');
    if (text.trim()) {
      enqueue(text);
      fs.appendFileSync(LOG, `${JSON.stringify(text)}\n`);
    }
    input = [''];
  } else if (k === 'esc') {
    fs.appendFileSync(LOG, `${JSON.stringify('INTERRUPTED')}\n`);
  }
}

function feed(d) {
  if (KEYS) fs.appendFileSync(KEYS, d, 'latin1');
  buf += d;
  for (;;) {
    if (!buf) break;
    if (pasting) {
      const end = buf.indexOf('\u001b[201~');
      const chunk = end === -1 ? buf : buf.slice(0, end);
      for (const ch of chunk) {
        if (ch === '\r' || ch === '\n') input.push('');
        else input[input.length - 1] += ch;
      }
      if (end === -1) { buf = ''; break; }
      buf = buf.slice(end + 6);
      pasting = false;
      continue;
    }
    if (buf.startsWith('\u001b[200~')) { pasting = true; buf = buf.slice(6); continue; }
    if (buf.startsWith('\u001b[A') || buf.startsWith('\u001bOA')) { key('up'); buf = buf.slice(3); continue; }
    if (buf[0] === '\u001b') {
      if (buf.length < 3 && /^\u001b(\[|O)?$/.test(buf)) break;   // the rest of a sequence is coming
      key('esc'); buf = buf.slice(1); continue;
    }
    const ch = buf[0];
    buf = buf.slice(1);
    if (ch === '\u0015') key('cu');
    else if (ch === '\u007f' || ch === '\b') key('bs');
    else if (ch === '\r') key('enter');
    else if (ch >= ' ') input[input.length - 1] += ch;
  }
  draw();
}

for (const t of JSON.parse(process.env.HG_CCQ_QUEUED || '[]')) enqueue(t);
process.stdout.write('\u001b[?2004h');   // ask for bracketed paste, as Claude Code does
process.stdin.setRawMode(true);
process.stdin.setEncoding('utf8');
process.stdin.on('data', feed);
draw();
