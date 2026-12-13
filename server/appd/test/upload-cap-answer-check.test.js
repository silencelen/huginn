'use strict';
// POST /v1/uploads past the 128 MiB cap, from the sides upload-cap-answer does not pin:
// - a caller that trickles after the cap is ended by the daemon's own time bound
//   (requestTimeout is off, so nothing else would end it), hears exactly one 413
//   and nothing after it, and the store keeps no part of the body;
// - a store that cannot take the file still answers byte for byte as it did
//   before the cap's answer changed (507 ENOSPC, 500 EROFS).
//
// One over-cap body per run: the daemon writes 128 MiB into its store before the
// cap (deleted at once). The data dir sits on /dev/shm when it has room for the
// cap, the 8 MiB drain past it and a margin, so that body costs memory for a
// moment instead of 128 MiB of disk writes; a smaller /dev/shm (a container's
// 64 MiB) would fail the upload with 507 ENOSPC, so the store then stays in the
// OS tmp dir.
//
// SAFETY: a scratch HOME, Claude folder, data and token, a private tmux socket,
// no weekly ccusage, and a port from this file's own block (daemon-port.js).
// The store-failure check mounts a small tmpfs on the scratch store only.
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
const CAP = 128 * MiB; // UPLOAD_MAX_BYTES
// The room /dev/shm needs to hold the store counts TWO over-cap bodies (the cap
// and the 8 MiB drain past it) and a margin: upload-cap-answer sorts next to
// this file and runs beside it at a test concurrency of 2 or more, its store on
// /dev/shm too. Counting one body, both took a /dev/shm with 152-288 MiB free
// (a container's 256 MiB, say) and filled it: 507 ENOSPC.
const SHM_ROOM = 2 * (CAP + 8 * MiB) + 16 * MiB;
const TOO_LARGE = 'that file is too large (max 128MB)';
const PORT = 18680 + (process.pid % 20);
let tmp, shm, store, token, daemon, port, mounted = null;
let daemonOut = '';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-upcap-check-'));
  let room = 0;
  try { const s = fs.statfsSync('/dev/shm'); room = s.bavail * s.bsize; } catch { /* none: the OS tmp dir */ }
  shm = room >= SHM_ROOM ? fs.mkdtempSync('/dev/shm/appd-upcap-check-') : null;
  const data = shm || path.join(tmp, 'data');
  for (const d of ['state', 'claude', 'home', 'shim']) fs.mkdirSync(path.join(tmp, d));
  fs.mkdirSync(data, { recursive: true });
  store = path.join(data, 'uploads');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'shim', 'claude'), '#!/bin/sh\nexec cat >/dev/null\n', { mode: 0o755 });
  port = await freePortInBlock(18680, PORT);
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
      HUGINN_APPD_TMUX_SOCKET: `huginn-test-upcapchk-${process.pid}`,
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

const head = (name, total) => `POST /v1/uploads?name=${name} HTTP/1.1\r\nHost: 127.0.0.1:${port}\r\n`
  + `Authorization: Bearer ${token}\r\nContent-Type: application/octet-stream\r\nContent-Length: ${total}\r\n\r\n`;

/** The daemon's over-cap line for `name` after log offset `from`: [bytes past the cap, how it ended]. */
async function overCapLine(name, from) {
  const re = new RegExp(`uploads: ${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')} over the size cap: (\\d+) bytes past it read and dropped, ([^\\n]*)`);
  for (let i = 0; i < 100; i++) {
    const m = re.exec(daemonOut.slice(from));
    if (m) return [Number(m[1]), m[2]];
    await wait(100);
  }
  assert.fail(`no over-cap line for ${name}: ${daemonOut.slice(from).slice(-600)}`);
  return null;
}

/** An answer's lines without Date and the daemon's version header (both change on their own), body last. */
function shape(answer) {
  const at = answer.indexOf('\r\n\r\n');
  return [...answer.slice(0, at).split('\r\n').filter((l) => !/^(?:date|x-huginn-appd):/i.test(l)), '', answer.slice(at + 4)];
}

