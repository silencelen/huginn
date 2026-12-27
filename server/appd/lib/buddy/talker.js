'use strict';
/**
 * The buddy's voice: one sealed model call at a time, on the route its person
 * chose, and nothing raw ever leaves it.
 *
 *  - `plan` (the default): a sealed `claude -p` (sealed.js), run in a fresh,
 *    empty folder of its own with an allow-listed environment and the message on
 *    stdin. A run whose events show anything it could reach is thrown away, and so is
 *    a reply that holds the folder or the account's address.
 *    Claude Code uses the signed-in login, so the ACTIVE account pays.
 *  - `api`: the API lane (lib/apilane.js `call`), carrying the same two texts and
 *    nothing else. There is no fall-back to the plan when it fails: a person who
 *    picked the API lane picked it so as not to spend plan room, so a failed call
 *    is simply a quiet one.
 *
 * What leaves is cleaned first: a line through text.cleanLine, a treat's work
 * through works.parseWork, what it thinks of a day through mind.readThoughts, and
 * what it does now after all through again.readAgain. The
 * hub never sees what the model wrote.
 */

const fs = require('node:fs');
const path = require('node:path');
const { buildPrompt, apiRequest, sealedArgs, sealedEnv, readStream, usageOf } = require('./sealed');
const { cleanLine } = require('./text');
const { parseWork } = require('./works');
const { readThoughts, wordsOfAddress, callsThem } = require('./mind');
const { readAgain } = require('./again');
const { LANDS } = require('./outing');
const { spoken, isOurs, nowLines } = require('./world');
const { given } = require('./soul');

/** The tasks answered with one line, and the most letters of it that are kept. It is asked for less, so that few are cut (sealed.js TASKS). */
const LINE_TASKS = Object.freeze({ line: 110, greet: 110, learned: 120 });
/** What can come of a task where that is not every kind of work: a journey, or a trip to one of the lands. */
const KINDS_OF = Object.freeze({ trip: ['postcard'], ...Object.fromEntries(Object.keys(LANDS).map((to) => [to, ['painting', 'tune', 'postcard']])) });
/** The folder a call runs in starts with this, under the talker's own root. */
const CALL_PREFIX = 'call-';
/** A call is given up this long after its own limit, whatever became of the child. */
const STUCK_MS = 20_000;
/** The most a run may say: many times the longest work, with its thinking. */
const OUTPUT_MAX = 1024 * 1024;
const TOO_MUCH = 'ERR_CHILD_PROCESS_STDIO_MAXBUFFER';

/** Why a run that gave nothing to read failed, in words fit for a client. The log has the rest. */
function whyFailed(err) {
  if (err.code === 'ENOENT') return 'Claude Code was not found';
  if (err.code === TOO_MUCH) return 'it said far too much';
  if (err.killed) return 'it took too long';
  return 'the call was cut off';
}

/** What a failed run said for itself, on one line, for the log. */
function ownWords(r, s) {
  const code = r.err ? r.err.code || r.err.signal : null;
  return [code, s.detail || r.stderr].map((x) => String(x || '').replace(/\s+/g, ' ').trim().slice(0, 200)).filter(Boolean).join(': ');
}

/**
 * @param o.exec     (cmd, args, {input, cwd, env, timeout}) => Promise<{err, stdout, stderr}>
 *                   (the daemon's runJob: the child leads its own process group)
 * @param o.apiLane  lib/apilane.js createApiLane(), for the `api` route
 * @param o.tmpRoot  an absolute folder the calls' own folders are made in
 * @param o.env      the environment the allow-list is taken from
 * @param o.bin      the Claude Code command
 * @param o.addresses  () => the signed-in account's email addresses, as far as they are known: Claude Code tells them to every run
 */
