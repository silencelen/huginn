#!/usr/bin/env node
'use strict';
/**
 * A stand-in for a Claude Code that asks which account the session goes on with (2.1.355): the
 * dialog of fixtures/prompts/account-dialog-80.txt, with the caret where the keys put it.
 *
 * Up and Down move the caret (round the ends, as Claude Code's model list does), Enter takes the
 * row it is on and Escape is "Exit Claude Code", as the real one's footer says. Anything else, a
 * pasted message included, is lost without a trace.
 *
 * What was taken is appended to HG_FAKE_ACCOUNT_OUT. "Exit Claude Code" ends the process, "Change
 * login" opens a sign-in if one is asked for (below), and any other row goes on as
 * fixtures/fake-claude-bp.js, the prompt box a message can be sent into.
 *
 * Knobs (env): HG_FAKE_ACCOUNT_TRUST      1: it asks whether the folder is trusted instead (the capture
 *                                         prompts/trust-dialog-v3-80.txt), whose first row, "No, exit", ends it;
 *                                         "first": that first, always on the terminal's own screen, and then this
 *              HG_FAKE_ACCOUNT_WORK       1: it asks what becomes of the work in the background instead, as an
 *                                         `/exit` does (prompts/exit-background-work-v2-80.txt): rows 1 and 2
 *                                         end it, "Stay" goes on, and a digit takes its row
 *              HG_FAKE_ACCOUNT_WORKTREE   1: it asks what becomes of the worktree instead, as an `/exit` in one does
 *                                         (prompts/exit-worktree-80.txt): both rows end it
 *              HG_FAKE_ACCOUNT_ABOVE      1: the frame of an earlier prompt box stands above what it asks
 *              HG_FAKE_ACCOUNT_LABEL      what the prompt box it goes on with has in its top rule
 *              HG_FAKE_ACCOUNT_FULLSCREEN 1: on the terminal's alternate screen, left as it ends
 *              HG_FAKE_ACCOUNT_EXIT_MS    how long it takes to end, its exit lines printed first (the
 *                                         real one's: slash-menu/README.md); "0" ends at once
 *              HG_FAKE_ACCOUNT_LINES      0: it prints no exit lines
 *              HG_FAKE_ACCOUNT_GONE       1: what it asked goes from the screen as it ends, whatever that was
 *              HG_FAKE_ACCOUNT_LAG_MS     every key is handled this late, in order
 *              HG_FAKE_ACCOUNT_LAG_KEYS   only the first so many are, and the rest at once
 *              HG_FAKE_ACCOUNT_NAME       what the process is called instead of "claude"
 *              HG_FAKE_ACCOUNT_CODE       a file: "Change login" then opens a sign-in (its field as 2.1.355
 *                                         draws it), what is entered there is appended to the file, and an
 *                                         empty line goes on
 */
const fs = require('node:fs');
const path = require('node:path');

