'use strict';
// Deleting or rewording ONE message a person queued, without changing when
// anything is delivered (a person's message is still typed at once).
//
// Two of the three places a message can wait are handled here; the third, a
// chat's pending queue, is lib/chatqueue.js `removePending` / `editPending`.
//
//   editCcQueue   Claude Code's OWN input queue (lib/ccqueue.js). It cannot be
//                 edited in place, only through the pane, the way a person does
//                 it: Up pulls EVERY typed queued message back into the input
//                 (one `popAll` record each, verified on 2.1.322), the input is
//                 cleared without Escape (Escape interrupts the running turn),
//                 and the survivors are typed back one message at a time, in
//                 their order, with the new text in the target's place. The
//                 popAll records are the truth about what was popped — never the
//                 list read before Up, which the turn may have changed since.
//   editHeld      appd's own send queue (an entry held behind a dialog, a
//                 question or a draft): removed or replaced in place.
//
// Pure apart from the injected `io`, so the pane script runs against a fake
// pane and transcript in test/queueedit.test.js; huginn-appd.js wires the same
// names to tmux and the transcript, and runs it as ONE send-queue job, so it is
// serialized with every other send and honours the modal, question and draft
// holds (pumpQueue, `midTurn`).

const typing = require('./typing');
const { isSystemText, planRetype, pairText } = require('./ccqueue');

const DEFAULTS = {
  popWaitMs: 3000,      // how long Up has to produce its popAll records
  popQuietMs: 300,      // no further popAll for this long: they are all in
  pollMs: 50,
  paintWaitMs: 1000,    // for the popped text to show in the input
  keyBeatMs: 60,        // between a key and the look at what it did
  confirmMs: 150,       // a bare input is read twice, this far apart
  enqueueWaitMs: 1000,  // for the retyped messages' enqueue records
};

/**
 * How much longer than the pop wait (popWaitMs, counted from Up) an edit waits
 * for the popAll record of a message the prompt shows after Up, before it takes
 * that line for a recall of the prompt history. The line alone decides nothing:
 * Claude Code can draw what Up pulled back before it writes the records, and a
 * recall writes none, while the newest history entry is often the very message
 * a stale list still shows (the person's last send). Transcript writes can lag
 * by seconds under disk stalls, and a longer wait only slows the rare
 * stale-item answer. A record later than this is taken as never coming: the
 * edit answers `gone`, and the late record then leaves the queue uncertain
 * (test/queueedit-gone.test.js (c)).
 */
const LATE_POP_EXTRA_MS = 3000;

const answer = (ok, result, extra = {}) => ({ ok, result, ...extra });

/** Is the input bare — a composer drawn, no dialog, nothing in it but the placeholder? */
function inputBare(lines) {
  if (!lines) return false;
  if (typing.paneBlocks(typing.paneReadyForInput(lines).why)) return false;
  const holds = typing.composerText(lines, { dropGhost: true });
  if (holds === null) return false;
  return !typing.jobHold({ composerHolds: holds });
}

/** The input box's text, when the box is drawn and no dialog is up; else null (as inputBare reads it). */
function boxText(lines) {
  if (!lines) return null;
  if (typing.paneBlocks(typing.paneReadyForInput(lines).why)) return null;
  return typing.composerText(lines, { dropGhost: true });
}

/** Does this text start Claude Code's shell mode when typed into an empty box? */
const startsShell = (text) => /^!/.test(typing.sendable(String(text || '')));

/**
 * @param io  {sameSession, queue, departed, alias, remember, capture, keys, mark,
 *             opsSince, emptied, sendText, sleep, log} — see test/queueedit.test.js
 *             ioFor; `emptied(mark)` (optional) tells the queue tracker Up found
 *             Claude Code's queue empty (QueueTracker.emptied)
 * @param req {targetId, action: 'delete'|'edit', newText}
 * @returns {{ok: boolean, result: string, error?: string, unsent?: string[]}}
 */
