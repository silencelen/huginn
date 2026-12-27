'use strict';
// What the sessions' records tell of the work in them: how often each kind of tool was used, and how the tests went.
// Counts, and nothing else of what stands there.

const { test } = require('node:test');
const assert = require('node:assert');
const { execFile } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { KIND_OF, LINE_MAX, OPEN_MAX, STANDS_MS, testsIn, createWork } = require('../lib/buddy/work');
const { TOOL_KINDS } = require('../lib/buddy/feed');

const json = (o) => `${JSON.stringify(o)}\n`;
let ids = 0;
const use = (name, input = {}, id = `t${++ids}`) => [id, json({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'Let me see.' }, { type: 'tool_use', id, name, input }] } })];
const answer = (id, content) => json({ type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content }] }, toolUseResult: { stdout: content } });
const FAIL = '# tests 14\n# pass 11\n# fail 3\n';
const PASS = '# tests 14\n# pass 14\n# fail 0\n';
/** A command and what it said. No two runs of any tests take the same time. */
const ran = (said, command = 'make check') => { const [id, line] = use('Bash', { command }); return line + answer(id, [FAIL, PASS].includes(said) ? `${said}# duration_ms ${ids}.5\n` : said); };

/** Some records in memory, and a look at them. */
function records(most) {
  const files = {};
  const reads = [];
  let up = 1_000_000;
  const work = createWork({
    ...(most && { most }),
    fileOf: (name) => (name === 'shell' ? null : `/${name}`),
    slice: async (file, from, max) => {
      if (files[file] === undefined) return null;
      const all = Buffer.from(files[file]);
      const start = Math.min(from, all.length);
      const buf = all.subarray(start, start + max);
      reads.push(buf.length);
      return { buf, size: all.length, start };
    },
  });
  return {
    files, reads,
    add: (name, text) => { files[`/${name}`] = (files[`/${name}`] || '') + text; },
    go: (ms) => { up += ms; },
    look: (names = Object.keys(files).map((f) => f.slice(1))) => work.look(names, up),
  };
}
const { stringify } = JSON;
const counts = ({ tests: t }) => [t.red, t.green, t.mended, t.failing, t.passing, t.streak];

