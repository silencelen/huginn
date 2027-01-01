'use strict';
// A pane that draws the rows of the file FRAME, again whenever that changes. Where they have a prompt box (`❯ ` alone on its
// row, under a rule) it takes text as Claude Code's does: what is typed or pasted stands in the box, Enter lets go of it, and each
// message that went this way is one line of JSON in the file KEYS. Where they have none, what is typed is swallowed, as a dialog
// does, and written to `KEYS.other`: a sign-in would take it for its code, and a shell would run it. A box may have a suggestion in it, drawn dim
// (`❯ \u001b[2m…\u001b[22m`), as Claude Code's has: that goes with the first letter.
//
// Knobs (env): TITLE       what the process is called (`claude`, `ssh`)
//              TRANSCRIPT  a file: each message that went is written down there, as Claude Code does it
// While there is a file `FRAME.stuck` the box keeps what is in it at an Enter, until that has the words of this file in it.
// A FRAME of the one row `#exit` ends it, and what was on the screen stays there. While there is a file `FRAME.hang` it reads nothing.
const fs = require('node:fs');
const { FRAME, KEYS, TITLE, TRANSCRIPT } = process.env;
if (!FRAME || !KEYS) process.exit(0);   // `node --test` without a file starts all that is here
if (TITLE) process.title = TITLE;
let rows = [];
let box = '';
let was = null;
// Where a shell's prompt is under the box, that one is an old picture, and the shell has the cursor.
const boxRow = () => (/^\S.*[$~] $|^ +~ % $/.test(rows.at(-1)) ? -1 : rows.findIndex((r, i) => /^❯ ?(?:\u001b\[2m[^\u001b]*\u001b\[22m)?$/.test(r) && /^─/.test(rows[i - 1] || '')));
function draw() {
  const at = boxRow();
  const shown = rows.map((r, i) => (i === at && (box || !r.includes('\u001b')) ? `❯ ${box.replace(/\n/g, '\r\n  ')}` : r));
  const up = at < 0 ? '' : `\u001b[${rows.length - 1 - at}A\r\u001b[${2 + (box.split('\n').pop() || '').length}C`;
  process.stdout.write(`\u001b[?2004h\u001b[H\u001b[2J${shown.join('\r\n')}${up}`);
}
let hangs = false;
const stuck = () => { try { return !box.includes(fs.readFileSync(`${FRAME}.stuck`, 'utf8')); } catch { return false; } };
function look() {
  const now = fs.existsSync(`${FRAME}.hang`);
  if (now !== hangs) { hangs = now; process.stdin[hangs ? 'pause' : 'resume'](); }
  if (hangs) return;
  let frame;
  try { frame = fs.readFileSync(FRAME, 'utf8'); } catch { return; }
  if (frame === was) return;
  was = frame;
  if (frame === '#exit') { if (process.stdin.isTTY) process.stdin.setRawMode(false); process.stdout.write(`\u001b[${rows.length};1H\r\n`, () => process.exit(0)); return; }
  rows = frame.split('\n');
  box = '';
  draw();
}
look();
setInterval(look, 40);
if (process.stdin.isTTY) process.stdin.setRawMode(true);
process.stdin.setEncoding('utf8');
let pasting = false;
process.stdin.on('data', (chunk) => {
  for (const part of chunk.split(/(\u001b\[200~|\u001b\[201~|[\r\u0015])/)) {
    if (part === '\u001b[200~') pasting = true;
    else if (part === '\u001b[201~') pasting = false;
    else if (!part) continue;
    else if (boxRow() < 0) fs.appendFileSync(`${KEYS}.other`, `${JSON.stringify(part)}\n`);
    else if (part === '\u0015') box = '';
    else if (part !== '\r') box += part;
    else if (pasting) box += '\n';
    else if (box && !stuck()) {
      fs.appendFileSync(KEYS, `${JSON.stringify(box)}\n`);
      if (TRANSCRIPT) fs.appendFileSync(TRANSCRIPT, `${JSON.stringify({ type: 'user', message: { content: box } })}\n`);
      box = '';
    }
  }
  draw();
});
