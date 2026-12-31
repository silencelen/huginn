'use strict';
// Devices: other machines that can run a chat in THEIR context.
//
// Called devices rather than agents on purpose. `lib/agents.js` in this same
// directory already means "the individual subagents behind a fan-out", and a
// second meaning for the word in one codebase is a bug waiting to be written by
// whoever reads the wrong one first.
//
// The shape is deliberately small: a device is a machine that has told this host
// it exists, long-polls for work, and streams back the same stream-json a local
// `claude -p` produces. Nothing about a remote run is a new pipeline — it is the
// existing chat pipeline with the spawn happening somewhere else.
//
// WHO HOLDS THE POLICY, and it is the whole security story:
//
//   the daemon sends a REQUEST     — "run this prompt, this is the chat"
//   the device applies its SCOPE   — and builds the argv itself
//
// The daemon never sends tool grants. If it did, anyone who reached this daemon
// would own every enrolled machine, and the blast radius of one leaked bearer
// token would stop being "this host" and start being "the owner's PC". Widening
// what a device may do requires touching that device.
//
// Everything here is pure: validation, the scope lattice, presence, and the
// work-item shape. The daemon owns the queue, the long-poll and the HTTP.

/**
 * What a device may be asked to do, narrowest first.
 *
 *   look — read only. No writes, no shell.
 *   work — read, write and shell, inside a root the device declares.
 *   own  — the whole machine.
 *
 * Ordered, because "is this request within scope" is a comparison and a set of
 * unrelated strings cannot answer it.
 */
/**
 * The lattice comes from shared/device-policy.json, via a generated table.
 *
 * Not because this daemon needs the tool lists — it never sends them, and that
 * is the point — but because it holds the SAME ordering the two runners hold,
 * and a lattice that disagreed by one position would have this daemon offering
 * work every device refuses, or withholding work a device would have taken. One
 * looks broken; the other looks dead. Both are silent.
 */
const table = require('./device-policy-table');
// The state table's glyphs lead a Telegram sentence (BRAND.md section 8): waiting
// for a machine that stopped checking in, working again when it is back. No emoji.
const { GLYPH } = require('./state-table');

const SCOPES = table.SCOPES;

/** Modes a chat can ask for, and the narrowest scope that can honour each. */
const MODE_NEEDS = table.MODE_NEEDS;

const NAME_RE = /^[A-Za-z0-9][A-Za-z0-9 ._-]{0,39}$/;
const PLATFORMS = ['windows', 'linux', 'macos', 'other'];

/**
 * How recently a device must have been heard from to count as reachable.
 *
 * A device holds a long-poll open and re-opens it immediately, so it is never
 * legitimately silent for long — three missed cycles is already generous. This is
 * the same reasoning as lib/clients' stream freshness, and the same trap applies
 * in reverse: too long and work is queued to a machine that left the building.
 */
const FRESH_MS = 3 * 60 * 1000;

/** Forgotten after this, so a decommissioned laptop stops appearing forever. */
const FORGET_MS = 30 * 24 * 60 * 60 * 1000;

/**
 * How long a WATCHED device may stay quiet before its owner is told, and how
 * soon the same machine may be reported again if it flaps.
 *
 * Longer than FRESH_MS on purpose. Three minutes of silence is already
 * "offline" to the list, but a reboot for Windows Update, a laptop lid or an
 * appd restart all last longer than that and must not page anyone. A machine
 * nobody has heard from for ten minutes is a machine somebody has to go and
 * look at — which is the whole reason the owner marked it.
 */
const WATCH_GRACE_MS = 10 * 60 * 1000;
const WATCH_REPEAT_MS = 6 * 60 * 60 * 1000;
/** The daemon's own absence is named beside a device's from here on; a restart takes seconds. */
const OWN_AWAY_SAID_MS = 2 * 60 * 1000;

function emptyState() {
  return { devices: {} };
}

/**
 * The MACHINE a row belongs to — one physical box, presented as one object.
 *
 * A box that both runs claude work and serves local models holds TWO
 * enrolments on purpose: the serving credential is the exclusive `generate`
 * rung and must never gain claude authority, so the rows stay separate where
 * authority is decided. But they are one machine to the person, so every row
 * carries this grouping key and every renderer folds rows that share it into
 * one device with capability facets. Display and grouping ONLY — never
 * routing, never authority.
 */
