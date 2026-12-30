'use strict';
// The messages that wait in appd's send queue, on disk, so that a restart of the daemon does not lose them.
//
// One file a session, `<state folder>/.held/<session>`, 0600: {v: 1, seen, by?, asked?, list: [message, …]} in the order of the queue.
// That folder is in memory (/run), as the sessions' own state files are: a reboot ends the sessions and takes the messages for them
// along. `by` is what read the session's pane while they waited, and `asked` the question that was up last whose answer can end Claude
// Code: the next daemon needs both to know its prompt box from what else may stand there.
//
// ⚠ A KILL MAY COME BETWEEN ANY TWO LINES. So each file is written whole beside the old one and moved over it, and at once, on the
// loop: before the sender is told that the message waits, before one that was taken back is given back, and before the first key of
// one is typed. That last writing says `typing: {from}`, where the conversation ended just then: a daemon that finds it does not
// know whether the message went. It looks for it in the conversation behind that place (`conversation`), and where it is not there it
// says so and types nothing: a message that comes twice cannot be taken back.
//
// ⚠ AN OLD FILE THAT STAYS IS A MESSAGE TYPED TWICE. Where the folder can neither be written nor cleared, the newer list goes to the
// `spare` folder, on the disk, and the reader takes the later of the two (`seen`, by the machine's own clock, which nobody sets).
// What can be written nowhere is held in memory alone, as all of it was before.

const fs = require('fs');
const path = require('path');
const { promptSpelling, sendable, squashPane } = require('./typing');

const DIR = '.held';
/** When the daemon that keeps them was there last. No session can be called that. */
const ALIVE = '~alive';
const ID_RE = /^[0-9a-f]{12}$/;
/** So much of a conversation is looked through at the most, and so much of it before the place, for what waited in its queue there. */
const LOOK_MAX = 64 * 1024 * 1024;
const LOOK_BACK = 4 * 1024 * 1024;
const PIECE = 1024 * 1024;

const num = (v) => (Number.isFinite(v) ? v : null);
const str = (v) => (typeof v === 'string' && v ? v : null);
const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);
/** Milliseconds since the machine started: the same for every process, and no clock that is set moves it. */
const upMs = () => Number(process.hrtime.bigint()) / 1e6;

/** A message as it is on disk, checked; or null. */
function clean(m) {
  if (!isObj(m) || typeof m.id !== 'string' || !ID_RE.test(m.id) || typeof m.text !== 'string' || !m.text || !num(m.at)) return null;
  return {
    id: m.id, text: m.text, at: m.at, born: num(m.born), tmuxId: str(m.tmuxId), transcript: str(m.transcript), transcriptAt: num(m.transcriptAt),
    shell: m.shell === true, typedInBox: m.typedInBox === true, boxFrom: num(m.boxFrom), waited: m.waited === true,
    unsure: m.unsure === true, told: m.told === true, why: str(m.why), typing: isObj(m.typing) ? { from: num(m.typing.from) } : null,
  };
}

/** What read the pane (the daemon's paneReader), checked; or null. */
function cleanReader(by) {
  if (!isObj(by) || !str(by.id) || !Array.isArray(by.holds) || !by.holds.length) return null;
  const holds = by.holds.map((h) => (isObj(h) && num(h.pid) && str(h.id) ? { pid: h.pid, id: h.id, tty: num(h.tty) || 0 } : null));
  return holds.every(Boolean) ? { id: by.id, claude: by.claude === true, alt: by.alt === true, holds } : null;
}

/** The question that can end Claude Code (the daemon's exitAsked), checked; or null. */
function cleanAsked(a) {
  if (!isObj(a)) return null;
  const over = isObj(a.over) && Array.isArray(a.over.above) && a.over.above.every((l) => typeof l === 'string') && num(a.over.bottom) !== null
    ? { above: a.over.above, bottom: a.over.bottom } : null;
  return { question: str(a.question), over, by: cleanReader(a.by), alt: a.alt === true, ended: a.ended === true, born: num(a.born) || 0 };
}

/**
 * @param stateDir the sessions' state folder
 * @param spare    a folder for what cannot be written there; none: it is not kept
 * @param valid    whether a file's name is a session's
 */
