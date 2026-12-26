#!/usr/bin/env node
'use strict';
/**
 * A stand-in for Claude Code while it starts. At first its terminal is as the shell left it: what is typed is shown by the
 * terminal itself, and kept there. Claude Code 2.1.355 turns that off 0.03 to 0.08 s after it was started, 0.13 s where it
 * comes from the disk (0.17 s at worst), and draws its box 0.36 to 0.52 s after the start. Only then does it ask for marks
 * around a paste: of what is typed before that, and after the echo, each line is a message of its own.
 *
 * The times count from when the message waits for the box, however late that is on a busy machine. Env:
 *   HG_ECHO_OUT     `<session>.out` gets each message that is submitted, with a `!` in front of one from shell mode, once the
 *                   box is drawn without it; `<out>.early` what was read before the box. `<out>.up` is there from when this
 *                   runs, and whoever sends the message makes `<out>.waits`
 *   HG_ECHO_RAW_MS  so long after that the echo goes off; 0: it is off from the start; 'never'
 *   HG_ECHO_BOX_MS  so long after that the box is drawn; 0: it is there from the start; 'told': once `<out>.box` is there;
 *                   'never'; 'other': from the start there is another screen, which shows what is typed itself
 *   HG_ECHO_ASK_MS  so long after that it asks whether the folder is trusted; the Enter that answers this draws the box;
 *                   'told': once `<out>.ask` is there, and then it makes `<out>.asked`
 *   HG_ECHO_END_MS  so long after that it ends; 'told': once `<out>.end` is there; 'typed': as soon as something has been typed
 *                   into its box; not set: never
 *   HG_ECHO_HOLDS   what stands in the box when that is drawn: somebody has typed it at the terminal, or in an editor
 * In `order`, in the same folder, it notes that it `draws` its box, `asks`, or `ends`, or `reads` before its box, and when.
 */
const fs = require('node:fs');
const path = require('node:path');

const { HG_ECHO_OUT: OUT, HG_ECHO_RAW_MS: RAW, HG_ECHO_BOX_MS: BOX, HG_ECHO_ASK_MS: ASK, HG_ECHO_END_MS: END, HG_ECHO_HOLDS: HOLDS = '' } = process.env;
const RULE = '─'.repeat(78);
let drawn = false;
let asks = false;
let pasting = false;                                           // between the marks of a paste
let box = HOLDS;
let submitted = '';                                            // and not written down yet
let caret = '❯';                                               // or `!`, in shell mode
const note = (what) => fs.appendFileSync(path.join(path.dirname(OUT), 'order'), `=${path.basename(OUT, '.out')}: ${what}\n`);
const draw = () => process.stdout.write(`\x1b[?2004h\x1b[?25l\n${RULE}\n${caret} ${box.replace(/\n/g, '\n  ')}\n${RULE}\n  [fake] Opus 5.6 · ctx 4%\n  ${caret === '!' ? '! for shell mode' : '⏵⏵ auto mode on (shift+tab to cycle)'}\n`);
const open = () => { note('draws'); box = box.trimEnd(); drawn = true; draw(); };
const ask = () => {
  note('asks');
  asks = true;
  process.stdout.write(`\x1b[?2004h\x1b[?25l\n${RULE}\n Accessing workspace:\n\n │ ${process.cwd()}\n\n Files here can run code without asking. Learn more\n\n ❯ No, exit\n   Yes, I trust this folder\n\n enter to confirm · esc to cancel\n\x1b[4A\x1b[2G`);     // the cursor is at its highlighted row
};
const submit = () => { if (box) submitted += `${caret === '!' ? '!' : ''}${box}\n`; box = ''; caret = '❯'; };

function read() {
  process.stdin.setRawMode(true);
  process.stdin.setEncoding('utf8');
  process.stdin.on('data', (d) => {
    if (d === '\x04') process.exit();                          // so `script` says that its own terminal is gone
    if (asks && d === '\r') { asks = false; drawn = true; process.stdout.write('\x1b[2J\x1b[H'); draw(); return; }
    if (!drawn) { note(`reads after ${Math.round(process.uptime() * 1_000)} ms`); fs.appendFileSync(`${OUT}.early`, d); }
    for (const c of d.split(/(\x1b\[20[01]~)/).flatMap((part) => (part.startsWith('\x1b[20') ? [part] : [...part]))) {
      if (c.startsWith('\x1b[20')) pasting = c === '\x1b[200~';
      else if (c === '\n' || (c === '\r' && pasting)) box += '\n';             // typed with the echo on, an Enter is none
      else if (c === '\r') submit();
      else if (c === '!' && !box && drawn) caret = '!';        // typed before there is a box, it is text in that
      else box += c;
    }
    if (BOX === 'other') process.stdout.write(d); else if (drawn) draw();
    if (submitted) fs.appendFileSync(OUT, submitted);          // after that: the pane does not wait for the disk
    submitted = '';
    if (END === 'typed') over();                               // and noted nowhere, for the same reason
  });
}
const over = () => { process.stdout.write(`${asks ? '\x1b[J' : ''}No conversation found\r\n`); process.exit(1); };       // its question goes with it
const wait = (ms) => new Promise((ok) => { setTimeout(ok, ms); });
const told = async (what) => { while (!fs.existsSync(`${OUT}.${what}`)) await wait(5); };

(async () => {
  if (RAW === '0') read();
  if (BOX === '0') open();
  if (BOX === 'other') { drawn = true; process.stdout.write('\x1b[?25l  Fast mode\r\n\r\n  esc to cancel'); }      // the cursor not at the edge under it, as before a start draws
  fs.writeFileSync(`${OUT}.up`, '');
  if (ASK === 'told') told('ask').then(ask).then(() => fs.writeFileSync(`${OUT}.asked`, ''));
  await told('waits');
  if (Number(RAW)) setTimeout(read, Number(RAW));
  if (Number(ASK)) setTimeout(ask, Number(ASK));
  if (BOX === 'told') told('box').then(open); else if (Number(BOX)) setTimeout(open, Number(BOX));
  if (!END || END === 'typed') return;
  await (END === 'told' ? told('end') : wait(Number(END)));
  note('ends');
  over();
})();