function normalizeMachine(s) {
  const m = String(s || '').toLowerCase().replace(/[^a-z0-9-]+/g, '-')
    .replace(/-+/g, '-').replace(/^-|-$/g, '').slice(0, 40);
  return m || null;
}

/**
 * For rows enrolled before machines were reported (or by an old runner):
 * the serving row's default name is `<hostname>-llm` by construction, so
 * stripping that suffix rejoins it to its machine. Heuristic by admission —
 * a runner that REPORTS its machine always wins over this.
 */
function deriveMachine(device) {
  const name = String((device && device.name) || '');
  const base = device && device.scope === 'generate' ? name.replace(/-llm$/i, '') : name;
  return normalizeMachine(base);
}

/** @returns {{ok: true, device: object} | {ok: false, error: string}} */
function validateRegistration(raw, now) {
  const b = raw && typeof raw === 'object' ? raw : {};
  const name = typeof b.name === 'string' ? b.name.trim() : '';
  if (!NAME_RE.test(name)) {
    return { ok: false, error: 'name must be 1-40 chars of letters, digits, space, dot, dash or underscore' };
  }
  const platform = PLATFORMS.includes(b.platform) ? b.platform : 'other';
  // Normalised the way both runners normalise (trim, lowercase), closing a
  // case-sensitivity divergence. ABSENT means the enrol default (look, a
  // read-only claude device, as it always has); JUNK floors to SCOPES[0] —
  // generate, the exclusive rung — which can run nothing a claude device runs.
  const rawScope = typeof b.scope === 'string' ? b.scope.trim().toLowerCase() : '';
  const scope = rawScope
    ? (SCOPES.includes(rawScope) ? rawScope : SCOPES[0])
    : table.ENROL_DEFAULT;
  return {
    ok: true,
    device: {
      name,
      platform,
      // What the DEVICE says it is willing to do. Advisory here — the device
      // enforces it for real — but it is what the daemon shows and what it uses
      // to refuse work it already knows would be rejected.
      scope,
      // A device that says nothing about being locked is treated as unlocked;
      // one that never reports it simply never drops.
      locked: b.locked === true,
      // Whether that lock WITHDRAWS anything — the machine's own standing
      // answer, set on the machine and nowhere else. Two facts wear the word
      // `locked`: what the screen is doing (above, always reported honestly)
      // and what it means here (this). Keeping them apart is why the scope
      // lattice did not have to grow a dimension to express the setting.
      //
      // ⚠ A REAL BOOLEAN OR NOTHING, and BOTH booleans are kept. Absence is a
      // runner that predates the field and must stay absent — but `false` is
      // the shape of somebody turning the setting back OFF, and dropping it
      // would leave this row granting act on a machine that revoked it.
      ...(typeof b.actWhileLocked === 'boolean' ? { actWhileLocked: b.actWhileLocked } : {}),
      root: typeof b.root === 'string' ? b.root.slice(0, 300) : null,
      version: typeof b.version === 'string' ? b.version.slice(0, 40) : null,
      // What the device says it SERVES — display only, never routing authority
      // (routing keys on the daemon-minted llmSlug in the row id). Only a
      // generate enrolment gets a catalog; entries are cleaned at ingest and
      // invalid ones dropped rather than failing the registration — refusing
      // would take a live device offline over a display string.
      ...(scope === 'generate' && Array.isArray(b.models) ? {
        models: b.models.slice(0, MAX_MODELS)
          .map((m) => (m && typeof m === 'object') ? m : {})
          .filter((m) => MODEL_SLUG_RE.test(String(m.slug || '')))
          .map((m) => ({ slug: String(m.slug), display: cleanDisplay(m.display) || String(m.slug) })),
      } : {}),
      // Whether the machine keeps serving with NOBODY logged in — the one
      // fact that separates a box offering itself 24/7 from a box offering
      // itself while somebody happens to be logged in, and the thing no
      // surface could previously say.
      //
      // ⚠ NULLABLE ON THE WIRE, and the absence is load-bearing. A CLI older
      // than this facet sends nothing, and nothing must stay nothing: a
      // default of false would put "only while somebody is logged in" on every
      // machine enrolled before today, including the Windows ones that have
      // always run as LocalSystem. Generate-scope only, like models — a claude
      // row has no serving lifetime to describe.
      ...(scope === 'generate' && typeof b.persistent === 'boolean' ? { persistent: b.persistent } : {}),
      // The grouping key: reported by current runners, derived from the name
      // for older ones so one box never renders as two devices either way.
      machine: normalizeMachine(b.machine) || deriveMachine({ name, scope }),
      registeredAt: now,
      lastSeen: now,
    },
  };
}

