'use strict';
// Screen shares: a Claude Code session asks to see the person's screen, the
// person accepts on one of their clients, and frames come up from that client
// (docs/design/screen-share.md; the wire is docs/reference/api.md "Screen
// shares"). This file is the pure half and the store: the state machine, the
// frame rules, the ring, retention, and the folders under DATA/shares. The
// daemon's half - the routes, the spool tick, the push - is lib/sharehub.js.
//
// ⚠ CONSENT. Nothing is taken before Accept: a frame is stored only from the
// client the FIRST Accept bound, only while the share is accepted or live, and
// no frame of a share that is not open any more is handed to a session
// (frameFor). EVERY stop is the person's Stop: a stop call from any client,
// with any `by` (Android's own "Stop sharing" comes as the accepted client's),
// and the session's own, end the share, and no frame the session was not
// handed yet is handed over after it - a screenshot share's one frame included.
// A screenshot share takes one frame and ends once the session has been given
// it (or SHOT_MS after its Accept, whichever comes first); its client never
// calls stop for that, so until then the person can stop it unseen.
//
// ⚠ THE REASON IS THE SESSION'S WORDS, cleaned like a peer's (peerText: no
// controls, no bidi, no line separators, no square brackets) and shown by
// every client and in the push as a labelled line of the session's words
// ("Its reason: ..."), never inside quote marks, never as the daemon's own
// text. As defence in depth it holds no quote mark either: NFKC first, then
// every mark of the quote family, and every quote-shaped mark with nothing
// visible under it, becomes ʼ (U+02BC, a letter, not a quotation mark), and a
// run of them is one. A reason with nothing visible in it is no reason.

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { peerText } = require('./projectreports');

const KINDS = ['screenshot', 'watch'];
const TARGETS = ['screen', 'window'];
const STATES = ['offered', 'accepted', 'live', 'ended', 'declined', 'expired'];
const OPEN = ['offered', 'accepted', 'live'];
const ENDED_BY = ['user', 'session', 'expired', 'client', 'daemon'];
/** An offer nobody answered expires after this. */
const OFFER_MS = 120_000;
/** After a Decline or an expiry, the same session's next card waits this long (429). */
const QUIET_MS = 60_000;
/** A screenshot share is over this long after its Accept, frame or none. */
const SHOT_MS = 120_000;
/** At most one frame per share per this long. */
const FRAME_GAP_MS = 2_500;
const FRAME_MAX_BYTES = 1.5 * 1024 * 1024;
/**
 * A frame upload that sends no byte for FRAME_IDLE_MS, or is not whole
 * FRAME_TOTAL_MS after its body began, is cut (408). The daemon has no request
 * timeout, and a share takes one frame at a time: a phone that lost its network
 * mid-upload would otherwise hold the share forever. Silence, not slowness, is
 * what ends an upload early: a slow link that keeps sending gets the whole cap.
 */
const FRAME_IDLE_MS = 15_000;
const FRAME_TOTAL_MS = 120_000;
const LONG_EDGE_MAX = 1568;
const REASON_MAX = 200;
/** A share's folder goes this long after the share ended. */
const RETAIN_MS = 24 * 3600_000;
/** A frame's capture time is within this of the daemon's clock. */
const AT_SKEW_MS = 24 * 3600_000;
/** The MCP side waits at most this long for an Accept or a Decline (the offer expires at OFFER_MS). */
const ASK_WAIT_MS = 125_000;
/** The replay ring's default length, minutes (HUGINN_APPD_SHARE_REPLAY_MIN). */
const REPLAY_MIN = 10;
const ID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const SESSION_RE = /^[A-Za-z0-9_][A-Za-z0-9_.-]{0,49}$/;
const CLIENT_RE = /^[\x21-\x7e]{1,64}$/;
const MIMES = Object.freeze({ 'image/jpeg': 'jpg', 'image/png': 'png' });
const SHARE_JSON_MAX = 256 * 1024;

/**
 * The MCP server's spool for the share tools, beside the reports' (lib/projectreports.js
 * fileRequest and the rest take it as `spool`): `.shares/<session>/<id>.req.json` -> `.ans`.
 * An answer can carry a frame, base64: hence the larger, bounded answer read.
 */
