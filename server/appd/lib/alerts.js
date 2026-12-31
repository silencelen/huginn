'use strict';
// Deciding what is worth interrupting somebody for.
//
// Two delivery routes exist and they have opposite characters, so the DECISION is
// kept here, separate from both:
//
//   * the app's foreground service — instant, but only while the app lives;
//   * Telegram from this host — arrives with the app closed, costs no battery,
//     and is the only route that works when the phone has been asleep for hours.
//
// Push therefore means the HOST noticing, not the phone noticing. The rules below
// are the whole reason this is a module and not three lines in a loop: an alert
// that fires twice, or fires for something that did not happen, gets muted by its
// reader and then the useful ones are gone too.

// Telegram leads with the state table's glyph, never an emoji (BRAND.md section
// 8): needs you, finished (ok), answered (working again); anything else is info.
const { GLYPH } = require('./state-table');
const { maySend } = require('./accountgoon');
const { hideInNotice } = require('./secrets');
const { anotherAsked } = require('./questions');
const ALERT_GLYPH = {
  session_attention: GLYPH.needsYou,
  session_finished: GLYPH.ok,
  session_resolved: GLYPH.running,
  chat_finished: GLYPH.ok,
  chat_attention: GLYPH.needsYou,
  // A project's sessions finishing, said once for the project.
  project_idle: GLYPH.ok,
  // Sessions that Claude Code stopped over their account, one or several.
  sessions_stopped: GLYPH.needsYou,
};

/** Minimum gap before the same subject may alert again. */
const REPEAT_MS = 30 * 60 * 1000;

/**
 * How long a session must have been running for its finish to be worth saying.
 *
 * Five minutes, chosen as the point where somebody has plausibly stopped watching.
 * Below it a "finished" notification competes with the screen the owner is already
 * looking at; above it, they walked away and this is the whole point of the app.
 */
const LONG_RUN_MS = 5 * 60 * 1000;

/**
 * How long EVERY session of a project must have been quiet before the project
 * counts as idle (2026-11-06).
 *
 * A project's sessions hand work to one another — the lead asks, a member works,
 * the lead reads the result — so each one goes on and off all through a single
 * piece of work, and the per-session finish rule said "finished" for every member
 * whose turn ran past LONG_RUN_MS: several notifications for one conversation
 * between sessions. A gap of a minute or two is the project talking to itself;
 * five minutes with nothing running and nothing waiting on the owner is the same
 * bar as LONG_RUN_MS, the point where the owner has plausibly stopped watching.
 */
const PROJECT_QUIET_MS = 5 * 60 * 1000;

/**
 * `map[key]` only when the map itself holds the key. These maps are keyed by
 * session name and persisted as JSON, which reloads them as plain objects — and
 * a plain object answers `__proto__` with its prototype, which is truthy (#35).
 */
function own(map, key) {
  return map && Object.prototype.hasOwnProperty.call(map, key) ? map[key] : undefined;
}

/**
 * When each currently-running session's run BEGAN, carried forward observation to
 * observation.
 *
 * Exists because the obvious source is wrong: the session state file's `ts` is
 * rewritten by the hook on every tool call, so for a busy session "stateSince"
 * means "seconds since the last tool touched it" — and a duration gate fed that
 * measured near-zero for a run of any length. Measured: multiple 15-minute runs,
 * zero finish alerts, because each looked seconds old when it ended.
 *
 * So the watcher keeps its own ledger: a session seen running keeps the start it
 * was first seen running at; one newly running is stamped now; one not running
 * drops out. A daemon restarted mid-run inherits the start from the persisted
 * previous observation — and when there is none, the run is stamped as starting
 * now, which undercounts and may miss that one finish. Conservative on purpose:
 * inventing an earlier start would fire "finished" for runs that never crossed
 * the threshold.
 *
 * @param prevSince {name: epochSeconds} from the previous observation
 * @param sessions  {name: state} of the current observation
 * @param nowSec    epoch seconds
 */