/**
 * The scope a device will actually honour right now.
 *
 * A locked machine drops to `look`, whatever it is enrolled at. The reasoning is
 * not that a lock screen is a security boundary — it is that nobody is there. A
 * full-scope run with no one watching the machine it runs on is a different
 * proposition from the same run while its owner is sitting in front of it, and
 * the device is the only thing that knows which is true.
 *
 * This is a DISPLAY and PRE-CHECK helper. The device applies the same rule
 * locally; if the two ever disagree, the device wins, because it is the one
 * holding the file system.
 */
function effectiveScope(device) {
  if (!device) return table.LOCK_DROPS_TO;
  const enrolled = SCOPES.includes(device.scope) ? device.scope : SCOPES[0];
  // An exclusive scope ignores the lock drop: a generate run mutates nothing,
  // so there is nothing for a lock to withdraw — and dropping generate to look
  // would sideways-GRANT ask, a claude mode the row has no engine for. (This
  // also fixed a latent widen: a locked junk-scope device used to LIFT to look.)
  if (table.EXCLUSIVE_SCOPES.includes(enrolled)) return enrolled;
  return lockWithdraws(device) ? table.LOCK_DROPS_TO : enrolled;
}

/**
 * Whether this device's lock actually takes anything away.
 *
 * The lock rule exists because nobody is sitting there, and on most machines
 * that is exactly right. On some it is not: a box whose whole job is to be
 * available — one somebody reaches over RDP, one that sits headless in a rack —
 * has an owner who has decided, once, on the machine, that a lock screen is not
 * a statement about whether work may run. "Keep act mode while locked" is that
 * decision, and this is the single place the daemon reads it.
 *
 * ⚠ ONLY A REAL `true`. Absent (a runner older than the field) and anything
 * else both mean the default, which is today's behaviour: the lock withdraws.
 * The machine is still the enforcement — this only decides whether the daemon
 * bothers offering the work, and it must not offer what the runner will refuse.
 */
function lockWithdraws(device) {
  return !!device.locked && device.actWhileLocked !== true;
}

/** Whether `scope` is at least as wide as `needed`. Internal — see scopeCovers. */
function scopeAtLeast(scope, needed) {
  const a = SCOPES.indexOf(scope);
  const b = SCOPES.indexOf(needed);
  return a >= 0 && b >= 0 && a >= b;
}

/**
 * Whether `scope` can honour `needed` — THE exported comparison, and the only
 * one, so no caller can bypass exclusivity with raw lattice math. An exclusive
 * rung (generate) matches only itself, in both directions: rank ordering alone
 * would let `own` satisfy generate, and a claude engine would answer a
 * local-model request — the silent substitution this design bans.
 */
function scopeCovers(scope, needed) {
  if (table.EXCLUSIVE_SCOPES.includes(needed) || table.EXCLUSIVE_SCOPES.includes(scope)) {
    return scope === needed;
  }
  return scopeAtLeast(scope, needed);
}

/**
 * Whether a device can be asked to run a chat in this mode right now.
 *
 * Returns a REASON rather than a boolean, because every no here is something a
 * person has to act on — plug the machine in, unlock it, widen the scope — and
 * "cannot run" with no explanation is the kind of error that gets a feature
 * abandoned rather than fixed.
 */
