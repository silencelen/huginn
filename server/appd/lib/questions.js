'use strict';
// The request registry: what a session is asking right now, as REQUESTS rather
// than as a pane shape.
//
// Claude Code 2.1.306 runs a `PermissionRequest` hook for every tool prompt —
// AskUserQuestion, ExitPlanMode, Bash, Edit, MCP tools, all of them — and a hook
// that prints a decision answers the prompt: `allow` (with `updatedInput`, and
// `updatedPermissions` for "always allow") or `deny` (`message`, `interrupt`).
// hooks/huginn-permission-hook parks every such prompt as a file under
// `.perm/<session>/` and waits; this module turns those files, together with the
// AskUserQuestion / ExitPlanMode sidecars huginn-claude-title writes, into the
// list the apps show and answer:
//
//   Q = { id, kind: "ask"|"permission"|"plan"|"session", toolName, agentId?, agentType?,
//         mcpServer?, input, suggestions?, always?, fingerprint, since, bound, fallback }
//
// A fourth kind, `session`, is not a hook request at all: Claude asked for a NEW
// session through huginn's own `start_session` tool (mcp/huginn-mcp.js), which
// parked `{directory, prompt, name}` under `.start/` (lib/sessionreq.js) and is
// blocking on the answer. It carries `requester` (which session or chat asked)
// and `expiresAt`; the answer is `{behavior: "allow", name?}` or
// `{behavior: "deny", message?}`, and the daemon — not a hook — acts on it.
//
// A request is LIVE while its hook is waiting (the file exists and the pid is
// alive — lib/permhook.liveRequests). On top of that:
//
//   * an AskUserQuestion request is confirmed by the `.ask` sidecar whose input
//     deep-equals its own; the sidecar is cleared the moment the question is
//     answered anywhere (PostToolUse), while the hook lingers until its deadline,
//     so a request without its sidecar is a question already answered;
//   * a plan approval comes from the `.plan` sidecar (kind "plan", the plan text,
//     or its start with `planCut` and `planLength`, and file path); a live ExitPlanMode request beside it lets feedback ride
//     the hook (`deny` + `message` is honoured there; `allow` is not — measured
//     2.1.306), approval stays on the keys;
//   * a permission request answered at the keyboard is dropped by the title hook
//     on the tool's PostToolUse / PostToolUseFailure. Until that arrives (a long
//     Bash) it still reads as live, which is honest: the hook is. One refinement:
//     a request backed by a pane whose composer is drawn with no dialog on it,
//     and older than a moment, was answered by hand (a keyboard "No" interrupts
//     the turn and fires nothing); it is left out.
//
// `bound` means "answerable from the card through the hook or the keys";
// `fallback: "screen"` is the steer the clients fall back to when it is not.
//
// Pure: the daemon reads the files and the pane and passes them in. Fingerprints
// identify the REQUEST (its kind, tool and exact input), not the pane, so they do
// not move when the terminal is resized; two parallel subagents asking the same
// thing share one, which is why an answer by id is the primary path and the pane
// only breaks ties on the legacy `/answer` route.

const { createHash } = require('crypto');
const sessionreq = require('./sessionreq');
const askwords = require('./askwords');
const permhook = require('./permhook');
const { alwaysAllow } = require('./alwaysallow');
const { detectPrompt, QUESTION_MAX } = require('./pane');
const { lookAt } = require('./alike');
const askLib = require('./ask');

const STALE_AFTER_MS = 2000;          // a pane-backed request this old with an idle composer was answered by hand
const PLAN_TTL_MS = 24 * 60 * 60 * 1000;
const TEXT_MAX = 4000;                // one answer / message / note
const DEFAULT_DENY = 'The owner declined this from huginn.';
// The ExitPlanMode dialog has two shapes on 2.1.306: in auto mode "Ready to code?"
// over the plan, with "Yes, and use auto mode" / "Yes, manually approve edits" /
// "Tell Claude what to change" (an input row); in the default mode a bare "Exit
// plan mode?" / "Claude wants to exit plan mode" with "Yes, and switch to default
// (ask each time) for this session" / "No" — no plan text and no feedback row, so
// there feedback reaches Claude only through the hook.
//
// ⚠ THE WHOLE LABEL, AND THE WHOLE QUESTION: a folder may be called `keep planning` and a file `ready to code.sh`, and what was asked of
// those was told as "The plan is ready", with a Yes under it.
const PLAN_DIALOG_RE = /^(?:tell claude what to change|(?:no, )?keep planning)$/i;
const PLAN_QUESTION_RE = /^(?:exit plan mode|ready to code)\?$/i;

const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);

