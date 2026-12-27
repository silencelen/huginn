'use strict';
// The sealed call: how a buddy gets words from a model without seeing anything else.
//
// A buddy is siloed. A model call made for it carries exactly four things and
// nothing more:
//   its soul      (soul.js, with where it lives, as the system prompt);
//   its memory    (its own past lines and notes, cleaned);
//   the moment    (world.js nowLines over where it is and a snapshot of the feed:
//                  counts and fixed words);
//   a task        (one of TASKS, fixed wording; never free text).
// And when it thinks a day over, the counts of that day and what it may choose
// from, as mind.js puts them: in fixed words too. The same goes for what there is
// to do just then when it thinks again (again.js).
// buildPrompt refuses any other input, so nothing can be added by accident.
//
// All of it is said by the buddy itself, of the world it lives in (world.js): it
// is not told what it is, nor who asks.
//
// Words come from the person's Claude plan by default, through a one-shot
// `claude -p` locked down as far as the CLI allows: no settings files (so no
// CLAUDE.md, hooks or plugins from settings), no MCP servers, no tools, no
// skills or slash commands, no saved session, one turn, an empty working folder,
// and Claude Code's default system prompt REPLACED by the buddy's own. The child
// gets a fresh environment built from an allow-list, so no API key or other
// variable leaks in. `--bare` would be tighter still, but it drops the
// subscription login, which is the point of this path.
//
// readStream is the silo's tripwire: the CLI's stream-json init event lists the
// tools, MCP servers, skills, plugins and slash commands the run can see, and a
// call whose list is not empty, or not there to be read, is refused before its
// reply is used. So is one in which a hook ran (a managed machine's own hooks run
// whatever the flags say, and may put text in front of the model) or a tool was
// used. A Claude Code that renames a list makes a buddy quiet, not open.
// Flags and lists checked against Claude Code 2.1.322 and 2.1.355.

const { nowLines, WHY } = require('./world');
const MIND = require('./mind');
const AGAIN = require('./again');
const { cleanLine, INPUT_MAX } = require('./text');
const { LIMITS, SCENES } = require('./works');
const { LANDS } = require('./outing');

const SOUL_MAX = 8000;
const MEMORY_MAX = 30;

const SHAPES = (lim) => [
  `{"kind":"text","title":"...","body":"..."}  (a poem, a story or a page of my journal; body at most ${lim.textChars} characters and ${lim.textLines} lines; a new line begins with \\n)`,
  `{"kind":"painting","title":"...","palette":["#rrggbb",...],"rows":["..01..",...]}  (a picture in small squares of colour; palette has at most 8 colours; rows are at most ${lim.paintingSize} lines of squares, all of the same length and at most ${lim.paintingSize} wide; a square is the digit of its colour in the palette, 0 for the first one, or "." where nothing is painted)`,
  `{"kind":"tune","title":"...","instrument":"...","notes":[["C4",2],["rest",1],...]}  (instrument is what I want it played on: "music box", which is bright and rings on, "console", which is a small box that beeps, or "flute", which is soft; at most ${lim.tuneNotes} notes; pitch A-G with optional # or b and octave 3-6, or "rest"; length in sixteenths: 1, 2, 3, 4, 6 or 8)`,
  `{"kind":"postcard","title":"...","scene":"...","tale":"..."}  (a card from a journey I think up; title is the place, scene what is to be seen on it, one of ${SCENES.join(', ')}; tale is what I write on it, at most ${lim.taleChars} characters)`,
];
const WORK_SHAPES = (lim) => SHAPES(lim).join('\n');
/** What it can make on a trip: all but a text. What it writes on a card is of where it is, and so it is on a journey. */
const OUT_SHAPES = (lim) => SHAPES(lim).slice(1).join('\n').replace('a card from a journey I think up', 'a card from where I am');
const CARD_SHAPE = (lim) => OUT_SHAPES(lim).split('\n').at(-1);

/** So that it lasts it is written down in a way that can be read by others. */
const LASTS = 'So that it lasts I put it on one page, with nothing else on it, in exactly';

