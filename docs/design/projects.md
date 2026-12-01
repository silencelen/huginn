# Projects

**Status:** Implemented in appd 3.4.0 onwards; the roster change in the release after 3.16.4.

**Summary:** A project is a durable cluster of Claude Code sessions with roles: a lead that sizes
the work, members the owner approves, and a dashboard that sums what they spent. The daemon
contributes names, personas, the membership record and the view; it routes no messages between
the sessions, which talk over Claude Code's own peer layer. The reasoning behind the record, the
two name grammars, the manifest contract and its tag is kept in the header comments of
`server/appd/lib/projects.js`; this record holds what is not obvious from the code.

## The lead proposes, the owner approves

The lead is briefed and answers with a fenced `huginn-project` block carrying a tag minted for
that project and present only in the lead's system prompt. The daemon reads the lead's own
transcript (never a member's), parses the last tagged block, and the owner approves it in the app
(`POST /v1/projects/<id>/spawn`). A block without the tag is reported as untagged and never acted
on: a session reads logs, pages and other people's files all day, and a planted block would
otherwise be a way to spawn twelve sessions with attacker-written first prompts.

## Changing a running roster

Until the roster change shipped, the reader stopped at the first spawn: a block the lead wrote
after its members were running went nowhere, and an owner who needed more sub-sessions ran a
second project beside the first. The owner's decision (2026-11-02) was to let the lead propose
changes to a live project and to let the owner edit members directly, with one rule: a member
leaving a project is asked to wrap up, never killed.

**D1. The same block is the proposal.** The lead gets no new tool. A tagged block written after
the spawn is read as the roster the lead wants now; the daemon diffs it against the members that
are running (`manifestDiff`): a role nobody holds is *added*, a running role the block does not
name is *removed*, a running role whose `firstPrompt` changed is *re-roled*. The contract text
tells the lead so, including that it must list every role it wants to keep. A moved `cwd`,
`model` or `effort` on a running role is not a change: a live session cannot take it without a
restart, and restarting a session the owner can see would be the surprise this avoids.

**D2. A change is a field, not a status.** The project stays `active` and carries
`pendingChange` (`{rev, summary, added, removed, changed, problem, receivedAt}`); the clients
draw it as a card with Approve and Decline. Making it a status would have meant `active ->
proposed`, which the state machine forbids for a good reason: a recap must never read as a
second cluster.

**D3. "New" is judged against what was last read, the diff against what is running.** The
reader remembers the last block it considered (`manifest.seen`); a block that matches it, a
declined block still sitting in the transcript tail, and a block already applied do not come back
as cards. The diff itself is always against the live members, because the owner may have added or
removed members directly since the lead last wrote.

**D4. Approve carries the rev and the content token.** `POST .../approve-change {rev, token}` refuses
a rev that is not the change on offer, for the spawn route's reason: a notification that sat on a lock
screen while the lead revised again must not approve the revision the owner never saw. The rev alone
cannot do that — it is `manifest.rev + 1` for every proposal until one is applied, so two blocks
written in a row share it. `token` is a digest (the whole sha256, 64 hex) of the canonical `{added, removed,
changed, summary}`, computed at detection and again by the route from the change it is about to
apply; a mismatch is `409` with the current project, and the push's fingerprint carries it so a
rewritten block is a new card. `decline-change` takes the token optionally and refuses a stale one
the same way. Applying re-roles first (a
typed line), then spawns the additions exactly as the first spawn does (same loop), then asks the
removed members to wrap up through the soft-end path, dialog check and send queue included. A
member asked to wrap up stays in the record with `endedAt` set until its session is gone.

**D5. The owner's direct edits go through the token, never through the reader.** `POST
.../members {role, description, spawn: true}` creates a member (validated by the manifest parser,
so nothing the lead could not have proposed can be typed into existence); `PATCH .../members/<role>
{description}` re-roles; `DELETE .../members/<role>?end=1` soft-ends. The role word cannot be
renamed while the session runs: it is the tmux name and the `--name` peer address every other
member holds, fixed at launch. Without `end`, the delete remains the record-only drop that adopted
sessions rely on, so no existing client starts ending sessions it only meant to drop.

**Rejected:** a hard end for a member (`end=now`): the only route that kills project sessions is
the project's own delete, and it says so in its name. A separate "propose change" tool for the
lead: the block the lead already knows is enough, and a second grammar is a second thing to tag.

## What a team costs to run

The owner's decision (2026-11-15) was to make the feature cheap to run, after one host's usage
showed that splitting a project into role sessions multiplied its spend. What was measured there:
spend follows context size, because every request re-reads the whole context (reading cached
context was over half of price-weighted spend), and team sessions rode the 1M window to about
967k, averaging 440k to 520k per request. About half of all spend was turns started by a message
from another session and almost none by a person. The busiest lead averaged five requests per
message it received, relayed items between members, ran an hourly heartbeat that mostly found
nothing, and its members slept and re-checked in loops.

The work is in three steps; this section records the first.

**E1. A context ceiling on every project session.** Every launch passes `--autocompact <tokens>`:
the session's own `context`, else the project's `contextWindow`, default 400k. Replaying three
weeks of that host's team sessions with a 400k compaction point removed about 30% of all spend,
and recovery after a compaction was observed to be quick. Measured on Claude Code 2.1.322 before
choosing the mechanism:

- The flag reaches the session's subagents. With `--autocompact 100k` a subagent compacted three
  times at 67k to 76k (debug log: `effectiveWindow=80000 thresholdSource=settings`); without it
  the same subagent grew to 192k and never compacted.
- A `--resume` does not keep it (back to the full window), so the restore path passes it every
  time, as it does effort.
- `/context` reports `used/<ceiling>`, but the status-line JSON keeps the model's window and a
  percentage of it. The daemon records the ceiling each session was launched with
  (`contextCeiling`) and divides by it (`statuslineLib.effectiveContext`, `windowSource: "ceiling"`), so the apps' figure is a
  share of the ceiling. A reading already past the recorded ceiling cannot be running under it
  (the process was started another way), so the next source decides, as for a settings window.
- The flag accepts 100k to 1M; outside that `claude` exits at launch, so the daemon validates the
  value. It is passed only on 2.1.304 or later.

`CLAUDE_CODE_AUTO_COMPACT_WINDOW` would also work but beats every other setting, so the owner
could not move one session's window from inside it. `CLAUDE_AUTOCOMPACT_PCT_OVERRIDE` leaves
`/context` reading against 1M. An interactive `/autocompact` saves to user settings and so moves
every session on that model on the host.

A project written before the ceiling existed has no `contextWindow` and reads `null`: its sessions
are restored, relaunched and reopened as they were until the owner sets one, because the restart a
ceiling needs is the owner's call. Every path that launches a project session passes the ceiling
the same way: the lead at create, every spawn (an approved manifest or roster change, the owner's
direct add), and every relaunch through the one restore loop (a reboot, a lost tmux server, `POST
/v1/sessions/restore`, a reopen) or the runtime restart. An adopted member, which appd never
launched, has no persona or name of appd's to come back with: the restore loop brings it back on the
plain `claude --resume <id>` with the flag added, and the runtime restart replays its own command
line. Each writes `contextCeiling` once its launch has happened, so a restart held at its safe point
leaves the figure on the running process's ceiling; a reopen answers with the record after that write.

**E2. A working agreement in both personas.** The personas explained how messaging works and
never what it costs. Both now say that a message starts a full turn in the receiver, and set out
the rules: one complete message per finished task or blocker, results in a file, verify once,
probes in the same command as the work, one blocking wait with a timeout, a fresh subagent per
task. The lead is told not to schedule heartbeats because a member's idle notice is the signal. A
peer message cannot be queued or intercepted (it does not pass through appd), so these words are
the lever. The safety paragraphs are unchanged.

**E3. Members know their peers.** A member was told only the lead's name, so every hand-off went
through the lead. A member's persona now lists its peers, and a roster change types every running
member one `[Huginn]` line with the new list, marked as information that needs no reply. Each peer
is named by the address it answers to: `<slug>/<role>` for a member appd spawned, and for an
adopted one the name Claude Code registered for it (`claudeName`), with its role beside it — a
composed `<slug>/<role>` would name nobody, or a dropped holder of the role still running under it.
An adopted session with no registered name is recorded under that `<slug>/<role>` as a label, so the
adopt route records which one it wrote (`claudeNameNative`) and an adopted member is listed only
when its name came from the registry; a label, and an adopted row from before that field, leave the
member out. Only names and role words travel, never text the lead wrote: a role is a grammar-checked word, a
recorded name is echoed only when it is a plain name (the session-name alphabet, at most one slash)
and its peer is left out otherwise, and a lead's prompt lifted into a persona would get
system-prompt standing. The rule that a peer cannot grant permissions is unchanged on every path.

**E4. The contract asks for a small team.** The manifest contract says what each session costs,
and asks the lead to split only where work runs in parallel or needs isolation, to choose the
cheapest model that fits, and to leave effort null unless the role needs more.

**E5. Compact before a re-role.** A member given a new task carried its whole old one into every
request of the new one. When its context is 100k tokens or more, appd types `/compact` first,
then a queue job waits for the `compact_boundary` record in its transcript (three minutes at
most), then the task. A compaction that cannot be confirmed does not cost the member its task.

**Rejected:** holding or batching `SendMessage` traffic in the daemon: it never passes through
appd, and it must not (see the module header). Step 2 adds a channel the daemon does carry.

**E6. Reports, carried by the daemon.** A member files a result that the lead need not act on this
minute with the `report` tool of huginn's MCP server. The daemon keeps it with the project
(`<data>/projects/reports/<id>.jsonl`, one report per line so a corrupt line costs only itself,
the newest 300) and types the lead one digest when the lead
is next idle and the oldest item has waited 20 seconds, so members finishing together cost the lead
one turn. An urgent report is queued at once. `SendMessage` stays for "act now". The MCP server
learns its session the way `start_session` does (the pane's `#S`) and reaches the daemon through a
spool under the state directory, so it needs neither the API token nor the data directory. The
spool path is only a claim, so a request counts only while the process it names holds it open and
runs inside a pane of the session the path names; nothing in the spool is followed as a link or
read past 16 KiB. The daemon decides who may file (a member of a running project, not its lead, not
winding down, not lost with its tmux server) and who may read (the lead). Report text is a peer's:
the digest frames it with the peer disclaimer, shows its square brackets as parentheses so it can
neither close the frame nor pass for a `[Huginn]` line, and keeps the daemon's own lines outside
that frame. A report is stamped delivered only once the digest's send has landed, so a restart or
a failed send loses nothing, and a lead lost with its server, or being restored, is typed nothing
until it runs again. A digest is put back for another try only when the send queue's settle proves
nothing was typed (dropped before typing, the session gone, refused before typing, tmux refusing the
paste with a reason); every other failure may have typed it (`submitted: false`, the Enter after a
paste failing, a dialog that held it after the paste read off the queue's own entry, a tmux call
that timed out but may still run; the queue itself is unchanged) and it is never typed again: its
reports count as delivered but unconfirmed, stay UNREAD — the lead's plain pull hands them over,
oldest first, 50 at a time — and the next digest opens with a line that this one may not have
arrived and that `reports` lists what the lead has not read yet. Typing it twice was the worse
failure: a lead acts on what it reads. The waiting notices are kept beside the store
(`<id>.notices.json`), so a restart keeps them too; a "quiet" line's "N min" is counted when the
digest goes, while a "stalled" or "waiting" line is looked at again then (left out once the member
wrote again or the question was answered, else counted to that look). The store's files are read
without following a link, waiting on a FIFO or reading past 4 MiB, and a notices file of no
project is skipped. Nor is one WRITTEN past 4 MiB: a report's text and path are made well-formed when
it is accepted (a lone surrogate would cost six bytes in JSON), the oldest reports the lead has read
make room first, and a report that does not fit beside the unread ones is refused, saying why. A
store that cannot be read (too big, every line corrupt, not a plain file) is never taken for an
empty one: nothing is filed over it, it is said once, and it is kept. `peerMessageFrame` is still used, by the owner's relay route.

**E7. A watch instead of a heartbeat.** The reconcile pass looks at each running member and adds a
notice to the lead's next digest when a member finished a turn 10 minutes ago and has neither
reported nor called `SendMessage` since that work began, has been working 30 minutes with nothing
new in its transcript, has waited 15 minutes on a question for the owner, or is gone. Each episode
is said once. What the watch first sees, after a daemon restart, a reopen or a restore, is not
news, because it speaks only of runs it saw (a member this daemon spawned is seen from its spawn).
A member lost with its tmux server is not gone and never quiet: once the daemon knows how it comes
back, the lead is told that once per loss (being brought back, or waiting for the owner's restore),
and a line that is no longer true when the digest goes is left out; a line about its last turn is
dropped at the loss itself, since lead and member may come back in either order. "Since that work
began" counts from the last look that saw the member not running: the watch looks once a minute,
and a report or message made before the look that first sees the run is that run's. A transcript
that became another file between two looks (`/clear`, a relaunch in place) or shrank is a first
sight again, never read from an offset taken in the old one. A digest of notices alone goes
at most once per 15 minutes. The lead's persona now says plainly that it never needs to poll
members or keep a heartbeat.

**E8. What each member costs, and a soft budget.** The dashboard now counts, per member, distinct
requests, context per request (what spend follows, since every request re-reads it), messages
received (a `<cross-session-message>` enqueue) and sent (a `SendMessage` call), reports, compactions,
and the member's share of the estimated spend (unrounded; the apps round it, and the shares never pass the whole). A
project may carry `budget: {weeklyUsd}` in that same estimated unit, at API prices (the owner
decided the unit, and that there is no default). The owner asked for a soft budget, so reaching
50%, 80% or 100% tells the lead (a line in its next digest) and the owner (a `project_budget` push
with no buttons) once a week each, and never stops or slows anything. The week is measured from a
ledger beside the project (`<data>/projects/budget/<id>.json`) rather than as a difference of
totals, because a project's total falls when a member leaves the record. It is kept per
conversation, so a loss and a restore, a re-role or a reopen is one entry, never two. It keeps
tokens, not dollars (fix round 1): how far each transcript was read and this week's tokens by model,
each record filed by its timestamp, so a look reads only new bytes however many members there are,
history and a gap with no look never land in this week, and the week is priced when it is read at
the prices in force. Fix round 2 made that hold at the edges: the tokens are kept by model and UTC
day, and each day takes the rate era the table in force gives it (as the dashboard prices), never
an era decided when the record was read; a record past the week's end, read while the week ended
under a look, is kept for its own week; a file not seen for a look (gzipped and restored by the
storage cleanup) keeps its place; the ledger never grows past what is read back, and the
dashboard says when its figure is stale or some use has no price. Fix round 3: an error holds back
only the file or folder it struck (the agents' listing, a stat, an open, a read partway), which
keeps its place while the rest of the conversation is read and counted, and the dashboard says the
figure may be incomplete until a look reads it whole (round 2 held the whole conversation back, so
an agents' folder that never lists kept its readable transcript out for good, unsaid); a record
stamped more than a day past the look's clock is counted as of the look, and no floor is set past
the look's time; a ledger that cannot be read is called stale, not "not measured yet". Thresholds are judged against the figure in force: a new figure arms again
what the spend has not reached under it. The looks run after the reconcile pass, apart from it, one sweep at a
time; the ledger, with what was said, is written before anything is said, so a restart says nothing
twice. On a subscription the unit measures how heavy the work is, not a bill.

### Known limits (3.25.0)

- A member adopted before 3.25.0 from a session with no name of its own, and given a new role since,
  is named to its peers by its role label, which may be the address of a dropped holder still running.
  Nothing on the record tells such a row apart; adopting after 3.25.0 records it.
- A report store holds the newest 300 reports; when all 300 are still unread, the oldest waiting one
  makes room. A stamp kept in memory after a failed save is lost on a restart, so those reports may go
  once more.
- The budget's ledger follows a transcript by inode, size and a fingerprint of every record read. A
  different file written at the same path that reuses the inode and is at least as long would be read
  on from the old place. Transcripts are per conversation and only appended to, and a restore from the
  cleanup's archive writes back the same bytes, so this does not arise from huginn's own handling.
