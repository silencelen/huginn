'use strict';
// API lane — one-shot, tool-free model calls paid from an Anthropic API key
// instead of the Claude subscription's 5-hour / weekly windows.
//
// Why it exists: Max plans include a monthly Claude Platform API credit (since
// 2026-10-07). That credit pays for the Messages API but NOT for Claude Code, so
// the caged `claude -p --tools ''` calls this daemon makes (suggested replies)
// spend subscription headroom on work that needs no harness at all. Moved here,
// they cost a fraction of a cent and leave the windows to the sessions.
//
// It is OFF unless `HUGINN_API_KEY_FILE` names a readable file holding the key —
// either the bare key, or (with `HUGINN_API_KEY_VAR=NAME`) a shell env-file whose
// `NAME=value` line holds it, so an existing secrets file is used in place rather
// than the key being copied somewhere new.
// The key is read from a file, never from the environment, and never as
// ANTHROPIC_API_KEY: a `claude` child inheriting that name abandons the
// subscription login for the key — and Claude Code is exactly what the credit
// does not cover.
//
// Every failure — no key, the local monthly cap reached, a ledger that cannot be
// saved, a network error, a non-2xx, an unparseable body — returns `null`, and the
// caller falls back to the `claude -p` path it always had. The local cap
// (`HUGINN_API_MONTHLY_USD`, default $5) is a ceiling this daemon enforces in its own
// ledger, so a forgotten card or auto-reload on the Console side cannot turn a
// suggestion feature into a bill. A call is in the ledger, on disk, before it is sent,
// at the most it can cost, and at what the API says it did cost afterwards: a stop, a
// lost connection, a full disk or another call in between cannot get past the ceiling.

const fs = require('fs');
const path = require('path');

const API_BASE = process.env.HUGINN_API_BASE || 'https://api.anthropic.com';
const DEFAULT_MODEL = 'claude-haiku-5-5';
/** The beta a request with `fallbacks` needs (the `'default'` form takes this one). */
const FALLBACK_BETA = 'server-side-fallback-2026-07-01';

/**
 * USD per million tokens, list price (platform.claude.com pricing, 2026-12-23), for
 * the models asked for and the ones a refused request may fall back to.
 */
const PRICES = {
  // For a prompt of up to 100,000 tokens, far more than anything here sends.
  'claude-haiku-5-5': { in: 0.10, out: 0.50 },
  'claude-sonnet-5-6': { in: 2, out: 10 },
  'claude-sonnet-5-5': { in: 2, out: 10 },
  'claude-sonnet-5': { in: 2, out: 10 },
  'claude-opus-5-6': { in: 4, out: 20 },
  'claude-opus-5-5': { in: 4, out: 20 },
  'claude-opus-5': { in: 5, out: 25 },
  'claude-opus-4-8': { in: 5, out: 25 },
};
/** What a fallback is counted as before it is known which model answered. */
const DEAREST = 'claude-opus-4-8';
const DEFAULT_CAP_USD = 5;

