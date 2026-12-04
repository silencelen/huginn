'use strict';
// Synthetic Claude Code transcripts for the history-page tests (not a test file:
// no `.test.js`). Written fast: the large payloads are made once and every record
// is assembled around them, so a 300 MB transcript costs about a second.
//
// One BLOCK is a turn of a working session: a person's question, three tool
// calls whose results are `resultBytes` each, an answer, and an `api-request`
// record of `apiBytes` (the kind Claude Code writes between turns and the reader
// passes over unread). About five events per block, so a 400-event history page
// needs about 80 blocks and, at the default sizes, the reader's whole 64 MiB
// window: the slowest page there is.

const fs = require('node:fs');

const T0 = Date.parse('2026-11-20T10:00:00Z');

function payloadOf(bytes) {
  const lines = [];
  let n = 0;
  for (let j = 0; n < bytes; j++) {
    const line = `output line ${j}: the quick brown fox jumps over the lazy dog`;
    lines.push(line);
    n += line.length + 1;
  }
  return JSON.stringify(lines.join('\n'));
}

/** Block `i` of a transcript, as text; `payload` and `api` are JSON strings. */
function block(i, payload, api) {
  const ts = (k) => new Date(T0 + (i * 10 + k) * 1000).toISOString();
  const head = (type, k) => `{"parentUuid":"p${i}","isSidechain":false,"type":"${type}","uuid":"u${i}-${k}","timestamp":"${ts(k)}"`;
  let s = `${head('user', 0)},"origin":{"kind":"human"},"message":{"role":"user","content":${JSON.stringify(`question ${i}`)}}}\n`;
  for (let k = 1; k <= 3; k++) {
    const id = `toolu_${i}_${k}`;
    s += `${head('assistant', 2 * k)},"message":{"id":"msg_${i}_${k}","role":"assistant","content":[{"type":"tool_use","id":"${id}","name":"Bash","input":{"command":"step ${i}.${k}"}}]}}\n`;
    s += `${head('user', 2 * k + 1)},"message":{"role":"user","content":[{"tool_use_id":"${id}","type":"tool_result","content":${payload}}]}}\n`;
  }
  s += `${head('assistant', 8)},"message":{"id":"msg_${i}_a","role":"assistant","content":[{"type":"text","text":${JSON.stringify(`answer ${i}`)}}]}}\n`;
  s += `{"type":"api-request","timestamp":"${ts(9)}","body":${api}}\n`;
  return s;
}

/**
 * Writes `blocks` blocks to `file` (from block `from` on). Returns the file's
 * size and where each block starts: a record boundary, so a fair `until`.
 */
function writeTranscript(file, blocks, { resultBytes = 200_000, apiBytes = 300_000, from = 0, flag = 'w' } = {}) {
  const payload = payloadOf(resultBytes);
  const api = payloadOf(apiBytes);
  const fd = fs.openSync(file, flag);
  const starts = [];
  let at = flag === 'a' ? fs.fstatSync(fd).size : 0;
  try {
    for (let i = from; i < from + blocks; i++) {
      starts.push(at);
      const buf = Buffer.from(block(i, payload, api));
      fs.writeSync(fd, buf, 0, buf.length, null);
      at += buf.length;
    }
  } finally { fs.closeSync(fd); }
  return { size: at, starts };
}

module.exports = { writeTranscript, block, payloadOf };
