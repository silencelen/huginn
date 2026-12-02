'use strict';
// Screen shares, the pure half (lib/shares.js): the state machine, the frame
// rules, the ring, retention and the store. Attack list D2-D5 and D7 of the
// screen-share contract (docs/design/screen-share.md). No daemon, no tmux.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { PassThrough } = require('node:stream');
const S = require('../lib/shares');

const T0 = 1_800_000_000_000;
const DAY = 24 * 3600_000;

function png(w, h, pad = 64) {
  const b = Buffer.alloc(33 + pad);
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]).copy(b, 0);
  b.writeUInt32BE(13, 8);
  b.write('IHDR', 12, 'latin1');
  b.writeUInt32BE(w, 16);
  b.writeUInt32BE(h, 20);
  return b;
}
function jpeg(w, h, pad = 64) {
  return Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10]), Buffer.alloc(14),
    Buffer.from([0xff, 0xc0, 0x00, 0x11, 0x08, h >> 8, h & 255, w >> 8, w & 255, 0x03]), Buffer.alloc(14 + pad),
    Buffer.from([0xff, 0xd9])]);
}
const scratch = () => fs.mkdtempSync(path.join(os.tmpdir(), 'shares-pure-'));
const mode = (p) => fs.lstatSync(p).mode & 0o777;

function accepted(kind = 'watch', clientId = 'phone-1') {
  const reg = S.newRegistry();
  const { share } = S.offer(reg, { session: 'alpha', kind, reason: 'see the failing test', now: T0 });
  S.accept(reg, share.id, { clientId, target: 'screen', now: T0 + 1 });
  return { reg, share };
}
const hdr = (seq, now, extra = {}) => ({ clientId: 'phone-1', mime: 'image/png', seq: String(seq), at: String(now), size: '100x50', now, ...extra });

test('D3: one open share per session, 429 within 60 s of a decline or an expiry, the offer expires at exactly 120 s', () => {
  const reg = S.newRegistry();
  const a = S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'check the build', now: T0 });
  assert.equal(a.share.state, 'offered');
  assert.equal(S.offer(reg, { session: 'alpha', kind: 'screenshot', reason: 'again', now: T0 + 1 }).status, 409);
  assert.ok(S.offer(reg, { session: 'beta', kind: 'watch', reason: 'another session', now: T0 }).share, 'another session is not held back');
  S.tick(reg, T0 + S.OFFER_MS - 1);
  assert.equal(a.share.state, 'offered');
  S.tick(reg, T0 + S.OFFER_MS);
  assert.deepEqual([a.share.state, a.share.endedBy, a.share.endedAt], ['expired', 'expired', T0 + S.OFFER_MS]);
  const t1 = T0 + S.OFFER_MS;
  assert.equal(S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'r', now: t1 + S.QUIET_MS - 1 }).status, 429);
  const b = S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'r', now: t1 + S.QUIET_MS });
  assert.equal(b.share.state, 'offered', 'allowed again once the minute is over');
  const d = S.decline(reg, b.share.id, { now: t1 + S.QUIET_MS + 5 });
  assert.deepEqual([d.share.state, d.share.endedBy], ['declined', 'user']);
  assert.equal(S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'r', now: t1 + S.QUIET_MS + 10 }).status, 429);
  // The person's own "Share screen" is no card: accepted at once, bound to that client.
  const own = S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'started by you', now: t1 + S.QUIET_MS + 11, client: { id: 'install-1' }, target: 'screen' });
  assert.deepEqual([own.share.state, own.share.client.id, own.share.target], ['accepted', 'install-1', 'screen']);
  assert.equal(S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'r', now: t1 + 10 * S.QUIET_MS }).status, 409, 'still one open share');
});

test('D3: two Accepts: the first wins, the second is 409 and changes nothing; an ended share cannot be accepted', () => {
  const reg = S.newRegistry();
  const { share } = S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'r', now: T0 });
  const one = S.accept(reg, share.id, { clientId: 'phone-1', target: 'screen', name: 'Pixel', kind: 'android', now: T0 + 5 });
  const two = S.accept(reg, share.id, { clientId: 'desk-2', target: 'window', now: T0 + 6 });
  assert.equal(one.share.state, 'accepted');
  assert.equal(two.status, 409);
  assert.deepEqual([share.client, share.target], [{ id: 'phone-1', kind: 'android', name: 'Pixel' }, 'screen']);
  const { share: late } = S.offer(reg, { session: 'beta', kind: 'watch', reason: 'r', now: T0 });
  S.tick(reg, T0 + S.OFFER_MS);
  assert.equal(S.accept(reg, late.id, { clientId: 'phone-1', target: 'screen', now: T0 + S.OFFER_MS + 1 }).status, 409);
  assert.equal(S.accept(reg, 'not-an-id', { clientId: 'phone-1', target: 'screen', now: T0 }).status, 404);
  const { share: c } = S.offer(reg, { session: 'gamma', kind: 'watch', reason: 'r', now: T0 });
  assert.equal(S.accept(reg, c.id, { clientId: '', target: 'screen', now: T0 }).status, 400, 'no client id: nobody to bind');
  assert.equal(S.accept(reg, c.id, { clientId: 'phone-1', target: 'desktop', now: T0 }).status, 400);
  assert.equal(c.state, 'offered');
});

