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
//                 every clear key on a fresh look at the pane (clearInput),
//                 and the survivors are typed back one message at a time, in
//                 their order, with the new text in the target's place, each
//                 into a prompt seen bare just before. The popAll records are
//                 the truth about what was popped — never the list read before
//                 Up, which the turn may have changed since.
//   editHeld      appd's own send queue (an entry held behind a dialog, a
//                 question or a draft): removed or replaced in place.
//
// Pure apart from the injected `io`, so the pane script runs against a fake
// pane and transcript in test/queueedit.test.js; huginn-appd.js wires the same
// names to tmux and the transcript, and runs it as ONE send-queue job, so it is
// serialized with every other send and honours the modal, question and draft
// holds (pumpQueue, `midTurn`).

const typing = require('./typing');
const { isSystemText, isEnvelope, planRetype, pairText } = require('./ccqueue');

const DEFAULTS = {
  popWaitMs: 3000,      // how long Up has to produce its popAll records
  popQuietMs: 300,      // no further popAll for this long: they are all in
  pollMs: 50,
  paintWaitMs: 1000,    // for the popped text to show in the input; for a bare prompt before a retype
  keyBeatMs: 60,        // between a key and the look at what it did
  // For a clear key to show on screen; none, and the UI is not taking keys. The
  // allowance for pane lag is the paste path's confirm window at its longest
  // (huginn-appd.js sendTextToPane: SUBMIT_CONFIRM_MS + the paste's paint lag,
  // which PASTE_SETTLE_MS bounds).
  keyEffectMs: typing.SUBMIT_CONFIRM_MS + typing.PASTE_SETTLE_MS,
  confirmMs: 150,       // a bare input is read twice, this far apart
  // For the retyped messages' enqueue records, as late as a popAll record may be
  // (popWaitMs + LATE_POP_EXTRA_MS): the queue is said to be changing until they
  // are in, and a message whose record is not in looks delivered after that.
  enqueueWaitMs: 6000,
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

/** Does the box hold text (not bare, not the placeholder)? */
const holdsText = (box) => box !== null && typing.jobHold({ composerHolds: box });

/**
 * The fewest rows a box shows when Claude Code has scrolled it: a prompt too
 * tall for the box is drawn from the cursor (its end) up, about seven rows, so
 * only a piece of it is on screen (lib/typing.js "THE BOX SCROLLS").
 */
const SCROLLED_MIN_ROWS = 4;

/**
 * What Up drew is taken from a look that reads the SAME on two looks at least
 * this far apart: longer than two frames of Claude Code's renderer, so a recall
 * drawn in two frames is read whole.
 */
const STABLE_MS = 40;

/** The shortest piece of a message that tells it apart (lib/typing.js boxExplainedBy, pasteProbe). */
const SHOWN_PIECE = 32;

/**
 * A `[Pasted text …]` marker, in the squashed spelling (lib/typing.js
 * PASTED_MARKER_RE, which it does not export).
 */
const PASTED_MARKER_RE = /\[Pastedtext(?:#\d+)?(?:\+\d+\w+)?\]/i;

/**
 * Can the edit account for what the box holds? `text` is what it is clearing:
 * what Up pulled back (the popAll records), or the line Up recalled. The box
 * holds that, or what clearing it from the end leaves, compared in the
 * spelling two copies of a prompt compare in (lib/typing.js promptSpelling: no
 * whitespace, since the box wraps and indents its rows): a front part of it;
 * or a piece of it on several rows or SHOWN_PIECE long, the box scrolled to
 * its end. A `[Pasted text …]` marker (typing.boxIsOurs) only with `markers`:
 * when the first look after Up showed one, so it is what Up pulled back and
 * not somebody's paste. Anything else in the box is somebody's words: never
 * pressed into.
 */
function accounts(box, text, markers = false) {
  const shown = typing.promptSpelling(box);
  const all = typing.promptSpelling(text);
  if (all.startsWith(shown)) return true;
  if ((box.split('\n').length >= SCROLLED_MIN_ROWS || shown.length >= SHOWN_PIECE) && all.includes(shown)) return true;
  return markers && typing.boxIsOurs(box, text);
}

const NOT_KNOWN = 'whether this message is still queued is not known';

/** Does this text start Claude Code's shell mode when typed into an empty box? */
const startsShell = (text) => /^!/.test(typing.sendable(String(text || '')));

/**
 * @param io  {sameSession, queue, departed, alias, remember, capture, keys, mark,
 *             opsSince, emptied, since, renamed, sendText, sleep, log} — see
 *             test/queueedit.test.js ioFor; `emptied(mark)` (optional) tells the
 *             queue tracker Up found Claude Code's queue empty
 *             (QueueTracker.emptied); `since` and `renamed` (optional) are the
 *             tracker's, and tell which message is which once they have been
 *             typed back: with them `alias` and `remember`, which go by the
 *             words, are not asked; `prompts(mark)` (optional) is what became a
 *             prompt since; `sendText(text,
 *             {requireBare})` refuses, untyped, unless the prompt is bare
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
  // An id from before an earlier edit retyped it (and so gave it a new one) is one of its `ids`. By
  // the words it had it is known only where nothing tells which message is which: another one may
  // say the same, and be changed or deleted in its place.
  let target = pre.items.find((i) => i.id === targetId) || pre.items.find((i) => (i.ids || []).includes(targetId)) || null;
  if (!target && typeof io.renamed !== 'function' && typeof io.alias === 'function') {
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

/** Does `shown` (a spelling) hold `msg` (a spelling) whole, or a piece of it SHOWN_PIECE long? */
function sharesPiece(shown, msg) {
  if (!msg || !shown) return false;
  if (msg.length < SHOWN_PIECE) return shown.includes(msg);
  const pieces = new Set();
  for (let k = 0; k + SHOWN_PIECE <= shown.length; k++) pieces.add(shown.slice(k, k + SHOWN_PIECE));
  for (let k = 0; k + SHOWN_PIECE <= msg.length; k++) { if (pieces.has(msg.slice(k, k + SHOWN_PIECE))) return true; }
  return false;
}

/**
 * The messages queued before Up that the box shows: Up pulled them back and
 * their records are late. A typed message in the spelling two copies of a
 * prompt compare in, the rows joined (the box wraps a long line over several):
 * all of it, or a piece SHOWN_PIECE long. A system one line by line,
 * hop-chain-blind (pairText).
 */
function showsQueued(box, items) {
  const shown = typing.promptSpelling(box);
  const lines = box.split('\n').map((l) => l.trim()).filter(Boolean);
  const blind = new Set(lines.map(pairText));
  return (items || []).filter((i) => {
    const text = String(i && i.text != null ? i.text : '');
    if (i.system) {
      const own = text.split('\n').map((l) => l.trim()).filter(Boolean);
      return pairText(box) === pairText(text) || own.some((l) => blind.has(pairText(l)));
    }
    return sharesPiece(shown, typing.promptSpelling(text));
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
  const seen = { first: undefined };   // the first look after Up that shows the box with text in it
  let popped = await waitForPops(io, mark, items.filter((i) => !i.system || !isEnvelope(i.text)).length, o, seen, upAt);
  if (!popped.length) {
    // No pop record. Up recalls the prompt history when nothing typed is
    // queued, but a dialog that took Up, a UI that has not drawn it yet, or a
    // pop whose record is late, is just as quiet. Decided BEFORE any key: a
    // dialog or a screen that does not read, and a prompt still bare, press
    // nothing and prove nothing. A line in the prompt, with typed messages
    // listed before Up, waits the whole bound (a read, no key: popWaitMs +
    // LATE_POP_EXTRA_MS after Up) for pop records, and so does a record that
    // came after the pop wait. A record: Up popped, and the edit goes on as
    // any popped edit does, so nothing is lost. None: the line is a recall,
    // and only the one the first look after Up showed (clearRecalled). The
    // screen, too, gets the whole bound to settle on what Up drew (a starved
    // UI can draw it late): reads only, and a box that never settles in that
    // time answers `unknown` with nothing pressed.
    const bound = upAt + o.popWaitMs + LATE_POP_EXTRA_MS;
    let box = await lookAfterUp(io, seen, upAt, o);
    while (box !== null && !popsSince(io, mark).length && Date.now() < bound
      && (seen.first === undefined || (holdsText(box) && typedPre.length))) {
      await io.sleep(o.pollMs);
      box = await lookAfterUp(io, seen, upAt, o);
    }
    if (popsSince(io, mark).length) {
      popped = await waitForPops(io, mark, Infinity, { ...o, popWaitMs: Math.max(0, bound - Date.now()) });
    }
    const holdsLine = holdsText(box);
    if (!popped.length) {
      if (holdsLine && typeof seen.first === 'string') {
        return clearRecalled(io, { recall: seen.first, shown: showsQueued(seen.first, items), mark, act, target, log }, o);
      }
      const why = holdsLine
        ? (seen.first === null
          ? `Up showed nothing in the prompt at first, and what it shows now came after (somebody's words, or a late screen), so nothing was pressed: ${NOT_KNOWN}`
          : `the prompt did not settle on what Up drew in it, so nothing was pressed: ${NOT_KNOWN}`)
        : box === null
          ? `after Up the prompt could not be seen (a dialog, or a prompt too tall to show), so nothing was pressed: an earlier prompt may still be in it, and ${NOT_KNOWN}`
          : `Up showed nothing in the prompt, so ${NOT_KNOWN}`;
      log(`no pop, nothing pressed, not shown to be gone: ${why}`);
      return answer(false, 'unknown', { error: why });
    }
    log(`${popped.length} pop record(s) came after the pop wait: the edit goes on with them`);
  }
  // Up pulls back what a person typed. What only looks like the harness's is markup of theirs, and is
  // typed back; what names another as its writer never goes in as their words, and is handed back.
  const typedPopped = popped.filter((t) => !isEnvelope(t));
  const others = popped.filter(isEnvelope);
  if (others.length) log('Up popped a system item; it is not typed back');
  // The tracker knows which of them the target is. By its words alone it is the first that says them.
  const out = asTexts(io, mark, 'popped', typedPopped);
  const plan = out ? planRetype(out, { targetId: target.id, action: act, newText })
    : planRetype(typedPopped, { targetText: target.text, action: act, newText });

  // ---- clear the input, and prove it ---------------------------------------
  await waitForPaint(io, o, seen);
  const markers = typeof seen.first === 'string' && PASTED_MARKER_RE.test(typing.promptSpelling(seen.first));
  const lineCount = popped.reduce((n, t) => n + t.split('\n').length, 0);
  const clear = await clearInput(io, { text: popped.join('\n'), lines: lineCount, mark, pops: popped.length, markers }, o);
  if (!clear.done) return poppedStop(io, clear, { mark, act, target, log });

  // ---- type the survivors back, one message each ------------------------------
  const aliases = [];
  const claimed = new Set();
  for (const t of plan.retype) {
    const old = typedPre.find((i) => i.text === t && !claimed.has(i) && i !== target);
    if (old) { claimed.add(old); aliases.push([old.id, t]); }
  }
  const after = io.mark();
  const { typed, stopped } = await typeBack(io, plan.retype, o, log);
  if (!stopped && typeof io.remember === 'function' && aliases.length) io.remember(aliases);
  const texts = plan.retype.slice(0, typed);
  const wentIn = after != null && typed && (out || !stopped) ? await waitForEnqueues(io, after, texts, o) : [];
  if (after != null && out) {
    const from = plan.found && act === 'delete' ? out.filter((i) => i.id !== target.id) : out;
    const back = io.since(after);
    if (back) io.renamed(knownAgain(from, texts, back.typed, wentIn));
  }
  if (stopped) return { ...stopped, ...(others.length && { unsent: [...others, ...(stopped.unsent || [])] }) };
  const unsent = others.length ? { unsent: others } : {};
  if (!plan.found) return answer(false, 'already_delivered', unsent);
  return answer(true, act === 'delete' ? 'deleted' : 'edited', unsent);
}

/** The messages typed into the bare prompt one by one: how many were (`typed`), and the answer when that `stopped` before the last. */
async function typeBack(io, texts, o, log) {
  for (let k = 0; k < texts.length; k++) {
    const stop = (error, unsent = texts.slice(k)) => ({ typed: k, stopped: answer(false, 'unknown', { error, unsent }) });
    let t = texts[k];
    // Raced in after the check: typed as text, never as a shell command.
    if (startsShell(t)) { log('a queued message starting with "!" is typed back behind a space'); t = ` ${t}`; }
    // Each message only into a prompt seen bare just before, with no other wait
    // between the look and the paste: a dialog, or words somebody typed between
    // two retyped messages, stop the retype.
    const ready = await bareForRetype(io, o);
    if (ready === 'session') return stop('the session changed during the edit');
    if (ready !== true) {
      log('the prompt was not bare before a retyped message: nothing more typed');
      return stop('a dialog opened, or the prompt held words, before your messages were all typed back: the ones not typed back are listed here to send again');
    }
    let r;
    try { r = await io.sendText(t, { requireBare: true }); } catch (e) { r = { ok: false, message: e.message }; }
    if (!r || !r.ok) return stop((r && r.message) || 'a message could not be typed back');
    if (r.held || r.submitted === false) return stop('a dialog opened while your messages were typed back: one is in the prompt, unsent', texts.slice(k + 1));
  }
  return { typed: texts.length, stopped: null };
}

/** The tracker's items for what was `how` since `mark`, when they say what `texts` do, one for one; else null. */
function asTexts(io, mark, how, texts) {
  if (typeof io.since !== 'function' || typeof io.renamed !== 'function') return null;
  const got = io.since(mark);
  return got && got[how].length === texts.length && got[how].every((i, k) => i.text === texts[k]) ? got[how] : null;
}

/** Is [s] in [all], and only once? */
const once = (all, s) => all.includes(s) && all.indexOf(s) === all.lastIndexOf(s);

/**
 * Which message is which after they were typed back: [the one that was popped, the one that is queued now].
 * `texts` is what was typed for each of `from`, and `queued` what was queued since, both in order. One that
 * went straight in as the next prompt (`wentIn`: the turn had ended) is not among them. Where their numbers
 * differ still (one of two that say the same went in, somebody typed one of their own) only a message that is
 * the only one with its words is known again: nobody's words may get into another.
 */
function knownAgain(from, texts, queued, wentIn = []) {
  const said = texts.map(typing.promptSpelling);
  const gone = wentIn.map(typing.promptSpelling);
  const still = said.flatMap((s, k) => (gone.includes(s) && once(said, s) ? [] : [k]));
  const was = still.map((k) => said[k]);
  const back = queued.filter((i) => !i.system || was.includes(typing.promptSpelling(i.text)));
  const now = back.map((i) => typing.promptSpelling(i.text));
  const inStep = was.length === now.length && !gone.some((s) => was.includes(s));
  const at = (k) => (inStep ? k : once(was, was[k]) && once(now, was[k]) ? now.indexOf(was[k]) : -1);
  return still.flatMap((item, k) => (at(k) >= 0 && now[at(k)] === was[k] ? [[from[item], back[at(k)]]] : []));
}

/**
 * The popped path's answer when the clear stopped. Nothing pressed: what Up
 * pulled back is in the prompt as it was, said so, and offered nowhere else
 * (never sent twice). After a key: part may be gone, so everything popped and
 * not typed back is handed back (handBack).
 */
function poppedStop(io, { stop, pressed }, { mark, act, target, log }) {
  if (!pressed) {
    const why = {
      session: 'the session changed during the edit, after Up had pulled your queued messages into the prompt: nothing was cleared or typed',
      dialog: 'a dialog opened after Up pulled your queued messages into the prompt, so nothing was cleared: they are in the prompt now, unsent',
      words: 'after Up pulled your queued messages into the prompt, it showed something the edit had not put there, so nothing was cleared: they are in the prompt now, unsent',
      undrawn: 'Up pulled your queued messages back, but the prompt had not shown them yet, so nothing was cleared: they are in the prompt now, unsent',
      record: 'more queued messages came back into the prompt than the edit had seen, so nothing was cleared: they are in the prompt now, unsent',
    }[stop] || `the edit stopped before the prompt was cleared, so nothing was cleared: your queued messages are in the prompt now, unsent`;
    log(`nothing pressed (${stop}), nothing typed back`);
    return answer(false, 'unknown', { error: why });
  }
  const lost = handBack(popsSince(io, mark), act, target);
  const how = {
    session: 'the session changed while the prompt was being cleared',
    dialog: 'a dialog opened while the prompt was being cleared',
    words: 'the prompt showed something the edit had not put there while it was being cleared',
    record: 'more queued messages came back into the prompt while it was being cleared',
    stalled: 'the screen stopped answering the keys while the prompt was being cleared',
    rounds: 'the prompt would not clear',
  }[stop] || 'the prompt could not be cleared';
  log(`the clear stopped after ${pressed} key(s) (${stop}): nothing typed back`);
  return answer(false, 'unknown', {
    error: `${how}, so the edit stopped: part of your queued messages may still be in the prompt${lost.length ? ', and they are listed here to send again' : ''}`,
    ...(lost.length ? { unsent: lost } : {}),
  });
}

/** Before a retyped message: the same session, and the prompt bare on a fresh look (waited for, read only). */
async function bareForRetype(io, o) {
  const start = Date.now();
  for (;;) {
    if ((await io.sameSession()) !== true) return 'session';
    if (inputBare(await io.capture())) return true;
    if (Date.now() - start >= o.paintWaitMs) return false;
    await io.sleep(o.pollMs);
  }
}

/**
 * The popAll contents written after `mark`, once they have all arrived
 * (bounded). With `seen`, each poll also looks at the screen until the box
 * holds text that reads the same on two looks STABLE_MS apart (seen.first,
 * what Up drew), or is still bare once the paint wait after Up is over
 * (seen.first = null: Up drew nothing). A screen that is slow to draw is
 * waited for; only the paint wait, never the key beat, says it drew nothing.
 */
async function waitForPops(io, mark, expected, o, seen = null, upAt = 0) {
  const start = Date.now();
  let count = -1;
  let changedAt = start;
  let pops = [];
  for (;;) {
    pops = (io.opsSince(mark) || []).filter((r) => r && r.operation === 'popAll' && typeof r.content === 'string')
      .map((r) => r.content);
    if (seen && seen.first === undefined) await lookAfterUp(io, seen, upAt, o);
    const now = Date.now();
    if (pops.length !== count) { count = pops.length; changedAt = now; }
    if (count > 0 && (count >= expected || now - changedAt >= o.popQuietMs)) return pops;
    if (now - start >= o.popWaitMs) return pops;
    await io.sleep(o.pollMs);
  }
}

/** One look after Up, read as waitForPops reads it, deciding seen.first while it is undecided. Returns the box. */
async function lookAfterUp(io, seen, upAt, o) {
  const at = Date.now();
  const box = boxText(await io.capture());
  if (seen.first !== undefined) return box;
  if (!holdsText(box)) {
    seen.last = undefined;
    if (box !== null && at - upAt >= o.paintWaitMs) seen.first = null;
  } else if (box !== seen.last) {
    seen.last = box;
    seen.lastAt = at;
  } else if (at - seen.lastAt >= STABLE_MS) {
    seen.first = box;
  }
  return box;
}

async function waitForPaint(io, o, seen) {
  const start = Date.now();
  while (Date.now() - start < o.paintWaitMs) {
    const lines = await io.capture();
    if (!inputBare(lines)) {
      const box = boxText(lines);
      if (seen.first === undefined && holdsText(box)) seen.first = box;
      return;
    }
    await io.sleep(o.pollMs);
  }
}

/**
 * Up recalled a line of history into the empty prompt, which it does only when
 * nothing typed is queued. `recall` is the box as the first look after Up drew
 * it: the clear starts only on a box that is EXACTLY that (anything added since
 * is somebody's), and goes on only on what clearing it leaves. `gone` needs the
 * clear to succeed, still no pop popQuietMs later, and the session's queue
 * tracker to let go of the typed messages it listed from before the mark.
 */
async function clearRecalled(io, { recall, shown, mark, act, target, log }, o) {
  log(`no pop, and the prompt holds a line${shown.length ? ' that was queued' : ''}: clearing it`);
  const clear = await clearInput(io, { text: recall, lines: 20, mark, pops: 0, first: recall }, o);
  let late = popsSince(io, mark);
  if (clear.done && !late.length) {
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
      const lost = handBack(shown.map((i) => i.text).filter((t) => !isEnvelope(t)), act, target);
      log('the queue tracker could not confirm the queue after Up');
      return answer(false, 'unknown', {
        error: `the queue could not be confirmed after Up (the session may have started a new transcript), so ${NOT_KNOWN}${
          lost.length ? ': the messages the prompt showed were cleared, and are listed here to send again' : ''}`,
        ...(lost.length ? { unsent: lost } : {}),
      });
    }
  }
  // A pop whose record came later still (past the wait for it, or for a line
  // that was not on the list read before Up): never gone. Nothing pressed: it
  // is in the prompt as it was. Else what the clear removed is handed back, but
  // not the target of a delete (the person wanted it gone); the target of an
  // edit in its original words, since the edit did not happen.
  const typedLate = late.filter((t) => !isEnvelope(t));
  if (typedLate.length) {
    log(`${typedLate.length} queued message(s) came back into the prompt late`);
    if (!clear.pressed) {
      return answer(false, 'unknown', {
        error: 'your queued messages came back into the prompt after the edit had stopped waiting for them, and nothing was cleared: they are in the prompt now, unsent',
      });
    }
    const lost = handBack(typedLate, act, target);
    if (!clear.done) {
      // The clear stopped (or the session changed) part-way: what it erased is offered all the same.
      return answer(false, 'unknown', {
        error: lost.length
          ? 'your queued messages came back into the prompt after the edit had stopped waiting for them, and the edit stopped before the prompt was clear: part may still be in the prompt, so they are listed here to send again'
          : 'this message came back into the prompt after the edit had stopped waiting for it, and the edit stopped before the prompt was clear: part may still be in the prompt',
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
  const before = {
    dialog: 'a dialog opened',
    words: 'the prompt then showed words the edit had not put there',
    undrawn: 'the prompt then no longer showed it',
  }[clear.stop] || 'the prompt changed';
  const why = late.length ? `after Up Claude Code pulled back a message of its own, so ${NOT_KNOWN}`
    : clear.stop === 'session' ? `the session changed during the edit, so ${NOT_KNOWN}`
      : !clear.pressed ? `Up recalled an earlier prompt, and ${before}, so nothing was pressed: ${NOT_KNOWN}`
        : clear.stop === 'dialog'
          ? `Up recalled an earlier prompt, and the edit stopped clearing it at a dialog: it may still be in the prompt, and ${NOT_KNOWN}`
          : `Up recalled an earlier prompt, which could not be cleared${clear.stop === 'stalled' ? ' (the screen stopped answering the keys)' : ''}: it may still be in the prompt, and ${NOT_KNOWN}`;
  log(`not shown to be gone: ${why}`);
  return answer(false, 'unknown', { error: why });
}

/**
 * C-u clears the line the cursor is on; BSpace then joins it to the line
 * before; repeat until the pane shows a bare input, read twice. Never Escape.
 *
 * ⚠ EVERY KEY ON A FRESH LOOK. The pop records are read first; then the
 * session and the screen, and nothing but the key follows that look. The key
 * goes only into the input box itself (no dialog, a screen that reads) and no
 * popAll record past the `pops` the clear knows of. Before the first key the
 * box must be EXACTLY `first` when there is one (a recall: anything added is
 * somebody's), else hold what the clear can account for (`accounts`); after a
 * key, what clearing `text` from the end leaves.
 *
 * ⚠ AND THE SCREEN MUST ANSWER EACH KEY. A key that should change the box and
 * does not within keyEffectMs (a UI that holds the keys and draws nothing)
 * stops the clear: more keys would land later, blind, on whatever is there
 * then. A C-u on an empty last line changes nothing, and is not waited on.
 *
 * @returns {{done: true, pressed}|{done: false, stop, pressed}}: stop is
 *   'session', 'dialog' (or a screen that does not read), 'words' (text it
 *   cannot account for), 'undrawn' (bare before any key: the box never showed
 *   what the clear is for), 'record', 'stalled', or 'rounds' (it would not
 *   clear)
 */
async function clearInput(io, { text, lines, mark, pops, markers = false, first = null }, o) {
  const rounds = Math.min(2000, Math.max(4, lines * 2 + 8));
  let pressed = 0;
  const stop = (why) => ({ done: false, stop: why, pressed });
  for (let i = 0; i < rounds; i++) {
    for (const key of ['C-u', 'BSpace']) {
      const more = popsSince(io, mark).length > pops;
      if ((await io.sameSession()) !== true) return stop('session');
      const box = boxText(await io.capture());
      if (box !== null && !holdsText(box)) {
        if (!pressed) return stop('undrawn');
        if (o.confirmMs) await io.sleep(o.confirmMs);
        if (inputBare(await io.capture())) return { done: true, pressed };
        break;   // not bare after all: the round starts again with C-u, on a fresh look
      }
      if (box === null) return stop('dialog');
      if (more) return stop('record');
      if (!pressed && first !== null ? box !== first : !accounts(box, text, markers)) return stop('words');
      await io.keys(key);
      pressed++;
      if (key === 'BSpace' || box.split('\n').pop() !== '') {
        if (!(await answered(io, box, o))) return stop('stalled');
      } else if (o.keyBeatMs) await io.sleep(o.keyBeatMs);
    }
  }
  return stop('rounds');
}

/** Did the screen answer a key: does the box differ from `before`, the look it was pressed on? Read only, bounded. */
async function answered(io, before, o) {
  const start = Date.now();
  if (o.keyBeatMs) await io.sleep(o.keyBeatMs);
  for (;;) {
    if (boxText(await io.capture()) !== before) return true;
    if (Date.now() - start >= o.keyEffectMs) return false;
    await io.sleep(o.pollMs);
  }
}

/**
 * Until each of [texts], typed back since `mark`, is in the queue again by its record, or went straight in
 * as the next prompt (that has no record in the queue; `io.prompts`). Not what a background task or somebody
 * else queues meanwhile. As many messages as were typed will do as well, when no more come for a moment:
 * then Claude Code spells one of them another way. Gives those that went straight in.
 */
async function waitForEnqueues(io, mark, texts, o) {
  const start = Date.now();
  let count = -1;
  let changedAt = start;
  for (;;) {
    const queued = (io.opsSince(mark) || []).filter((r) => r && r.operation === 'enqueue' && typeof r.content === 'string').map((r) => r.content);
    const wentIn = typeof io.prompts === 'function' ? among(texts, io.prompts(mark)).got : [];
    if (!among(among(texts, queued).not, wentIn).not.length) return wentIn;
    const now = Date.now();
    const typed = queued.filter((t) => !isSystemText(t)).length + wentIn.length;
    if (typed !== count) { count = typed; changedAt = now; }
    if (now - start >= o.enqueueWaitMs || (typed >= texts.length && now - changedAt >= o.popQuietMs)) return wentIn;
    await io.sleep(o.pollMs);
  }
}

/** Those of [texts] that are in [said], where each counts once, and those that are not. */
function among(texts, said) {
  const left = said.map(typing.promptSpelling);
  const out = { got: [], not: [] };
  for (const t of texts) {
    const at = left.indexOf(typing.promptSpelling(t));
    if (at >= 0) left.splice(at, 1);
    out[at >= 0 ? 'got' : 'not'].push(t);
  }
  return out;
}

/** A person's text that waits, not yet typed, is theirs to change: no job, no line of appd's own, wrap-up phrase or shell command, none that is in the box behind a dialog. */
const canChange = (e) => !(typeof e.run === 'function' || e.automated || e.submit === false || e.shell || e.bareCaret || e.typedInBox);

const HELD_MAX = 500;
const HELD_TEXT = 4_000;
const HELD_LEAST = 200;
const HELD_ALL = 64_000;
/**
 * How many files a message names (`[Attached image at …]`). ⚠ Each ends at the next `]`, and where there is none any more no
 * other is looked for: a pattern would go through the rest of a long text again from every opening in it. Counted once.
 */
const counted = new WeakMap();
function attachments(e) {
  const known = counted.get(e);
  if (known && known.text === e.text) return known.n;
  const start = /\[Attached (?:image|file) at /g;
  let n = 0;
  while (start.exec(e.text)) {
    const end = e.text.indexOf(']', start.lastIndex);
    if (end < 0) break;
    if (end === start.lastIndex) continue;
    n++;
    start.lastIndex = end + 1;
  }
  counted.set(e, { text: e.text, n });
  return n;
}

/**
 * One message that waits, as the apps are told of it; of its text no more than `room`. `kept: false`: a restart of the daemon
 * loses it. Of one that is not sent by itself any more (`unsure`), `why`, and `inBox` where it stands in the session's box unsent.
 */
function heldItem(e, room = Infinity) {
  let text = e.text;
  if (text.length > room) text = text.slice(0, /[\uD800-\uDBFF]/.test(text[room - 1]) ? room - 1 : room);
  return {
    id: e.id, text, textLength: e.text.length, ...(text.length < e.text.length ? { textCut: true } : {}),
    sentAt: e.at, attachments: attachments(e),
    ...(e.unsure ? { canChange: false, unsure: true, ...(e.why ? { why: e.why } : {}), ...(e.inBox ? { inBox: true } : {}) } : { canChange: canChange(e) }),
    ...(e.kept === false && (e.waits || e.waited) ? { kept: false } : {}),
  };
}

/**
 * The messages somebody sent that wait in appd's own queue, in their order: {held, heldMore?}. Each has the `id` a change goes by,
 * the same for as long as it waits. A long text is cut (`textCut`; heldOne has all of it), and the more there are the shorter, but
 * none is left out before HELD_MAX of them. Appd's own lines and jobs are not messages somebody sent, and what the Screen tab types
 * is no message. One that has waited and is being typed now stands first, `typing`, until that is done. Before all of them stand
 * those of which nobody knows whether they went (`unsure`, lib/heldsends.js): they do not wait, and can only be taken back.
 */
function heldList(q, unsure = []) {
  const waiting = ((q && q.entries) || []).filter((e) => typeof e.run !== 'function' && !e.automated && e.submit !== false);
  const now = q && q.inFlight;
  const typing = now && now.waited && typeof now.run !== 'function' && !now.automated && now.submit !== false ? [now] : [];
  let left = HELD_ALL;
  const held = [...unsure, ...typing, ...waiting].slice(0, HELD_MAX).map((e) => {
    const it = heldItem(e, Math.max(HELD_LEAST, Math.min(HELD_TEXT, left)));
    left -= it.text.length;
    return e === now ? { ...it, canChange: false, typing: true } : it;
  });
  const more = unsure.length + typing.length + waiting.length - held.length;
  return { held, ...(more ? { heldMore: more } : {}) };
}

/** One of them with all of its text, or null. */
function heldOne(q, id, unsure = []) {
  const e = [...unsure, ...((q && q.entries) || [])].find((x) => x.id === id && typeof x.run !== 'function' && !x.automated && x.submit !== false);
  return e ? heldItem(e) : null;
}

const IN_BOX = 'This message stands in the session\'s message box and was not sent. Send it or clear it there, in the Screen tab.';
const UNSEEN = 'This message may stand in the session\'s message box, which cannot be seen now, so it was not taken back. '
  + 'Answer or close what is open in the session, in the Screen tab, then take it back.';
/** Two spellings of one text: an app may write the end of a row as its own system does. */
const rows = (t) => t.replace(/\r\n?/g, '\n');

const TAKEN = { result: 'unknown', reason: 'taken-back', error: 'This message was already taken back. It is not waiting any more.' };

/**
 * A message still in appd's own send queue: removed or replaced in place.
 *
 * Only what canChange says; the rest is `not_editable`. One being typed
 * right now (`inFlight`) or typed earlier (`delivered`, the ids the pump
 * handed to the pane) is `already_delivered`. One taken back before (`taken`)
 * is `unknown`, the word every client knows, with `reason: taken-back`. Anything
 * else is not this queue's: `{handled: false}`, and the caller looks in Claude Code's.
 *
 * What is taken back comes with its `text`, as it stood last: nobody else has it from then on. `was`, where a change says
 * it, is the text that was changed: if that is not what stands there any more, somebody else was quicker (`changed`, with it).
 *
 * @param q  the session's send queue ({entries, inFlight, blockedBy}) or null
 */
function editHeld(q, id, { action, newText = null, was = null } = {}, { delivered = null, taken = null, unsure = [] } = {}) {
  if (taken && taken.has(id)) return { handled: true, ok: false, ...TAKEN };
  const lost = unsure.find((m) => m.id === id);
  // ⚠ Given back while it stands there, it would be sent with the next Enter all the same.
  if (lost && lost.inBox) return { handled: true, ok: false, result: 'not_editable', error: IN_BOX };
  // Nor where that cannot be seen: with the box it would come up again, and go with the next one. `told`: nothing else looks out for it.
  if (lost && action === 'delete' && lost.told && lost.typing && lost.boxUnseen) return { handled: true, ok: false, result: 'not_editable', error: UNSEEN };
  if (lost && action === 'delete') return { handled: true, ok: true, result: 'deleted', text: lost.text, unsure: true };
  if (lost) {
    return { handled: true, ok: false, result: 'not_editable', error: lost.why && !lost.typing ? `${lost.why} Take it back to send it again.`
      : 'It is not known whether this message arrived. Look at the session, and take it back to send it again.' };
  }
  if (q && q.inFlight && q.inFlight.id === id) return { handled: true, ok: false, result: 'already_delivered' };
  // No queue is one that ran empty: what went is known all the same.
  const at = q && Array.isArray(q.entries) ? q.entries.findIndex((e) => e.id === id) : -1;
  if (at === -1) {
    if (delivered && delivered.has(id)) return { handled: true, ok: false, result: 'already_delivered' };
    return { handled: false };
  }
  const e = q.entries[at];
  if (!canChange(e)) {
    return { handled: true, ok: false, result: 'not_editable', error: 'only a message you sent, not yet typed, can be changed here' };
  }
  const del = action === 'delete' || (action === 'edit' && (typeof newText !== 'string' || !newText.trim()));
  if (!del && typeof was === 'string' && rows(was) !== rows(e.text)) {
    return { handled: true, ok: false, result: 'changed', text: e.text, error: 'This message was changed on another device in the meantime.' };
  }
  if (del) {
    q.entries.splice(at, 1);
    if (!q.entries.length) q.blockedBy = null;
    e.settle({ delivered: false, dropped: 'deleted', result: { ok: false, code: 410, message: 'deleted before it was typed' } });
    return { handled: true, ok: true, result: 'deleted', text: e.text, entry: e };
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

module.exports = { editCcQueue, precheck, editHeld, heldList, heldOne, inputBare, DEFAULTS };