function carryRunStarts(prevSince, sessions, nowSec) {
  // Prototype-less: this is keyed by session NAME, and a session may legitimately
  // be called `__proto__` — on a plain literal that key hits the prototype setter
  // and the row silently disappears (#35, same fix as lib/watch's maps).
  const out = Object.create(null);
  for (const [name, state] of Object.entries(sessions || {})) {
    if (state !== 'running') continue;
    out[name] = Number((prevSince || {})[name]) || nowSec;
  }
  return out;
}

/**
 * The project each live session belongs to, read from the session list's own join.
 *
 * `listSessions` tags the row of the lead and of every member of a project that is
 * not archived with `project: {id, name, slug, role, lead}`, and every other row
 * with null (an archived project claims nothing: lib/projects membershipIndex).
 * That tag is the whole definition of a project session here, read afresh on every
 * observation, so a project archived or deleted between two ticks is simply absent
 * from the next one.
 *
 * @param rows listSessions() rows
 * @returns {name: {id, name, role}} — the lead's role reads `lead`
 */
function projectSessions(rows) {
  const out = Object.create(null);   // keyed by session NAME (#35)
  for (const r of rows || []) {
    const p = r && r.project;
    if (!p || !p.id || typeof r.name !== 'string') continue;
    out[r.name] = {
      id: String(p.id),
      name: String(p.name || p.slug || p.id),
      role: p.lead ? 'lead' : String(p.role || ''),
    };
  }
  return out;
}

/**
 * Each project's working burst, carried observation to observation the way
 * carryRunStarts carries a session's run, so decideAlerts can say a project went
 * idle while staying a pure function of two observations.
 *
 * A burst opens when any session of the project starts running, and ends once
 * EVERY session of it has been quiet for PROJECT_QUIET_MS. Quiet is neither
 * `running` nor `attention`: a member waiting on the owner is blocked, not
 * finished, and its own "needs you" alert covers it. A session that runs again
 * before the quiet period is up extends the same burst.
 *
 * The end is RECORDED, as `endedAt` on the observation that reaches it, and the
 * burst is dropped from the observation after. decideAlerts therefore sees the end
 * as an edge between two observations, like every other alert, and the tick that
 * fails to deliver it can roll the burst back open for the next tick to end again.
 *
 * What a burst carries:
 *   startedAt     the earliest run start among the sessions that opened it, from
 *                 their run-start ledger, so a burst open across a daemon restart
 *                 keeps its start (epoch seconds, like the ledger)
 *   lastRunningAt the observation that last saw a session of it running, or saw
 *                 the last one stop: the same stamp a session's finish measures to
 *   roles         the roles that ran, in the order they first ran
 *   running       whether a session of it was running at this observation
 *   quietSince    since when every session has been quiet; null while one is busy
 *   endedAt       set on the observation where the quiet period was reached
 *   name          the project's name as last seen, for the notification's title
 *
 * A project with no session in this observation — archived, deleted, or every
 * session gone — drops out with its burst unannounced. Nothing opens a burst for a
 * project already quiet, so the first look after a start finds none to end.
 *
 * @param prevBursts {projectId: burst} from the previous observation
 * @param sessions   {name: state} of the current observation
 * @param members    {name: {id, name, role}} of the current observation (projectSessions)
 * @param since      {name: epochSeconds} run starts of the current observation (carryRunStarts)
 * @param nowSec     epoch seconds
 */
