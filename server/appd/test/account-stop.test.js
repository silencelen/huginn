'use strict';
// Claude Code (2.1.339 and later) refuses a session's next request once the host is signed in to another account
// than the one the session was started with. The turn ends on a record that says so and on nothing else: no
// question on the screen, no hook. Read here off the end of a transcript, by the look that finds the last work.
//
// The record is fixtures/transcripts/account-refused.jsonl; the other texts are the program's own (2.1.355).

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { lastWorkAt, lastWorkAtAsync, accountStopAt } = require('../lib/transcript');
const { stands } = require('../lib/accountstop');
const { digest } = require('../lib/watch');
const projects = require('../lib/projects');

const REFUSED = fs.readFileSync(path.join(__dirname, 'fixtures', 'transcripts', 'account-refused.jsonl'), 'utf8').trimEnd().split('\n').map((l) => JSON.parse(l));
const [OWNER, ASKED, CALLED, RESULT, REFUSAL] = REFUSED;
const AT = Date.parse(REFUSAL.timestamp);
const FAMILY = [
  "Nothing was sent: this session's sign-in couldn't be confirmed. Try again. If this continues, start a new session.",
  "Nothing was sent: this session can't continue on your current sign-in. To continue it here, sign in again with the account or API key it belongs to. To keep your current sign-in, start a new session.",
  "Nothing was sent: your sign-in changed, and this session still uses the previous organization's gateway. To continue on your current sign-in, exit and run claude --resume.",
];

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'account-stop-'));
after(() => { fs.rmSync(dir, { recursive: true, force: true }); });
let files = 0;
const written = (records) => {
  const file = path.join(dir, `${++files}.jsonl`);
  fs.writeFileSync(file, records.map((r) => (typeof r === 'string' ? r : JSON.stringify(r))).join('\n') + '\n');
  return file;
};
/** The stop a transcript of [records] ends on, by both looks at it: they say the same. */
async function stopOf(records) {
  const [a, b] = [written(records), written(records)];
  await lastWorkAtAsync(a);
  lastWorkAt(b);
  assert.deepEqual(accountStopAt(a), accountStopAt(b));
  return accountStopAt(a);
}
const later = (n) => new Date(AT + n * 1000).toISOString();
const saying = (text, over = {}) => ({ ...REFUSAL, message: { ...REFUSAL.message, content: [{ type: 'text', text }] }, ...over });
const without = (rec, ...keys) => Object.fromEntries(Object.entries(rec).filter(([k]) => !keys.includes(k)));
const message = (text, n) => ({ ...ASKED, message: { role: 'user', content: text }, timestamp: later(n) });
const refused = (n) => ({ ...REFUSAL, timestamp: later(n) });
const answer = (n) => ({ ...CALLED, message: { ...CALLED.message, stop_reason: 'end_turn', content: [{ type: 'text', text: 'On it.' }] }, timestamp: later(n) });

test('a transcript that ends on the refusal is a stop, since then', async () => {
  assert.deepEqual(await stopOf(REFUSED), { at: AT, refusedAt: AT, moved: true, message: false });
});

test('it is known by its code, and by its text where there is no code', async () => {
  const turn = [ASKED, CALLED, RESULT];
  assert.equal((await stopOf([...turn, without(REFUSAL, 'apiError')])).moved, true);
  assert.equal((await stopOf([...turn, saying('Another wording of a later version.')])).moved, false);
  for (const text of FAMILY) assert.equal((await stopOf([...turn, without(saying(text), 'apiError')])).moved, false, text);
});

test('nothing else is one', async () => {
  const quoted = REFUSAL.message.content[0].text;
  const limit = fs.readFileSync(path.join(__dirname, 'fixtures', 'transcripts', 'limit-429.jsonl'), 'utf8').trimEnd().split('\n');
  for (const [what, records] of Object.entries({
    'a turn that goes on': [ASKED, CALLED, RESULT],
    'a finished one': [ASKED, answer(1)],
    'a usage limit': limit,
    'an overload': [ASKED, { ...without(saying('API Error: 529 Overloaded'), 'apiError'), error: 'overloaded_error', apiErrorStatus: 529 }],
    'a person who quotes it': [ASKED, answer(1), message(quoted, 2)],
    'an answer that quotes it': [ASKED, { ...answer(1), message: { ...CALLED.message, content: [{ type: 'text', text: quoted }] } }],
    'a tool that prints it': [ASKED, CALLED, { ...RESULT, message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'x', content: `${JSON.stringify(REFUSAL)}\nNothing was sent: no` }] } }],
    'a subagent that is refused while the session works': [ASKED, CALLED, { ...REFUSAL, isSidechain: true }],
    'one that was answered since': [...REFUSED, message('go on', 5), answer(9)],
    'one that was answered, and stopped on something else': [...REFUSED, message('go on', 5), limit.at(-1)],
    'nothing at all': [OWNER],
  })) assert.equal(await stopOf(records), null, what);
});

