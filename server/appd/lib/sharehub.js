'use strict';
// Screen shares, the daemon's half: the routes under /v1/shares, the spool
// tick that answers huginn's MCP server, the push, and the store's clock. The
// rules are lib/shares.js; the wire is docs/reference/api.md "Screen shares".
//
// THE SPOOL is the reports' (lib/projectreports.js) with lib/shares.js SPOOL:
// `<stateDir>/.shares/<session>/<id>.req.json` -> `.ans`. Who asked is settled
// FIRST, by the daemon's own requester check (reportRequester: the pid holds
// the request open and runs inside a pane of the session its path names), and
// a session is only ever answered about ITS OWN share: another session's id is
// "no share of yours", with no frame and no word of what that share is.
//
// A request that waits (an ask until Accept or Decline, a frame not come yet)
// is HELD: kept here, answered when its condition is met, dropped when the MCP
// side withdraws it. A push failure is logged and never holds a share up.
//
// ⚠ A REQUEST IS ANSWERED ONCE. The tick lists the spool, then awaits each new
// request's requester check in turn; a route can answer a held request
// meanwhile. So right before take() the tick checks the request is still
// unanswered (rp.unanswered), and rp.answer never replaces an answer.
//
// ⚠ A RESTART. Every open share ends ("daemon"); an ask parked in the spool
// when this daemon started is answered {state: "ended", endedBy: "daemon"} and
// never offered again (it may have been offered by the daemon before); the 60 s
// wait after a Decline or an expiry is rebuilt from the stored shares.

const path = require('node:path');
const S = require('./shares');
const rp = require('./projectreports');

/** A screenshot of an accepted share waits this long for the client's first frame. */
const SHOT_HOLD_MS = 20_000;
const NEXT_MAX_S = 60;
const JSON_MAX = 16 * 1024;
/** Past the frame cap, at most this much more of a body is read and dropped before the connection is cut. */
const DRAIN_MAX = 8 * 1024 * 1024;
const RETAIN_EVERY_MS = 60_000;
const ALIVE_EVERY_MS = 10_000;
const BY_WORDS = { user: 'by the person', session: 'by the session', expired: 'it expired', client: 'by the client', daemon: 'by a daemon restart' };

function sendJson(res, code, obj, headers = {}) {
  const body = JSON.stringify(obj);
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Content-Length': Buffer.byteLength(body), ...headers });
  res.end(body);
}
const sendErr = (res, code, msg, headers) => sendJson(res, code, { error: msg }, headers);
const clientIdOf = (req) => String(req.headers['x-huginn-client'] || '').trim().slice(0, 64);

/**
 * @param o.dataDir        the daemon's data dir; shares live in `<dataDir>/shares`
 * @param o.stateDir       the daemon's state dir; the spool is `<stateDir>/.shares`
 * @param o.requester      async (req) => why it is not its session's, or null (the daemon's reportRequester)
 * @param o.sessionExists  async (name) => whether that tmux session is running
 * @param o.push           (alert) => Promise (the daemon's deliverPush); never awaited
 * @param o.frameIdleMs    a frame upload that sends no byte this long is cut, 408 (S.FRAME_IDLE_MS)
 * @param o.frameTotalMs   a frame upload not whole this long after its body began is cut, 408 (S.FRAME_TOTAL_MS)
 */