test('D2: no frame before Accept, only from the accepted client, none after the end; a screenshot takes one frame', () => {
  const reg = S.newRegistry();
  const { share } = S.offer(reg, { session: 'alpha', kind: 'screenshot', reason: 'r', now: T0 });
  assert.equal(S.frameProblem(share, hdr(1, T0 + 10)).status, 409, 'offered: nothing before Accept');
  S.accept(reg, share.id, { clientId: 'phone-1', target: 'screen', now: T0 + 20 });
  assert.equal(S.frameProblem(share, hdr(1, T0 + 30, { clientId: 'desk-2' })).status, 403);
  assert.equal(S.frameProblem(share, hdr(1, T0 + 30, { clientId: '' })).status, 403);
  const ok = S.frameProblem(share, hdr(1, T0 + 30));
  assert.equal(ok.status, undefined);
  assert.deepEqual(ok.frame, { mime: 'image/png', seq: 1, at: T0 + 30, w: 100, h: 50 });
  S.noteFrame(share, { ...ok.frame, bytes: 97 }, { now: T0 + 40, replayMs: 600_000 });
  assert.equal(share.state, 'live');
  assert.deepEqual(share.lastFrame, { seq: 1, at: T0 + 30, w: 100, h: 50, mime: 'image/png', bytes: 97 });
  assert.equal(S.frameProblem(share, hdr(2, T0 + 10_000)).status, 409, 'a screenshot share takes one frame');
  assert.equal(S.frameFor(share, { after: -1 }).seq, 1);
  S.stop(reg, share.id, { by: 'user', now: T0 + 20_000 });
  assert.deepEqual([share.state, share.endedBy], ['ended', 'user']);
  assert.equal(S.frameFor(share, { after: -1 }), null, 'no frame of an ended share is handed out');
  assert.equal(S.frameProblem(share, hdr(3, T0 + 30_000)).status, 409);
  // A screenshot share not finished within its bound ends by itself.
  const { share: s2 } = S.offer(reg, { session: 'beta', kind: 'screenshot', reason: 'r', now: T0 });
  S.accept(reg, s2.id, { clientId: 'phone-1', target: 'screen', now: T0 + 1 });
  S.tick(reg, T0 + 1 + S.SHOT_MS);
  assert.deepEqual([s2.state, s2.endedBy], ['ended', 'expired']);
});

test('D4: frame headers: missing, malformed, out of range, a seq that does not grow, a wrong type, faster than 2.5 s', () => {
  const { share } = accepted();
  const now = T0 + 60_000;
  const bad = [
    [{ mime: 'image/gif' }, 415], [{ mime: 'text/html' }, 415], [{ mime: '' }, 415], [{ mime: undefined }, 415],
    [{ seq: undefined }, 400], [{ seq: '' }, 400], [{ seq: '-1' }, 400], [{ seq: '1.5' }, 400], [{ seq: '1e3' }, 400],
    [{ seq: '../../etc/x' }, 400], [{ seq: '12345678901' }, 400], [{ seq: ' 1' }, 400],
    [{ at: undefined }, 400], [{ at: 'soon' }, 400], [{ at: '0' }, 400], [{ at: String(now + 2 * DAY) }, 400],
    [{ size: undefined }, 400], [{ size: '100' }, 400], [{ size: '100x' }, 400], [{ size: '0x10' }, 400],
    [{ size: '2000x100' }, 400], [{ size: '100x50x2' }, 400], [{ size: '100X50' }, 400],
  ];
  for (const [extra, status] of bad) {
    assert.equal(S.frameProblem(share, hdr(5, now, extra)).status, status, JSON.stringify(extra));
  }
  assert.equal(share.lastFrame, null, 'nothing noted');
  const ok = S.frameProblem(share, hdr(5, now, { mime: 'image/jpeg; q=0.8', size: '1568x882' }));
  assert.deepEqual(ok.frame, { mime: 'image/jpeg', seq: 5, at: now, w: 1568, h: 882 });
  S.noteFrame(share, { ...ok.frame, bytes: 10 }, { now, replayMs: 600_000 });
  assert.equal(S.frameProblem(share, hdr(5, now + S.FRAME_GAP_MS)).status, 400, 'the same seq again');
  assert.equal(S.frameProblem(share, hdr(4, now + S.FRAME_GAP_MS)).status, 400, 'an older seq');
  assert.equal(S.frameProblem(share, hdr(6, now + S.FRAME_GAP_MS - 1)).status, 429);
  assert.equal(S.frameProblem(share, hdr(6, now + S.FRAME_GAP_MS)).status, undefined);
  share.busy = true;
  assert.equal(S.frameProblem(share, hdr(6, now + S.FRAME_GAP_MS)).status, 429, 'one upload at a time per share');
});