/** Key-order independent canonical form, so two equal inputs compare and hash equal. */
function canon(v) {
  if (Array.isArray(v)) return v.map(canon);
  if (isObj(v)) {
    const o = {};
    for (const k of Object.keys(v).sort()) o[k] = canon(v[k]);
    return o;
  }
  return v;
}
function deepEqual(a, b) { return JSON.stringify(canon(a)) === JSON.stringify(canon(b)); }

function kindOf(tool) {
  if (tool === 'AskUserQuestion') return 'ask';
  if (tool === 'ExitPlanMode') return 'plan';
  return 'permission';
}

/** The letters of a fingerprint, as many as those of what is read off a pane (pane.js). */
const PRINT = 32;

function fingerprintFor(kind, tool, input) {
  return createHash('sha256').update(JSON.stringify([kind, tool, canon(input)])).digest('hex').slice(0, PRINT);
}

/**
 * The fingerprint of a permission as it leaves here: of what is asked ([asked], from fingerprintFor) and of who asks, the agent and its
 * folder. Two helpers may want the same command in two folders, one after the other, and the answer to a notice has nothing but this
 * to say for which it is.
 */
const askedBy = (asked, r) => createHash('sha256')
  .update(JSON.stringify([asked, (r && typeof r.agentId === 'string' && r.agentId) || null, (r && typeof r.cwd === 'string' && r.cwd) || null])).digest('hex').slice(0, PRINT);

/** The fingerprint of a request as its hook wrote it down. */
function printOf(r) {
  const kind = kindOf(r.tool);
  const print = fingerprintFor(kind, r.tool, isObj(r.input) ? r.input : {});
  return kind === 'permission' ? askedBy(print, r) : print;
}

/**
 * The MCP server behind a tool: the hook's `mcp_server` (`{name, source}` since
 * Claude Code 2.1.274, recorded as is), else the name inside `mcp__<server>__<tool>`.
 */
function mcpServerOf(tool, recorded) {
  if (typeof recorded === 'string' && recorded) return recorded;
  if (isObj(recorded) && typeof recorded.name === 'string' && recorded.name) return recorded.name;
  const m = /^mcp__([^_]+(?:_[^_]+)*)__/.exec(String(tool || ''));
  return m ? m[1] : null;
}

/**
 * Build the list.
 * @param requests  live hook requests for this session (permhook.liveRequests, already
 *                  filtered to the session id)
 * @param askInput  the `.ask` sidecar's exact tool_input, or null
 * @param plan      parsePlanSidecar's result ({ts, plan?, planCut?, planLength?, whole?, planFilePath?}), or null
 * @param paneIdle  true when the pane shows Claude Code's composer and no dialog;
 *                  false when a dialog (or anything else) is up; null when unknown
 */
function buildQuestions({ requests = [], askInput = null, plan = null, now = Date.now(), paneIdle = null, sessionRequests = [] } = {}) {
  const out = [];
  for (const r of sessionRequests) {
    if (!r || typeof r.directory !== 'string' || typeof r.prompt !== 'string') continue;
    if (Number(r.expiresAt) && now >= Number(r.expiresAt)) continue;       // names nothing after expiry
    out.push(sessionQuestion(r));
  }
  let planHook = null;
  for (const r of requests) {
    if (!r || typeof r.tool !== 'string') continue;
    const kind = kindOf(r.tool);
    if (kind === 'plan') { if (!planHook || r.ts < planHook.ts) planHook = r; continue; }
    if (kind === 'ask') {
      if (!askInput || !deepEqual(askInput, r.input)) continue;      // answered already, or not this question
    } else if (paneIdle === true && r.pane !== false && now - r.ts > STALE_AFTER_MS) {
      continue;                                                       // answered by hand; the hook lingers
    }
    out.push(toQuestion(r, kind));
  }
  const planTs = plan && Number(plan.ts) ? Number(plan.ts) * 1000 : 0;
  if (plan && planTs && now - planTs < PLAN_TTL_MS) {
    const input = {};
    if (plan.plan) input.plan = plan.plan;
    if (plan.planFilePath) input.planFilePath = plan.planFilePath;
    // What is sent may be the start of it only: which plan it is, all of it says.
    const whole = plan.whole || plan.plan;
    const hook = planHook && (!whole || !planHook.input || planHook.input.plan === whole) ? planHook : null;
    out.push({
      id: hook ? hook.id : `plan-${Math.floor(planTs)}`,
      kind: 'plan',
      toolName: 'ExitPlanMode',
      agentId: null, agentType: null, mcpServer: null,
      input,
      suggestions: null,
      fingerprint: fingerprintFor('plan', 'ExitPlanMode', whole ? { ...input, plan: whole } : input),
      since: hook ? hook.ts : planTs,
      ...(plan.planCut ? { planCut: true, planLength: plan.planLength } : {}),
      // Approval is keystrokes and feedback is the hook when it is there, the
      // keys when it is not: either way the card can act, so a fresh plan is
      // always answerable from it.
      bound: true,
      fallback: null,
      hookId: hook ? hook.id : null,
      whole: whole || null,
    });
  }
  out.sort((a, b) => a.since - b.since);
  return out;
}

