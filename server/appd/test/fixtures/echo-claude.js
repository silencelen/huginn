#!/usr/bin/env node
'use strict';
/**
 * A stand-in for Claude Code while it starts. At first its terminal is as the shell left it: what is typed is shown by the
 * terminal itself, and kept there. Claude Code 2.1.355 turns that off 0.03 to 0.08 s after it was started, 0.13 s where it
 * comes from the disk (0.17 s at worst), and draws its box 0.36 to 0.52 s after the start. Only then does it ask for marks
 * around a paste: of what is typed before that, and after the echo, each line is a message of its own.
 *
 * The times count from when the message is sent, however late that is on a busy machine. Env:
 *   HG_ECHO_OUT     gets each message that is submitted, with a `!` in front of one from shell mode; `<out>.early` what was
 *                   read before the box. `<out>.up` is there from when this runs, and whoever sends the message makes `<out>.sent`
 *   HG_ECHO_RAW_MS  so long after that the echo goes off; 0: it is off from the start; 'never'
 *   HG_ECHO_BOX_MS  so long after that the box is drawn; 'never'; 'other': from the start there is another screen, which
 *                   shows what is typed itself
 *   HG_ECHO_ASK_MS  so long after that it asks whether the folder is trusted; the Enter that answers this draws the box
 *   HG_ECHO_END_MS  so long after that it ends; 'told': once `<out>.end` is there; not set: never
 *   HG_ECHO_HOLDS   what stands in the box when that is drawn: somebody has typed it at the terminal, or in an editor
 */
const fs = require('node:fs');

const { HG_ECHO_OUT: OUT, HG_ECHO_RAW_MS: RAW, HG_ECHO_BOX_MS: BOX, HG_ECHO_ASK_MS: ASK, HG_ECHO_END_MS: END, HG_ECHO_HOLDS: HOLDS = '' } = process.env;
const RULE = '─'.repeat(78);
let drawn = false;
let asks = false;
let pasting = false;                                           // between the marks of a paste
let box = HOLDS;
let caret = '❯';                                               // or `!`, in shell mode
const draw = () => process.stdout.write(`\x1b[?2004h\x1b[?25l\n${RULE}\n${caret} ${box.replace(/\n/g, '\n  ')}\n${RULE}\n  [fake] Opus 5.6 · ctx 4%\n  ${caret === '!' ? '! for shell mode' : '⏵⏵ auto mode on (shift+tab to cycle)'}\n`);
const ask = () => {
  asks = true;
  process.stdout.write(`\x1b[?2004h\x1b[?25l\n${RULE}\n Accessing workspace:\n\n │ ${process.cwd()}\n\n Files here can run code without asking. Learn more\n\n ❯ No, exit\n   Yes, I trust this folder\n\n enter to confirm · esc to cancel\n`);
};
const submit = () => { if (box) fs.appendFileSync(OUT, `${caret === '!' ? '!' : ''}${box}\n`); box = ''; caret = '❯'; };

function read() {
  process.stdin.setRawMode(true);
  process.stdin.setEncoding('utf8');
  process.stdin.on('data', (d) => {
    if (d === '\x04') process.exit();                          // so `script` says that its own terminal is gone
    if (asks && d === '\r') { asks = false; drawn = true; process.stdout.write('\x1b[2J\x1b[H'); draw(); return; }
    if (!drawn) fs.appendFileSync(`${OUT}.early`, d);
    for (const c of d.split(/(\x1b\[20[01]~)/).flatMap((part) => (part.startsWith('\x1b[20') ? [part] : [...part]))) {
      if (c.startsWith('\x1b[20')) pasting = c === '\x1b[200~';
      else if (c === '\n' || (c === '\r' && pasting)) box += '\n';             // typed with the echo on, an Enter is none
      else if (c === '\r') submit();
      else if (c === '!' && !box) caret = '!';
      else box += c;
    }
    if (BOX === 'other') process.stdout.write(d); else if (drawn) draw();
  });
}
const wait = (ms) => new Promise((ok) => { setTimeout(ok, ms); });
const told = async (what) => { while (!fs.existsSync(`${OUT}.${what}`)) await wait(5); };

(async () => {
  if (RAW === '0') read();
  if (BOX === 'other') { drawn = true; process.stdout.write('\x1b[?25l  Fast mode\r\n\r\n  esc to cancel\r\n'); }
  fs.writeFileSync(`${OUT}.up`, '');
  await told('sent');
  if (Number(RAW)) setTimeout(read, Number(RAW));
  if (Number(ASK)) setTimeout(ask, Number(ASK));
  if (Number(BOX)) setTimeout(() => { box = box.trimEnd(); drawn = true; draw(); }, Number(BOX));
  if (!END) return;
  await (END === 'told' ? told('end') : wait(Number(END)));
  process.stdout.write('No conversation found\r\n');
  process.exit(1);
})();
