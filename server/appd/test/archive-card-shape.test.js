'use strict';
// D13 review d, item 1: the archive card's resume command must keep the shape the
// apps accept, or the apps offer no copy of it.
//
// The apps copy or show a row's `resumeCommand` only when it matches
// ArchiveRules.RESUME_SHAPE (mobile/core .../ui/ArchiveRules.kt): `claude --resume
// <uuid>`, optionally after `cd '<dir>' && `, the folder quoted the way archive.js
// quoted it (any character but a quote or a control, or `'\''`), and NOTHING after
// the uuid. The regex is read from the Kotlin source here, so this test follows the
// client if it changes.
//
// Fix d made archive.js quote the folder with session-names singleQuote, which
// writes a `\` OUTSIDE the quotes as `\\`; the client's own ArchiveTest still lists
// `cd 'C:\Users\me' && claude --resume <id>` as "the daemon's own command". And
// since a9a3265f the card's command ends ` --name <tmux name>` on every Claude Code
// that takes the flag, which the shape never accepts.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const archive = require('../lib/archive');

const KT = path.join(__dirname, '..', '..', '..', 'mobile', 'core', 'src', 'commonMain', 'kotlin', 'com', 'silencelen',
  'huginn', 'ui', 'ArchiveRules.kt');
const ID = '0123abcd-0000-4000-8000-00000000abcd';

/** The client's RESUME_SHAPE, as Kotlin's `Regex.matches` reads it (the whole string). */
function clientShape() {
  const src = fs.readFileSync(KT, 'utf8');
  const m = /RESUME_SHAPE = Regex\(\s*"""([\s\S]*?)"""\s*\+\s*"""([\s\S]*?)""",?\s*\)/.exec(src);
  assert.ok(m, 'setup: RESUME_SHAPE found in ArchiveRules.kt');
  return new RegExp(`^(?:${m[1]}${m[2]})$`);
}

test('control: a folder holding a quote, no name: the apps offer the card command', () => {
  const shape = clientShape();
  const cmd = archive.resumeCommand(ID, "/tmp/it's here", null);
  assert.ok(shape.test(cmd), cmd);
});

test('this diff: a folder holding a backslash, no name: the apps must still offer the card command', () => {
  const shape = clientShape();
  const cmd = archive.resumeCommand(ID, 'C:\\Users\\me', null);
  assert.ok(shape.test(cmd), `the apps refuse the card command the daemon now writes: ${cmd}`);
});

test('pre-existing since a9a3265f: a card with a launch name (every card on a Claude Code that takes --name)', () => {
  const shape = clientShape();
  for (const [dir, name] of [[null, 'main'], ['/root/projects/app', 'main'], ['/root/projects/app', 'api/lead']]) {
    const cmd = archive.resumeCommand(ID, dir, name);
    assert.ok(shape.test(cmd), `the apps refuse the card command the daemon writes: ${cmd}`);
  }
});

// The shape copied from ArchiveRules.RESUME_SHAPE (mobile/core/src/commonMain/kotlin/com/silencelen/huginn/ui/
// ArchiveRules.kt), so a change on either side is noticed; apps already installed keep this one.
const COPIED_SHAPE = new RegExp('^(?:' + "(?:cd '(?:[^'\\u0000-\\u001f\\u007f-\\u009f]|'\\\\'')*' && )?claude --resume " +
  '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}' + ')$');

test('the card keeps the apps\' shape for ordinary, spaced, quoted and backslashed folders, with or without a launch name', () => {
  for (const dir of [null, '/root/projects/app', '/root/my projects/app', "/tmp/it's here", 'C:\\Users\\me', "C:\\it's\\x y"]) {
    for (const name of [null, 'main', 'api/lead']) {
      const cmd = archive.resumeCommand(ID, dir, name);
      assert.ok(COPIED_SHAPE.test(cmd), cmd);
      assert.ok(!/--name/.test(cmd), cmd);
    }
  }
  assert.equal(archive.resumeCommand(ID, 'C:\\Users\\me'), `cd 'C:\\Users\\me' && claude --resume ${ID}`);
});