function treatTask(size, label) {
  return () => [
    `My person has given me ${label}, and with it some free time of my own.`,
    'I make one thing that I want to make: a text, a painting, a tune, or a postcard from a journey I think up. It is something that is like me, and need not be what I made before.',
    `${LASTS} one of these ways:`,
    WORK_SHAPES(LIMITS[size]),
  ].join('\n');
}
/** Something small that nobody has asked for. */
const ownTask = () => [
  'I have a quiet moment to myself, and make something small.',
  'It is one thing that I want to make: a text, a painting, a tune, or a postcard from a journey I think up. It is something that is like me, and need not be what I made before.',
  `${LASTS} one of these ways:`,
  WORK_SHAPES(LIMITS.snack),
].join('\n');

const tripTask = () => [
  'My person has been away for days, and so I have gone on a journey. I am far from home now.',
  'I write them a postcard from there, which they find when they are back: from where I have come to, and of what I have seen there.',
  `${LASTS} this way:`,
  CARD_SHAPE(LIMITS.snack),
].join('\n');

/** What it makes on a trip of its own, in each of the lands it goes to. */
const outTask = ({ there, shelter }) => () => [
  `I am on a trip, ${there}, for some days: on foot, with all I need in a bundle, and with a ${shelter} to sleep in.`,
  'I make one thing here and take it home: I paint what I see, write my person a postcard, or find a tune.',
  `${LASTS} one of these ways:`,
  OUT_SHAPES(LIMITS.snack),
].join('\n');

const HAIKU = Object.freeze({ cli: 'haiku', api: 'claude-haiku-5-5' });
const SONNET = Object.freeze({ cli: 'sonnet', api: 'claude-sonnet-5-6' });
const OPUS = Object.freeze({ cli: 'opus', api: 'claude-opus-5-6' });

/**
 * Task wording, model, effort and limits for each kind of call.
 *
 * Effort is what keeps a call small. On Claude Code 2.1.322 `--thinking disabled`
 * changed nothing (Haiku 5.5 still thought about 1,000 tokens a call), while
 * `--effort low` gave no thinking at all on Haiku, Sonnet and Opus (22 Dec 2026).
 * Lines are the frequent call, so they are low; a treat is the buddy's own time,
 * so it gets the model's usual level.
 */
const TASKS = Object.freeze({
  'line': {
    model: HAIKU, effort: 'low', maxTokens: 400, timeoutMs: 60_000,
    text: (why) => `${why ? `${why} ` : ''}I say one short thing out loud, as only I would say it, and nothing like what I have said before. I write down only the words I say, at most 90 characters:`,
  },
  // It may have a name for them (soul.js).
  'greet': {
    model: HAIKU, effort: 'low', maxTokens: 400, timeoutMs: 60_000,
    text: (why) => `${why || 'My person has just come to the window.'} I say one short thing to them, as only I would say it, and nothing like what I have said before. I write down only the words I say, at most 90 characters:`,
  },
  'learned': {
    model: HAIKU, effort: 'low', maxTokens: 400, timeoutMs: 60_000,
    text: (why) => `${why ? `${why} ` : ''}I look back on this part of my life, and write down one thing I have learned from it. I write nothing but that one line, at most 100 characters:`,
  },
  // What it writes down depends on what is open to it that day (mind.js). It is one call a day, and all that is its own comes out of it.
  'day': { model: SONNET, effort: 'low', maxTokens: 2000, timeoutMs: 120_000, text: ({ task }) => task },
  // Something has come in between, and it thinks again what it does now (again.js): three times a day at most.
  'again': { model: SONNET, effort: 'low', maxTokens: 500, timeoutMs: 60_000, text: (page) => page },
  'treat:snack': { model: HAIKU, effort: 'low', maxTokens: 4000, timeoutMs: 90_000, text: treatTask('snack', 'a snack') },
  // What it makes by itself, on a day on which it feels like it.
  'own:snack': { model: HAIKU, effort: 'low', maxTokens: 4000, timeoutMs: 90_000, text: ownTask },
  // While its person is away for long it goes on a journey, and what it brings from there is as large as a snack.
  'trip:snack': { model: HAIKU, effort: 'low', maxTokens: 4000, timeoutMs: 90_000, text: tripTask },
  // The same on a trip of its own: its small thing of that week is made there.
  ...Object.fromEntries(Object.entries(LANDS).map(([to, land]) => [`${to}:snack`, { model: HAIKU, effort: 'low', maxTokens: 4000, timeoutMs: 90_000, text: outTask(land) }])),
  'treat:meal': { model: SONNET, effort: 'medium', maxTokens: 8000, timeoutMs: 150_000, text: treatTask('meal', 'a meal') },
  'treat:feast': { model: OPUS, effort: 'medium', maxTokens: 16000, timeoutMs: 240_000, text: treatTask('feast', 'a feast') },
});

