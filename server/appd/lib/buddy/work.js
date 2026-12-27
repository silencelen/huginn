'use strict';
/**
 * What the sessions' own records tell of the work in them, and only this: how often each kind of tool was used, and
 * how the tests went that were run there. What was run, read or said is looked at here and goes no further: a look
 * answers with counts, and feed.js takes nothing else.
 *
 * A record is read from where the last look at it ended, and the first time from its end: what was there before is no
 * news. A line that is still being written is read the next time.
 */

const { TOOL_KINDS } = require('./feed');

const KIND_OF = Object.freeze({
  Read: 'read', Grep: 'read', Glob: 'read', LS: 'read', NotebookRead: 'read',
  Edit: 'edit', Write: 'edit', MultiEdit: 'edit', NotebookEdit: 'edit',
  Bash: 'command', PowerShell: 'command', BashOutput: 'command', TaskOutput: 'command',
  WebFetch: 'web', WebSearch: 'web',
  Agent: 'agent', Task: 'agent', Workflow: 'agent',
});

/** So much of a record is read at once. When there is more that is new, only the end of it is looked at. */
const MOST = 2 * 1024 * 1024;
/** A line longer than this has a picture in it, or a whole file: a command says less. */
const LINE_MAX = 256 * 1024;
/** So much of the end of what a command said: test runners say last how it went. */
const SAID_MAX = 20_000;
/** Commands of one session whose answers are still to come. */
const OPEN_MAX = 64;
/** Everything else in the daemon waits no longer than this for a look, however much is new. */
const HOLD_MS = 8;
/** For so long the last run says how a session's tests stand: with a longer time in between it is about something else. */
const STANDS_MS = 10 * 60_000;