function carryProjectBursts(prevBursts, sessions, members, since, nowSec) {
  const byProject = new Map();
  for (const [name, m] of Object.entries(members || {})) {
    if (!m || !m.id) continue;
    if (!byProject.has(m.id)) byProject.set(m.id, []);
    byProject.get(m.id).push({ name, role: m.role, project: m.name, state: own(sessions, name) ?? null });
  }
  const startOf = (x) => Number(own(since, x.name)) || nowSec;
  // First-run order: by run start; among sessions first seen in the same tick, the
  // lead first, then by role, so the order never depends on how tmux lists them.
  const firstRan = (x, y) => startOf(x) - startOf(y)
    || (y.role === 'lead') - (x.role === 'lead')
    || (x.role < y.role ? -1 : x.role > y.role ? 1 : 0);
  const out = Object.create(null);
  for (const [id, list] of byProject) {
    const before = own(prevBursts, id);
    const open = before && !before.endedAt ? before : null;
    const running = list.filter((x) => x.state === 'running');
    const busy = list.some((x) => x.state === 'running' || x.state === 'attention');
    // Nothing has run since this project last went idle, or since the watcher
    // began looking: nothing to carry, and nothing to announce later.
    if (!open && !running.length) continue;
    const b = open
      ? { ...open, roles: Array.isArray(open.roles) ? [...open.roles] : [] }
      : { startedAt: Math.min(...running.map(startOf)), lastRunningAt: nowSec, roles: [], running: false, quietSince: null, endedAt: null };
    b.name = list[0].project;
    for (const x of running.filter((r) => !b.roles.includes(r.role)).sort(firstRan)) b.roles.push(x.role);
    if (running.length || b.running) b.lastRunningAt = nowSec;
    b.running = running.length > 0;
    b.quietSince = busy ? null : (Number(b.quietSince) || nowSec);
    if (!busy && (nowSec - b.quietSince) * 1000 >= PROJECT_QUIET_MS) b.endedAt = nowSec;
    out[id] = b;
  }
  return out;
}

/** How long the first stop over an account waits for others, to be said together with them. */
const STOP_GATHER_MS = 60 * 1000;
/** And how long after a notice the next ones wait: each stops at its own next request, some half an hour later. */
const STOP_AGAIN_MS = 10 * 60 * 1000;

/**
 * The sessions that Claude Code stopped over their account (`needs` on the row; lib/accountstop.js) and what has been
 * said of it, carried observation to observation the way carryRunStarts carries a session's run.
 *
 * One change of the host's account stops every session that was started with the old one, each at its next request:
 * several within seconds. So what stops is said a minute after the first of it, all in one notice, and whatever stops
 * after that ten minutes after that notice.
 *
 *   id      which stop it is: the conversation, and when it stopped. The entry stays for as long as the session is
 *           listed, under whatever name, so one that is not seen for a look, or is refused once more, is not said twice
 *   word    `stopped`, or else the session's own state
 *   moved   started with another account, so its next message brings up Claude Code's question
 *   from    that account, where one answer given in another session from there sets this one going (lib/accountgoon.js)
 *   goesOn  the answer has been given and it goes on by itself, so there is nothing to say of it. Once that is over and it
 *           stands there still, that is news, whatever was said of it before
 *   free    its next message brings up no question
 *   waits   and it is to go on by itself, but cannot: `hold`, while nobody may, or `turn`
 *   seenAt  since when it has waited to be said (ms)
 *   saidAt  when it was said (ms): decideAlerts says those that have the time of this observation, and a tick that
 *           reaches nobody takes it off again. An observation with none before it says nothing of the past, here
 *           either: 1, which is no notice
 *   triedAt when a notice of it last reached nobody (ms): the next try is a minute later
 *
 * @param prev  the previous observation, or null
 * @param rows  listSessions() rows
 * @param stops Map(name -> lib/accountstop's stop), of the sessions stopped now
 */
function carryAccountStops(prev, rows, stops, nowMs) {
  const were = Object.values((prev && prev.accountStops) || {});
  const out = Object.create(null);   // keyed by session NAME (#35)
  for (const r of rows || []) {
    const of = `${r.claudeSessionId || ''}@`;
    const id = r.needs === 'account' ? `${of}${r.stateSince}` : null;
    const had = r.claudeSessionId ? were.find((s) => s.id.startsWith(of)) : own(prev && prev.accountStops, r.name);
    if (!id && !had) continue;
    const stop = (id && stops.get(r.name)) || {};
    // One that stands stopped has not stopped anew, though the end of its transcript may show only its last refusal.
    const same = had && (!id || had.id === id || had.word === 'stopped') && !(id && had.goesOn && !stop.goesOn);
    const byItself = maySend(r);
    out[r.name] = {
      id: same ? had.id : id,
      word: id ? 'stopped' : r.state ?? null,
      moved: id ? !!stop.moved : had.moved,
      seenAt: same && had.word === 'stopped' ? had.seenAt : nowMs,
      saidAt: same ? had.saidAt : prev ? null : 1,
      triedAt: (same && had.triedAt) || null,
      ...(stop.goesOn ? { goesOn: true } : stop.from && byItself ? { from: stop.from } : {}),
      ...(stop.free ? { free: true, ...(stop.waits && byItself ? { waits: stop.waits } : {}) } : {}),
    };
  }
  const unsaid = Object.values(out).filter((s) => s.word === 'stopped' && !s.saidAt && !s.goesOn);
  const lastSaid = Math.max(0, ...were.map((s) => s.saidAt || 0));
  const due = (s) => nowMs - Math.max(s.seenAt, s.triedAt) >= STOP_GATHER_MS;
  if (nowMs - lastSaid >= STOP_AGAIN_MS && unsaid.some(due)) for (const s of unsaid) s.saidAt = nowMs;
  return out;
}

