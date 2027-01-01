'use strict';
// Made-up sessions of a chosen size, another instance of lib/sessiongraph (as after
// a restart), and what of the files it read. For the cold walk and kept map tests.
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const KB = 1024;
const MB = 1024 * KB;
const LIB = require.resolve('../lib/sessiongraph');

/** Another instance of the library, its knobs set from `env`: what a daemon that has just started has. */
function freshLib(env = {}) {
  const saved = {};
  for (const [k, v] of Object.entries(env)) { saved[k] = process.env[k]; process.env[k] = String(v); }
  const kept = require.cache[LIB];
  delete require.cache[LIB];
  try { return require(LIB); } finally {
    if (kept) require.cache[LIB] = kept; else delete require.cache[LIB];
    for (const [k, v] of Object.entries(saved)) { if (v === undefined) delete process.env[k]; else process.env[k] = v; }
  }
}
/** Never cold, never kept: every answer is held to its walk from the start. */
const free = freshLib({ HUGINN_APPD_COLDWALK_MIN: 2 ** 40 });

const scratch = [];
// ⚠ AS THE PROCESS ENDS, and not in an `after` of its own: this file is loaded first, so that ran before the one in which a test stops its server, which still wrote
// into the folder. Once it could not be emptied, the test's own `after` was left out too, and its server and its file stood until the time ran out.
process.on('exit', () => { for (const d of scratch) fs.rmSync(d, { recursive: true, force: true }); });
const tmp = (name) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), `${name}-`)); scratch.push(d); return d; };
const sleep = (ms) => new Promise((r) => { setTimeout(r, ms); });

const T0 = Date.parse('2026-12-09T10:00:00.000Z');
const NOW = T0 + 10_000_000;
const iso = (s) => new Date(T0 + s * 1000).toISOString();

/** Whole lines of about `each` bytes, `bytes` in all: questions and answers in turn, with a letter of two, three and four bytes in each. */
function lines(tag, bytes, { each = 50 * KB, from = 0 } = {}) {
  const out = [];
  let n = 0;
  for (let s = from; n < bytes; s++) {
    const pad = 'ä€🦫x'.repeat(each / 10);
    const l = JSON.stringify(s % 2
      ? {
        type: 'assistant', timestamp: iso(s), uuid: `${tag}-a${s}`, requestId: `req-${tag}-${s}`,
        message: {
          id: `m-${tag}-${s}`, role: 'assistant', model: 'claude-opus-5-5',
          content: [...(s % 4 === 1 ? [{ type: 'tool_use', id: `t-${tag}-${s}`, name: 'Read', input: { file_path: `/w/${s}` } }] : []), { type: 'text', text: `Did ${s} ${pad}` }],
          usage: { input_tokens: 10 + s, output_tokens: 5 + (s % 7), cache_read_input_tokens: s, cache_creation_input_tokens: 2 },
        },
      }
      : { type: 'user', timestamp: iso(s), uuid: `${tag}-u${s}`, message: { role: 'user', content: `Ask ${s} ${pad}` } });
    out.push(l);
    n += Buffer.byteLength(l) + 1;
  }
  return `${out.join('\n')}\n`;
}

/** A session of a transcript of `parent` bytes and an agent for each of `agents`. */
function store(dir, n, parent, agents = [], opts = {}) {
  const sid = `0a1b2c3d-0000-4000-8000-${String(n).padStart(12, '0')}`;
  const file = path.join(dir, `${sid}.jsonl`);
  const sub = path.join(dir, sid, 'subagents');
  fs.writeFileSync(file, lines(`p${n}`, parent, opts));
  fs.mkdirSync(sub, { recursive: true });
  const agentFiles = agents.map((bytes, k) => {
    const id = `a${String(n * 100 + k).padStart(16, '0')}`;
    fs.writeFileSync(path.join(sub, `agent-${id}.jsonl`), lines(`g${n}x${k}`, bytes, opts));
    fs.writeFileSync(path.join(sub, `agent-${id}.meta.json`), JSON.stringify({ agentType: 'Explore', spawnDepth: 1 }));
    return path.join(sub, `agent-${id}.jsonl`);
  });
  const files = [file, ...agentFiles];
  return { sid, file, sub, agentFiles, files, size: () => files.reduce((s, f) => s + fs.statSync(f).size, 0) };
}

/** What is read of `files` from now on. */
function watchReads(files) {
  const real = fs.promises.open;
  const log = [];
  fs.promises.open = async function watched(p, ...rest) {
    const fh = await real.call(fs.promises, p, ...rest);
    if (!files.includes(String(p))) return fh;
    const read = fh.read.bind(fh);
    fh.read = async (...a) => { const r = await read(...a); log.push({ file: String(p), bytes: r.bytesRead, at: performance.now() }); return r; };
    return fh;
  };
  return { log, of: (some = files) => log.filter((e) => some.includes(e.file)).reduce((s, e) => s + e.bytes, 0), restore() { fs.promises.open = real; } };
}

const graph = (lib, s, now = NOW) => lib.sessionGraphAsync(s.file, s.sid, { now });
/** The answer of a walk from the start, by a library that knows nothing. */
async function lone(s, now) { free.resetCache(); try { return JSON.parse(JSON.stringify(await graph(free, s, now))); } finally { free.resetCache(); } }

module.exports = { KB, MB, NOW, freshLib, tmp, sleep, lines, store, watchReads, graph, lone };
