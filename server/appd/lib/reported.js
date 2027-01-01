'use strict';
// What a chat's run was asked and has reported of an answer, until the conversation's file has it.
//
// Claude Code takes a second or more to begin, and only then writes down what it was asked: a message that had waited in the chat was gone from the page as its turn came, until then.
//
// Claude Code says on its stream as each part of a message is finished, and writes the message into the file once the whole of it is there. So of a text with a long call
// after it the file has nothing until the call is written, and a tenth of a second longer. The apps ask for the page as a part is reported, and next as another one is: what had
// just been said was gone from the screen, and so was the call, for as long as the tool ran. The stream's lines are the file's (the same `uuid`, words and time), and the same
// reader makes rows of them.
const { pageOfLines, withToolIds } = require('./transcript');

/** So long after a message is over, it is in the file. */
const WRITTEN_MS = 5_000;

const same = (a, b) => a.kind === b.kind && a.ts === b.ts && a.text === b.text && a.name === b.name && a.input === b.input;

class Reported {
  constructor({ now = Date.now } = {}) { this.now = now; this.messages = []; this.asked = null; }

  /** The run begins with [text]. */
  ask(text) {
    const at = this.now(); const line = { type: 'user', message: { role: 'user', content: text }, timestamp: new Date(at).toISOString() };
    this.asked = { ts: Math.floor(at / 1000), over: null, line, text: pageOfLines([JSON.stringify(line)]).events[0]?.text };
  }

  /** An event of the run's stream, as it came. */
  note(ev) {
    // A helper's messages have a file of their own.
    if (!ev || ev.parent_tool_use_id) return;
    const at = this.now();
    // The question is written down before the first word of an answer comes.
    if (this.asked && (ev.type === 'assistant' || ev.type === 'stream_event')) this.asked.over ??= at;
    // What Claude Code answers itself, to /cost for one, it writes down in another way, and at once.
    const begun = ev.type === 'assistant' && ev.timestamp && !ev.is_api_error_message && ev.message && ev.message.model !== '<synthetic>' && ev.message.id;
    const over = ev.type === 'stream_event' && ev.event && ev.event.type === 'message_stop';
    if (!begun && !over) return;
    let m = begun && this.messages.find((x) => x.id === begun);
    if (!m) for (const x of this.messages) x.over ??= at;
    this.messages = this.messages.filter((x) => x === m || x.over === null || at - x.over < WRITTEN_MS);
    if (!begun) return;
    if (!m) this.messages.push(m = { id: begun, lines: [], over: null });
    m.lines.push(ev);
  }

  /**
   * The rows that a page goes on with which has [rows] of the file. They are written in their order: what stands before one that is there is there as well.
   *
   * @param ids the tools' ids of [rows], by their number: of a call above the page's first row, its result may be there.
   */
  after(rows, ids = {}) {
    const at = this.now();
    const soon = (x) => x.over === null || at - x.over < WRITTEN_MS;
    // By its time, for a command stands there in other words. In the same second there can be the one before it.
    const begun = (r) => (r.kind === 'user' || r.kind === 'command') && !r.sidechain && (r.ts > this.asked.ts || r.ts === this.asked.ts && (r.kind === 'command' || r.text === this.asked.text));
    const lines = this.messages.filter(soon).flatMap((m) => m.lines);
    if (this.asked && soon(this.asked) && !rows.some(begun)) lines.unshift(this.asked.line);
    if (!lines.length) return { rows: [], ids: {} };
    const page = withToolIds(pageOfLines(lines.map((l) => JSON.stringify(l))));
    const there = new Set(Object.values(ids));
    let from = page.events.length;
    for (; from > 0; from--) { const e = page.events[from - 1]; if (there.has(page.toolIds?.[e.seq]) || rows.some((r) => same(r, e))) break; }
    const more = page.events.slice(from);
    return {
      rows: more.map((e, i) => ({ ...e, seq: rows.length + i + 1 })),
      ids: Object.fromEntries(more.flatMap((e, i) => (page.toolIds?.[e.seq] ? [[rows.length + i + 1, page.toolIds[e.seq]]] : []))),
    };
  }
}

module.exports = { Reported, WRITTEN_MS };
