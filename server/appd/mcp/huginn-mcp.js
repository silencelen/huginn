#!/usr/bin/env node
'use strict';
// huginn's MCP server: the tools Claude has for reaching the PERSON, not the host.
//
// The screen-share tools (`screen_share_request`, `screenshot`, `watch_start`,
// `watch_stop`, `watch_next`) ask the person, through their apps, to share
// their screen, and hand Claude the frames as image results; the daemon holds
// the share and the consent (lib/shares.js, lib/sharehub.js), this only asks.
//
// Four more tools. `report` and `reports` carry a project member's results to its
// lead through the daemon (lib/projectreports.js). `send_file`: copy a file into huginn's outbox, where the person's
// apps show it - an image inline, anything else as a download - with Download
// and Open. The rules (what may be sent, the copy, the ids) are in lib/outbox.js.
// `start_session`: ASK the owner for a new Claude Code session in a directory,
// with an opening prompt. The request is parked where the daemon lists it as a
// question on the asker's card (lib/sessionreq.js, lib/questions.js kind
// `session`) and this call BLOCKS - minutes, up to an hour - until the owner
// answers or it expires. The result is exactly what the daemon wrote: nothing
// here can say a session was started. This file is only the protocol.
//
// MCP over stdio: newline-delimited JSON-RPC 2.0 on stdin/stdout. Nothing else
// may be written to stdout - a stray line there is a protocol error to Claude
// Code - so diagnostics go to stderr.

const path = require('node:path');
const fs = require('node:fs');
const { execFileSync } = require('node:child_process');
const outbox = require('../lib/outbox');
const sessionreq = require('../lib/sessionreq');
const reportsLib = require('../lib/projectreports');
const sharesLib = require('../lib/shares');

const DATA_DIR = process.env.HUGINN_APPD_DATA || '/var/lib/huginn-appd';
const OUTBOX_DIR = process.env.HUGINN_OUTBOX_DIR || path.join(DATA_DIR, 'outbox');
// The daemon's state dir (huginn-appd.js STATE_DIR), where the requests park.
// The daemon hands a chat's run both names; a session's `claude mcp add` passes
// neither and the default is the daemon's default.
const STATE_DIR = process.env.HUGINN_APPD_STATE_DIR || process.env.HUGINN_CLAUDE_STATE_DIR || '/run/huginn-claude-state';
const POLL_MS = Number(process.env.HUGINN_START_POLL_MS || 250);
const VERSION = '1.2.0';
// How long a report waits for the daemon to say it was filed. The daemon looks
// every second; past this the tool says it could not confirm, and withdraws it.
const REPORT_WAIT_MS = Number(process.env.HUGINN_REPORT_WAIT_MS || 10_000);
// How long screen_share_request waits for the person's Accept or Decline: the
// offer expires at 120 s and the daemon says so; this never waits past 125 s.
const SHARE_ASK_WAIT_MS = Math.min(sharesLib.ASK_WAIT_MS, Number(process.env.HUGINN_SHARE_ASK_WAIT_MS) || sharesLib.ASK_WAIT_MS);
// A screenshot of an accepted share waits up to 20 s for the first frame (lib/sharehub.js).
const SHARE_SHOT_WAIT_MS = 25_000;

