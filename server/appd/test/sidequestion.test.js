'use strict';
// lib/sidequestion.js: Claude Code's /btw overlay read off the pane, and the
// Dismiss that closes it — over screens captured from Claude Code 2.1.322
// (test/fixtures/btw, both TUI modes) and look-alikes built to fool it.

const { test } = require('node:test');
const assert = require('node:assert');
const { sideQuestion, dismissSide, forgetIfGone, boldAt, overlayUp, guardedEscape } = require('../lib/sidequestion');
const { stripAnsi } = require('../lib/pane');
const { screen } = require('./btw-screens');

const plainOf = (rows) => rows.map((l) => stripAnsi(l));

// --- S2: an overlay up is one side question, with what the pane shows of it

test('fullscreen, answered: the question and the visible answer', () => {
  const s = sideQuestion(screen('full-answered-100x40'));
  assert.ok(s);
  assert.strictEqual(s.question, 'what is two plus two? answer in one short sentence');
  assert.strictEqual(s.answer, 'Two plus two is four.');
  assert.strictEqual(s.answering, false);
  assert.strictEqual(s.cut, false);
  assert.match(s.id, /^btw-[0-9a-f]+$/);
});

test('fullscreen, still answering: no answer yet, and the same id it will have once answered', () => {
  const s = sideQuestion(screen('full-answering-100x40'));
  assert.ok(s);
  assert.strictEqual(s.answering, true);
  assert.strictEqual(s.answer, '');
  assert.strictEqual(s.id, sideQuestion(screen('full-answered-100x40')).id);
});

test('with history, the answer belongs to the bold question; a tall overlay is cut', () => {
  const s = sideQuestion(screen('full-history-cut-100x40'));
  assert.strictEqual(s.question, 'list the integers from 1 to 60, one per line, nothing else');
  assert.strictEqual(s.answer.split('\n')[0], '1');
  assert.strictEqual(s.answer.split('\n').at(-1), '25');
  assert.strictEqual(s.cut, true);
});

test('browsed back (shift+left): the earlier question is the bold one, and its answer is shown', () => {
  const s = sideQuestion(screen('full-browsed-100x40'));
  assert.strictEqual(s.question, 'what is two plus two? answer in one short sentence');
  assert.strictEqual(s.answer, 'Two plus two is four.');
  assert.strictEqual(s.cut, false);
  assert.notStrictEqual(s.id, sideQuestion(screen('full-history-cut-100x40')).id);
});

test('scrolled: the rows on screen, marked cut', () => {
  const s = sideQuestion(screen('full-scrolled-100x40'));
  assert.strictEqual(s.answer.split('\n')[0], '16');
  assert.strictEqual(s.cut, true);
});

test('a narrow pane: cut question rows, a wrapped footer; the id is of the row as shown, so a resize is a new one', () => {
  const s = sideQuestion(screen('full-narrow-60x30'));
  assert.ok(s);
  assert.ok(s.question.endsWith('…'));
  assert.strictEqual(s.cut, true);
  // The same overlay at 100 columns: its card's Dismiss is a 409 changed here, never an Esc.
  assert.notStrictEqual(s.id, sideQuestion(screen('full-scrolled-100x40')).id);
});

// --- the answer is cut only when its box is as tall as Claude Code lets it be

/** A fullscreen overlay of `height` rows: `earlier` (+N earlier) count, the shown questions, the answer rows. */
function overlayScreen(height, { earlier = 0, questions, answer }) {
  const rows = ['▔'.repeat(60), ''];
  if (earlier) rows.push(`    (+${earlier} earlier /btw)`);
  for (const q of questions) rows.push(`    /btw ${q}`);
  rows.push('', ...answer.map((a) => `      ${a}`), '', '    ⇧←/→ to browse · c to copy · x to clear history · Esc to close');
  return [...Array(height - rows.length).fill(''), ...rows];
}

test('over five earlier questions: the (+N earlier /btw) row is read, and counts in the id', () => {
  const qs = ['q4', 'q5', 'q6', 'q7', 'q8', 'what now'];
  const s = sideQuestion(overlayScreen(40, { earlier: 3, questions: qs, answer: ['Nothing.'] }));
  assert.ok(s, 'an overlay with a long history is still one side question');
  assert.strictEqual(s.question, 'what now');
  assert.strictEqual(s.answer, 'Nothing.');
  assert.strictEqual(s.cut, false);
  assert.notStrictEqual(s.id, sideQuestion(overlayScreen(40, { earlier: 4, questions: qs, answer: ['Nothing.'] })).id);
});