const SPOOL = Object.freeze({
  dirname: '.shares',
  kinds: Object.freeze(['ask', 'shot', 'next', 'stop']),
  answerMax: 3 * 1024 * 1024,
  refused: (kind, rel) => `the screen-share spool folder is not a plain folder (${rel} is a link or not a folder), `
    + 'so nothing was asked of the daemon; huginn refuses to write through it',
});

const bad = (status, error) => ({ status, error });

// --------------------------------------------------------------- the words

/**
 * The quote family: every quotation mark (the Unicode property: the Po, Ps and
 * Pe ones), every Pi and Pf character (initial and final quotation
 * punctuation), and the UTS #39 look-alikes of " and ' that are punctuation,
 * symbols or modifier letters: U+0060 U+00B4, the modifier primes, commas and
 * half rings U+02B9-U+02BF, U+02C8 U+02CA U+02CB U+02DD U+02EE, the middle
 * accents U+02F4-U+02F6, the Greek U+0374 U+0384 U+1FBD U+1FBF U+1FEF U+1FFD
 * U+1FFE, Armenian U+055A U+055B U+055D, Hebrew geresh and gershayim U+05F3 U+05F4,
 * the NKo tone apostrophes U+07F4 U+07F5, Vedic U+1CD3, the primes U+2032-U+2037
 * and U+2057, the ditto mark U+3003, the quotation-mark ornaments U+275B-U+2760,
 * U+276E, U+276F and U+1F676-U+1F678, the saltillo U+A78B U+A78C, and U+FF40.
 * Letters of a script that only look like one (Hebrew yod, a Cree syllabic)
 * are left to their words. NFKC runs first, so some of these never get here
 * (U+0374 is U+02B9 by then, U+FF02 is ", U+00B4 is a space and U+0301: FLOATING);
 * they are listed all the same, so the family reads whole.
 */
const QUOTE_LIKE = /[\p{Quotation_Mark}\p{Pi}\p{Pf}\u{60}\u{b4}\u{2b9}-\u{2bf}\u{2c8}\u{2ca}\u{2cb}\u{2dd}\u{2ee}\u{2f4}-\u{2f6}\u{374}\u{384}\u{55a}\u{55b}\u{55d}\u{5f3}\u{5f4}\u{7f4}\u{7f5}\u{1cd3}\u{1fbd}\u{1fbf}\u{1fef}\u{1ffd}\u{1ffe}\u{2032}-\u{2037}\u{2057}\u{3003}\u{275b}-\u{2760}\u{276e}\u{276f}\u{a78b}\u{a78c}\u{ff40}\u{1f676}-\u{1f678}]/gu;
/**
 * A quote-shaped combining mark (grave, acute, double acute, the vertical lines
 * above, double grave, the commas above, the Cyrillic breathings) in a cluster
 * of marks with nothing visible under it: at the start, on a space, on an
 * invisible character. NFKC writes the spacing accents U+00B4 U+02DD U+0384
 * U+1FBD U+1FBF U+1FFD U+1FFE and their kin this way (U+00B4 is a space and
 * U+0301). The cluster and what it sits on become one ʼ; a mark on a letter is
 * that letter's accent and stays.
 */
const FLOATING = /(?:^|[\s\p{C}\p{Z}\p{Default_Ignorable_Code_Point}\u{2800}])\p{M}*[\u{300}\u{301}\u{30b}\u{30d}-\u{30f}\u{312}-\u{315}\u{340}\u{341}\u{343}\u{344}\u{485}\u{486}]\p{M}*/gu;
/** What a quote mark becomes: the modifier letter apostrophe, which closes nothing. */
const APOS = '\u{2bc}';
/** ʼ with more of them, or marks drawn on it, or invisible ones between: two would read as ”. */
const APOS_RUN = /\u{2bc}[\p{M}\p{Default_Ignorable_Code_Point}\u{2bc}]*/gu;
/** Nothing a person sees: spaces, controls, format and unassigned code points, marks with no base, fillers. */
const UNSEEN = /[\s\p{C}\p{Z}\p{M}\p{Default_Ignorable_Code_Point}\u{2800}]/gu;

/**
 * The reason as stored and shown: NFKC first (a compatibility or canonical
 * form of a quote mark is the mark itself by then, fullwidth brackets are
 * [ ]), then one
 * line, peer-cleaned, no quote mark (each is ʼ, a run of them one),
 * well-formed; '' for none, and for one made only of invisible characters
 * (zero-width, fillers, marks with nothing to sit on). Cleaning it again, or a
 * client's NFKC, changes nothing.
 */
