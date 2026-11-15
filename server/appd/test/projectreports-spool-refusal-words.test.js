'use strict';
// A spool that is not plain folders is refused (SPOOL_REFUSED), and the words
// the member or the lead gets back name what was refused: a report that was not
// filed, or a pull that handed nothing over. "Nothing was filed" is no answer
// to a lead that asked to READ. G5 step 2, fix round 3.

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const rp = require('../lib/projectreports');

/** A link planted in place of the session's spool folder; what fileRequest throws for [kind]. */
function refusal(kind, args) {
  const state = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-refusal-'));
  try {
    const elsewhere = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-refusal-target-'));
    try {
      fs.mkdirSync(path.join(state, rp.REPORTS_DIRNAME), { recursive: true });
      fs.symlinkSync(elsewhere, rp.spoolDir(state, 'one-lead'));
      let err = null;
      try { rp.fileRequest(state, 'one-lead', kind, args); } catch (e) { err = e; }
      assert.ok(err, `${kind}: refused`);
      assert.equal(err.code, rp.SPOOL_REFUSED, `${kind}: as a refusal, not as "could not reach the daemon"`);
      assert.deepEqual([], fs.readdirSync(elsewhere), `${kind}: nothing written through the link`);
      return err.message;
    } finally { fs.rmSync(elsewhere, { recursive: true, force: true }); }
  } finally { fs.rmSync(state, { recursive: true, force: true }); }
}

test('a refused pull says nothing was read or handed over, never "nothing was filed"', () => {
  const said = refusal('pull', {});
  assert.doesNotMatch(said, /filed/, said);
  assert.match(said, /no report was handed over/, said);
});

test('a refused report says the report was not filed', () => {
  const said = refusal('report', { summary: 'a result' });
  assert.match(said, /the report was not filed/, said);
});
