'use strict';
// E8 hostile check (untracked), through a real daemon.
//
// Attack 1 (parity, route level): the session, subagent, archive and chat
// transcript routes, over generated transcripts bigger than 1 MiB (so the
// reader threads read them), with every limit/offset/until shape a client can
// send: the wire is byte for byte the inline reader's page plus the route's own
// fields.
// Attack 4 (abuse with the token): 18 slow history pages, then every connection
// aborted: the slots and the queue must free up (an aborted request keeps no
// slot), another session's page must still answer, nothing must leak.
// Attack 6 (errors): the busy answer names no path and is a 5xx the clients
// already turn into a Retry.
//
// SAFETY: transcript-pool-checks-harness (scratch dirs, scratch Claude folder,
// HUGINN_USAGE_CCUSAGE '0', private tmux socket).
require('./no-owner-contact');
require('./tmux-cleanup');

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { performance } = require('node:perf_hooks');
const { readTranscript } = require('../lib/transcript');
const { writeTranscript } = require('./synthetic-transcript');
const { genTranscript } = require('./transcript-pool-checks-gen');
const { startDaemon, wait, threadsOf, rssOf } = require('./transcript-pool-checks-harness');

let PORT = 14450 + (process.pid % 40);
const { freePortInBlock } = require('./daemon-port');   // each start moves PORT to a free port of its block
const MiB = 1024 * 1024;
const BIG = `rbig_${process.pid}`;
const SESS = `rses_${process.pid}`;
const SID = crypto.randomUUID();
const AGENT = 'agent-0123456789abcdef';
const ARCH = crypto.randomUUID();
const CHAT = crypto.randomUUID();
const CHAT_SID = crypto.randomUUID();

let d;
const L = {};