function cleanReason(raw) {
  if (typeof raw !== 'string') return '';
  const t = peerText(raw.normalize('NFKC'));
  if (!t.replace(UNSEEN, '')) return '';
  return t.replace(FLOATING, APOS).replace(QUOTE_LIKE, APOS).replace(/\s+/g, ' ').replace(APOS_RUN, APOS)
    .trim()
    .toWellFormed();
}

function shortText(v, max) {
  if (typeof v !== 'string') return null;
  return [...cleanReason(v)].slice(0, max).join('') || null;
}

/** A client as a share keeps it, or null when its id is not one. */
function clientOf(id, name, kind) {
  const cid = typeof id === 'string' ? id.trim() : '';
  if (!CLIENT_RE.test(cid)) return null;
  return { id: cid, kind: shortText(kind, 24), name: shortText(name, 60) };
}

// -------------------------------------------------------- the state machine

function newRegistry() { return { shares: new Map(), quiet: new Map() }; }

function get(reg, id) { return typeof id === 'string' && ID_RE.test(id) ? reg.shares.get(id) || null : null; }

function isOpen(s) { return !!s && OPEN.includes(s.state); }

function openFor(reg, session) {
  for (const s of reg.shares.values()) if (s.session === session && isOpen(s)) return s;
  return null;
}

function finish(reg, s, state, by, now) {
  s.state = state;
  s.endedAt = now;
  s.endedBy = by;
  s.busy = false;
  if (state === 'declined' || state === 'expired') reg.quiet.set(s.session, now + QUIET_MS);
}

/**
 * A new share for [session]: offered (a card on every client), or, with
 * [client] (the person's own "Share screen"), accepted at once by that client.
 * `{share}` or `{status, error}`: 400 bad input, 409 an open share already,
 * 429 a card within QUIET_MS of the last Decline or expiry.
 */
function offer(reg, { session, kind, reason, now, client = null, target = null, id = crypto.randomUUID() } = {}) {
  if (typeof session !== 'string' || !SESSION_RE.test(session)) return bad(400, 'session is the name of a tmux session');
  if (!KINDS.includes(kind)) return bad(400, 'kind is "screenshot" or "watch"');
  const words = cleanReason(reason);
  if (!words) return bad(400, 'reason is required: in a sentence, why the session wants to see the screen');
  if ([...words].length > REASON_MAX) return bad(400, `reason is at most ${REASON_MAX} characters`);
  let who = null;
  if (client) {
    who = clientOf(client.id, client.name, client.kind);
    if (!who) return bad(400, 'a share started on a client needs that client\'s X-Huginn-Client id');
    if (!TARGETS.includes(target)) return bad(400, 'target is "screen" or "window"');
  }
  const open = openFor(reg, session);
  if (open) return { ...bad(409, `this session already has an open share (${open.id}, ${open.state})`), openId: open.id };
  const until = reg.quiet.get(session) || 0;
  if (!who && now < until) {
    return { ...bad(429, `the last request from this session was declined or expired less than ${QUIET_MS / 1000} s ago`), retryAfterMs: until - now };
  }
  const share = {
    id, session, requestedAt: now, kind, reason: words,
    state: who ? 'accepted' : 'offered', client: who, target: who ? target : null,
    lastFrame: null, endedAt: null, endedBy: null,
    acceptedAt: who ? now : null, frames: [], given: -1, lastRecvAt: 0, busy: false,
  };
  reg.shares.set(id, share);
  return { share };
}

/** The first Accept binds the share to its client; any later one is 409. */
function accept(reg, id, { clientId, target, name, kind, now } = {}) {
  const s = get(reg, id);
  if (!s) return bad(404, 'no such share');
  if (s.state !== 'offered') {
    return bad(409, isOpen(s) ? 'taken: another client accepted this share' : `this share has ${s.state === 'ended' ? 'ended' : `been ${s.state}`}`);
  }
  const who = clientOf(clientId, name, kind);
  if (!who) return bad(400, 'an Accept needs the client\'s X-Huginn-Client id');
  if (!TARGETS.includes(target)) return bad(400, 'target is "screen" or "window"');
  s.state = 'accepted';
  s.client = who;
  s.target = target;
  s.acceptedAt = now;
  return { share: s };
}

