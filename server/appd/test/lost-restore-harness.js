'use strict';
// The scratch host the lost-server restore suites run their daemons on
// (2026-11-29). Not a test file (no `.test.js`).
//
// SAFETY, all of it in one place:
//   * a PRIVATE tmux socket (`-L`), named by the suite for its own pid, and
//     every tmux server on it is started with the stand-in PATH below, so a
//     session the daemon brings back runs the stand-in `claude` — never the
//     real one. Every pane runs an inert `cat` or that stand-in, and goes with
//     the server (tmux-cleanup.js stops it when the process exits);
//   * the systemctl and systemd-run the daemon runs are test/tmux-shim.js's
//     unit stand-ins (systemd-run refuses any command without `-L`), and the
//     only pid ever written into a stand-in unit is this suite's own private
//     server's — set to 0 BEFORE that server is killed, so no "socket lost"
//     verdict can signal a pid the kernel has handed to something else;
//   * the journalctl is a stand-in that prints a file; the /proc the daemon
//     reads cgroups and command lines from is a scratch directory; the
//     /proc/meminfo it paces on and the boot id it tells a reboot by are
//     scratch files;
//   * FCM is recorded, never sent: a `--require`d fetch shim answers Google's
//     two hosts and writes each send's body to a file (routes-headroom.test.js);
//   * ports the kernel just handed out, scratch HOME / data / state / Claude
//     folders (appd-env), and no weekly ccusage.

require('./no-owner-contact');
const { spawn, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const http = require('node:http');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { appdEnv } = require('./appd-env');
const { unitStubs, REAL_TMUX } = require('./tmux-shim');
const { budget } = require('./load-budget');

const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const CLEANUP_CLI = path.join(__dirname, '..', '..', 'bin', 'huginn-cleanup');
const GiB = 1024 ** 3;
const UNITS = ['huginn-tmux.service', ...Array.from({ length: 8 }, (_, i) => `huginn-tmux-${i + 2}.service`)];
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/** A port the kernel just handed out, never a computed one (see routes-tls.test.js). */
function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.on('error', reject);
    srv.listen(0, '127.0.0.1', () => { const { port } = srv.address(); srv.close(() => resolve(port)); });
  });
}

/** What systemd prints for a server that the OOM killer took. */
const OOM_JOURNAL = [
  'Started huginn-tmux.service - /usr/bin/tmux start-server ; set-option -g exit-empty off.',
  'huginn-tmux.service: A process of this unit has been killed by the OOM killer.',
  'huginn-tmux.service: Main process exited, code=killed, status=9/KILL',
  "huginn-tmux.service: Failed with result 'oom-kill'.",
  'huginn-tmux.service: Consumed 1h 2min 3.456s CPU time, 9.1G memory peak.',
].join('\n');

/**
 * `claudeVersion`: the Claude Code version the stand-in reports, `2.0.0` unless a
 * suite asks for another (a project session's context ceiling is passed only on
 * 2.1.304 or later). Asked for, it is also written as the install's own
 * package.json beside the stand-in, which is where the daemon reads the version at
 * start (runtime claudeVersionFromPath) — a reboot's restore runs before anything
 * asks `--version`. Not asked for, nothing beside the stand-in changes.
 */