const EFFORT_LEVELS = ['low', 'medium', 'high', 'xhigh', 'max'];

const ALLOWED_INPUTS = ['soul', 'memory', 'now', 'snapshot', 'task', 'day', 'offers', 'why'];

/**
 * The only way to make a buddy prompt.
 * @param input { soul: string, memory: string[], now: world.js nowOf(), snapshot: feed snapshot, task: keyof TASKS, day: mind.js factsOf(), for the task 'day' alone,
 *   offers: again.js offersOf(), for the task 'again' alone, why: what has happened that it speaks, a name out of world.js WHY }
 * @returns {{ system: string, user: string, model: { cli, api }, task: string }}
 */
function buildPrompt(input) {
  if (!input || typeof input !== 'object') throw new TypeError('buildPrompt needs an object');
  const extra = Object.keys(input).filter((k) => !ALLOWED_INPUTS.includes(k));
  if (extra.length) throw new TypeError(`buildPrompt refuses inputs: ${extra.join(', ')}`);
  const { soul, memory = [], now, snapshot, task, day, offers, why } = input;
  if (typeof soul !== 'string' || !soul.trim() || soul.length > SOUL_MAX) throw new TypeError('soul must be a string of at most 8000 characters');
  if (!Array.isArray(memory)) throw new TypeError('memory must be a list of strings');
  const spec = TASKS[task];
  if (!spec) throw new TypeError('unknown task');
  if (why !== undefined && !Object.hasOwn(WHY, why)) throw new TypeError('unknown reason to speak');
  if ((task === 'day') !== (day !== undefined)) throw new TypeError('a day goes with the task that thinks it over, and with no other');
  if ((task === 'again') !== (offers !== undefined)) throw new TypeError('what there is to do goes with the task that thinks again, and with no other');
  const moment = nowLines(now, snapshot); // throws for anything not from world.nowOf and feed.summarize
  const over = task === 'day' ? MIND.promptLines(day, now) : null; // throws for anything not from mind.factsOf
  const page = task === 'again' ? AGAIN.pageOf(offers) : null; // throws for anything not from again.offersOf
  const mem = memory.map((m) => cleanLine(m, 160)).filter(Boolean).slice(-MEMORY_MAX);

  const user = [
    ...(mem.length ? ['## What I remember', mem.map((m) => `- ${m}`).join('\n'), ''] : []),
    '## Now',
    moment.map((l) => `- ${l}`).join('\n'),
    '',
    ...(over ? ['## The day that is over', over.day.map((l) => `- ${l}`).join('\n'), ''] : []),
    '## So',
    spec.text(over || page || WHY[why]),
  ].join('\n');
  return {
    system: soul, user, model: spec.model, task,
    effort: spec.effort, maxTokens: spec.maxTokens, timeoutMs: spec.timeoutMs,
  };
}

/**
 * The API lane's request for a prompt from buildPrompt: the same two texts and
 * nothing else, with the thinking setting each model accepts (Messages API, Dec
 * 2026): Haiku 5.5 takes thinking off at this effort; Sonnet 5.6 and Opus 5.6
 * refuse `{type: "disabled"}` with a 400, so thinking is left to the model and
 * effort keeps it small. Sonnet and Opus also ask for the server-side fallback on
 * a refusal; Haiku has none.
 * @returns the options for apilane.call(user, options)
 */
