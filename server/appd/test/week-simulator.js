'use strict';
// A plan's week with a known truth, played against lib/weekshare the way the daemon
// feeds it: readings a few minutes apart, a pass of the ledger when a figure rose, a
// save every half hour, and starts that find what was saved last.

const W = require('../lib/weekshare');

const MIN = 60_000;
const HOUR = 60 * MIN;
const DAY = 24 * HOUR;

function dice(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const PLAIN = {
  days: 11, from: 8,          // how long it runs, and from which day on it is compared (each week was seen from its begin by then)
  accounts: 1, sessions: 8,   // sessions at once; they end and others begin
  perHour: 25, price: 45,     // dollars the sessions cost together in an hour, and what a percent costs
  lagMin: 5,                  // Claude says what it was so many minutes ago, at most
  gapsPerDay: 0, gapH: 3,     // times a day without a reading, and how long they are
  restartsPerDay: 0.3,        // half of them killed, some of those between the two saves
  other: 0, otherBurst: 0,    // another computer's work beside the sessions' (1: as much), always and in spells
  weightSd: 0,                // how far Claude's price of a session's tokens lies from the API's
};

/** Plays one server; [{said, truth}] for each conversation each hour, and how often the parts were more than the accounts. */
function play(options, seed) {
  const o = { ...PLAIN, ...options };
  const r = dice(seed);
  const bell = () => Math.sqrt(-2 * Math.log(1 - r())) * Math.cos(2 * Math.PI * r());
  const clock = Date.now;
  let now = clock() - 30 * DAY;
  const t0 = now;
  Date.now = () => now;                       // toJSON() asks it what is old
  try {
    const all = Array.from({ length: o.accounts }, (_, i) => ({ key: `a${i}`, ends: now + (0.1 + r()) * 7 * DAY, used: r() * 40, hist: [], parts: new Map(), spell: false, said: 0 }));
    let live = 0;
    let running = [];
    let born = 0;
    const known = new Set();
    const begin = () => { const s = { id: `s${born++}`, on: r() < 0.5, weight: Math.exp(bell() * o.weightSd), cost: Math.exp(bell() * 0.8), ends: now + Math.exp(bell() * 1.2) * 30 * HOUR }; known.add(s.id); return s; };
    const copy = (x) => JSON.parse(JSON.stringify(x));
    const notes = [];
    let read = 0;
    let s = W.create(null);
    s.signedIn('a0', now);
    s.meets(0);
    let seq = 0;
    let disk = { week: copy(s.toJSON()), read: 0, seq: 0 };
    let savedAt = now;
    let unsaved = false;
    let silentTo = 0;
    const seen = [];
    let over = 0;
    const pass = (save) => {
      const fresh = notes.slice(read);
      if (fresh.length) unsaved = true;
      read = notes.length;
      const from = s.from();
      const by = new Map();
      for (const m of fresh) if (m.ts >= from) by.set(m.sid, [...(by.get(m.sid) || []), m]);
      for (const [sid, list] of by) s.took(sid, list);
      if (save && unsaved) seq += 1;
      s.swept(now, { whole: true, ledger: save ? seq : null });
      if (!save) return;
      savedAt = now;
      unsaved = false;
      disk = { week: s.changed() ? copy(s.toJSON()) : disk.week, read, seq };
    };
    const tell = (a) => {
      const until = now - o.lagMin * MIN * (0.5 + 0.5 * Math.sin(now / (3 * HOUR)));
      let was = a.hist.length ? a.hist[0][1] : a.used;
      for (const [at, v] of a.hist) if (at <= until) was = v;
      a.said = Math.max(a.said, Math.floor(was));
      s.reading(a.key, { percent: a.said, resetsAt: new Date(a.ends).toISOString(), plan: 'max' }, now);
      if (s.owed()) pass(now - savedAt >= 30 * MIN);
    };
    for (let n = 1; now < t0 + o.days * DAY; n++) {
      now += 2 * MIN;
      for (const a of all) if (now >= a.ends) Object.assign(a, { used: 0, said: 0, parts: new Map(), hist: [[now, 0]], ends: a.ends + 7 * DAY });
      running = running.filter((x) => x.ends > now);
      while (running.length < o.sessions) running.push(begin());
      const a = all[live];
      for (const x of running) {
        if (r() < 0.05) x.on = !x.on;
        if (!x.on || a.used >= 100) continue;
        const usd = (o.perHour / 30 / (o.sessions * 0.69)) * x.cost * (0.3 + 1.4 * r());
        notes.push({ sid: x.id, ts: now - Math.floor(r() * 2 * MIN), usd, version: '2.1.400' });
        const p = (usd * x.weight) / o.price;
        a.used += p;
        a.parts.set(x.id, (a.parts.get(x.id) || 0) + p);
      }
      for (const b of all) {
        if (r() < 2 / 180) b.spell = !b.spell;
        b.used = Math.min(100, b.used + ((o.other + (b.spell ? o.otherBurst : 0)) * (o.perHour / 30 / o.price)) * (0.5 + r()));
        b.hist.push([now, b.used]);
        if (b.hist.length > 60) b.hist.shift();
      }
      if (a.used >= 95 && all.length > 1) {
        const next = all.reduce((best, b, i) => (b.used < all[best].used ? i : best), live);
        if (all[next].used < 95) live = next;
      }
      if (now > silentTo && r() < o.gapsPerDay / 720) silentTo = now + r() * 2 * o.gapH * HOUR;
      if (s.signedIn(all[live].key, now)) disk = { ...disk, week: { ...disk.week, ...copy(s.logins()) } };
      if (now > silentTo) {
        tell(all[live]);
        if (n % 30 === 0) all.forEach((b, i) => { if (i !== live && r() < 0.2) tell(b); });
      }
      if (r() < 1 / 120) pass(true);
      if (r() < o.restartsPerDay / 720) {
        if (r() < 0.5) disk = { ...disk, week: { ...disk.week, ...copy(s.logins()) } };
        else if (r() < 0.2) disk = { ...disk, seq: disk.seq + 1 };
        s = W.create(disk.week);
        s.meets(disk.seq);
        ({ seq, read } = disk);
        now += 2 * MIN;
        pass(true);
      }
      if (now < t0 + o.from * DAY || n % 30) continue;
      let sum = 0;
      for (const sid of known) {
        const truth = all.reduce((t, b) => t + (b.parts.get(sid) || 0), 0);
        const { percent } = s.of(sid, now);
        sum += percent || 0;
        if (percent !== null && (truth >= 0.01 || percent > 0)) seen.push({ said: percent, truth });
      }
      if (sum > all.reduce((t, b) => t + b.said, 0) + 1e-6) over += 1;
    }
    return { seen, over };
  } finally { Date.now = clock; }
}

const at = (list, share) => [...list].sort((a, b) => a - b)[Math.min(list.length - 1, Math.floor(share * list.length))];

/** [runs] of them: points it was off (half, 95 and 99 of 100, the worst), its lean, and how far parts of 5 and more were off, as a share of the truth. */
function errorOf(options, runs = 6) {
  const off = [];
  const big = [];
  let over = 0;
  for (let i = 0; i < runs; i++) {
    const x = play(options, 1000 + i);
    over += x.over;
    for (const { said, truth } of x.seen) { off.push(said - truth); if (truth >= 5) big.push((said - truth) / truth); }
  }
  const abs = off.map(Math.abs);
  return { n: off.length, p50: at(abs, 0.5), p95: at(abs, 0.95), p99: at(abs, 0.99), worst: at(abs, 1), lean: off.reduce((a, b) => a + b, 0) / off.length, big: { n: big.length, p5: at(big, 0.05), p50: at(big, 0.5), p95: at(big, 0.95) }, over };
}

module.exports = { play, errorOf, MIN, HOUR, DAY };
