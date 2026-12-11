'use strict';
// POST /v1/uploads over the 128 MiB cap: the caller HEARS the 413.
//
// The cap used to cut the body with req.destroy() the moment it passed 128 MiB,
// so the 413 written after it never arrived: the caller saw only a reset, never
// "that file is too large (max 128MB)", and a client that retries a reset sent
// the whole body again (a 200 MB test body went six times). Now the 413 goes out
// at once with Connection: close, the daemon reads on and throws away at most
// 8 MiB more (or 5 s), and only then cuts the socket.
//
// Each over-cap upload makes the daemon write 128 MiB into its scratch store
// (deleted at once); this file sends two, the fewest that show both clients.
// The store (HUGINN_APPD_DATA) sits on /dev/shm when it has room for the cap,
// the drain past it and a margin, so those bodies cost memory for a moment
// instead of 256 MiB of disk writes; a smaller /dev/shm (a container's 64 MiB)
// would fail the upload with 507 ENOSPC instead of the 413, so the store then
// stays in the OS tmp dir. after() removes it with the rest of the scratch.
//
// SAFETY: a scratch HOME, Claude folder, data and token, a private tmux socket,
// no weekly ccusage, and a port from this file's own block (daemon-port.js).
// The store-failure checks mount a small tmpfs on the scratch store only.
require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const net = require('node:net');
const path = require('node:path');
const crypto = require('node:crypto');
const { freePortInBlock, ownDaemon } = require('./daemon-port');