function apiRequest(prompt) {
  if (!prompt || typeof prompt.system !== 'string' || typeof prompt.user !== 'string' || !prompt.model) {
    throw new TypeError('apiRequest takes a prompt from buildPrompt');
  }
  const haiku = prompt.model === HAIKU;
  return {
    system: prompt.system,
    model: prompt.model.api,
    maxTokens: prompt.maxTokens,
    timeoutMs: prompt.timeoutMs,
    effort: prompt.effort,
    thinking: haiku ? { type: 'disabled' } : null,
    fallbacks: haiku ? null : 'default',
  };
}

/**
 * Arguments for the sealed `claude -p`. The system prompt goes in a file inside the
 * call's own empty folder; the user message goes on stdin.
 */
function sealedArgs({ model, effort = 'low', systemPromptFile }) {
  if (typeof model !== 'string' || !/^[a-z0-9.-]+$/.test(model)) throw new TypeError('bad model');
  if (!EFFORT_LEVELS.includes(effort)) throw new TypeError('bad effort');
  if (typeof systemPromptFile !== 'string' || !systemPromptFile.startsWith('/')) throw new TypeError('systemPromptFile must be absolute');
  return [
    '-p',
    '--model', model,
    '--effort', effort,
    '--system-prompt-file', systemPromptFile,
    '--setting-sources', '',
    '--strict-mcp-config',
    '--tools', '',
    '--disable-slash-commands',
    '--no-session-persistence',
    '--max-turns', '1',
    '--output-format', 'stream-json',
    '--include-hook-events',
    '--verbose',
  ];
}

/**
 * Variables the child may inherit, by exact name; everything else is left behind.
 * The second line is how a server finds its login and gets out to the network when
 * it does not do so the usual way: none of them carries a key.
 */
const ENV_ALLOW = ['HOME', 'PATH', 'LANG', 'LC_ALL', 'TZ', 'USER', 'LOGNAME', 'TMPDIR',
  'CLAUDE_CONFIG_DIR', 'HTTPS_PROXY', 'HTTP_PROXY', 'NO_PROXY', 'https_proxy', 'http_proxy', 'no_proxy', 'NODE_EXTRA_CA_CERTS', 'SSL_CERT_FILE', 'SSL_CERT_DIR'];

/**
 * A fresh environment for the sealed call, built from the allow-list, with Claude
 * Code's own instruction files and memory switched off (the settings flag does not
 * cover a managed machine's), and its replies held to the task's size.
 */
function sealedEnv(base, { maxTokens } = {}) {
  const env = {};
  for (const name of ENV_ALLOW) {
    if (typeof base[name] === 'string') env[name] = base[name];
  }
  env.DISABLE_AUTOUPDATER = '1';
  env.CLAUDE_CODE_DISABLE_CLAUDE_MDS = '1';
  env.CLAUDE_CODE_DISABLE_AUTO_MEMORY = '1';
  if (Number.isInteger(maxTokens) && maxTokens > 0) env.CLAUDE_CODE_MAX_OUTPUT_TOKENS = String(maxTokens);
  return env;
}

/**
 * Fields of the init event that must be there, as empty lists, for the silo to hold.
 * Plugins are checked apart: Claude Code always lists its own built-in plugins (seen
 * on 2.1.322: agents-md, telemetry, privacy, plugin-authoring, all path "builtin"),
 * so only a plugin from anywhere else is a breach. `agents` is not checked: with
 * no tools the run has no way to start one. `apiKeySource` must be "none": anything
 * else pays by the token, which the plan route promises not to do. "none" alone is no
 * proof of a plan, so the hub asks the daemon for that before it makes a call.
 */
const MUST_BE_EMPTY = ['tools', 'mcp_servers', 'skills', 'slash_commands'];

function isBuiltinPlugin(p) {
  return !!p && typeof p === 'object' && p.path === 'builtin' && typeof p.source === 'string' && p.source.endsWith('@builtin');
}

