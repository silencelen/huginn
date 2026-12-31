'use strict';
// For the tests of a session on its way into the archive (archiving*.test.js): a daemon whose copies, cards and kills do what the
// scene wants. Not a test file.
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, BOX } = require('./final-review-rig');

const REAL_TMUX = execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
const real = (r, ...args) => execFileSync(REAL_TMUX, ['-L', r.sock, ...args], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] });

/**
 * A daemon whose copies wait for the file `go-<conversation>` (or `go`), whose cards fail with the code in the file `nocard`, whose
 * kills wait while there is `keep` and do nothing where there is `refuse`, and whose notices are written down.
 */
function world(label) {
  const r = rig(label);
  const at = (f) => path.join(r.tmp, f);
  fs.writeFileSync(at('gate.js'), `const M = require('node:module'); const fs = require('node:fs'); const path = require('node:path'); const T = ${JSON.stringify(r.tmp)};
const load = M._load; let done = null;
M._load = function (what, ...more) { const it = load.call(this, what, ...more);
  if (typeof what !== 'string' || !what.endsWith('archive-copy')) return it;
  done ||= { ...it, keepCopy: async (src, dst, ...a) => { const id = path.basename(path.dirname(dst)); fs.appendFileSync(path.join(T, 'copying-' + id), 'x');
    while (!fs.existsSync(path.join(T, 'go')) && !fs.existsSync(path.join(T, 'go-' + id))) await new Promise((ok) => setTimeout(ok, 20));
    return it.keepCopy(src, dst, ...a); } }; return done; };
const later = fs.promises.writeFile;   // the list of those that a start brings back, on a disk that is busy
fs.promises.writeFile = async function (f, ...a) { while (/active-sessions/.test(String(f)) && fs.existsSync(path.join(T, 'late'))) await new Promise((ok) => setTimeout(ok, 20)); return later.call(this, f, ...a); };
const write = fs.writeFileSync;
fs.writeFileSync = function (f, ...a) { let code = null; try { code = /record\\.json/.test(String(f)) && fs.readFileSync(path.join(T, 'nocard'), 'utf8'); } catch { /* it may */ }
  if (code) throw Object.assign(new Error(code + ': no card today'), { code }); return write.call(this, f, ...a); };`);
  fs.writeFileSync(at('relay.sh'), `printf '%s\\n' "$2" >> '${at('notices')}'\n`);
  fs.mkdirSync(at('bin'));
  // What a start brings back is opened with this one: it says its version and ends.
  fs.writeFileSync(at('bin/claude'), '#!/bin/sh\n[ "$1" != --version ] || echo "2.1.360 (Claude Code)"\n', { mode: 0o755 });
  fs.writeFileSync(at('bin/tmux'), `#!/bin/sh\ncase "$*" in *kill-session*) : > '${at('killing')}'; while [ -e '${at('keep')}' ]; do sleep 0.05; done; [ ! -e '${at('refuse')}' ] || exit 1;; esac\nexec ${REAL_TMUX} "$@"\n`, { mode: 0o755 });
  const w = { r, at };
  w.env = { NODE_OPTIONS: `--require ${at('gate.js')}`, HUGINN_APPD_TELEGRAM_SCRIPT: at('relay.sh'), HUGINN_APPD_RECONCILE_MS: '700', PATH: `${at('bin')}:${process.env.PATH}` };
  w.start = () => r.start(w.env);
  w.put = (f, text = '') => fs.writeFileSync(at(f), text);
  w.has = (f) => fs.existsSync(at(f));
  w.take = (f) => fs.rmSync(at(f), { force: true });
  w.told = (s) => { try { return fs.readFileSync(at('notices'), 'utf8').split(/^(?=.* was not archived$)/m).filter((n) => n.includes(`${s.name} was not archived`)); } catch { return []; } };
  /** The session itself, whatever it is called and whoever has its name: by its pane, of that server. */
  w.lives = (s) => { try { return real(r, 'list-panes', '-a', '-F', '#{pid} #{pane_id}').split('\n').includes(s.pane); } catch { return false; } };
  w.card = async (s) => ((await r.api('/v1/archive')).body.archives || []).find((x) => x.id === s.sid) || null;
  w.folder = (s) => { try { return fs.readdirSync(path.join(r.tmp, 'data', 'archive', s.sid)); } catch { return null; } };
  w.session = async (more = {}) => {
    const sid = more.sid || crypto.randomUUID();
    const file = path.join(r.tmp, 'claude', 'projects', '-srv-x', `${sid}.jsonl`);
    fs.mkdirSync(path.dirname(file), { recursive: true });
    const line = (text) => `${JSON.stringify({ type: 'user', uuid: crypto.randomUUID(), sessionId: sid, timestamp: new Date().toISOString(), message: { role: 'user', content: text } })}\n`;
    if (!fs.existsSync(file)) fs.writeFileSync(file, line('one') + line('two'));
    const s = await r.session(BOX, { state: 'idle', title: 'claude', sid, transcript: file, ...more });
    s.file = file;
    s.pane = real(r, 'display-message', '-p', '-t', `=${s.name}:`, '#{pid} #{pane_id}').trim();
    return s;
  };
  w.word = async (s) => ((await r.api('/v1/sessions')).body.sessions.find((x) => x.name === s.name) || {}).state;
  /** Asks for the archive with a wrap-up; it wraps up and is idle. */
  w.wraps = async (s) => {
    const a = await r.post(`/v1/sessions/${s.name}/archive`, {});
    assert.deepEqual([a.status, a.body.pending], [202, true], a.text);
    // Nothing says that the daemon has seen it run, and on a busy machine it may miss a short one: then it runs once more. Not
    // before the daemon would have settled it: it is to be idle for 3 s, and that is looked at every 10 s. One that ran again
    // earlier began its 3 s anew each time, and now and then it ran right into the archive that had just begun.
    const begun = () => new RegExp(`soft-end: ${s.name} settled, archiving`).test(r.log.slice(from));
    const from = r.log.length;
    for (const by = Date.now() + 90_000; !begun() && Date.now() < by;) {
      s.word('running'); await wait(700); s.word('idle');
      for (const end = Date.now() + 20_000; !begun() && Date.now() < end;) await wait(40);
    }
    assert.ok(begun(), `it never settled\n${r.log.split('\n').slice(-12).join('\n')}`);
  };
  /** And its copy is being made. */
  w.copies = async (s) => { await w.wraps(s); await r.until('its copy', () => w.has(`copying-${s.sid}`)); };
  w.go = (s) => w.put(`go-${s.sid}`);
  /** It goes on: it lives, there is no card, and nothing of a copy is left. */
  w.goesOn = async (s) => {
    await r.until('that the copy is gone', () => !w.folder(s));
    await wait(1200);   // nothing comes after it either: the reconcile, the tick, the kill
    assert.deepEqual([w.lives(s), await w.card(s), w.folder(s)], [true, null, null], r.log.split('\n').slice(-12).join('\n'));
  };
  w.archived = async (s) => {
    const c = await r.until('its card', async () => { const x = await w.card(s); return x && x.endedAt ? x : null; });
    assert.deepEqual([w.lives(s), w.folder(s).sort().filter((f) => /tmp|unpacked/.test(f)), 'before' in c], [false, [], false]);
    return c;
  };
  return w;
}

module.exports = { world, real };
