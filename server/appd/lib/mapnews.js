'use strict';
// What is new on a session's map since somebody last had it.
//
// The map of a long session is 1.5 MB, and it was sent whole whenever a single
// block had changed, every five seconds to whoever looked at it. Each block, agent
// and run is numbered here with the revision it last changed in, so whoever names
// the revision it holds gets what changed after it and nothing else.
//
// The revision a client is given is `<epoch>-<n>`, and means nothing to it. The
// epoch is this map in this process's memory: after a restart, or when the map was
// read anew, it is another one, and whoever asks with the old one gets the whole.
// So does everybody when an agent or a run has vanished: how to take one away is
// not part of what a client has to know (docs/reference/api.md).

const crypto = require('node:crypto');

/** 53 bits of [s] (cyrb53): whether an agent's text is another one than last time. */
function sum(s) {
  let a = 0xdeadbeef;
  let b = 0x41c6ce57;
  for (let i = 0; i < s.length; i++) {
    const c = s.charCodeAt(i);
    a = Math.imul(a ^ c, 2654435761);
    b = Math.imul(b ^ c, 1597334677);
  }
  a = Math.imul(a ^ (a >>> 16), 2246822507) ^ Math.imul(b ^ (b >>> 13), 3266489909);
  b = Math.imul(b ^ (b >>> 16), 2246822507) ^ Math.imul(a ^ (a >>> 13), 3266489909);
  return 4294967296 * (2097151 & b) + (a >>> 0);
}

const fresh = () => ({ epoch: crypto.randomBytes(6).toString('hex'), n: 0, nodes: [], agents: new Map(), workflows: new Map(), rest: '' });

/** Numbers what changed among [items] (each with an id) in [had]; null when one that was there is not any more. */
function stampById(had, items, rev) {
  let changed = false;
  for (const it of items) {
    const now = sum(JSON.stringify(it));
    const h = had.get(it.id);
    if (h && h.sum === now) continue;
    had.set(it.id, { sum: now, rev });
    changed = true;
  }
  return had.size > items.length ? null : changed;
}

/**
 * Brings [revs] (or a new one) up to [wire], whose first [closed] nodes never
 * change again but for the agents that hang from them. Null when the map cannot
 * be told by its ids (two agents of one id): it is only ever sent whole then.
 */
function stamp(revs, wire, closed) {
  for (const list of [wire.agents, wire.workflows]) if (new Set(list.map((x) => x.id)).size !== list.length) return null;
  const m = revs || fresh();
  const rev = m.n + 1;
  const agents = stampById(m.agents, wire.agents, rev);
  const runs = stampById(m.workflows, wire.workflows, rev);
  if (agents === null || runs === null) return stamp(null, wire, closed);
  let changed = agents || runs;
  if (m.nodes.length > wire.nodes.length) { m.nodes.length = wire.nodes.length; changed = true; }
  wire.nodes.forEach((n, i) => {
    const had = m.nodes[i];
    const hung = n.agents.join(' ');
    const done = i < closed;
    if (had && had.done && done) { if (had.hung === hung) return; had.hung = hung; had.rev = rev; changed = true; return; }
    // Of a turn still open, or closed since: compared as text.
    const text = done && !had ? null : JSON.stringify(n);
    if (!had || had.text !== text) changed = true;
    m.nodes[i] = { rev: had && had.text === text ? had.rev : rev, done, hung, text: done ? null : text };
  });
  const rest = JSON.stringify([wire.totals, wire.rate, wire.cursor]);
  if (rest !== m.rest) { m.rest = rest; changed = true; }
  if (changed) m.n = rev;
  return m;
}

/** The revision [since] names in [m], or -1: another epoch, or none at all. */
function heldRev(m, since) {
  const got = /^([0-9a-f]{12})-(\d{1,15})$/.exec(String(since || ''));
  return got && got[1] === m.epoch && Number(got[2]) <= m.n ? Number(got[2]) : -1;
}

/** [wire] for whoever holds [since] of it: what is new, or the whole. */
function newsOf(m, wire, since) {
  if (!m) return wire;
  const rev = `${m.epoch}-${m.n}`;
  const from = heldRev(m, since);
  if (from < 0) return { ...wire, rev };
  return {
    ...wire,
    delta: true,
    since: String(since),
    rev,
    counts: { nodes: wire.nodes.length, agents: wire.agents.length, workflows: wire.workflows.length },
    nodes: wire.nodes.filter((n, i) => m.nodes[i].rev > from),
    agents: wire.agents.filter((a) => m.agents.get(a.id).rev > from),
    workflows: wire.workflows.filter((w) => m.workflows.get(w.id).rev > from),
  };
}

module.exports = { stamp, newsOf };