function decline(reg, id, { now } = {}) {
  const s = get(reg, id);
  if (!s) return bad(404, 'no such share');
  if (s.state === 'declined') return { share: s };
  if (s.state !== 'offered') return bad(409, isOpen(s) ? 'this share was accepted: stop it instead' : `this share has ${s.state === 'ended' ? 'ended' : `been ${s.state}`}`);
  finish(reg, s, 'declined', 'user', now);
  return { share: s };
}

/**
 * Ends an open share (`by`: user, session, client); an offer the person stops
 * is declined. Idempotent.
 *
 * ⚠ EVERY STOP WITHHOLDS. Whoever stops it, and whatever `by` says (the hub
 * records "client" only for the accepted client: its capture ended, Android's
 * own "Stop sharing" among the ways), the share is over, and no frame the
 * session was not handed yet is ever handed over (frameFor gives nothing of a
 * share that is not open): a screenshot share's one frame included.
 */
function stop(reg, id, { by = 'user', now } = {}) {
  const s = get(reg, id);
  if (!s) return bad(404, 'no such share');
  if (!isOpen(s)) return { share: s, already: true };
  if (s.state === 'offered' && by === 'user') finish(reg, s, 'declined', 'user', now);
  else finish(reg, s, 'ended', ENDED_BY.includes(by) ? by : 'user', now);
  return { share: s };
}

/**
 * The 60 s wait after a Decline or an expiry, rebuilt from [shares] (the store,
 * at boot): it survives a restart. From each one's endedAt, and never further
 * than QUIET_MS from [now] (an endedAt ahead of the clock is "just now").
 */
function restoreQuiet(reg, shares, now) {
  for (const s of shares) {
    if (!s || (s.state !== 'declined' && s.state !== 'expired') || !Number.isFinite(s.endedAt)) continue;
    const until = Math.min(s.endedAt, now) + QUIET_MS;
    if (until > now && until > (reg.quiet.get(s.session) || 0)) reg.quiet.set(s.session, until);
  }
}

/** The clock: offers past OFFER_MS expire, screenshot shares past SHOT_MS end. Returns what changed. */
function tick(reg, now, { offerMs = OFFER_MS, shotMs = SHOT_MS } = {}) {
  const changed = [];
  for (const s of reg.shares.values()) {
    if (s.state === 'offered' && now - s.requestedAt >= offerMs) {
      finish(reg, s, 'expired', 'expired', now);
      changed.push(s);
    } else if (s.kind === 'screenshot' && (s.state === 'accepted' || s.state === 'live')
      && now - (s.acceptedAt ?? s.requestedAt) >= shotMs) {
      finish(reg, s, 'ended', 'expired', now);
      changed.push(s);
    }
  }
  return changed;
}

/** Every open share ended `by` at [now] (a daemon restart). Returns them. */
function endOpen(reg, by, now) {
  const out = [];
  for (const s of reg.shares.values()) if (isOpen(s)) { finish(reg, s, 'ended', by, now); out.push(s); }
  return out;
}

/** The ids whose folder is due to go: ended at least [retainMs] ago. */
function retention(reg, now, retainMs = RETAIN_MS) {
  const out = [];
  for (const s of reg.shares.values()) if (s.endedAt != null && now - s.endedAt >= retainMs) out.push(s.id);
  return out;
}

// ------------------------------------------------------------- the frames

function mimeOf(v) {
  const m = typeof v === 'string' ? v.split(';')[0].trim().toLowerCase() : '';
  return Object.hasOwn(MIMES, m) ? m : null;
}

function intHeader(v, digits) {
  return typeof v === 'string' && new RegExp(`^[0-9]{1,${digits}}$`).test(v) ? Number(v) : null;
}

/**
 * Whether a frame may be taken, from its headers alone (before a byte of the
 * body is read): `{frame: {mime, seq, at, w, h}}` or `{status, error}`.
 * No header value reaches a path: the seq is a number the daemon writes back.
 */