function toQuestion(r, kind) {
  const always = kind === 'permission' ? alwaysAllow(r.suggestions) : null;
  return {
    id: r.id,
    kind,
    toolName: r.tool,
    agentId: typeof r.agentId === 'string' ? r.agentId : null,
    agentType: typeof r.agentType === 'string' ? r.agentType : null,
    mcpServer: kind === 'permission' ? mcpServerOf(r.tool, r.mcpServer) : null,
    input: isObj(r.input) ? r.input : {},
    suggestions: Array.isArray(r.suggestions) && r.suggestions.length ? r.suggestions : null,
    ...(always ? { always } : {}),       // the same in words (lib/alwaysallow.js)
    fingerprint: fingerprintFor(kind, r.tool, isObj(r.input) ? r.input : {}),
    since: Number(r.ts) || 0,
    bound: true,
    fallback: null,
    hookId: r.id,
  };
}

/**
 * A parked start_session request as a question (lib/sessionreq.js record). The
 * input is exactly what the card must show: the directory, the opening prompt
 * verbatim, and the name asked for (or null — the daemon picks one from the
 * directory, and the answer may say another).
 */
function sessionQuestion(r) {
  const input = { directory: r.directory, prompt: r.prompt, name: typeof r.name === 'string' ? r.name : null };
  const req = isObj(r.requester) ? r.requester : {};
  return {
    id: r.id,
    kind: 'session',
    toolName: 'start_session',
    agentId: null, agentType: null,
    mcpServer: 'huginn',
    input,
    suggestions: null,
    // ⚠ A FULL sha256 CONTENT TOKEN, not the shortened digest the other
    // kinds use (fifth security scan 2026-11-03, F1, CWE-328): the requester
    // writes the file the owner's Start re-reads, so the binding must survive a
    // birthday search. sessionreq.contentToken over {directory, prompt, name}.
    fingerprint: sessionreq.contentToken(input),
    since: Number(r.ts) || 0,
    bound: true,
    fallback: null,
    requester: {
      sessionName: req.kind === 'session' ? req.id : null,
      chatId: req.kind === 'chat' ? req.id : null,
    },
    expiresAt: Number(r.expiresAt) || null,
    hookId: r.id,
  };
}

/** What the apps are sent: the hook's file id stays server-side, and so does the rest of a long plan, until it is asked for. */
function publicQuestion(q) {
  const { hookId, whole, asked, ...pub } = q;   // eslint-disable-line no-unused-vars
  return pub.note ? { ...pub, note: askwords.noteInApp(pub.note) } : pub;
}

/** More than this of a plan is sent to nobody. */
const PLAN_MAX = 200_000;

/** The plan of a question, all of it: {plan, planLength, planCut}, or null where there is none. */
function wholePlan(q) {
  const text = q && q.kind === 'plan' ? q.whole : null;
  if (typeof text !== 'string') return null;
  const cut = text.length > PLAN_MAX;
  // Not in the middle of a letter that takes two places.
  const end = cut && /[\uD800-\uDBFF]/.test(text[PLAN_MAX - 1]) ? PLAN_MAX - 1 : PLAN_MAX;
  return { plan: cut ? text.slice(0, end) : text, planLength: text.length, planCut: cut };
}

/** A short identity of the whole list, folded into the screen hash so a long poll wakes when it changes. */
function digest(questions) {
  if (!questions || !questions.length) return '';
  return createHash('sha256')
    .update(questions.map((q) => `${q.id}:${q.bound ? 1 : 0}:${q.fingerprint}`).join('|'))
    .digest('hex').slice(0, 8);
}

// ---- answers ---------------------------------------------------------------

const bad = (error) => ({ ok: false, status: 400, error });

