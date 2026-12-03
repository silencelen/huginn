'use strict';
// The send gate and a /btw overlay.
//
// While Claude Code's side-question overlay is up, the pane has no composer:
// the overlay holds the keyboard, and its live keys are c (copy), f (fork),
// x (clear history), the arrows and Esc. A message sent from the Conversation
// tab in that moment must be HELD (or refused), never pasted and Entered into
// the overlay, where it is lost with no transcript trace and its keys act on
// the overlay. The gate's own vocabulary for "a thing on screen that swallows
// a message, held until it goes" is 'modal' (typing.paneReadyForInput `why`,
// typing.releaseDecision `blockedBy`, typing.enterRefusal `blockedBy`).
//
// Over the builder's own fixtures, captured from Claude Code 2.1.322 in both
// TUI modes: every screen sideQuestion() reads as an open overlay must read
// 'modal' to the gate; the screens it reads as none must keep their verdict.

const { test } = require('node:test');
const assert = require('node:assert');
const typing = require('../lib/typing');
const { sideQuestion } = require('../lib/sidequestion');
const { screen } = require('./btw-screens');

const OVERLAY_UP = [
  'full-answered-100x40', 'full-answering-100x40', 'full-browsed-100x40', 'full-history-cut-100x40',
  'full-narrow-60x30', 'full-running-100x40', 'full-scrolled-100x40',
  'inline-answered-100x40', 'inline-answering-100x40', 'inline-history-cut-100x40',
];
const NO_OVERLAY = ['full-closed-100x40', 'full-lookalike-100x40', 'full-typed-100x40', 'inline-closed-100x40'];

for (const name of OVERLAY_UP) {
  test(`G1 ${name}: the overlay is a modal to the send gate`, () => {
    const lines = screen(name);
    assert.ok(sideQuestion(lines), `${name}: the fixture is an open overlay`);
    const why = typing.paneReadyForInput(lines).why;
    assert.strictEqual(why, 'modal', `${name}: paneReadyForInput says '${why}', so a send is not held`);
    assert.ok(typing.paneBlocks(why), `${name}: paneBlocks`);
    // A person's message (the Conversation tab): only a dialog may hold it.
    const d = typing.releaseDecision({ idle: true, paneWhy: why });
    assert.deepStrictEqual(d, { release: false, blockedBy: 'modal' }, `${name}: released into the overlay`);
  });

  test(`G1 ${name}: the Enter after a paste is refused when the overlay is up`, () => {
    const lines = screen(name);
    // hadComposer: a composer was drawn when the paste went in, and the overlay
    // opened before the Enter (the person typed /btw at the terminal meanwhile).
    const r = typing.enterRefusal(lines, 'fix the failing test', { hadComposer: true });
    assert.ok(r && r.blockedBy === 'modal', `${name}: enterRefusal = ${JSON.stringify(r)}; the Enter goes into the overlay`);
    // And the common case: the overlay was ALREADY up when the paste went in
    // (the person read the card and typed a message), so no composer was drawn.
    const before = typing.enterRefusal(lines, 'fix the failing test', { hadComposer: typing.composerDrawn(lines) });
    assert.ok(before && before.blockedBy === 'modal', `${name}: overlay up before the paste: enterRefusal = ${JSON.stringify(before)}`);
  });
}

for (const name of NO_OVERLAY) {
  test(`G1 control ${name}: no overlay, the gate's verdict is not modal`, () => {
    const lines = screen(name);
    assert.strictEqual(sideQuestion(lines), null);
    assert.notStrictEqual(typing.paneReadyForInput(lines).why, 'modal', `${name}: over-blocking`);
  });
}

test('the inline echo of the typed /btw is no composer: no draft for the send gate or a job to wait on', () => {
  for (const name of ['inline-answered-100x40', 'inline-answering-100x40', 'inline-history-cut-100x40']) {
    assert.strictEqual(typing.composerText(screen(name)), null, name);
    assert.strictEqual(typing.composerText(screen(name), { dropGhost: true }), null, name);
    assert.strictEqual(typing.composerEmpty(screen(name)), null, name);
  }
  assert.strictEqual(typing.composerText(screen('inline-closed-100x40')), '', 'the box itself still reads');
});