function frameProblem(s, { clientId, mime, seq, at, size, now, gapMs = FRAME_GAP_MS } = {}) {
  if (!s) return bad(404, 'no such share');
  if (s.state !== 'accepted' && s.state !== 'live') return bad(409, `this share is ${s.state}: it takes no frames`);
  if (s.kind === 'screenshot' && s.lastFrame) return bad(409, 'a screenshot share takes one frame');
  if (!s.client || typeof clientId !== 'string' || clientId.trim() !== s.client.id) {
    return bad(403, 'frames come only from the client that accepted this share');
  }
  const m = mimeOf(mime);
  if (!m) return bad(415, 'a frame is image/jpeg or image/png');
  const n = intHeader(seq, 9);
  if (n === null) return bad(400, 'X-Huginn-Share-Seq is a whole number');
  if (s.lastFrame && n <= s.lastFrame.seq) return bad(400, `X-Huginn-Share-Seq must grow (the last was ${s.lastFrame.seq})`);
  const t = intHeader(at, 15);
  if (t === null || t < 1 || Math.abs(t - now) > AT_SKEW_MS) {
    return bad(400, 'X-Huginn-Share-At is the capture time in ms, within a day of this server\'s clock');
  }
  const z = /^([0-9]{1,5})x([0-9]{1,5})$/.exec(typeof size === 'string' ? size : '');
  const w = z ? Number(z[1]) : 0;
  const h = z ? Number(z[2]) : 0;
  if (!z || w < 1 || h < 1 || Math.max(w, h) > LONG_EDGE_MAX) {
    return bad(400, `X-Huginn-Share-Size is WxH, with a long edge of at most ${LONG_EDGE_MAX}`);
  }
  if (s.busy || (s.lastRecvAt && now - s.lastRecvAt < gapMs)) {
    return bad(429, `at most one frame every ${gapMs / 1000} s per share`);
  }
  return { frame: { mime: m, seq: n, at: t, w, h } };
}

/** The image's real type and size from its first bytes (PNG IHDR, JPEG SOFn), or null. */
function imageInfo(buf) {
  if (!Buffer.isBuffer(buf) || buf.length < 4) return null;
  if (buf.length >= 24 && buf.readUInt32BE(0) === 0x89504e47 && buf.readUInt32BE(4) === 0x0d0a1a0a
    && buf.toString('latin1', 12, 16) === 'IHDR') {
    const w = buf.readUInt32BE(16);
    const h = buf.readUInt32BE(20);
    return w > 0 && h > 0 ? { mime: 'image/png', w, h } : null;
  }
  if (buf[0] !== 0xff || buf[1] !== 0xd8) return null;
  let i = 2;
  while (i + 4 <= buf.length) {
    if (buf[i] !== 0xff) return null;
    const mk = buf[i + 1];
    if (mk === 0xff) { i += 1; continue; }
    if (mk === 0x01 || (mk >= 0xd0 && mk <= 0xd8)) { i += 2; continue; }
    if (mk === 0xd9 || mk === 0xda) return null;
    const len = buf.readUInt16BE(i + 2);
    if (len < 2) return null;
    if (mk >= 0xc0 && mk <= 0xcf && mk !== 0xc4 && mk !== 0xc8 && mk !== 0xcc) {
      if (i + 9 > buf.length) return null;
      const h = buf.readUInt16BE(i + 5);
      const w = buf.readUInt16BE(i + 7);
      return w > 0 && h > 0 ? { mime: 'image/jpeg', w, h } : null;
    }
    i += 2 + len;
  }
  return null;
}

/**
 * A request body, at most [cap] bytes. Past the cap it rejects AT ONCE
 * (`tooLarge`) and keeps nothing; what still arrives is dropped as it comes,
 * never gathered. A body cut off rejects with `aborted`. With [idleMs], a body
 * that sends no byte for that long rejects with `timedOut` and `idle`; with
 * [totalMs], one not whole that long after the read began rejects with
 * `timedOut` (the caller cuts it). A slow body that keeps coming meets only
 * [totalMs].
 */
function readCapped(stream, cap, { idleMs = 0, totalMs = 0 } = {}) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    let done = false;
    let quiet = null;
    let whole = null;
    const fail = (e) => {
      if (done) return;
      done = true;
      clearTimeout(quiet);
      clearTimeout(whole);
      chunks.length = 0;
      reject(e);
    };
    const late = (message, idle) => () => { const e = new Error(message); e.timedOut = true; e.idle = idle; fail(e); };
    const hush = () => {
      if (idleMs <= 0 || done) return;
      clearTimeout(quiet);
      quiet = setTimeout(late('no byte of the body came in time', true), idleMs);
    };
    if (totalMs > 0) whole = setTimeout(late('the body did not arrive in time', false), totalMs);
    hush();
    stream.on('data', (c) => {
      if (done) return;
      size += c.length;
      if (size > cap) {
        const e = new Error('too large');
        e.tooLarge = true;
        fail(e);
        return;
      }
      chunks.push(c);
      hush();
    });
    stream.on('end', () => {
      if (done) return;
      done = true;
      clearTimeout(quiet);
      clearTimeout(whole);
      resolve(Buffer.concat(chunks, size));
    });
    stream.on('error', fail);
    stream.on('close', () => { const e = new Error('the body was cut off'); e.aborted = true; fail(e); });
  });
}

