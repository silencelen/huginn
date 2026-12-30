'use strict';
// How much of a plan's weekly limit each conversation of this server used.
//
// Claude says one figure per account: so many percent of the week are used. It says
// it in whole numbers, when it is asked, and it does not say by whom. This module
// shares it out:
//
//   • Between two rises of an account's figure (from 14 to 15) lies a STRETCH. What
//     the figure rose by is shared among the conversations that worked on that
//     account in the stretch, by what their tokens cost at API prices. The tokens
//     come from the usage ledger, which reads every transcript once, and each
//     message is laid into the stretch its own timestamp falls in.
//   • No more is laid on them than their tokens explain. What a percent costs on this
//     account is learned from its latest stretches (RATE_AT of them); a stretch that
//     cost less than its rise (another computer, claude.ai) is laid on them only
//     up to SPARE times what those tokens usually buy. The rest is nobody's; when it is
//     more than a little, the answer says that others work on the account too.
//   • So the parts of all conversations are never more than the account's own figure:
//     each rise is laid out at most once, and when the figure falls the parts fall
//     with it.
//
// THE WEEK is the account's own week, as Claude counts it: it ends at the moment the
// reading names, and begins seven days before. When it is over its parts are gone.
//
// WHAT IT IS NOT. It is an estimate. Claude does not say how it weighs a token, and
// API prices are the nearest public measure. Another computer that works on the same
// account at the same time, and always has, cannot be told from here. What a
// conversation did since the last rise is not in it yet: less than one percent of the
// account's week. Null is "not known", and is preferred to a guess:
//   • until three stretches of an account were seen, so that a percent has a price;
//   • for a conversation that used a Claude model this server has no price for;
//   • for one whose account is not known for sure (an old Claude Code keeps the login
//     it was started with; the login changed while the server was down);
//   • while the figure of an account it worked on is not of now: it has worked since the
//     last reading, and Claude could not be asked for UNREAD_MS while the server was signed
//     in with it; or its week is over, and nobody has read of the next one, in which the
//     conversation has worked already.
//
// It keeps no word of a conversation and no name of an account but the id its login
// is saved under. Pure: the daemon brings the readings, the messages and the file.

const WEEK_MS = 7 * 86_400_000;
/** Two ends of a week nearer to each other than this are the same end. */
const SAME_END_MS = 3_600_000;
/** An end that lies this much further on is the next week's, whatever the clock here says. */
const NEXT_WEEK_MS = 6 * 86_400_000;
/** A figure that falls under this share of what it was begins from nothing; above it, it was put right. */
const BEGAN_ANEW = 1 / 3;
/** Stretches an account needs before a percent of it has a price, and how many of the latest are kept. */
const RATES_MIN = 3;
const RATES_KEEP = 20;
/** The price of a percent: three of four stretches cost no more. Work that nobody here did only makes a stretch cheaper. */
const RATE_AT = 0.75;
/**
 * How far a stretch may stay under that price and still be laid out whole. By how many
 * percent of the week the parts were off, on the average (test/week-simulator.js, 29 Dec
 * 2026, four runs each; "alone": only this server works on the account; "beside": as much
 * is done elsewhere all the time; "at times": the same, half of the time):
 *
 *   SPARE   alone  3 sessions  40 on 6 accounts  beside  at times   all
 *   1       0.14   0.19        0.17              1.08    0.50       0.42
 *   1.05    0.07   0.13        0.10              1.14    0.57       0.40
 *   1.1     0.06   0.13        0.06              1.20    0.63       0.41
 *   1.25    0.05   0.12        0.03              1.29    0.76       0.45
 *   1.5     0.05   0.12        0.02              1.32    0.91       0.48
 *
 * Beside, it stays about twice the truth, whatever stands here: that nobody can see.
 */
const SPARE = 1.05;
/** Under this share of what an account rose by, once it is ELSEWHERE_FROM percent, the tokens seen here do not explain it: others work on it too. Alone it was 0.94 and more. */
const EXPLAINED = 0.9;
const ELSEWHERE_FROM = 5;
/** A stretch waits this long for a pass that read every transcript; then what is known of it has to do. */
const LATE_MS = 3_600_000;
/** An account that was signed in with for longer than this since its last reading may stand anywhere by now. */
const UNREAD_MS = 30 * 60_000;
/** Conversations kept per account; the smallest parts go first. */
const PARTS_KEEP = 600;
const LIVE_KEEP = 200;