/** The lines in which test runners say how many tests failed and passed, each as that one prints it. */
const SUMMARIES = [
  /^(?:#|ℹ) (?:pass|fail|cancelled) \d+$/,                                        // node
  /^Tests: .*\b\d+ total$/,                                                       // jest
  /^ *Tests {2,}.*\(\d+\)$/,                                                      // vitest
  /^ +\d+ (?:passing|failing)\b/,                                                 // mocha
  /^ +\d+ (?:passed|failed)(?: \([\d.]+(?:ms|[smh])\))?$/,                         // playwright
  /^ *\d+ (?:pass|fail)$/,                                                        // bun
  /^=* ?\d+ (?:passed|failed|errors?)\b.* in \d[\d.]*s\b/,                        // pytest
  /^test result: (?:ok|FAILED)\. \d+ passed; \d+ failed/,                         // cargo
  /^ *Summary \[ *[\d.]+s\] \d+ tests? run: /,                                     // cargo nextest
  /^(?:ok|FAILED) \| \d+ passed.* \| \d+ failed/,                                 // deno
  /^(?:\d+ doctests?, )?\d+ (?:tests?|examples?|specs?|runs)(?: completed)?, (?:\d+ assertions, )?\d+ (?:failed|failures?)\b/,   // gradle, rspec, minitest, exunit
  /^(?:\[\w+\] +)?Tests run: \d+, +Failures: \d+/,                                // junit, maven
  /^Tests: \d+, Assertions: \d+/,                                                 // phpunit
  /^ *(?:Passed|Failed)! +- Failed: +\d+, Passed: +\d+/,                          // dotnet
  /^Test summary: total: \d+, failed: \d+/,                                       // dotnet, since 9
  /^\s*Executed \d+ tests?, with (?:\d+ tests? skipped and )?\d+ failures?/,      // xctest
  /^\d+% tests passed, \d+ tests failed out of \d+/,                              // ctest
];
const BAD = /(\d+) (?:tests? )?(?:failed|failing|failures?|fail|errors?)\b|\b(?:[Ff]ailed|Failures|Errors): +(\d+)|\b(?:fail|cancelled) (\d+)$/g;
const GOOD = /(\d+) (?:passed|passing|pass|tests?|examples?|specs?|runs)\b|\b(?:Passed|succeeded|Tests run|Tests): +(\d+)|\bpass (\d+)$|^(\d+)% tests passed/g;
/** And where one says it in a word: go, vitest, unittest, phpunit, xcodebuild, gradle, swift, flutter. */
const RED = /^(?:FAIL(?:\s+(?:\|\S+\| )?\S+[./]|$)|--- FAIL: |FAILED \((?:failures|errors)=|FAILURES!+$|\*\* TEST FAILED \*\*|> There were failing tests|\S+ Test run with \d+ tests?\b.* failed after |\d\d:\d\d \+\d+.* -\d+: Some tests failed)/;
const GREEN = /^(?:ok\s+\S+\s+(?:\d[\d.]*s|\(cached\))|OK \(\d+ tests?\b|Ran [1-9]\d* tests? in |\*\* TEST SUCCEEDED \*\*|\S+ Test run with [1-9]\d* tests?\b.* passed after |\d\d:\d\d \+\d+.*: All tests passed!)/;
/** Gradle says no more than this when they passed, the same as of anything else it built: what it was asked for tells the two apart. */
const BUILT = /^BUILD SUCCESSFUL in /;
/** The lines in which they say how long it took: no two runs take the same. */
const TOOK = /^(?:(?:#|ℹ) duration_ms \d|Time: +\d| *Duration +\d|BUILD (?:SUCCESSFUL|FAILED) in )/;
/** So many of the last lines that say how a run went tell it from another one. */
const KNOWN_BY = 4;
/** So many runs of a session are known again by what is shown of them. */
const RUNS_KNOWN = 8;

const GRADLE = /(?:^|[\\/])gradlew?(?:\.bat)?$/;
/** What can stand before a command that is run all the same. */
const RUNS_IT = /^(?:\w+=.*|timeout|nice|nohup|time|env|exec|sudo|sh|bash|if|elif|then|else|while|until|do|!|-.*|[\d.]+[smh]?)$/;
/** Commands that show what is there already, and those that come with them: none of these runs any tests. */
const SHOWS = new Set('cat tac head tail less more bat grep egrep fgrep zgrep rg ag sed awk cut tr sort uniq wc nl column jq cd echo printf ls stat date pwd true false test [ [[ sleep wait read for done fi'.split(' '));
const TEST_TASK = /(?:^|:)(?:test|(?!clean)\w*Tests?)$/;
const HAS_TESTS = /(?:^|:)(?:check|build)$/;

/** Whether [command] only shows what is there already: the end of a log, say. */
function onlyShows(command) {
  return command.replace(/'[^']*'|"[^"]*"/g, '_').split(/[|;&\n(){}`]/).every((part) => {
    const word = part.trim().split(/\s+/).find((w) => !RUNS_IT.test(w));
    return !word || word.startsWith('#') || word === '$' || /^\d*[<>]/.test(word) || SHOWS.has(word.replace(/^.*\//, ''));
  });
}

/** Whether [command] has gradle run tests: a task that runs them, or one they are a part of. Not one that is left out, nor one that only compiles them. */
function forTests(command) {
  return command.replace(/["']/g, '').split(/[|;&<>\n(){}]/).some((part) => {
    const words = part.trim().split(/\s+/);
    const at = words.findIndex((w) => GRADLE.test(w));
    const before = words.slice(0, Math.max(0, at));
    if (at < 0 || !(before.includes('flock') || before.every((w) => RUNS_IT.test(w))) || words.some((w) => w === '-m' || w === '--dry-run')) return false;
    const asked = words.slice(at + 1);
    const isOut = (_, i) => asked[i - 1] === '-x' || asked[i - 1] === '--exclude-task';
    const without = asked.filter(isOut).some((w) => TEST_TASK.test(w));
    return asked.some((w, i) => !isOut(w, i) && (TEST_TASK.test(w) || (!without && HAS_TESTS.test(w))));
  });
}

// eslint-disable-next-line no-control-regex
const COLOURS = /\u001b\[[\d;]*m/g;
const some = (line, what) => [...line.matchAll(what)].some((m) => Number(m.slice(1).find((n) => n !== undefined)) > 0);

/**
 * What a command [said] of the tests it ran: null when it ran none, else `how` they went, 'red' when any failed and 'green'
 * when all there were passed, and the lines that run is known `by` when it is looked at once more.
 * @param built  whether it was a build with tests in it: one that says no more than that it went well has run them
 */
function testsIn(said, built = false) {
  let how = null;
  const by = [];
  for (const line of said.slice(-SAID_MAX).replace(COLOURS, '').split(/\r?\n|\r/)) {
    if (line.length < 4 || line.length > 400) continue;
    const sums = SUMMARIES.some((s) => s.test(line));
    const red = RED.test(line) || (sums && some(line, BAD));
    const green = !red && (GREEN.test(line) || (built && BUILT.test(line)) || (sums && some(line, GOOD)));
    if (red) how = 'red'; else if (green && !how) how = 'green';
    if (red || green || TOOK.test(line)) by.push(line);
  }
  return how && { how, by: by.slice(-KNOWN_BY) };
}

const isIn = (few, many) => few.every((line) => many.includes(line));
/**
 * Which of the [runs] of a session, the last one last, is the one that was just told of `by` these lines; none when it is
 * a new one. What only shows a log ([shown]) can be about any of them, and show more of it than before, or less. It is
 * another one when more is seen of it now, and that went the other way. And so it is when all have passed after some had
 * failed: they say the same then as they did before that, and only how long they took tells the two apart.
 */
function knownRun(runs, { how, by }, shown) {
  const last = runs.at(-1);
  if (shown && how === 'green' && last && last.how === 'red' && !by.some((line) => TOOK.test(line))) return undefined;
  if (shown) return runs.findLast((r) => isIn(by, r.by) || (r.how === how && isIn(r.by, by)));
  return last && last.by.length === by.length && isIn(by, last.by) ? last : undefined;
}

const textOf = (content) => (typeof content === 'string' ? content : Array.isArray(content) ? content.map((c) => (c && typeof c.text === 'string' ? c.text : '')).join('\n') : '');

const REQUEST = Buffer.from('"api-request"');
const USE = Buffer.from('"tool_use"');
const RESULT = Buffer.from('"tool_result"');
/** Whether there can be anything in this line. A request has all the lines before it once more: its kind is the first thing in it. */
const worthReading = (line) => line.length <= LINE_MAX && !line.subarray(0, 40).includes(REQUEST) && (line.includes(USE) || line.includes(RESULT));

/**
 * Reads one line of a record, and stops after each answer in it. [open] are the commands of this session that have not
 * answered yet, by their ids, and of each whether it is a build with tests in it, and whether it only shows what is there
 * already; [used] and [ran] take what there is in the line. Whatever else may stand where a word should is gone past.
 */
function* readLine(line, open, { used, ran }) {
  if (!worthReading(line)) return;
  let content;
  try { ({ message: { content } } = JSON.parse(line.toString('utf8'))); } catch { return; }
  for (const c of Array.isArray(content) ? content : []) {
    if (c && c.type === 'tool_use' && typeof c.name === 'string' && Object.hasOwn(KIND_OF, c.name)) {
      const kind = KIND_OF[c.name];
      used(kind);
      if (kind !== 'command') continue;
      const { command } = c.input || {};
      // One without a command asks what another one, in the background, has said so far.
      const words = typeof command === 'string' ? command.slice(0, SAID_MAX) : '';
      open.set(c.id, { built: forTests(words), shows: onlyShows(words) });
      if (open.size > OPEN_MAX) open.delete(open.keys().next().value);
    } else if (c && c.type === 'tool_result' && open.has(c.tool_use_id)) {
      const { built, shows } = open.get(c.tool_use_id);
      const run = testsIn(textOf(c.content), built);
      open.delete(c.tool_use_id);
      if (run) ran(run, shows);
      yield;
    }
  }
}

/**
 * @param o.fileOf  (session) => the path of its record, or null
 * @param o.slice   (file, from, max) => { buf, size, start }, read off the event loop: at most [max] bytes from [from] on,
 *                  or from the end when that is before it. null: it cannot be read.
 */
function createWork({ fileOf, slice, most = MOST }) {
  /**
   * Of each record: up to where it has been read (`at`), the commands in it that have not answered yet (`open`), and of the
   * tests that were run there the last `runs` (`how` each went, and what it is known `by`), `when` the last one of them was
   * told of, and how many failed since any passed (`reds`).
   */
  let known = new Map();

  /** Lets everything else in the daemon have its turn when this has gone on for HOLD_MS. */
  function turns() {
    let since = performance.now();
    return async () => {
      if (performance.now() - since <= HOLD_MS) return;
      await new Promise((ok) => setImmediate(ok));
      since = performance.now();
    };
  }

  async function read(file, was, up, out, turn) {
    let s = await slice(file, was ? was.at : Infinity, most);
    if (!s) return was;
    // Another one is in its place.
    if (!was || s.size < was.at) return { at: s.size, open: new Map(), runs: [], when: null, reds: 0 };
    let from = 0;
    if (s.size - was.at > most) {
      s = await slice(file, s.size - most, most);
      if (!s) return was;
      from = s.buf.indexOf(10) + 1;
    }
    const is = { ...was };
    const into = {
      used: (kind) => { out.tools[kind] += 1; },
      ran: (run, shown) => {
        const known = knownRun(is.runs, run, shown);
        // Somebody reads on in what the last one said. One from before that says nothing of how they stand.
        if (!known || known === is.runs.at(-1)) is.when = up;
        if (known) {
          is.runs = is.runs.map((r) => (r === known ? { ...r, by: [...new Set([...r.by, ...run.by])].slice(-2 * KNOWN_BY) } : r));
          return;
        }
        const { how } = run;
        out.tests[how] += 1;
        if (how === 'green' && is.reds) out.tests.mended += 1;
        Object.assign(is, { runs: [...is.runs, run].slice(-RUNS_KNOWN), reds: how === 'red' ? is.reds + 1 : 0 });
      },
    };
    const end = s.buf.lastIndexOf(10) + 1;
    for (let at = from; at < end;) {
      await turn();
      const stop = s.buf.indexOf(10, at);
      for (const _ of readLine(s.buf.subarray(at, stop), is.open, into)) await turn(); // eslint-disable-line no-unused-vars
      at = stop + 1;
    }
    // A line longer than all that is read at once is gone past.
    is.at = s.start + (end || (s.buf.length === most ? most : 0));
    return is;
  }

  return {
    /**
     * What is new since the last look, and how the tests stand now.
     * @param sessions  the names of all there are: one that is left out is forgotten
     * @param up        ms of a clock that only goes forward
     * @returns {{ tools: object, tests: { red, green, mended, failing, passing, streak } }}  counts: of each kind of tool; of
     *            test runs that failed, that passed, and that passed after some that had not; of sessions whose tests fail
     *            now, and pass; and the most runs that failed one after another in any of them
     */
    async look(sessions, up) {
      const out = { tools: Object.fromEntries(TOOL_KINDS.map((k) => [k, 0])), tests: { red: 0, green: 0, mended: 0, failing: 0, passing: 0, streak: 0 } };
      const now = new Map();
      const turn = turns();
      for (const session of sessions) {
        await turn();
        const file = fileOf(session);
        const is = file && !now.has(file) && await read(file, known.get(file), up, out, turn);
        if (is) now.set(file, is);
      }
      known = now;
      for (const { runs, when, reds } of now.values()) {
        if (!runs.length || up - when > STANDS_MS) continue;
        out.tests[runs.at(-1).how === 'red' ? 'failing' : 'passing'] += 1;
        out.tests.streak = Math.max(out.tests.streak, reds);
      }
      return out;
    },
  };
}

module.exports = { KIND_OF, MOST, LINE_MAX, OPEN_MAX, STANDS_MS, testsIn, createWork };