/**
 * The hook decision for an answer body, or a refusal. Pure validation: the body
 * came off the network and goes into a decision that approves a tool call on a
 * root-equivalent host, so nothing passes through unexamined.
 *
 * Ask:        { answers: { "<question text>": string | string[] }, annotations?, response? }
 *             every question answered; an array only for a multiSelect question
 * Permission: { behavior: "allow", updatedPermissions?: [...] }   (each entry one of the
 *             request's own permission_suggestions)
 *             { behavior: "deny", message?: string }               (a message carries the
 *             person's words and lets the turn go on; none interrupts, like the TUI's No)
 * Plan:       { behavior: "allow", mode?: "manual"|"auto" } | { behavior: "deny", message }
 *             -> { plan: {approve} } or { plan: {feedback} }; the daemon drives the keys / the hook
 * Session:    { behavior: "allow", start: true, id: <the question's id>, name?: string }
 *             | { behavior: "deny", message? }
 *             -> { session: {approve: true, name} } or { session: {approve: false, message} };
 *             the daemon creates the session and queues the prompt, or declines.
 *             An allow without `start: true` and the echoed id is refused
 *             { ok: false, status: 409, reason: "unsupported" } (see sessionAnswer)
 */
function decisionFor(q, body) {
  if (!q || !isObj(body)) return bad('a JSON object body is required');
  if (q.kind === 'ask') return askDecision(q, body);
  if (q.kind === 'plan') return planAnswer(body);
  if (q.kind === 'session') return sessionAnswer(q, body);
  return permissionDecision(q, body);
}

function askDecision(q, body) {
  const specs = Array.isArray(q.input && q.input.questions) ? q.input.questions : [];
  if (!specs.length) return bad('this question carries no questions');
  const answers = body.answers;
  if (!isObj(answers)) return bad('answers is required: {"<question text>": string | string[]}');
  const out = {};
  for (const spec of specs) {
    if (!spec || typeof spec.question !== 'string') return bad('malformed question');
    const v = answers[spec.question];
    if (v === undefined) return bad(`no answer for "${spec.question.slice(0, 80)}"`);
    if (Array.isArray(v)) {
      if (!spec.multiSelect) return bad(`"${spec.question.slice(0, 80)}" takes one answer, not a list`);
      const n = Array.isArray(spec.options) ? spec.options.length : 0;
      if (v.length > n + 1 || !v.every((s) => typeof s === 'string' && s.length <= TEXT_MAX)) {
        return bad('a multi-select answer is a list of short strings');
      }
      out[spec.question] = v.slice();
    } else if (typeof v === 'string') {
      if (v.length > TEXT_MAX) return bad('an answer is at most 4000 characters');
      out[spec.question] = v;
    } else {
      return bad(`the answer for "${spec.question.slice(0, 80)}" must be a string or a list`);
    }
  }
  for (const k of Object.keys(answers)) {
    if (!specs.some((s) => s && s.question === k)) return bad(`"${k.slice(0, 80)}" is not one of the questions`);
  }
  const updatedInput = { ...q.input, answers: out };
  if (body.annotations !== undefined) {
    if (!isObj(body.annotations)) return bad('annotations must be an object keyed by question text');
    const ann = {};
    for (const [k, v] of Object.entries(body.annotations)) {
      if (!specs.some((s) => s && s.question === k)) return bad(`annotations: "${k.slice(0, 80)}" is not one of the questions`);
      if (!isObj(v)) return bad('each annotation is an object');
      const a = {};
      for (const [f, val] of Object.entries(v)) {
        if ((f !== 'preview' && f !== 'notes') || typeof val !== 'string' || val.length > TEXT_MAX * 2) {
          return bad('an annotation carries only preview and notes strings');
        }
        a[f] = val;
      }
      ann[k] = a;
    }
    updatedInput.annotations = ann;
  }
  if (body.response !== undefined) {
    if (typeof body.response !== 'string' || body.response.length > TEXT_MAX) return bad('response is a short string');
    if (body.response) updatedInput.response = body.response;
  }
  return { ok: true, decision: { behavior: 'allow', updatedInput } };
}

function permissionDecision(q, body) {
  if (body.behavior === 'allow') {
    const decision = { behavior: 'allow' };
    if (body.updatedPermissions !== undefined) {
      if (!Array.isArray(body.updatedPermissions) || !body.updatedPermissions.length) {
        return bad('updatedPermissions is a non-empty list');
      }
      const offered = Array.isArray(q.suggestions) ? q.suggestions : [];
      for (const p of body.updatedPermissions) {
        if (!offered.some((s) => deepEqual(s, p))) return bad('updatedPermissions must be among the suggestions the prompt offered');
      }
      decision.updatedPermissions = body.updatedPermissions.map(canon);
    }
    return { ok: true, decision };
  }
  if (body.behavior === 'deny') {
    const msg = typeof body.message === 'string' ? body.message.trim().slice(0, TEXT_MAX) : '';
    // ⚠ A bare No interrupts, as the TUI's does ("Interrupted · What should
    // Claude do instead?"); a No WITH words hands them to Claude and the turn
    // goes on, which is what "tell Claude what to change" means.
    return { ok: true, decision: { behavior: 'deny', message: msg || DEFAULT_DENY, interrupt: !msg } };
  }
  return bad('behavior must be "allow" or "deny"');
}

