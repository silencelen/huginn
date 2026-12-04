'use strict';
// A reader thread for test/transcript-pool.test.js that the test can steer. It
// speaks the same messages as lib/transcript-worker.js and reads with the same
// readTranscript, but a read's options may also carry:
//
//   gate     a SharedArrayBuffer; the read waits on its first Int32 until the
//            test stores 1 there (go on and read) or 2 (die mid-read), or 3
//            (throw an uncaught error on the thread mid-read). Nothing is
//            stored: the read waits for ever, which is how a stuck reader looks.
//   started  a SharedArrayBuffer; set to 1 once this thread has the read, so the
//            test knows which reads are running and which are queued.
const { parentPort } = require('node:worker_threads');
const { readTranscript } = require('../../lib/transcript');

parentPort.on('message', ({ id, file, opts }) => {
  const { gate, started, ...rest } = opts || {};
  if (started) {
    const s = new Int32Array(started);
    Atomics.store(s, 0, 1);
    Atomics.notify(s, 0);
  }
  if (gate) {
    const g = new Int32Array(gate);
    while (Atomics.load(g, 0) === 0) Atomics.wait(g, 0, 0, 1000);
    const say = Atomics.load(g, 0);
    if (say === 2) process.exit(7);
    if (say === 3) {
      setImmediate(() => { throw new Error('reader thread blew up'); });
      return;
    }
  }
  let reply;
  try {
    reply = { id, ok: true, page: readTranscript(file, rest) };
  } catch (e) {
    reply = { id, ok: false, error: { name: e && e.name, code: e && e.code, message: String(e && e.message) } };
  }
  parentPort.postMessage(reply);
});
