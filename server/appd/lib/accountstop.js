'use strict';
// A session that Claude Code stopped over the account it runs under.
//
// Since 2.1.339 Claude Code binds a session to the login it was started with. Once the host's login file holds
// another account, the session's next request is refused, and the turn ends there, in the middle of its work, on a
// record that Claude Code writes itself (test/fixtures/transcripts/account-refused.jsonl):
//
//   {"type":"assistant","isApiErrorMessage":true,"apiError":"stored_login_refused","error":"invalid_request",
//    "message":{"model":"<synthetic>","content":[{"type":"text","text":"This session belongs to another account,
//    so nothing was sent. Send a message to choose which account to use."}]}}
//
// Nothing is asked on the screen yet, and none of Huginn's hooks hears of it: the title hook's word stays `running`
// until the idle nudge a minute later, and is `idle` from then on. So that record is all there is to tell such a
// session from one that has finished. The next message to it brings up Claude Code's question (lib/pane
// accountDialogUp), which is a state of its own.
//
// Pure: bytes and records in, a verdict out. lib/transcript reads the file, once for this and for the last work.

/** What the refusal opens with, and what the rest of its family do: a sign-in that is gone, or not to be used here. */
const ANOTHER_ACCOUNT = 'This session belongs to another account';
const NOTHING_SENT = 'Nothing was sent: ';
const REFUSED_CODE = 'stored_login_refused';
/** On every record Claude Code writes in place of an answer, and on no other: bytes without it are not looked through. */
const API_ERROR_KEY = Buffer.from('"isApiErrorMessage"');

/** The text of a record's message, whole. */
function textOf(rec) {
  const c = rec.message ? rec.message.content : null;
  if (typeof c === 'string') return c;
  return Array.isArray(c) ? c.map((b) => (b && b.type === 'text' ? String(b.text || '') : '')).join('') : '';
}

/**
 * Is this record such a refusal? By its code, or by its text where a version writes none. A tool that prints the
 * same words is no `isApiErrorMessage`, and any other error of the API's (a usage limit, an overload) has other ones.
 */
function isRefusal(rec) {
  if (!rec || rec.type !== 'assistant' || rec.isApiErrorMessage !== true) return false;
  if (rec.apiError === REFUSED_CODE) return true;
  const text = textOf(rec).trimStart();
  return text.startsWith(ANOTHER_ACCOUNT) || text.startsWith(NOTHING_SENT);
}

const timeOf = (rec) => { const ms = Date.parse(rec.timestamp); return Number.isFinite(ms) ? ms : null; };

/** The records of the session's own conversation (not a subagent's) in the last bytes of a transcript, the last first. */
function* fromTheEnd(buf) {
  for (let b = buf.length; b > 0;) {
    const a = buf.lastIndexOf(0x0a, b - 1) + 1;
    let rec = null;
    // A line that does not parse is the end of a record that starts before these bytes, or one still being written.
    if (buf[a] === 0x7b) try { rec = JSON.parse(buf.toString('utf8', a, b)); } catch { /* no record */ }
    b = a - 1;
    if (rec && rec.isSidechain !== true) yield rec;
  }
}

/**
 * The stop that a transcript ends on, from its last bytes, or null: Claude Code's last word in the session's own
 * conversation (not a subagent's) is a refusal.
 *
 * A message that is refused again does not make another stop of it: the stop is as old as the first refusal since
 * Claude last answered.
 *
 * @returns {{at: number|null, refusedAt: number|null, moved: boolean, message: boolean}|null}
 *   at         when it stopped (ms)
 *   refusedAt  when it was last refused (ms)
 *   moved      it was started with another account: its next message brings up the question. The rest of the family
 *              say in their text what has to be done
 *   message    a message has come since, and has no answer yet
 */
function stopInBytes(buf) {
  if (!buf || buf.indexOf(API_ERROR_KEY) === -1) return null;
  let stop = null;
  let message = false;
  for (const rec of fromTheEnd(buf)) {
    if (rec.type === 'user') message = true;
    if (rec.type !== 'assistant') continue;
    if (!isRefusal(rec)) break;
    stop ??= { at: null, refusedAt: timeOf(rec), moved: textOf(rec).trimStart().startsWith(ANOTHER_ACCOUNT), message };
    stop.at = timeOf(rec) ?? stop.at;
  }
  return stop;
}

/** When Claude last answered in these last bytes of a transcript (ms), or null. A refusal is no answer. */
function answeredAt(buf) {
  for (const rec of fromTheEnd(buf)) if (rec.type === 'assistant' && !isRefusal(rec)) return timeOf(rec);
  return null;
}

/**
 * Does the stop stand beside what the title hook says, [st] (readSessionState)? Not while a question is up that the
 * hook reports as `attention`, and not once a message has gone in: that one runs, or has brought up the question,
 * which only the pane can tell (the daemon's accountWait). What the hook wrote after the refusal counts only with a
 * message there, because an agent in the background writes `running`, too.
 */
function stands(stop, st) {
  if (!stop || (st && st.state === 'attention')) return false;
  return !(stop.message && st && st.state === 'running' && Number(st.stateSinceMs) > (stop.refusedAt ?? 0));
}

/** Is this why a `claude -p --resume` did not begin? It names what it would have sent, or the option that allows it. */
function refusedResume(text) {
  const why = String(text ?? '');
  return /--allow-account-switch|would send its history using/.test(why) && !/unknown option/.test(why);
}

/**
 * Does this event of a `claude -p` say that the conversation is another account's? In the middle of its work that is the
 * refusal above, as an event. A run that resumes (2.1.341 and later) is stopped before anything is sent: a result with
 * no answer, whose `errors` say why. That sentence names the accounts, so no one who asks here gets to hear it.
 */
function refusesRun(ev) {
  if (ev.type === 'assistant') return ev.is_api_error_message === true && textOf(ev).trimStart().startsWith(ANOTHER_ACCOUNT);
  if (ev.type !== 'result' || ev.is_error !== true) return false;
  return [ev.result, ...(Array.isArray(ev.errors) ? ev.errors : [])].some((t) => typeof t === 'string'
    && (t.trimStart().startsWith(ANOTHER_ACCOUNT) || refusedResume(t)));
}

module.exports = { isRefusal, stopInBytes, answeredAt, stands, refusedResume, refusesRun };