/**
 * The title of an alert about one session. A project session goes by its project and role (2026-11-06): its tmux name
 * (`<slug>-<role>`) is one nobody typed, on a session the apps list under its project. The alert's subject stays the
 * session, so a tap still opens the member that asks.
 */
function needsYou(name, obs) {
  const p = own(obs.sessionsProject, name);
  return p ? `${p.name} · ${p.role} needs you` : `${name} needs you`;
}

/** The alert of a session that asks something. What it asks is on its screen, which the daemon adds. */
function askAlert(name, obs) {
  return {
    key: `session:${name}`,
    kind: 'session_attention',
    subject: name,
    title: needsYou(name, obs),
    text: `Claude Code session ${name} is waiting for an answer.`,
  };
}

/** What one answer does for the others: said only where it is so for every one of [names], and two are from one account. */
function oneAnswer(names, obs) {
  const from = names.map((n) => own(obs.accountStops, n).from);
  return from.every(Boolean) && new Set(from).size < from.length
    ? ' Answer one of them with "Continue, and don\'t ask again", and the others from that account go on by themselves.' : '';
}

/**
 * How [names] go on, all of them started with another account: by the next message, and by themselves where that is so for
 * every one of them.
 */
function howTheyGoOn(names, obs) {
  const of = names.map((n) => own(obs.accountStops, n));
  const [each, they, themselves] = names.length === 1 ? ['it', 'It', 'itself'] : ['each', 'They', 'themselves'];
  const next = `Your next message to ${each}`;
  const free = of.filter((s) => s.free).length;
  if (!free) return `${next} brings up the question of how it goes on.${oneAnswer(names, obs)}`;
  if (free < names.length) return `${next} sets it going, or brings up the question of how it goes on.`;
  if (of.every((s) => s.waits === 'hold')) {
    return `${they} will go on by ${themselves}, but not while new work is held or the account's usage is nearly used up. ${next} sets it going at once.`;
  }
  return `${of.every((s) => s.waits) ? `${they} should go on by ${themselves}, but could not so far. ` : ''}${next} sets it going.`;
}

/** a, b and 3 more. */
const named = (names, max = 10) => names.slice(0, max).join(', ') + (names.length > max ? ` and ${names.length - max} more` : '');

/**
 * The one notice about sessions that Claude Code stopped over their account: [fresh], of carryAccountStops' entries in [obs],
 * and behind them all that were told of before and stand there still, since on a phone this notice takes the place of the last.
 * In words of ours alone, and with no options: Claude Code's own rows for the question that follows are the person's e-mail
 * addresses, and what is sent here goes through other people's servers. `stopped` is only what is new in it.
 *
 * ⚠ OF THE SAME KIND FOR ONE SESSION AS FOR SEVERAL. The watch digest does not have `attention` for these (lib/watch),
 * and a phone that is pushed a `session_attention` looks there next, and takes it down again.
 */
function stopAlert(fresh, obs, now) {
  const names = [...fresh, ...Object.entries(obs.accountStops)
    .filter(([name, s]) => s.word === 'stopped' && s.saidAt && !s.goesOn && !fresh.includes(name)).map(([name]) => name)];
  const moved = names.every((n) => own(obs.accountStops, n).moved);
  const one = names.length === 1 ? names[0] : null;
  const text = one ? `Claude Code session ${one} stopped: ${moved
    ? `it was started with another account. ${howTheyGoOn(names, obs)}`
    : 'it could not go on with its sign-in. The last line of its conversation says what to do.'}`
    : `${names.length} Claude Code sessions stopped: ${named(names)}. ${moved
      ? `They were started with another account. ${howTheyGoOn(names, obs)}`
      : 'They could not go on with the sign-in they were started with. The last line of each conversation says what to do.'}`;
  return {
    key: `sessions-stopped:${now}`,
    kind: 'sessions_stopped',
    subject: one || '',
    title: one ? needsYou(one, obs) : `${names.length} sessions need you`,
    text,
    stopped: fresh,
  };
}

