'use strict';
// A transcript tail shaped like one Claude Code writes, for the ccQueue tests
// (ccqueue-phantom.test.js, routes-ccqueue-feed.test.js): prompts, tool calls
// and results, a skill body (`isMeta`), notification echoes, and the
// queue-operation records as Claude Code 2.1.322 writes them: content on
// enqueue, remove, popAll; none on dequeue; reason, commandUuid and deliveryId
// on remove (fixtures/transcripts/README.md has the real ones).
//
// Claude Code's `dequeue` takes the first item of the HIGHEST priority, not the
// head of the line: a typed message or a peer's message (`next`) before a
// background task's notification (`later`). The rounds below are built that way.

const fs = require('node:fs');

/** @param o.sid the session id stamped on every record; o.t0 the first record's time (ms) */
function tail({ sid = '00000000-0000-4000-8000-0000000000c1', t0 = Date.parse('2026-12-01T10:00:00.000Z'), step = 37 } = {}) {
  const out = [];
  let ms = t0;
  let n = 0;
  const id = () => `00000000-0000-4000-8000-${String(++n).padStart(12, '0')}`;
  const ts = () => new Date(ms += step).toISOString();
  const base = () => ({ parentUuid: id(), isSidechain: false, userType: 'external', cwd: '/work/app', sessionId: sid, version: '2.1.322', gitBranch: 'main' });
  const t = {
    lines: out,
    prompt(text) { out.push({ ...base(), type: 'user', message: { role: 'user', content: text }, uuid: id(), timestamp: ts() }); return t; },
    toolRound(bytes = 3000) {
      const tu = `toolu_${String(n).padStart(24, '0')}`;
      out.push({
        ...base(), type: 'assistant', requestId: `req_${n}`, uuid: id(), timestamp: ts(),
        message: { model: 'claude-opus-5-5', id: `msg_${n}`, type: 'message', role: 'assistant', content: [{ type: 'tool_use', id: tu, name: 'Bash', input: { command: 'npm test', run_in_background: true } }], stop_reason: null, usage: { input_tokens: 4, output_tokens: 90 } },
      });
      out.push({ ...base(), type: 'user', uuid: id(), timestamp: ts(), message: { role: 'user', content: [{ tool_use_id: tu, type: 'tool_result', content: 'ok '.repeat(Math.ceil(bytes / 3)), is_error: false }] } });
      return t;
    },
    skillBody() { out.push({ ...base(), type: 'user', isMeta: true, sourceToolUseID: 'toolu_skill', uuid: id(), timestamp: ts(), message: { role: 'user', content: [{ type: 'text', text: 'Base directory for this skill: /work/skills/x' }] } }); return t; },
    echo(text) { out.push({ ...base(), type: 'user', origin: { kind: 'task-notification' }, promptSource: 'system', uuid: id(), timestamp: ts(), message: { role: 'user', content: text } }); return t; },
    raw(o) { out.push(o); return t; },
    enqueue(content, extra = {}) { out.push({ type: 'queue-operation', operation: 'enqueue', timestamp: ts(), sessionId: sid, content, ...extra }); return t; },
    dequeue() { out.push({ type: 'queue-operation', operation: 'dequeue', timestamp: ts(), sessionId: sid }); return t; },
    remove(content, reason) {
      out.push({ type: 'queue-operation', operation: 'remove', timestamp: ts(), sessionId: sid, content, reason, commandUuid: id(), deliveryId: id() });
      return t;
    },
    popAll(content) { out.push({ type: 'queue-operation', operation: 'popAll', timestamp: ts(), sessionId: sid, content }); return t; },
    at() { return ms; },
  };
  return t;
}

const note = (k) => `<task-notification>\n<task-id>b${k}</task-id>\n<tool-use-id>toolu_${k}</tool-use-id>\n<output-file>/tmp/work/out-${k}</output-file>\n<status>completed</status>\n<summary>Background command "npm test" completed (exit code 0)</summary>\n</task-notification>`;
const peer = (k) => `<cross-session-message from="build-${k}">\nthe build for round ${k} is green\n</cross-session-message>`;

/**
 * A busy lead's turn, repeated: a background task's notification and a peer's
 * message queue up together; the turn ends and Claude Code takes the PEER's;
 * the notification is then absorbed into the running turn by name. Claude
 * Code's queue is empty after every round.
 */
function busyRounds(t, rounds, from = 0) {
  for (let k = from; k < from + rounds; k++) {
    t.toolRound().enqueue(note(k)).enqueue(peer(k)).dequeue().echo(peer(k)).toolRound(800).remove(note(k), 'absorbed_mid_turn');
  }
  return t;
}

/** A typed message behind a queued notification: the turn ends and the TYPED one is taken first. */
function typedAheadRound(t, k, typed) {
  return t.toolRound().enqueue(note(`t${k}`)).enqueue(typed).dequeue().prompt(typed).toolRound(500).remove(note(`t${k}`), 'absorbed_mid_turn');
}

/** Writes the tail as JSONL; returns its size in bytes. */
function write(file, t) {
  const body = t.lines.map((r) => JSON.stringify(r)).join('\n') + '\n';
  fs.writeFileSync(file, body);
  return Buffer.byteLength(body);
}

/** The byte offset just past line [i] (0-based) of the written tail. */
function offsetAfter(t, i) {
  let off = 0;
  for (let k = 0; k <= i; k++) off += Buffer.byteLength(JSON.stringify(t.lines[k])) + 1;
  return off;
}

module.exports = { tail, note, peer, busyRounds, typedAheadRound, write, offsetAfter };