test('a 24-row pane with a long history: a short answer is whole, one as tall as its box is cut', () => {
  const qs = ['q4', 'q5', 'q6', 'q7', 'q8', 'what now'];
  // max(5, 24 - 3 - 11 - 6) = 5 answer rows; the overlay is 17 rows tall at 4.
  const whole = sideQuestion(overlayScreen(24, { earlier: 3, questions: qs, answer: ['1', '2', '3', '4'] }));
  assert.ok(whole);
  assert.strictEqual(whole.cut, false, 'all four rows of the answer are on the screen');
  const full = sideQuestion(overlayScreen(24, { earlier: 3, questions: qs, answer: ['1', '2', '3', '4', '5'] }));
  assert.strictEqual(full.cut, true);
});

test('over a running turn: the overlay is read, the story above it is not', () => {
  const s = sideQuestion(screen('full-running-100x40'));
  assert.strictEqual(s.question, 'what is the capital of France? one word');
  assert.strictEqual(s.answer, 'Paris');
  assert.strictEqual(s.cut, false);
});

test('inline TUI: markdown answer, margin off, cut question row', () => {
  const s = sideQuestion(screen('inline-answered-100x40'));
  assert.ok(s);
  assert.ok(s.question.startsWith('give three tips for naming variables'));
  assert.ok(s.question.endsWith('…'));
  assert.ok(s.answer.startsWith('- Clarity: Choose names'));
  assert.ok(s.answer.includes('\n  don\'t mix fetch'));
  assert.ok(s.answer.endsWith('active_users = [user for user in users if user.is_active]'));
  assert.strictEqual(s.cut, true);
});

test('inline TUI: answering, and a tall overlay with history', () => {
  assert.strictEqual(sideQuestion(screen('inline-answering-100x40')).answering, true);
  const s = sideQuestion(screen('inline-history-cut-100x40'));
  assert.strictEqual(s.question, 'list the integers from 1 to 70, one per line, nothing else');
  assert.strictEqual(s.answer.split('\n').at(-1), '28');
  assert.strictEqual(s.cut, true);
});

test('no styling to go by (a pane captured without escapes): still read, the last question taken', () => {
  for (const name of ['full-answered-100x40', 'full-history-cut-100x40', 'inline-answered-100x40', 'full-narrow-60x30']) {
    const s = sideQuestion(plainOf(screen(name)));
    assert.ok(s, name);
    assert.strictEqual(s.question, sideQuestion(screen(name)).question, name);
  }
});

test('a new /btw is a new id, even with the same words', () => {
  const two = sideQuestion(screen('full-history-cut-100x40'));
  const three = sideQuestion(screen('full-running-100x40'));
  assert.notStrictEqual(two.id, three.id);
});

// --- S1: no overlay up, whatever the conversation says

test('real screens with no overlay: none', () => {
  for (const name of ['full-closed-100x40', 'full-lookalike-100x40', 'full-typed-100x40', 'inline-closed-100x40']) {
    assert.strictEqual(sideQuestion(screen(name)), null, name);
    assert.strictEqual(sideQuestion(plainOf(screen(name))), null, `${name} (plain)`);
  }
});

test('the overlay itself, quoted in the conversation with the composer under it: none', () => {
  const overlay = screen('full-answered-100x40').slice(33);
  const composer = screen('full-closed-100x40').slice(34);
  const rows = [...screen('full-closed-100x40').slice(0, 40 - overlay.length - composer.length), ...overlay, ...composer];
  assert.strictEqual(rows.length, 40);
  assert.strictEqual(sideQuestion(rows), null);
});

test('the look-alike reply moved to the very bottom of the pane: none', () => {
  const look = plainOf(screen('full-lookalike-100x40'));
  const at = look.findIndex((l) => l.startsWith('● ▔'));
  assert.ok(at > 0);
  const reply = look.slice(at, at + 4);
  assert.strictEqual(sideQuestion([...look.slice(0, at), ...reply]), null);
  assert.strictEqual(sideQuestion(['', ...reply.map((l) => `    ${l.trim()}`)]), null);
});