/**
 * What can be answered from the queue alone, before anything is pressed: an
 * uncertain queue, an id not in it (delivered or unknown), a system item, a
 * message that could not be typed back as text. The route asks this first, so
 * a refusal is not held behind a dialog the way the job is; the job asks again
 * on the state it finds when it runs. Null: go ahead.
 */
function precheck(io, req = {}) {
  return checkTarget(io, req).answer || null;
}

function checkTarget(io, { targetId, action, newText = null } = {}) {
  const no = (result, extra) => ({ answer: answer(false, result, extra) });
  let act = action;
  if (act === 'edit' && (typeof newText !== 'string' || !newText.trim())) act = 'delete';
  if (act !== 'delete' && act !== 'edit') return no('unknown', { error: 'no such action' });
  const pre = io.queue();
  if (!pre || !pre.certain) return no('unknown', { error: 'Claude Code\'s queue cannot be read with certainty right now' });
  let target = pre.items.find((i) => i.id === targetId) || null;
  if (!target && typeof io.alias === 'function') {
    // An id from before an earlier edit retyped it (and so gave it a new one).
    const was = io.alias(targetId);
    if (was != null) target = pre.items.find((i) => !i.system && i.text === was) || null;
  }
  if (!target) {
    const how = typeof io.departed === 'function' ? io.departed(targetId) : null;
    return how === 'delivered' ? no('already_delivered') : no('unknown', { error: 'that message is not in Claude Code\'s queue' });
  }
  if (target.system) return no('not_editable', { error: 'Claude Code queued this itself; it is not a message of yours' });
  const typedPre = pre.items.filter((i) => !i.system);
  const survivorsPre = typedPre.filter((i) => i !== target).map((i) => i.text);
  if (act === 'edit') survivorsPre.push(newText);
  if (survivorsPre.some(startsShell)) {
    return no('not_editable', { error: 'a message here starts with "!", and typing it back would put the prompt into shell mode' });
  }
  return { target, typedPre, act, items: pre.items };
}

/**
 * The popped messages an edit hands back as `unsent`: never the target of a
 * delete (the person wanted it gone; one copy, so a twin stays), an edit's
 * target in its original words (the edit did not happen).
 */
function handBack(texts, act, target) {
  const lost = texts.slice();
  if (act === 'delete' && lost.includes(target.text)) lost.splice(lost.indexOf(target.text), 1);
  return lost;
}

/** The popAll contents written after `mark`, in order. */
function popsSince(io, mark) {
  return (io.opsSince(mark) || []).filter((r) => r && r.operation === 'popAll' && typeof r.content === 'string')
    .map((r) => r.content);
}

/**
 * The messages queued before Up that the box shows: Up pulled them back and
 * their records are late. Compared line by line, a typed message exactly, a
 * system one hop-chain-blind (pairText); each line without the spaces around
 * it, as the box indents the lines after its first. A box that shows one is no
 * recall.
 */
function showsQueued(box, items) {
  const lines = box.split('\n').map((l) => l.trim()).filter(Boolean);
  const exact = new Set(lines);
  const blind = new Set(lines.map(pairText));
  return (items || []).filter((i) => {
    const text = String(i && i.text != null ? i.text : '');
    const own = text.split('\n').map((l) => l.trim()).filter(Boolean);
    if (i.system) return pairText(box) === pairText(text) || own.some((l) => blind.has(pairText(l)));
    return box === text || own.some((l) => exact.has(l));
  });
}