function monthOf(now) {
  const d = new Date(now);
  return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, '0')}`;
}

/** Cost of one response's `usage`, at list price. Unknown model → priced as Opus 5.5. */
function costOf(model, usage) {
  const p = PRICES[model] || PRICES['claude-opus-5-5'];
  const inTok = (usage && (usage.input_tokens || 0) + (usage.cache_creation_input_tokens || 0)
    + (usage.cache_read_input_tokens || 0)) || 0;
  const outTok = (usage && usage.output_tokens) || 0;
  return (inTok * p.in + outTok * p.out) / 1e6;
}

/**
 * What a whole answer cost. After a fallback, usage.iterations lists every attempt,
 * each billed at its own model's price; the dearer reading of the two is charged.
 */
function costOfAnswer(model, usage) {
  const parts = usage && Array.isArray(usage.iterations) ? usage.iterations : [];
  return Math.max(costOf(model, usage), parts.reduce((sum, it) => sum + costOf((it && it.model) || model, it), 0));
}

/** The most a request can cost: a token for every two letters sent (they are nearer four), and all the tokens it may answer with. */
function worstCost(model, body, maxTokens) {
  return costOf(model, { input_tokens: Math.ceil(Buffer.byteLength(body) / 2), output_tokens: maxTokens });
}

/**
 * The monthly ceiling: a number, also with a dollar sign, "USD" or a decimal comma. Below
 * zero is zero, which sends nothing. What cannot be read is the default, never "no
 * ceiling", and the log says so.
 */
function capOf(text, log = () => { }) {
  const said = String(text === undefined ? '' : text).trim();
  if (!said) return DEFAULT_CAP_USD;
  const plain = said.replace(/^\$\s*/, '').replace(/\s*(?:\$|usd)$/i, '').replace(/^(-?\d+),(\d{1,2})$/, '$1.$2');
  const n = Number(plain || NaN);
  if (Number.isFinite(n)) return Math.max(0, n);
  log(`api lane: HUGINN_API_MONTHLY_USD is not an amount of money; the ceiling is $${DEFAULT_CAP_USD}`);
  return DEFAULT_CAP_USD;
}

const codeOf = (e) => String((e && ((e.cause && e.cause.code) || e.code)) || '');

const NEVER_LEFT_RE = /^(?:ENOTFOUND|EAI_AGAIN|ECONNREFUSED|EHOSTUNREACH|ENETUNREACH|UND_ERR_CONNECT_TIMEOUT|ERR_SOCKET_CONNECTION_TIMEOUT|(?:CERT|ERR_TLS|DEPTH_ZERO|SELF_SIGNED|UNABLE_TO)_.*)$/;
/**
 * Whether [e] is from before a request had left: then nothing is owed, and after any other
 * error nobody knows. A name with several addresses fails with an error for each of them, and
 * a connection that took too long has the code of an answer that did: `syscall` tells them apart.
 */
function neverLeft(e) {
  const why = (e && e.cause) || e;
  const each = why && Array.isArray(why.errors) && why.errors.length ? why.errors : [why];
  return each.every((x) => !!x && (x.syscall === 'connect' || NEVER_LEFT_RE.test(String(x.code || ''))));
}

/** Whether a failed answer says the request was turned away. After any other nobody knows what was done, or is owed. */
const turnedAway = (status) => status < 500 || status === 503 || status === 529;

/** The months that stay in the ledger beside the one that counts. */
const MONTHS_KEPT = 6;

/**
 * The ledger with this month's line on top. The others stay in it: a clock that is wrong for
 * a while (at the start of a server that has none of its own) wipes nothing that way. No file is
 * a first call, and one that makes no sense starts the month over. One that cannot be read
 * throws: what has been spent is then not known, which is not the same as nothing.
 */
function readLedger(file, now) {
  const month = monthOf(now);
  let saved = null;
  try { saved = JSON.parse(fs.readFileSync(file, 'utf8')); } catch (e) {
    if (e.code && e.code !== 'ENOENT') throw e;
  }
  const lines = [saved, ...(saved && Array.isArray(saved.before) ? saved.before : [])]
    .filter((l) => l && typeof l.month === 'string' && Number.isFinite(l.usd))
    .map((l) => ({ month: l.month, usd: l.usd, calls: Number(l.calls) || 0 }));
  return {
    ...(lines.find((l) => l.month === month) || { month, usd: 0, calls: 0 }),
    before: lines.filter((l) => l.month !== month).slice(0, MONTHS_KEPT),
  };
}

function writeLedger(file, ledger) {
  const tmp = `${file}.tmp`;
  fs.writeFileSync(tmp, JSON.stringify(ledger));
  fs.renameSync(tmp, file);
}

function readKey(keyFile, varName) {
  if (!keyFile) return null;
  let raw;
  try { raw = fs.readFileSync(keyFile, 'utf8'); } catch { return null; }
  if (!varName) return raw.trim() || null;
  for (const line of raw.split('\n')) {
    const m = /^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$/.exec(line);
    if (!m || m[1] !== varName) continue;
    const v = m[2].trim().replace(/^(['"])(.*)\1$/, '$2');
    return v || null;
  }
  return null;
}

/**
 * @param opts.dataDir   where the spend ledger lives
 * @param opts.env       process.env (injectable for tests)
 * @param opts.now       () => ms
 * @param opts.fetchImpl fetch (injectable for tests)
 * @param opts.log       told when the ceiling cannot be read, or the ledger cannot be saved
 */
function createApiLane({ dataDir, env = process.env, now = Date.now, fetchImpl = fetch, log = () => { } } = {}) {
  const keyFile = env.HUGINN_API_KEY_FILE || '';
  const keyVar = env.HUGINN_API_KEY_VAR || '';
  const capUsd = capOf(env.HUGINN_API_MONTHLY_USD, log);
  const ledgerFile = path.join(dataDir, 'api-lane-spend.json');

  let failing = false;
  /** One change to the ledger, unless [change] says no. @returns the month it went into once it is saved, or null. */
  function enter(change) {
    try {
      const l = readLedger(ledgerFile, now());
      if (change(l) === false) return null;
      writeLedger(ledgerFile, l);
      failing = false;
      return l.month;
    } catch (e) {
      if (!failing) log(`api lane: its spend could not be saved (${codeOf(e) || 'failed'}); it sends nothing until it can be`);
      failing = true;
      return null;
    }
  }

  /** The request for one user turn as it is sent, and the most it can cost. */
  function requestFor(prompt, { model = DEFAULT_MODEL, maxTokens = 300, system, thinking, effort, fallbacks } = {}) {
    // ⚠ THINKING OFF BY DEFAULT. Haiku 5.5 thinks by default (measured 2026-10-11):
    // on a 200-token budget it spent 175 thinking and returned a truncated line,
    // sometimes no text at all — a charged call that then fell back to the CLI.
    // A one-shot rewrite needs no reasoning. A model that refuses a disabled-
    // thinking request (Opus 5.5 does) gets a 400 here, i.e. null, i.e. the
    // CLI path — never a wrong answer — unless its caller passes `thinking: null`.
    const req = { model, max_tokens: maxTokens };
    if (typeof system === 'string' && system) req.system = system;
    const think = thinking === undefined ? { type: 'disabled' } : thinking;
    if (think) req.thinking = think;
    if (typeof effort === 'string' && effort) req.output_config = { effort };
    if (fallbacks) req.fallbacks = fallbacks;
    req.messages = [{ role: 'user', content: prompt }];
    const body = JSON.stringify(req);
    return { body, worst: worstCost(model, body, maxTokens) + (fallbacks ? worstCost(DEAREST, body, maxTokens) : 0) };
  }

  /** What it is set to and what this month has cost: `spentUsd` is null while that cannot be read. */
  function status() {
    let l = { usd: null, calls: null };
    try { l = readLedger(ledgerFile, now()); } catch { /* not known */ }
    return { enabled: !!readKey(keyFile, keyVar), capUsd, month: monthOf(now()), spentUsd: l.usd, calls: l.calls };
  }

  /**
   * One user-turn call, with the whole answer: `{ text, usage, model, stopReason }`,
   * or null on any failure before an answer (no key, the cap, the network, a
   * non-2xx, an unparseable body). `text` may be '' (a refusal): that call was
   * still made, and is charged. Never throws.
   *
   * Beyond complete()'s options, each optional and absent from the request unless given:
   *   system     a system prompt
   *   thinking   the thinking setting. Unset, it is `{type: 'disabled'}`, as complete()
   *              has always sent; null leaves it out, for a model that refuses
   *              disabled thinking (Sonnet and Opus answer it with a 400 from 5.5 on).
   *   effort     output_config.effort, which is what keeps such a model's thinking small
   *   fallbacks  the server-side refusal fallback ('default', or a list of models),
   *              sent with its beta header
   *   onFail     told why there is no answer, in a few words, for a log
   */
  async function call(prompt, options = {}) {
    const { model = DEFAULT_MODEL, timeoutMs = 20_000, fallbacks, onFail = () => { } } = options;
    const key = readKey(keyFile, keyVar);
    if (!key) { onFail('no key'); return null; }
    const { body: sent, worst } = requestFor(prompt, options);
    const headers = {
      'x-api-key': key,
      'anthropic-version': '2023-06-01',
      'content-type': 'application/json',
    };
    if (fallbacks) headers['anthropic-beta'] = FALLBACK_BETA;
    let why = 'what it costs could not be saved first';
    const booked = enter((l) => {
      // A ceiling, not a mark to stop after: a request that could go past it is not sent.
      if (l.usd >= capUsd || l.usd + worst > capUsd) { why = `it could pass the month's ceiling of $${capUsd}`; return false; }
      l.usd += worst;
      l.calls += 1;
      return true;
    });
    // Nor is one the file does not hold: a restart would forget it, and allow as much again.
    if (!booked) { onFail(why); return null; }
    /**
     * What it did cost, in place of the most it could: in a new month there is nothing to replace,
     * and where it cannot be saved the most stays counted.
     */
    const settle = (usd, calls = 0) => enter((l) => {
      const here = l.month === booked;
      l.usd = Math.max(0, l.usd + usd - (here ? worst : 0));
      if (here) l.calls += calls;
    });
    const ctl = new AbortController();
    let cutOff = false;
    const timer = setTimeout(() => { cutOff = true; ctl.abort(); }, timeoutMs);
    try {
      const resp = await fetchImpl(`${API_BASE}/v1/messages`, {
        method: 'POST',
        signal: ctl.signal,
        headers,
        body: sent,
      });
      if (!resp.ok) { if (turnedAway(resp.status)) settle(0, -1); onFail(`HTTP ${resp.status}`); return null; }
      const body = await resp.json();
      // Charge what the API says was used, even if the text turns out unusable.
      if (body.usage) settle(costOfAnswer(body.model || model, body.usage));
      const text = (body.content || []).filter((b) => b && b.type === 'text').map((b) => b.text).join('');
      return { text, usage: body.usage || null, model: body.model || model, stopReason: body.stop_reason || null };
    } catch (e) {
      // Once it may have been read, nobody will say what it cost: the most stays counted.
      if (!cutOff && neverLeft(e)) settle(0, -1);
      onFail(cutOff ? 'it took too long' : codeOf(e) || String((e && e.message) || e).slice(0, 80));
      return null;
    } finally {
      clearTimeout(timer);
    }
  }

  /**
   * One user-turn completion. Resolves to the text, or null on ANY failure
   * (the caller's fallback is the signal, so this never throws).
   */
  async function complete(prompt, { model = DEFAULT_MODEL, maxTokens = 300, timeoutMs = 20_000 } = {}) {
    const r = await call(prompt, { model, maxTokens, timeoutMs });
    return (r && r.text) || null;
  }

  /** The most dollars a call with these options can cost: what has to fit under the ceiling before it is sent. */
  const mostUsd = (prompt, options) => requestFor(prompt, options).worst;

  return { call, complete, status, mostUsd };
}

module.exports = { createApiLane, costOf, costOfAnswer, worstCost, capOf, monthOf, PRICES, DEFAULT_MODEL, DEFAULT_CAP_USD, FALLBACK_BETA };