test('one part of the frame missing or out of place: none', () => {
  const base = screen('full-answered-100x40');
  const plain = plainOf(base);
  const border = plain.findIndex((l) => l.endsWith('▔'));
  const footer = 39;
  const variants = {
    'a status line under the footer': [...base.slice(1), '  [demo] Sonnet 5.5'],
    'Esc to cancel': base.map((l, i) => (i === footer ? '    ↑/↓ to scroll · Esc to cancel' : l)),
    'a footer item that is prose': base.map((l, i) => (i === footer ? '    then press Esc to close' : l)),
    'no border row': base.map((l, i) => (i === border ? '  Some conversation text.' : l)),
    'a border row that is conversation': base.map((l, i) => (i === border ? '● ▔▔▔▔' : l)),
    'no blank row above the footer': base.map((l, i) => (i === footer - 1 ? '      more' : l)),
    'the answer at the question indent': base.map((l, i) => (plain[i] === '      Two plus two is four.' ? '    Two plus two is four.' : l)),
    'the answer one column in': base.map((l, i) => (plain[i] === '      Two plus two is four.' ? '     Two plus two is four.' : l)),
    'no blank row between question and answer': base.filter((_, i) => i !== footer - 3),
    'a footer nine rows tall': [...base.slice(0, footer), ...Array(8).fill('    x to go'), '    Esc to close'].slice(-40),
  };
  for (const [what, rows] of Object.entries(variants)) assert.strictEqual(sideQuestion(rows), null, what);
  assert.strictEqual(sideQuestion([]), null);
  assert.strictEqual(sideQuestion(Array(40).fill('')), null);
  assert.strictEqual(sideQuestion(null), null);
});

test('inline: without the echo of the typed command above it, none', () => {
  const rows = screen('inline-answered-100x40');
  const plain = plainOf(rows);
  const echo = plain.findIndex((l) => l.startsWith('❯ /btw'));
  assert.ok(echo >= 0);
  assert.strictEqual(sideQuestion(rows.map((l, i) => (i === echo ? '  Claude said this.' : l))), null);
});

test('bold is read from SGR state, not from a 1 inside a colour', () => {
  assert.strictEqual(boldAt('\u001b[38;5;1m/btw x', 0), false);
  assert.strictEqual(boldAt('\u001b[1;38;5;220m/btw x', 0), true);
  assert.strictEqual(boldAt('\u001b[1m\u001b[0m/btw x', 0), false);
  assert.strictEqual(boldAt('  \u001b]8;;https://example.net\u0007\u001b[1m/btw', 2), true);
});

// --- S3: Dismiss sends Esc only after a fresh read shows THIS overlay, once

function fakeIo(frames, { escapeOk = true } = {}) {
  const calls = [];
  let t = 0;
  let memo = null;
  let i = 0;
  return {
    calls,
    get memo() { return memo; },
    advance(ms) { t += ms; },
    io: {
      now: () => t,
      capture: async () => { calls.push('capture'); const f = frames[Math.min(i, frames.length - 1)]; i++; return f; },
      escape: async () => { calls.push('escape'); return escapeOk; },
      sleep: async (ms) => { calls.push('sleep'); t += ms; },
      recent: { get: () => memo, set: (v) => { memo = v; }, clear: () => { memo = null; } },
    },
  };
}

const UP = screen('full-answered-100x40');
const ID = sideQuestion(UP).id;

test('no overlay on the fresh read: nothing sent, 409 gone', async () => {
  for (const name of ['full-closed-100x40', 'full-lookalike-100x40', 'full-typed-100x40']) {
    const f = fakeIo([screen(name)]);
    const r = await dismissSide(f.io, ID);
    assert.strictEqual(r.status, 409, name);
    assert.strictEqual(r.body.reason, 'gone', name);
    assert.deepStrictEqual(f.calls, ['capture'], name);
  }
});

test('a different overlay up: nothing sent, 409 changed with the one that is up', async () => {
  const f = fakeIo([screen('full-running-100x40')]);
  const r = await dismissSide(f.io, ID);
  assert.strictEqual(r.status, 409);
  assert.strictEqual(r.body.reason, 'changed');
  assert.strictEqual(r.body.side.question, 'what is the capital of France? one word');
  assert.deepStrictEqual(f.calls, ['capture']);
});

test('this overlay up: one Esc, right after the read, and closed when the pane shows it gone', async () => {
  const f = fakeIo([UP, UP, screen('full-closed-100x40')]);
  const r = await dismissSide(f.io, ID, { settleMs: 1000, stepMs: 100 });
  assert.deepStrictEqual(r, { status: 200, body: { ok: true, sent: true, closed: true } });
  assert.deepStrictEqual(f.calls.slice(0, 2), ['capture', 'escape']);
  assert.strictEqual(f.calls.filter((c) => c === 'escape').length, 1);
  assert.strictEqual(f.memo, null);
});