function canRun(device, mode, now, state = null) {
  if (!device) return { ok: false, reason: 'no such device' };
  // The name a PERSON knows, when the registry is at hand: refusals about a
  // serving row must say "OFFICE-PC", not the "-llm" credential the UI no
  // longer shows anywhere.
  const who = state ? machineDisplayName(state, device) : device.name;
  if (!isOnline(device, now)) return { ok: false, reason: `${who} has not checked in` };
  // ⚠ Own-property, and refused outright when it is not one. `MODE_NEEDS` is a
  // plain object, so `MODE_NEEDS.constructor` is a function: this used to refuse
  // by accident (indexOf of a function is -1) rather than on purpose, and echoed
  // the caller's own string back in the reason.
  const needed = (Object.prototype.hasOwnProperty.call(MODE_NEEDS, mode) && typeof MODE_NEEDS[mode] === 'string')
    ? MODE_NEEDS[mode] : null;
  if (needed === null) return { ok: false, reason: `${who} was asked for something it does not recognise` };
  const enrolled = SCOPES.includes(device.scope) ? device.scope : SCOPES[0];
  const scope = effectiveScope(device);
  if (!scopeCovers(scope, needed)) {
    // Blame the lock only when unlocking would actually help — the enrolled
    // scope covers the mode and only the lock-drop is in the way. Anything
    // else names the scope, because the scope is what somebody would change.
    // ...and only when the lock is still taking something away. On a machine set
    // to keep act while locked it never is, so the refusal names the scope,
    // which is the thing somebody would actually have to change.
    const lockedBlame = lockWithdraws(device) && scopeCovers(enrolled, needed);
    return {
      ok: false,
      reason: lockedBlame
        ? `${who} is locked, so it is read-only until someone unlocks it`
        : `${who} is enrolled as "${device.scope}", which cannot run ${mode}`,
    };
  }
  return { ok: true };
}

function isOnline(device, now) {
  return !!device && now - (device.lastSeen || 0) < FRESH_MS;
}

/** Records a check-in. Mutates and returns `state`. */
function noteSeen(state, id, now, patch = {}) {
  const d = state.devices[id];
  if (!d) return state;
  d.lastSeen = now;
  if (typeof patch.locked === 'boolean') d.locked = patch.locked;
  // Carried on the beat, in BOTH directions. The scope beside it works this way
  // for the same reason: the setting is edited on the machine, and the only
  // thing that ever re-registers is a restart. A narrowing that waited for one
  // would leave this row granting act for as long as the runner stayed up.
  if (typeof patch.actWhileLocked === 'boolean') d.actWhileLocked = patch.actWhileLocked;
  if (typeof patch.version === 'string') d.version = patch.version.slice(0, 40);
  if (SCOPES.includes(patch.scope)) d.scope = patch.scope;
  // Carried on the beat too, so `huginn local persist` on a serving machine is
  // reflected inside a minute rather than at its next re-enrolment (which for
  // a healthy runner is never). Same rule as registration: only a serving row
  // has this, and only a real boolean changes it.
  if (typeof patch.persistent === 'boolean' && d.scope === 'generate') d.persistent = patch.persistent;
  return state;
}

function pruneDevices(state, now) {
  for (const [id, d] of Object.entries(state.devices || {})) {
    // A watched row is never forgotten: it is the one the owner is waiting
    // for, and pruning it would also prune the alert that says it is gone.
    if (d.watch === true) continue;
    if (now - (d.lastSeen || 0) > FORGET_MS) delete state.devices[id];
  }
  return state;
}

/**
 * Marks a row as one the owner expects to be ALWAYS on.
 *
 * Set at the daemon, never by the device: a runner has no business declaring
 * itself important, and the mark has to survive the runner being reinstalled —
 * which is exactly when it matters. Off removes the key rather than storing
 * `false`, so a row that was never watched and one that was unwatched are the
 * same shape on disk and on the wire.
 */
function setWatch(state, id, on) {
  const d = (state.devices || {})[id];
  if (!d) return null;
  if (on === true) d.watch = true; else delete d.watch;
  return d;
}

