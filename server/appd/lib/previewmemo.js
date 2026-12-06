'use strict';
// The session list's pane text, remembered per row until the row changes (Train F, F-b).
//
// ⚠ WHY. Both apps poll `GET /v1/sessions?preview=1` every 5 s, and every poll captured every
// pane with tmux, for rows that mostly had not changed since the poll before: a spawn per 16
// panes and the parse of all their text, on the event loop, per poll per client. A pane is now
// captured again only when something that moves whenever its text can have changed has moved.
// (The transcript's pieces, the title and the permission mode, are remembered by the reader
// itself: transcriptHeadAsync, on the file's inode, size and mtime.)
//
// THE KEY (paneKey): the session's birth and its pane's pid (a new session, a respawned pane or
// another window under the same name), tmux's window_activity (moves with every byte the pane
// prints), the window's size (a resize re-wraps the text without printing anything) and the
// session's state word (a state change always redraws; belt and braces). And the captured pane's
// own look, from the same listing (`pane`), for what changes its text while none of the above
// moves: its size (a split beside it shrinks it, the window keeps its size), its cursor (a
// terminal reset, `send-keys -R`, clears the screen and prints nothing) and whether it is dead
// (remain-on-exit: tmux writes "Pane is dead" into the pane, which is no output of it).
//
// ⚠ window_activity COUNTS WHOLE SECONDS. Output later in the same second as a capture leaves it
// where it was, so a capture that began before its activity's second was over may have missed
// some: it serves the call that took it and is never remembered (`keep` refuses it).
//
// BOUNDED: an entry goes when its session leaves a complete listing (`prune`), and the map never
// holds more than `max` names (the oldest go first), so names that come and go cannot grow it.

const PANE_MEMO_MAX = 512;

/**
 * What a row's pane text is remembered under. `pane`: the captured pane as the same listing saw
 * it, { width, height, cursorX, cursorY, dead } (tmux's pane_width, pane_height, cursor_x,
 * cursor_y and pane_dead).
 */
function paneKey(row, stateWord, pane = null) {
  const look = pane ? [pane.width, pane.height, pane.cursorX, pane.cursorY, pane.dead] : null;
  return JSON.stringify([row.createdAt, row.panePid, row.paneActivityAt, row.cols, row.rows, stateWord == null ? null : String(stateWord), look]);
}

class PreviewMemo {
  constructor({ max = PANE_MEMO_MAX } = {}) {
    this.max = max;
    this.panes = new Map();   // name -> { key, lines }
  }

  get size() { return this.panes.size; }

  /** The lines remembered for `name` under `key`, or null. */
  lines(name, key) {
    const e = this.panes.get(name);
    return e && e.key === key ? e.lines : null;
  }

  /**
   * Remembers `lines` for `name` under `key` when the capture began after the second of the
   * pane's last activity was over (`activityAt` in seconds, `capturedAtMs` when the capture was
   * started). Whatever was remembered for the name before goes either way. True when kept.
   */
  keep(name, key, lines, { activityAt, capturedAtMs } = {}) {
    this.panes.delete(name);
    if (!Array.isArray(lines) || !Number.isFinite(activityAt) || !Number.isFinite(capturedAtMs)) return false;
    if (capturedAtMs < (activityAt + 1) * 1000) return false;
    this.panes.set(name, { key, lines });
    while (this.panes.size > this.max) this.panes.delete(this.panes.keys().next().value);
    return true;
  }

  forget(name) { this.panes.delete(name); }

  /** Drops every name a complete listing (`live`, a Set) no longer has. */
  prune(live) {
    for (const name of [...this.panes.keys()]) if (!live.has(name)) this.panes.delete(name);
  }
}

module.exports = { PreviewMemo, paneKey, PANE_MEMO_MAX };