function store({ stateDir, spare = null, valid, log = () => {}, fs: files = fs, now = upMs }) {
  const dir = path.join(stateDir, DIR);
  const failed = new Set();            // the sessions of which it was said that nothing can be kept
  const stuck = new Set();             // those with an old list that can be neither replaced nor taken away
  const inSpare = new Set();
  const foreign = new Map();           // the sessions whose file is of another version -> which

  function put(into, name, text) {
    const file = path.join(into, name);
    const tmp = `${file}.${process.pid}.tmp`;
    try {
      files.mkdirSync(into, { recursive: true, mode: 0o700 });
      files.writeFileSync(tmp, text, { mode: 0o600, flag: 'w' });
      files.renameSync(tmp, file);
      return null;
    } catch (e) {
      try { files.unlinkSync(tmp); } catch { /* none */ }
      return e;
    }
  }
  function rm(from, name) {
    try { files.unlinkSync(path.join(from, name)); } catch (e) { return e.code === 'ENOENT' || e.code === 'ENOTDIR'; }
    return true;
  }
  const content = (list, more = {}) => JSON.stringify({ v: 1, seen: now(), ...more, list });
  const spared = (name, text) => {
    if (!spare || put(spare, name, text)) return false;
    inSpare.add(name);
    return true;
  };
  const noSpare = (name) => { if (inSpare.has(name) && rm(spare, name)) inSpare.delete(name); };

  function drop(name) {
    failed.delete(name);
    if (foreign.has(name)) { noSpare(name); return true; }          // another version's to read
    const gone = rm(dir, name);
    if (gone) { stuck.delete(name); noSpare(name); return true; }
    // The old list stands there still: that nothing waits any more is said beside it.
    if (spared(name, content([]))) { stuck.delete(name); return true; }
    stuck.add(name);
    return false;
  }

  /** One file as it is: {v, …}, or null where it is no whole one. */
  function load(from, name) {
    try {
      const file = path.join(from, name);
      const o = files.lstatSync(file).isFile() ? JSON.parse(files.readFileSync(file, 'utf8')) : null;
      return isObj(o) ? o : null;
    } catch { return null; }
  }
  const names = (of) => { try { return files.readdirSync(of); } catch { return []; } };

  return {
    /** The messages of a session as they are now, and what is known of its pane ([more]: `by`, `asked`). False when they are not on disk. */
    save(name, list, more = {}) {
      if (!list.length) return drop(name);
      const text = content(list, more);
      // What another version keeps there is moved aside, not written over.
      if (foreign.has(name)) {
        try { files.renameSync(path.join(dir, name), path.join(dir, `${name}~v${foreign.get(name)}`)); } catch { /* gone */ }
        foreign.delete(name);
      }
      let e = put(dir, name, text);
      if (!e) { failed.delete(name); stuck.delete(name); noSpare(name); return true; }
      const said = failed.has(name);
      // Better none than an old list, by which something would be typed again; and its room may be just what is missing.
      const gone = rm(dir, name);
      if (e.code === 'ENOSPC') e = put(dir, name, text);
      if (!e) { noSpare(name); stuck.delete(name); return true; }
      const kept = spared(name, text);
      if (gone || kept) stuck.delete(name); else stuck.add(name);
      failed.add(name);
      if (!said) log(`typing: ${name}: its waiting messages could not be kept in the state folder (${e.code || 'error'}); they ${kept ? 'are kept on the disk' : 'wait in memory, and a restart loses them'}`);
      return kept;
    },
    drop,
    /** Whether an old list of this session will be found by the next daemon, whatever this one does. */
    stuck: (name) => stuck.has(name),
    /** The daemon that holds them is there: said every half minute, so that the next one knows for how long there was none. */
    alive() { put(dir, ALIVE, String(now())); },
    /**
     * All that was kept: Map name -> { list: [message, …], by, asked, awayMs }, `awayMs` being for how long no daemon was there, or
     * null. What is no message, and what a kill left half written, is not taken. A file of another version stays as it is
     * (`foreign`, on the Map: the names).
     */
    read() {
      const out = new Map();
      out.foreign = [];
      let last = null;
      try { last = num(Number(files.readFileSync(path.join(dir, ALIVE), 'utf8') || NaN)); } catch { /* none */ }
      const all = new Map();
      for (const from of spare ? [dir, spare] : [dir]) {
        for (const name of names(from)) {
          if (name.endsWith('.tmp')) { rm(from, name); continue; }
          if (!valid(name)) continue;
          if (from === spare) inSpare.add(name);
          const o = load(from, name);
          if (o && o.v !== undefined && o.v !== 1) {
            if (from !== dir) continue;
            foreign.set(name, String(o.v).replace(/[^\w.-]/g, '').slice(0, 20));
            out.foreign.push(name);
            log(`typing: ${name}: messages that waited for it were kept by another version of huginn (${foreign.get(name) || '?'}); they are left as they are`);
            continue;
          }
          const other = all.get(name);
          if (!other || (o && (num(o.seen) || 0) >= (num(other.seen) || 0))) all.set(name, o || other || {});
        }
      }
      for (const [name, o] of all) {
        const seen = new Set();
        const list = (o.v === 1 && Array.isArray(o.list) ? o.list : []).map(clean).filter((m) => m && !seen.has(m.id) && seen.add(m.id));
        const at = Math.max(num(o.seen) ?? -1, last ?? -1);
        const awayMs = at >= 0 && at <= now() ? now() - at : null;
        if (list.length) out.set(name, { list, by: cleanReader(o.by), asked: cleanAsked(o.asked), awayMs }); else drop(name);
      }
      return out;
    },
  };
}