async function editCcQueue(io, req = {}, options = {}) {
  const o = { ...DEFAULTS, ...options };
  const log = typeof io.log === 'function' ? io.log : () => { };
  // ---- the check, before anything is pressed --------------------------------
  const c = checkTarget(io, req);
  if (c.answer) return c.answer;
  const { target, typedPre, act, items } = c;
  const newText = act === 'edit' ? req.newText : null;
  if ((await io.sameSession()) !== true) {
    return answer(false, 'unknown', { error: 'the session is not the one this edit was asked for' });
  }
  const look = await io.capture();
  if (!inputBare(look)) {
    return answer(false, 'busy', { error: 'the prompt is not empty, or a dialog is open' });
  }
  const mark = io.mark();
  if (mark == null) return answer(false, 'unknown', { error: 'the transcript cannot be read' });

  // ---- Up, and what it popped -------------------------------------------------
  if (!(await io.keys('Up'))) return answer(false, 'unknown', { error: 'the key could not be sent' });
  const upAt = Date.now();
  const popped = await waitForPops(io, mark, typedPre.length, o);
  if (!popped.length) {
    // No pop. Up recalls the prompt history when nothing typed is queued, but a
    // dialog that took Up, a UI that has not drawn it yet, or a pop whose record
    // is late, is just as quiet. Only the prompt, bare before Up and now holding
    // a line, with no pop since, is evidence; and `gone` needs the clear (run as
    // it always was: no key added, moved or removed) to succeed, and still no pop
    // popQuietMs later. A line that is one of the messages queued before Up is a
    // pop whose record is late, or a history entry with the same words: its
    // record decides, waited for (a read) after the clear, until popWaitMs +
    // LATE_POP_EXTRA_MS after Up.
    const box = boxText(await io.capture());
    const shown = box === null ? [] : showsQueued(box, items);
    const holdsLine = !popsSince(io, mark).length && box !== null && typing.jobHold({ composerHolds: box });
    log(holdsLine ? `no pop, and the prompt holds a line${shown.length ? ' that was queued' : ''}: clearing it`
      : 'no pop, and Up recalled nothing in the prompt');
    const cleared = await clearInput(io, 20, o);
    let late = popsSince(io, mark);
    if (!late.length && shown.length) {
      const left = upAt + o.popWaitMs + LATE_POP_EXTRA_MS - Date.now();
      late = await waitForPops(io, mark, Infinity, { ...o, popWaitMs: Math.max(0, left) });
    }
    const recalled = holdsLine && !late.length;
    if (recalled && cleared === true) {
      if (o.popQuietMs) await io.sleep(o.popQuietMs);   // a record that is only slow has landed by now
      late = popsSince(io, mark);
      if (!late.length) {
        // No key from here on. Nothing typed was queued at Up: the session's
        // tracker lets go of the typed messages it still listed from before the
        // mark, so the answer's queue no longer offers a message that is gone.
        // `gone` only when it did: a tracker that refuses (the session writes
        // another transcript now) cannot vouch for the queue. An io with no
        // tracker at all (a unit harness) answers from the pane.
        let confirmed = typeof io.emptied !== 'function';
        if (!confirmed) {
          try { confirmed = io.emptied(mark) === true; } catch (e) { log(`the queue tracker could not be corrected: ${e.message}`); }
        }
        if (confirmed) return answer(false, 'gone', { error: 'This message isn\'t queued any more' });
        const lost = handBack(shown.filter((i) => !i.system).map((i) => i.text), act, target);
        log('the queue tracker could not confirm the queue after Up');
        return answer(false, 'unknown', {
          error: `the queue could not be confirmed after Up (the session may have started a new transcript), so whether this message is still queued is not known${
            lost.length ? ': the messages the prompt showed were cleared, and are listed here to send again' : ''}`,
          ...(lost.length ? { unsent: lost } : {}),
        });
      }
    }
    // A pop whose record came late: never gone. What the clear removed is handed
    // back, but not the target of a delete (the person wanted it gone); the
    // target of an edit in its original words, since the edit did not happen.
    const typedLate = late.filter((t) => !isSystemText(t));
    if (typedLate.length) {
      log(`${typedLate.length} queued message(s) came back into the prompt late`);
      const lost = handBack(typedLate, act, target);
      if (cleared !== true) {
        // The clear gave up (or the session changed) part-way: what it erased is offered all the same.
        return answer(false, 'unknown', {
          error: lost.length
            ? 'your queued messages came back into the prompt after the edit had stopped waiting for them, and the prompt would not clear: part may still be in the prompt, so they are listed here to send again'
            : 'this message came back into the prompt after the edit had stopped waiting for it, and the prompt would not clear: part may still be in the prompt',
          ...(lost.length ? { unsent: lost } : {}),
        });
      }
      if (!lost.length) {
        return answer(false, 'unknown', {
          error: 'this message came back into the prompt after the edit had stopped waiting for it, and was cleared with it: it is no longer queued',
        });
      }
      return answer(false, 'unknown', {
        error: 'your queued messages came back into the prompt after the edit had stopped waiting for them, and were cleared with it: they are listed here to send again',
        unsent: lost,
      });
    }
    const notKnown = 'whether this message is still queued is not known';
    const why = late.length ? `after Up Claude Code pulled back a message of its own, so ${notKnown}`
      : cleared === 'session' ? `the session changed during the edit, so ${notKnown}`
        : box === null ? (cleared === false
          ? `after Up the prompt could not be seen (a dialog, or a prompt too tall to show) and would not clear: an earlier prompt may still be in it, and ${notKnown}`
          : `after Up the prompt could not be seen (a dialog, or no screen), so ${notKnown}`)
          : recalled ? `Up recalled an earlier prompt, which could not be cleared: it may still be in the prompt, and ${notKnown}`
            : cleared === false ? `Up showed nothing in the prompt, and it would not clear: an earlier prompt may still be in it, and ${notKnown}`
              : `Up showed nothing in the prompt, so ${notKnown}`;
    log(`not shown to be gone: ${why}`);
    return answer(false, 'unknown', { error: why });
  }
  const typedPopped = popped.filter((t) => !isSystemText(t));
  if (typedPopped.length !== popped.length) log('Up popped a system item; it is not typed back');
  const plan = planRetype(typedPopped, { targetText: target.text, action: act, newText });

  // ---- clear the input, and prove it ---------------------------------------
  await waitForPaint(io, o);
  const lineCount = typedPopped.reduce((n, t) => n + t.split('\n').length, 0);
  const cleared = await clearInput(io, lineCount, o);
  if (cleared === 'session') return answer(false, 'unknown', { error: 'the session changed during the edit; nothing was typed' });
  if (cleared !== true) {
    log('the prompt would not clear; nothing typed back');
    return answer(false, 'unknown', {
      error: 'your queued messages were pulled into the prompt and it would not clear: they are there now, unsent',
    });
  }

  // ---- type the survivors back, one message each ------------------------------
  const aliases = [];
  const claimed = new Set();
  for (const t of plan.retype) {
    const old = typedPre.find((i) => i.text === t && !claimed.has(i) && i !== target);
    if (old) { claimed.add(old); aliases.push([old.id, t]); }
  }
  const after = io.mark();
  for (let k = 0; k < plan.retype.length; k++) {
    let t = plan.retype[k];
    // Raced in after the check: typed as text, never as a shell command.
    if (startsShell(t)) { log('a queued message starting with "!" is typed back behind a space'); t = ` ${t}`; }
    if ((await io.sameSession()) !== true) {
      return answer(false, 'unknown', { error: 'the session changed during the edit', unsent: plan.retype.slice(k) });
    }
    let r;
    try { r = await io.sendText(t); } catch (e) { r = { ok: false, message: e.message }; }
    if (!r || !r.ok) {
      return answer(false, 'unknown', { error: (r && r.message) || 'a message could not be typed back', unsent: plan.retype.slice(k) });
    }
    if (r.held || r.submitted === false) {
      return answer(false, 'unknown', {
        error: 'a dialog opened while your messages were typed back: one is in the prompt, unsent',
        unsent: plan.retype.slice(k + 1),
      });
    }
  }
  if (typeof io.remember === 'function' && aliases.length) io.remember(aliases);
  if (after != null && plan.retype.length) await waitForEnqueues(io, after, plan.retype.length, o);
  if (!plan.found) return answer(false, 'already_delivered');
  return answer(true, act === 'delete' ? 'deleted' : 'edited');
}