/** "7m", "1h 12m" — enough to know whether it was the slow thing you started. */
function humanDuration(ms) {
  const mins = Math.round(ms / 60000);
  if (mins < 60) return `${mins}m`;
  return `${Math.floor(mins / 60)}h ${mins % 60}m`;
}

/**
 * Diffs two observations and returns the alerts worth sending.
 *
 * @param prev  previous {sessions:{name:state}, chats:{id:{running,title}},
 *              sessionsSince?:{name:epochSec}, sessionsAttached?:{name:true},
 *              sessionsProject?:{name:{id, name, role}}, projectBursts?:{projectId:burst},
 *              chatAsks?:{id:{title, asks:[{id, text, fingerprint}]}},
 *              accountStops?:{name:{id, word, moved, seenAt, saidAt, from?, goesOn?, free?, waits?}},
 *              asked?:{name:{id, shown}}}   what a session that needs an answer asks (lib/questions askedNow)
 * @param next  current, same shape
 * @param sent  {key: timestampMs} of what has already been said
 * @param now   ms
 * @param prevAt when `prev` was observed, ms. Lets a chat born since then be told
 *        apart from one that predates the watcher; 0 disables that distinction,
 *        which is the safe reading for state written before this was recorded.
 * @returns {{alerts: Array<{key,kind,subject,title,text}>, sentUpdates: object}}
 */
