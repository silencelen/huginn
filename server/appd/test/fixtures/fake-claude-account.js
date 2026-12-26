#!/usr/bin/env node
'use strict';
/**
 * A stand-in for a Claude Code that is bound to the account it was started with (2.1.339 and later), with all that
 * Huginn sees of one: its pane, its transcript, what the title hook writes, and `approvedAccountMoves` in the
 * .claude.json that every session shares.
 *
 * Its prompt box is fake-claude-bp.js. A message that is sent there runs as a turn while the host is signed in to the
 * session's own account, and when that pair of accounts was answered for good. Else it brings up the question,
 * fake-account-dialog.js, and runs after the answer; "Continue, and don't ask again" adds the pair to the file. While
 * the question is up, the hook says `running` and the message is not in the transcript.
 *
 * HG_FAKE_SESSION names a file with the session, as JSON:
 *   name, sessionId, transcript, cwd
 *   account, org   whose it was started as. The pairs are kept by both
 *   state          the file that the title hook writes for it
 *   config         .claude.json; `oauthAccount.accountUuid` there is the account the host is signed in to
 *   said           a file of all the sessions of a test, in the order of events: `<name>: <message>` for one that
 *                  runs, `<name>?` for a question that comes up
 *   typed          what the box holds at first
 *   refusal        a record: it ends every turn instead of an answer
 */
const fs = require('node:fs');
const path = require('node:path');

const FILE = process.env.HG_FAKE_SESSION;
const me = JSON.parse(fs.readFileSync(FILE, 'utf8'));
const [BOX, QUESTION] = ['fake-claude-bp.js', 'fake-account-dialog.js'].map((f) => path.join(__dirname, f));
const [SENT, TAKEN] = [`${FILE}.sent`, `${FILE}.taken`];
Object.assign(process.env, { HG_FAKE_CLAUDE_OUT: SENT, HG_FAKE_ACCOUNT_OUT: TAKEN, HG_FAKE_CLAUDE_TYPED: me.typed || '' });

const linesOf = (f) => { try { return fs.readFileSync(f, 'utf8').split('\n').slice(0, -1); } catch { return []; } };
const note = (what) => fs.appendFileSync(me.said, `${me.name}${what}\n`);
const record = (r) => fs.appendFileSync(me.transcript, `${JSON.stringify({ timestamp: new Date().toISOString(), sessionId: me.sessionId, ...r })}\n`);
const hookSays = (state) => fs.writeFileSync(me.state, JSON.stringify({ state, sessionId: me.sessionId, transcript: me.transcript, cwd: me.cwd, ts: Date.now() }));
/** .claude.json and, in it, how the way from this session's account to the host's is written. */
const agreed = () => {
  const config = JSON.parse(fs.readFileSync(me.config, 'utf8'));
  const here = config.oauthAccount.accountUuid;
  return { config, here, pair: `oauth:${me.account}:${me.org}>oauth:${here}:${me.org}` };
};

/** The pane belongs to one of the two from now on. */
function show(file) {
  process.stdin.removeAllListeners('data');
  for (const f of [BOX, QUESTION]) delete require.cache[f];
  process.stdout.write('\x1b[2J\x1b[H');
  require(file);
}

function turn(text) {
  note(`: ${text}`);
  record({ type: 'user', message: { role: 'user', content: text } });
  if (me.refusal) { record(me.refusal); return; }
  record({ type: 'assistant', message: { role: 'assistant', model: 'claude-opus-5', stop_reason: 'end_turn', content: [{ type: 'text', text: 'Done.' }] } });
  hookSays('idle');
}

let sent = linesOf(SENT).length;
let taken = linesOf(TAKEN).length;
let waiting = null;   // the message that brought the question up
setInterval(() => {
  for (const line of linesOf(SENT).slice(sent)) {
    sent++;
    hookSays('running');
    const { config, here, pair } = agreed();
    if (here === me.account || (config.approvedAccountMoves || {})[pair]) { turn(JSON.parse(line)); continue; }
    waiting = JSON.parse(line);
    show(QUESTION);
    note('?');
  }
  for (const row of linesOf(TAKEN).slice(taken)) {
    taken++;
    if (row.startsWith('Exit')) return;   // it ends by itself
    if (row.startsWith('Continue, and')) {
      const { config, pair } = agreed();
      config.approvedAccountMoves = { ...config.approvedAccountMoves, [pair]: true };
      fs.writeFileSync(`${me.config}.${process.pid}`, JSON.stringify(config));
      fs.renameSync(`${me.config}.${process.pid}`, me.config);
    }
    turn(waiting);
  }
}, 20);
show(BOX);
process.env.HG_FAKE_CLAUDE_TYPED = '';