test('what the test runners say is read as they print it', () => {
  const G = String.fromCharCode(27);
  const said = {
    red: [
      FAIL, 'ℹ tests 3\nℹ pass 2\nℹ fail 1\nℹ cancelled 0', '# pass 3\n# fail 0\n# cancelled 1',
      'Tests:       1 failed, 13 passed, 14 total\nSnapshots:   0 total', ' Test Files  1 failed | 2 passed (3)\n      Tests  1 failed | 13 passed (14)',
      '  13 passing (20ms)\n  1 failing', '  1 failed\n    [chromium] › a.spec.ts:3:1 › opens\n  4 passed (3.1s)', ' 13 pass\n 1 fail\n 20 expect() calls',
      '=========== 1 failed, 13 passed, 2 warnings in 0.12s ===========', '1 failed in 0.02s', '2 errors in 0.30s',
      'test result: FAILED. 13 passed; 1 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.00s', 'FAILED | 13 passed | 1 failed (12ms)',
      '14 tests completed, 1 failed\n\nBUILD FAILED in 3s', '14 examples, 1 failure', '14 runs, 20 assertions, 0 failures, 1 errors, 0 skips', '14 tests, 1 failure',
      'Tests run: 14, Failures: 1, Errors: 0, Skipped: 0', '[ERROR] Tests run: 14, Failures: 0, Errors: 2, Skipped: 0', 'FAILURES!\nTests: 14, Assertions: 20, Failures: 1.',
      'Failed!  - Failed:     1, Passed:    13, Skipped:     0, Total:    14, Duration: 5 ms - App.Tests.dll (net8.0)',
      '\t Executed 14 tests, with 1 failure (0 unexpected) in 0.003 (0.005) seconds', '✘ Test run with 14 tests in 2 suites failed after 0.001 seconds with 1 issue.',
      '  14 failed (1.2m)', '     Summary [   0.123s] 14 tests run: 13 passed, 1 failed, 0 skipped', 'Test summary: total: 14, failed: 1, succeeded: 13, skipped: 0, duration: 1.2s',
      ' 7 of 14\r 14 of 14\r# fail 1', '93% tests passed, 1 tests failed out of 14', '--- FAIL: TestOpens (0.00s)\nFAIL\nexit status 1\nFAIL\texample.com/doors\t0.012s', 'ok  \texample.com/a\t0.1s\nFAIL\texample.com/b [build failed]',
      ' FAIL  src/doors.test.ts > opens', 'Ran 14 tests in 0.002s\n\nFAILED (failures=1)', '** TEST FAILED **', '00:02 +13 -1: Some tests failed.', '> There were failing tests. See the report at: x',
      `${G}[31m# fail 2${G}[39m`,
    ].map((s) => s.replace(/^ FAIL /, 'FAIL ')),
    green: [
      '  14 passed (1.2m)', '     Summary [   0.123s] 14 tests run: 14 passed, 0 skipped', 'Test summary: total: 14, failed: 0, succeeded: 14, skipped: 0, duration: 1.2s',
      PASS, 'ℹ tests 3\nℹ pass 3\nℹ fail 0', 'Tests:       14 passed, 14 total', '      Tests  14 passed | 2 skipped (16)', '  14 passing (20ms)', '  14 passed (3.1s)', ' 14 pass\n 0 fail',
      '14 passed in 0.12s', '=== 14 passed, 1 skipped in 75.32s (0:01:15) ===', 'test result: ok. 14 passed; 0 failed; 0 ignored', 'ok | 14 passed | 0 failed (12ms)',
      '14 examples, 0 failures, 2 pending', '14 runs, 20 assertions, 0 failures, 0 errors, 0 skips', '3 doctests, 14 tests, 0 failures', '[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0',
      'OK (14 tests, 20 assertions)', 'Passed!  - Failed:     0, Passed:    14, Skipped:     0, Total:    14', 'Executed 14 tests, with 0 failures (0 unexpected) in 0.003 (0.005) seconds',
      '✔ Test run with 14 tests passed after 0.001 seconds.', '100% tests passed, 0 tests failed out of 14', 'ok  \texample.com/doors\t0.012s', 'ok  \texample.com/doors\t(cached)', 'Ran 14 tests in 0.002s\n\nOK',
      '** TEST SUCCEEDED **', '00:02 +14: All tests passed!', `${G}[32mℹ pass 3${G}[39m`,
    ],
    null: [
      '', 'done', 'BUILD SUCCESSFUL in 3s', 'BUILD FAILED in 3s', '# tests 0\n# pass 0\n# fail 0', 'Tests:       0 total', 'no tests ran in 0.01s', 'Ran 0 tests in 0.000s\n\nOK', 'test result: ok. 0 passed; 0 failed; 0 ignored',
      // What only speaks of tests is no run of them.
      'FAIL  disk', 'fix: 3 failed uploads are tried again', 'the 2 tests that failed yesterday pass', 'error: could not find it', '- [x] all tests passed', 'It failed 3 times', 'ok 1 - opens', 'const FAILED = 3;', '3 errors generated.', 'FAILED to connect',
    ],
  };
  for (const [how, all] of Object.entries(said)) for (const s of all) assert.strictEqual(String(testsIn(s) && testsIn(s).how), how, stringify(s));
});

test('a run is known by what it says last, however much it said before', () => {
  assert.strictEqual(testsIn(`${'a line of the log\n'.repeat(5000)}${PASS}`).how, 'green');
  assert.strictEqual(testsIn(`${FAIL}${'and then it built everything\n'.repeat(5000)}`), null, 'and that was long ago');
  // By what it takes of the processor: on a busy server the time that passes says nothing.
  const since = process.cpuUsage();
  assert.strictEqual(testsIn('# pass 1'.repeat(200_000)), null);
  for (let i = 0; i < 50; i++) assert.strictEqual(testsIn('\n'.repeat(20_000)), null);
  const { user, system } = process.cpuUsage(since);
  assert.ok(user + system < 2_000_000, `${(user + system) / 1000} ms`);
});