function createTalker({ exec, apiLane = null, tmpRoot, env = process.env, bin = 'claude', addresses = () => [], log = () => { }, stuckMs = STUCK_MS } = {}) {
  if (typeof exec !== 'function') throw new TypeError('createTalker needs exec');
  if (typeof tmpRoot !== 'string' || !path.isAbsolute(tmpRoot)) throw new TypeError('tmpRoot must be an absolute path');
  let busy = false;
  let stopped = false;
  /** Those there are now. That nobody can say is no reason to say nothing. */
  function known() { try { return addresses().filter((a) => typeof a === 'string' && a.includes('@')); } catch { return []; } }

  /**
   * [p], or a failed run once [ms] have passed: a helper of the child's that got away
   * and holds its output open would otherwise keep the buddy busy for ever.
   */
  function within(p, ms) {
    let timer;
    const late = new Promise((resolve) => {
      timer = setTimeout(() => resolve({ err: Object.assign(new Error('gave no end'), { killed: true }), stdout: '', stderr: '' }), ms);
    });
    return Promise.race([p, late]).finally(() => clearTimeout(timer));
  }

  /** Folders a call left behind (a crash mid-call): removed before the first call. */
  function sweep() {
    let names = [];
    try { names = fs.readdirSync(tmpRoot); } catch { return 0; }
    let n = 0;
    for (const name of names) {
      if (!name.startsWith(CALL_PREFIX)) continue;
      try { fs.rmSync(path.join(tmpRoot, name), { recursive: true, force: true }); n++; } catch { /* next time */ }
    }
    return n;
  }

  /** @param own  the addresses known as the call goes out: another account may be the active one when it is back */
  async function viaPlan(prompt, own) {
    fs.mkdirSync(tmpRoot, { recursive: true, mode: 0o700 });
    const dir = fs.mkdtempSync(path.join(tmpRoot, CALL_PREFIX));
    try {
      const systemPromptFile = path.join(dir, 'system.md');
      fs.writeFileSync(systemPromptFile, prompt.system, { mode: 0o600 });
      const args = sealedArgs({ model: prompt.model.cli, effort: prompt.effort, systemPromptFile });
      const opts = { input: prompt.user, cwd: dir, env: sealedEnv(env, { maxTokens: prompt.maxTokens }), timeout: prompt.timeoutMs, maxBuffer: OUTPUT_MAX };
      const r = (await within(exec(bin, args, opts), prompt.timeoutMs + stuckMs)) || {};
      const s = readStream(r.stdout || '');
      if (s.init && !s.initOk) {
        log(`buddy: a call was thrown away, it was not sealed (${s.problems.join(', ')})`);
        return { ok: false, error: s.problems.join() === 'not signed in with a Claude plan' ? s.problems[0] : 'it was not sealed', usage: s.usage };
      }
      // What a run cut short had still to say is not known, so nothing it said is used.
      const short = !!r.err && (!!r.err.killed || r.err.code === TOO_MUCH);
      if (short || s.reply === null) {
        const none = 'no answer came back';
        const words = ownWords(r, s);
        if (words) log(`buddy: a call came to nothing (${words})`);
        return { ok: false, error: r.err && (short || !s.init || s.error === none) ? whyFailed(r.err) : (s.error || none), usage: s.usage };
      }
      if (tells(s.reply, [path.basename(dir), tmpRoot, ...own, ...known()])) {
        log('buddy: a reply was thrown away, it held this server\'s own folder or address');
        return { ok: false, error: 'it said something that was not its to say', usage: s.usage };
      }
      return { ok: true, reply: s.reply, usage: s.usage };
    } finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  }

  async function viaApi(prompt) {
    if (!apiLane || typeof apiLane.call !== 'function') return { ok: false, error: 'no api lane', usage: null };
    const r = await apiLane.call(prompt.user, { ...apiRequest(prompt), onFail: (why) => log(`buddy: the API lane gave no answer (${why})`) });
    if (!r) return { ok: false, error: 'the api lane gave no answer', usage: null };
    const usage = usageOf(r.usage);
    if (r.stopReason === 'refusal') return { ok: false, error: 'refused', usage };
    if (!r.text) return { ok: false, error: 'empty reply', usage };
    return { ok: true, reply: r.text, usage };
  }

  /**
   * One call. Never throws.
   * @param input { soul, memory, now, snapshot, task, day, offers, why, route: 'plan' | 'api' }
   * @returns {{ ok: true, text?: string, work?: object, thoughts?: object, turn?: object, usage, route, task }
   *         | { ok: false, error: string, usage?, route, task }}
   */
  async function say({ soul, memory = [], now, snapshot, task, day, offers, why, route = 'plan' } = {}) {
    const lane = route === 'api' ? 'api' : 'plan';
    if (stopped) return { ok: false, error: 'stopping', route: lane, task };
    if (busy) return { ok: false, error: 'busy', route: lane, task };
    let prompt;
    try { prompt = buildPrompt({ soul, memory, now, snapshot, task, day, offers, why }); } catch (e) {
      return { ok: false, error: `bad prompt: ${String((e && e.message) || e).slice(0, 120)}`, route: lane, task };
    }
    busy = true;
    try {
      const own = known();
      const raw = lane === 'api' ? await viaApi(prompt) : await viaPlan(prompt, own);
      if (!raw.ok) return { ok: false, error: raw.error, usage: raw.usage || null, route: lane, task };
      const theirs = [...own, ...known()].flatMap(wordsOfAddress);
      const words = { told: [given(soul), ...nowLines(now, snapshot)].join('\n'), asked: `${prompt.system}\n${prompt.user}` };
      const NAMED = 'it called its person by a name that nobody told it';
      if (LINE_TASKS[task]) {
        // The first line of its soul is its name.
        const text = cleanLine(spoken(raw.reply, (/^# (.+)/.exec(soul) || [])[1]), LINE_TASKS[task], { spoken: true });
        if (!text) return { ok: false, error: 'nothing left after cleaning', usage: raw.usage, route: lane, task };
        if (isOurs(text)) return { ok: false, error: 'it spoke of something from outside its garden', usage: raw.usage, route: lane, task };
        if (callsThem(text, theirs, words)) return { ok: false, error: NAMED, usage: raw.usage, route: lane, task };
        return { ok: true, text, usage: raw.usage, route: lane, task };
      }
      if (task === 'day') {
        // While nobody can say whether a name is its person's own, it gives them none.
        const thoughts = readThoughts(raw.reply, day, { theirs: own.length || known().length ? theirs : null, words });
        return thoughts ? { ok: true, thoughts, usage: raw.usage, route: lane, task } : { ok: false, error: 'nothing left after cleaning', usage: raw.usage, route: lane, task };
      }
      if (task === 'again') {
        const turn = readAgain(raw.reply, offers);
        if (turn && callsThem(turn.says, theirs, words)) turn.says = null;
        return turn ? { ok: true, turn, usage: raw.usage, route: lane, task } : { ok: false, error: 'it did not say what it does', usage: raw.usage, route: lane, task };
      }
      const [what, size] = task.split(':');
      const w = parseWork(raw.reply, size, KINDS_OF[what]);
      if (!w.ok) return { ok: false, error: `work refused: ${w.why}`, usage: raw.usage, route: lane, task };
      // What goes with a postcard is said to them, as any line is.
      if ([w.work.title, w.work.body].some((v) => callsThem(v, theirs, { ...words, work: true })) || callsThem(w.work.tale, theirs, words)) return { ok: false, error: `work refused: ${NAMED}`, usage: raw.usage, route: lane, task };
      return { ok: true, work: w.work, usage: raw.usage, route: lane, task };
    } catch (e) {
      // The message may name a folder of the server's, so it goes to the log alone.
      log(`buddy: a call could not be made: ${(e && e.message) || e}`);
      return { ok: false, error: 'the call could not be made', route: lane, task };
    } finally {
      busy = false;
    }
  }

  /** The most dollars this call could cost on the API lane, or null without one. */
  function mostUsd({ soul, memory = [], now, snapshot, task, day, offers, why }) {
    if (!apiLane || typeof apiLane.mostUsd !== 'function') return null;
    const prompt = buildPrompt({ soul, memory, now, snapshot, task, day, offers, why });
    return apiLane.mostUsd(prompt.user, apiRequest(prompt));
  }

  return { say, sweep, mostUsd, busy: () => busy, tmpRoot, /** The daemon is stopping: no new call. */ stop: () => { stopped = true; } };
}

/** Whether [reply] holds one of [secrets], however JSON, a capital or a wide letter may have changed it. */
function tells(reply, secrets) {
  const flat = reply.normalize('NFKC').replace(/\\\//g, '/').toLowerCase();
  return secrets.some((s) => typeof s === 'string' && s && flat.includes(s.toLowerCase()));
}

module.exports = { createTalker, LINE_TASKS, CALL_PREFIX, STUCK_MS };