process.title = process.env.HG_FAKE_ACCOUNT_NAME || 'claude';        // as the real one: the daemon looks for it by name
const OUT = process.env.HG_FAKE_ACCOUNT_OUT || '/dev/null';
const FULLSCREEN = process.env.HG_FAKE_ACCOUNT_FULLSCREEN === '1';
const EXIT_MS = Number(process.env.HG_FAKE_ACCOUNT_EXIT_MS || 0);
const LAG = Number(process.env.HG_FAKE_ACCOUNT_LAG_MS || 0);
let late = Number(process.env.HG_FAKE_ACCOUNT_LAG_KEYS || Infinity);
const CODE = process.env.HG_FAKE_ACCOUNT_CODE || '';
const CLEAR = '\x1b[2J\x1b[H';
const capture = (file) => fs.readFileSync(path.join(__dirname, file), 'utf8').replace(/\x1b\[[0-9;]*m/g, '').replace(/\n+$/, '').split('\n');
const WORK = process.env.HG_FAKE_ACCOUNT_WORK === '1';
const WORKTREE = process.env.HG_FAKE_ACCOUNT_WORKTREE === '1';
const RULE = '─'.repeat(80);
const ABOVE = process.env.HG_FAKE_ACCOUNT_ABOVE === '1' ? `${RULE}\n❯ \n${RULE}\n  ? for shortcuts` : '● an answer from before';
const files = [process.env.HG_FAKE_ACCOUNT_TRUST ? 'trust-dialog-v3-80'
  : WORK ? 'exit-background-work-v2-80' : WORKTREE ? 'exit-worktree-80' : 'account-dialog-80'];
if (process.env.HG_FAKE_ACCOUNT_TRUST === 'first') files.push('account-dialog-80');
const START = /^(Exit Claude Code|Change login|Copy to |Continue, |No, exit|Yes, I trust|\d\. )/;
const text = (l) => l.replace(/^\s+(❯\s+)?/, '');
let drawn;
let rows;
let at;

/** The next question, the last one on the screen it is asked for on. */
function ask() {
  drawn = capture(`prompts/${files.shift()}.txt`).filter((l, i, all) => l || all.slice(0, i).some(Boolean));
  rows = drawn.map((l, i) => (START.test(text(l)) ? i : -1)).filter((i) => i >= 0);
  at = 0;
  if (FULLSCREEN && !files.length) process.stdout.write('\x1b[?1049h');
  render();
}

function render() {
  const out = drawn.map((l, i) => {
    const n = rows.indexOf(i);
    if (n < 0) return l;
    return n === at ? `  ❯ ${text(l)}` : `    ${text(l)}`;
  });
  process.stdout.write(`${CLEAR}${ABOVE}\n\n${out.join('\n')}`);
}

function end() {
  process.stdin.on('data', () => { });                // it still reads, and drops, what is typed
  if (FULLSCREEN) process.stdout.write('\x1b[?1049l');
  else if (process.env.HG_FAKE_ACCOUNT_GONE === '1') process.stdout.write(`${CLEAR}${ABOVE}\n`);
  else if (WORKTREE) process.stdout.write(`${CLEAR}❯ /exit\n\n✻ Keeping worktree…\n`);      // the question goes first
  if (process.stdin.isTTY) process.stdin.setRawMode(false);
  if (process.env.HG_FAKE_ACCOUNT_LINES !== '0') {
    process.stdout.write(`\n${capture('slash-menu/exit-fullscreen-exiting-v355-80x24.txt').filter((l) => l.trim()).join('\n')}\n`);
  }
  setTimeout(() => process.exit(0), EXIT_MS);
}

function goOn() {
  process.stdout.write(CLEAR);
  const label = process.env.HG_FAKE_ACCOUNT_LABEL;
  if (label) {
    const write = process.stdout.write.bind(process.stdout);
    process.stdout.write = (s) => write(String(s).replace(/^─+(?=\n❯)/m, `${'─'.repeat(60)} ${label} ─`));
  }
  require('./fake-claude-bp.js');
}

function signIn() {
  let code = '';
  const draw = () => process.stdout.write(`${CLEAR}${ABOVE}\n\n  Login\n\n  Paste code here if prompted\n  >${code}\n\n  esc to go back`);
  const typed = (d) => {
    for (const k of String(d).replace(/\x1b\[20[01]~/g, '').split(/(\r)/)) {
      if (k !== '\r') { code += k; continue; }
      if (!code) { process.stdin.removeListener('data', typed); goOn(); return; }
      fs.appendFileSync(CODE, `${code}\n`);
      code = '';
    }
    draw();
  };
  process.stdin.on('data', typed);
  draw();
}

function take(n) {
  fs.appendFileSync(OUT, `${text(drawn[rows[n]])}\n`);
  if (files.length && !/\bexit\b/i.test(text(drawn[rows[n]]))) {
    process.stdout.write(`${CLEAR}${ABOVE}\n`);
    ask();
    return;
  }
  taken = true;
  process.stdin.removeListener('data', onData);
  if (WORKTREE || /\bexit\b/i.test(text(drawn[rows[n]]))) end();
  else if (n === 1 && CODE) signIn();
  else goOn();
}

let taken = false;
function keys(d) {
  if (d.includes('\x1b[200~')) {                   // a paste: lost, but an Enter behind it is an Enter
    const close = d.lastIndexOf('\x1b[201~');
    d = close < 0 ? '' : d.slice(close + 6);
  }
  // Keys that piled up arrive in one read, and each is a key of its own.
  for (const k of d.match(/\x1b[[O][A-D]|\x1b|\r|\n|[^\x1b\r\n]+/g) || []) {
    if (taken) return;
    if (/^\x1b[[O]A$/.test(k)) { at = (at + rows.length - 1) % rows.length; render(); }
    if (/^\x1b[[O]B$/.test(k)) { at = (at + 1) % rows.length; render(); }
    if (k === '\x1b') take(0);
    if (k === '\r' || k === '\n') take(at);
    if ((WORK || WORKTREE) && Number(k) >= 1 && Number(k) <= rows.length) take(Number(k) - 1);
  }
}
function onData(d) {
  if (LAG > 0 && late-- > 0) setTimeout(() => { if (!taken) keys(d); }, LAG); else keys(d);
}

if (process.stdin.isTTY) process.stdin.setRawMode(true);
process.stdin.setEncoding('utf8');
process.stdin.on('data', onData);
process.stdout.write('\x1b[?2004h');
process.stdin.resume();
ask();
