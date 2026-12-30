'use strict';
// One reader thread of lib/transcript-pool.js. It reads one page at a time with
// the very same readTranscript the daemon used to run on its own loop, and
// answers with the page or with what went wrong; the pool turns an error into
// the sentence a client gets.

const { parentPort } = require('node:worker_threads');
const { readTranscript, toolIdsOf } = require('./transcript');
const { pageOptions } = require('./transcript-pool');

const describe = (e) => ({ name: e && e.name, code: e && e.code, message: String(e && e.message) });

parentPort.on('message', ({ id, file, opts }) => {
  let reply;
  try {
    const page = readTranscript(file, pageOptions(opts));
    reply = { id, ok: true, page, toolIds: toolIdsOf(page) };
  } catch (e) {
    reply = { id, ok: false, error: describe(e) };
  }
  try {
    parentPort.postMessage(reply);
  } catch (e) {
    // A page that cannot cross to the main thread is an error, not a silence.
    parentPort.postMessage({ id, ok: false, error: describe(e) });
  }
});
