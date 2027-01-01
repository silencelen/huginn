'use strict';
// Two that ask for the very same, one behind the other: whose question stands on the screen, and which of them gets an answer. In a window as
// wide as a phone Claude Code does not say so itself (lib/alike.js). And a notice that goes out before its question is drawn.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, BOX, RULE } = require('./asks-rig');
const { alikeRig, drawn, rows, YES, command } = require('./alike-rig');
const { CLOSED_MS } = require('../lib/alike');

let R;
const { atWork, screen, comes, next, answer, handBack, stateOf } = alikeRig(() => R);
const start = () => R.start({ HUGINN_APPD_TELEGRAM_SCRIPT: path.join(R.tmp, 'relay.sh') });
before(async () => {
  R = rig('alike', { HUGINN_APPD_DIALOG_LATE_MS: '5000' });
  fs.writeFileSync(path.join(R.tmp, 'relay.sh'), `printf '%s' "$2" | tr '\\n' ' ' >> '${R.tmp}/told'\necho >> '${R.tmp}/told'\n`);
  await start();
});
after(() => R.end());
/** What was sent of a session, a line each. */
const told = (words) => { try { return fs.readFileSync(path.join(R.tmp, 'told'), 'utf8').split('\n').filter((l) => l.includes(words)); } catch { return []; } };

/** Takes less than [ms]. Where the disk stands still it may well take longer, but not time after time: [go] says how long it took. */
async function within(ms, what, go) {
  let took = ms;
  for (let n = 0; n < 4 && took >= ms; n++) took = await go();
  assert.ok(took < ms, `${what}: ${took} ms`);
}

const DASH = '╌'.repeat(60);

test('of two helpers that want the very same the one whose question stands there gets the answer, and the other waits on', async () => {
  for (const [option, label] of [[1, 'Yes'], [3, 'No']]) {
    const s = await R.session([], { asks: [{ rows, options: YES }] });
    handBack(s);
    const b = R.park(s, { tool: 'Bash', input: { command }, agentId: 'b', agentType: 'general-purpose', ts: Date.now() - 20_000 });
    const listed = async () => ((await R.api(`/v1/sessions/${s.name}/agent-requests`)).body.requests || []).map((r) => r.id);
    const p = await comes(s);
    assert.deepEqual(await R.until('the other one in the apps', async () => { const l = await listed(); return l.length && l; }), [b.id], 'it is drawn nowhere');
    assert.deepEqual(await answer(s, p.fingerprint, option), [200, null]);
    assert.deepEqual(s.typed(), [[0, label]]);
    assert.ok(!R.log.includes(`answer: ${s.name} hook`), 'its hook was not even asked');
    assert.deepEqual([fs.existsSync(b.file), await listed()], [true, [b.id]]);
    // Nor does an answer to that one go to the question on the screen, where its hook takes none.
    if (label === 'Yes') continue;
    const t = await R.session([], { asks: [{ rows, options: YES }] });
    handBack(t);
    const c = R.park(t, { tool: 'Bash', input: { command }, agentId: 'c', agentType: 'general-purpose' });
    await comes(t);
    const q = (await R.api(`/v1/sessions/${t.name}/questions`)).body.questions.find((x) => x.id === c.id);
    const no = await R.post(`/v1/sessions/${t.name}/questions/${c.id}`, { behavior: 'allow', fingerprint: q.fingerprint });
    assert.deepEqual([no.status, no.body.reason, t.typed()], [409, 'unbound', []], no.text);
  }
});