/** A small upload written whole, then read until its answer is complete. */
function smallUpload(name, total) {
  return new Promise((resolve) => {
    const sock = net.connect(port, '127.0.0.1');
    const got = [];
    const text = () => Buffer.concat(got).toString('latin1');
    sock.setTimeout(60_000, () => sock.destroy());
    sock.on('data', (b) => {
      got.push(b);
      const a = text();
      const at = a.indexOf('\r\n\r\n');
      const len = /\r\ncontent-length: *(\d+)/i.exec(a.slice(0, at));
      if (at >= 0 && len && a.length - at - 4 >= Number(len[1])) sock.end();
    });
    sock.on('error', () => { /* the answer read so far is the result */ });
    sock.on('close', () => resolve(text()));
    sock.on('connect', () => { sock.write(head(name, total)); sock.write(Buffer.alloc(total, 0x62)); });
  });
}

test('a caller that trickles past the cap is cut by the time bound, hears one 413 and nothing after it, and no file is kept', async () => {
  const from = daemonOut.length;
  const r = await new Promise((resolve) => {
    const sock = net.connect(port, '127.0.0.1');
    const got = [];
    let tick = null;
    let gaveUp = false;
    const net60 = setTimeout(() => { gaveUp = true; sock.destroy(); }, 60_000);
    sock.on('data', (b) => got.push(b));
    sock.on('error', () => { /* a cut may reset the socket */ });
    sock.on('close', () => {
      clearTimeout(net60);
      clearInterval(tick);
      resolve({ answer: Buffer.concat(got).toString('latin1'), gaveUp });
    });
    sock.on('connect', () => {
      sock.write(head('trickle.bin', CAP + MiB));
      const chunk = Buffer.alloc(256 * 1024, 0x61);
      let sent = 0;
      const pump = () => {
        while (sent < CAP + 1) {
          if (sock.destroyed) return;
          const n = Math.min(chunk.length, CAP + 1 - sent);
          sent += n;
          if (!sock.write(n === chunk.length ? chunk : chunk.subarray(0, n))) { sock.once('drain', pump); return; }
        }
        // One byte past the cap is on its way: from here one byte every 4 s, never the rest.
        tick = setInterval(() => { if (!sock.destroyed) sock.write('a'); }, 4000);
      };
      pump();
    });
  });
  assert.equal(r.gaveUp, false, 'nothing cut a caller that trickles past the cap (60 s)');
  const [past, how] = await overCapLine('trickle.bin', from);
  assert.equal(how, 'cut after 5000 ms', `a trickle is ended by the time bound (${past} bytes past the cap)`);
  assert.ok(past < 1024, `${past} bytes past the cap from a one-byte trickle`);
  assert.deepEqual(r.answer.match(/HTTP\/1\.1 \d{3} /g), ['HTTP/1.1 413 '], `one answer, the 413: ${r.answer.slice(0, 400)}`);
  const s = shape(r.answer);
  assert.ok(s.includes('Connection: close'), s.join(' | '));
  assert.ok(s.includes(`Content-Length: ${Buffer.byteLength(JSON.stringify({ error: TOO_LARGE }))}`), s.join(' | '));
  assert.equal(s[s.length - 1], JSON.stringify({ error: TOO_LARGE }), 'the 413 body and not one byte after it');
  assert.deepEqual(fs.readdirSync(store).filter((n) => n.startsWith('up-')), [], 'the store kept part of the over-cap body');
});

test('a store that cannot take the file answers byte for byte as before: 507 ENOSPC, 500 EROFS', async (t) => {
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
    const full = JSON.stringify({ error: 'huginn could not save the file (ENOSPC)' });
    assert.deepEqual(shape(await smallUpload('full.bin', MiB)), [
      'HTTP/1.1 507 Insufficient Storage',
      'Content-Type: application/json; charset=utf-8',
      `Content-Length: ${full.length}`,
      'Connection: keep-alive',
      'Keep-Alive: timeout=5',
      '',
      full,
    ]);
    assert.ok(mount(['-o', 'remount,ro', '-t', 'tmpfs', 'tmpfs', store]), 'the store must actually be read-only');
    const ro = JSON.stringify({ error: 'huginn could not save the file (EROFS)' });
    assert.deepEqual(shape(await smallUpload('ro.bin', 26)), [
      'HTTP/1.1 500 Internal Server Error',
      'Content-Type: application/json; charset=utf-8',
      `Content-Length: ${ro.length}`,
      'Connection: keep-alive',
      'Keep-Alive: timeout=5',
      '',
      ro,
    ]);
  } finally {
    try { execFileSync('umount', [store], { stdio: 'ignore' }); mounted = null; } catch { /* after() tries again */ }
  }
});