test('what Claude Code writes after it changes nothing, long as it may be', async () => {
  const kept = [
    { type: 'last-prompt', lastPrompt: 'Run the tests and mend what fails.' }, { type: 'mode', mode: 'normal' }, OWNER,
    { type: 'system', subtype: 'turn_duration', timestamp: later(1) },
    { type: 'queue-operation', operation: 'enqueue', content: 'later', timestamp: later(2) },
    { ...answer(3), isSidechain: true },
  ];
  assert.deepEqual(await stopOf([...REFUSED, ...kept]), { at: AT, refusedAt: AT, moved: true, message: false });
  const long = { type: 'attachment', attachment: { type: 'x', text: 'x'.repeat(700 * 1024) }, timestamp: later(4) };
  assert.equal((await stopOf([...REFUSED, long])).at, AT, 'past the first window');
  // A record is being written as it is read.
  assert.equal((await stopOf([...REFUSED, JSON.stringify(answer(9)).slice(0, 200)])).at, AT);
});

test('a message that is refused as well does not make another stop of it', async () => {
  const again = [...REFUSED, message('go on', 60), refused(61), message('and now?', 90), saying(FAMILY[0], { timestamp: later(91) })];
  assert.deepEqual(await stopOf(again), { at: AT, refusedAt: AT + 91_000, moved: false, message: false });
  const second = [...REFUSED, message('go on', 60), answer(70), message('next', 80), refused(81)];
  assert.equal((await stopOf(second)).at, AT + 81_000, 'after an answer it is another one');
});

test('a refusal with no time of its own is as old as the last work before it', async () => {
  assert.equal((await stopOf([ASKED, CALLED, RESULT, without(REFUSAL, 'timestamp')])).at, Date.parse(RESULT.timestamp));
});

test('the look at a grown transcript has its end as it is now', async () => {
  const file = written(REFUSED);
  await lastWorkAtAsync(file);
  assert.ok(accountStopAt(file));
  fs.appendFileSync(file, `${JSON.stringify(message('go on', 5))}\n${JSON.stringify(answer(9))}\n`);
  await lastWorkAtAsync(file);
  assert.equal(accountStopAt(file), null);
  assert.equal(accountStopAt(path.join(dir, 'never-looked-at.jsonl')), null);
});

test('it stands until a message has started a turn, whatever else writes the state file', async () => {
  const hook = (state, n) => ({ state, stateSinceMs: AT + n * 1000 });
  const stop = await stopOf(REFUSED);
  for (const st of [hook('running', -1), hook('idle', 60), hook('running', 30)]) assert.equal(stands(stop, st), true, JSON.stringify(st));
  assert.equal(stands(stop, hook('attention', 5)), false, 'a question has a state of its own');
  assert.equal(stands(null, hook('idle', 5)), false);

  // The message is there, and nothing has answered it yet.
  const waiting = await stopOf([...REFUSED, message('go on', 100)]);
  assert.equal(waiting.message, true);
  assert.equal(stands(waiting, hook('running', 101)), false, 'the turn it started runs');
  for (const st of [hook('idle', 60), hook('running', -1)]) assert.equal(stands(waiting, st), true, `no turn has started: ${JSON.stringify(st)}`);
});

test('the digest names the reason, and is another one with it', () => {
  const rows = [{ name: 'build', state: 'attention' }, { name: 'docs', state: 'idle' }];
  const plain = digest(rows, []);
  const stopped = digest([{ ...rows[0], needs: 'account' }, rows[1]], []);
  assert.deepEqual({ ...plain.needs }, {});
  assert.deepEqual({ ...stopped.needs }, { build: 'account' });
  assert.deepEqual({ ...stopped.sessions }, { build: 'attention', docs: 'idle' });
  assert.notEqual(stopped.hash, plain.hash);
});

test('for a client it has the word of the hook beside that: one that does not know the reason rings for each new `attention`', () => {
  const rows = [{ name: 'build', state: 'attention', needs: 'account' }, { name: 'docs', state: 'attention' }];
  const words = new Map([['build', { word: 'running' }], ['docs', { word: 'idle' }]]);   // `docs` was stopped before, and asks now
  const seen = digest(rows, [], undefined, words);
  assert.deepEqual([{ ...seen.sessions }, { ...seen.needs }], [{ build: 'running', docs: 'attention' }, { build: 'account' }]);
  assert.notEqual(seen.hash, digest([{ name: 'build', state: 'running' }, rows[1]], [], undefined, words).hash, 'it wakes one that waits');
});

test('a project\'s member that stopped so needs its person, and says why', () => {
  const project = { id: 'p1', slug: 'app', lead: { name: 'app-lead' }, members: [{ role: 'docs', name: 'app-docs' }] };
  const live = [{ name: 'app-lead', state: 'idle' }, { name: 'app-docs', state: 'attention', needs: 'account' }];
  const rows = projects.joinMembers(project, live, []);
  assert.deepEqual(rows.map((r) => [r.name, r.needsYou, r.needs]), [['app-lead', false, undefined], ['app-docs', true, 'account']]);
  assert.equal('needs' in rows[0], false);
});