test('the second of two that look just the same is another question as soon as the first is known to be over', () => within(CLOSED_MS, 'nobody had to wait for that', async () => {
  const s = await R.session([], { asks: [{ rows, options: YES }, { rows, options: YES }] });
  const [a] = [handBack(s), handBack(s)];
  const first = await comes(s);
  assert.equal(first.place, undefined, 'the dialog does not say which it is');
  const done = answer(s, first.fingerprint, 1);
  await R.until('the first answer', () => s.typed().length);
  const at = Date.now();
  a.ends();
  assert.deepEqual(await done, [200, null]);
  const second = await R.until('the second', async () => { const { prompt } = await screen(s); return prompt && prompt.fingerprint !== first.fingerprint && prompt; });
  const took = Date.now() - at;
  assert.deepEqual(await answer(s, first.fingerprint, 3), [409, 'changed'], 'what was meant for the first is no answer to it');
  assert.deepEqual(await answer(s, second.fingerprint, 3), [200, null]);
  assert.deepEqual(s.typed(), [[0, 'Yes'], [1, 'No']]);
  return took;
}));

test('where no request tells of them it is another one once its dialog has outlasted the answer, and who waits for the screen hears of it', () => within(18_000, 'before that wait is over', async () => {
  const one = { rows, options: ['No', 'Yes'], numbers: false };
  const s = await R.session([], { asks: [one, one] });
  const { fingerprint } = await comes(s);
  assert.deepEqual(await answer(s, fingerprint, 2), [200, 'arrows']);
  const from = Date.now();
  await R.until('the next one', () => s.typed().length);
  const now = await R.until('its dialog', async () => { const x = await screen(s); return x.prompt && x; });
  assert.equal(now.prompt.fingerprint, fingerprint);
  assert.deepEqual(await answer(s, fingerprint, 2), [409, 'gone'], 'the same tap again');
  const next = await screen(s, `?wait=20000&hash=${encodeURIComponent(now.hash)}`);
  const took = Date.now() - from;
  assert.notEqual(next.prompt.fingerprint, fingerprint);
  assert.deepEqual(next.lines, now.lines, 'with nothing new on the screen');
  assert.deepEqual(await answer(s, next.prompt.fingerprint, 1), [200, 'arrows']);
  assert.deepEqual(s.typed(), [[0, 'Yes'], [1, 'No']]);
  return took;
}));

test('the next one keeps its name: in a window of another width, after a look at the conversation, and when the daemon is started again', async () => {
  const wide = drawn('bash-helper-1-of-2-80.txt');
  const s = await R.session([], { asks: [1, 2].map((k) => ({ rows, wide: wide.map((l) => l.replace('1 of 2', `${k} of 2`)), options: ['Yes', 'No'] })) });
  const size = (cols) => R.tmux('resize-window', '-t', `=${s.name}:`, '-x', String(cols), '-y', '40');
  /** Once it is drawn for that width: before, tmux has only broken the rows of the other one. */
  const drawnAt = async (cols, title) => {
    size(cols);
    return (await R.until(`${cols} columns`, async () => { const now = await screen(s); return now.lines.some((l) => title.test(l)) && now; })).prompt;
  };
  const [narrow, broad] = [() => drawnAt(46, /^ {14}agent$/), () => drawnAt(90, /agent +2 of 2$/)];
  size(46);
  const [a] = [handBack(s), handBack(s)];
  const first = await comes(s);
  assert.deepEqual(await answer(s, first.fingerprint, 1), [200, null]);
  a.ends();
  const { fingerprint } = await next(s, first.fingerprint);
  const there = await broad();
  assert.equal(there.place, 2);
  assert.equal((await narrow()).fingerprint, fingerprint, 'a wider window');
  const other = () => R.tmux('send-keys', '-t', `=${s.name}:`, 'C-o');
  other();
  await R.until('the conversation', async () => !(await screen(s)).prompt);
  other();
  assert.equal((await comes(s)).fingerprint, fingerprint, 'the conversation');
  await R.kill();
  await start();
  assert.equal((await comes(s)).fingerprint, fingerprint, 'another daemon');
  assert.equal((await broad()).fingerprint, there.fingerprint);
  await narrow();
  assert.deepEqual(await answer(s, first.fingerprint, 2), [409, 'changed'], 'what was meant for the first is still no answer to it');
  assert.deepEqual(await answer(s, fingerprint, 2), [200, null]);
  assert.deepEqual(s.typed(), [[0, 'Yes'], [1, 'No']]);
});