/** Note a stored frame: newest, live, and the ring pruned. Returns the frames dropped from the ring. */
function noteFrame(s, f, { now, replayMs }) {
  s.frames.push({ seq: f.seq, at: f.at, w: f.w, h: f.h, mime: f.mime, bytes: f.bytes, recvAt: now, handed: false });
  s.lastFrame = { seq: f.seq, at: f.at, w: f.w, h: f.h, mime: f.mime, bytes: f.bytes };
  s.lastRecvAt = now;
  if (s.state === 'accepted') s.state = 'live';
  return pruneRing(s, { now, replayMs });
}

/** The ring: frames received in the last [replayMs], and always the newest. Returns what it dropped. */
function pruneRing(s, { now, replayMs }) {
  const from = now - replayMs;
  const last = s.frames[s.frames.length - 1];
  const drop = s.frames.filter((f) => f !== last && f.recvAt < from);
  if (drop.length) s.frames = s.frames.filter((f) => f === last || f.recvAt >= from);
  return drop;
}

/**
 * The newest frame with a seq above [after], while the share is accepted or
 * live; else null. Nothing of a share that is not open, to anyone: every stop
 * withholds what the session was not handed yet.
 */
function frameFor(s, { after = -1 } = {}) {
  if (!s || (s.state !== 'accepted' && s.state !== 'live')) return null;
  const f = s.frames[s.frames.length - 1];
  return f && f.seq > after ? f : null;
}

/** A share as the wire carries it (GET /v1/shares, the watch digest). */
function view(s) {
  return {
    id: s.id, session: s.session, requestedAt: s.requestedAt, kind: s.kind, reason: s.reason, state: s.state,
    client: s.client ? { id: s.client.id, kind: s.client.kind, name: s.client.name } : null,
    target: s.target, lastFrame: s.lastFrame ? { ...s.lastFrame } : null, endedAt: s.endedAt, endedBy: s.endedBy,
  };
}

// --------------------------------------------------------------- the store
//
// DATA/shares/<id>/ 0700: `<seq>.jpg|png` 0600 and `share.json` 0600. Every
// name is the daemon's own (an id it minted, a seq it parsed). Nothing here
// follows a link: a link in place of the root or of a share folder is refused
// or removed (the link itself), a frame or share.json is opened O_NOFOLLOW, and
// removing a folder unlinks what is in it without descending into anything.
// When a share ends, for any reason, every frame its session was not handed is
// deleted at once (withhold): only frames the session saw stay, to the 24 h end.

function plainDir(p) { try { return fs.lstatSync(p).isDirectory(); } catch { return false; } }

/** The share's folder, made 0700 under a root made 0700; throws when either is not a plain folder. */
function ensureDir(root, id) {
  if (!ID_RE.test(String(id))) throw new Error('not a share id');
  const parent = path.dirname(root);
  if (!fs.existsSync(parent)) fs.mkdirSync(parent, { recursive: true, mode: 0o700 });
  const dir = path.join(root, id);
  for (const d of [root, dir]) {
    try { fs.mkdirSync(d, { mode: 0o700 }); } catch (e) { if (e.code !== 'EEXIST') throw e; }
    if (!plainDir(d)) throw new Error(`${d === root ? 'the shares folder' : 'the share\'s folder'} is not a plain folder; huginn does not write through it`);
    fs.chmodSync(d, 0o700);
  }
  return dir;
}

function writeNew(dir, name, data) {
  const tmp = path.join(dir, `.${name}.${crypto.randomBytes(4).toString('hex')}.tmp`);
  try {
    fs.writeFileSync(tmp, data, { mode: 0o600, flag: 'wx' });
    fs.renameSync(tmp, path.join(dir, name));
  } catch (e) {
    try { fs.unlinkSync(tmp); } catch { /* never made */ }
    throw e;
  }
}