const MiB = 1024 * 1024;
const CAP = 128 * MiB;     // UPLOAD_MAX_BYTES
const DRAIN = 8 * MiB;     // what the daemon reads past the cap at most before it cuts
// The room /dev/shm needs to hold the store counts TWO over-cap bodies and a
// margin: upload-cap-answer-check sorts next to this file and runs beside it at
// a test concurrency of 2 or more, its store on /dev/shm too. Counting one
// body, both took a /dev/shm with 152-288 MiB free (a container's 256 MiB, say)
// and filled it: 507 ENOSPC.
const SHM_ROOM = 2 * (CAP + DRAIN) + 16 * MiB;
const TOO_LARGE = 'that file is too large (max 128MB)';
const PORT = 18660 + (process.pid % 20);
let tmp, shm, data, token, daemon, port, mounted = null;
let daemonOut = '';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-upcap-'));
  let room = 0;
  try { const s = fs.statfsSync('/dev/shm'); room = s.bavail * s.bsize; } catch { /* none: the OS tmp dir */ }
  shm = room >= SHM_ROOM ? fs.mkdtempSync('/dev/shm/appd-upcap-') : null;
  data = shm || path.join(tmp, 'data');
  for (const d of ['state', 'claude', 'home', 'shim']) fs.mkdirSync(path.join(tmp, d));
  fs.mkdirSync(data, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'shim', 'claude'), '#!/bin/sh\nexec cat >/dev/null\n', { mode: 0o755 });
  port = await freePortInBlock(18660, PORT);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${path.join(tmp, 'shim')}:${process.env.PATH}`,
      HOME: path.join(tmp, 'home'),
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: data,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: `huginn-test-upcap-${process.pid}`,
      HUGINN_APPD_TELEGRAM_SCRIPT: '',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (b) => { daemonOut += b; });
  daemon.stderr.on('data', (b) => { daemonOut += b; });
  await ownDaemon(daemon, () => daemonOut, port);
});

after(async () => {
  if (daemon) { daemon.kill('SIGKILL'); await wait(200); }
  if (mounted) { try { execFileSync('umount', [mounted], { stdio: 'ignore' }); } catch { /* busy or gone */ } }
  for (const d of [tmp, shm]) if (d) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/**
 * One POST /v1/uploads of `total` bytes on a raw socket. With readWhileWriting
 * the answer is read as it comes; without it nothing is read until the whole
 * body is written (the order of a client that writes first). Once a whole
 * answer is in and the body is written, the client closes its side.
 */
function upload(total, { readWhileWriting }) {
  return new Promise((resolve) => {
    const sock = net.connect(port, '127.0.0.1');
    const got = [];
    let sent = 0;
    let error = null;
    let answerAt = null;
    const answer = () => Buffer.concat(got).toString('utf8');
    const complete = () => {
      const a = answer();
      const head = a.indexOf('\r\n\r\n');
      const len = /\r\ncontent-length: *(\d+)/i.exec(a.slice(0, head));
      return head >= 0 && len && Buffer.byteLength(a.slice(head + 4)) >= Number(len[1]);
    };
    sock.setTimeout(120_000, () => sock.destroy(new Error('no answer and no close in 120 s')));
    if (!readWhileWriting) sock.pause();
    sock.on('data', (b) => {
      if (answerAt === null) answerAt = sent;
      got.push(b);
      if (sent >= total && complete()) sock.end();
    });
    sock.on('error', (e) => { error = e; });
    sock.on('close', () => resolve({ answer: answer(), sent, error, answerAt }));
    sock.on('connect', () => {
      sock.write(`POST /v1/uploads?name=big.bin HTTP/1.1\r\nHost: 127.0.0.1:${port}\r\n`
        + `Authorization: Bearer ${token}\r\nContent-Type: application/octet-stream\r\nContent-Length: ${total}\r\n\r\n`);
      const chunk = Buffer.alloc(256 * 1024, 0x61);
      const pump = () => {
        while (sent < total) {
          if (sock.destroyed) return;
          const n = Math.min(chunk.length, total - sent);
          sent += n;
          if (!sock.write(n === chunk.length ? chunk : chunk.subarray(0, n))) { sock.once('drain', pump); return; }
        }
        if (complete()) sock.end();
        sock.resume();
      };
      pump();
    });
  });
}

/** The status and JSON body of a raw answer. */
function parsed(a) {
  const status = Number((/^HTTP\/1\.1 (\d{3}) /.exec(a) || [])[1]);
  let body = null;
  try { body = JSON.parse(a.slice(a.indexOf('\r\n\r\n') + 4)); } catch { /* none */ }
  return { status, body };
}

/** The daemon's over-cap line for the upload that started at log offset `from`: [bytes past the cap, how it ended]. */
async function overCapLine(from) {
  for (let i = 0; i < 100; i++) {
    const m = /uploads: big\.bin over the size cap: (\d+) bytes past it read and dropped, ([^\n]*)/.exec(daemonOut.slice(from));
    if (m) return [Number(m[1]), m[2]];
    await wait(100);
  }
  assert.fail(`no over-cap line in the daemon log: ${daemonOut.slice(from).slice(-600)}`);
  return null;
}

let big = null;
let bigFrom = 0;

test('a client that reads while it writes gets the 413 and its message, not a reset', async () => {
  bigFrom = daemonOut.length;
  big = await upload(CAP + 64 * MiB, { readWhileWriting: true });
  const { status, body } = parsed(big.answer);
  assert.equal(status, 413, `the answer, not a bare reset (${big.error && big.error.code}): ${big.answer.slice(0, 300)}`);
  assert.match(big.answer.split('\r\n\r\n')[0], /\r\nconnection: close(\r\n|$)/i, 'the connection is not kept for another request');
  assert.deepEqual(body, { error: TOO_LARGE });
  assert.ok(big.answerAt !== null && big.answerAt < CAP + 64 * MiB, 'the answer came while the body was still being written');
});

test('the daemon stops reading within its bound past the cap, then cuts the socket', async () => {
  assert.ok(big, 'the over-cap upload ran');
  const [past, how] = await overCapLine(bigFrom);
  assert.ok(past <= DRAIN + MiB, `the daemon read ${past} bytes past the cap; the bound is ${DRAIN}`);
  assert.match(how, /^cut (past 8388608 bytes|after 5000 ms)$/, how);
  // From the socket: the daemon never read the body to its end, the client could not write it all.
  assert.ok(big.sent < CAP + 64 * MiB, `the client wrote all ${big.sent} bytes: nothing stopped reading`);
  assert.ok(big.error, 'the socket was cut, not closed as if the body had been taken');
});

test('a body just over the cap, written whole before reading, gets the same 413 on a clean close', async () => {
  const from = daemonOut.length;
  const r = await upload(CAP + MiB, { readWhileWriting: false });
  const { status, body } = parsed(r.answer);
  assert.equal(status, 413, `(${r.error && r.error.code}): ${r.answer.slice(0, 300)}`);
  assert.deepEqual(body, { error: TOO_LARGE });
  assert.equal(r.error, null, 'the rest of a small over-cap body is read, so the close is clean');
  const [past, how] = await overCapLine(from);
  assert.equal(how, 'the body ended');
  assert.ok(past <= MiB, `${past} bytes past the cap`);
});

test('a store that cannot take the file still answers with its errno, unchanged', async (t) => {
  const store = path.join(data, 'uploads');
  fs.mkdirSync(store, { recursive: true });
  const mount = (args) => {
    try { execFileSync('mount', args, { stdio: 'ignore' }); return true; } catch { return false; }
  };
  if (!mount(['-t', 'tmpfs', '-o', 'size=256k', 'tmpfs', store])) {
    t.skip('this host cannot mount a tmpfs, so no full or read-only store can be built');
    return;
  }
  mounted = store;
  try {
    // A full store: 507 with ENOSPC, the rest of the body drained, no Connection: close.
    const full = await upload(MiB, { readWhileWriting: false });
    const f = parsed(full.answer);
    assert.equal(f.status, 507, full.answer.slice(0, 300));
    assert.deepEqual(f.body, { error: 'huginn could not save the file (ENOSPC)' });
    assert.equal(full.error, null, 'a store failure drains the body, so the close is clean');
    assert.doesNotMatch(full.answer.split('\r\n\r\n')[0], /\r\nconnection: close/i);
    // A read-only store: 500 with EROFS.
    assert.ok(mount(['-o', 'remount,ro', '-t', 'tmpfs', 'tmpfs', store]), 'the store must actually be read-only');
    const ro = await upload(26, { readWhileWriting: true });
    const r = parsed(ro.answer);
    assert.equal(r.status, 500, ro.answer.slice(0, 300));
    assert.deepEqual(r.body, { error: 'huginn could not save the file (EROFS)' });
  } finally {
    try { execFileSync('umount', [store], { stdio: 'ignore' }); mounted = null; } catch { /* after() tries again */ }
  }
});
