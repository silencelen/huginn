'use strict';
// The hub in process, for its tests: its routes behind a plain HTTP server, a fake talker, a scratch data folder, and
// both of its clocks in hand.

const { after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const { createHub } = require('../../lib/buddy/hub');
const { freshState } = require('../../lib/buddy/state');
const WORLD = require('../../lib/buddy/world');
const DOINGS = require('../../lib/buddy/doings');

const T0 = Date.UTC(2026, 11, 22, 10, 0);
const USAGE = { inputTokens: 700, outputTokens: 20, thinkingTokens: 0 };
const MIN = 60_000;
const DAY = 24 * 60 * MIN;
/** The same hour the next day: an egg laid at T0 can hatch. */
const NEXT_DAY = T0 + 24 * 60 * MIN;
const SLOW_DISK_MS = 60_000;
/** So many tokens make a grown one of a hatchling. */
const GROWN = 500_000;

const dirs = [];
function scratch() { dirs.push(fs.mkdtempSync(path.join(os.tmpdir(), 'buddy-hub-'))); return dirs[dirs.length - 1]; }
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });
/** What is in a buddy's folder, and one of its files as it stands. */
const listing = (dataDir) => fs.readdirSync(path.join(dataDir, 'buddy')).sort();
const file = (dataDir, name) => path.join(dataDir, 'buddy', name);
/** A folder for a buddy that is the same one each time it hatches there, for what goes by its nature or by chance. */
function seeded(seed = '14'.repeat(32), now = T0) {
  const dir = scratch();
  fs.mkdirSync(path.join(dir, 'buddy'), { mode: 0o700 });
  fs.writeFileSync(file(dir, 'state.json'), JSON.stringify(freshState({ seed, now })), { mode: 0o600 });
  return dir;
}

function fakeTalker(replies = []) {
  const calls = [];
  let busy = false;
  return {
    calls,
    /** What it answers next; more can be added on the way. */
    next: replies,
    busy: () => busy,
    sweep: () => 0,
    stopped: false,
    stop() { this.stopped = true; },
    hold: null,
    async say(input) {
      if (this.stopped) return { ok: false, error: 'stopping' };
      calls.push(input);
      busy = true;
      try {
        if (this.hold) await this.hold;
        await new Promise((r) => setImmediate(r));
        // What it answers when it thinks again is what it does now, and it walks about then.
        const turn = input.task === 'again' && { turn: { does: 'walk', spot: null, house: null, says: `Line ${calls.length}.` } };
        const next = replies.shift() || { ok: true, ...(turn || { text: `Line ${calls.length}.` }), usage: USAGE };
        return { route: input.route, task: input.task, ...next, ...(turn && next.text && !next.turn && { turn: { ...turn.turn, says: next.text } }) };
      } finally { busy = false; }
    },
  };
}

const { deals } = DOINGS;
/** With [doings] it gets up to something by itself every now and then, as it does outside of a test; without, it does what the test is about. */
async function setup({ talker = fakeTalker(), dataDir = scratch(), start = T0, doings = false, ...more } = {}) {
  DOINGS.deals = doings ? deals : () => null;
  let clock = start;
  const looks = [];
  const logs = [];
  const hub = createHub({
    dataDir, talker, now: () => clock, log: (l) => logs.push(l), serverZone: 'UTC',
    // Longer than in the daemon: on a disk that stands still for a while it would leave out what these tests are about.
    saveWaitMs: SLOW_DISK_MS,
    listSessions: async () => { looks.push(clock); return []; },
    ...more,
  });
  hub.boot();
  const requests = [];
  const server = http.createServer((req, res) => {
    const p = new URL(req.url, 'http://x').pathname.replace(/\/+$/, '') || '/';
    requests.push(p);
    hub.route(req, res, p).catch((e) => { res.writeHead(500); res.end(String(e)); });
  });
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  const base = `http://127.0.0.1:${server.address().port}`;
  const call = async (method, p, body) => {
    const r = await fetch(base + p, { method, headers: { 'content-type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body) });
    return { status: r.status, body: await r.json() };
  };
  // As the daemon stops: saved first, so that the next one finds its files at rest, however slow the disk is.
  const close = async () => { await hub.flush(SLOW_DISK_MS); await new Promise((ok) => server.close(ok)); };
  /** One tick at [t], and whatever call it starts brought to its end. */
  const tickAt = async (t) => { clock = t; await hub.tick(); await hub.settle(); };
  const lines = () => hub.state().talk.lines.map((l) => l.why);
  return { hub, talker, call, close, base, dataDir, looks, logs, requests, tickAt, lines, at: (t) => { clock = t; }, now: () => clock };
}

/** The same with both of its clocks in hand: go() is time that passes, to() is that until some hour, set() is somebody setting the clock. [host] is how long the host has been up. */
async function timed({ host = 1_000_000, ...more } = {}) {
  let up = host;
  const w = await setup({ uptime: () => up, ...more });
  const poked = async () => {
    assert.strictEqual((await w.call('POST', '/v1/buddy/poke')).body.speaking, true);
    await w.hub.settle();
    return w.talker.calls.at(-1);
  };
  return Object.assign(w, {
    go: (minutes) => { up += minutes * MIN; w.at(w.now() + minutes * MIN); },
    to: (t) => { up += t - w.now(); w.at(t); },
    set: (minutes) => { w.at(w.now() + minutes * MIN); },
    look: (...rows) => w.hub.observeSessions(rows),
    tick: async () => { await w.hub.tick(); await w.hub.settle(); },
    /** What a call made now is told of the moment, word for word. */
    told: async () => { const { now, snapshot } = await poked(); return WORLD.nowLines(now, snapshot).join('\n'); },
    /** The numbers that are behind it: the snapshot of the feed. */
    knows: async () => (await poked()).snapshot,
  });
}
/** Waits until [there] says so, which is as soon as the disk has got that far. */
async function until(there) {
  const end = Date.now() + SLOW_DISK_MS;
  while (!there()) { assert.ok(Date.now() < end, `waited in vain: ${there}`); await new Promise((ok) => setTimeout(ok, 5)); }
}
const plan = (five, week, accountUuid = 'u1') => ({ limits: [{ kind: 'session', percent: five }, { kind: 'weekly_all', percent: week }], account: { accountUuid } });

module.exports = { T0, USAGE, MIN, DAY, NEXT_DAY, SLOW_DISK_MS, GROWN, scratch, seeded, listing, file, fakeTalker, setup, timed, until, plan };