test('the pane does not close: one Esc only; no later Dismiss sends another until the pane changes', async () => {
  // The same overlay, repainted (the answer row redrawn in another colour): the
  // TUI's loop ran after the Esc, so it has read it.
  const repainted = UP.map((l) => l.replace('Two plus two is four.', '\u001b[2mTwo plus two is four.\u001b[0m'));
  assert.strictEqual(sideQuestion(repainted).id, ID);
  const f = fakeIo([UP, UP, UP, UP, UP, UP, repainted]); // the 7th read is the first changed one
  const first = await dismissSide(f.io, ID, { settleMs: 300, stepMs: 100 });
  assert.deepStrictEqual(first.body, { ok: true, sent: true, closed: false });
  const second = await dismissSide(f.io, ID, { settleMs: 300, stepMs: 100 });
  assert.strictEqual(second.status, 409);
  assert.strictEqual(second.body.reason, 'pending');
  f.advance(60 * 60_000);
  const late = await dismissSide(f.io, ID, { settleMs: 300, stepMs: 100 });
  assert.strictEqual(late.body.reason, 'pending', 'an hour later, the same unchanged pane: still no second Esc');
  assert.strictEqual(f.calls.filter((c) => c === 'escape').length, 1);
  const third = await dismissSide(f.io, ID, { settleMs: 300, stepMs: 100 });
  assert.strictEqual(third.status, 200, JSON.stringify(third.body));
  assert.strictEqual(f.calls.filter((c) => c === 'escape').length, 2);
});

test('the check inside tmux holds the key: 409 moved, no memo', async () => {
  const f = fakeIo([UP]);
  f.io.escape = async () => { f.calls.push('escape'); return 'held'; };
  const r = await dismissSide(f.io, ID);
  assert.strictEqual(r.status, 409);
  assert.strictEqual(r.body.reason, 'moved');
  assert.strictEqual(f.memo, null);
});

test('an unreadable pane sends nothing; a key tmux refused is said so', async () => {
  const f = fakeIo([null]);
  assert.deepStrictEqual(await dismissSide(f.io, ID), { unreadable: true });
  assert.deepStrictEqual(f.calls, ['capture']);
  const g = fakeIo([UP], { escapeOk: false });
  const r = await dismissSide(g.io, ID);
  assert.strictEqual(r.status, 503);
  assert.strictEqual(g.memo, null);
});

test('only a read that shows the overlay gone ends the memo; a torn, empty or failed one does not', () => {
  const memo = () => ({ id: ID, shot: 'x', at: 1 });
  const memos = new Map([['closed', memo()], ['up', memo()], ['torn', memo()], ['blank', memo()], ['failed', memo()]]);
  forgetIfGone(memos, 'closed', screen('full-closed-100x40'));
  forgetIfGone(memos, 'up', UP);
  forgetIfGone(memos, 'torn', UP.map((l, i) => (i === UP.length - 1 ? '' : l)));
  forgetIfGone(memos, 'blank', Array(40).fill(''));
  forgetIfGone(memos, 'failed', null);
  assert.deepStrictEqual([...memos.keys()], ['up', 'torn', 'blank', 'failed']);
});

// --- a footer wrapped by a very narrow pane (the daemon allows down to 20 columns)



/** The longest footer, wrapped on word boundaries the way the TUI wraps it at `width` columns, indent 4. */
function wrappedFooter(width, text = '⇧←/→ to browse · c to copy · f to fork · x to clear history · Esc to close') {
  const rows = [];
  let cur = '';
  for (const w of text.split(' ')) {
    if (cur && 4 + cur.length + 1 + w.length > width) { rows.push(cur); cur = w; } else cur = cur ? `${cur} ${w}` : w;
  }
  rows.push(cur);
  return rows.map((r) => `    ${r}`);
}

test('a footer wrapped onto 4+ rows at 20, 24 and 30 columns is still an overlay up (never read as busy)', () => {
  for (const width of [20, 24, 30]) {
    const foot = wrappedFooter(width);
    assert.ok(foot.length >= (width < 30 ? 4 : 3), `${width} columns wrap onto ${foot.length} rows`);
    const rows = ['▔'.repeat(width), '', '    /btw why', '', '      because', '', ...foot];
    assert.strictEqual(overlayUp(rows), true, `${width} columns, ${foot.length} footer rows`);
    assert.ok(guardedEscape('%1', rows), `${width} columns: the guarded Esc can be built`);
  }
});

test('the guarded Esc requires the pane out of copy mode inside tmux', () => {
  const argv = guardedEscape('%1', screen('full-answered-100x40'));
  assert.ok(argv[4].startsWith('#{&&:#{==:#{pane_in_mode},0},'));
});
