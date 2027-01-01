'use strict';
// A pane that asks as Claude Code 2.1.355 does: the dialogs of the JSON file ASKS one after another, and then its prompt box. A dialog is
// `{rows, options, numbers?, after?, wide?, deaf?, foot?}`: the rows over its answers, the answers, whether those have numbers, how many ms it
// takes to come up (without that nothing else is drawn before it), the rows for a pane of 80 columns and more, how many answers it loses, and
// its last row. A digit
// answers one with numbers at once; Enter answers with the row the caret is on, and the arrows move that. ctrl+o shows the conversation in its
// place, until the next one. What was chosen is a line of JSON in the file TOOK: which dialog, and the answer. TOOK.pid: this process.
//
// ⚠ In its first 200 ms a dialog takes no answer: a digit only moves the caret, and Enter does nothing (measured).
const fs = require('node:fs');
const { ASKS, TOOK } = process.env;
if (!ASKS || !TOOK) process.exit(0);   // `node --test` without a file starts all that is here
const FRESH_MS = 200;
const RULE = '─'.repeat(60);
const BOX = [RULE, '❯ ', RULE, '  ⏸ manual mode on'];
const asks = JSON.parse(fs.readFileSync(ASKS, 'utf8'));
fs.writeFileSync(`${TOOK}.pid`, String(process.pid));
let n = -1;
let caret = 0;
let since = 0;
let up = false;
let away = false;
function draw() {
  const d = asks[n];
  const rows = away ? ['● Said before', '', RULE, '  Showing detailed transcript · ctrl+o to toggle'] : up ? [...((process.stdout.columns >= 80 && d.wide) || d.rows), ...d.options.map((o, i) => ` ${i === caret ? '❯' : ' '} ${d.numbers === false ? '' : `${i + 1}. `}${o}`), '', d.foot || ' tab to amend · esc to cancel'] : BOX;
  process.stdout.write(`\u001b[H\u001b[2J${rows.join('\r\n')}`);
}
function next() {
  const comes = () => { up = true; caret = 0; since = Date.now(); draw(); };
  n++;
  up = false;
  if (n < asks.length && !asks[n].after) { comes(); return; }
  draw();
  if (n < asks.length) setTimeout(comes, asks[n].after);
}
function answered(i) {
  if (asks[n].deaf > 0) { asks[n].deaf--; draw(); return; }
  fs.appendFileSync(TOOK, `${JSON.stringify([n, asks[n].options[i]])}\n`);
  next();
}
next();
process.stdout.on('resize', draw);
if (process.stdin.isTTY) process.stdin.setRawMode(true);
process.stdin.setEncoding('utf8');
process.stdin.on('data', (chunk) => {
  for (const key of chunk.match(/\u001b\[[A-D]|[^]/g) || []) {
    if (key === '\u000f') { away = !away; draw(); continue; }
    if (!up || away) continue;
    const d = asks[n];
    const fresh = Date.now() - since < FRESH_MS;
    if (key === '\u001b[A') caret = Math.max(0, caret - 1);
    else if (key === '\u001b[B') caret = Math.min(d.options.length - 1, caret + 1);
    else if (key === '\r') { if (!fresh) { answered(caret); continue; } } else if (/[1-9]/.test(key) && d.numbers !== false && Number(key) <= d.options.length) {
      if (!fresh) { answered(Number(key) - 1); continue; }
      caret = Number(key) - 1;
    }
    draw();
  }
});