/** The popAll contents written after `mark`, once they have all arrived (bounded). */
async function waitForPops(io, mark, expected, o) {
  const start = Date.now();
  let count = -1;
  let changedAt = start;
  let pops = [];
  for (;;) {
    pops = (io.opsSince(mark) || []).filter((r) => r && r.operation === 'popAll' && typeof r.content === 'string')
      .map((r) => r.content);
    const now = Date.now();
    if (pops.length !== count) { count = pops.length; changedAt = now; }
    if (count > 0 && (count >= expected || now - changedAt >= o.popQuietMs)) return pops;
    if (now - start >= o.popWaitMs) return pops;
    await io.sleep(o.pollMs);
  }
}

async function waitForPaint(io, o) {
  const start = Date.now();
  while (Date.now() - start < o.paintWaitMs) {
    if (!inputBare(await io.capture())) return;
    await io.sleep(o.pollMs);
  }
}

/**
 * C-u clears the line the cursor is on; BSpace then joins it to the line
 * before; repeat until the pane shows a bare input, read twice. Never Escape.
 * @returns true | 'session' | false
 */
async function clearInput(io, lines, o) {
  const rounds = Math.min(2000, Math.max(4, lines * 2 + 8));
  for (let i = 0; i < rounds; i++) {
    if ((await io.sameSession()) !== true) return 'session';
    await io.keys('C-u');
    if (o.keyBeatMs) await io.sleep(o.keyBeatMs);
    if (inputBare(await io.capture())) {
      if (o.confirmMs) await io.sleep(o.confirmMs);
      if (inputBare(await io.capture())) return true;
      continue;
    }
    if ((await io.sameSession()) !== true) return 'session';
    await io.keys('BSpace');
    if (o.keyBeatMs) await io.sleep(o.keyBeatMs);
  }
  return false;
}

