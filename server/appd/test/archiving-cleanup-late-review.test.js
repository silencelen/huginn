'use strict';
// The last review of archiving beside the storage cleanup: the cleanup's command goes over and over the conversations while sessions
// are archived, their copies are topped up and their programs write their last words. Each word is in the archive's copy or in the
// original afterwards. The command has stand-ins first in PATH, a scratch HOME, and deletes only in this test's own folders.
// LATE_REVIEW_ROUNDS: how often (10).
const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const { wait } = require('./final-review-rig');
const { world } = require('./archiving-rig');

const CLI = path.join(__dirname, '..', '..', 'bin', 'huginn-cleanup');
const OLD = new Date(Date.now() - 40 * 864e5);

test('no word is lost between the archive\'s copy and the cleanup, whatever comes first', async (t) => {
  const w = world('lrx'); const { r } = w; w.put('go');
  for (const d of ['none', 'home', 'proc', 'ctmp', 'log', 'core']) fs.mkdirSync(w.at(d));
  for (const c of ['apt-get', 'npm', 'pip', 'journalctl', 'docker', 'git', 'systemctl', 'tmux']) fs.writeFileSync(w.at(`none/${c}`), '#!/bin/sh\nexit 1\n', { mode: 0o755 });
  const env = { PATH: w.at('none'), HOME: w.at('home'), TMPDIR: w.at('ctmp'), HUGINN_CLEANUP_NO_UNIT: '1', HUGINN_CLEANUP_HOME: w.at('home'), HUGINN_APPD_DATA: w.at('data'),
    HUGINN_APPD_CLAUDE_DIR: w.at('claude'), HUGINN_APPD_STATE_DIR: r.state, HUGINN_CLEANUP_PROC_DIR: w.at('proc'), HUGINN_CLEANUP_TMP_DIRS: w.at('ctmp'), HUGINN_CLEANUP_LOG_DIR: w.at('log'), HUGINN_CLEANUP_COREDUMP_DIR: w.at('core') };
  const clean = () => new Promise((ok) => {
    const c = spawn(process.execPath, [CLI, 'transcripts', '--older-than', '30', '--delete', '--json'], { env, stdio: ['ignore', 'pipe', 'pipe'] });
    let out = ''; let err = ''; c.stdout.on('data', (b) => { out += b; }); c.stderr.on('data', (b) => { err += b; });
    c.once('close', (code) => { let j = {}; try { j = JSON.parse(out); } catch { /* said */ } ok({ code, err, ...j }); });
  });
  const lost = []; const seen = { runs: 0, deleted: 0, kept: 0, said: new Set() }; let on = true;
  try {
    await w.start();
    const loop = (async () => { while (on) { const j = await clean(); seen.runs++; seen.deleted += j.count || 0; seen.kept += (j.kept && j.kept.archives) || 0; if (j.err || !j.ok) seen.said.add(`${j.code} ${j.err} ${j.refused || ''}`.slice(0, 200)); } })();
    for (let n = 0; n < (Number(process.env.LATE_REVIEW_ROUNDS) || 10); n++) {
      await Promise.all([0, 1, 2].map(async () => {
        const s = await w.session(); const words = [];
        const say = (k) => { const id = crypto.randomUUID(); try { fs.accessSync(s.file); } catch { return; }
          const fd = fs.openSync(s.file, fs.constants.O_WRONLY | fs.constants.O_APPEND); fs.writeSync(fd, `${JSON.stringify({ type: 'assistant', uuid: id, sessionId: s.sid, message: { role: 'assistant', content: [{ type: 'text', text: 'x'.repeat(k) }] } })}\n`); fs.futimesSync(fd, OLD, OLD);
          // Into a file that has gone since it was opened: whoever writes like that writes for nobody. What was written before it went counts.
          const there = fs.fstatSync(fd).nlink; fs.closeSync(fd); if (there) words.push([id, Date.now()]); };
        for (let i = 0; i < 40; i++) say(50_000);
        let talking = true;
        const talk = (async () => { while (talking) { say(200); await wait(Math.random() * 120); } })();
        await wait(Math.random() * 800);
        const a = await r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
        assert.equal(a.status, 202, a.text);
        // Its program is told to end, and writes for a moment longer.
        await wait(Math.random() * 1500); talking = false; await talk;
        await wait(9000);
        const has = [s.file, path.join(r.tmp, 'data', 'archive', s.sid, 'transcript.jsonl')].map((f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } });
        const gone = words.filter(([id]) => !has[0].includes(id) && !has[1].includes(id));
        if (gone.length) lost.push({ round: n, sid: s.sid, original: has[0].length, copy: has[1].length, words: words.length, lost: gone.length });
      }));
    }
    on = false; await loop;
  } finally { on = false; await wait(1500); await r.end(); }
  t.diagnostic(JSON.stringify({ ...seen, said: [...seen.said] }));
  assert.deepEqual(lost, []);
  assert.ok(seen.deleted > 0, 'the cleanup never deleted one, so nothing was tried');
});