test('a run is one run, however often somebody looks at what it said', async () => {
  const w = records();
  w.add('a', '\n');
  await w.look();
  const log = `${'✔ opens\n'.repeat(60)}ℹ tests 61\nℹ pass 58\nℹ fail 3\nℹ cancelled 0\nℹ duration_ms 812.4\n\n✖ failing tests:\n\n✖ shuts\n`;
  const tail = (n) => ran(log.split('\n').slice(-n).join('\n'), `tail -${n} run.log`);
  w.add('a', ran(log) + [10, 20, 40, 60, 15, 12].map(tail).join(''));
  assert.deepStrictEqual(counts(await w.look()), [1, 0, 0, 1, 0, 1]);
  w.go(STANDS_MS); w.add('a', tail(20)); w.go(1);
  assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 1, 0, 1], 'it is still about that one');
  w.add('a', ran(log.replace('812.4', '799.1')));
  assert.deepStrictEqual(counts(await w.look()), [1, 0, 0, 1, 0, 2], 'and here it failed once more');
});

test('a log tells of its run once, whatever piece of it is shown, and nothing of how the tests stand once others have run', async () => {
  const w = records();
  for (const name of ['a', 'b']) w.add(name, '\n');
  await w.look();
  const end = '# fail 3\n# cancelled 0\n# duration_ms 812.4\n';
  const log = `# tests 14\n# pass 11\n${end}`;
  w.add('a', ran('', 'npm test > run.log 2>&1 &') + ran(end, 'tail -3 run.log') + ran(log, 'cd app && cat run.log') + ran('# fail 3\n# pass 11\n', "until grep -q 'done;' run.log; do sleep 5; done; grep '^# pass\\|^# fail' run.log | sort -r"));
  w.add('a', ran(end, '/usr/bin/tail -3 "$LOG" # the end of it'));
  assert.deepStrictEqual(counts(await w.look()), [1, 0, 0, 1, 0, 1]);
  w.add('a', ran(PASS));
  assert.deepStrictEqual(counts(await w.look()), [0, 1, 1, 0, 1, 0]);
  w.go(STANDS_MS - 1); w.add('a', ran(log, 'cat run.log'));
  assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 0, 1, 0], 'they pass now, whatever the old log says');
  w.go(2);
  assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 0, 0, 0], 'nor are they looked into any longer for it');
  // The same words of a command that may have run them are another run, but for the last one.
  w.add('a', ran(log) + ran(log));
  assert.deepStrictEqual(counts(await w.look()), [1, 0, 0, 1, 0, 1]);
  // While a run goes on its log grows, and may say another thing in the end.
  const good = 'ok  \texample.com/a\t0.1s\nok  \texample.com/b\t0.2s\n';
  w.add('b', ran(good, 'tail go.log'));
  assert.deepStrictEqual(counts(await w.look(['b'])), [0, 1, 0, 0, 1, 0]);
  w.add('b', ran(`${good}FAIL\texample.com/c\t0.3s\nFAIL\n`, 'tail go.log'));
  assert.deepStrictEqual(counts(await w.look(['b'])), [1, 0, 0, 1, 0, 1]);
});

test('tests that pass after they had failed are mended, also where a log says only what it had said before that', async () => {
  const w = records();
  w.add('a', '\n');
  await w.look();
  const GOOD = 'ℹ pass 5\nℹ fail 0\n';
  const BAD = 'ℹ pass 4\nℹ fail 1\n';
  const seen = [];
  for (const said of [GOOD, BAD, GOOD, GOOD, BAD]) { w.add('a', ran(said, "grep -E 'pass|fail' run.log")); seen.push(counts(await w.look())); }
  assert.deepStrictEqual(seen, [[0, 1, 0, 0, 1, 0], [1, 0, 0, 1, 0, 1], [0, 1, 1, 0, 1, 0], [0, 0, 0, 0, 1, 0], [0, 0, 0, 0, 1, 0]], 'and an old log says nothing new');
  // Where it says how long that took it is known again.
  w.add('b', '\n'); await w.look();
  const old = `${GOOD}ℹ duration_ms 71.2\n`;
  for (const said of [old, `${BAD}ℹ duration_ms 70.1\n`]) w.add('b', ran(said, 'tail -3 run.log'));
  assert.deepStrictEqual(counts(await w.look(['b'])), [1, 1, 0, 1, 0, 1]);
  w.add('b', ran(old, 'tail -3 run.log'));
  assert.deepStrictEqual(counts(await w.look(['b'])), [0, 0, 0, 1, 0, 1], 'they fail still');
});