function decideAlerts(prev, next, sent, now, prevAt = 0) {
  const alerts = [];
  const sentUpdates = {};

  // The first observation has nothing to compare against. Alerting on it would
  // announce everything that was already true when the watcher started, which is
  // noise about the past.
  if (!prev) return { alerts, sentUpdates };

  const fresh = (key) => {
    const last = sent && sent[key];
    return !last || now - last >= REPEAT_MS;
  };

  for (const [name, state] of Object.entries(next.sessions || {})) {
    const before = (prev.sessions || {})[name];
    // Only the TRANSITION into needing an answer. A session that has been waiting
    // for an hour has not become newsworthy again. One that Claude Code stopped
    // over its account asks nothing yet, and has a notice of its own, below. The
    // question comes with the next message, and is news like any other: that may
    // have been another session's.
    const asks = (obs, word) => word === 'attention' && (own(obs.accountStops, name) || {}).word !== 'stopped';
    if (asks(next, state) && !asks(prev, before)) {
      const key = `session:${name}`;
      if (fresh(key)) {
        alerts.push(askAlert(name, next));
        sentUpdates[key] = now;
      }
    } else if (asks(next, state) && anotherAsked(own(prev.asked, name), own(next.asked, name))) {
      // It needed an answer before, too, but to another question, which is over. This one is as new as any, whenever the last was
      // said, and takes the place of that one's notice on every device: they have one for a session. No word that the first is
      // over goes out before it, since that might come after it, and take this one down.
      alerts.push(askAlert(name, next));
      sentUpdates[`session:${name}`] = now;
    }

    // A long task finishing. The counterpart to a chat finishing, and close to the
    // reason the app exists: start something slow, put the phone down, be told.
    //
    // Gated on how long it ran, because a session goes idle after EVERY turn. A
    // ten-second answer going quiet is not news, and announcing it would mean a
    // notification per exchange — the fastest way to get the whole app muted. The
    // threshold is what separates "I am working in this session" from "I left it
    // running and walked away", and only the second one is worth an interruption.
    if (state === 'idle' && before === 'running' && !own(next.interrupted, name)) {
      const since = Number((prev.sessionsSince || {})[name]) || 0;
      const ranForMs = since ? now - since * 1000 : 0;
      // Withheld when a terminal was attached while it ran: someone was sitting
      // at that tmux session, and telling them their own screen just changed is
      // the same redundancy the app suppresses for its open conversation. This
      // gates ONLY the finish — a question ("attention") always alerts, because
      // an attached-but-idle terminal in another room missing a blocking ask is
      // the one failure mode worse than a redundant buzz. The phone app never
      // attaches (it reads panes over capture), so app-driven sessions still
      // notify unless the app itself is foregrounded on them.
      const attended = !!(prev.sessionsAttached || {})[name];
      // ⚠ NEVER FOR A PROJECT SESSION, lead or member (2026-11-06). Its sessions
      // go on and off all through one piece of work as they hand it to each other,
      // and saying each long turn's end was several "finished" for one
      // conversation. The project is announced once instead, when all of it has
      // gone quiet (project_idle, below). Either observation's tag counts: a
      // session in the project while it ran, or once it stopped, ran as part of
      // the project's burst.
      const inProject = !!(own(next.sessionsProject, name) || own(prev.sessionsProject, name));
      if (!inProject && !attended && ranForMs >= LONG_RUN_MS) {
        // Keyed by which run finished, so a session that runs long twice reports
        // twice while a redelivery of the same finish stays suppressed.
        const key = `session-done:${name}:${since}`;
        if (fresh(key)) {
          alerts.push({
            key,
            kind: 'session_finished',
            subject: name,
            title: `${name} finished`,
            text: `Ran for ${humanDuration(ranForMs)}, now idle.`,
            ranForMs,
          });
          sentUpdates[key] = now;
        }
      }
    }
  }

  // Sessions that Claude Code stopped over their account, once per stop: this
  // observation is the one that says it (carryAccountStops sets `saidAt`), so no
  // quiet window is asked.
  const said = Object.entries(next.accountStops || {}).filter(([, s]) => s.saidAt === now).map(([name]) => name);
  if (said.length) {
    const a = stopAlert(said, next, now);
    alerts.push(a);
    sentUpdates[a.key] = now;
  }

  // Questions that stopped waiting — answered in tmux, from another device, or
  // the session was killed. Not news for a person (nothing to read, nothing to
  // do), but the PHONE needs to hear it: a "needs you" notification for a question
  // that no longer exists sits in the shade inviting a tap whose fingerprint will
  // be refused. Iterated over PREV, because a killed session vanishes from `next`
  // entirely and a loop over `next` would never see it go.
  //
  // Two deliberate departures from the alerts above:
  //   * no quiet-window check — a resolution is an edge, and edges cannot repeat;
  //     gating it would leave the second answered-question of the half hour stale.
  //   * it CLEARS the subject's repeat guard (via the zero written below, which
  //     pruneSent then drops) — the question was answered, so a NEW question from
  //     the same session is genuinely new and must not inherit the old one's
  //     30-minute suppression.
  for (const [name, before] of Object.entries(prev.sessions || {})) {
    if (before !== 'attention') continue;
    if ((next.sessions || {})[name] === 'attention') continue;   // still waiting
    alerts.push({
      key: `session-resolved:${name}`,
      kind: 'session_resolved',
      subject: name,
      title: `${name} answered`,
      text: 'The question was handled elsewhere.',
    });
    sentUpdates[`session:${name}`] = 0;
  }

  // A project going idle: its sessions' finishes, said ONCE for the whole project
  // (2026-11-06). The burst is carried in the observations (carryProjectBursts);
  // this says only its END, as an edge — open in `prev`, ended in `next`, the same
  // burst — and only when the burst worked at least as long as one session must
  // run for its own finish to be said: from its first run start to the last
  // moment any of its sessions was running. Not withheld for an attached
  // terminal: watching one member's screen is not watching the project.
  for (const [id, b] of Object.entries(next.projectBursts || {})) {
    if (!b || !b.endedAt) continue;
    const had = own(prev.projectBursts, id);
    if (!had || had.endedAt || had.startedAt !== b.startedAt) continue;
    const workedMs = (Number(b.lastRunningAt) - Number(b.startedAt)) * 1000;
    if (!(workedMs >= LONG_RUN_MS)) continue;
    // Keyed by which burst ended, as a finish is by which run: a later burst
    // reports again while a redelivery of this one stays suppressed.
    const key = `project-idle:${id}:${b.startedAt}`;
    if (!fresh(key)) continue;
    alerts.push({
      key,
      kind: 'project_idle',
      subject: id,
      title: `${b.name} is idle`,
      text: `Worked ${humanDuration(workedMs)}; ${(b.roles || []).join(', ')} ran.`,
      // No buttons: there is nothing to answer. The payload is what aims the tap
      // at the project's page.
      options: [],
      payload: { projectId: id },
    });
    sentUpdates[key] = now;
  }

  for (const [id, cur] of Object.entries(next.chats || {})) {
    const before = (prev.chats || {})[id];
    // A chat absent from the previous observation is usually history — something
    // that existed before anyone was watching — and announcing it would turn a
    // first look into a burst of notifications about the past.
    //
    // But not always, and the exception is not exotic: a chat CREATED and finished
    // entirely inside one window was never in a previous observation either, and
    // under the old blanket rule it never alerted at all. A one-line question
    // answered in eight seconds is an ordinary thing to ask a phone about, and it
    // was silently the one thing this could not report.
    //
    // Creation time separates the two cleanly. Newer than the last observation
    // means it came into existence while we were watching, so its finish is news;
    // older means it predates us, and it is not.
    if (!before) {
      // createdAt counts whole seconds and prevAt milliseconds, so the two are
      // compared in whole seconds, inclusive. A chat absent from the last look and
      // stamped in or after that look's second was either made after the look or
      // not seen by it: its finish is news. Comparing createdAt * 1000 with prevAt
      // read a chat made later in the look's own second (22 s against 22.862 s) as
      // older than the look, and a quick ask answered before the next tick was
      // announced on no channel. A chat with no recorded creation time never counts
      // as new, as before.
      const createdSec = Number(cur.createdAt) || 0;
      const bornSincePrev = prevAt > 0 && createdSec > 0 && createdSec >= Math.floor(prevAt / 1000);
      if (!bornSincePrev || !(cur.finishedRuns > 0) || cur.running) continue;
      const key = `chat:${id}:${cur.finishedRuns}`;
      if (fresh(key)) {
        const label = cur.title || 'a chat';
        alerts.push({
          key,
          kind: 'chat_finished',
          subject: id,
          title: label.slice(0, 60),
          text: cur.snippet || 'Finished.',
          label,
        });
        sentUpdates[key] = now;
      }
      continue;
    }
    // Two ways to notice, because the obvious one is lossy. `running` going false
    // is an EDGE, and this runs on a timer: a chat that began and ended between two
    // observations was never seen running, so its finish went unreported — measured,
    // on a run that took five seconds against a ten-second tick. The run counter is
    // a durable fact and catches exactly that case. The edge is kept as well, for
    // chats whose meta predates the counter.
    const ranAgain = (cur.finishedRuns || 0) > (before.finishedRuns || 0);
    if (ranAgain || (before.running && !cur.running)) {
      // Keyed by which run finished, so two genuine finishes both get through while
      // a failed send of the SAME finish is still retried rather than duplicated.
      const key = `chat:${id}:${cur.finishedRuns || 0}`;
      if (fresh(key)) {
        const label = cur.title || before.title || 'a chat';
        // Titled by the chat and bodied by the answer, the way a message from a
        // person would be. "huginn finished: deploy the thing" reports only that
        // something ended, and the one question it provokes — "and?" — is
        // precisely what the snippet already answers.
        alerts.push({
          key,
          kind: 'chat_finished',
          subject: id,
          title: label.slice(0, 60),
          text: cur.snippet || before.snippet || 'Finished.',
          label,
        });
        sentUpdates[key] = now;
      }
    }
  }

  // A chat whose run is waiting on a start_session request (2026-11-03). A chat
  // has no `attention` state for the session rule above to see — its run is
  // simply running while the tool call waits, up to the hour the request lives —
  // so a request is its own edge: one alert per request id the previous
  // observation did not hold. Never repeated while it waits, and nothing is sent
  // when it goes. No buttons: Start would paste a prompt only the card shows.
  // An observation from before this rule carries no `chatAsks`, so a request
  // already waiting at an upgrade is announced once, which nobody had done.
  for (const [id, cur] of Object.entries(next.chatAsks || {})) {
    const had = (prev.chatAsks || {})[id];
    const seen = new Set((had && Array.isArray(had.asks) ? had.asks : []).map((x) => x && x.id));
    for (const ask of (cur && Array.isArray(cur.asks) ? cur.asks : [])) {
      if (!ask || !ask.id || seen.has(ask.id)) continue;
      const key = `chat-ask:${id}:${ask.id}`;
      if (!fresh(key)) continue;
      alerts.push({
        key,
        kind: 'chat_attention',
        subject: id,
        title: `${String(cur.title || 'A chat').slice(0, 60)} needs you`,
        text: ask.text || 'Claude is waiting for an answer.',
        options: [],
        fingerprint: ask.fingerprint || '',
        requestId: ask.id,
      });
      sentUpdates[key] = now;
    }
  }

  return { alerts, sentUpdates };
}

