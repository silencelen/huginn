#!/usr/bin/env node
'use strict';
/**
 * A stand-in for a Claude Code that is still reading a very long conversation (`claude --resume`): its terminal is its own
 * already (raw, no echo, the cursor out of sight), nothing is drawn, and nothing that is typed is read. What was typed
 * meanwhile stays in the terminal and is read at once when the prompt box is there, an Enter pressed too soon before the
 * text it was for.
 *
 * In HG_SLOW_DIR, by the conversation's id: `<id>.box` made by the test draws the box, with what is in that file for its
 * caret, `<id>.ask` draws what is in it, until an Enter answers that, and `<id>.end` ends it; it writes a line to `<id>.up`
 * when it runs, `<id>.read` with everything it read, `<id>.answered` with what it read while it asked, and `<id>.sent`
 * with each message that was submitted.
 */
const fs = require('node:fs');
const path = require('node:path');

const id = process.argv[process.argv.indexOf('--resume') + 1] || 'none';
const at = (what) => path.join(process.env.HG_SLOW_DIR, `${id}.${what}`);
const RULE = '─'.repeat(78);
let box = '';
let pasting = false;
let caret = '❯';
let asking = false;
const draw = () => process.stdout.write(`\x1b[2J\x1b[H\x1b[?2004h${RULE}\n${caret} ${box.replace(/\n/g, '\n  ')}\n${RULE}\n  [fake] Opus 5.6 · ctx 4%\n  ⏵⏵ auto mode on (shift+tab to cycle)\n`);

process.stdin.setRawMode(true);
process.stdout.write('\x1b[?25l');
fs.appendFileSync(at('up'), `${process.pid}\n`);
const wait = setInterval(() => {
  if (fs.existsSync(at('end'))) process.exit(1);
  if (!asking && fs.existsSync(at('ask')) && !fs.existsSync(at('answered'))) {
    asking = true;
    process.stdout.write(`\x1b[2J\x1b[H${fs.readFileSync(at('ask'), 'utf8')}\n`);
    let typed = '';
    process.stdin.on('data', function on(d) {
      typed += d;
      if (!typed.includes('\r')) return;
      process.stdin.removeListener('data', on);
      process.stdin.pause();
      process.stdout.write('\x1b[2J\x1b[H');
      fs.writeFileSync(at('answered'), typed);
      asking = false;
    });
    process.stdin.resume();
  }
  if (asking || !fs.existsSync(at('box'))) return;
  clearInterval(wait);
  caret = fs.readFileSync(at('box'), 'utf8') || caret;
  setInterval(() => { if (fs.existsSync(at('end'))) process.exit(1); }, 20);
  draw();
  process.stdin.setEncoding('utf8');
  process.stdin.on('data', (d) => {
    fs.appendFileSync(at('read'), d);
    for (const c of d.split(/(\x1b\[20[01]~)/).flatMap((p) => (p.startsWith('\x1b[20') ? [p] : [...p]))) {
      if (c.startsWith('\x1b[20')) pasting = c === '\x1b[200~';
      else if (c === '\r' && !pasting) { if (box) fs.appendFileSync(at('sent'), `${JSON.stringify(box)}\n`); box = ''; } else box += c;
    }
    draw();
  });
  process.stdin.resume();   // paused after a question
}, 20);