async function waitForEnqueues(io, mark, n, o) {
  const start = Date.now();
  while (Date.now() - start < o.enqueueWaitMs) {
    const got = (io.opsSince(mark) || []).filter((r) => r && r.operation === 'enqueue').length;
    if (got >= n) return;
    await io.sleep(o.pollMs);
  }
}

/**
 * A message still in appd's own send queue: removed or replaced in place.
 *
 * Only a person's text, waiting and not yet typed, is theirs to change: a job,
 * one of appd's own lines, a wrap-up phrase, a shell command or a message
 * already typed into the box behind a dialog is `not_editable`. One being typed
 * right now (`inFlight`) or typed earlier (`delivered`, the ids the pump
 * handed to the pane) is `already_delivered`. Anything else is not this
 * queue's: `{handled: false}`, and the caller looks in Claude Code's.
 *
 * @param q  the session's send queue ({entries, inFlight, blockedBy}) or null
 */
function editHeld(q, id, { action, newText = null } = {}, { delivered = null } = {}) {
  if (!q) return { handled: false };
  if (q.inFlight && q.inFlight.id === id) return { handled: true, ok: false, result: 'already_delivered' };
  const at = Array.isArray(q.entries) ? q.entries.findIndex((e) => e.id === id) : -1;
  if (at === -1) {
    if (delivered && delivered.has(id)) return { handled: true, ok: false, result: 'already_delivered' };
    return { handled: false };
  }
  const e = q.entries[at];
  if (typeof e.run === 'function' || e.automated || e.submit === false || e.shell || e.bareCaret || e.typedInBox) {
    return { handled: true, ok: false, result: 'not_editable', error: 'only a message you sent, not yet typed, can be changed here' };
  }
  const del = action === 'delete' || (action === 'edit' && (typeof newText !== 'string' || !newText.trim()));
  if (del) {
    q.entries.splice(at, 1);
    if (!q.entries.length) q.blockedBy = null;
    e.settle({ delivered: false, dropped: 'deleted', result: { ok: false, code: 410, message: 'deleted before it was typed' } });
    return { handled: true, ok: true, result: 'deleted', entry: e };
  }
  if (action !== 'edit') return { handled: true, ok: false, result: 'unknown', error: 'no such action' };
  // The pump would refuse it at delivery (typing.submitRefusal) and the message
  // would be gone; refused here instead, with the original still queued.
  if (startsShell(newText)) {
    return { handled: true, ok: false, result: 'not_editable', error: 'a message that starts with "!" would run as a shell command' };
  }
  e.text = newText;
  return { handled: true, ok: true, result: 'edited', entry: e };
}

module.exports = { editCcQueue, precheck, editHeld, inputBare, DEFAULTS };