/**
 * Chooses which of the decided alerts Telegram should actually carry.
 *
 * Kept apart from `decideAlerts` because these are two different questions and
 * conflating them was tempting: "did something happen worth telling you about" is
 * about huginn, whereas "should THIS channel carry it" is about which of your
 * devices is currently reachable. Only the second one changes when a phone goes to
 * sleep, and only the second one should be re-decided per delivery.
 *
 * `fallback` is the default because the alternative is both channels firing for
 * every event, and two notifications for one thing teaches the reader to dismiss
 * without looking — at which point the important one is lost too.
 *
 * @param mode      'off' | 'fallback' | 'always'
 * @param appOnline whether a phone has checked in recently enough to have shown
 *                  this itself, per lib/clients
 * @returns {{deliver: Array, held: Array}} — `held` is reported, not discarded
 *          silently, so "nothing arrived" can be told apart from "nothing happened"
 */
function routeAlerts(alerts, { mode = 'fallback', appOnline = false } = {}) {
  if (mode === 'off') return { deliver: [], held: alerts.slice() };
  if (mode === 'always') return { deliver: alerts.slice(), held: [] };
  return appOnline ? { deliver: [], held: alerts.slice() } : { deliver: alerts.slice(), held: [] };
}

/**
 * The Telegram wording for one alert.
 *
 * Quoting a session's pending question here needed a moment's thought, because the
 * standing rule for this channel is statements only - huginn must never ask the owner
 * something over a path that carries no reply. Reporting WHAT a session is asking is
 * not that: it is a status line about huginn, answered in the app or in tmux, so
 * nothing is left waiting on a reply that cannot arrive. Phrased as a report for
 * exactly that reason ("Asked:", options listed flat) rather than as a question put
 * to the reader.
 *
 * Worth having at all because "a session needs you" says something is waiting without
 * saying what, so the only possible response is to go and look.
 */