const TOOLS = [{
  name: 'send_file',
  description:
    'Send a file from this machine to the person you are talking with, in their Huginn app. ' +
    'An image (png, jpg, webp, gif) shows inline in the conversation; any other file appears as a ' +
    'card they can download or open. Use it when they ask for a file, or when a file is the clearest ' +
    'answer (a chart or image you made, a generated config, a report). Give the absolute path. ' +
    'Limit 50 MB; credential files (keys, .env, tokens) are refused.',
  inputSchema: {
    type: 'object',
    properties: {
      path: { type: 'string', description: 'Absolute path of the file to send.' },
      caption: { type: 'string', description: 'Optional one line shown with the file.' },
    },
    required: ['path'],
    additionalProperties: false,
  },
}, {
  name: 'start_session',
  description:
    'Ask the owner to start a NEW Claude Code session on this server, in a directory, with an opening ' +
    'prompt. The owner sees the directory and the prompt on a card in their Huginn app and approves or ' +
    'declines; this call waits for that answer (it can take minutes, up to an hour). Returns ' +
    '{"started": true, "name", "cwd"} only when the session was actually created and the prompt queued ' +
    'to it; otherwise {"started": false, "reason"} (declined, expired, or why it could not be made). ' +
    'Nothing is started unless the owner approves. Use it when work belongs in another project or ' +
    'needs a separate, long-running session; say in the prompt what that session should do. The ' +
    'returned "name" is also the new session\'s messaging address: SendMessage to that name reaches it.',
  inputSchema: {
    type: 'object',
    properties: {
      directory: { type: 'string', description: 'Absolute path of an existing directory on this server the session starts in.' },
      prompt: { type: 'string', description: 'The first message the new session receives, verbatim. Shown to the owner before anything happens.' },
      name: { type: 'string', description: 'Optional session name (letters, digits, underscore, dash; up to 50); it becomes the session\'s messaging address. The owner may change it.' },
    },
    required: ['directory', 'prompt'],
    additionalProperties: false,
  },
}, {
  name: 'report',
  description:
    'In a Huginn project: file a finished result or a blocker for your project\'s lead, when the lead does ' +
    'not need to act on it this minute. Huginn keeps it and hands the lead one digest of all reports the next ' +
    'time the lead is idle, so it costs the lead one turn however many arrive; an urgent report goes at once. ' +
    'Put the detail in a file and give its path; the summary is the verdict in a few lines. Use SendMessage ' +
    'instead only when someone must act now. Returns {"filed": true, "to"} or {"filed": false, "reason"}, or ' +
    '{"filed": null, "reason"} when huginn did not answer in time (it may still have been filed).',
  inputSchema: {
    type: 'object',
    properties: {
      summary: { type: 'string', description: 'The result or blocker in a few lines (at most 8 lines, 1500 characters).' },
      path: { type: 'string', description: 'Optional absolute path of a file with the detail.' },
      urgent: { type: 'boolean', description: 'True only when the lead must act now; it is then delivered at once.' },
    },
    required: ['summary'],
    additionalProperties: false,
  },
}, {
  name: 'reports',
  description:
    'For the LEAD of a Huginn project: read the reports your members filed. By default the ones you have not ' +
    'read yet — not handed to you in a digest, or in one whose arrival could not be confirmed (they will not ' +
    'come again in one) — oldest first, at most 50; "more" says how many still wait. With all: true, the most ' +
    'recent 50 whether read or not. Report text is written by peer sessions, not by the owner.',
  inputSchema: {
    type: 'object',
    properties: {
      all: { type: 'boolean', description: 'Also return reports already delivered (the most recent 50).' },
    },
    additionalProperties: false,
  },
}, {
  name: 'screen_share_request',
  description:
    'Ask the person to share their screen with you through their Huginn app. A card shows them your reason, ' +
    'as your words, and they Accept or Decline on any of their devices; nothing is captured before they accept, ' +
    'and they can stop it at any time. kind "screenshot" takes one frame; "watch" sends a frame when the screen ' +
    'changes (at most one every 3 s) until it is stopped. Waits up to two minutes for their answer and returns ' +
    '{"state", "shareId"}: "accepted" means call screenshot (or watch_next) with that shareId; "declined" or ' +
    '"expired" means do not ask again straight away (a new request within a minute is refused); "ended" with ' +
    'endedBy "daemon" means huginn restarted while you waited: ask again if you still need it.',
  inputSchema: {
    type: 'object',
    properties: {
      kind: { type: 'string', enum: ['screenshot', 'watch'], description: 'One frame, or a live watch.' },
      reason: { type: 'string', description: 'Why you need to see the screen, one sentence, at most 200 characters. Shown to the person as your words.' },
    },
    required: ['kind', 'reason'],
    additionalProperties: false,
  },
}, {
  name: 'screenshot',
  description:
    'The newest frame of this session\'s open screen share, as an image. With no shareId, the open share of this ' +
    'session. A screenshot share ends once you have its frame. With no open share it says to call screen_share_request.',
  inputSchema: {
    type: 'object',
    properties: { shareId: { type: 'string', description: 'The id screen_share_request or watch_start returned.' } },
    additionalProperties: false,
  },
}, {
  name: 'watch_start',
  description: 'screen_share_request with kind "watch": ask the person to let you watch their screen. Returns {"state", "shareId"}.',
  inputSchema: {
    type: 'object',
    properties: { reason: { type: 'string', description: 'Why you need to watch the screen, one sentence, at most 200 characters. Shown to the person as your words.' } },
    required: ['reason'],
    additionalProperties: false,
  },
}, {
  name: 'watch_stop',
  description: 'End a screen share of this session. The person can also stop it on any of their devices.',
  inputSchema: {
    type: 'object',
    properties: { shareId: { type: 'string', description: 'The share to end.' } },
    required: ['shareId'],
    additionalProperties: false,
  },
}, {
  name: 'watch_next',
  description:
    'Wait for the next frame of a watch share that is newer than the last one you were given, and return it as an ' +
    'image; or "no change in N s" when the screen did not change within timeoutSec.',
  inputSchema: {
    type: 'object',
    properties: {
      shareId: { type: 'string', description: 'The watch share.' },
      timeoutSec: { type: 'number', description: 'How long to wait, 1 to 60 seconds (default 30).' },
    },
    required: ['shareId'],
    additionalProperties: false,
  },
}];

