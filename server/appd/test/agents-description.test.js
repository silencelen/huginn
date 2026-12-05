'use strict';
// The agent's own short description, on each row of GET /agents.
//
// Claude Code records it in the meta file beside the agent's transcript
// (`{"agentType":"general-purpose","description":"Auth smoke test",…}`), and the
// stream strip's chips say it instead of "general-purpose · a5d71968". What
// reaches the wire is therefore one clean line of bounded length, or null —
// never a raw string out of a file on disk: a chip is drawn in a single row,
// and a newline, a bidi override or three hundred characters in it break that
// row for every client at once.
//
// NOTE node:assert's argument order is (actual, expected, message).

const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const agents = require('../lib/agents');

const NOW = 1_800_000_000;

/**
 * A scratch agents dir: one transcript per id, and beside it the meta file
 * given — an object (written as JSON), a string (written VERBATIM, so it can
 * be garbage), or undefined for no meta file at all.
 */
function stage(metas) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'agents-desc-'));
  for (const [id, meta] of Object.entries(metas)) {
    const file = path.join(dir, `agent-${id}.jsonl`);
    fs.writeFileSync(file, `${JSON.stringify({ type: 'user', message: { role: 'user', content: 'do the thing' } })}\n`);
    if (meta !== undefined) {
      fs.writeFileSync(file.replace(/\.jsonl$/, '.meta.json'), typeof meta === 'string' ? meta : JSON.stringify(meta));
    }
    const at = new Date((NOW - 10) * 1000);
    fs.utimesSync(file, at, at);
  }
  return dir;
}

/** The row GET /agents?all=1 would send for one agent. */
function rowFor(meta) {
  const dir = stage({ a1b2c3d4e5f60718: meta });
  try {
    agents.resetAgentCaches();
    const rows = agents.listAgents(dir, NOW, fs, 200, { all: true });
    assert.equal(rows.length, 1, 'the one staged agent is listed');
    return rows[0];
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
}

/** Every code point a chip must never carry: controls, bidi, zero-width, separators, tags. */
const FORBIDDEN = /[\u0000-\u001f\u007f-\u009f\u061c\u200b-\u200f\u2028-\u202e\u2060-\u206f\ufeff]|[\u{e0000}-\u{e007f}]/u;

test('a recorded description rides on the row, trimmed', () => {
  const row = rowFor({ agentType: 'general-purpose', description: '  Auth smoke test  ', spawnDepth: 1 });
  assert.strictEqual(row.description, 'Auth smoke test');
  assert.strictEqual(row.agentType, 'general-purpose', 'the type is still there beside it');
});

test('a meta with no description gives null, and the key is still on the row', () => {
  const row = rowFor({ agentType: 'workflow-subagent', spawnDepth: 1 });
  assert.ok(Object.prototype.hasOwnProperty.call(row, 'description'), 'one shape for every row');
  assert.strictEqual(row.description, null);
});

test('a description that is not a string is null, never coerced', () => {
  for (const description of [42, true, ['Auth smoke test'], { text: 'Auth smoke test' }, null]) {
    assert.strictEqual(rowFor({ agentType: 'general-purpose', description }).description, null,
      `description ${JSON.stringify(description)}`);
  }
});

test('a garbage meta file, or none at all, is null and not a crash', () => {
  assert.strictEqual(rowFor('{"description": "Auth smo').description, null, 'truncated JSON');
  assert.strictEqual(rowFor('not json at all').description, null);
  assert.strictEqual(rowFor('"just a string"').description, null, 'JSON, but not an object');
  assert.strictEqual(rowFor('[{"description":"in an array"}]').description, null, 'an array is not a meta');
  assert.strictEqual(rowFor(undefined).description, null, 'no meta file: the orphan case');
});

test('an empty or blank description is null, so a chip falls back to type and id', () => {
  assert.strictEqual(rowFor({ description: '' }).description, null);
  assert.strictEqual(rowFor({ description: ' \t\n ' }).description, null);
  // Nothing but characters that are removed: blank once cleaned.
  assert.strictEqual(rowFor({ description: '\u202e\u200b\u0000\u2066' }).description, null);
});

test('a 300-character description is cut to at most 120, and says it was cut', () => {
  const long = `Review the release ${'and keep reviewing it '.repeat(14)}`.slice(0, 300);
  assert.equal(long.length, 300);
  const d = rowFor({ description: long }).description;
  assert.ok([...d].length <= 120, `${[...d].length} characters`);
  assert.ok(d.endsWith('…'), d);
  assert.ok(d.startsWith('Review the release and keep'), d);
  assert.ok(!/\s…$/.test(d), 'no space left dangling before the ellipsis');
});

test('the cut never splits a character in two', () => {
  const d = rowFor({ description: '\u{1F600}'.repeat(300) }).description;
  assert.ok([...d].length <= 120, `${[...d].length} characters`);
  assert.ok(!/[\ud800-\udbff](?![\udc00-\udfff])|(?:[^\ud800-\udbff]|^)[\udc00-\udfff]/.test(d), 'no lone surrogate');
});

test('control and bidi characters are removed; line breaks and tabs become one space', () => {
  const raw = 'Fix\u0000 the\u001b[31m build\u202e\u2066 now\n\n\tplease\u200b!\u{e0041}';
  const d = rowFor({ description: raw }).description;
  assert.ok(!FORBIDDEN.test(d), `still carries a forbidden character: ${JSON.stringify(d)}`);
  assert.strictEqual(d, 'Fix the[31m build now please!');
});

test('a description that is all one word past the cap is still cut', () => {
  const d = rowFor({ description: 'x'.repeat(400) }).description;
  assert.strictEqual([...d].length, 120);
  assert.ok(d.endsWith('…'));
});
