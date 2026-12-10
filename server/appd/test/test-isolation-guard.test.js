'use strict';
// Every daemon a test starts (each spawn, fork or execFile of huginn-appd.js)
// must get a scratch Claude folder and the weekly ccusage switched off: through
// ./appd-env's appdEnv(), or by setting BOTH HUGINN_APPD_CLAUDE_DIR and
// HUGINN_USAGE_CCUSAGE in the env THAT start is given. Without them the daemon
// reads the real ~/.claude (see appd-env.js for the 2026-11-29 outage this
// prevents). The check is per start, not per file: a file with one isolated
// start once passed while four other starts in it read the real folder.

// This file starts no daemon; its sample sources only LOOK like spawns to the
// no-owner-contact guard, which is satisfied the honest way.
require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

// A small reader of test sources. `code` is the source with comments blanked;
// `mask` also blanks string, template and regex bodies, so brackets and names
// are found only in code. Both keep every offset and line.
function masks(src) {
  const code = src.split('');
  const mask = src.split('');
  const n = src.length;
  const tpl = [];
  let depth = 0;
  let i = 0;
  let prev = '';
  const blank = (arr, a, b) => { for (let k = a; k < b; k++) if (arr[k] !== '\n') arr[k] = ' '; };
  const fill = (a, b) => { for (let k = a; k < b; k++) if (mask[k] !== '\n') mask[k] = '_'; };
  const quoted = (q) => {
    const a = ++i;
    while (i < n && src[i] !== q && src[i] !== '\n') i += src[i] === '\\' ? 2 : 1;
    fill(a, Math.min(i, n));
    i++;
  };
  const tplText = () => {
    const a = i;
    while (i < n) {
      if (src[i] === '\\') { i += 2; continue; }
      if (src[i] === '`') { fill(a, i); i++; return; }
      if (src[i] === '$' && src[i + 1] === '{') { fill(a, i); i += 2; tpl.push(depth++); return; }
      i++;
    }
    fill(a, n);
  };
  while (i < n) {
    const c = src[i];
    if (c === '/' && (src[i + 1] === '/' || src[i + 1] === '*')) {
      let e = src[i + 1] === '/' ? src.indexOf('\n', i) : src.indexOf('*/', i + 2) + 2;
      if (e < 2) e = n;
      blank(code, i, e); blank(mask, i, e); i = e; continue;
    }
    if (c === '"' || c === "'") { quoted(c); prev = 'x'; continue; }
    if (c === '`') { i++; tplText(); prev = 'x'; continue; }
    if (c === '{') { depth++; i++; prev = c; continue; }
    if (c === '}') {
      depth--; i++;
      if (tpl.length && tpl[tpl.length - 1] === depth) { tpl.pop(); tplText(); prev = 'x'; continue; }
      prev = c; continue;
    }
    if (c === '/') {
      const w = /([A-Za-z_$][\w$]*)\s*$/.exec(src.slice(Math.max(0, i - 12), i));
      const kw = w && /^(?:return|typeof|case|in|of|delete|void|throw|new|else|do|yield|await)$/.test(w[1]);
      if (prev === '' || '(,=:[!&|?{};+-*%<>~^'.includes(prev) || kw) {
        const a = ++i;
        let cls = false;
        while (i < n && src[i] !== '\n') {
          const d = src[i];
          if (d === '\\') { i += 2; continue; }
          if (d === '[') cls = true; else if (d === ']') cls = false; else if (d === '/' && !cls) break;
          i++;
        }
        fill(a, Math.min(i, n));
        i++;
        prev = 'x'; continue;
      }
    }
    if (!/\s/.test(c)) prev = /[\w$]/.test(c) ? 'x' : c;
    i++;
  }
  return { code: code.join(''), mask: mask.join('') };
}