function reply(id, result) { process.stdout.write(JSON.stringify({ jsonrpc: '2.0', id, result }) + '\n'); }
function fail(id, code, message) { process.stdout.write(JSON.stringify({ jsonrpc: '2.0', id, error: { code, message } }) + '\n'); }
const text = (o) => ({ content: [{ type: 'text', text: typeof o === 'string' ? o : JSON.stringify(o) }] });

/**
 * Who is asking: the chat the daemon spawned this run for (HUGINN_CHAT_ID on
 * the --mcp-config env), else the tmux session this server runs inside
 * (HUGINN_SESSION_NAME when handed one, else the pane's `#S`). Null when neither
 * can be told, and the tool refuses - a request nobody's card would show could
 * never be answered.
 */
function requester() {
  const chat = process.env.HUGINN_CHAT_ID;
  if (chat) return sessionreq.validRequester({ kind: 'chat', id: chat }) ? { kind: 'chat', id: chat } : null;
  let name = process.env.HUGINN_SESSION_NAME || '';
  if (!name && process.env.TMUX && process.env.TMUX_PANE) {
    try {
      name = execFileSync('tmux', ['display-message', '-p', '-t', process.env.TMUX_PANE, '#S'],
        { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], timeout: 3000 }).trim();
    } catch { name = ''; }
  }
  if (!name) return null;
  return sessionreq.validRequester({ kind: 'session', id: name }) ? { kind: 'session', id: name } : null;
}

// Blocking calls in flight, by JSON-RPC id, so a `notifications/cancelled` from
// the client ends the wait and withdraws the request.
const inflight = new Map();   // id -> { cancelled: boolean }

async function startSession(rpcId, args) {
  const who = requester();
  if (!who) return text({ started: false, reason: 'not inside a huginn session or chat: nobody could be asked' });
  const bad = sessionreq.argsProblem(args);
  if (bad) return text({ started: false, reason: bad });
  // An early, honest refusal for a directory that is not there; the daemon
  // checks again with the create route's own rule when the owner approves.
  try {
    if (!fs.statSync(args.directory).isDirectory()) return text({ started: false, reason: `not a directory: ${args.directory}` });
  } catch { return text({ started: false, reason: `no such directory on this server: ${args.directory}` }); }
  let rec;
  try { rec = sessionreq.park(STATE_DIR, who, args); } catch (e) {
    return text({ started: false, reason: `could not ask: ${e.message}` });
  }
  const flight = { cancelled: false };
  inflight.set(rpcId, flight);
  try {
    const result = await sessionreq.awaitAnswer(STATE_DIR, who, rec, { pollMs: POLL_MS, cancelled: () => flight.cancelled });
    return text(result);
  } finally {
    inflight.delete(rpcId);
  }
}