function planAnswer(body) {
  if (body.behavior === 'allow') {
    return { ok: true, plan: { approve: body.mode === 'auto' ? 'auto' : 'manual' } };
  }
  if (body.behavior === 'deny') {
    const msg = typeof body.message === 'string' ? body.message.trim().slice(0, TEXT_MAX) : '';
    if (!msg) return bad('a plan is sent back with a message: what should change');
    return { ok: true, plan: { feedback: msg } };
  }
  return bad('behavior must be "allow" or "deny"');
}

/**
 * ⚠ AN ALLOW IS ACCEPTED ONLY FROM THE SESSION CARD (fourth security scan
 * 2026-11-03, F1). The card wraps the prompt, spells out its hidden characters
 * and keeps Start dark until the block has been scrolled to its end — and every
 * one of those defences lives in the card. A client that never drew it (an
 * older app's generic permission card, a push button, the row-number route)
 * sends the permission shape, `{behavior:"allow"}`, and that used to start the
 * session and paste the Claude-written prompt. So a start is `{behavior:"allow",
 * start:true, id:<this question's id>}`: `start:true` is a field only the card
 * sends, and the echoed id ties the tap to the request it read. Anything else
 * is refused `409 unsupported` and the request STAYS PARKED — not declined (the
 * owner never said no), not started.
 */
const SESSION_CARD_REQUIRED = 'this request needs the session card — update the app';
const unsupported = () => ({ ok: false, status: 409, reason: 'unsupported', error: SESSION_CARD_REQUIRED });

function sessionAnswer(q, body) {
  if (body.behavior === 'allow') {
    if (body.start !== true || typeof body.id !== 'string' || body.id !== q.id) return unsupported();
    let name = null;
    if (body.name !== undefined && body.name !== null) {
      if (typeof body.name !== 'string' || !body.name.trim()) return bad('name, when given, is a session name');
      if (body.name.includes('.')) return bad('a session name cannot contain a "."');
      if (!/^[A-Za-z0-9_][A-Za-z0-9_-]{0,49}$/.test(body.name.trim())) {
        return bad('invalid session name: letters, digits, underscore and dash, up to 50 characters');
      }
      name = body.name.trim().toLowerCase();
    }
    return { ok: true, session: { approve: true, name } };
  }
  if (body.behavior === 'deny') {
    const msg = typeof body.message === 'string' ? body.message.trim().slice(0, TEXT_MAX) : '';
    return { ok: true, session: { approve: false, message: msg || null } };
  }
  return bad('behavior must be "allow" or "deny"');
}

// ---- the plan dialog on the pane --------------------------------------------

/** Is this pane prompt the ExitPlanMode approval dialog, in either of its shapes? */
function isPlanPrompt(prompt) {
  if (!prompt || !Array.isArray(prompt.options)) return false;
  // The words of a question are the model's own, and so are its answers.
  if (prompt.source === 'hook' || prompt.asks || permhook.drawsAskRows(prompt)) return false;
  const yes = prompt.options.some((o) => /^yes\b/i.test(String(o.label || '')));
  if (!yes) return false;
  if (prompt.options.some((o) => PLAN_DIALOG_RE.test(String(o.label || '')))) return true;
  return PLAN_QUESTION_RE.test(String(prompt.question || ''))
    && prompt.options.some((o) => /^no\b/i.test(String(o.label || '')));
}

/** The row to press for an approval (`manual` prefers the row that keeps the mode), or null. */
function planApproveRow(prompt, mode) {
  if (!isPlanPrompt(prompt)) return null;
  const yes = prompt.options.filter((o) => /^yes\b/i.test(String(o.label || '')));
  if (!yes.length) return null;
  const pick = mode === 'auto'
    ? (yes.find((o) => /auto/i.test(o.label)) || yes[0])
    : (yes.find((o) => /manual/i.test(o.label)) || yes.find((o) => !/auto/i.test(o.label)) || yes[0]);
  return pick;
}

/** The feedback row ("Tell Claude what to change" / "No, keep planning"), or null. */
function planFeedbackRow(prompt) {
  if (!isPlanPrompt(prompt)) return null;
  return prompt.options.find((o) => PLAN_DIALOG_RE.test(String(o.label || ''))) || null;
}

// ---- notifications and the legacy /answer route ------------------------------