function telegramText(alert) {
  const a = hideInNotice(alert);
  // A finished chat is titled by the chat itself, which reads correctly on a
  // phone (where the app supplies the context) and ambiguously here, where an
  // unadorned project name arriving out of nowhere could be anything.
  if (a.kind === 'chat_finished') return `${GLYPH.ok} chat finished: ${a.label || a.title}\n${a.text}`;
  const head = `${ALERT_GLYPH[a.kind] || GLYPH.info} ${a.title}`;
  if (a.kind !== 'session_attention' || !a.question) return `${head}\n${a.text}`;
  const opts = (a.options || []).map((o) => `${o.number}) ${o.label}`).join('\n');
  return [head, `Asked: ${a.question}`, opts].filter(Boolean).join('\n');
}

/** Drops entries old enough that they can never suppress anything again. */
function pruneSent(sent, now) {
  const out = {};
  for (const [k, t] of Object.entries(sent || {})) {
    if (now - t < REPEAT_MS * 2) out[k] = t;
  }
  return out;
}

module.exports = {
  decideAlerts, routeAlerts, telegramText, pruneSent, humanDuration, carryRunStarts,
  projectSessions, carryProjectBursts, carryAccountStops, askAlert, stopAlert, named,
  REPEAT_MS, LONG_RUN_MS, PROJECT_QUIET_MS, STOP_GATHER_MS, STOP_AGAIN_MS,
};