const num = (v) => typeof v === 'number' && Number.isFinite(v);
const sum = (map) => { let n = 0; for (const v of map.values()) n += v; return n; };
const add = (map, key, n) => { map.set(key, (map.get(key) || 0) + n); };

/** What was kept as [[key, number], …], as a Map; whatever is no such pair is left out. */
function pairs(list) {
  return new Map((Array.isArray(list) ? list : []).filter((x) => Array.isArray(x) && typeof x[0] === 'string' && num(x[1]) && x[1] >= 0));
}
/** [map] as pairs with four decimals, rounded down: a sum of them is never more than it was. */
const packed = (map) => [...map].map(([k, v]) => [k, Math.floor(v * 1e4) / 1e4]).filter(([, v]) => v > 0);

function stretchOf(x) {
  if (!x || !num(x.from) || !num(x.to) || !num(x.rise) || x.rise < 0) return null;
  return { from: x.from, to: x.to, rise: x.rise, by: pairs(x.by), dim: x.dim === true, swept: x.swept === true };
}

/** One account's week, new or as it was kept; null when what was kept is none. */
function accountOf(a) {
  if (!a || typeof a !== 'object' || !num(a.p) || !num(a.from) || !(a.ends === null || num(a.ends))) return null;
  return {
    ends: a.ends,                                  // when this week ends; null: none runs
    p: a.p,                                        // the account's figure, as far as it is shared out
    at: num(a.at) ? a.at : a.from,                 // its last reading
    from: a.from,                                  // where the open stretch began
    unseen: a.unseen === true,                     // signed in with, and never read: nothing of it is known
    begun: a.begun && num(a.begun.p) && num(a.begun.at) && (a.begun.ends === null || num(a.begun.ends)) ? { p: a.begun.p, at: a.begun.at, ends: a.begun.ends } : null,   // its first reading
    first: a.first === true,                       // no rise was seen yet: how much of the next one lies before is not known
    cut: a.cut === true,                           // the open stretch is not whole: its rise is nobody's
    since: num(a.since) ? a.since : null,          // counted from here on; null: the whole week
    // A fall, heard once: to what, since when, and what was done since.
    low: a.low && num(a.low.p) && num(a.low.from) ? { p: a.low.p, from: a.low.from, by: pairs(a.low.by) } : null,
    plan: typeof a.plan === 'string' ? a.plan : null,
    open: pairs(a.open), dim: a.dim === true,      // the open stretch: conversation -> dollars; dim: some of it has no price
    fresh: pairs(a.fresh),                         // who worked since the last reading: conversation -> when, last
    next: pairs(a.next),                           // the same from this week's end on, until a reading names the next week
    steps: (Array.isArray(a.steps) ? a.steps : []).map(stretchOf).filter(Boolean),   // over, not laid out yet
    parts: pairs(a.parts),                         // conversation -> percent of this week
    risen: num(a.risen) && a.risen > 0 ? a.risen : 0,   // what the figure rose by in all that was laid out, and how much of it was laid on somebody
    laid: num(a.laid) && a.laid > 0 ? a.laid : 0,
    rates: (Array.isArray(a.rates) ? a.rates : []).filter((r) => num(r) && r > 0).slice(-RATES_KEEP),   // dollars a percent
  };
}

/**
 * @param kept what toJSON() gave, or anything: what is no such thing begins anew
 * @param keepsLogin (version) => boolean: a Claude Code of this version stays with the login it was started with
 */