/**
 * Which watched devices have just gone quiet, and which have come back.
 *
 * `memo` is the caller's Map id → { down, told, toldAt }, kept across ticks
 * (and across restarts, if the caller persists it); this reads and updates it
 * so the daemon has ONE record of what it has already said. The rules:
 *
 *   - a watched row unheard for WATCH_GRACE_MS is reported once as `down`;
 *   - its return is reported once as `up` — but only if the outage itself was
 *     reported, because an outage nobody was told about has no recovery;
 *   - after a `down` has been sent, a NEW outage inside WATCH_REPEAT_MS is not
 *     reported (and so neither is its recovery): a flapping machine is one
 *     message, not a stream;
 *   - a row that stops being watched, or is removed, leaves the memo.
 *
 * ⚠ A DEVICE CANNOT CHECK IN WITH A DAEMON THAT IS DOWN (#91). Forty-five
 * minutes of power cut read as "offline for 46 min" for every watched device
 * that had not come back within a minute of the start. `own` is the daemon's
 * own time (lib/downtime.js): silence counts from the later of the last word
 * and `upMs` ago (its start, or the last jump of the wall clock), and `awayMs`,
 * how long the daemon was down before this run, goes with the report when the
 * device has not been heard since. Until the daemon has been up for the grace
 * itself, a silent row is neither gone nor back: nothing is said and the memo
 * keeps what it had. Without `own`, as if the daemon had always been there.
 *
 * Pure but for the memo, so the whole schedule is driven by a clock in a test
 * rather than waited for.
 */
function presenceChanges(state, now, memo, own = {}) {
  const { upMs = Infinity, runMs = Infinity, awayMs = null } = own;
  const down = [];
  const up = [];
  const live = new Set();
  for (const [id, d] of Object.entries(state.devices || {})) {
    if (d.watch !== true) continue;
    live.add(id);
    const m = memo.get(id) || { down: null, told: false, toldAt: null };
    const seen = d.lastSeen || 0;
    // A stamp from the future is a clock that has stepped back since: it says nothing.
    const sinceSeen = seen > now && upMs !== Infinity ? Infinity : now - seen;
    const quietMs = Math.min(sinceSeen, upMs);
    if (quietMs >= WATCH_GRACE_MS) {
      if (m.down == null) m.down = now - quietMs;
      const muted = m.toldAt != null && now - m.toldAt < WATCH_REPEAT_MS;
      if (!m.told && !muted) {
        const ours = seen < now - runMs && awayMs !== null && awayMs >= OWN_AWAY_SAID_MS ? awayMs : null;
        down.push({ id, device: d, quietMs, awayMs: ours });
        m.told = true;
        m.toldAt = now;
      }
    } else if (sinceSeen < WATCH_GRACE_MS) {
      if (m.told) up.push({ id, device: d, downMs: now - (m.down == null ? now : m.down) });
      m.down = null;
      m.told = false;
      // toldAt stays: it is what rate-limits a flapping machine.
    }
    memo.set(id, m);
  }
  for (const id of [...memo.keys()]) if (!live.has(id)) memo.delete(id);
  return { down, up };
}

/**
 * The Telegram sentence for a presence change. A STATEMENT, never a question —
 * the house rule for that channel, because nothing reads replies. [awayMs]: how
 * much of the silence was the server's own (presenceChanges).
 */
function watchText(kind, device, ms, awayMs = null) {
  const what = device.scope === 'generate' ? 'local-AI device' : 'device';
  const span = (v) => { const m = Math.max(1, Math.round(v / 60_000)); return m >= 120 ? `${Math.round(m / 60)} h` : `${m} min`; };
  const dur = span(ms);
  if (kind === 'down') {
    const seen = device.lastSeen ? new Date(device.lastSeen).toISOString().slice(0, 16).replace('T', ' ') + ' UTC' : 'never';
    if (awayMs !== null) {
      return `${GLYPH.waiting} ${device.name} offline — the ${what} has not checked in since the server came back ${dur} ago (last seen ${seen}; the server itself was down for ${span(awayMs)}). It is marked always-on; if nobody restarted it, the machine needs looking at.`;
    }
    return `${GLYPH.waiting} ${device.name} offline — the ${what} has not checked in for ${dur} (last seen ${seen}). It is marked always-on; if nobody restarted it, the machine needs looking at.`;
  }
  return `${GLYPH.running} ${device.name} back — the ${what} checked in again after ${dur} offline.`;
}