test('D4: imageInfo reads the magic bytes and the real size; anything else is null', () => {
  assert.deepEqual(S.imageInfo(png(320, 200)), { mime: 'image/png', w: 320, h: 200 });
  assert.deepEqual(S.imageInfo(jpeg(1568, 882)), { mime: 'image/jpeg', w: 1568, h: 882 });
  assert.equal(S.imageInfo(Buffer.from('GIF89a........................')), null);
  assert.equal(S.imageInfo(Buffer.from('<html><body>not an image</body></html>')), null);
  assert.equal(S.imageInfo(png(320, 200).subarray(0, 20)), null, 'truncated');
  assert.equal(S.imageInfo(Buffer.from([0xff, 0xd8, 0xff, 0xd9])), null, 'a JPEG with no frame header');
  assert.equal(S.imageInfo(Buffer.alloc(0)), null);
});

test('D4: the body reader refuses past the cap before the body ends and keeps nothing past it', async () => {
  const s = new PassThrough();
  const p = S.readCapped(s, 1000);
  s.write(Buffer.alloc(600));
  s.write(Buffer.alloc(600));
  await assert.rejects(p, (e) => e.tooLarge === true);
  assert.equal(s.writableEnded, false, 'refused while the sender was still sending');
  const t = new PassThrough();
  const q = S.readCapped(t, 1000);
  t.end(Buffer.alloc(1000, 7));
  assert.equal((await q).length, 1000);
});

test('D5: the ring keeps the last N minutes of frames and always the newest one', () => {
  const { share } = accepted();
  const replayMs = 10 * 60_000;
  let dropped = [];
  for (let i = 1; i <= 5; i++) {
    const at = T0 + i * 4 * 60_000;
    dropped = dropped.concat(S.noteFrame(share, { mime: 'image/png', seq: i, at, w: 10, h: 10, bytes: 9 }, { now: at, replayMs }));
  }
  assert.deepEqual(share.frames.map((f) => f.seq), [3, 4, 5], 'frames older than ten minutes went');
  assert.deepEqual(dropped.map((f) => f.seq), [1, 2]);
  const later = T0 + 5 * 4 * 60_000 + 60 * 60_000;
  assert.deepEqual(S.pruneRing(share, { now: later, replayMs }).map((f) => f.seq), [3, 4]);
  assert.deepEqual(share.frames.map((f) => f.seq), [5], 'the newest stays for the session to see');
});

test('D5: retention 24 h after the end; a restart ends open shares as "daemon" and the clock runs from then', () => {
  const reg = S.newRegistry();
  const a = S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'r', now: T0 }).share;
  const b = S.offer(reg, { session: 'beta', kind: 'watch', reason: 'r', now: T0 }).share;
  S.accept(reg, b.id, { clientId: 'phone-1', target: 'screen', now: T0 + 1 });
  const c = S.offer(reg, { session: 'gamma', kind: 'watch', reason: 'r', now: T0 }).share;
  S.decline(reg, c.id, { now: T0 + 2 });
  const t1 = T0 + 3_600_000;
  const ended = S.endOpen(reg, 'daemon', t1);
  assert.deepEqual(ended.map((s) => s.id).sort(), [a.id, b.id].sort());
  for (const s of [a, b]) assert.deepEqual([s.state, s.endedBy, s.endedAt], ['ended', 'daemon', t1]);
  assert.deepEqual([c.state, c.endedAt], ['declined', T0 + 2], 'an ended share keeps its own end');
  assert.deepEqual(S.retention(reg, T0 + 2 + DAY - 1), []);
  assert.deepEqual(S.retention(reg, T0 + 2 + DAY), [c.id]);
  assert.deepEqual(S.retention(reg, t1 + DAY).sort(), [a.id, b.id, c.id].sort());
});