function harness(tag, sock, { claudeVersion = null } = {}) {
  if (claudeVersion !== null && !/^\d+\.\d+\.\d+$/.test(String(claudeVersion))) {
    throw new Error(`harness: claudeVersion is x.y.z, not ${JSON.stringify(claudeVersion)}`);
  }
  const tmp = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), `appd-${tag}-`)));
  const dir = (...p) => { const d = path.join(tmp, ...p); fs.mkdirSync(d, { recursive: true }); return d; };
  const dataDir = dir('data');
  const stateDir = dir('state');
  const claudeDir = dir('claude');
  const home = dir('home');
  const bin = dir('bin');
  const procDir = dir('proc');
  const journalDir = dir('journal');
  const roots = dir('roots');
  for (const r of ['tmp', 'vartmp', 'log', 'coredump', 'proc']) dir('roots', r);
  const claudeLog = path.join(tmp, 'claude-calls.log');
  const pushLog = path.join(tmp, 'push-sends.jsonl');
  const meminfoFile = path.join(tmp, 'meminfo');
  // The kernel's boot id as the daemon reads it: one per scratch host, until reboot() makes another.
  const bootIdFile = path.join(tmp, 'boot_id');
  fs.writeFileSync(bootIdFile, `${crypto.randomUUID()}\n`);
  fs.writeFileSync(claudeLog, '');
  fs.writeFileSync(pushLog, '');
  const token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });

  // The stand-in `claude`: a session's launch records the pane it runs in, where
  // it was started and with what, then holds its pane open and runs nothing. The
  // daemon's own questions (`--version` for the status, `auth …`) get an answer
  // and are not launches (QUESTION below). The pane is `<server pid>:<pane id>`
  // ($TMUX is `<socket>,<server pid>,<session>`), with the stand-in's parent and
  // own pid — one of them is the pane's process, which a respawn changes — so
  // settledCalls() can tell which launches have logged.
  fs.writeFileSync(path.join(bin, 'claude'), [
    '#!/bin/sh',
    'case "$1" in',
    `  --version|-v) echo '${claudeVersion || '2.0.0'} (Claude Code)'; exit 0 ;;`,
    '  auth|-p|--print|mcp|config|doctor|update) exit 1 ;;',
    'esac',
    'srv=${TMUX#*,}; srv=${srv%%,*}',
    'printf \'%s:%s\\t%s %s\\t%s\\t%s\\n\' "$srv" "$TMUX_PANE" "$PPID" "$$" "$(pwd)" "$*" >> "$HG_CLAUDE_LOG"',
    'exec cat >/dev/null',
    '',
  ].join('\n'), { mode: 0o755 });
  if (claudeVersion) {
    fs.writeFileSync(path.join(bin, 'package.json'), JSON.stringify({ name: '@anthropic-ai/claude-code', version: claudeVersion }));
  }
  // The stand-in journalctl: every call's arguments, then the text set for it
  // (or systemd's own failure while `fail` is there).
  fs.writeFileSync(path.join(bin, 'journalctl'), [
    '#!/bin/sh',
    'printf \'%s\\n\' "$*" >> "$HG_JOURNAL/calls"',
    'if [ -f "$HG_JOURNAL/fail" ]; then echo \'Failed to open journal directory: Permission denied\' >&2; exit 1; fi',
    'cat "$HG_JOURNAL/text" 2>/dev/null',
    'exit 0',
    '',
  ].join('\n'), { mode: 0o755 });

  const fetchShim = path.join(tmp, 'fetch-shim.js');
  fs.writeFileSync(fetchShim, `'use strict';
const fs = require('node:fs');
const real = globalThis.fetch;
globalThis.fetch = async (input, init) => {
  const url = String(input && input.url ? input.url : input);
  const json = (status, obj) => new Response(JSON.stringify(obj), { status, headers: { 'content-type': 'application/json' } });
  if (url.includes('oauth2.googleapis.com')) return json(200, { access_token: 'stub', expires_in: 3600 });
  if (url.includes('fcm.googleapis.com')) {
    try { fs.appendFileSync(${JSON.stringify(pushLog)}, ((init && init.body) || '{}') + '\\n'); } catch {}
    return json(200, { name: 'projects/x/messages/1' });
  }
  return real(input, init);
};
// Test-only, off unless HUGINN_TEST_HOLD_LOOP_MS is set (lost-restore-harness-held-loop.test.js):
// SIGUSR2 holds this daemon's event loop that long in ONE callback, as a long synchronous pass does
// on a loaded box, after writing HUGINN_TEST_HOLD_LOOP_MARK so the test knows the hold has begun.
if (process.env.HUGINN_TEST_HOLD_LOOP_MS) {
  process.on('SIGUSR2', () => {
    fs.writeFileSync(process.env.HUGINN_TEST_HOLD_LOOP_MARK, String(Date.now()));
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, Number(process.env.HUGINN_TEST_HOLD_LOOP_MS));
  });
}
`);
  const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const fcmKey = path.join(tmp, 'fcm-service-account.json');
  fs.writeFileSync(fcmKey, JSON.stringify({
    type: 'service_account',
    project_id: 'huginn-test',
    client_email: 'user@example.com',
    private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }).toString(),
    token_uri: 'https://oauth2.googleapis.com/token',
  }), { mode: 0o600 });

  const units = unitStubs(path.join(tmp, 'units'));
  const tmuxEnv = { ...process.env, PATH: `${bin}:${process.env.PATH}`, HOME: home, HG_CLAUDE_LOG: claudeLog };
  delete tmuxEnv.TMUX;
  const tmux = (args) => execFileSync(REAL_TMUX, ['-L', sock, ...args], { encoding: 'utf8', env: tmuxEnv });
  // The panes on the private server that were started on a `claude` launch — the daemon's
  // `claude …; exec "$SHELL" -l`, which tmux hands back quoted — and not on one of the
  // questions the stand-in answers without logging: `{ key: '<server pid>:<pane id>', pid, cmd }`.
  // No server at all (none started, or the test killed it) and an empty one (tmux 3.6 answers
  // `list-panes -a` there with "no current target") have no panes; any other failure of tmux is
  // no answer (null), and the caller asks again.
  const LAUNCH = /^"?claude(\s|;|"|$)/;
  const QUESTION = /^"?claude (--version|-v|auth|-p|--print|mcp|config|doctor|update)(\s|;|"|$)/;
  let tmuxSaid = '';   // the last failure of `list-panes` that was no answer, for the error below
  const claudePanes = () => {
    let out = '';
    try {
      out = execFileSync(REAL_TMUX, ['-L', sock, 'list-panes', '-a', '-F', '#{pid}:#{pane_id}\t#{pane_pid}\t#{pane_start_command}'],
        { encoding: 'utf8', env: tmuxEnv, stdio: ['ignore', 'pipe', 'pipe'] });
    } catch (e) {
      tmuxSaid = String(e.stderr || e.message || '').trim();
      return /no server running|error connecting to|server exited unexpectedly|lost server|no current (target|session|window)|no sessions/.test(tmuxSaid) ? [] : null;
    }
    return out.split('\n').filter(Boolean).map((l) => { const [key, pid, cmd = ''] = l.split('\t'); return { key, pid, cmd }; })
      .filter((p) => LAUNCH.test(p.cmd) && !QUESTION.test(p.cmd));
  };
  // The stand-in's log, every field: `{ pane, pids, cwd, args }`. Tests see `{ cwd, args }`
  // (claudeCalls, settledCalls), as they always did; the pane and pids are for settledCalls.
  const launches = () => fs.readFileSync(claudeLog, 'utf8').split('\n').filter(Boolean).map((l) => {
    const a = l.indexOf('\t');
    const b = l.indexOf('\t', a + 1);
    const c = l.indexOf('\t', b + 1);
    return { pane: l.slice(0, a), pids: l.slice(a + 1, b).split(' '), cwd: l.slice(b + 1, c), args: l.slice(c + 1) };
  });
  const shown = (all) => all.map(({ cwd, args }) => ({ cwd, args }));
  const logs = [];
  let current = null;

  const h = {
    tmp, dataDir, stateDir, claudeDir, procDir, units, sock, token,
    tmux,
    /** The private server's identity, as tmux states it, or null when none answers. */
    serverNow() {
      try {
        const [pid, start] = tmux(['display-message', '-p', '#{pid}\t#{start_time}']).trim().split('\t').map(Number);
        return { pid, start };
      } catch { return null; }
    },
    /** A NEW, EMPTY server on the socket, started with the stand-in PATH. */
    startServer() {
      // Right after a kill-server the old server can still be exiting, and the client
      // starting the next one then hears "server exited unexpectedly" (seen under a
      // loaded full run). Only that answer is retried, briefly; anything else throws.
      for (let i = 0; ; i++) {
        try { tmux(['start-server', ';', 'set-option', '-g', 'exit-empty', 'off']); break; } catch (e) {
          if (i >= 20 || !/server exited unexpectedly/.test(`${e.stderr || ''}${e.message || ''}`)) throw e;
          Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 100);
        }
      }
      return h.serverNow();
    },
    newSession(name, cwd = tmp) { tmux(['new-session', '-d', '-s', name, '-c', cwd, 'cat >/dev/null']); },
    hasSession(name) { try { tmux(['has-session', '-t', `=${name}`]); return true; } catch { return false; } },
    startCommand(name) { return tmux(['display-message', '-p', '-t', `=${name}:`, '#{pane_start_command}']).trim(); },
    /**
     * The server goes. Every stand-in unit that names a pid first loses it
     * (`failed`: loaded with no main process, the name held — the 11-29 shape;
     * `gone`: collected), so the daemon reads an empty host, never a lost socket.
     */
    killServer({ unit = 'gone' } = {}) {
      for (const u of UNITS) {
        const st = units.state(u);
        if (!st) continue;
        const pid = Number(st.split(' ')[2]);
        if (pid > 0) {
          if (unit === 'failed') units.unit(u, 'loaded', 'failed', 0);
          else units.unit(u, 'not-found', 'inactive', 0);
        }
      }
      try { tmux(['kill-server']); } catch { /* none */ }
    },
    /** What the daemon remembers as the unit holding the server (R-unit's file). */
    rememberUnit(unit) {
      fs.writeFileSync(path.join(dataDir, 'tmux-unit.json'), JSON.stringify({ unit, pid: null, at: new Date().toISOString() }));
    },
    /** The host rebooted: the next daemon reads a NEW boot id. */
    reboot() { fs.writeFileSync(bootIdFile, `${crypto.randomUUID()}\n`); },
    journal(text) { fs.writeFileSync(path.join(journalDir, 'text'), `${text}\n`); fs.rmSync(path.join(journalDir, 'fail'), { force: true }); },
    journalFail() { fs.writeFileSync(path.join(journalDir, 'fail'), ''); },
    journalCalls() { try { return fs.readFileSync(path.join(journalDir, 'calls'), 'utf8').split('\n').filter(Boolean); } catch { return []; } },
    meminfo(availGiB, totalGiB = 16) {
      const kb = (g) => Math.round(g * 1024 * 1024);
      const text = `MemTotal:       ${kb(totalGiB)} kB\nMemFree:        ${kb(availGiB / 2)} kB\nMemAvailable:   ${kb(availGiB)} kB\n`;
      fs.writeFileSync(`${meminfoFile}.tmp`, text);
      fs.renameSync(`${meminfoFile}.tmp`, meminfoFile);
    },
    cgroup(pid, text) {
      fs.mkdirSync(path.join(procDir, String(pid)), { recursive: true });
      fs.writeFileSync(path.join(procDir, String(pid), 'cgroup'), text);
    },
    /** Claude Code's transcript for [id], where findTranscriptFile looks, [bytes] long and [ageDays] old. */
    transcript(id, cwd, bytes, ageDays = 0) {
      const d = path.join(claudeDir, 'projects', cwd.replace(/\//g, '-'));
      fs.mkdirSync(d, { recursive: true });
      const f = path.join(d, `${id}.jsonl`);
      const line = `${JSON.stringify({ type: 'user', message: { content: 'hello' }, sessionId: id, cwd })}\n`;
      fs.writeFileSync(f, line + 'x'.repeat(Math.max(0, bytes - line.length - 1)) + '\n');
      if (ageDays) { const t = new Date(Date.now() - ageDays * 86_400_000); fs.utimesSync(f, t, t); }
      return f;
    },
    /** The title hook's state file for a live session: its Claude id and cwd. */
    stateFile(name, sessionId, cwd) {
      fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state: 'idle', sessionId, cwd, ts: Date.now() + 1000 }));
    },
    seedRegistry(rows) {
      const sessions = {};
      for (const r of rows) sessions[r.name] = r;
      fs.writeFileSync(path.join(dataDir, 'active-sessions.json'), JSON.stringify({ version: 1, sessions }, null, 2));
    },
    /** A project with a lead and one member spawned from its manifest. → its id. */
    seedProject({ slug, lead, leadId, member }) {
      const now = Math.floor(Date.now() / 1000);
      const id = crypto.randomUUID();
      const record = {
        id, name: 'Lost and back', slug, kind: 'software', status: 'active', brief: 'a seeded record', cwd: tmp,
        lead: { role: 'lead', name: lead, claudeName: `${slug}/lead`, sessionId: leadId, spawnedAt: now - 600, endedAt: null },
        members: [{
          role: member.role, name: member.name, claudeName: `${slug}/${member.role}`, sessionId: member.sessionId, cwd: tmp,
          model: 'sonnet', effort: member.effort || null, mode: null, firstPrompt: member.firstPrompt, spawnedAt: now - 500, endedAt: null,
        }],
        manifest: {
          tag: crypto.randomBytes(5).toString('hex'), rev: 1, receivedAt: now - 550, type: 'software', scope: '',
          summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1,
        },
        endedReason: null, endedAt: null, createdAt: now - 600, updatedAt: now - 500, rev: 1,
      };
      fs.mkdirSync(path.join(dataDir, 'projects'), { recursive: true });
      fs.writeFileSync(path.join(dataDir, 'projects', `${id}.json`), JSON.stringify(record, null, 2));
      return id;
    },
    persona(projectId, role) { return path.join(dataDir, 'projects', 'render', `${projectId}.${role}.md`); },
    registry() { try { return JSON.parse(fs.readFileSync(path.join(dataDir, 'active-sessions.json'), 'utf8')).sessions || {}; } catch { return {}; } },
    stampedWith(r, s) { return !!r && !!s && r.serverPid === s.pid && r.serverStart === s.start; },
    marked(r) { return !!r && ['lostAt', 'lostServer', 'lostCause', 'restorePending'].some((k) => k in r); },
    /**
     * Every start of the stand-in claude logged so far: `{ cwd, args }`, in the order they
     * ran. A wait's own condition reads this; a check of what was started reads settledCalls().
     */
    claudeCalls() { return shown(launches()); },
    /**
     * The same, once every launch of `claude` in a pane on the private server has logged its
     * start. The stand-in writes its line a moment after tmux starts the pane, and on a slow
     * machine (a hosted CI runner) that moment outlasted checks that read the log as soon as
     * the session showed up, and counts that the previous test's last line then landed in.
     * A launch that has still not logged after [ms] (a wait budget, scaled for load) fails
     * the test, with its pane: the stand-in always logs, so that is a fault in this harness,
     * not a wait to sit out.
     */
    async settledCalls(ms = budget(15_000)) {
      const deadline = Date.now() + ms;
      for (;;) {
        const all = launches();
        const panes = claudePanes();
        const waiting = panes && panes.filter((p) => !all.some((c) => c.pane === p.key && c.pids.includes(p.pid)));
        if (waiting && !waiting.length) return shown(all);
        if (Date.now() > deadline) {
          throw new Error(`no start logged within ${ms} ms for a claude launch: ${waiting ? JSON.stringify(waiting) : `tmux gave no pane list: ${tmuxSaid}`}`);
        }
        await wait(50);
      }
    },
    /** The `sessions_lost` pushes sent so far: `{ title, text }`. */
    pushes() {
      return fs.readFileSync(pushLog, 'utf8').split('\n').filter(Boolean)
        .map((l) => { try { return JSON.parse(l).message.data; } catch { return null; } })
        .filter((d) => d && d.kind === 'sessions_lost')
        .map((d) => ({ title: d.title, text: d.text }));
    },
    log() { return current ? current.log() : ''; },
    allLogs() { return logs.map((f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } }).join('\n'); },
    /** The order the daemon brought sessions back in, off its own log lines. */
    restoreOrder() {
      const out = [];
      for (const m of h.allLogs().matchAll(/session restore(?: \([a-z]+\))?: (\S+) (?:resumed \(|restarted fresh)/g)) out.push(m[1]);
      return out;
    },

    async until(fn, ms, what) {
      const deadline = Date.now() + ms;
      for (;;) {
        const v = await fn();
        if (v) return v;
        if (Date.now() > deadline) {
          throw new Error(`timed out waiting for ${what}\n--- registry ---\n${JSON.stringify(h.registry(), null, 1).slice(0, 4000)}`
            + `\n--- pushes ---\n${JSON.stringify(h.pushes())}\n--- daemon log (tail) ---\n${h.allLogs().slice(-5000)}`);
        }
        await wait(50);
      }
    },

    /** A daemon on the scratch host; [extra] wins over the suite's env. */
    async boot(extra = {}) {
      const logFile = path.join(tmp, `daemon-${logs.length}.log`);
      logs.push(logFile);
      const fd = fs.openSync(logFile, 'a');
      const port = await freePort();
      const env = appdEnv(tmp, {
        ...units.env,
        PATH: `${bin}:${process.env.PATH}`,
        HOME: home,
        NODE_OPTIONS: `${process.env.NODE_OPTIONS || ''} --require ${fetchShim}`.trim(),
        HUGINN_FCM_KEY: fcmKey,
        HUGINN_APPD_CLAUDE_DIR: claudeDir,
        HUGINN_USAGE_CCUSAGE: '0',
        HUGINN_APPD_PORT: String(port),
        HUGINN_APPD_BIND: '127.0.0.1',
        HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
        HUGINN_APPD_WORKDIR: tmp,
        HUGINN_APPD_TMUX_SOCKET: sock,
        HUGINN_APPD_TELEGRAM_SCRIPT: '',
        HUGINN_APPD_CGROUP_PROC: procDir,
        HUGINN_APPD_RECONCILE_MS: '250',
        HUGINN_APPD_ABSENT_CONFIRM_MS: '1500',
        HUGINN_APPD_LOST_RESTORE: '1',
        HUGINN_APPD_RESTORE_SETTLE_MS: '400',
        HUGINN_APPD_RESTORE_GAP_MS: '300',
        HUGINN_APPD_RESTORE_MEM_CHECK_MS: '100',
        HUGINN_APPD_MEMINFO: meminfoFile,
        HUGINN_APPD_BOOT_ID_FILE: bootIdFile,
        HUGINN_APPD_JOURNALCTL: path.join(bin, 'journalctl'),
        HUGINN_APPD_CLEANUP_BIN: CLEANUP_CLI,
        HUGINN_CLEANUP: '',
        HUGINN_CLEANUP_TMP_DIRS: `${path.join(roots, 'tmp')}:${path.join(roots, 'vartmp')}`,
        HUGINN_CLEANUP_LOG_DIR: path.join(roots, 'log'),
        HUGINN_CLEANUP_COREDUMP_DIR: path.join(roots, 'coredump'),
        HUGINN_CLEANUP_PROC_DIR: path.join(roots, 'proc'),
        HG_CLAUDE_LOG: claudeLog,
        HG_JOURNAL: journalDir,
        ...extra,
      });
      delete env.TMUX;
      const child = spawn(process.execPath, [DAEMON], { env, stdio: ['ignore', fd, fd] });
      fs.closeSync(fd);
      const base = `http://127.0.0.1:${port}`;
      // ⚠ A FRESH CONNECTION FOR EVERY CALL, NEVER A KEPT-ALIVE ONE. fetch kept the connection
      // alive and a test's next call went out on it at once; when the daemon's loop was then held
      // past its keep-alive (5 s + Node's 1 s buffer) by one long synchronous callback — a loaded
      // box — its keep-alive timer ran before the read and the socket closed with the request
      // unread: `fetch failed` (ECONNRESET) from a live daemon that never saw it (the deploy gate,
      // 2026-12-05; lost-restore-harness-held-loop.test.js). A new connection waits in the
      // listener's queue and is read when the loop is free. fetch drops `connection: close`, so
      // this is http.request with no agent.
      const call = (pathname, init = {}, auth = true) => new Promise((resolve, reject) => {
        const payload = init.body === undefined || init.body === null ? null : Buffer.from(String(init.body));
        const req = http.request(`${base}${pathname}`, {
          method: init.method || 'GET',
          agent: false,
          headers: {
            ...(auth ? { authorization: `Bearer ${token}` } : {}),
            'content-type': 'application/json',
            ...(init.headers || {}),
            ...(payload ? { 'content-length': payload.length } : {}),
          },
        }, (res) => {
          const chunks = [];
          res.on('data', (c) => chunks.push(c));
          res.on('error', reject);
          res.on('end', () => {
            let body = null;
            try { body = JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch { /* no body */ }
            resolve({ status: res.statusCode, body });
          });
        });
        req.on('error', reject);
        req.end(payload || undefined);
      });
      const d = {
        child,
        log: () => { try { return fs.readFileSync(logFile, 'utf8'); } catch { return ''; } },
        api: (p, init) => call(p, init, true),
        noAuth: (p, init) => call(p, init, false),
        post: (p, body) => call(p, { method: 'POST', body: JSON.stringify(body === undefined ? {} : body) }, true),
        /** SIGTERM, and wait for it to be gone. */
        async stop() {
          if (child.exitCode !== null || child.signalCode) return;
          const gone = new Promise((r) => { child.once('exit', r); setTimeout(r, 8000); });
          child.kill('SIGTERM');
          await gone;
          if (child.exitCode === null && !child.signalCode) { try { child.kill('SIGKILL'); } catch { /* gone */ } }
        },
      };
      current = d;
      for (let i = 0; i < 300; i++) {
        try {
          const r = await fetch(`${base}/v1/ping`, { headers: { authorization: `Bearer ${token}` } });
          if (r.status === 200) return d;
          if (r.status === 401) throw new Error(`port ${port} is held by another huginn-appd`);
        } catch (e) { if (/held by another/.test(e.message)) throw e; }
        if (child.exitCode !== null) break;
        await wait(100);
      }
      await d.stop();
      throw new Error(`the daemon never answered:\n${d.log()}`);
    },

    async registerPush(d) {
      const r = await d.post('/v1/push/register', { installId: 'lost-restore-test', token: `tok-${crypto.randomUUID()}` });
      if (r.status !== 200 || !r.body.configured) throw new Error(`push did not register: ${JSON.stringify(r)}`);
    },

    async cleanup() {
      if (current) await current.stop();
      try { tmux(['kill-server']); } catch { /* none */ }
      fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
    },
  };
  return h;
}

module.exports = { harness, GiB, OOM_JOURNAL, wait };