before(async () => {
  PORT = await freePortInBlock(14450, PORT, 40);   // another run of this file may hold the block's pick
  d = await startDaemon({ port: PORT, tag: 'r' });
  const projects = path.join(d.tmp, 'projects');
  L.big = { file: path.join(projects, 'big.jsonl') };
  Object.assign(L.big, writeTranscript(L.big.file, 330));          // ~300 MB, slow pages
  L.sess = { file: path.join(projects, `${SID}.jsonl`) };
  Object.assign(L.sess, genTranscript(L.sess.file, { blocks: 40, seed: 21 }));
  const agentDir = path.join(projects, SID, 'subagents');
  fs.mkdirSync(agentDir, { recursive: true });
  L.agent = { file: path.join(agentDir, `${AGENT}.jsonl`) };
  Object.assign(L.agent, genTranscript(L.agent.file, { blocks: 25, seed: 22, crlf: true, partialTail: true }));
  const archDir = path.join(d.tmp, 'data', 'archive', ARCH);
  fs.mkdirSync(archDir, { recursive: true });
  fs.writeFileSync(path.join(archDir, 'record.json'), JSON.stringify({ id: ARCH, name: 'arch', archivedAt: 1764000000 }));
  L.arch = { file: path.join(archDir, 'transcript.jsonl') };
  Object.assign(L.arch, genTranscript(L.arch.file, { blocks: 25, seed: 23 }));
  const chatDir = path.join(d.tmp, 'data', 'chats', CHAT);
  fs.mkdirSync(chatDir, { recursive: true });
  fs.writeFileSync(path.join(chatDir, 'meta.json'), JSON.stringify({ id: CHAT, title: 'c', mode: 'ask', claudeSessionId: CHAT_SID, pending: [] }));
  const slugDir = path.join(d.tmp, 'claude', 'projects', d.tmp.replace(/\//g, '-'));
  fs.mkdirSync(slugDir, { recursive: true });
  L.chat = { file: path.join(slugDir, `${CHAT_SID}.jsonl`) };
  Object.assign(L.chat, genTranscript(L.chat.file, { blocks: 25, seed: 24 }));
  d.session(BIG, L.big.file, crypto.randomUUID());
  d.session(SESS, L.sess.file, SID);
});

after(async () => { if (d) await d.stop(); });

const clampLimit = (v) => Math.max(1, Math.min(800, Number(v) || 400));
const qs = (a) => Object.entries(a).map(([k, v]) => `${k}=${v}`).join('&');

function queries({ size: S, starts: R }) {
  const pick = (f) => R[Math.floor(R.length * f)];
  return [
    {}, { limit: '0' }, { limit: '-5' }, { limit: '99999' }, { limit: 'abc' }, { limit: '1' },
    { until: pick(0.5) }, { offset: pick(0.3) }, { offset: pick(0.2), until: pick(0.6) },
    { offset: S + 10 }, { until: pick(0.5) + 3 }, { until: pick(0.1), limit: '800' }, { offset: -1 },
  ];
}

/** The route's answer as the inline reader would have made it, from the route's own fields in `b`. */
const ROUTES = {
  session: { url: () => `/v1/sessions/${SESS}/transcript`, lay: () => L.sess,
    want: (t, b) => ({ ...t, modelDisplay: b.modelDisplay, state: b.state, claudeSessionId: b.claudeSessionId, activity: b.activity, tasks: b.tasks, bgAgents: b.bgAgents }) },
  agent: { url: () => `/v1/sessions/${SESS}/agents/${AGENT.slice(6)}/transcript`, lay: () => L.agent,
    want: (t, b) => ({ ...t, agentId: b.agentId, workflowId: b.workflowId, modelDisplay: b.modelDisplay }) },
  archive: { url: () => `/v1/archive/${ARCH}/transcript`, lay: () => L.arch,
    want: (t, b) => ({ ...t, modelDisplay: b.modelDisplay, claudeSessionId: b.claudeSessionId, archived: b.archived, transcriptTruncated: b.transcriptTruncated }) },
  chat: { url: () => `/v1/chats/${CHAT}/transcript`, lay: () => L.chat,
    want: (t, b, q) => {
      const delivered = t.events.map((e) => (e.queued ? { ...e, queued: false } : e));
      return { ...t, events: q.until == null ? delivered.concat([]) : delivered, modelDisplay: b.modelDisplay, running: b.running, mode: b.mode, pending: b.pending };
    } },
};

test('attack 1 (routes): session, subagent, archive and chat pages are the inline reader\'s page on the wire, for every query shape', async (t) => {
  const bad = [];
  let n = 0;
  for (const [name, r] of Object.entries(ROUTES)) {
    const lay = r.lay();
    assert.ok(lay.size > 2 * MiB, `${name}: ${lay.size} bytes, big enough for the reader threads`);
    for (const q of queries(lay)) {
      const res = await d.api(`${r.url()}${Object.keys(q).length ? `?${qs(q)}` : ''}`);
      n++;
      if (res.status !== 200) { bad.push(`${name} ${qs(q)}: ${res.status} ${res.text.slice(0, 120)}`); continue; }
      const page = readTranscript(lay.file, {
        offset: q.offset == null ? null : Number(q.offset),
        until: q.until == null ? null : Number(q.until),
        limit: clampLimit(q.limit),
      });
      if (res.text !== JSON.stringify(r.want(page, res.body, q))) bad.push(`${name} ${qs(q)}: the wire differs from the inline page`);
    }
  }
  t.diagnostic(`${n} route answers compared`);
  assert.deepEqual(bad, []);
});

test('attack 4 + 6: 18 slow pages whose clients hang up free their slots; another session\'s page still answers; the busy answer names no path', async (t) => {
  const pid = d.child.pid;
  // Since Train F the daemon reads transcripts with fs.promises, which starts libuv's own thread pool
  // (4 threads, kept for the process's life by design) on first use: start it before the baseline, so
  // the count below measures the transcript pool's workers only.
  await d.api('/v1/sessions?preview=1');
  const threads0 = threadsOf(pid);
  const one0 = performance.now();
  const one = await d.api(`/v1/sessions/${BIG}/transcript?until=${L.big.starts[20]}&limit=800`);
  const oneMs = performance.now() - one0;
  assert.strictEqual(one.status, 200, one.text.slice(0, 200));
  t.diagnostic(`one slow page: ${Math.round(oneMs)} ms`);

  const ctrls = [];
  const fired = [];
  for (let k = 0; k < 18; k++) {
    const c = new AbortController();
    ctrls.push(c);
    fired.push(d.api(`/v1/sessions/${BIG}/transcript?until=${L.big.starts[21 + k]}&limit=800`, { signal: c.signal }).catch((e) => ({ aborted: e.name })));
  }
  await wait(400);                       // all 18 inside the daemon: two reading, sixteen waiting
  const abortAt = performance.now();
  for (const c of ctrls) c.abort();
  // The 18 rejections are NOT what is timed: retry-fetch.js retries an AbortError
  // like a connection that failed and backs off 100+200+...+600 ms before giving
  // up, so on this side they settle ~2.1 s after the hang-up, long after the
  // daemon has dropped the dead pages (within ~10 ms). The next page goes out
  // once the hang-ups have reached the daemon, and the clock runs from the abort.
  const hungUp = Promise.all(fired).then(() => performance.now() - abortAt);
  await wait(100);

  const other = `/v1/sessions/${SESS}/transcript?until=${L.sess.starts[Math.floor(L.sess.starts.length / 2)]}`;
  const first = await d.api(other);
  const firstMs = performance.now() - abortAt;
  let freedMs = first.status === 200 ? firstMs : null;
  const statuses = [first.status];
  while (freedMs == null && performance.now() - abortAt < 150_000) {
    await wait(250);
    const r = await d.api(other);
    statuses.push(r.status);
    if (r.status === 200) freedMs = performance.now() - abortAt;
  }
  t.diagnostic(`after the hang-ups: the other session's page answered ${first.status} at ${Math.round(firstMs)} ms `
    + `(${first.status !== 200 ? first.text.slice(0, 140) : 'ok'}); first 200 at ${freedMs == null ? 'never' : `${Math.round(freedMs)} ms`}; `
    + `statuses ${[...new Set(statuses)].join('/')} over ${statuses.length} tries; `
    + `the 18 hung-up fetches settled here at ${Math.round(await hungUp)} ms`);
  if (first.status !== 200) {
    assert.ok(first.body && typeof first.body.error === 'string', 'a JSON {error} the clients decode');
    assert.ok(!first.body.error.includes(d.tmp) && !first.body.error.includes('/'), `no path in "${first.body.error}"`);
    assert.ok(first.status >= 500, 'a 5xx: the page row fails and offers Retry');
  }
  // Nothing leaks: the reader threads go once idle, and the daemon is as before.
  await wait(35_000);
  t.diagnostic(`threads ${threads0} before, ${threadsOf(pid)} after the idle time; RSS ${Math.round(rssOf(pid) / MiB)} MiB`);
  assert.ok(threadsOf(pid) <= threads0, `threads ${threadsOf(pid)} against ${threads0} before`);
  assert.strictEqual(first.status, 200, `another session's page right after the hang-ups: ${first.status} ${first.text.slice(0, 140)}`);
  assert.ok(freedMs < 2000, `the dead requests held the readers for ${Math.round(freedMs)} ms`);
});