/**
 * Whether the record [r] has [m] in it, beside others. Nothing but the words of [all] ({ id, words }, in their order) one behind the
 * other is the box as it was filled; and with somebody's own words around it a long one is told by its own. Not a short one: `go on`
 * is in many a sentence.
 */
function welded(r, m, all) {
  const row = r.words ?? (r.words = squashPane(r.text));
  const mine = squashPane(sendable(m.text));
  if (!mine || !row.includes(mine)) return false;
  if (mine.length >= 16) return true;
  let left = row;
  let has = false;
  for (const x of all) if (left.startsWith(x.words)) { left = left.slice(x.words.length); has = has || x.id === m.id; }
  return has && !left;
}

/** What a record of the conversation says of a prompt: { put } one that came in, { out } one that left Claude Code's queue again, or null. */
function said(line) {
  if (!line.includes('"user"') && !line.includes('"queue-operation"')) return null;
  let r;
  try { r = JSON.parse(line); } catch { return null; }
  if (!isObj(r)) return null;
  if (r.type === 'queue-operation') {
    if (typeof r.content !== 'string') return null;
    return { kind: r.operation === 'enqueue' ? 'queued' : 'left', text: promptSpelling(r.content) };
  }
  if (r.type !== 'user' || !isObj(r.message)) return null;
  const c = r.message.content;
  const text = Array.isArray(c) ? c.filter((b) => b && b.type === 'text').map((b) => b.text).join('\n') : c;
  if (typeof text !== 'string' || !text) return null;
  const shell = text.startsWith('<bash-input>') && text.endsWith('</bash-input>');
  return { kind: 'prompt', text: promptSpelling(shell ? text.slice(12, -13) : text), shell };
}

/**
 * The prompts of a conversation from [from] on, read once and then further at each `more()`, for messages of which nobody knows
 * whether they are in it: `has(messages)` gives id -> true, false, or null where that cannot be known (no such place, not readable,
 * too long). Each message is { id, text, shell, from }.
 *
 * ⚠ THE SAME WORDS MAY HAVE BEEN SENT BEFORE. What went into Claude Code's own queue ahead of that place is written down once more
 * when its turn comes, behind it: so what waited there then is counted first, and takes the first records that say its words. And
 * one record stands for one message, never for two.
 */