/** Store one frame as `<seq>.<ext>` (tmp + rename, 0600). Returns the name. */
function writeFrame(root, id, seq, mime, buf) {
  if (!Number.isSafeInteger(seq) || seq < 0 || !Object.hasOwn(MIMES, mime)) throw new Error('not a frame');
  const dir = ensureDir(root, id);
  const name = `${seq}.${MIMES[mime]}`;
  writeNew(dir, name, buf);
  return name;
}

/** Open a plain file without following a link and read at most [max] bytes of it, or null. */
function readPlain(file, max) {
  let fd;
  try { fd = fs.openSync(file, fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW | fs.constants.O_NONBLOCK); } catch { return null; }
  try {
    const st = fs.fstatSync(fd);
    if (!st.isFile() || st.size > max) return null;
    const buf = Buffer.alloc(st.size);
    const got = buf.length ? fs.readSync(fd, buf, 0, buf.length, 0) : 0;
    return got === buf.length ? buf : null;
  } catch { return null; } finally { try { fs.closeSync(fd); } catch { /* closed */ } }
}

/** A stored frame's bytes: the daemon's own file, the size it noted, the type it says; else null. */
function readFrame(root, id, f) {
  if (!ID_RE.test(String(id)) || !f || !Object.hasOwn(MIMES, f.mime) || !Number.isSafeInteger(f.seq)) return null;
  if (!plainDir(root) || !plainDir(path.join(root, id))) return null;
  const buf = readPlain(path.join(root, id, `${f.seq}.${MIMES[f.mime]}`), FRAME_MAX_BYTES);
  if (!buf || buf.length !== f.bytes) return null;
  const info = imageInfo(buf);
  return info && info.mime === f.mime ? buf : null;
}

/** Remove the files of frames the ring dropped; only under a plain root and a plain share folder. */
function dropFrames(root, id, frames) {
  if (!ID_RE.test(String(id)) || !plainDir(root) || !plainDir(path.join(root, id))) return;
  for (const f of frames || []) {
    if (!Object.hasOwn(MIMES, f.mime) || !Number.isSafeInteger(f.seq)) continue;
    try { fs.unlinkSync(path.join(root, id, `${f.seq}.${MIMES[f.mime]}`)); } catch { /* gone */ }
  }
}

/**
 * A share that is not open keeps only what its session was handed: the ring
 * drops every frame not handed, and every file in the share's folder but
 * share.json and the handed frames' files is deleted (a frame the ring held or
 * had dropped, one stored but never noted, a stray temp file). Only under a
 * plain root and a plain share folder; an entry is unlinked (a link is removed
 * itself, never followed); a folder in it is left alone. Returns the names deleted.
 */
function withhold(root, s) {
  if (!s || isOpen(s) || !ID_RE.test(String(s.id))) return [];
  s.frames = s.frames.filter((f) => f.handed === true);
  const keep = new Set(['share.json', ...s.frames.map((f) => `${f.seq}.${MIMES[f.mime]}`)]);
  const dir = path.join(root, s.id);
  if (!plainDir(root) || !plainDir(dir)) return [];
  let names = [];
  try { names = fs.readdirSync(dir); } catch { return []; }
  const gone = [];
  for (const n of names) {
    if (keep.has(n)) continue;
    const f = path.join(dir, n);
    try { if (!fs.lstatSync(f).isDirectory()) { fs.unlinkSync(f); gone.push(n); } } catch { /* gone */ }
  }
  return gone;
}

function saveShare(root, s) {
  const dir = ensureDir(root, s.id);
  writeNew(dir, 'share.json', JSON.stringify({ v: 1, ...view(s), acceptedAt: s.acceptedAt, given: s.given, frames: s.frames }));
}