/** The client-facing view: the record plus what it would have to derive. */
function deviceView(id, device, now) {
  return {
    id,
    name: device.name,
    platform: device.platform,
    scope: device.scope,
    effectiveScope: effectiveScope(device),
    locked: !!device.locked,
    root: device.root ?? null,
    version: device.version ?? null,
    online: isOnline(device, now),
    // ⚠ MILLISECONDS, AND THEY STAY THAT WAY (M3, round-2 review). Every other
    // timestamp this daemon serves outside /v1/headroom is epoch SECONDS; these
    // two are ms, the Kotlin models carry the note, and the deployed clients
    // read them. Changing the unit under a shipped client turns "3 minutes ago"
    // into "56 years ago", so the ms fields are kept and DEPRECATED for one
    // release, with a correctly-named seconds sibling beside each.
    lastSeen: device.lastSeen ?? null,
    registeredAt: device.registeredAt ?? null,
    lastSeenSec: device.lastSeen == null ? null : Math.floor(device.lastSeen / 1000),
    registeredAtSec: device.registeredAt == null ? null : Math.floor(device.registeredAt / 1000),
    // Derived at view time too, so a row persisted before machines existed
    // groups correctly even before its runner re-registers.
    machine: device.machine || deriveMachine(device),
    // Present only when ON — see setWatch. Clients that predate it ignore it.
    ...(device.watch === true ? { watch: true } : {}),
    ...(device.llmSlug ? { llmSlug: device.llmSlug } : {}),
    ...(Array.isArray(device.models) ? { models: device.models } : {}),
    // Omitted, never defaulted — see validateRegistration. A client that reads
    // this as a tri-state renders nothing for a row that never said.
    ...(typeof device.persistent === 'boolean' ? { persistent: device.persistent } : {}),
    // Same tri-state, same reason: a row from a runner that predates the setting
    // renders nothing rather than claiming the owner chose the default. The
    // honest `locked` above is unaffected — this says what that lock MEANS here.
    ...(typeof device.actWhileLocked === 'boolean' ? { actWhileLocked: device.actWhileLocked } : {}),
  };
}

/**
 * What a device is handed when it picks up work.
 *
 * Note what is NOT here: no tool list, no permission flags, no `--allowedTools`.
 * The device builds its own argv from its own scope. This carries the REQUEST —
 * which chat, what to say, which conversation to resume — and nothing that
 * would let this daemon widen what the far end is willing to do.
 */
// ------------------------------------------------------------- local models
//
// The composite id of a local-model picker row is `local-<llmSlug>-<modelSlug>`.
// The llmSlug is MINTED BY THE DAEMON at first generate-scope registration and
// echoed back — agreement by handshake, never parallel derivation, so the
// daemon and the shim cannot drift on it. It never changes on rename: id
// stability beats name freshness.

/** Lowercase, non-alphanumeric squeezed to dashes, capped. */
function slugify(name, cap = 16) {
  return String(name || '').toLowerCase().replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '').slice(0, cap).replace(/-+$/g, '');
}

/**
 * Unique against every taken slug INCLUDING prefix-with-dash ambiguity, so
 * `local-<llmSlug>-` prefixes always parse unambiguously: if "box" exists,
 * "box-2" would make `local-box-2-chat` unparseable, so collisions get a hash
 * instead of a counter (after the base, or before it where after would clash).
 */
function mintLlmSlug(name, uuid, taken) {
  const hex = String(uuid).replace(/-/g, '');
  const base = slugify(name) || hex.slice(0, 8);
  const clashes = (s) => taken.some((t) => t === s || t.startsWith(`${s}-`) || s.startsWith(`${t}-`));
  if (!clashes(base)) return base;
  // ⚠ THE DISAMBIGUATED SLUG IS HELD TO THE SAME RULE. `<base>-<hash>` still
  // starts with `<base>-` when the base fits in 11 characters (a re-enrolled
  // "gpubox-llm" became "gpubox-llm-2dad"), and still starts with `<taken>-` when
  // the clash was the base extending a taken slug ("box" taken, "box-2" asked
  // for). Both are the ambiguity this function exists to prevent: the older row's
  // prefix matched first and every model on the new machine answered 400. A hash
  // IN FRONT of the base breaks both relations.
  const stem = base.slice(0, 11).replace(/-+$/, '');
  const candidates = [`${stem}-${hex.slice(0, 4)}`];
  for (let i = 0; i + 4 <= hex.length; i += 4) candidates.push(`${hex.slice(i, i + 4)}-${stem}`);
  return candidates.find((c) => !clashes(c)) || hex.slice(0, 16);
}

