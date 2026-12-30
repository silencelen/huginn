'use strict';
// When a session needed a person, for the picture of its day (lib/daypicture.js).
//
// A permission that Claude Code asks for, or an account that is to be chosen, leaves no
// trace in a transcript: a prompt that stood open for a night looks like a tool that ran
// for a night. Whoever lists the sessions sees who needs somebody, and tells it here.
//
// Kept per conversation: from when to when, in epoch seconds, and nothing else. It is
// small whatever happens: PER intervals of a conversation (the shortest go first), and
// SESSIONS conversations (the one that needed nobody for the longest time goes first).
//
// Pure: the daemon brings the rows and the clock, and writes `saved()` to the disk.

const PER = 60;
const SESSIONS = 200;
/** Shorter than this is not seen in a step of a quarter of an hour. */
const SHORT_S = 20;
/** Looks come every 15 seconds: after a longer pause, when it ended is told by the session. */
const PAUSE_S = 90;
/** How old `seen` may be on the disk: it says until when a need stood, should the host go down. */
const SEEN_S = 300;
/** The hook that waits for the answer to a permission gives up after an hour, and the prompt stands on without it. */
const HOOK_S = 3_500;

const isTime = (x) => Number.isFinite(x) && x > 0;

/**
 * @param saved   what `saved()` said, or whatever the disk came back with
 * @param booted  when the host started, epoch seconds: no prompt from before stands
 */
function create(saved, { booted = 0 } = {}) {
  const all = new Map();   // conversation -> {list: [[from, to], …], open: {from, seen, asked}|null, done}
  const of = (id) => all.get(id);
  const lastOf = (s) => (s.open ? Infinity : s.list.length ? s.list[s.list.length - 1][1] : 0);

  function close(s, to) {
    const { from } = s.open;
    s.open = null;
    if (to - from < SHORT_S) return;
    s.list.push([from, to]);
    if (s.list.length > PER) {
      let least = 0;
      s.list.forEach(([a, b], i) => { if (b - a < s.list[least][1] - s.list[least][0]) least = i; });
      s.list.splice(least, 1);
    }
  }

  let told = 0;            // when there was something to save

  function look(rows, now) {
    let news = false;
    const seen = new Map();
    for (const r of rows) if (r.id && (r.needs || !seen.has(r.id))) seen.set(r.id, r);
    for (const [id, s] of all) {
      if (!s.open) continue;
      const r = seen.get(id);
      const { from, asked } = s.open;
      if (!r) { close(s, s.open.seen); news = true; continue; }                          // it is gone
      if (!r.needs) {
        const at = now - s.open.seen <= PAUSE_S || !isTime(r.since) ? now : Math.min(r.since, now);
        close(s, Math.max(from, s.open.seen, at));
        news = true;
        continue;
      }
      // It was asked with a request that is no more: answered, though the session's word stays until its tool is done.
      if (asked && !r.asked && now - asked < HOOK_S) { close(s, Math.max(from, now)); s.done = now; news = true; continue; }
      if (r.asked) s.open.asked = r.asked;
      s.open.seen = Math.max(s.open.seen, now);
      if (now - told >= SEEN_S) news = true;
    }
    for (const [id, r] of seen) {
      let s = of(id);
      if (!r.needs || (s && s.open)) continue;
      const old = s && s.done && !(r.since > s.done);
      if (old && !r.asked) continue;                                                      // the word of the one that is over
      if (!s) all.set(id, s = { list: [], open: null, done: null });
      const before = s.list.length ? s.list[s.list.length - 1][1] : 0;
      const from = old || !isTime(r.since) ? now : Math.min(now, Math.max(r.since, before));
      s.open = { from, seen: now, asked: r.asked || null };
      news = true;
    }
    if (all.size > SESSIONS) {
      const byAge = [...all].sort(([, a], [, b]) => lastOf(a) - lastOf(b));
      for (const [id] of byAge.slice(0, all.size - SESSIONS)) all.delete(id);
    }
    if (news) told = now;
    return news;
  }

  const kept = saved && typeof saved === 'object' && saved.sessions && typeof saved.sessions === 'object' ? saved.sessions : {};
  for (const [id, k] of Object.entries(kept)) {
    if (!k || !Array.isArray(k.list)) continue;
    const list = k.list.filter((x) => Array.isArray(x) && isTime(x[0]) && isTime(x[1]) && x[1] >= x[0]).map(([a, b]) => [a, b]).slice(-PER);
    const o = k.open;
    const s = { list, open: o && isTime(o.from) && o.seen >= o.from ? { from: o.from, seen: o.seen, asked: o.asked || null } : null, done: k.done || null };
    if (s.open && s.open.seen < booted) close(s, s.open.seen);
    all.set(id, s);
  }

  return {
    /** The sessions as they are now: [{id, needs, since, asked}], `since` when it came to that, `asked` since when a request stands. Says whether there is something to save. */
    look,
    /** [[from, to], …] of a conversation; `to` null: it needs somebody now. */
    of: (id) => { const s = of(id); return s ? [...s.list, ...(s.open ? [[s.open.from, null]] : [])] : []; },
    saved: () => ({ v: 1, sessions: Object.fromEntries([...all].filter(([, s]) => s.open || s.list.length)) }),
  };
}

module.exports = { create, PER, SESSIONS };