/**
 * One-tap buttons for a notification: the exact option labels of a single
 * single-select question (never the TUI's own "Type something." / "Chat about
 * this" rows, which are not in the tool input), Yes / No for a permission. A
 * multi-select or multi-question ask gets none: one tap cannot answer it.
 */
function notificationButtons(q) {
  if (!q) return [];
  if (q.kind === 'ask') {
    const specs = Array.isArray(q.input.questions) ? q.input.questions : [];
    if (specs.length !== 1) return [];
    const s = specs[0];
    if (!s || s.multiSelect || (s.kind && s.kind !== 'choice') || !Array.isArray(s.options) || !s.options.length) return [];
    return s.options.map((o, i) => ({ number: i + 1, label: String(o && o.label || '') }));
  }
  if (q.kind === 'permission') return [{ number: 1, label: 'Yes' }, { number: 2, label: 'No' }];
  // ⚠ NONE FOR A SESSION REQUEST (fourth security scan 2026-11-03, F1), as for
  // a roster change: a button cannot show the prompt Start would paste, so the
  // notification only opens the session or chat, where the card is.
  return [];
}

/** The answer body a numbered notification button stands for, or null. */
function buttonAnswer(q, number) {
  const b = notificationButtons(q).find((x) => x.number === number);
  if (!b) return null;
  if (q.kind === 'ask') return { answers: { [q.input.questions[0].question]: b.label } };
  return { behavior: number === 1 ? 'allow' : 'deny' };
}

/** One line saying what is asked, for an alert or a card title. */
function describe(q) {
  if (!q) return '';
  if (q.kind === 'ask') {
    const specs = Array.isArray(q.input.questions) ? q.input.questions : [];
    return specs[0] && typeof specs[0].question === 'string' ? specs[0].question : 'Claude is asking a question';
  }
  if (q.kind === 'plan') return PLAN_READY;
  if (q.kind === 'session') {
    const who = q.requester && q.requester.sessionName ? `session ${q.requester.sessionName}`
      : q.requester && q.requester.chatId ? 'a chat' : 'Claude';
    return `${who} asks to start a session in ${String(q.input && q.input.directory || '').slice(0, 160)}`;
  }
  const i = q.input || {};
  const detail = typeof i.command === 'string' ? i.command
    : typeof i.file_path === 'string' ? i.file_path
      : typeof i.url === 'string' ? i.url
        : typeof i.pattern === 'string' ? i.pattern
          : Object.values(i).find((v) => typeof v === 'string') || '';
  const head = q.mcpServer ? `${q.mcpServer} · ${q.toolName.replace(/^mcp__[^_]+(?:_[^_]+)*__/, '')}` : q.toolName;
  return detail ? `${head}: ${String(detail).replace(/\s+/g, ' ').slice(0, 200)}` : head;
}

/** What a notice says of one request, and whether it can be answered there (lib/askwords.js); any other question is its own words. */
function noticeOf(q) {
  return q && q.kind === 'permission' ? askwords.notice(q) : { text: describe(q), whole: true };
}

const PLAN_READY = 'The plan is ready. Approve it to go on.';
const PROCEED = 'Do you want to proceed?';
/** Words of somebody else's, and that they are not all there is. */
const cutShort = (text) => ({ text: [text, askwords.TOO_LONG].filter(Boolean).join('\n'), whole: false, options: [] });
/** Is all of the model's own question known, whose words are `prompt.question`? `drawn`: the same as its rows have it. */
function askWhole(prompt, drawn, region) {
  if (prompt.source === 'hook') return prompt.question.length < askLib.QUESTION_MAX;
  // One that is drawn in the way of today has its title over it, unless that is out of sight.
  const today = drawn.options.some((o) => /^type something else$/i.test(o.label));
  return prompt.question.length < QUESTION_MAX && (!today || permhook.hasAskTitle(region));
}
/**
 * The same for a dialog that only the pane tells of: nobody knows its request, or there are several. `prompt` (lib/pane.js, with its `body`),
 * the pane's `lines` and the `requests` that wait or were handed back, to `{text, whole, options}`.
 *
 * ⚠ NO ANSWER GOES OUT THAT IS ONLY THE BEGINNING OF ONE ("Yes, allow reading from"): somebody would give leave for what they cannot
 * see. And none at all where the notice does not say, or not to its end, what it is for.
 */
