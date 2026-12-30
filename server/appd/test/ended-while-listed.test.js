'use strict';
// A session that is ended while a list of the sessions is on its way is on that list. It is not written down as one that runs: after
// the machine's next start it would be brought back, empty, though its person ended or archived it.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { wait } = require('./final-review-rig');
const { world } = require('./archiving-rig');

const REAL_TMUX = require('node:child_process').execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();

/** The daemon's look at the sessions is answered only when the file `slow` has gone, with what was so when it asked. */
const scene = (what, label, fn) => test(what, async () => {
  const w = world(label);
  const { r, at } = w;
  fs.writeFileSync(at('bin/tmux'), `#!/bin/sh
case "$*" in *'list-sessions -F #{session_name}'*'#{session_created}'*'#{pid}'*'#{start_time}')
  if [ -e '${at('slow')}' ]; then said=$(${REAL_TMUX} "$@"); : > '${at('listed')}'; while [ -e '${at('slow')}' ]; do sleep 0.05; done; printf '%s\\n' "$said"; exit 0; fi;; esac
exec ${REAL_TMUX} "$@"
`, { mode: 0o755 });
  w.env.HUGINN_APPD_RECONCILE_MS = '3000';
  w.put('go');
  w.written = () => { try { return Object.keys(JSON.parse(fs.readFileSync(path.join(r.tmp, 'data', 'active-sessions.json'), 'utf8')).sessions || {}); } catch { return []; } };
  w.onTheList = async (s) => { w.put('slow'); w.take('listed'); await r.until('the look at it', () => w.has('listed'), 20_000); assert.ok(w.lives(s)); };
  try { await w.start(); await fn(w, r); } finally { w.take('slow'); await r.end(); }
});

for (const [how, end] of [
  ['ended by a person', (r, s) => r.api(`/v1/sessions/${s.name}`, { method: 'DELETE' })],
  ['archived', (r, s) => r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' })],
]) {
  scene(`${how} meanwhile: it is not brought back when the machine starts again`, how === 'archived' ? 'ewa' : 'ewd', async (w, r) => {
    const s = await w.session();
    await w.onTheList(s);
    const a = await end(r, s);
    assert.ok(a.status < 300, a.text);
    w.take('slow');
    await wait(1200);
    await r.stop();
    assert.ok(!w.written().includes(s.name), `written down as one that runs: ${w.written()}`);
    await w.start();   // its tmux has gone with its last session
    await wait(4000);
    assert.deepEqual((await r.api('/v1/sessions')).body.sessions.map((x) => x.name), [], r.log.split('\n').slice(-20).join('\n'));
  });
}

scene('its name is used again meanwhile: that one is written down', 'ewn', async (w, r) => {
  const other = await w.session();
  const s = await w.session();
  await w.onTheList(s);
  assert.equal((await r.api(`/v1/sessions/${s.name}`, { method: 'DELETE' })).status, 200);
  const again = await w.session({ name: s.name });
  assert.equal(again.name, s.name);
  w.take('slow');
  await r.until('that it is written down', () => w.written().includes(s.name) && w.written().includes(other.name), 15_000);
  assert.ok(w.lives(again));
});
