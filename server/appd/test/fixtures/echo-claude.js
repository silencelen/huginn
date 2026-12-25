#!/usr/bin/env node
'use strict';
/**
 * A stand-in for Claude Code in the first moments of its start, when its terminal is still as the shell left it: what is
 * typed is shown by the terminal itself, and kept there. Claude Code 2.1.355 turns that off 0.03 to 0.08 s after it was
 * started, 0.13 s where it comes from the disk (0.17 s at worst), and draws its box 0.36 to 0.52 s after the start. What
 * came before the box stands in it then, without its Enter (fake-claude.js has the measurements).
 *
 * The times count from when something is typed, however late that is on a busy machine. Env:
 *   HG_ECHO_OUT     gets each message that is submitted; `<out>.up` is there from when this runs
 *   HG_ECHO_WAIT_MS so long it waits for that at most, where nothing may be typed yet; not set: without end
 *   HG_ECHO_RAW_MS  so long after that the echo goes off; 0: it is off from the start; 'told': once `<out>.go` is there
 *   HG_ECHO_BOX_MS  so long after that the box is drawn; 'never': there is none, and it shows what is typed itself;
 *                   'ends': it ends in place of it. With HG_ECHO_RAW_MS 'never' it has read nothing by then
 */
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');

const { HG_ECHO_OUT: OUT, HG_ECHO_RAW_MS: RAW, HG_ECHO_BOX_MS: BOX, HG_ECHO_WAIT_MS: WAIT } = process.env;
const RULE = '─'.repeat(78);
let drawn = false;
let pasting = false;                                           // between the marks of a paste, which it asks for with its box
let box = '';
const draw = () => process.stdout.write(`\x1b[?2004h\n${RULE}\n❯ ${box.replace(/\n/g, '\n  ')}\n${RULE}\n  [fake] Opus 5.6 · ctx 4%\n  ⏵⏵ auto mode on (shift+tab to cycle)\n`);
const submit = () => { if (box) fs.appendFileSync(OUT, `${box}\n`); box = ''; };

function read() {
  process.stdin.setRawMode(true);
  process.stdin.setEncoding('utf8');
  process.stdin.on('data', (d) => {
    for (const c of d.split(/(\x1b\[20[01]~)/).flatMap((part) => (part.startsWith('\x1b[20') ? [part] : [...part]))) {
      if (c.startsWith('\x1b[20')) pasting = c === '\x1b[200~';
      else if (c !== '\r' && c !== '\n') box += c;
      else if (pasting || (c === '\n' && !drawn && BOX !== 'never')) box += '\n';     // typed with the echo on, it is no Enter
      else if (drawn || BOX === 'never') submit();
    }
    if (drawn) draw(); else if (BOX === 'never') process.stdout.write(d);
  });
}
/** Resolves once something is typed: nobody has read it, so its own pane says so. */
async function typed() {
  const picture = () => execFileSync('tmux', ['capture-pane', '-p', '-t', process.env.TMUX_PANE], { encoding: 'utf8' });
  const first = picture();
  fs.writeFileSync(`${OUT}.up`, '');
  for (const by = Date.now() + Number(WAIT || Infinity); picture() === first && Date.now() < by;) await wait(5);
}
const wait = (ms) => new Promise((ok) => { setTimeout(ok, ms); });

(async () => {
  if (RAW === '0') { read(); fs.writeFileSync(`${OUT}.up`, ''); return; }
  await typed();
  if (RAW === 'told') while (!fs.existsSync(`${OUT}.go`)) await wait(20);
  else if (RAW !== 'never') await wait(Number(RAW));
  if (RAW !== 'never') read();
  if (BOX === 'ends') { await wait(200); process.stdout.write('No conversation found\r\n'); process.exit(1); }
  await wait(Number(BOX));
  box = box.trimEnd();
  drawn = true;
  draw();
})();
