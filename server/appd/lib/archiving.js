'use strict';
// A session on its way into the archive: from when the copy of its conversation is begun until it has ended.
//
// The copy is made off the event loop and takes as long as the disk does (lib/archive-copy.js), so others act in between:
// somebody writes to the session, it goes on by itself, it gets another name, the server is stopped. Each of them asks here
// whether a session is on that way. The card is written right before the session is ended, after one more look at it
// ([goesOn]), with nothing waited for between the look, the card and the kill. This is the pure half: the daemon has the
// tmux, the files and the notices.

/**
 * Why a session was not archived after all, as its person reads it. `null`: the app says that one by itself (a session
 * that wrapped up and has a question).
 */
const WORDS = {
  message: 'A message came while its conversation was being saved, so the session goes on. Archive it again when you are done with it.',
  running: 'It went on working while its conversation was being saved, so it was not ended. Archive it again when it is done.',
  attention: null,
  closed: 'Claude Code was closed in it while its conversation was being saved, so what is open there was left as it is.',
  renamed: 'It got another name while its conversation was being saved, so it was not ended. Archive it again under that name.',
  other: 'Another conversation was opened in it while this one was being saved, so it was not ended.',
  stop: 'huginn was stopped before it was done. The session goes on. Archive it again.',
  tmux: 'The terminal server did not answer, so the session was not ended. Try it again.',
  full: 'The server\'s disk is full, so nothing could be saved. The session goes on. Make room, then archive it again.',
  card: 'It could not be saved on the server. The session goes on.',
};

/** The word for an error of the disk's. */
const wordOf = (e) => (e && (e.code === 'ENOSPC' || e.code === 'EDQUOT') ? 'full' : 'card');

/**
 * Why the session of [job] goes on, by its state file [st] as it reads now, or null when it may be ended.
 *
 * One that was asked to wrap up first is ended only where it still stands as it did when it had settled. One that was to
 * be archived `now` is ended whatever it is doing; only another conversation in its place is not the one that was meant.
 * [renamed]: it has another name than the job knows, and [st] is what is written down under that. There is nothing until its next event.
 */
function goesOn(job, st, renamed = false) {
  if (st && st.sessionId && job.id && st.sessionId !== job.id) return 'other';
  if (job.now) return null;
  if (!st || !st.state) return renamed ? 'renamed' : 'closed';
  return st.state === 'idle' ? null : st.state === 'running' ? 'running' : 'attention';
}

/** Those on that way, by the name each has now. A job: `{name, id, now, ending, off, done}`. */
function book() {
  const jobs = new Map();
  return {
    /** The daemon ends: whichever has no card yet gets none. */
    stopping: false,
    of: (name) => jobs.get(name) || null,
    ofId: (id) => [...jobs.values()].find((j) => j.id === id) || null,
    all: () => [...jobs.values()],
    /** [now]: it was to be archived at once, without a wrap-up. `off`: the word for why it goes on after all; `ending`: its card is written. */
    begin(name, { id = null, now = false } = {}) {
      const job = { name, id, now, ending: false, off: null, done: null };
      jobs.set(name, job);
      return job;
    },
    move(from, to) {
      const job = jobs.get(from);
      if (!job || from === to) return;
      jobs.delete(from);
      job.name = to;
      jobs.set(to, job);
    },
    /** The name is somebody else's now, or nobody's: the job itself goes on without it. */
    drop: (name) => jobs.delete(name),
    over(job) { if (jobs.get(job.name) === job) jobs.delete(job.name); },
  };
}

/**
 * What to do about an archived session's card that says of no end (`endedAt`), and whose session may have been left in
 * between: the daemon was killed after the card was written, or tmux did not do as it was told.
 *
 * `end`: the session is gone, so what was asked for is done. `back`: it lives, so the card goes and what was there before
 * comes back. `mark`: it lives, and the card is of a daemon that did not keep what was before; it says "running" from here on.
 * [live]: the name it lives under, null when it does not; [recorded]: whether the restore list has it.
 */
function unfinished(rec, live, recorded) {
  if (!rec || rec.endedAt || rec.revivedAt) return null;
  const ours = 'before' in rec;
  if (live) return ours ? 'back' : 'mark';
  return ours || !recorded ? 'end' : null;
}

/**
 * Whether [row] of the restore list is the session that the card [rec] says has ended: the list reaches the disk a moment
 * after the card, and a daemon that was killed in between leaves the row. Not one that was opened again, by the archive
 * (`revivedAt`) or by hand: that one was made after its archiving began (its end is written once its last words are
 * copied), or goes by another name, or by this one since then, and its row has been written after the end.
 */
function endedByCard(rec, row) {
  return !!(rec && rec.endedAt && !rec.revivedAt && row.name === rec.tmuxName && row.createdAt < rec.archivedAt && !(row.updatedAt > rec.endedAt));
}

module.exports = { WORDS, wordOf, goesOn, book, unfinished, endedByCard };