function fromDisk(o, dirName) {
  if (!o || typeof o !== 'object' || o.id !== dirName || !ID_RE.test(String(o.id))) return null;
  if (typeof o.session !== 'string' || !SESSION_RE.test(o.session) || !KINDS.includes(o.kind) || !STATES.includes(o.state)) return null;
  const num = (v) => (Number.isSafeInteger(v) ? v : null);
  const frames = (Array.isArray(o.frames) ? o.frames : [])
    .filter((f) => f && Number.isSafeInteger(f.seq) && Object.hasOwn(MIMES, f.mime) && Number.isSafeInteger(f.bytes))
    .map((f) => ({
      seq: f.seq, at: num(f.at) ?? 0, w: num(f.w) ?? 0, h: num(f.h) ?? 0, mime: f.mime, bytes: f.bytes, recvAt: num(f.recvAt) ?? 0,
      handed: f.handed === true,
    }));
  const last = frames[frames.length - 1];
  return {
    id: o.id, session: o.session, requestedAt: num(o.requestedAt) ?? 0, kind: o.kind,
    reason: [...cleanReason(o.reason)].slice(0, REASON_MAX).join(''), state: o.state,
    client: o.client && typeof o.client === 'object' ? clientOf(o.client.id, o.client.name, o.client.kind) : null,
    target: TARGETS.includes(o.target) ? o.target : null,
    lastFrame: last ? { seq: last.seq, at: last.at, w: last.w, h: last.h, mime: last.mime, bytes: last.bytes } : null,
    endedAt: num(o.endedAt), endedBy: ENDED_BY.includes(o.endedBy) ? o.endedBy : null,
    acceptedAt: num(o.acceptedAt), frames, given: num(o.given) ?? -1, lastRecvAt: 0, busy: false,
  };
}

/**
 * Every share on disk, for a daemon starting up: an open one is ended
 * ("daemon", at [now]); one with no end time gets [now], so retention runs.
 * A link planted in place of a share folder is removed (the link, never what
 * it points at); a folder whose share.json is not a plain, readable file is
 * passed over (the storage cleanup's rule sees it by its age).
 */
function loadAll(root, { now, log = () => { } } = {}) {
  if (!plainDir(root)) return [];
  let names = [];
  try { names = fs.readdirSync(root); } catch { return []; }
  const out = [];
  for (const n of names) {
    if (!ID_RE.test(n)) continue;
    const dir = path.join(root, n);
    let st;
    try { st = fs.lstatSync(dir); } catch { continue; }
    if (st.isSymbolicLink()) {
      try { fs.unlinkSync(dir); } catch { /* gone */ }
      log(`shares: removed a link planted as ${n} in the shares folder`);
      continue;
    }
    if (!st.isDirectory()) continue;
    const raw = readPlain(path.join(dir, 'share.json'), SHARE_JSON_MAX);
    let o = null;
    try { o = raw ? JSON.parse(raw.toString('utf8')) : null; } catch { o = null; }
    const s = fromDisk(o, n);
    if (!s) continue;
    if (isOpen(s)) { s.state = 'ended'; s.endedAt = now; s.endedBy = 'daemon'; }
    if (s.endedAt == null) { s.endedAt = now; s.endedBy = s.endedBy || 'daemon'; }
    out.push(s);
  }
  return out;
}

/** Remove a share's folder: its entries unlinked (a link is removed, never followed), then the folder. */
function removeShare(root, id) {
  if (!ID_RE.test(String(id)) || !plainDir(root)) return false;
  const dir = path.join(root, id);
  let st;
  try { st = fs.lstatSync(dir); } catch { return true; }
  if (!st.isDirectory()) { try { fs.unlinkSync(dir); return true; } catch { return false; } }
  let names = [];
  try { names = fs.readdirSync(dir); } catch { return false; }
  for (const n of names) {
    const f = path.join(dir, n);
    try { if (!fs.lstatSync(f).isDirectory()) fs.unlinkSync(f); } catch { /* gone */ }
  }
  try { fs.rmdirSync(dir); return true; } catch (e) { return e.code === 'ENOENT'; }
}

module.exports = {
  KINDS, TARGETS, STATES, OPEN, ENDED_BY, OFFER_MS, QUIET_MS, SHOT_MS, FRAME_GAP_MS, FRAME_MAX_BYTES, FRAME_IDLE_MS, FRAME_TOTAL_MS, LONG_EDGE_MAX,
  REASON_MAX, RETAIN_MS, ASK_WAIT_MS, REPLAY_MIN, ID_RE, SESSION_RE, MIMES, SPOOL,
  cleanReason, clientOf, newRegistry, get, isOpen, openFor, offer, accept, decline, stop, restoreQuiet, tick, endOpen, retention,
  frameProblem, imageInfo, readCapped, noteFrame, pruneRing, frameFor, view,
  ensureDir, writeFrame, readFrame, dropFrames, withhold, saveShare, loadAll, removeShare,
};