test("node's own runner, as it is", async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'buddy-work-'));
  try {
    const run = (name, body, reporter) => new Promise((ok) => {
      fs.writeFileSync(path.join(dir, name), `require('node:test')('a door', () => { ${body} });\n`);
      const { NODE_TEST_CONTEXT, ...env } = process.env;
      execFile(process.execPath, ['--test', `--test-reporter=${reporter}`, path.join(dir, name)], { env }, (e, out) => ok(testsIn(out).how));
    });
    assert.deepStrictEqual(await Promise.all([run('a.test.js', '', 'tap'), run('b.test.js', 'throw new Error("shut")', 'tap'), run('c.test.js', '', 'spec'), run('d.test.js', 'throw new Error("shut")', 'spec')]), ['green', 'red', 'green', 'red']);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('what was there before the first look is no news; what comes after it is counted once', async () => {
  const w = records();
  w.add('a', ran(FAIL) + use('Edit')[1]);
  const first = await w.look();
  assert.deepStrictEqual([first.tools, counts(first)], [{ read: 0, edit: 0, command: 0, web: 0, agent: 0 }, [0, 0, 0, 0, 0, 0]]);
  w.add('a', use('Read')[1] + use('Grep')[1] + use('Edit')[1] + use('WebSearch')[1] + use('Agent')[1] + use('mcp__calendar__list')[1] + ran('done'));
  assert.deepStrictEqual((await w.look()).tools, { read: 2, edit: 1, command: 1, web: 1, agent: 1 });
  assert.deepStrictEqual((await w.look()).tools, { read: 0, edit: 0, command: 0, web: 0, agent: 0 });
  assert.strictEqual(w.reads.at(-1), 0, 'with nothing new there is nothing to read');
  assert.deepStrictEqual([...new Set(Object.values(KIND_OF))].sort(), [...TOOL_KINDS].sort());
});

test('tests fail, fail again, and pass', async () => {
  const w = records();
  w.add('a', '\n');
  await w.look();
  const seen = [];
  for (const said of [FAIL, 'done', FAIL, PASS, PASS]) { w.add('a', ran(said)); w.go(30_000); seen.push(counts(await w.look())); }
  assert.deepStrictEqual(seen, [
    // red, green, mended, failing, passing, streak
    [1, 0, 0, 1, 0, 1], [0, 0, 0, 1, 0, 1], [1, 0, 0, 1, 0, 2], [0, 1, 1, 0, 1, 0], [0, 1, 0, 0, 1, 0],
  ]);
  w.go(STANDS_MS);
  assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 0, 1, 0]);
  w.go(1);
  assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 0, 0, 0], 'after a while they are about something else');
});

test('each session has tests of its own: those of one that pass mend nothing in another', async () => {
  const w = records();
  for (const name of ['a', 'b', 'c']) w.add(name, '\n');
  await w.look();
  w.add('a', ran(FAIL) + ran(FAIL)); w.add('b', ran(FAIL));
  assert.deepStrictEqual(counts(await w.look()), [3, 0, 0, 2, 0, 2]);
  w.add('c', ran(PASS));
  assert.deepStrictEqual(counts(await w.look()), [0, 1, 0, 2, 1, 2]);
  w.add('b', ran(PASS));
  assert.deepStrictEqual(counts(await w.look()), [0, 1, 1, 1, 2, 2]);
  assert.deepStrictEqual(counts(await w.look(['b', 'c', 'shell'])), [0, 0, 0, 0, 2, 0], 'one that has ended counts no more');
});