function paneNotice(prompt, lines, requests = []) {
  const drawn = detectPrompt(lines) || prompt;
  const region = permhook.dialogRegion(lines);
  const hook = prompt.source === 'hook';
  const begun = hook ? prompt.options.filter((o) => o.label.length >= askLib.LABEL_MAX).map((o) => o.number) : drawn.begun || [];
  const several = prompt.multiSelect || prompt.questionCount > 1 || (prompt.headers || []).length > 1;
  const all = prompt.options.filter((o) => !o.extra && !permhook.isAskRow(o));
  const options = several ? [] : all.filter((o) => !begun.includes(o.number)).map(({ number, label }) => ({ number, label }));
  // ⚠ SOME OF THE ANSWERS ARE NONE: nobody would know that there is another. Only a permission has two that say it all.
  const each = several || options.length === all.length;
  if (hook || drawn.asks || permhook.drawsAskRows(prompt)) {
    if (!hook && askwords.asksWithSecret(region)) return { text: askwords.SECRET, whole: false, options: [] };
    return prompt.question && askWhole(prompt, drawn, region) && each ? { text: prompt.question, whole: true, options } : cutShort(prompt.question);
  }
  if (isPlanPrompt(prompt)) return { text: PLAN_READY, whole: true, options: options.filter((o) => !PLAN_DIALOG_RE.test(o.label)) };
  const yesAndNo = (list) => list.some((o) => o.label === 'Yes') && list.some((o) => /^No\b/.test(o.label));
  // No permission: a dialog that says all of it in its answers ("Yes, switch to Sonnet 5.6").
  if (!yesAndNo(all)) return each ? { text: prompt.question || '', whole: true, options } : cutShort(prompt.question);
  // The command itself, where one of those that wait is the very one that stands there; or else what can be read of it.
  const known = requests.map((r) => ({ ...r, tool: r.tool || r.toolName, toolName: r.toolName || r.tool })).filter((r) => permhook.matchesPrompt(r, prompt, region, { sure: true }));
  const same = known.length > 0 && known.every((r) => r.input.command === known[0].input.command);
  const block = permhook.dialogCommandBlock(region);
  const said = same ? askwords.notice({ ...known[0], agentId: (askwords.dialogOf(region) || {}).helper }, prompt) : askwords.dialogNotice(region, block, prompt);
  // There is more to a command than its dialog draws, or it is drawn in another order than it is in.
  if (said && said.whole && !same && prompt.bodyCut) return cutShort(said.text);
  // Which page it is, and no answers: that is decided in the app, where what is looked for there can be read.
  const page = askwords.dialogPage(region, block);
  if (page) return { text: askwords.notice(page, prompt).text, whole: false, options: [] };
  const it = said || askwords.dialogFile(region, prompt);
  if (it) return it.whole && !yesAndNo(options) ? cutShort(it.text) : { ...it, options: it.whole ? options : [] };
  const asks = askwords.row((askwords.dialogOf(region) || prompt).asks || prompt.question || '');
  return { text: `${/^Do you want to /i.test(asks) ? asks : PROCEED}\n${askwords.UNSAID}`, whole: false, options: [] };
}
/** The same in one line, for the row of the session in a list. */
function paneLine(prompt, lines) {
  if (isPlanPrompt(prompt)) return PLAN_READY;
  const region = permhook.dialogRegion(lines);
  if ((prompt.asks || permhook.drawsAskRows(prompt)) && askwords.asksWithSecret(region)) return askwords.SECRET;
  const block = permhook.dialogCommandBlock(region);
  const page = askwords.dialogPage(region, block);
  if (page) return askwords.line(page);
  const file = askwords.dialogFile(region) && askwords.dialogOf(region).asks;
  return askwords.dialogLine(region, block, prompt) || askwords.row(file || prompt.question);
}

/** What noticeOf says, in one line. */
const lineOf = (q) => (q && q.kind === 'permission' ? askwords.line(q) : askwords.row(describe(q)));

/**
 * One line of what happened, then the question, for a helper's request that went back to Claude Code unanswered (#65).
 * `requests`: those that the session's screen shows, whose question is `prompt`; of more than one, or none, what the pane says of it (`said`).
 */
const HELPER_ASKS = 'Nobody answered a helper in time. It asks in the session now.';
const HELPER_STOPPED = "A helper's question was refused, and the whole session stopped. Send it a message to go on.";
function handedBackNotice(requests, prompt, said = { text: prompt.question, whole: true }) {
  if (requests.length !== 1) return { text: [HELPER_ASKS, said.text].filter(Boolean).join('\n'), whole: said.whole };
  const n = askwords.notice({ ...requests[0], toolName: requests[0].tool }, { removes: prompt.removes === true, waitsUntil: prompt.waitsUntil, note: prompt.note });
  return { text: `${HELPER_ASKS}\n${n.text}`, whole: n.whole };
}

// ---- is it still the question that somebody was told of? ----------------------
//
// Two questions may wait in one session, or the next one comes before the word of the session has changed. It "needs you" all the
// while, so there is nothing to see in that word: the notice of the first stood over the second, which nobody was told of.