/** Control characters out, whitespace collapsed, bounded. Display text only. */
function cleanDisplay(s, cap = 60) {
  return String(s || '').replace(/[\x00-\x1f\x7f-\x9f]/g, ' ')
    .replace(/\s+/g, ' ').trim().slice(0, cap);
}

const MODEL_SLUG_RE = /^[a-z0-9][a-z0-9-]{1,29}$/;
const MAX_MODELS = 16;

/**
 * Whether this device can serve a local-model chat right now. The generate
 * sibling of canRun, with reasons in the same actionable style.
 */
function canServe(device, now, state = null) {
  if (!device) return { ok: false, reason: 'no enrolled machine serves this model any more. Choose another model' };
  const who = state ? machineDisplayName(state, device) : device.name;
  if (device.scope !== 'generate') return { ok: false, reason: `${who} is not enrolled to serve local models` };
  if (!isOnline(device, now)) return { ok: false, reason: `${who} has not checked in — the machine serving this model looks offline` };
  return { ok: true };
}

/**
 * The local rows of GET /v1/models. Computed per request from the in-memory
 * registry, no cache: there is no exec and no disk here, and `available` is
 * time-dependent, so any cache would lie.
 */
/**
 * The name a person knows the machine by: its claude row's name when the
 * machine has one ("OFFICE-PC"), the serving row's own name otherwise. The
 * `-llm` names are credential labels, not what anyone calls the box.
 */
function machineDisplayName(state, d) {
  // A claude row already wears the name a person knows.
  if (d.scope !== 'generate') return d.name;
  const machine = d.machine || deriveMachine(d);
  if (machine) {
    for (const s of Object.values((state && state.devices) || {})) {
      if (s !== d && s.scope !== 'generate' && (s.machine || deriveMachine(s)) === machine) return s.name;
    }
  }
  return d.name;
}

function localModelRows(state, now) {
  const rows = [];
  for (const [id, d] of Object.entries((state && state.devices) || {})) {
    if (d.scope !== 'generate' || !d.llmSlug || !Array.isArray(d.models)) continue;
    for (const m of d.models) {
      rows.push({
        id: `local-${d.llmSlug}-${m.slug}`,
        display: `${m.display} - ${machineDisplayName(state, d)}`,
        family: 'local',
        available: isOnline(d, now),
        host: id,
      });
    }
  }
  return rows;
}

function workItem({ id, chatId, prompt, mode, model, effort, resumeSessionId, roundId,
  resumedAfterLimit = false, now }) {
  return {
    id,
    chatId,
    prompt,
    // generate rides through: relabelling it as ask would be silent engine
    // substitution inside our own daemon. Anything else unknown coerces to ask.
    mode: (mode === 'act' || mode === 'generate') ? mode : 'ask',
    model: model || null,
    effort: effort || null,
    resumeSessionId: resumeSessionId || null,
    roundId: roundId || null,
    // This item is a RE-ISSUE of a turn a usage limit killed, not a new request.
    // The device shows it as such, and a device that has learned to de-duplicate
    // by prompt text has the one fact that tells it not to.
    resumedAfterLimit: !!resumedAfterLimit,
    issuedAt: now,
  };
}

module.exports = {
  SCOPES, MODE_NEEDS, FRESH_MS, FORGET_MS, WATCH_GRACE_MS, WATCH_REPEAT_MS,
  emptyState, validateRegistration, effectiveScope, scopeCovers,
  canRun, isOnline, noteSeen, pruneDevices, deviceView, workItem,
  setWatch, presenceChanges, watchText,
  slugify, mintLlmSlug, cleanDisplay, canServe, localModelRows,
  normalizeMachine, deriveMachine, machineDisplayName,
};