test('a Claude Code that stands still has not read the answer: the same tap again is refused, and does not spoil the first', async () => {
  // `then`: a shell of its own, or tmux wakes it at once.
  // Nor is it a sign of life that another pane beside it writes, for which tmux has one time only.
  await Promise.all([1, 2].map(async (panes) => {
    const s = await R.session([], { asks: [{ rows, options: YES }, { rows, options: YES }], then: 'true' });
    const { fingerprint } = await comes(s);
    if (panes > 1) R.tmux('split-window', '-d', '-v', '-l', '5', '-t', `=${s.name}:`, 'while sleep 1; do date; done');
    await wait(panes > 1 ? 11_000 : 3_500);     // a pane's own time goes in steps of 8 s
    const pid = Number(fs.readFileSync(`${s.keys}.pid`, 'utf8'));
    process.kill(pid, 'SIGSTOP');
    try {
      assert.deepEqual(await answer(s, fingerprint, 1), [200, null]);
      await wait(2 * CLOSED_MS);
      assert.deepEqual(s.typed(), []);
      assert.equal((await comes(s)).fingerprint, fingerprint, `${panes}`);
      assert.deepEqual(await answer(s, fingerprint, 1), [409, 'gone']);
    } finally { process.kill(pid, 'SIGCONT'); }
    const { fingerprint: second } = await next(s, fingerprint);
    assert.deepEqual(await answer(s, second, 3), [200, null]);
    assert.deepEqual(s.typed(), [[0, 'Yes'], [1, 'No']]);
  }));
});

test('somebody is told of the second one as well, also while the command of the first is running, and then nobody is needed', async () => {
  const file = '/tmp/huginn-q/elsewhere/other.txt';
  const write = ['Write', { file_path: file, content: 'plum' }, drawn('write-outside-46.txt'), 'other.txt', 5_000];
  // `ago`: when its helper was given up, before the word that somebody is needed or in the same moment. `gap`: so long nothing is asked between the two.
  await Promise.all([['Bash', { command }, rows, 'mkdir plums', 5_000], write, [...write, 700], ['Bash', { command }, rows, 'mkdir plums', 0]].map(async ([tool, input, look, words, ago, gap]) => {
    const s = await R.session([], { state: 'running', asks: [{ rows: look, options: YES }, { rows: look, options: YES, after: gap }] });
    await atWork(s);
    const asked = [handBack(s, tool, input, ago), handBack(s, tool, input, ago)];
    s.word('attention');
    const notices = (k) => R.until(`notice ${k} for ${tool}`, () => told(s.name).length >= k && told(s.name));
    await notices(1);
    const first = await comes(s);
    assert.deepEqual(await answer(s, first.fingerprint, 1), [200, null]);
    const from = Date.now();
    const all = await notices(2);
    assert.ok(Date.now() - from < 30_000, `${tool}: ${Date.now() - from} ms`);
    assert.equal(all[1], all[0], 'in the same words');
    assert.match(all[1], new RegExp(words));
    // What was seen to go, and nobody is known to have waited behind it, has the same name when it comes again.
    const { fingerprint } = await (gap ? comes(s) : next(s, first.fingerprint));
    assert.deepEqual(await answer(s, fingerprint, 3), [200, null]);
    assert.deepEqual(s.typed(), [[0, 'Yes'], [1, 'No']]);
    // Their requests are there for as long as the commands run, and the word of the hooks is what it was. (Whose a dialog of another tool is, that it
    // does not say; but a file is written at once.)
    if (tool === 'Write') for (const r of asked) r.ends();
    await R.until(`${tool}: it is at work again`, async () => (await stateOf(s)).state === 'running');
    assert.equal((await stateOf(s)).helperAsks, undefined);
    await wait(CLOSED_MS);
    assert.equal((await stateOf(s)).state, 'running');
    assert.equal(told(s.name).length, 2, `${tool}, ${ago}: each of them once\n${told(s.name).join('\n')}\n${R.log.split('\n').filter((l) => l.includes(s.name) && !l.includes('GET ')).join('\n')}`);
  }));
});