function createHub({
  dataDir, stateDir, log = () => { }, requester, sessionExists, push, now = Date.now,
  replayMs = S.REPLAY_MIN * 60_000, offerMs = S.OFFER_MS, frameGapMs = S.FRAME_GAP_MS,
  frameIdleMs = S.FRAME_IDLE_MS, frameTotalMs = S.FRAME_TOTAL_MS,
} = {}) {
  const root = path.join(dataDir, 'shares');
  const reg = S.newRegistry();
  const held = new Map();
  const taking = new Set();
  // `<session>/<id>` of every request in the spool when boot() ran: an ask among them is not offered.
  const parked = new Set();
  let busy = false;
  let lastRetain = 0;
  let lastAlive = 0;

  /**
   * Persist [s]. Every end of a share is saved here, whatever ended it, so a
   * share that is not open first loses every frame its session was not handed
   * (S.withhold: the files too, at once, not at the 24 h retention).
   */
  function save(s) {
    if (!S.isOpen(s)) {
      try {
        const gone = S.withhold(root, s);
        if (gone.length) log(`shares: ${s.id}: deleted ${gone.length} file(s) the session was not handed`);
      } catch (e) { log(`shares: ${s.id}: could not delete what the session was not handed (${e.code || e.message})`); }
    }
    try { S.saveShare(root, s); } catch (e) { log(`shares: ${s.id}: could not save it (${e.code || e.message})`); }
  }
  const reply = (r, ans) => rp.answer(stateDir, r.session, r.id, ans, { spool: S.SPOOL });

  function boot() {
    const t = now();
    for (const s of S.loadAll(root, { now: t, log })) {
      reg.shares.set(s.id, s);
      // Every share on disk is over now (loadAll): what its session was not handed
      // goes, for a restart's end and for an end the last run did not see through
      // (a frame stored just before a crash, a stray temp file) alike.
      const restart = s.endedBy === 'daemon' && s.endedAt === t;
      const listed = s.frames.length;
      const gone = S.withhold(root, s);
      if (gone.length) log(`shares: ${s.id}: deleted ${gone.length} file(s) the session was not handed`);
      if (restart || s.frames.length !== listed) save(s);
      if (restart) log(`shares: ${s.id} (${s.session}) ended by the restart`);
    }
    S.restoreQuiet(reg, reg.shares.values(), t);
    for (const r of rp.pendingRequests(stateDir, { spool: S.SPOOL, onBad: badEntry })) parked.add(`${r.session}/${r.id}`);
  }

  function badEntry(session, file, why) {
    log(`shares: refused ${session ? `${session}/` : ''}${file} in the spool (${why})`);
  }

  function announce(s) {
    if (s.state !== 'offered') return;
    const said = (e) => log(`shares: ${s.id}: the push failed (${e && e.message})`);
    try {
      Promise.resolve(push({
        kind: 'share_request',
        key: `share:${s.id}`,
        subject: s.session,
        title: s.kind === 'screenshot' ? `${s.session} asks for a screenshot` : `${s.session} asks to watch your screen`,
        // The session's words as a labelled line, never inside quote marks of
        // huginn's: nothing in them can close a frame. (They hold no quote mark
        // either, S.cleanReason: defence in depth.)
        text: `${s.session} asks to see your screen. Its reason: ${s.reason}`,
        payload: { shareId: s.id, session: s.session, kind: s.kind, reason: s.reason },
      })).catch(said);
    } catch (e) { said(e); }
  }

  /** The share [session] means: the one it names when it is that session's, else its open one. */
  function mine(session, shareId) {
    if (shareId !== undefined && shareId !== null && shareId !== '') {
      if (typeof shareId !== 'string' || !S.ID_RE.test(shareId)) return null;
      const s = reg.shares.get(shareId);
      return s && s.session === session ? s : null;
    }
    return S.openFor(reg, session);
  }

  function endedAnswer(s) {
    return {
      ok: false, ended: true, shareId: s.id, state: s.state, endedBy: s.endedBy,
      error: `the share has ${s.state === 'ended' ? 'ended' : `been ${s.state}`}${s.endedBy ? ` (${BY_WORDS[s.endedBy]})` : ''}; `
        + 'no frame of it is given out. Ask again with screen_share_request if you still need to see the screen.',
    };
  }

  /** Hand frame [f] of share [s] to its session: the stored bytes, base64. A screenshot share ends with it. */
  function give(s, f) {
    const buf = S.readFrame(root, s.id, f);
    if (!buf) return { ok: false, shareId: s.id, error: 'the newest frame could not be read back from the store' };
    s.given = Math.max(s.given, f.seq);
    f.handed = true;   // the ring's own record: it stays when the share ends (S.withhold)
    const ans = { ok: true, shareId: s.id, frame: { seq: f.seq, at: f.at, w: f.w, h: f.h, mime: f.mime }, data: buf.toString('base64') };
    if (s.kind === 'screenshot') {
      S.stop(reg, s.id, { by: 'session', now: now() });
      ans.ended = true;
    }
    save(s);
    return ans;
  }

  /** Answer every held request whose moment has come. */
  function settle() {
    const t = now();
    for (const [key, h] of [...held]) {
      const s = reg.shares.get(h.shareId);
      let ans = null;
      if (h.kind === 'ask') {
        if (!s) ans = { state: null, shareId: h.shareId, error: 'the share is gone' };
        else if (s.state !== 'offered') ans = { state: s.state, shareId: s.id };
      } else if (!s || !S.isOpen(s)) {
        // Every stop withholds: nothing of a share that is not open is handed over.
        ans = s ? endedAnswer(s) : { ok: false, error: 'the share is gone' };
      } else {
        const f = S.frameFor(s, { after: h.kind === 'next' ? s.given : -1 });
        if (f) ans = give(s, f);
        else if (t >= h.until) {
          ans = h.kind === 'next' ? { ok: false, timeout: true, shareId: s.id, waitedSec: h.sec }
            : { ok: false, shareId: s.id, error: 'no frame has come from the client yet; try again in a few seconds' };
        }
      }
      if (ans) { held.delete(key); reply(h.req, ans); }
    }
  }

  async function take(r, key) {
    const why = await requester(r);
    if (why) {
      log(`shares: refused a request under ${r.session}: ${why}`);
      return reply(r, r.kind === 'ask' ? { state: null, shareId: null, error: why } : { ok: false, error: why });
    }
    const a = r.args || {};
    const t = now();
    if (r.kind === 'ask' && parked.has(key)) {
      // Parked when this daemon started: the one before may have offered it
      // (a card, a push). Never offered again; the session may ask anew.
      let was = null;
      for (const s of reg.shares.values()) {
        if (s.session === r.session && s.endedBy === 'daemon' && s.requestedAt >= r.ts && (!was || s.requestedAt > was.requestedAt)) was = s;
      }
      log(`shares: an ask of ${r.session} from before the restart is answered: ended`);
      return reply(r, { state: 'ended', endedBy: 'daemon', shareId: was ? was.id : null });
    }
    if (r.kind === 'ask') {
      const o = S.offer(reg, { session: r.session, kind: a.kind, reason: a.reason, now: t });
      if (!o.share) return reply(r, { state: null, shareId: o.openId || null, error: o.error, status: o.status });
      save(o.share);
      log(`shares: ${r.session} asks for a ${o.share.kind} share (${o.share.id})`);
      announce(o.share);
      held.set(key, { req: r, kind: 'ask', shareId: o.share.id });
      return undefined;
    }
    const s = mine(r.session, a.shareId);
    if (!s) {
      return reply(r, {
        ok: false,
        error: a.shareId ? `no share ${String(a.shareId).slice(0, 40)} belongs to this session`
          : 'this session has no open screen share: call screen_share_request (or watch_start) first',
      });
    }
    if (r.kind === 'stop') {
      S.stop(reg, s.id, { by: 'session', now: t });
      save(s);
      settle();
      return reply(r, { ok: true, shareId: s.id, state: s.state, endedBy: s.endedBy });
    }
    if (!S.isOpen(s)) return reply(r, endedAnswer(s));
    if (s.state === 'offered') return reply(r, { ok: false, shareId: s.id, error: 'the person has not accepted this share yet' });
    if (r.kind === 'shot') held.set(key, { req: r, kind: 'shot', shareId: s.id, until: t + SHOT_HOLD_MS });
    else {
      const sec = Math.min(NEXT_MAX_S, Math.max(1, Math.floor(Number(a.timeoutSec) || 30)));
      held.set(key, { req: r, kind: 'next', shareId: s.id, until: t + sec * 1000, sec });
    }
    settle();
    return undefined;
  }

  function retain(t) {
    for (const id of S.retention(reg, t)) {
      if (!S.removeShare(root, id)) log(`shares: ${id}: its folder could not be removed whole`);
      reg.shares.delete(id);
    }
    for (const s of reg.shares.values()) if (S.isOpen(s)) S.dropFrames(root, s.id, S.pruneRing(s, { now: t, replayMs }));
  }

  async function sessionsAlive(t) {
    for (const s of [...reg.shares.values()]) {
      if (!S.isOpen(s)) continue;
      let alive = true;
      try { alive = await sessionExists(s.session); } catch { alive = true; }
      if (alive || !S.isOpen(s)) continue;
      S.stop(reg, s.id, { by: 'session', now: t });
      save(s);
      log(`shares: ${s.id} ended: its session ${s.session} is gone`);
    }
  }

  /** The spool, the clock and the store; one at a time. */
  async function tick() {
    if (busy) return;
    busy = true;
    try {
      const t = now();
      for (const s of S.tick(reg, t, { offerMs })) { save(s); log(`shares: ${s.id} (${s.session}) ${s.state}`); }
      const reqs = rp.pendingRequests(stateDir, { spool: S.SPOOL, onBad: badEntry });
      const live = new Set();
      for (const r of reqs) {
        const key = `${r.session}/${r.id}`;
        live.add(key);
        const h = held.get(key);
        if ((h && h.req.dev === r.dev && h.req.ino === r.ino) || taking.has(key)) continue;
        // The list is from before the awaits above: a route may have answered this
        // request since (it was held). Taken again, it would be answered twice.
        if (!rp.unanswered(stateDir, r, { spool: S.SPOOL })) continue;
        taking.add(key);
        try { await take(r, key); } catch (e) { log(`shares: ${r.session}: ${e.message}`); } finally { taking.delete(key); }
      }
      for (const key of parked) if (!live.has(key)) parked.delete(key);
      // Withdrawn by the MCP side (it gave up, or Claude cancelled the call). An
      // offer nobody is waiting on any more is withdrawn too: its card closes.
      for (const [key, h] of [...held]) {
        if (live.has(key)) continue;
        held.delete(key);
        const s = h.kind === 'ask' ? reg.shares.get(h.shareId) : null;
        if (s && s.state === 'offered') {
          S.stop(reg, s.id, { by: 'session', now: t });
          save(s);
          log(`shares: ${s.id} withdrawn: ${s.session} stopped waiting for an answer`);
        }
      }
      settle();
      if (t - lastRetain >= RETAIN_EVERY_MS) { lastRetain = t; retain(t); }
      if (sessionExists && t - lastAlive >= ALIVE_EVERY_MS) { lastAlive = t; await sessionsAlive(t); settle(); }
    } finally { busy = false; }
  }

  // ------------------------------------------------------------- the routes

  async function readJson(req, res) {
    let raw;
    try { raw = await S.readCapped(req, JSON_MAX); } catch (e) {
      if (e.tooLarge) { req.resume(); sendErr(res, 413, 'body too large'); }
      return undefined;
    }
    if (!raw.length) return {};
    let body;
    try { body = JSON.parse(raw.toString('utf8')); } catch { sendErr(res, 400, 'body must be JSON'); return undefined; }
    if (!body || typeof body !== 'object' || Array.isArray(body)) { sendErr(res, 400, 'body must be a JSON object'); return undefined; }
    return body;
  }

  /** Answer [code] and close the connection: the rest of the body is not waited for. */
  function cut(req, res, code, msg) {
    const body = JSON.stringify({ error: msg });
    res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Content-Length': Buffer.byteLength(body), Connection: 'close' });
    res.end(body, () => req.destroy());
    setTimeout(() => req.destroy(), 1_000).unref();
    return undefined;
  }

  /** 413 at once; what still comes is dropped as it arrives, and past DRAIN_MAX the connection is cut. */
  function refuseBig(req, res) {
    let drained = 0;
    req.on('data', (c) => { drained += c.length; if (drained > DRAIN_MAX) req.destroy(); });
    req.resume();
    sendErr(res, 413, `a frame is at most ${S.FRAME_MAX_BYTES} bytes`);
  }

  async function create(req, res) {
    const body = await readJson(req, res);
    if (body === undefined) return undefined;
    if (typeof body.session !== 'string' || !S.SESSION_RE.test(body.session)) return sendErr(res, 400, 'session is the name of a tmux session');
    if (!(await sessionExists(body.session))) return sendErr(res, 404, `no session ${body.session} is running`);
    const started = body.client !== undefined && body.client !== null && body.client !== false;
    const c = body.client && typeof body.client === 'object' ? body.client : {};
    const o = S.offer(reg, {
      session: body.session, kind: body.kind, reason: body.reason, now: now(),
      client: started ? { id: clientIdOf(req), name: c.name, kind: c.kind } : null, target: body.target,
    });
    if (!o.share) {
      return sendErr(res, o.status, o.error, o.retryAfterMs ? { 'Retry-After': String(Math.ceil(o.retryAfterMs / 1000)) } : {});
    }
    save(o.share);
    log(`shares: ${o.share.id} for ${o.share.session} (${o.share.kind}, ${started ? 'started on a client' : 'offered'})`);
    announce(o.share);
    return sendJson(res, 201, { share: S.view(o.share) });
  }

  async function frames(req, res, s) {
    const hdr = () => ({
      clientId: clientIdOf(req), mime: req.headers['content-type'], seq: req.headers['x-huginn-share-seq'],
      at: req.headers['x-huginn-share-at'], size: req.headers['x-huginn-share-size'], now: now(), gapMs: frameGapMs,
    });
    const ok = S.frameProblem(s, hdr());
    if (!ok.frame) return sendErr(res, ok.status, ok.error);
    const declared = Number(req.headers['content-length']);
    if (Number.isFinite(declared) && declared > S.FRAME_MAX_BYTES) return refuseBig(req, res);
    // One frame at a time per share. The daemon has no request timeout, so a
    // stalled upload (a phone whose network went away) would keep the share
    // busy for good: an upload silent for frameIdleMs, or not whole after
    // frameTotalMs, is cut. A slow one that keeps sending is not cut early.
    s.busy = true;
    let buf;
    try { buf = await S.readCapped(req, S.FRAME_MAX_BYTES, { idleMs: frameIdleMs, totalMs: frameTotalMs }); } catch (e) {
      if (e.tooLarge) return refuseBig(req, res);
      if (e.timedOut) {
        const why = e.idle ? `sent nothing for ${frameIdleMs / 1000} s` : `was not whole after ${frameTotalMs / 1000} s`;
        log(`shares: ${s.id}: frame ${ok.frame.seq} ${why}; the upload is cut`);
        return cut(req, res, 408, `this frame ${why} and was dropped; send it again (smaller, if the link is slow)`);
      }
      return undefined;   // cut off: nobody is listening for an answer
    } finally { s.busy = false; }
    if (!buf.length) return sendErr(res, 400, 'empty body');
    const info = S.imageInfo(buf);
    if (!info || info.mime !== ok.frame.mime) {
      return sendErr(res, 400, `the body is not a ${ok.frame.mime === 'image/png' ? 'PNG' : 'JPEG'}: its first bytes say otherwise`);
    }
    if (info.w !== ok.frame.w || info.h !== ok.frame.h) {
      return sendErr(res, 400, `X-Huginn-Share-Size says ${ok.frame.w}x${ok.frame.h}; the image is ${info.w}x${info.h}`);
    }
    // The share may have ended, or another frame landed, while this body came.
    const again = S.frameProblem(s, { ...hdr(), gapMs: 0 });
    if (!again.frame) return sendErr(res, again.status, again.error);
    try { S.writeFrame(root, s.id, ok.frame.seq, ok.frame.mime, buf); } catch (e) {
      log(`shares: ${s.id}: could not store frame ${ok.frame.seq} (${e.code || e.message})`);
      return sendErr(res, e.code === 'ENOSPC' || e.code === 'EDQUOT' ? 507 : 500, `huginn could not store the frame${e.code ? ` (${e.code})` : ''}`);
    }
    S.dropFrames(root, s.id, S.noteFrame(s, { ...ok.frame, bytes: buf.length }, { now: now(), replayMs }));
    save(s);
    settle();
    return sendJson(res, 201, { seq: ok.frame.seq });
  }

  function latest(res, s) {
    const f = S.frameFor(s);
    const buf = f && S.readFrame(root, s.id, f);
    if (!buf) return sendErr(res, 404, 'no frame to show');
    res.writeHead(200, { 'Content-Type': f.mime, 'Content-Length': buf.length, 'Cache-Control': 'no-store', 'X-Huginn-Share-Seq': String(f.seq) });
    return res.end(buf);
  }

  /** Every route under /v1/shares (auth is the router's, as for every route). */
  async function route(req, res, p) {
    const m = /^\/v1\/shares(?:\/([^/]+)\/(accept|decline|stop|frames|frames\/latest))?$/.exec(p);
    if (!m) return sendErr(res, 404, 'not found');
    const [, id, verb] = m;
    if (!id) {
      if (req.method === 'GET') return sendJson(res, 200, { shares: listViews() });
      if (req.method === 'POST') return create(req, res);
      return sendErr(res, 405, 'method not allowed');
    }
    const s = S.get(reg, id);
    if (!s) return sendErr(res, 404, 'no such share');
    if (verb === 'frames/latest') return req.method === 'GET' ? latest(res, s) : sendErr(res, 405, 'method not allowed');
    if (req.method !== 'POST') return sendErr(res, 405, 'method not allowed');
    if (verb === 'frames') return frames(req, res, s);
    const body = await readJson(req, res);
    if (body === undefined) return undefined;
    const t = now();
    let r;
    if (verb === 'accept') {
      r = S.accept(reg, id, { clientId: clientIdOf(req), target: body.target, name: body.name, kind: body.kind, now: t });
    } else if (verb === 'decline') {
      r = S.decline(reg, id, { now: t });
    } else {
      // Every stop is the person's Stop and withholds alike (S.stop); `by: "client"`
      // from the accepted client only labels it (endedBy "client": its capture ended).
      const own = s.client && clientIdOf(req) === s.client.id;
      r = S.stop(reg, id, { by: body.by === 'client' && own ? 'client' : 'user', now: t });
    }
    if (!r.share) return sendErr(res, r.status, r.error);
    if (!r.already) {
      save(r.share);
      log(`shares: ${id} ${verb === 'accept' ? `accepted by ${r.share.client.id}` : r.share.state}`);
    }
    settle();
    return sendJson(res, 200, { share: S.view(r.share) });
  }

  function openViews() {
    return [...reg.shares.values()].filter(S.isOpen).sort((a, b) => a.requestedAt - b.requestedAt).map(S.view);
  }
  function listViews() {
    const t = now();
    return [...reg.shares.values()]
      .filter((s) => S.isOpen(s) || (s.endedAt != null && t - s.endedAt < S.RETAIN_MS))
      .sort((a, b) => b.requestedAt - a.requestedAt).map(S.view);
  }

  return { boot, tick, route, openViews, listViews, root, reg, held, frameIdleMs, frameTotalMs };
}

module.exports = { createHub, SHOT_HOLD_MS, NEXT_MAX_S };
