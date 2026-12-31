'use strict';
// Was the turn stopped by its person? Claude Code fires no hook event when somebody interrupts it, so that the state file goes on
// saying `running`, for minutes, or until the next prompt. Its transcript says it at once: "[Request interrupted by user" is the last
// that was said there. (Claude Code 2.1.355, measured: nothing of the conversation is written after that record.)

const fs = require('fs');

const TAIL_BYTES = 256 * 1024;
const INTERRUPTED = '[Request interrupted by user';
/** What a person runs beside the conversation (/model, a shell command) is no turn. */
const BESIDE_RE = /^\s*<(local-command|command-|bash-)/;

function wordsOf(r) {
  const c = r.message && r.message.content;
  if (typeof c === 'string') return c;
  return Array.isArray(c) ? c.filter((b) => b && b.type === 'text' && typeof b.text === 'string').map((b) => b.text).join('\n') : '';
}

/** When (ms) the turn at the end of these lines was interrupted, or null: it was not, or they do not say. */
function stoppedIn(lines) {
  for (let i = lines.length - 1; i >= 0; i--) {
    if (!/"type":\s*"(user|assistant)"/.test(lines[i])) continue;
    let r;
    try { r = JSON.parse(lines[i]); } catch { continue; }
    if (!r || (r.type !== 'user' && r.type !== 'assistant') || r.isSidechain) continue;
    if (r.isMeta && !r.origin) continue;   // a note of Claude Code's own; one with an origin came from somebody and begins a turn
    if (r.type === 'assistant') return null;
    const said = wordsOf(r);
    if (BESIDE_RE.test(said)) continue;
    const at = Date.parse(r.timestamp);
    return said.startsWith(INTERRUPTED) && Number.isFinite(at) ? at : null;
  }
  return null;
}

/** The same of the transcript `file`, which has `size` bytes. */
async function stoppedAt(file, size) {
  const from = Math.max(0, size - TAIL_BYTES);
  const h = await fs.promises.open(file, 'r');
  try {
    const buf = Buffer.alloc(size - from);
    const { bytesRead } = await h.read(buf, 0, buf.length, from);
    const lines = buf.toString('utf8', 0, bytesRead).split('\n');
    if (from > 0) lines.shift();   // the rest of a line that began before
    return stoppedIn(lines);
  } finally { await h.close(); }
}

module.exports = { stoppedIn, stoppedAt };
