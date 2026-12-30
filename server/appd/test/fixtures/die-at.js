'use strict';
// Loaded ahead of a daemon under test (`node --require`): it is killed at the DIE_AT'th step of what it does with the messages that
// wait (`12 before`, `12 after`), a step being one that writes, moves or removes a file of theirs, loads or pastes one, presses
// Enter, or answers a request about them. With DIE_LOG each step is written down there, with its number.
const cp = require('node:child_process');
const fs = require('node:fs');
const http = require('node:http');
const [at, when] = String(process.env.DIE_AT || '').split(' ');
if (process.env.DIE_AT || process.env.DIE_LOG) {
  const append = fs.appendFileSync.bind(fs);
  let n = 0;
  const step = (what) => {
    const k = ++n;
    if (process.env.DIE_LOG) append(process.env.DIE_LOG, `${k} ${what}\n`);
    const here = (w) => { if (k === Number(at) && when === w) { if (process.env.DIE_LOG) append(process.env.DIE_LOG, `died ${w} ${k} ${what}\n`); process.kill(process.pid, 'SIGKILL'); for (;;); } };
    here('before');
    return () => here('after');
  };
  const ours = (f) => /\/\.?held\//.test(String(f)) && !/~alive/.test(String(f));
  for (const [fn, of] of [['writeFileSync', 0], ['renameSync', 1], ['unlinkSync', 0]]) {
    const real = fs[fn].bind(fs);
    fs[fn] = (...a) => { if (!ours(a[of])) return real(...a); const over = step(fn.replace('Sync', '')); try { return real(...a); } finally { over(); } };
  }
  const real = cp.execFile;
  cp.execFile = (file, args, ...more) => {
    const what = !Array.isArray(args) ? null : args.includes('load-buffer') ? 'load' : args.includes('paste-buffer') ? 'paste' : args.includes('send-keys') && args.includes('Enter') ? 'enter' : null;
    if (!what) return real(file, args, ...more);
    const over = step(what);
    const cb = more.pop();
    return real(file, args, ...more, (...r) => { over(); cb(...r); });
  };
  const end = http.ServerResponse.prototype.end;
  http.ServerResponse.prototype.end = function (...a) {
    if (!this.req || this.req.method !== 'POST' || !/\/(keys|queued\/)/.test(this.req.url || '')) return end.apply(this, a);
    const over = step('answer');
    const r = end.apply(this, a);
    if (when === 'after') setImmediate(() => setImmediate(over));
    return r;
  };
}