test('D5: the store: folders 0700, frames and share.json 0600, links never followed, a reload ends open shares', () => {
  const tmp = scratch();
  try {
    const root = path.join(tmp, 'shares');
    const outside = path.join(tmp, 'outside');
    fs.mkdirSync(outside);
    fs.writeFileSync(path.join(outside, 'keep.txt'), 'mine');
    const { reg, share } = accepted();
    S.ensureDir(root, share.id);
    assert.equal(mode(root), 0o700);
    assert.equal(mode(path.join(root, share.id)), 0o700);
    S.writeFrame(root, share.id, 7, 'image/png', png(10, 10));
    S.noteFrame(share, { mime: 'image/png', seq: 7, at: T0, w: 10, h: 10, bytes: png(10, 10).length }, { now: T0 + 5, replayMs: 600_000 });
    S.saveShare(root, share);
    assert.equal(mode(path.join(root, share.id, '7.png')), 0o600);
    assert.equal(mode(path.join(root, share.id, 'share.json')), 0o600);
    assert.deepEqual(S.readFrame(root, share.id, share.lastFrame), png(10, 10));
    // A frame file swapped for a link is not read.
    fs.renameSync(path.join(root, share.id, '7.png'), path.join(outside, '7.png'));
    fs.symlinkSync(path.join(outside, '7.png'), path.join(root, share.id, '7.png'));
    assert.equal(S.readFrame(root, share.id, share.lastFrame), null);
    // Planted: a link in place of a share folder, and a share.json that is a link.
    const plantedId = '11111111-2222-4333-8444-555555555555';
    fs.symlinkSync(outside, path.join(root, plantedId));
    const twoId = '66666666-7777-4888-9999-aaaaaaaaaaaa';
    fs.mkdirSync(path.join(root, twoId), { mode: 0o700 });
    fs.writeFileSync(path.join(outside, 'share.json'), JSON.stringify({ ...S.view(share), id: twoId }));
    fs.symlinkSync(path.join(outside, 'share.json'), path.join(root, twoId, 'share.json'));
    const loaded = S.loadAll(root, { now: T0 + 3600_000 });
    assert.deepEqual(loaded.map((s) => s.id), [share.id], 'only the real share');
    assert.deepEqual([loaded[0].state, loaded[0].endedBy, loaded[0].endedAt], ['ended', 'daemon', T0 + 3600_000]);
    assert.throws(() => fs.lstatSync(path.join(root, plantedId)), /ENOENT/, 'the planted link itself was removed');
    assert.equal(fs.readFileSync(path.join(outside, 'keep.txt'), 'utf8'), 'mine', 'and not what it pointed at');
    // Removing a share folder unlinks a link inside it, never its target.
    assert.equal(S.removeShare(root, share.id), true);
    assert.throws(() => fs.lstatSync(path.join(root, share.id)), /ENOENT/);
    assert.ok(fs.existsSync(path.join(outside, '7.png')));
    // A share root that is a link is refused, not written through.
    const root2 = path.join(tmp, 'shares2');
    fs.symlinkSync(outside, root2);
    assert.throws(() => S.ensureDir(root2, share.id), /not a plain folder/);
    assert.equal(fs.existsSync(path.join(outside, share.id)), false);
    void reg;
  } finally { fs.rmSync(tmp, { recursive: true, force: true }); }
});

test('D7: the reason is the session\'s words, cleaned: controls, bidi and line separators gone, at most 200', () => {
  assert.equal(S.cleanReason('look\u{202e} at\u{2028}this\x1b[31m\nnow\u{2066}'), 'look at this (31m now');
  assert.equal(S.cleanReason('  '), '');
  assert.equal(S.cleanReason(42), '');
  const reg = S.newRegistry();
  assert.equal(S.offer(reg, { session: 'alpha', kind: 'watch', reason: '\u{202e}\u{2028} ', now: T0 }).status, 400);
  assert.equal(S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'x'.repeat(201), now: T0 }).status, 400);
  assert.equal(S.offer(reg, { session: 'alpha', kind: 'watch', reason: 'x'.repeat(200), now: T0 }).share.reason.length, 200);
  assert.equal(S.offer(reg, { session: 'bad name', kind: 'watch', reason: 'r', now: T0 }).status, 400);
  assert.equal(S.offer(reg, { session: 'beta', kind: 'video', reason: 'r', now: T0 }).status, 400);
  const v = S.view(S.offer(reg, { session: 'beta', kind: 'watch', reason: 'r', now: T0 }).share);
  assert.deepEqual(Object.keys(v).sort(), ['client', 'endedAt', 'endedBy', 'id', 'kind', 'lastFrame', 'reason', 'requestedAt', 'session', 'state', 'target']);
});