test('an answer can come long after its command, and only that of a command is looked at', async () => {
  const w = records();
  w.add('a', '\n');
  await w.look();
  const [id, line] = use('Bash', { command: 'npm test' });
  w.add('a', line);
  assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 0, 0, 0]);
  w.add('a', answer(id, [{ type: 'text', text: FAIL }]));
  assert.deepStrictEqual(counts(await w.look()), [1, 0, 0, 1, 0, 1]);
  const [read, file] = use('Read', { file_path: '/notes/tests.log' });
  w.add('a', file + answer(read, PASS) + answer('nobody', PASS) + json({ type: 'user', message: { role: 'user', content: PASS } }) + json({ type: 'assistant', message: { content: [{ type: 'text', text: PASS }] } }));
  assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 1, 0, 1]);
});

test('a build with tests in it says no more than that it went well', async () => {
  const w = records();
  w.add('a', '\n');
  await w.look();
  const good = 'BUILD SUCCESSFUL in 3m 18s\n76 actionable tasks: 23 executed';
  w.add('a', ran('14 tests completed, 1 failed\nBUILD FAILED in 9s', './gradlew :app:testDebugUnitTest') + ran(good, './gradlew assembleDebug'));
  assert.deepStrictEqual(counts(await w.look()), [1, 0, 0, 1, 0, 1]);
  // Nor do these say that any tests ran.
  for (const none of ['./gradlew assembleDebug -x test', './gradlew build --exclude-task :app:test', './gradlew assemble | tee /tmp/latest.log', './gradlew test --dry-run', './gradlew test -m',
    './gradlew compileDebugUnitTestKotlin testClasses', './gradlew cleanTest', './gradlew assemble && echo test', 'echo gradle test', 'gradle.sh test', 'gradle '.repeat(2857)]) w.add('a', ran(good, none));
  const at = Date.now();
  assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 1, 0, 1]);
  assert.ok(Date.now() - at < 150, `${Date.now() - at} ms`);
  w.add('a', ran(good, 'cd app && ./gradlew --offline :app:testDebugUnitTest'));
  assert.deepStrictEqual(counts(await w.look()), [0, 1, 1, 0, 1, 0]);
  let took = 0;
  for (const all of ['"/opt/app/gradlew" -p /opt/app test 2>&1 | tail -5', 'timeout 900 gradle check', './gradlew.bat build', './gradlew assemble; ./gradlew :core:jvmTest --tests com.example.DoorTest', './gradlew allTests -x lint',
    '(cd app && ./gradlew test)', '{ ./gradlew test; }', 'if ./gradlew test; then echo good; fi', 'flock -w 900 /tmp/build.lock ./gradlew test', 'OUT=$(./gradlew test 2>&1)']) {
    w.add('a', ran(`BUILD SUCCESSFUL in ${++took}s`, all));
    assert.deepStrictEqual(counts(await w.look()), [0, 1, 0, 0, 1, 0], all);
  }
});

test('whatever stands where a word should is gone past, and nothing else in any record with it', async () => {
  const w = records();
  for (const name of ['a', 'b']) w.add(name, '\n');
  await w.look();
  const odd = { toString: 'x', valueOf: null };
  const deep = '['.repeat(60_000) + ']'.repeat(60_000);
  w.add('a', use(odd)[1] + use('Bash', { command: odd })[1] + use('Bash', 'make check')[1] + use('Bash', null)[1] + use('Bash', [1], odd)[1]
    + use('Bash', { command: 'DEEP' })[1].replace('"DEEP"', deep) + json({ message: { content: [null, 1, 'tool_use', { type: 'tool_result', tool_use_id: odd }] } }) + ran([odd, null, { text: odd }]) + ran(odd) + ran(FAIL));
  w.add('b', ran(FAIL));
  assert.deepStrictEqual(counts(await w.look()), [2, 0, 0, 2, 0, 1]);
});

test('everything else has its turn while many records are looked for', async () => {
  let turns = 0;
  let done = false;
  const work = createWork({ fileOf: (name) => { const until = performance.now() + 3; while (performance.now() < until); return `/${name}`; }, slice: async () => null });
  const others = () => { turns++; if (!done) setImmediate(others); };
  setImmediate(others);
  await work.look(Array.from({ length: 40 }, (_, i) => `s${i}`), 0);
  done = true;
  assert.ok(turns >= 8, `${turns}`);
});