/**
 * `report` and `reports`: a request in the daemon's spool (lib/projectreports.js),
 * answered within seconds. Only from inside a tmux session: a chat is never a
 * project member. The daemon decides whether the session is one, and what it may
 * do; nothing here can say a report was filed unless the daemon answered so.
 */
async function reportRequest(kind, args) {
  const who = requester();
  const failKey = kind === 'report' ? 'filed' : 'ok';
  if (!who || who.kind !== 'session') return text({ [failKey]: false, reason: 'not inside a huginn tmux session' });
  const bad = reportsLib.argsProblem(kind, args);
  if (bad) return text({ [failKey]: false, reason: bad });
  let id;
  try { id = reportsLib.fileRequest(STATE_DIR, who.id, kind, args); } catch (e) {
    // A spool that is not plain folders is a refusal, said as what it is.
    if (e && e.code === reportsLib.SPOOL_REFUSED) return text({ [failKey]: false, reason: e.message });
    return text({ [failKey]: false, reason: `could not reach the daemon: ${e.message}` });
  }
  const ans = await reportsLib.awaitAnswer(STATE_DIR, who.id, id, { waitMs: REPORT_WAIT_MS, pollMs: Math.min(POLL_MS, 200) });
  if (ans) return text(ans);
  // No answer in time is NOT "nothing happened": the daemon may have taken the
  // request just before it was withdrawn, and filed it (or, for a pull, marked
  // what it handed over as read) after this gave up. Say only what is known.
  if (kind === 'report') {
    return text({
      filed: null,
      reason: 'the huginn daemon did not answer in time, so whether this report was filed is not known: it may '
        + 'have been. If it was, it reaches the lead like any other report: in its next digest, and the lead\'s '
        + '`reports` lists what it has not read yet.',
    });
  }
  return text({
    ok: false,
    reason: 'the huginn daemon did not answer in time; ask again: `reports` lists what you have not read yet. '
      + 'Only if the daemon answered after this gave up does what it handed over count as read; `reports` with '
      + 'all: true shows the most recent 50.',
  });
}

/**
 * A screen-share request in the daemon's share spool (lib/shares.js SPOOL, the
 * reports' spool with the same hardening), held open until answered, withdrawn
 * on timeout or when Claude cancels the call. `{ans}`, `{none}` or `{error}`.
 * Only from inside a tmux session: a share belongs to a session the person sees.
 */
async function shareCall(rpcId, kind, args, waitMs) {
  const who = requester();
  if (!who || who.kind !== 'session') return { error: 'not inside a huginn tmux session: a screen share belongs to a session the person can see in their Huginn app' };
  let id;
  try { id = reportsLib.fileRequest(STATE_DIR, who.id, kind, args, { spool: sharesLib.SPOOL }); } catch (e) {
    return { error: e && e.code === reportsLib.SPOOL_REFUSED ? e.message : `could not reach the huginn daemon: ${e.message}` };
  }
  const flight = { cancelled: false };
  inflight.set(rpcId, flight);
  try {
    const ans = await reportsLib.awaitAnswer(STATE_DIR, who.id, id, {
      waitMs, pollMs: Math.min(POLL_MS, 200), spool: sharesLib.SPOOL, cancelled: () => flight.cancelled,
    });
    return ans ? { ans } : { none: true };
  } finally { inflight.delete(rpcId); }
}