const OPEN = { '(': ')', '[': ']', '{': '}' };
/** Index of the bracket that closes the one at `at`, or -1. */
function closeOf(mask, at) {
  const want = [];
  for (let k = at; k < mask.length; k++) {
    const c = mask[k];
    if (OPEN[c]) want.push(OPEN[c]);
    else if (c === ')' || c === ']' || c === '}') {
      if (want.pop() !== c) return -1;
      if (!want.length) return k;
    }
  }
  return -1;
}

/** The [a, b) spans of the comma-separated parts between a and b, at depth 0. */
function parts(mask, a, b) {
  const out = [];
  let d = 0;
  let s = a;
  for (let k = a; k < b; k++) {
    const c = mask[k];
    if (OPEN[c]) d++;
    else if (c === ')' || c === ']' || c === '}') d--;
    else if (c === ',' && d === 0) { out.push([s, k]); s = k + 1; }
  }
  if (mask.slice(s, b).trim()) out.push([s, b]);
  return out;
}

/** Where the expression that starts at `a` ends: `;`, `,`, an unopened closer, or a line end that ends it. */
function exprEnd(mask, a) {
  let d = 0;
  for (let k = a; k < mask.length; k++) {
    const c = mask[k];
    if (OPEN[c]) d++;
    else if (c === ')' || c === ']' || c === '}') { if (d === 0) return k; d--; }
    else if (d === 0 && (c === ';' || c === ',')) return k;
    else if (d === 0 && c === '\n') {
      const before = mask.slice(a, k).trim();
      const next = /^\s*(\S)/.exec(mask.slice(k + 1));
      if (before && !/[=+\-*/%&|?:.,(]$/.test(before) && !(next && /[.?:+\-*/%&|]/.test(next[1]))) return k;
    }
  }
  return mask.length;
}

/** The brace blocks and the functions (body span, parameter names) of a source, once. */
function scopes(m) {
  if (m.blocks) return;
  m.blocks = [];
  const st = [];
  for (let k = 0; k < m.mask.length; k++) {
    if (m.mask[k] === '{') st.push(k);
    else if (m.mask[k] === '}' && st.length) m.blocks.push([st.pop(), k]);
  }
  m.fns = [];
  const head = /\(|\b([A-Za-z_$][\w$]*)\s*=>/g;
  let x;
  while ((x = head.exec(m.mask))) {
    let params;
    let after;
    if (x[1] !== undefined) {
      params = x[1];
      after = x.index + x[0].length - 2;
    } else {
      const pc = closeOf(m.mask, x.index);
      if (pc < 0) continue;
      params = m.mask.slice(x.index + 1, pc);
      after = pc + 1;
    }
    const rest = /^\s*(=>)?\s*(\{)?/.exec(m.mask.slice(after));
    if (!rest[1]) {
      // `name(...) {` is a function or a method; `if (...) {` and its kin are not.
      const name = /([A-Za-z_$][\w$]*)\s*$/.exec(m.mask.slice(Math.max(0, x.index - 40), x.index));
      if (x[1] !== undefined || !rest[2] || !name || /^(?:if|for|while|switch|catch|with)$/.test(name[1])) continue;
    }
    const bodyAt = after + rest[0].length - (rest[2] ? 1 : 0);
    const bodyEnd = rest[2] ? closeOf(m.mask, bodyAt) : exprEnd(m.mask, bodyAt);
    const names = [];
    for (const [p, q] of parts(params, 0, params.length)) {
      for (const id of params.slice(p, q).split('=')[0].matchAll(/[A-Za-z_$][\w$]*/g)) names.push(id[0]);
    }
    m.fns.push({ at: x.index, bodyAt, bodyEnd, names });
  }
}

/** The innermost brace block around offset `at`, or null at the top level. */
function blockOf(m, at) {
  let best = null;
  for (const b of m.blocks) if (b[0] < at && at < b[1] && (!best || b[0] > best[0])) best = b;
  return best;
}

/**
 * What NAME holds at offset `at`: { spans } of its declaration in scope (the
 * innermost, nearest before `at`) or, with none, of every assignment to it;
 * { param: true } when it is a parameter of a function around `at` (its value
 * comes from callers, which the guard does not follow); null when unset.
 */
function meaning(m, name, at) {
  scopes(m);
  const esc = name.replace(/\$/g, '\\$');
  const cands = [];
  const decl = new RegExp(`\\b(?:const|let|var)\\s+${esc}\\s*=(?!=)|\\bfunction\\s*\\*?\\s*${esc}\\s*\\(`, 'g');
  let x;
  while ((x = decl.exec(m.mask))) {
    const blk = blockOf(m, x.index);
    if (blk && !(blk[0] < at && at < blk[1])) continue;
    let end;
    if (x[0].startsWith('function')) {
      const pc = closeOf(m.mask, m.mask.indexOf('(', x.index));
      end = closeOf(m.mask, m.mask.indexOf('{', pc)) + 1;
    } else end = exprEnd(m.mask, x.index + x[0].length);
    cands.push({ scope: blk ? blk[1] - blk[0] : Infinity, at: x.index, end });
  }
  for (const f of m.fns) {
    if (f.bodyAt <= at && at <= f.bodyEnd && f.names.includes(name)) cands.push({ scope: f.bodyEnd - f.at, at: f.at, param: true });
  }
  if (cands.length) {
    cands.sort((a, b) => a.scope - b.scope || (b.at < at) - (a.at < at) || (a.at < at ? b.at - a.at : a.at - b.at));
    return cands[0].param ? { param: true } : { spans: [[cands[0].at, cands[0].end]] };
  }
  const assign = new RegExp(`(?<!\\b(?:const|let|var)\\s+)(?<![\\w$.])${esc}\\s*=(?![=>])`, 'g');
  const spans = [];
  while ((x = assign.exec(m.mask))) spans.push([x.index, exprEnd(m.mask, x.index + x[0].length)]);
  return spans.length ? { spans } : null;
}

const SKIP = new Set(['process', 'path', 'require', '__dirname', '__filename', 'const', 'let', 'var', 'function',
  'return', 'new', 'true', 'false', 'null', 'undefined', 'String', 'Number', 'Object', 'JSON', 'async', 'await']);

/** The code of [a, b) plus, recursively, what each name in it holds there. */
function resolved(m, a, b, seen = new Set(), depth = 0) {
  let text = m.code.slice(a, b);
  if (depth > 5) return text;
  for (const x of m.mask.slice(a, b).matchAll(/[A-Za-z_$][\w$]*/g)) {
    const name = x[0];
    const at = a + x.index;
    if (SKIP.has(name) || seen.has(name) || (m.mask[at - 1] === '.' && m.mask[at - 2] !== '.')) continue;
    // an object key is not a name
    if (/^\s*:/.test(m.mask.slice(at + name.length, at + name.length + 8)) && /[{,]\s*$/.test(m.mask.slice(Math.max(a, at - 40), at))) continue;
    seen.add(name);
    const held = meaning(m, name, at);
    if (held && held.spans) for (const [p, q] of held.spans) text += '\n' + resolved(m, p, q, seen, depth + 1);
  }
  return text;
}

/** The env that the options in [p, q) give a child, resolved; null when they set none (it inherits). */
function envOf(m, p, q, depth = 0) {
  if (depth > 3) return null;
  const t = m.mask.slice(p, q).trim();
  if (/^[A-Za-z_$][\w$]*$/.test(t)) {
    const held = meaning(m, t, p);
    for (const [a, b] of (held && held.spans) || []) {
      const r = envOf(m, a, b, depth + 1);
      if (r !== null) return r;
    }
    return null;
  }
  const lb = m.mask.indexOf('{', p);
  if (lb < 0 || lb >= q) return null;
  for (const [a, b] of parts(m.mask, lb + 1, closeOf(m.mask, lb))) {
    const e = m.mask.slice(a, b);
    const kv = /^\s*(?:env|'_*'|"_*")\s*(:|$)/.exec(e);
    if (kv && (/^\s*env/.test(e) || /^\s*['"]env['"]/.test(m.code.slice(a, b)))) {
      return kv[1] === ':' ? resolved(m, a + e.indexOf(':') + 1, b) : resolved(m, a, b);
    }
    const sp = /^\s*\.\.\.\s*([A-Za-z_$][\w$]*)\s*$/.exec(e);
    if (sp) {
      const r = envOf(m, a + e.indexOf(sp[1]), b, depth + 1);
      if (r !== null) return r;
    }
  }
  return null;
}

/** Every start of huginn-appd.js in a source: { line, env } (env resolved, or null when inherited). */
function daemonStarts(src) {
  const m = masks(src);
  const out = [];
  const call = /\b(spawn|spawnSync|fork|execFile|execFileSync)\s*\(/g;
  let x;
  while ((x = call.exec(m.mask))) {
    const open = x.index + x[0].length - 1;
    const close = closeOf(m.mask, open);
    const line = src.slice(0, x.index).split('\n').length;
    // A call this reader cannot follow is named, never passed unseen.
    if (close < 0) { out.push({ line, env: null, unread: true }); continue; }
    const args = parts(m.mask, open + 1, close);
    // fork(module, ...); the others start node itself with the script in their argv
    const argvAt = x[1] === 'fork' ? 0 : 1;
    if (argvAt === 1 && !(args[0] && /^(?:process\.execPath|['"]node['"])$/.test(m.code.slice(...args[0]).trim()))) continue;
    if (!args[argvAt]) continue;
    let [aa, ab] = args[argvAt];
    const named = m.mask.slice(aa, ab).trim();
    if (/^[A-Za-z_$][\w$]*$/.test(named)) {
      const held = meaning(m, named, aa);
      if (held && held.spans) [aa, ab] = held.spans[held.spans.length - 1];
    }
    let els = [[aa, ab]];
    const lb = m.mask.indexOf('[', aa);
    if (argvAt === 1 && lb >= 0 && lb < ab) els = parts(m.mask, lb + 1, closeOf(m.mask, lb));
    if (!els.some(([p, q]) => m.code.slice(p, q).trim() === 'DAEMON' || /huginn-appd\.js/.test(resolved(m, p, q)))) continue;
    let env = null;
    for (const [p, q] of args.slice(argvAt + 1)) if (env === null) env = envOf(m, p, q);
    out.push({ line, env });
  }
  return out;
}

/** The problems with each daemon start in a source: [{ line, problems }], only the starts that have some. */
function startProblems(src, starts = daemonStarts(src)) {
  const out = [];
  for (const { line, env, unread } of starts) {
    if (unread) { out.push({ line, problems: ['a call the guard cannot read'] }); continue; }
    const text = env === null ? '' : env;
    const problems = [];
    const helper = /\bappdEnv\s*\(/.test(text);
    if (!helper && !/\bHUGINN_APPD_CLAUDE_DIR\s*:/.test(text)) problems.push('no HUGINN_APPD_CLAUDE_DIR');
    if (!helper && !/\bHUGINN_USAGE_CCUSAGE\s*:/.test(text)) problems.push('no HUGINN_USAGE_CCUSAGE');
    // A daemon with the weekly job ON would put it in a REAL systemd scope on a
    // systemd host (lib/hostguard ccusageInvocation): such a test switches it off.
    if (/\bHUGINN_USAGE_CCUSAGE\s*:\s*['"]1['"]/.test(text) && !/\bHUGINN_CCUSAGE_MEMORY_MAX\s*:\s*['"]off['"]/.test(text)) {
      problems.push("HUGINN_USAGE_CCUSAGE '1' without HUGINN_CCUSAGE_MEMORY_MAX 'off'");
    }
    if (problems.length) out.push({ line, problems });
  }
  return out;
}

/** The problems with one test file's source, as short phrases; [] when it is fine. */
function isolationProblems(src) {
  const out = [];
  for (const s of startProblems(src)) for (const p of s.problems) if (!out.includes(p)) out.push(p);
  return out;
}

test('every test that starts a daemon gives it a scratch Claude folder and no ccusage', () => {
  const dir = __dirname;
  const bad = [];
  let spawners = 0;
  for (const f of fs.readdirSync(dir).filter((n) => n.endsWith('.js'))) {
    const src = fs.readFileSync(path.join(dir, f), 'utf8');
    const starts = daemonStarts(src);
    if (starts.length) spawners++;
    for (const s of startProblems(src, starts)) bad.push(`${f}:${s.line} (${s.problems.join(', ')})`);
  }
  assert.ok(spawners > 50, `the guard found only ${spawners} daemon-spawning files: its pattern has gone stale`);
  assert.deepEqual(bad, [], `these start a daemon that can read the real ~/.claude: ${bad.join('; ')}`);
});

// One start of the daemon whose env literal also holds `extra`.
const start = (extra = '') =>
  `const d = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], { env: { ...process.env, HUGINN_APPD_DATA: x${extra} } });\n`;
const BOTH = ['no HUGINN_APPD_CLAUDE_DIR', 'no HUGINN_USAGE_CCUSAGE'];
const KEYS = ", HUGINN_APPD_CLAUDE_DIR: c, HUGINN_USAGE_CCUSAGE: '0'";

test('the guard rejects a file that lacks either key, and accepts the helper or both keys', () => {
  assert.deepEqual(isolationProblems(start()), BOTH);
  assert.deepEqual(isolationProblems(start(', HUGINN_APPD_CLAUDE_DIR: c')), ['no HUGINN_USAGE_CCUSAGE']);
  assert.deepEqual(isolationProblems(start(", HUGINN_USAGE_CCUSAGE: '0'")), ['no HUGINN_APPD_CLAUDE_DIR']);
  assert.deepEqual(isolationProblems(start(KEYS)), []);
  assert.deepEqual(isolationProblems(start(", HUGINN_APPD_CLAUDE_DIR: c, HUGINN_USAGE_CCUSAGE: '1'")),
    ["HUGINN_USAGE_CCUSAGE '1' without HUGINN_CCUSAGE_MEMORY_MAX 'off'"]);
  assert.deepEqual(isolationProblems(start(", HUGINN_APPD_CLAUDE_DIR: c, HUGINN_USAGE_CCUSAGE: '1', HUGINN_CCUSAGE_MEMORY_MAX: 'off'")), []);
  assert.deepEqual(isolationProblems("const { appdEnv } = require('./appd-env');\n" +
    'const d = spawn(process.execPath, [DAEMON], { env: appdEnv(tmp, { HUGINN_APPD_DATA: x }) });\n'), []);
  // A comment naming the key is not setting it.
  assert.deepEqual(isolationProblems(start() + '// HUGINN_APPD_CLAUDE_DIR HUGINN_USAGE_CCUSAGE\n'), BOTH);
  assert.deepEqual(isolationProblems(start(` /* ${KEYS.slice(2)} */`)), BOTH);
  // A DAEMON constant counts as a spawn; a file that only READS the source does not.
  assert.ok(isolationProblems('const c = spawn(process.execPath, [DAEMON], { env });').length === 2);
  assert.deepEqual(isolationProblems("const SRC = fs.readFileSync(path.join(__dirname, '..', 'huginn-appd.js'), 'utf8');"), []);
});

test('the guard checks each start: of two starts with one isolated, the other is named with its line', () => {
  assert.deepEqual(startProblems(start(KEYS) + start()), [{ line: 2, problems: BOTH }]);
  assert.deepEqual(startProblems(start() + start(KEYS)), [{ line: 1, problems: BOTH }]);
  // Keys elsewhere in the file are not this start's env, and requiring the helper is not using it.
  assert.deepEqual(isolationProblems(start() + `const other = { HUGINN_APPD_DATA: x${KEYS} };\n`), BOTH);
  assert.deepEqual(isolationProblems("const { appdEnv } = require('./appd-env');\n" + start()), BOTH);
  // A helper whose starts get a Claude folder but keep ccusage on, beside one start that has both.
  const shape = [
    "const APPD = path.join(__dirname, '..', 'huginn-appd.js');",
    `const first = spawn(process.execPath, [APPD], { env: { ...process.env${KEYS} } });`,
    'const spawnWith = async (env) => {',
    '  const child = spawn(process.execPath, [APPD], {',
    '    env: { ...process.env, HUGINN_APPD_CLAUDE_DIR: c, ...env },',
    '  });',
    '};',
  ].join('\n');
  assert.deepEqual(startProblems(shape), [{ line: 4, problems: ['no HUGINN_USAGE_CCUSAGE'] }]);
});

test('the guard follows the names a start takes its env through, in their scope', () => {
  const env = `{ ...process.env${KEYS} }`;
  for (const ok of [
    `const env = ${env};\nconst d = spawn(process.execPath, [DAEMON], { env, stdio: 'ignore' });`,
    `let daemonEnv;\nfunction go() { return spawn(process.execPath, [DAEMON], { env: daemonEnv }); }\nbefore(() => { daemonEnv = ${env}; });`,
    `let opts;\nopts = { env: ${env}, stdio: 'ignore' };\nconst d = spawn(process.execPath, [DAEMON], opts);`,
    `function envFor(t) { return ${env}; }\nconst d = spawn(process.execPath, [DAEMON], { env: envFor(c) });`,
  ]) assert.deepEqual(startProblems(ok), [], ok);
  // fork and execFile count, and so does a constant that names the daemon after node flags.
  const kinds = "const APPD = path.join(__dirname, '..', 'huginn-appd.js');\n" +
    'const a = fork(APPD, [], { env: {} });\n' +
    "const b = execFileSync(process.execPath, ['--require', PRE, APPD], { env: {} });\n";
  assert.deepEqual(startProblems(kinds).map((s) => s.line), [2, 3]);
  // A parameter is not followed, and another function's env is out of this start's scope.
  const scoped = `function one() { const env = ${env}; return env; }\n` +
    'function two(env) { return spawn(process.execPath, [DAEMON], { env }); }\n' +
    'let daemonEnv;\nfunction three() { return spawn(process.execPath, [DAEMON], { env: daemonEnv }); }\n';
  assert.deepEqual(startProblems(scoped), [{ line: 2, problems: BOTH }, { line: 4, problems: BOTH }]);
  // A child that is not the daemon is not checked; a call the reader cannot follow is named.
  assert.deepEqual(startProblems("spawnSync('pgrep', ['-f', 'huginn-appd.js']);\nspawn(process.execPath, [HARNESS], {});"), []);
  assert.deepEqual(startProblems('\nspawn(process.execPath, [DAEMON], { env: {'), [{ line: 2, problems: ['a call the guard cannot read'] }]);
});

test('appdEnv: an empty scratch Claude folder, no ccusage, extra wins', () => {
  const { appdEnv } = require('./appd-env');
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-env-'));
  try {
    const env = appdEnv(tmp, { HUGINN_USAGE_CCUSAGE: '1', FOO: 'bar' });
    assert.strictEqual(env.HUGINN_APPD_CLAUDE_DIR, path.join(tmp, 'claude'));
    assert.deepEqual(fs.readdirSync(env.HUGINN_APPD_CLAUDE_DIR), []);
    assert.strictEqual(env.HUGINN_APPD_DATA, path.join(tmp, 'data'));
    assert.strictEqual(env.HUGINN_USAGE_CCUSAGE, '1');
    assert.strictEqual(env.FOO, 'bar');
    assert.strictEqual(appdEnv(tmp).HUGINN_USAGE_CCUSAGE, '0');
  } finally { fs.rmSync(tmp, { recursive: true, force: true }); }
});