test('a line that is still being written waits for its end, wherever it is cut', async () => {
  const w = records();
  w.add('a', '\n');
  await w.look();
  const all = Buffer.from(ran(`✘ Prüfung\n${FAIL}`));
  const seen = [];
  let had = Buffer.from(w.files['/a']);
  for (let at = 0; at < all.length; at += 7) {
    had = Buffer.concat([had, all.subarray(at, at + 7)]);
    w.files['/a'] = had;
    seen.push(counts(await w.look())[0]);
  }
  assert.strictEqual(seen.reduce((a, b) => a + b, 0), 1);
  assert.strictEqual(seen.at(-1), 1);
});

test('only the end is read of what is too much, and a line too long for that is gone past', async () => {
  const w = records(4000);
  w.add('a', '\n');
  await w.look();
  w.add('a', ran(FAIL) + ran('x'.repeat(1500)) + ran('y'.repeat(1500)) + ran(PASS));
  assert.deepStrictEqual(counts(await w.look()), [0, 1, 0, 0, 1, 0]);
  assert.ok(Math.max(...w.reads) <= 4000);
  w.add('a', json({ type: 'user', message: { content: [{ type: 'image', data: 'z'.repeat(9000) }] } }) + ran(FAIL));
  assert.deepStrictEqual(counts(await w.look()), [1, 0, 0, 1, 0, 1]);
  // One that is written slowly: nothing in it ends for a while.
  w.add('a', 'q'.repeat(9000));
  for (let i = 0; i < 4; i++) assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 1, 0, 1]);
  w.add('a', `\n${ran(PASS)}`);
  assert.deepStrictEqual(counts(await w.look()), [0, 1, 1, 0, 1, 0]);
});

test('a picture, a whole file or a request that has everything in it once more is not read', async () => {
  const w = records();
  w.add('a', '\n');
  await w.look();
  const long = ran(`${'a line of the log\n'.repeat(LINE_MAX / 16)}${FAIL}`);
  w.add('a', long + json({ type: 'api-request', message: JSON.parse(use('Edit')[1]).message }) + '{"type":"user","tool_use": broken\n' + json({ tool_use: 1 }) + json(null) + json({ message: null, x: 'tool_use' }));
  const { tools, tests } = await w.look();
  assert.deepStrictEqual([tools.edit, tests.red], [0, 0]);
});

test('a record that is another one now begins anew, and one that cannot be read keeps its place', async () => {
  const w = records();
  w.add('a', ran(PASS) + ran(PASS));
  await w.look();
  w.files['/a'] = ran(FAIL);
  assert.deepStrictEqual(counts(await w.look()), [0, 0, 0, 0, 0, 0]);
  const text = w.files['/a'];
  delete w.files['/a'];
  await w.look(['a']);
  w.files['/a'] = text + ran(FAIL);
  assert.deepStrictEqual(counts(await w.look()), [1, 0, 0, 1, 0, 1]);
});

test('commands that never answer are forgotten in time', async () => {
  const w = records();
  w.add('a', '\n');
  await w.look();
  const [first, line] = use('Bash', { command: 'sleep 1' });
  const [second, next] = use('Bash', { command: 'sleep 2' });
  w.add('a', line + next + Array.from({ length: OPEN_MAX - 1 }, () => use('Bash')[1]).join(''));
  await w.look();
  w.add('a', answer(first, FAIL) + answer(second, FAIL));
  assert.strictEqual((await w.look()).tests.red, 1);
});

test('nothing but numbers comes out of a look, whatever stands in the record', async () => {
  const w = records();
  w.add('secret-project', '\n');
  await w.look();
  w.add('secret-project', ran(`password hunter2\n${FAIL}`, 'npm test -- hunter2') + use('mcp__bank__hunter2')[1] + use('constructor')[1] + use('Read', { file_path: '/home/alex/hunter2' })[1]);
  const seen = await w.look();
  const numbers = (o) => Object.values(o).every((v) => (typeof v === 'object' ? numbers(v) : Number.isInteger(v)));
  assert.ok(numbers(seen), stringify(seen));
  assert.deepStrictEqual(Object.keys(seen.tools), TOOL_KINDS);
  assert.deepStrictEqual([seen.tools.read, seen.tools.command, seen.tests.red], [1, 1, 1]);
});
