'use strict';
// Every daemon a test starts (each spawn, fork or execFile of huginn-appd.js)
// must get a scratch Claude folder and the weekly ccusage switched off: through
// ./appd-env's appdEnv(), or by setting BOTH HUGINN_APPD_CLAUDE_DIR and
// HUGINN_USAGE_CCUSAGE in the env THAT start is given. Without them the daemon
// reads the real ~/.claude (see appd-env.js for the 2026-11-29 outage this
// prevents). The check is per start, not per file: a file with one isolated
// start once passed while four other starts in it read the real folder.
// "The env that start is given" is read the way JavaScript builds it: the last
// `env` wins, a let reassigned or a key deleted before the start counts, and a
// key read out of another env (`other.PORT`) brings none of that env's keys.
// The values must be scratch ones: HUGINN_APPD_CLAUDE_DIR not '' or unset (appd
// then reads ~/.claude), not the test's own value, not under the home; and
// HUGINN_USAGE_CCUSAGE the literal '0' ('1' only beside
// HUGINN_CCUSAGE_MEMORY_MAX 'off'). Two conservative rules close the aliases
// this reader does not track: a Claude folder built from userInfo(), from a
// name HOME, USERPROFILE or homedir, or from a name that holds process.env or
// was destructured from it or from process is named; and in a file that
// starts the daemon, a delete of HUGINN_APPD_CLAUDE_DIR from any object, or an
// Object.assign that sets HUGINN_APPD_CLAUDE_DIR or HUGINN_USAGE_CCUSAGE, names
// every start, unless DEFAULTS_TESTS lists the file with its reason.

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

/** `s` for a RegExp source, every special character escaped (a name here only ever holds `$` of them). */
const escRe = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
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
  const esc = escRe(name);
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

/**
 * The values NAME may hold at offset `at`, as spans: its initializer (a
 * function declaration is its own value) and, for a let or var, every
 * assignment to it in its block, so a reassigned env is read as each value it
 * may hold; `blk` is that block. { param: true } for a parameter; null unset.
 */
function valuesOf(m, name, at) {
  const held = meaning(m, name, at);
  if (!held || held.param) return held;
  const esc = escRe(name);
  const lead = new RegExp(`^(?:(?:const|let|var)\\s+)?${esc}\\s*=`);
  const spans = [];
  for (const [p, q] of held.spans) {
    const x = lead.exec(m.mask.slice(p, q));
    if (x) spans.push([p + x[0].length, q]);
    else if (/^function\b/.test(m.mask.slice(p, q))) spans.push([p, q]);
  }
  const first = m.mask.slice(held.spans[0][0], held.spans[0][1]);
  let blk = [0, m.mask.length];
  if (/^(?:const|let|var|function)\b/.test(first)) blk = blockOf(m, held.spans[0][0]) || blk;
  if (/^(?:let|var)\b/.test(first)) {
    const assign = new RegExp(`(?<!\\b(?:const|let|var)\\s+)(?<![\\w$.])${esc}\\s*=(?![=>])`, 'g');
    let x;
    while ((x = assign.exec(m.mask))) {
      const v = x.index + x[0].length;
      if (x.index > blk[0] && x.index < blk[1]) spans.push([v, exprEnd(m.mask, v)]);
    }
  }
  return { spans, blk };
}