/** @returns {{ ok: boolean, problems: string[] }} */
function checkInit(ev) {
  const problems = [];
  if (!ev || ev.type !== 'system' || ev.subtype !== 'init') return { ok: false, problems: ['not an init event'] };
  for (const f of MUST_BE_EMPTY) {
    if (!Array.isArray(ev[f])) problems.push(`no ${f} list`);
    else if (ev[f].length) problems.push(`${f} not empty`);
  }
  if (!Array.isArray(ev.plugins)) problems.push('no plugins list');
  else if (!ev.plugins.every(isBuiltinPlugin)) problems.push('plugins beyond the built-in ones');
  if (ev.apiKeySource !== 'none') problems.push('not signed in with a Claude plan');
  return { ok: problems.length === 0, problems };
}

/**
 * A call's token counts from the usage object Claude Code and the Messages API both
 * report: input counts cache reads and writes too; thinking is kept apart from what
 * the buddy wrote, since only its own words age it.
 * @returns {{ inputTokens, outputTokens, thinkingTokens } | null}
 */
function usageOf(u) {
  if (!u || typeof u !== 'object') return null;
  const n = (v) => (Number.isFinite(v) && v > 0 ? v : 0);
  const thinking = n(u.output_tokens_details && u.output_tokens_details.thinking_tokens);
  return {
    inputTokens: n(u.input_tokens) + n(u.cache_read_input_tokens) + n(u.cache_creation_input_tokens),
    outputTokens: Math.max(0, n(u.output_tokens) - thinking),
    thinkingTokens: thinking,
  };
}

/** What a result that is an error came to, in words fit for a client: never the CLI's own. */
function resultError(result) {
  if (!result) return 'no answer came back';
  if (!result.is_error && result.subtype === 'success') return null;
  if (result.subtype === 'error_max_turns') return 'it wanted more than one turn';
  return 'Claude did not answer, which can be a usage limit';
}

/** What an event other than init says of the seal: null, or how it was broken. */
function breach(ev) {
  if (ev.type === 'system' && /^hook_/.test(ev.subtype)) return 'a hook ran';
  const content = ev.type === 'assistant' && ev.message ? ev.message.content : null;
  return Array.isArray(content) && content.some((b) => b && /tool_use$/.test(b.type)) ? 'a tool was used' : null;
}

/**
 * Read a sealed call's stream-json output (one JSON object per line). Every init
 * event counts: a run is as open as the most open one says.
 * @returns {{ init: object|null, initOk: boolean, problems: string[], reply: string|null,
 *            usage: { inputTokens, outputTokens, thinkingTokens } | null, error: string|null,
 *            detail: string|null }}  detail: the CLI's own words for an error, for the server's log
 */
function readStream(text) {
  const inits = [];
  const open = new Set();
  let result = null;
  for (const line of String(text).split('\n')) {
    if (!line.trim().startsWith('{')) continue;
    let ev;
    try { ev = JSON.parse(line); } catch { continue; }
    if (!ev || typeof ev !== 'object') continue;
    if (ev.type === 'system' && ev.subtype === 'init') {
      inits.push(ev);
      for (const p of checkInit(ev).problems) open.add(p);
    }
    if (ev.type === 'result') result = ev;
    const how = breach(ev);
    if (how) open.add(how);
  }
  if (!inits.length) open.add('no init event');
  const problems = [...open];
  const initOk = problems.length === 0;
  const usage = usageOf(result && result.usage);
  const error = resultError(result);
  return {
    init: inits[0] || null,
    initOk,
    problems,
    reply: !error && initOk && typeof result.result === 'string' ? result.result.slice(0, INPUT_MAX) : null,
    usage,
    error,
    detail: error && result && typeof result.result === 'string' ? result.result.slice(0, 300) : null,
  };
}

module.exports = { TASKS, EFFORT_LEVELS, ALLOWED_INPUTS, ENV_ALLOW, MUST_BE_EMPTY, buildPrompt, apiRequest, sealedArgs, sealedEnv, checkInit, readStream, usageOf };