function conversation(file, from, { fsp = fs.promises } = {}) {
  const start = Math.max(0, from - LOOK_BACK);
  const records = [];
  const taken = new Set();
  const claims = new Set();            // the messages that have theirs, for good
  const byText = new Map();            // the records by what they say: this is asked at each look at the list, for as long as one stays in it
  const wants = new Map();             // a message's id -> its text -> as it may stand in a record
  const judged = new Map();            // a message's id -> how many records are known not to have it beside others
  const wanted = (m) => {
    const known = wants.get(m.id);
    if (known && known.text === m.text) return known.as;
    const as = [...new Set([promptSpelling(m.text), promptSpelling(sendable(m.text))])];      // as it was sent, and as it is typed
    wants.set(m.id, { text: m.text, as });
    return as;
  };
  let at = start;                      // so far it is read, in whole lines
  let whole = null;                    // null: not read yet; false: it cannot be known what is in it
  return {
    file,
    from,
    async more() {
      let fh = null;
      try {
        fh = await fsp.open(file, 'r');
        const { size } = await fh.stat();
        if (size < from || size < at || size - from > LOOK_MAX) { whole = false; return; }
        let rest = Buffer.alloc(0);
        for (let pos = at; pos < size;) {
          const { bytesRead, buffer } = await fh.read(Buffer.alloc(Math.min(PIECE, size - pos)), 0, Math.min(PIECE, size - pos), pos);
          if (!bytesRead) break;
          pos += bytesRead;
          let piece = buffer.subarray(0, bytesRead);
          if (!piece.includes(10)) { rest = Buffer.concat([rest, piece]); continue; }
          piece = Buffer.concat([rest, piece]);
          const end = piece.lastIndexOf(10) + 1;
          rest = Buffer.from(piece.subarray(end));
          for (let i = 0; i < end;) {
            const nl = piece.indexOf(10, i);
            const r = said(piece.toString('utf8', i, nl));
            if (r) {
              const it = { ...r, off: at + i };
              records.push(it);
              if (byText.has(r.text)) byText.get(r.text).push(it); else byText.set(r.text, [it]);
            }
            i = nl + 1;
          }
          at += end;
          await new Promise((ok) => setImmediate(ok));
        }
        if (whole === null) whole = true;
      } catch (e) {
        // No such file yet: a conversation in which nothing was said.
        if (e.code !== 'ENOENT' || at > start || from > 0) whole = false; else if (whole === null) whole = true;
      } finally { if (fh) await fh.close().catch(() => {}); }
    },
    has(messages) {
      const out = new Map();
      // As they were typed one behind the other: [messages] has those that were typed since first, and one of them may be in it twice.
      let all = null;
      const inOrder = () => {
        const since = messages.filter((m) => !m.told);
        return [...messages.filter((m) => m.told && !since.some((x) => x.id === m.id)), ...since].filter((m) => !m.shell)
          .map((m) => ({ id: m.id, words: squashPane(sendable(m.text)) })).filter((m) => m.words);
      };
      for (const m of messages) {
        if (claims.has(m.id)) { out.set(m.id, true); continue; }
        const mine = wanted(m).flatMap((text) => byText.get(text) || []).filter((r) => !!r.shell === !!m.shell).sort((x, y) => x.off - y.off);
        let before = 0;
        let got = null;
        for (const r of mine) {
          if (taken.has(r) && !m.told) continue;
          if (r.off < m.from) { before = Math.max(0, before + (r.kind === 'queued' ? 1 : -1)); continue; }
          if (r.kind !== 'queued' && before > 0) { before--; continue; }
          if (r.kind === 'left') continue;
          got = r;
          break;
        }
        // One that was typed and left in the box goes with a later Enter, whoever gives that: alone, or as one with what was typed behind it.
        if (!got && m.told && !m.shell) {
          const from = judged.get(m.id) || 0;
          judged.set(m.id, records.length);
          const first = wanted(m)[1] || wanted(m)[0];
          const word = first.trim().split(/\s/)[0];
          if (records.slice(from).some((r) => r.off >= m.from && r.kind !== 'left' && !r.shell && !taken.has(r) && r.text.includes(word) && welded(r, m, all || (all = inOrder())))) {
            claims.add(m.id);               // the record is the others', too
            out.set(m.id, true);
            continue;
          }
        }
        if (got) {
          claims.add(m.id);
          taken.add(got);
          // One that went into the queue there is written down again as it leaves that: that is this one's, too.
          if (got.kind === 'queued') { const again = mine.find((r) => r.off > got.off && r.kind !== 'queued' && !taken.has(r)); if (again) taken.add(again); }
        }
        out.set(m.id, got ? true : whole ? false : null);
      }
      return out;
    },
  };
}

/** Is `m`, which was being typed, in its conversation behind the place where that ended then? True, false, or null: nobody knows. */
async function arrived(m, opts) {
  if (!m.transcript || !m.typing || m.typing.from === null) return null;
  const c = conversation(m.transcript, m.typing.from, opts);
  await c.more();
  return c.has([{ ...m, from: m.typing.from }]).get(m.id);
}

module.exports = { store, arrived, conversation, upMs, ALIVE };