/** What is done to NAME's object inside [a, b): `delete NAME.K` (del) and `NAME.K = v` (a value span). */
function mutations(m, name, [a, b]) {
  const esc = escRe(name);
  const re = new RegExp(`(\\bdelete\\s+)?(?<![\\w$.])${esc}\\s*(?:\\.\\s*([A-Za-z_$][\\w$]*)|\\[\\s*(['"])_*\\3\\s*\\])(\\s*=(?![=>]))?`, 'g');
  const out = [];
  let x;
  while ((x = re.exec(m.mask))) {
    if (x.index < a || x.index >= b || !(x[1] || x[4])) continue;
    const key = x[2] || /\[\s*(['"])(.*?)\1/.exec(m.code.slice(x.index, x.index + x[0].length))[2];
    const v = x.index + x[0].length;
    out.push(x[1] ? { key, del: true } : { key, a: v, b: exprEnd(m.mask, v) });
  }
  return out;
}

/** objKeys of a name: each value it may hold, then the members deleted from it or set on it in its block. */
function nameKeys(m, name, at, depth) {
  const held = valuesOf(m, name, at);
  if (!held || held.param) return new Map();
  m.busy = m.busy || new Set();
  // met again inside its own new value (`env = { ...env, K: v }`), a name stands for its first value
  const again = m.busy.has(name);
  m.busy.add(name);
  let out;
  try {
    out = combine((again ? held.spans.slice(0, 1) : held.spans).map(([p, q]) => objKeys(m, p, q, depth + 1)));
  } finally {
    if (!again) m.busy.delete(name);
  }
  for (const mu of mutations(m, name, held.blk)) {
    const e = out.get(mu.key);
    if (mu.del) { if (e) e.sure = false; } else out.set(mu.key, { vals: [...(e ? e.vals : []), { a: mu.a, b: mu.b }], sure: !!(e && e.sure) });
  }
  return out;
}

/** The keys of a value that is one of several: set surely only when every one sets it; any of their values. */
function combine(maps) {
  const out = new Map();
  for (const mp of maps) for (const [k, v] of mp) out.set(k, { vals: [...(out.has(k) ? out.get(k).vals : []), ...v.vals], sure: true });
  for (const [k, e] of out) e.sure = maps.every((mp) => mp.has(k) && mp.get(k).sure);
  return out;
}

/** Spread `src` into `dst`, in order: a key src surely sets replaces dst's; a key it may set adds its values. */
function merge(dst, src) {
  for (const [k, v] of src) {
    const d = dst.get(k);
    dst.set(k, v.sure || !d ? { vals: v.vals.slice(), sure: v.sure } : { vals: d.vals.concat(v.vals), sure: d.sure });
  }
  return dst;
}

/** The alternatives of `c ? A : B`, `A || B` and `A ?? B` at the top of [a, b); [[a, b]] for none. */
function branches(mask, a, b) {
  let d = 0;
  for (let k = a; k < b; k++) {
    const c = mask[k];
    if (OPEN[c]) d++;
    else if (c === ')' || c === ']' || c === '}') d--;
    else if (d === 0 && (c === '|' || c === '?') && mask[k + 1] === c) return [[a, k], ...branches(mask, k + 2, b)];
    else if (d === 0 && c === '?' && mask[k + 1] !== '.') {
      let dd = 0;
      let q = 0;
      for (let j = k + 1; j < b; j++) {
        const e = mask[j];
        if (OPEN[e]) dd++;
        else if (e === ')' || e === ']' || e === '}') dd--;
        else if (dd === 0 && e === '?' && mask[j + 1] !== '.' && mask[j + 1] !== '?' && mask[j - 1] !== '?') q++;
        else if (dd === 0 && e === ':') { if (!q) return [[k + 1, j], [j + 1, b]]; q--; }
      }
      return [[a, b]];
    }
  }
  return [[a, b]];
}

/** The keys a spread (or a merged argument) brings; a parameter brings what this file's calls pass for it. */
function spreadKeys(m, p, q, depth) {
  const t = m.mask.slice(p, q).trim();
  const held = /^[A-Za-z_$][\w$]*$/.test(t) ? meaning(m, t, p) : null;
  return held && held.param ? callerKeys(m, t, p, depth) : objKeys(m, p, q, depth + 1);
}

/** A parameter spread into an object: what the calls of its function in this file pass there, never surely. */
function callerKeys(m, name, at, depth) {
  const out = new Map();
  const f = m.fns.filter((g) => g.bodyAt <= at && at <= g.bodyEnd && g.names.includes(name))
    .sort((x, y) => (x.bodyEnd - x.at) - (y.bodyEnd - y.at))[0];
  if (!f || depth > 6) return out;
  const esc = escRe(name);
  const pc = m.mask[f.at] === '(' ? closeOf(m.mask, f.at) : -1;
  const idx = pc < 0 ? 0 : parts(m.mask, f.at + 1, pc).findIndex(([p, q]) => new RegExp(`(?<![\\w$])${esc}(?![\\w$])`).test(m.mask.slice(p, q)));
  const nm = /(?:\bfunction\s*\*?\s*([A-Za-z_$][\w$]*)|\b([A-Za-z_$][\w$]*)\s*=\s*(?:async\s+)?|\b([A-Za-z_$][\w$]*))\s*$/.exec(m.mask.slice(Math.max(0, f.at - 60), f.at));
  const fname = nm && (nm[1] || nm[2] || nm[3]);
  if (idx < 0 || !fname || /^(?:async|function|if|for|while|switch|catch|return)$/.test(fname)) return out;
  const call = new RegExp(`(?<![\\w$.])${escRe(fname)}\\s*\\(`, 'g');
  let x;
  while ((x = call.exec(m.mask))) {
    const open = x.index + x[0].length - 1;
    const close = closeOf(m.mask, open);
    if (open === f.at || close < 0) continue;
    const arg = parts(m.mask, open + 1, close)[idx];
    if (arg) for (const [k, v] of objKeys(m, arg[0], arg[1], depth + 1)) merge(out, new Map([[k, { vals: v.vals, sure: false }]]));
  }
  return out;
}

/** The expressions a local function NAME returns; [] when NAME is not one. */
function returnsOf(m, name, at) {
  const held = valuesOf(m, name, at);
  const out = [];
  for (const [p, q] of (held && held.spans) || []) {
    if (!/^\s*(?:async\b|function\b|\(|[A-Za-z_$][\w$]*\s*=>)/.test(m.mask.slice(p, q))) continue;
    const f = m.fns.find((g) => g.at >= p && g.at < q);
    if (!f) continue;
    if (m.mask[f.bodyAt] !== '{') { out.push([f.bodyAt, f.bodyEnd]); continue; }
    for (const r of m.mask.slice(f.bodyAt, f.bodyEnd).matchAll(/\breturn\b/g)) {
      const ra = f.bodyAt + r.index;
      if (!m.fns.some((g) => g.bodyAt > f.bodyAt && g.bodyAt < ra && ra < g.bodyEnd)) out.push([ra + 6, exprEnd(m.mask, ra + 6)]);
    }
  }
  return out;
}

/**
 * The keys the expression in [a, b) sets when it is used as an object (an env,
 * or a child's options): Map key -> { vals, sure }, `vals` the value spans the
 * key may hold ({ ok } / { lit } for appdEnv's own), `sure` when every path
 * sets it. It follows names, object literals and their spreads in order (the
 * last key wins, as in JavaScript), `x.key` of an object it reads, branches,
 * local functions' returns, appdEnv() and Object.assign(). A key's VALUE is
 * never read for keys: `{ PORT: other.PORT }` brings none of `other`'s.
 */
function objKeys(m, a, b, depth = 0) {
  const out = new Map();
  while (a < b && /\s/.test(m.mask[a])) a++;
  while (b > a && /\s/.test(m.mask[b - 1])) b--;
  const aw = /^await\s+/.exec(m.mask.slice(a, b));
  if (aw) a += aw[0].length;
  if (depth > 8 || a >= b) return out;
  const s = m.mask.slice(a, b);
  if (s[0] === '(' && closeOf(m.mask, a) === b - 1) return objKeys(m, a + 1, b - 1, depth + 1);
  // an assignment is its value: `const env = daemonEnv = { ... }`
  const asg = /^[A-Za-z_$][\w$]*(?:\s*\.\s*[A-Za-z_$][\w$]*)*\s*=(?![=>])/.exec(s);
  if (asg) return objKeys(m, a + asg[0].length, b, depth + 1);
  const alt = branches(m.mask, a, b);
  if (alt.length > 1) return combine(alt.map(([p, q]) => objKeys(m, p, q, depth + 1)));
  if (/^[A-Za-z_$][\w$]*$/.test(s)) return nameKeys(m, s, a, depth);
  const mem = /^([A-Za-z_$][\w$]*)\s*\.\s*([A-Za-z_$][\w$]*)$/.exec(s);
  if (mem) {
    const e = nameKeys(m, mem[1], a, depth).get(mem[2]);
    return e ? combine(e.vals.filter((v) => v.b !== undefined).map((v) => objKeys(m, v.a, v.b, depth + 1))) : out;
  }
  if (s[0] === '{' && closeOf(m.mask, a) === b - 1) {
    for (const [p, q] of parts(m.mask, a + 1, b - 1)) {
      const e = m.mask.slice(p, q);
      const sp = /^\s*\.\.\./.exec(e);
      if (sp) { merge(out, spreadKeys(m, p + sp[0].length, q, depth)); continue; }
      const c = e.indexOf(':');
      const k = /^\s*(?:([A-Za-z_$][\w$]*)|(['"])(.*)\2)\s*$/.exec(m.code.slice(p, c < 0 ? q : p + c));
      if (k) out.set(k[1] || k[3], { vals: [c < 0 ? { a: p, b: q } : { a: p + c + 1, b: q }], sure: true });
    }
    return out;
  }
  const call = /^([A-Za-z_$][\w$]*(?:\s*\.\s*[A-Za-z_$][\w$]*)?)\s*\(/.exec(s);
  if (call && closeOf(m.mask, a + call[0].length - 1) === b - 1) {
    const args = parts(m.mask, a + call[0].length, b - 1);
    const fn = call[1].replace(/\s+/g, '');
    if (fn === 'appdEnv') {
      // ./appd-env: a scratch Claude folder and no ccusage, then `extra` wins
      out.set('HUGINN_APPD_CLAUDE_DIR', { vals: [{ ok: true }], sure: true });
      out.set('HUGINN_USAGE_CCUSAGE', { vals: [{ lit: '0' }], sure: true });
      out.set('HUGINN_CCUSAGE_MEMORY_MAX', { vals: [{ lit: 'off' }], sure: true });
      return args[1] ? merge(out, spreadKeys(m, args[1][0], args[1][1], depth)) : out;
    }
    if (fn === 'Object.assign') {
      for (const [p, q] of args) merge(out, spreadKeys(m, p, q, depth));
      return out;
    }
    if (!fn.includes('.')) return combine(returnsOf(m, fn, a).map(([p, q]) => objKeys(m, p, q, depth + 1)));
  }
  return out;
}

/** The names a destructuring pattern binds, read from its inside [a, b), into `out`. */
function patternNames(m, a, b, out) {
  for (const [p, q] of parts(m.mask, a, b)) {
    // `key: binding = default` binds the binding, `name = default` the name, `...rest` the rest
    let s = p;
    let end = q;
    let depth = 0;
    for (let i = p; i < q; i++) {
      const c = m.mask[i];
      if ('([{'.includes(c)) depth++;
      else if (')]}'.includes(c)) depth--;
      else if (!depth && c === ':' && s === p) s = i + 1;
      else if (!depth && c === '=' && m.mask[i + 1] !== '>') { end = i; break; }
    }
    while (s < end && /[\s.]/.test(m.mask[s])) s++;
    if (m.mask[s] === '{' || m.mask[s] === '[') patternNames(m, s + 1, closeOf(m.mask, s), out);
    else {
      const n = /^[A-Za-z_$][\w$]*/.exec(m.mask.slice(s, end));
      if (n) out.add(n[0]);
    }
  }
}

/**
 * The names that hold the test's own env, file-wide and in any scope: bound to process.env
 * (`const penv = process.env`) or destructured from it or from process (`const { HOME } =
 * process.env`, `const { env } = process`). No alias is followed further than that.
 */
function envNames(m) {
  if (m.envNames) return m.envNames;
  const out = new Set();
  const held = /(?<![\w$.])([A-Za-z_$][\w$]*)\s*=(?![=>])(?=\s*(?:[A-Za-z_$][\w$]*\s*=(?![=>])\s*)*process\s*\.\s*env\b(?!\s*\??\.|\s*\[))/g;
  for (const x of m.mask.matchAll(held)) out.add(x[1]);
  const from = /^\s*=\s*process\b(?:\s*\.\s*env\b)?(?!\s*\??\.|\s*\[)/;
  for (const x of m.mask.matchAll(/\b(?:const|let|var)\s*([{[])/g)) {
    const open = x.index + x[0].length - 1;
    const close = closeOf(m.mask, open);
    if (close > open && from.test(m.mask.slice(close + 1, close + 64))) patternNames(m, open + 1, close, out);
  }
  return (m.envNames = out);
}

/**
 * A HUGINN_APPD_CLAUDE_DIR value that can be the real folder: '' or unset, the test's own value, a
 * home path, or one built from the home or the test's own env by any name: from `userInfo(`, from
 * a name HOME, USERPROFILE or homedir, or from a name envNames() lists. The rules are conservative:
 * a scratch folder built from such a name is named too.
 */
function notScratch(m, v, depth = 0) {
  if (v.ok) return false;
  const s = m.code.slice(v.a, v.b).trim();
  if (/^(?:''|""|``|undefined|null)$/.test(s)) return true;
  if (/\b(?:HOME|USERPROFILE|homedir)\b|\buserInfo\s*\(/.test(resolved(m, v.a, v.b))) return true;
  const env = envNames(m);
  // read on the mask, so a word inside a string is not a name
  const words = env.size ? resolved({ ...m, code: m.mask }, v.a, v.b).matchAll(/(?<![\w$.])[A-Za-z_$][\w$]*/g) : [];
  for (const w of words) if (env.has(w[0])) return true;
  if (/^[A-Za-z_$][\w$]*$/.test(s)) {
    const held = depth < 4 ? valuesOf(m, s, v.a) : null;
    return !!(held && held.spans && held.spans.some(([p, q]) => notScratch(m, { a: p, b: q }, depth + 1)));
  }
  return /\bhomedir\s*\(|\bprocess\.env\s*(?:\.\s*(?:HOME|USERPROFILE|HUGINN_APPD_CLAUDE_DIR)\b|\[)|['"`]\s*(?:~|\/root\b|\/home\/)/.test(resolved(m, v.a, v.b));
}

/** The string a value is when it is one literal (a name followed to its one value); null otherwise. */
function literalOf(m, v, depth = 0) {
  if (v.lit !== undefined) return v.lit;
  const s = m.code.slice(v.a, v.b).trim();
  const l = /^(['"`])([^'"`$\\]*)\1$/.exec(s);
  if (l) return l[2];
  const held = depth < 4 && /^[A-Za-z_$][\w$]*$/.test(s) ? valuesOf(m, s, v.a) : null;
  return held && held.spans && held.spans.length === 1 ? literalOf(m, { a: held.spans[0][0], b: held.spans[0][1] }, depth + 1) : null;
}

/** What is wrong with the env a start gets (its keys, or null when it inherits the test's own). */
function problemsOf(m, env) {
  const problems = [];
  const dir = env && env.get('HUGINN_APPD_CLAUDE_DIR');
  const cc = env && env.get('HUGINN_USAGE_CCUSAGE');
  const mem = env && env.get('HUGINN_CCUSAGE_MEMORY_MAX');
  if (!dir || !dir.sure) problems.push('no HUGINN_APPD_CLAUDE_DIR');
  else if (dir.vals.some((v) => notScratch(m, v))) problems.push('HUGINN_APPD_CLAUDE_DIR not a scratch folder');
  if (!cc || !cc.sure) problems.push('no HUGINN_USAGE_CCUSAGE');
  else {
    const lits = cc.vals.map((v) => literalOf(m, v));
    // A daemon with the weekly job ON would put it in a REAL systemd scope on a
    // systemd host (lib/hostguard ccusageInvocation): such a test switches it off.
    if (lits.some((l) => l !== '0' && l !== '1')) problems.push("HUGINN_USAGE_CCUSAGE not '0'");
    else if (lits.includes('1') && !(mem && mem.vals.length && mem.vals.every((v) => literalOf(m, v) === 'off'))) {
      problems.push("HUGINN_USAGE_CCUSAGE '1' without HUGINN_CCUSAGE_MEMORY_MAX 'off'");
    }
  }
  return problems;
}

// Known limits: starts this reader never sees, which no test here uses (the
// guard before the per-start check missed them too): node held in a variable
// or taken as process.argv[0], a promisified execFile, exec of a command line,
// the script imported under a name other than DAEMON or written without .js,
// an argv built with .concat. A value that reaches a start through a parameter
// is not followed to the callers, except a parameter spread into an object,
// whose calls in the same file are merged without telling them apart.

// A test of appd's defaults may delete the Claude folder, or set a key with Object.assign, on
// purpose: list it here as file name -> why, and envChanges() is not applied to it. None today.
const DEFAULTS_TESTS = new Map();

/**
 * Changes to an env that this reader does not tie to one start: `delete X.HUGINN_APPD_CLAUDE_DIR`
 * (dot or bracket) and an `Object.assign(X, …)` whose object literal sets HUGINN_APPD_CLAUDE_DIR or
 * HUGINN_USAGE_CCUSAGE, X anything: [{ key, problem }], the problem with the change's line.
 */
function envChanges(m, src) {
  const out = [];
  const line = (i) => src.slice(0, i).split('\n').length;
  for (const x of m.mask.matchAll(/\bdelete\s+([^;\n]*)/g)) {
    const a = x.index + x[0].length - x[1].length;
    if (/(?:\.\s*|\[\s*['"`])HUGINN_APPD_CLAUDE_DIR\b/.test(m.code.slice(a, a + x[1].length))) {
      out.push({ key: 'HUGINN_APPD_CLAUDE_DIR', problem: `HUGINN_APPD_CLAUDE_DIR deleted (line ${line(x.index)})` });
    }
  }
  for (const x of m.mask.matchAll(/\bObject\s*\.\s*assign\s*\(/g)) {
    const open = x.index + x[0].length - 1;
    const close = closeOf(m.mask, open);
    if (close < 0) continue;
    for (let [p, q] of parts(m.mask, open + 1, close).slice(1)) {
      while (p < q && /\s/.test(m.mask[p])) p++;
      while (q > p && /\s/.test(m.mask[q - 1])) q--;
      if (m.mask[p] !== '{' || closeOf(m.mask, p) !== q - 1) continue;
      for (const [kp, kq] of parts(m.mask, p + 1, q - 1)) {
        const c = m.mask.slice(kp, kq).indexOf(':');
        const k = /^\s*\[?\s*(['"`]?)(HUGINN_APPD_CLAUDE_DIR|HUGINN_USAGE_CCUSAGE)\1\s*\]?\s*$/.exec(m.code.slice(kp, c < 0 ? kq : kp + c));
        if (k) out.push({ key: k[2], problem: `${k[2]} set by Object.assign (line ${line(x.index)})` });
      }
    }
  }
  return out;
}

/**
 * Every start of huginn-appd.js in a source: { line, env, problems } (env: its keys, or null when
 * inherited). `file` is the source's file name, for DEFAULTS_TESTS.
 */
function daemonStarts(src, file) {
  const m = masks(src);
  const out = [];
  const call = /\b(spawn|spawnSync|fork|execFile|execFileSync)\s*\(/g;
  let x;
  while ((x = call.exec(m.mask))) {
    const open = x.index + x[0].length - 1;
    const close = closeOf(m.mask, open);
    const line = src.slice(0, x.index).split('\n').length;
    // A call this reader cannot follow is named, never passed unseen.
    if (close < 0) { out.push({ line, env: null, unread: true, problems: ['a call the guard cannot read'] }); continue; }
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
    for (const [p, q] of args.slice(argvAt + 1)) {
      const o = objKeys(m, p, q).get('env');
      if (!o) continue;
      const vs = o.vals.filter((v) => v.b !== undefined).map((v) => objKeys(m, v.a, v.b));
      // an env set on only some paths leaves the others inheriting the test's own
      if (!o.sure) vs.push(new Map());
      env = combine(vs);
      break;
    }
    out.push({ line, env, problems: problemsOf(m, env) });
  }
  // a Claude folder deleted, or a key set by Object.assign, anywhere in the file names every start
  // in it; a start already named for that key keeps its own problem
  const changes = out.length && !DEFAULTS_TESTS.has(file) ? envChanges(m, src) : [];
  for (const s of out) {
    for (const c of changes) if (!s.problems.some((p) => p.includes(c.key))) s.problems.push(c.problem);
  }
  return out;
}

/** The problems with each daemon start in a source: [{ line, problems }], only the starts that have some. */
function startProblems(src, starts = daemonStarts(src)) {
  return starts.filter((s) => s.problems.length).map(({ line, problems }) => ({ line, problems }));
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
    const starts = daemonStarts(src, f);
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

test('the guard reads the env a start really gets: borrowed, overridden, reassigned, deleted or wrong keys are named', () => {
  const D = 'spawn(process.execPath, [DAEMON], ';
  const isolated = `{ ...process.env${KEYS} }`;
  const DIR = ['HUGINN_APPD_CLAUDE_DIR not a scratch folder'];
  const CC0 = ["HUGINN_USAGE_CCUSAGE not '0'"];
  const cases = [
    // a key read out of another env is a value: it brings none of that env's keys
    [`const envA = { ...process.env${KEYS}, HUGINN_APPD_PORT: '1' };\n${D}{ env: envA });\n` +
      `${D}{ env: { ...process.env, HUGINN_APPD_PORT: String(Number(envA.HUGINN_APPD_PORT) + 1) } });`, [{ line: 3, problems: BOTH }]],
    [`${D}{ env: { ...process.env, HUGINN_APPD_DATA: appdEnv(tmp).HUGINN_APPD_DATA } });`, [{ line: 1, problems: BOTH }]],
    // the last env wins, as in JavaScript
    [`const common = { env: ${isolated} };\n${D}{ ...common, env: process.env });`, [{ line: 2, problems: BOTH }]],
    [`const common = { env: ${isolated} };\n${D}{ env: process.env, ...common });`, []],
    // a let reassigned before the start is read as each value it may hold
    [`let env = ${isolated};\ntest('x', () => {\n  env = { ...process.env, HUGINN_APPD_DATA: d };\n  ${D}{ env });\n});`, [{ line: 4, problems: BOTH }]],
    [`let env = ${isolated};\nenv = { ...env, HUGINN_APPD_PORT: p };\n${D}{ env });`, []],
    [`let daemonEnv;\nconst env = daemonEnv = ${isolated};\n${D}{ env });`, []],
    // a key deleted from the env
    [`const env = ${isolated};\ndelete env.HUGINN_APPD_CLAUDE_DIR;\n${D}{ env });`, [{ line: 3, problems: ['no HUGINN_APPD_CLAUDE_DIR'] }]],
    // wrong values: appd reads the real ~/.claude when the folder is unset or ''
    [`${D}{ env: { ...process.env, HUGINN_APPD_CLAUDE_DIR: process.env.HUGINN_APPD_CLAUDE_DIR, HUGINN_USAGE_CCUSAGE: '0' } });`, [{ line: 1, problems: DIR }]],
    [`${D}{ env: { ...process.env, HUGINN_APPD_CLAUDE_DIR: '', HUGINN_USAGE_CCUSAGE: '0' } });`, [{ line: 1, problems: DIR }]],
    [`${D}{ env: { ...process.env, HUGINN_APPD_CLAUDE_DIR: path.join(os.homedir(), '.claude'), HUGINN_USAGE_CCUSAGE: '0' } });`, [{ line: 1, problems: DIR }]],
    [`${D}{ env: appdEnv(tmp, { HUGINN_APPD_CLAUDE_DIR: '' }) });`, [{ line: 1, problems: DIR }]],
    [`function startDaemon(extra) {\n  return ${D}{ env: { ...process.env${KEYS}, ...extra } });\n}\nstartDaemon({ HUGINN_APPD_CLAUDE_DIR: '' });`, [{ line: 2, problems: DIR }]],
    [`function startDaemon(extra) {\n  return ${D}{ env: { ...process.env${KEYS}, ...extra } });\n}\nstartDaemon({ HUGINN_APPD_PORT: p });`, []],
    [`${D}{ env: { ...process.env, HUGINN_APPD_CLAUDE_DIR: c, HUGINN_USAGE_CCUSAGE: process.env.HUGINN_USAGE_CCUSAGE } });`, [{ line: 1, problems: CC0 }]],
    [`${D}{ env: appdEnv(tmp, { HUGINN_USAGE_CCUSAGE: '' }) });`, [{ line: 1, problems: CC0 }]],
  ];
  for (const [src, want] of cases) assert.deepEqual(startProblems(src), want, src);
});

test('the guard names a Claude folder built from the home or the env by any name, and a delete or Object.assign of the keys', () => {
  const D = 'spawn(process.execPath, [DAEMON], ';
  const isolated = `{ ...process.env${KEYS} }`;
  const DIR = ['HUGINN_APPD_CLAUDE_DIR not a scratch folder'];
  const dir = (v) => `${D}{ env: { ...process.env, HUGINN_APPD_CLAUDE_DIR: ${v}, HUGINN_USAGE_CCUSAGE: '0' } });`;
  const del = (line) => [`HUGINN_APPD_CLAUDE_DIR deleted (line ${line})`];
  const cases = [
    // built from userInfo(), or from a name HOME, USERPROFILE or homedir
    [dir("path.join('/srv', os.userInfo().username, '.claude')"), [{ line: 1, problems: DIR }]],
    [`function go(HOME) {\n  ${dir("path.join(HOME, '.claude')")}\n}`, [{ line: 2, problems: DIR }]],
    [`function go(USERPROFILE) {\n  ${dir("path.join(USERPROFILE, '.claude')")}\n}`, [{ line: 2, problems: DIR }]],
    [`const h = os.homedir;\n${dir("path.join(h(), '.claude')")}`, [{ line: 2, problems: DIR }]],
    // built from a name bound to process.env, or destructured from it or from process
    [`const penv = process.env;\n${dir("path.join(penv.TMPDIR, 'claude')")}`, [{ line: 2, problems: DIR }]],
    [`let e;\ne = process.env;\n${dir("path.join(e.TMPDIR, 'claude')")}`, [{ line: 3, problems: DIR }]],
    [`const { TMPDIR } = process.env;\n${dir("path.join(TMPDIR, 'claude')")}`, [{ line: 2, problems: DIR }]],
    [`const { TMPDIR: t = '/tmp' } = process.env;\n${dir('t')}`, [{ line: 2, problems: DIR }]],
    [`const { env } = process;\n${dir("path.join(env.TMPDIR, 'claude')")}`, [{ line: 2, problems: DIR }]],
    [`const { env: { TMPDIR } } = process;\n${dir("path.join(TMPDIR, 'claude')")}`, [{ line: 2, problems: DIR }]],
    // a scratch folder still passes: a lowercase home under the scratch, an env name the value does not use
    [`const home = path.join(tmp, 'home');\n${dir("path.join(home, '.claude')")}`, []],
    [`const { PATH } = process.env;\n${dir("path.join(tmp, 'claude')")}`, []],
    // a delete of the Claude folder (dot or bracket), through any name, names every start in the file
    [`const env = ${isolated};\nconst e2 = env;\ndelete e2.HUGINN_APPD_CLAUDE_DIR;\n${D}{ env });\n${D}{ env: ${isolated} });`,
      [{ line: 4, problems: del(3) }, { line: 5, problems: del(3) }]],
    [`const env = ${isolated};\ndelete opts.env['HUGINN_APPD_CLAUDE_DIR'];\n${D}{ env });`, [{ line: 3, problems: del(2) }]],
    // so does an Object.assign whose object literal sets either key
    [`const env = ${isolated};\nObject.assign(env, { HUGINN_APPD_CLAUDE_DIR: c2 });\n${D}{ env });`,
      [{ line: 3, problems: ['HUGINN_APPD_CLAUDE_DIR set by Object.assign (line 2)'] }]],
    [`const env = ${isolated};\nObject.assign(env, x, { 'HUGINN_USAGE_CCUSAGE': '1' });\n${D}{ env });`,
      [{ line: 3, problems: ['HUGINN_USAGE_CCUSAGE set by Object.assign (line 2)'] }]],
    // other keys are not named; a start already named for the key keeps its own problem
    [`const env = ${isolated};\ndelete env.HUGINN_APPD_PORT;\nObject.assign(env, { HUGINN_APPD_PORT: p });\n${D}{ env });`, []],
    [`const env = ${isolated};\ndelete env.HUGINN_APPD_CLAUDE_DIR;\n${D}{ env });`, [{ line: 3, problems: ['no HUGINN_APPD_CLAUDE_DIR'] }]],
    // a file that starts no daemon is not named
    ['const env = {};\ndelete env.HUGINN_APPD_CLAUDE_DIR;', []],
  ];
  for (const [src, want] of cases) assert.deepEqual(startProblems(src), want, src);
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