test('a question whose answer was lost is asked anew, and its session needs somebody all the while', async () => {
  const s = await R.session([], { state: 'running', asks: [{ rows, options: YES, deaf: 1 }] });
  await atWork(s);
  handBack(s, 'Bash', { command }, 5_000);
  s.word('attention');
  await R.until('its notice', () => told(s.name).length);
  const { fingerprint } = await comes(s);
  assert.equal((await answer(s, fingerprint, 1))[0], 200);
  const states = new Set();
  const again = await R.until('it is asked anew', async () => {
    states.add((await stateOf(s)).state);
    const { prompt } = await screen(s);
    return prompt && prompt.fingerprint !== fingerprint && prompt;
  });
  await R.until('its second notice', async () => { states.add((await stateOf(s)).state); return told(s.name).length > 1; }, 30_000);
  assert.deepEqual([[...states], s.typed()], [['attention'], []]);
  assert.deepEqual(await answer(s, again.fingerprint, 1), [200, null]);
  assert.deepEqual(s.typed(), [[0, 'Yes']]);
  await R.until('it is at work again', async () => (await stateOf(s)).state === 'running');
});

test('a helper\'s question on the screen is what the session asks, not its own that waits behind it, and then that one is', async () => {
  const s = await R.session(BOX, { state: 'running' });
  await atWork(s);
  const a = handBack(s, 'Bash', { command }, 5_000);
  R.park(s, { tool: 'Bash', input: { command: 'mkdir pears' } });
  const dialog = (what) => [...rows.map((l) => l.replace(command, what)), ' ❯ 1. Yes', '   2. No', '', ' tab to amend · esc to cancel'];
  s.shows(dialog(command));
  s.word('attention');
  await R.until('its notice', () => told(s.name).length);
  assert.match(told(s.name)[0], /Nobody answered a helper in time.*mkdir plums/);
  assert.match((await stateOf(s, '?preview=1&queue=count')).asks.text, /mkdir plums/);
  assert.match((await stateOf(s)).asks.text, /mkdir plums/, 'the list that looks at no screen has it from the one that did');
  a.ends();
  s.shows(dialog('mkdir pears'));
  await R.until('the notice of its own', () => told(s.name).length > 1, 30_000);
  assert.match(told(s.name)[1], /Wants to run a command \$ mkdir pears/);
  await R.until('its own on the row', async () => /mkdir pears/.test(((await stateOf(s)).asks || {}).text), 30_000);
});

test('a notice about a request waits for its dialog, which says that something is deleted', async () => {
  const s = await R.session(BOX, { state: 'running' });
  await atWork(s);
  const removes = 'rm -f "$NONE"/home/*';
  R.park(s, { tool: 'Bash', input: { command: removes } });
  s.word('attention');
  await R.until('the look that finds nothing', () => R.log.includes(`alerts: ${s.name} draws no question yet, looking again`));
  s.shows([RULE, ' Bash command', DASH, ` ${removes}`, DASH, ' Dangerous rm operation on: "$NONE"/home/*', '', ' Do you want to proceed?', ' ❯ 1. Yes', '   2. No', '', ' esc to cancel']);
  await R.until('its notice', () => R.log.includes(`alerts: enriched ${s.name} from the registry (permission Bash) opts=2`));
  const [words] = await R.until('its words', () => { const l = told('home'); return l.length && l; });
  assert.match(words, /Wants to run a command that deletes files \$ rm -f/);
});