const shareError = (t) => ({ isError: true, content: [{ type: 'text', text: t }] });
const SHARE_ID_WORDS = 'shareId is the id screen_share_request or watch_start returned';
const B64_MAX = Math.ceil(sharesLib.FRAME_MAX_BYTES / 3) * 4;

/**
 * A frame answer as MCP content: the image block (the stored frame's bytes, as
 * the daemon sent them, base64) and one text line. Null for anything that is not
 * a plain JPEG or PNG within the frame cap whose bytes say what its type says.
 */
function frameContent(a) {
  if (!a || a.ok !== true || !a.frame || typeof a.data !== 'string') return null;
  if (!Object.hasOwn(sharesLib.MIMES, a.frame.mime) || a.data.length > B64_MAX || !/^[A-Za-z0-9+/]*={0,2}$/.test(a.data)) return null;
  const buf = Buffer.from(a.data, 'base64');
  const info = sharesLib.imageInfo(buf);
  if (!info || info.mime !== a.frame.mime || buf.length > sharesLib.FRAME_MAX_BYTES) return null;
  const at = Number.isFinite(a.frame.at) ? new Date(a.frame.at).toISOString() : 'an unknown time';
  return {
    content: [
      { type: 'image', data: a.data, mimeType: a.frame.mime },
      { type: 'text', text: `frame ${a.frame.seq} of share ${a.shareId}, captured ${at}, ${info.w}x${info.h}${a.ended ? '; this screenshot share has now ended' : ''}` },
    ],
  };
}

async function shareAsk(rpcId, kind, reason) {
  const no = (why, shareId = null) => text({ state: null, shareId, reason: why });
  if (!sharesLib.KINDS.includes(kind)) return no('kind is "screenshot" or "watch"');
  const words = sharesLib.cleanReason(reason);
  if (!words) return no('reason is required: one sentence the person reads on the card, in your words');
  if ([...words].length > sharesLib.REASON_MAX) return no(`reason is at most ${sharesLib.REASON_MAX} characters`);
  const r = await shareCall(rpcId, 'ask', { kind, reason: words }, SHARE_ASK_WAIT_MS);
  if (r.error) return no(r.error);
  if (r.none) return no('the huginn daemon did not answer in time; the card may still be on the person\'s screen until it expires');
  if (r.ans.state) {
    const endedBy = sharesLib.ENDED_BY.includes(r.ans.endedBy) ? { endedBy: r.ans.endedBy } : {};
    return text({ state: r.ans.state, shareId: r.ans.shareId, ...endedBy });
  }
  return no(r.ans.error || 'refused', r.ans.shareId || null);
}

async function shareFrame(rpcId, kind, args) {
  const shareId = args.shareId;
  if ((kind === 'next' || shareId !== undefined) && (typeof shareId !== 'string' || !sharesLib.ID_RE.test(shareId))) return shareError(SHARE_ID_WORDS);
  const sec = Math.min(60, Math.max(1, Math.floor(Number(args.timeoutSec) || 30)));
  const r = kind === 'next'
    ? await shareCall(rpcId, 'next', { shareId, timeoutSec: sec }, sec * 1000 + 5000)
    : await shareCall(rpcId, 'shot', shareId ? { shareId } : {}, SHARE_SHOT_WAIT_MS);
  if (r.error) return shareError(r.error);
  if (r.none) return shareError('the huginn daemon did not answer in time');
  const img = frameContent(r.ans);
  if (img) return img;
  if (kind === 'next' && r.ans.timeout) return text(`no change in ${r.ans.waitedSec || sec} s`);
  return shareError(r.ans.error || 'no frame');
}

async function shareStop(rpcId, args) {
  if (typeof args.shareId !== 'string' || !sharesLib.ID_RE.test(args.shareId)) return shareError(SHARE_ID_WORDS);
  const r = await shareCall(rpcId, 'stop', { shareId: args.shareId }, 10_000);
  if (r.error) return shareError(r.error);
  if (r.none) return shareError('the huginn daemon did not answer in time; the share may still be on');
  if (r.ans.ok) return text({ stopped: true, shareId: r.ans.shareId, state: r.ans.state });
  return shareError(r.ans.error || 'not stopped');
}

