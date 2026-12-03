'use strict';
// The /btw screens captured from Claude Code 2.1.322 (test/fixtures/btw), as the
// pane gives them: the fixture spells ESC as the four characters \x1b, so the
// files hold no raw control bytes, and a capture that lost its trailing blank
// rows is padded back to the height in its name (`-100x40`).

const fs = require('node:fs');
const path = require('node:path');

const DIR = path.join(__dirname, 'fixtures', 'btw');

/** The rows of `fixtures/btw/<name>.txt`, escapes restored, `height` rows long. */
function screen(name) {
  const text = fs.readFileSync(path.join(DIR, `${name}.txt`), 'utf8').replace(/\n$/, '');
  const rows = text.split('\n').map((l) => l.replace(/\\x1b/g, '\u001b'));
  const m = name.match(/-(\d+)x(\d+)$/);
  const height = m ? Number(m[2]) : rows.length;
  while (rows.length < height) rows.push('');
  return rows;
}

/** [width, height] from the name. */
function size(name) {
  const m = name.match(/-(\d+)x(\d+)$/);
  return m ? [Number(m[1]), Number(m[2])] : [100, 40];
}

module.exports = { screen, size, DIR };
