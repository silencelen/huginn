'use strict';
/**
 * A session relaunched with `--resume` whose Claude Code has not drawn its first prompt box yet (#90).
 *
 * `claude --resume` reads the whole conversation before it draws anything. On a busy disk that took more than a minute
 * for one of 546 MB: the startup grace was over, the pane was blank, and a message was typed into it. The text stood
 * unsent in the box once that came, as its Enter had been used up before.
 *
 * Only the sessions this daemon, or the one before it, relaunched itself are in here, from the relaunch to the first box
 * that is seen, or until one of the ends below. The daemon owns tmux and the processes; this holds the times.
 *
 * ⚠ IT ENDS IN THE RULES THERE WERE BEFORE IT, whatever happens. A box no reading knows (a later Claude Code) is no
 * reason to keep a session's messages: once something else than a question stands on the pane for DRAWN_MS, the hold is
 * over. Where nothing at all is drawn it ends with capMs, and then one refusal says so: what a person sends after that
 * goes as it always did.
 */
const typing = require('./typing');
const { stripAnsi } = require('./pane');

/** However small the conversation: a machine that has just started has other things to read, too. */
const BASE_MS = 3 * 60_000;
/** And so much for each byte of it: a megabyte a second is a disk that many others read at the same time. */
const BYTES_PER_MS = 1024 * 1024 / 1000;
/** The ceiling that every other wait in the queue has. */
const MAX_MS = typing.QUEUE_MAX_WAIT_MS;
/** So long something that is no question and no box may stand on the pane before it is taken for a box that is not known. */
const DRAWN_MS = 15_000;

/** How long the first prompt box of a conversation of [bytes] may take before a message for it is given back to its sender. */
function capMs(bytes) {
  const b = Number(bytes);
  return Math.min(MAX_MS, BASE_MS + (Number.isFinite(b) && b > 0 ? Math.round(b / BYTES_PER_MS) : 0));
}

/**
 * What the pane shows: 'question' (a dialog, a chooser, a sign-in: its caret is no prompt), 'box', 'nothing', or 'other'.
 * A `❯` with no frame around it and a text behind it is not taken for the box: that is how a list nobody knows looks.
 */
function shows(lines) {
  if (typing.dialogAsks(lines) || typing.codeFieldUp(lines)) return 'question';
  if (typing.composerDrawn(lines) && (typing.boxDrawn(lines) || typing.promptBackAfterMs(lines) !== null || typing.composerEmpty(lines))) return 'box';
  return lines.some((l) => stripAnsi(String(l)).trim()) ? 'other' : 'nothing';
}

/**
 * The sessions, by name. Ages are monotonic: a machine that starts with a wrong clock sets it right in just these minutes.
 * `state(name)` is null for one that is not in here, 'loading' within its time, 'over' after it. The time a question
 * stood there does not count: nothing is read until it is answered.
 */
function starts({ now = () => performance.now(), cap = null } = {}) {
  const all = new Map();
  const ageMs = (name) => (all.has(name) ? now() - all.get(name).at : null);
  return {
    /** [ago]: how long ago it was relaunched, when that was an earlier run of the daemon. */
    add(name, bytes, ago = 0) {
      all.set(name, { at: now() - ago, from: now() - ago, capMs: cap ?? capMs(bytes), shows: 'nothing', drawnAt: null, reader: null, said: false, told: 0 });
    },
    get: (name) => all.get(name) || null,
    names: () => [...all.keys()],
    get size() { return all.size; },
    drop: (name) => all.delete(name),
    move(from, to) { if (from !== to && all.has(from)) { all.set(to, all.get(from)); all.delete(from); } },
    ageMs,
    /** One look at its pane, `what` as shows() has it. True when that is the end: its box, or something else for DRAWN_MS. */
    look(name, what) {
      const rec = all.get(name);
      if (!rec) return false;
      rec.shows = what;
      if (what === 'question') rec.from = now();
      rec.drawnAt = what !== 'other' ? null : rec.drawnAt ?? now();
      return what === 'box' || (rec.drawnAt !== null && now() - rec.drawnAt >= DRAWN_MS);
    },
    state(name) { return all.has(name) ? (now() - all.get(name).from < all.get(name).capMs ? 'loading' : 'over') : null; },
    /** Is it reading still, as far as can be seen: within its time, and nothing on its pane? */
    reads(name) { return this.state(name) === 'loading' && all.get(name).shows === 'nothing'; },
  };
}

module.exports = { capMs, starts, shows, BASE_MS, MAX_MS, DRAWN_MS };