async function callTool(rpcId, name, args) {
  if (name === 'screen_share_request') return shareAsk(rpcId, args && args.kind, args && args.reason);
  if (name === 'watch_start') return shareAsk(rpcId, 'watch', args && args.reason);
  if (name === 'screenshot') return shareFrame(rpcId, 'shot', args || {});
  if (name === 'watch_next') return shareFrame(rpcId, 'next', args || {});
  if (name === 'watch_stop') return shareStop(rpcId, args || {});
  if (name === 'start_session') return startSession(rpcId, args || {});
  if (name === 'report' || name === 'reports') return reportRequest(name === 'report' ? 'report' : 'pull', args || {});
  if (name !== 'send_file') return { isError: true, content: [{ type: 'text', text: `unknown tool ${name}` }] };
  try {
    const meta = outbox.deposit(args && args.path, {
      outboxDir: OUTBOX_DIR, dataDir: DATA_DIR, caption: args && args.caption,
    });
    // The result is JSON on purpose: the daemon reads it back out of the
    // transcript (outbox.fileFromResult) to put the file on the tool event.
    return text({ sent: true, ...meta });
  } catch (e) {
    return { isError: true, content: [{ type: 'text', text: `not sent: ${e.message}` }] };
  }
}

function handle(msg) {
  if (!msg || msg.jsonrpc !== '2.0' || typeof msg.method !== 'string') return;
  const isRequest = msg.id !== undefined && msg.id !== null;
  switch (msg.method) {
    case 'initialize':
      return reply(msg.id, {
        protocolVersion: (msg.params && msg.params.protocolVersion) || '2025-06-18',
        capabilities: { tools: {} },
        serverInfo: { name: 'huginn', version: VERSION },
      });
    case 'ping':
      return reply(msg.id, {});
    case 'tools/list':
      return reply(msg.id, { tools: TOOLS });
    case 'tools/call':
      // Asynchronous on purpose: start_session waits for the owner, and the
      // other requests on this pipe (a ping, a list) must still be answered.
      callTool(msg.id, msg.params && msg.params.name, msg.params && msg.params.arguments)
        .then((result) => reply(msg.id, result))
        .catch((e) => { process.stderr.write(`huginn-mcp: ${e.stack || e}\n`); fail(msg.id, -32603, 'internal error'); });
      return undefined;
    case 'notifications/cancelled': {
      const f = inflight.get(msg.params && msg.params.requestId);
      if (f) f.cancelled = true;
      return undefined;
    }
    default:
      // Notifications (notifications/initialized) need no answer; an unknown
      // REQUEST gets the standard "method not found".
      if (isRequest) fail(msg.id, -32601, `method not found: ${msg.method}`);
      return undefined;
  }
}

let buf = '';
process.stdin.setEncoding('utf8');
process.stdin.on('data', (chunk) => {
  buf += chunk;
  let nl;
  while ((nl = buf.indexOf('\n')) >= 0) {
    const line = buf.slice(0, nl).trim();
    buf = buf.slice(nl + 1);
    if (!line) continue;
    let msg;
    try { msg = JSON.parse(line); } catch { fail(null, -32700, 'parse error'); continue; }
    try { handle(msg); } catch (e) { process.stderr.write(`huginn-mcp: ${e.stack || e}\n`); if (msg && msg.id != null) fail(msg.id, -32603, 'internal error'); }
  }
});
// Claude Code closes the pipe when it exits: a request still parked then is
// nobody's to answer, so mark every wait cancelled (each withdraws its file).
process.stdin.on('end', () => {
  for (const f of inflight.values()) f.cancelled = true;
  if (!inflight.size) process.exit(0);
  setTimeout(() => process.exit(0), Math.max(POLL_MS * 2, 100)).unref();
});
