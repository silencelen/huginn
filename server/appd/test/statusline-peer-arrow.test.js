'use strict';
// D13 hostile check, the status line arrow (server/bin/huginn-statusline
// _peer_name). The first test is the control (the arrow does show in this
// harness); the others are RED on a defect at a9a3265f.
//
// SAFETY: a PRIVATE tmux server (`-L huginn-d13csl-<pid>`) running `sleep`,
// killed in after(). The script runs under a stand-in `claude` (a bash script
// of that name, so the walk finds it as Claude) that writes its own registry
// row into a scratch CLAUDE_CONFIG_DIR. Nothing reads the real ~/.claude.

require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const SCRIPT = path.join(__dirname, '..', '..', 'bin', 'huginn-statusline');
const PAYLOAD = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures', 'statusline-2.1.306.json'), 'utf8'));
const SOCK = `huginn-d13csl-${process.pid}`;
const SESSION = `d13csl-${process.pid}`;
const MINE = '11111111-2222-4333-8444-555555555555';
const OTHER = '99999999-8888-4777-8666-555555555555';

let tmp, pane, sockPath, fake;
const tmux = (args) => execFileSync('tmux', ['-L', SOCK, ...args], { encoding: 'utf8' }).trim();

before(() => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'd13c-sl-'));
  fs.mkdirSync(path.join(tmp, 'cfg', 'sessions'), { recursive: true });
  fs.mkdirSync(path.join(tmp, 'bin'));
  fs.mkdirSync(path.join(tmp, 'state'));
  // The stand-in Claude: writes the registry row Claude Code keeps for its pid,
  // then runs the status line command as a CHILD (Claude Code runs it through
  // a shell), JSON on stdin.
  fake = path.join(tmp, 'bin', 'claude');
  fs.writeFileSync(fake, '#!/bin/bash\n'
    + 'printf \'{"pid":%d,"sessionId":"%s","name":"%s","nameSource":"user","entrypoint":"cli"}\' '
    + '"$$" "$ROW_SID" "$ROW_NAME" > "$CLAUDE_CONFIG_DIR/sessions/$$.json"\n'
    + 'bash -c "$STATUS_CMD"\n'
    + 'rm -f "$CLAUDE_CONFIG_DIR/sessions/$$.json"\n', { mode: 0o755 });
  tmux(['new-session', '-d', '-s', SESSION, 'sleep 600']);
  pane = tmux(['display-message', '-p', '-t', `=${SESSION}:`, '#{pane_id}']);
  sockPath = path.join(process.env.TMUX_TMPDIR || '/tmp', `tmux-${process.getuid()}`, SOCK);
});

after(() => {
  try { tmux(['kill-server']); } catch { /* gone */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true });
});

/** The status line as Claude Code runs it, under the stand-in. */
function render({ sid, rowSid, rowName, statusCmd = `'${SCRIPT}'` }) {
  return new Promise((resolve) => {
    const base = { ...process.env };
    for (const k of ['TMUX', 'TMUX_PANE', 'CLAUDECODE', 'CLAUDE_JOB_DIR', 'CLAUDE_CODE_SESSION_KIND']) delete base[k];
    const child = spawn(fake, [], {
      env: {
        ...base, LANG: 'C.UTF-8', LC_ALL: 'C.UTF-8',
        TMUX: `${sockPath},0,0`, TMUX_PANE: pane,
        CLAUDE_CONFIG_DIR: path.join(tmp, 'cfg'), HUGINN_CLAUDE_STATE_DIR: path.join(tmp, 'state'),
        HUGINN_CLAUDE_TITLE_NESTED: '0',
        ROW_SID: rowSid, ROW_NAME: rowName, STATUS_CMD: statusCmd,
      },
    });
    let out = '';
    child.stdout.on('data', (d) => { out += d; });
    child.on('close', () => resolve(out));
    child.stdin.end(JSON.stringify({ ...PAYLOAD, session_id: sid }));
  });
}

test('control: Claude Code\'s own name differs from the tmux name, the same session: the arrow shows', async () => {
  const out = await render({ sid: MINE, rowSid: MINE, rowName: 'login-work' });
  assert.match(out, /→ login-work/, out);
});

test('a registry row of ANOTHER session id is never shown as this session\'s address', async () => {
  // The walk takes the row of the nearest Claude-looking ancestor and never
  // compares its sessionId with the payload's session_id (huginn-statusline
  // _peer_name, ~:161-175): a stale row on a reused pid, or any ancestor that
  // is not the Claude rendering this line, prints its name as the address.
  const out = await render({ sid: MINE, rowSid: OTHER, rowName: 'impostor' });
  assert.doesNotMatch(out, /impostor/, out);
});

test('with a previous status line chained after `--` (setup.sh keeps one), the arrow still shows', async () => {
  // The arrow is appended to $line, and $line is printed only when there is
  // no chained command or it printed nothing (~:187-195). A host that had a
  // status line before Huginn's never sees the arrow.
  const out = await render({ sid: MINE, rowSid: MINE, rowName: 'login-work', statusCmd: `'${SCRIPT}' -- 'echo previous line'` });
  assert.match(out, /previous line/, out);
  assert.match(out, /→ login-work/, out);
});
