'use strict';
// What huginn's MCP server does for `report` / `reports`, as a process a test
// can start INSIDE a tmux session (a new window of it): park a request in the
// spool under <session>, hold it open, wait for the daemon's answer, and write
// that answer to <out> (tmp + rename) for the test to read.
//
// usage: node report-filer.js <stateDir> <session> <kind> <argsFile> <out> [waitMs]
//
// <session> is the spool the request is parked under, which a hostile test sets
// to ANOTHER session's name than the one this process runs in.

const fs = require('node:fs');
const rp = require('../../lib/projectreports');

(async () => {
  const [stateDir, session, kind, argsFile, out, waitMs] = process.argv.slice(2);
  let ans;
  try {
    const args = JSON.parse(fs.readFileSync(argsFile, 'utf8'));
    const id = rp.fileRequest(stateDir, session, kind, args);
    fs.writeFileSync(`${out}.id`, id);
    ans = await rp.awaitAnswer(stateDir, session, id, { waitMs: Number(waitMs) || 10_000, pollMs: 50 });
  } catch (e) {
    ans = { error: e.message };
  }
  fs.writeFileSync(`${out}.tmp`, JSON.stringify(ans === null ? { none: true } : ans));
  fs.renameSync(`${out}.tmp`, out);
})();
