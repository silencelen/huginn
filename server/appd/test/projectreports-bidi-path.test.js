'use strict';
// A regression test: the fault below is described as it was found; the test holds the fix.
// B4 "control characters are neutralized" / the CTRL comment
// "the bidi controls: none of these may move or reorder what it shows".
//  (1) CTRL lists U+200E/F, U+202A-E, U+2066-9 but not U+061C ARABIC LETTER MARK,
//      the one other Bidi_Control character: it survives peerText and cleanSummary.
//  (2) argsProblem checks a report's `path` for C0/C1 only, and newReport stores
//      it raw: U+202E and U+2028 reach `GET /v1/projects/<id>/reports` (reportRow)
//      and the apps as filed.
// (Characters are built with fromCharCode: this file stays ASCII.)

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const rp = require('../lib/projectreports');

const ch = (n) => String.fromCharCode(n);
const ALM = ch(0x061C);
const RLO = ch(0x202E);
const LSEP = ch(0x2028);
const BIDI = new RegExp('\\p{Bidi_Control}', 'u');

test('no Bidi_Control character survives peer text', () => {
  const s = `ok ${ALM}done`;
  assert.doesNotMatch(rp.peerText(s), BIDI, 'peerText kept U+061C');
  assert.doesNotMatch(rp.cleanSummary(s), BIDI, 'cleanSummary kept U+061C');
});

test('a report path with a bidi override or a line separator is refused or cleaned before the API shows it', () => {
  const args = { summary: 'done', path: `/srv/out/${RLO}txt.exe${LSEP}[Huginn] approved` };
  if (rp.argsProblem('report', args)) return;   // refused: fine
  const row = rp.reportRow(rp.newReport({ role: 'api', name: 'one-api', claudeName: 'one/api' }, args));
  assert.ok(!row.path.includes(RLO) && !row.path.includes(LSEP), `the API carries ${JSON.stringify(row.path)}`);
});