function create(kept, { keepsLogin = () => false } = {}) {
  const k = kept && kept.v === 1 ? kept : {};
  const accounts = new Map();
  for (const e of Array.isArray(k.accounts) ? k.accounts : []) {
    const it = Array.isArray(e) && typeof e[0] === 'string' ? accountOf(e[1]) : null;
    if (it) accounts.set(e[0], it);
  }
  /** Which login the server was signed in with from when on: [ms, key], key null when that is not known. */
  let live = (Array.isArray(k.live) ? k.live : []).filter((e) => Array.isArray(e) && num(e[0]) && (e[1] === null || typeof e[1] === 'string'));
  /** Conversations of which some work cannot be told: when that was, last. */
  const dark = pairs(k.dark);
  let seq = num(k.seq) ? k.seq : null;      // the ledger this belongs to
  const keptAt = num(k.at) ? k.at : 0;
  let resumed = live.length > 0;            // read from the disk, and nobody has said yet who is signed in
  let sweptAt = 0;
  let dirty = false;

  /** The login of a moment: undefined before anything was known, null when it is not known. */
  function liveAt(ts) {
    for (let i = live.length - 1; i >= 0; i--) if (live[i][0] <= ts) return live[i][1];
    return undefined;
  }

  /** The server is signed in as [key] at [at]. True when that is news. */
  function signedIn(key, at) {
    if (!key || !num(at)) return false;
    const back = resumed;
    resumed = false;
    while (live.length && live[live.length - 1][0] > at) live.pop();        // the clock was set back
    const last = live[live.length - 1];
    if (last && last[1] === key) return false;
    // It changed while this was not running, and nobody knows when.
    if (back && last && last[1] !== null && keptAt < at) live.push([Math.max(keptAt, last[0]), null]);
    live.push([at, key]);
    if (!accounts.has(key)) accounts.set(key, accountOf({ ends: null, p: 0, from: at, unseen: true, first: true, cut: true }));
    // The one before the week is needed: it says who was signed in when the week began.
    while (live.length > 1 && (live[1][0] < at - WEEK_MS - 86_400_000 || live.length > LIVE_KEEP)) live.shift();
    dirty = true;
    return true;
  }

  /** For how long [a] was signed in with, as [key], since its last reading. */
  function unread(key, a, now) {
    let ms = 0;
    for (let i = live.length - 1, end = now; i >= 0 && end > a.at; end = live[i][0], i--) {
      if (live[i][1] === key) ms += Math.max(0, end - Math.max(a.at, live[i][0]));
    }
    return ms;
  }

  /** At [now] the figure of [a] may leave out most of what conversation [sid] did there. */
  function behind(key, a, sid, now) {
    if (a.ends !== null && a.ends <= now && a.next.has(sid)) return true;
    return unread(key, a, now) > UNREAD_MS && (a.fresh.has(sid) || sweptAt <= a.at + UNREAD_MS);
  }

  /** What of toJSON() says who was signed in when: it holds beside any ledger, and is worth a save of its own. */
  const logins = () => ({ v: 1, at: Date.now(), live: [...live] });

  /** A week, or a count, that begins at [from] with nothing: [percent] of it are used by [at]. */
  function begin(a, ends, percent, from, at, by) {
    Object.assign(a, { ends, p: percent, first: false, cut: false, since: null, low: null, dim: false, steps: [], from, open: by, risen: 0, laid: 0 });
    a.parts.clear();
    a.next = new Map();
    if (percent > 0) {
      a.steps.push({ from, to: at, rise: percent, by, dim: false, swept: false });
      a.open = new Map();
      a.from = at;
    }
    dirty = true;
  }

  /** The figure fell and Claude goes on from there: every part falls in the same measure. */
  function shrink(a, percent) {
    const f = percent / a.p;
    for (const [sid, v] of a.parts) a.parts.set(sid, v * f);
    for (const st of a.steps) st.rise *= f;
    a.p = percent;
    dirty = true;
  }

  /** A fall that was none, or none to nothing: what was done since belongs to the open stretch. */
  function goOn(a) {
    if (!a.low) return;
    for (const [sid, v] of a.low.by) add(a.open, sid, v);
    a.low = null;
    dirty = true;
  }

  /** The figure rose: the open stretch is over. */
  function rose(a, percent, at) {
    if (a.cut) {
      if (a.first) a.since = at;
      a.first = false;
      a.cut = false;
    } else a.steps.push({ from: a.from, to: at, rise: percent - a.p, by: a.open, dim: a.dim, swept: false });
    Object.assign(a, { open: new Map(), dim: false, p: percent, from: at });
    dirty = true;
  }

  /**
   * What Claude said at [at] of the account saved as [key]: `percent` of the week that
   * ends at `resetsAt`. [plan] is the kind of plan: another one has another size.
   */
  function reading(key, { percent: said, resetsAt = null, plan = null }, at) {
    if (!key || !num(said) || said < 0 || !num(at)) return;
    const percent = Math.floor(said);
    const ends = resetsAt == null ? null : Date.parse(resetsAt);
    if (Number.isNaN(ends) || (ends === null && percent > 0)) return;       // a figure of no week
    const a = accounts.get(key);
    if (!a || a.unseen) {
      const seen = percent > 0;
      accounts.set(key, accountOf({ ends, p: percent, at, from: at, begun: { p: percent, at, ends }, first: seen, cut: seen, plan }));
      dirty = true;
      return;
    }
    const before = a.at;
    a.at = at;
    for (const [sid, ts] of a.fresh) if (ts <= at) a.fresh.delete(sid);
    if (at < sweptAt) sweptAt = 0;                                          // the clock was set back
    if (at < a.from) a.from = at;
    if (plan && a.plan && plan !== a.plan) { a.rates = []; dirty = true; }
    a.plan = plan || a.plan;
    if (a.ends === null) a.ends = ends;                                     // its first use begins a week
    else if (ends === null ? at >= a.ends : (at >= a.ends && Math.abs(ends - a.ends) >= SAME_END_MS) || ends >= a.ends + NEXT_WEEK_MS) {
      // Somebody who is asked early in a week, or was asked last long before it, has all of it still.
      const from = ends === null ? at : Math.min(at, Math.max(a.ends, ends - WEEK_MS));
      begin(a, ends, percent, from, at, a.next);
      return;
    }
    if (percent < a.p) {
      // Heard once it may be a slip, and what was shared out would be lost for the week.
      if (!a.low) { a.low = { p: percent, from: before, by: new Map() }; dirty = true; return; }
      const { from, by } = a.low;
      if (percent < a.p * BEGAN_ANEW) begin(a, ends, percent, Math.min(from, at), at, by);
      else { goOn(a); shrink(a, percent); }
      return;
    }
    goOn(a);
    if (ends !== null) a.ends = ends;
    if (percent > a.p) rose(a, percent, at);
  }

  /** The stretch of [a] that [ts] lies in, and its dollars: the open one is [a] itself; null when it is over and laid out. */
  function stretchAt(a, ts) {
    if (ts >= a.from) return { st: a, by: a.ends !== null && ts >= a.ends ? a.next : a.low && ts >= a.low.from ? a.low.by : a.open };
    const st = a.steps.find((x) => ts >= x.from && ts < x.to && !x.swept);
    return st ? { st, by: st.by } : null;
  }

  /**
   * Messages the ledger has just read in the transcripts of one conversation, its
   * helpers' among them: [{ts (ms), usd, version}], usd null for a model that has no
   * price here.
   */
  function took(sid, notes) {
    if (typeof sid !== 'string' || !sid || !notes.length) return;
    seq = -1;                                                               // no ledger on the disk holds these yet
    for (const { ts, usd, version } of notes) {
      const key = num(ts) ? liveAt(ts) : undefined;
      if (key === undefined) continue;                                      // from before this began
      const other = keepsLogin(version) && live.some(([at, who]) => at <= ts && who !== null && who !== key);
      if (key === null || other || usd === null) { dark.set(sid, Math.max(dark.get(sid) || 0, ts)); dirty = true; }
      const a = key !== null && !other ? accounts.get(key) : null;
      if (a && ts > a.at) a.fresh.set(sid, Math.max(a.fresh.get(sid) || 0, ts));
      const where = a && stretchAt(a, ts);
      if (!where) continue;
      if (usd === null) where.st.dim = true;
      else if (usd > 0) { add(where.by, sid, usd); dirty = true; }
    }
  }

  /** What a percent of [a] costs, in dollars at API prices; null while that is not known. */
  function rateOf(a) {
    if (a.rates.length < RATES_MIN) return null;
    const all = [...a.rates].sort((x, y) => x - y);
    return all[Math.ceil(all.length * RATE_AT) - 1];
  }

  /** Lays one stretch on the conversations that worked in it, as far as their tokens explain it. */
  function layOut(a, st, rate) {
    const usd = sum(st.by);
    const told = usd > 0 ? Math.min(st.rise, ((st.dim ? 1 : SPARE) * usd) / rate) : 0;
    // One with a model that has no price here may well be explained.
    if (!st.dim) { a.risen += st.rise; a.laid += told; }
    if (!(told > 0)) return;
    for (const [sid, v] of st.by) add(a.parts, sid, (told * v) / usd);
  }

  /**
   * A pass of the ledger that began at [at] is over, [whole]: it read every transcript.
   * What ended before it is laid out. [ledger] is the number the ledger was saved with.
   */
  function swept(at, { whole = true, ledger = null } = {}) {
    sweptAt = at;
    if (ledger !== null && ledger !== seq) { seq = ledger; dirty = true; }
    for (const a of accounts.values()) {
      for (const st of a.steps) {
        if (st.swept || !(st.to <= at) || !(whole || st.to <= at - LATE_MS)) continue;
        st.swept = true;
        dirty = true;
        const usd = sum(st.by);
        if (usd > 0 && st.rise > 0 && !st.dim) a.rates = [...a.rates, usd / st.rise].slice(-RATES_KEEP);
      }
      const rate = rateOf(a);
      a.steps = a.steps.filter((st) => {
        if (!st.swept) return true;
        if (rate !== null || !st.by.size) layOut(a, st, rate);
        return rate === null && st.by.size > 0;
      });
      if (a.parts.size > PARTS_KEEP) a.parts = new Map([...a.parts].sort((x, y) => y[1] - x[1]).slice(0, PARTS_KEEP));
    }
  }

  /** A pass of the ledger is waited for: a stretch is over; or, at [now], nobody could ask Claude for long, and who worked meanwhile is not known. */
  function owed(now = 0) {
    for (const a of accounts.values()) if (a.steps.some((st) => !st.swept && st.to > sweptAt)) return true;
    return now - sweptAt > UNREAD_MS && [...accounts].some(([key, a]) => unread(key, a, now) > UNREAD_MS);
  }

  /**
   * The ledger as it was read at the start has number [ledger]. The two are saved
   * together, so what was read since is read again and laid in again. One with another
   * number has read more, or less, than was laid in here (a stop between the two saves,
   * a lost file): what lies open is let go, less than a percent of each account as a
   * rule, and counting goes on from the next rise.
   */
  function meets(ledger) {
    if (seq === null || seq === ledger) { seq = ledger; return; }
    seq = ledger;
    dirty = true;
    for (const a of accounts.values()) Object.assign(a, { cut: true, dim: false, low: null, open: new Map(), next: new Map(), steps: [] });
  }

  /** The earliest moment a message can still count from; Infinity: none does. */
  function from() {
    let ms = Infinity;
    for (const a of accounts.values()) ms = Math.min(ms, a.from, ...a.steps.map((st) => st.from));
    return ms;
  }

  /**
   * A login that went by its token has its name now. It may have been counted under that
   * name before: Claude Code renews a token every few hours, and nobody can say whose the
   * new one is while the look-up fails.
   */
  function renamed(was, is) {
    if (was === is) return;
    const g = accounts.get(was);
    if (!g && !live.some(([, key]) => key === was)) return;
    accounts.delete(was);
    live = live.map(([at, key]) => [at, key === was ? is : key]).filter(([, key], i, all) => !i || all[i - 1][1] !== key);
    const a = accounts.get(is);
    if (g && (!a || a.unseen)) accounts.set(is, g);
    else if (g) oneMore(is, a, g);
    dirty = true;
  }

  /** [g] is what was counted of the account [a], saved as [key], under another name, after everything that [a] holds. */
  function oneMore(key, a, g) {
    // Its first reading is one of this account; twice, so that a fall counts.
    const said = g.begun && g.begun.at >= a.at && { percent: g.begun.p, resetsAt: g.begun.ends === null ? null : new Date(g.begun.ends).toISOString(), plan: g.plan };
    if (said) for (let i = g.first ? 1 : 0; i < 2; i++) reading(key, said, g.begun.at);
    const all = (into, ...maps) => { for (const m of maps) for (const [sid, v] of m) add(into, sid, v); };
    if (g.first) all(a.low ? a.low.by : a.open, g.open, g.low ? g.low.by : []);      // not one rise under that name
    else {
      // Its first rise is nobody's, since nobody knew then what lay before; and so is what [a] had open.
      const anew = g.ends !== null && (a.ends === null || g.ends >= a.ends + NEXT_WEEK_MS);
      if (anew) Object.assign(a, { parts: new Map(), steps: [], first: true, risen: 0, laid: 0 });
      all(a.parts, g.parts);
      Object.assign(a, { p: g.p, from: g.from, low: g.low, open: g.open, cut: g.cut, since: a.first ? g.since : a.since, first: false });
      a.steps.push(...g.steps);
      a.risen += g.risen;
      a.laid += g.laid;
      a.rates = [...a.rates, ...g.rates].slice(-RATES_KEEP);
      const over = sum(a.parts) / a.p;
      if (over > 1) for (const [sid, v] of a.parts) a.parts.set(sid, v / over);
    }
    all(a.next, g.next);
    for (const [sid, ts] of g.fresh) a.fresh.set(sid, Math.max(a.fresh.get(sid) || 0, ts));
    Object.assign(a, { at: Math.max(a.at, g.at), ends: g.ends ?? a.ends, dim: a.dim || g.dim, plan: g.plan || a.plan });
  }

  /**
   * What conversation [sid] used of the week, at [now]: `percent` (null: not known) is
   * the sum of its parts of each account's running week, of `accounts` accounts, so 10
   * of one and 5 of another are 15 percent of one week. `since` (epoch seconds): work
   * from before it is not in it; null: the whole week is. `elsewhere` is there, and true,
   * when others work on one of its accounts too, as far as that can be seen: then some of
   * what they did may be in it.
   */
  function of(sid, now = Date.now()) {
    const none = { percent: null, accounts: 0, since: null };
    if ((dark.get(sid) ?? -Infinity) > now - WEEK_MS) return none;
    const worked = ([, a]) => a.parts.has(sid) || a.open.has(sid) || a.next.has(sid) || (a.low && a.low.by.has(sid)) || a.steps.some((st) => st.by.has(sid));
    const runs = ([, a]) => a.ends === null || a.ends > now;
    const running = [...accounts].filter(runs);
    const its = running.filter(worked);
    if ([...accounts].some(([key, a]) => worked([key, a]) && behind(key, a, sid, now))) return none;
    // One account of which nothing can be said yet, and the sum would be too small.
    if (its.some(([, a]) => a.first || rateOf(a) === null)) return none;
    const parts = its.map(([, a]) => (a.parts.get(sid) || 0) * (a.low ? Math.min(1, a.low.p / a.p) : 1)).filter((v) => v > 0);
    // Of one that did nothing it is known since the accounts are counted, first of all the one it would work on.
    const last = live.length ? live[live.length - 1][1] : null;
    const counted = its.length ? its : running.filter(([, a]) => !a.first);
    if (!its.length && !counted.some(([key]) => key === last)) return none;
    const since = Math.max(0, ...counted.map(([, a]) => a.since || 0));
    const elsewhere = its.some(([, a]) => a.parts.has(sid) && a.risen >= ELSEWHERE_FROM && a.laid < a.risen * EXPLAINED);
    return {
      percent: Math.floor(parts.reduce((n, v) => n + v, 0) * 100) / 100, accounts: parts.length, since: since ? Math.floor(since / 1000) : null,
      ...(elsewhere ? { elsewhere } : {}),
    };
  }

  /** True once after each change that is worth a save. */
  function changed() { const was = dirty; dirty = false; return was; }

  function toJSON() {
    const now = Date.now();
    for (const [key, a] of accounts) if ((a.ends ?? a.at + WEEK_MS) < now - 5 * WEEK_MS) accounts.delete(key);
    for (const [sid, at] of dark) if (at < now - WEEK_MS) dark.delete(sid);
    return {
      ...logins(), seq, dark: [...dark],
      accounts: [...accounts].map(([key, a]) => [key, {
        ...a, open: packed(a.open), next: packed(a.next), fresh: [...a.fresh], parts: packed(a.parts), low: a.low && { ...a.low, by: packed(a.low.by) },
        rates: a.rates.map((r) => Number(r.toPrecision(4))),
        steps: a.steps.map((st) => ({ ...st, by: packed(st.by) })),
      }]),
    };
  }

  return { signedIn, logins, reading, took, swept, owed, meets, from, renamed, of, changed, toJSON };
}

module.exports = { create, WEEK_MS, RATES_MIN, RATES_KEEP, SPARE };