/**
 * What a session asks now, so that it can be compared with what was said of it (anotherAsked): `id`, the request the pane shows or
 * the only one there is, and `shown`, the dialog (lib/pane.js shownOf). `had`: what was known a look ago, which goes on where
 * this one does not say. `place`: its place in the line of those that wait, where the dialog says so: two may ask for the very same.
 * `need`: which of the needs that Claude Code told of itself (lib/stillasks.js), for what cannot be read, and what the last look has `seen` of it.
 *
 * @param questions the registry's list (buildQuestions)
 * @param lines     the pane, or null
 * @param back      the helpers' requests that were handed back
 * @param alike     what is known of the ones before it (lib/alike.js of): `turnOf(look)`, how many that look so have gone, which is its `turn`, and
 *                  `isDone(id)`: that request was answered on the screen, and is there only until its command has run
 */
function askedNow(questions, lines, back = [], had = null, need = null, alike = null) {
  let prompt = null;
  try { prompt = lines ? detectPrompt(lines, { shown: true }) : null; } catch { /* unreadable */ }
  const region = prompt ? permhook.dialogRegion(lines) : '';
  // A plan has no request at first, and a request holds one question: so what is asked is a part of which it is.
  const which = (id, tool, input) => `${kindOf(tool) === 'plan' ? 'plan' : id}:${fingerprintFor(kindOf(tool), tool, input || {})}`;
  const { place = null, counted = false } = (prompt && prompt.line) || {};
  const { turnOf = () => 0, isDone = () => false } = alike || {};
  const [handed, own] = [back.filter((r) => !isDone(r.id)), questions.filter((q) => !isDone(q.hookId))];
  // Those that were handed back asked before all others.
  const all = [...handed.map((r) => ({ id: which(r.id, r.tool, r.input), tool: r.tool, input: r.input })),
    ...own.map((q) => ({ id: q.planCut ? `plan:${q.fingerprint}` : which(q.id, q.toolName, q.input), tool: q.toolName, input: q.input }))];
  const on = prompt ? all.filter((r) => permhook.matchesPrompt(r, prompt, region)) : [];
  // One helper asks in the background while another's question is on the screen: that one is what is asked here.
  const only = own.length === 1 && !(own[0].agentId && handed.length) ? all.at(-1) : null;
  // Of several alike the dialog is that of the one that has waited longest. Where they are counted, their place says so without a guess.
  const its = on.length === 1 || (on.length && !counted) ? on[0] : on.length ? null : only;
  const now = { id: its ? its.id : null, shown: (prompt && prompt.shown) || null, place, turn: prompt ? turnOf(lookAt(prompt)) : null,
    ...(need ? { need: { run: need.run, at: need.at } } : {}) };
  if (!had) return now;
  if (!anotherAsked(had, now)) {
    return { ...now, id: now.id || had.id || null, shown: now.shown || had.shown || null, place: now.place || had.place || null,
      turn: Number.isFinite(had.turn) ? Math.max(had.turn, now.turn) : now.turn };
  }
  // Another dialog, and still the need of before: somebody may sit there and have answered just now. The next look says whether anybody is needed.
  return need && !otherNeed(had, now) && (!need.seen || anotherAsked(need.seen, now)) ? had : now;
}

/** Are these two needs? Another daemon's have other numbers. */
const otherNeed = (was, now) => !!(was.need && now.need) && was.need.run === now.need.run && was.need.at !== now.need.at;

/** Is `now` another question than `was`? Only where that is known: whatever is not, is the same. */
function anotherAsked(was, now) {
  if (!was || !now) return false;
  // They look the same, and one that did has gone in between.
  if (Number.isFinite(was.turn) && now.turn > was.turn && was.shown === now.shown) return true;
  if (was.id && now.id) return was.id !== now.id;
  if (was.place && now.place && was.place !== now.place) return true;
  if (was.shown && now.shown && was.shown !== now.shown) return true;
  return otherNeed(was, now);
}

module.exports = {
  askedNow, anotherAsked,
  noticeOf, paneNotice, paneLine, lineOf, handedBackNotice, HELPER_STOPPED, HELPER_ASKS,
  buildQuestions, sessionQuestion, publicQuestion, wholePlan, digest, decisionFor, fingerprintFor, askedBy, printOf, canon, deepEqual, kindOf,
  isPlanPrompt, planApproveRow, planFeedbackRow, notificationButtons, buttonAnswer, describe,
  STALE_AFTER_MS, DEFAULT_DENY, SESSION_CARD_REQUIRED,
};
