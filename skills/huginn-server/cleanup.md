# Server storage: the cleanup report, and what you may propose

Huginn keeps this server's disk in check without spending tokens: a timer (`huginn-cleanup.timer`,
04:30) runs `huginn-cleanup run`, which applies a few safe rules and writes a report. Everything
else is only LISTED, for the person to approve in the apps (Settings, Server storage) or here.
You are asked in when somebody taps "Review with Claude" or asks what fills the disk.

## Read the report

```
huginn-cleanup list --json      # the items listed for approval, with ids, sizes, ages, reasons
huginn-cleanup scan --json      # a fresh look (read-only; can take minutes on a slow disk)
```

The full report is `<DATA_DIR>/cleanup/report.json` (`/var/lib/huginn-appd/cleanup/` by default):
disk use, what the safe rules freed (`auto`), the `items`, the transcripts totals by age, and
`errors` (a scan that ran out of time says so there). Sizes are bytes on disk.

## What the safe rules already do (automatic, nothing to propose)

- scratch folders of ended Claude Code sessions (`/tmp/claude-<uid>/...`) untouched for 7 days;
- Claude Code's debug logs and shell snapshots older than 14 days;
- the daemon's own old non-image uploads and sent files;
- tool caches over their cap, only through the tool's own command (`go clean -cache`,
  `npm cache clean --force`, `pip cache purge`, `apt-get clean`) and old Gradle daemon logs;
- rotated logs older than 30 days, and the journal past 2 GB (`journalctl --vacuum-size`).

A host with `HUGINN_CLEANUP=off` in huginn-appd's environment gets the report and no automatic
deletions; the person can also switch the rules off in the apps.

## What you may propose

Only items in the report, by id, each with its size and the report's own reason:
`transcripts` (one per project folder, ended sessions only), `worktree` (clean and merged, removed
with `git worktree remove`), `big_file` (1 GB or more, untouched for a week), `cache` (Gradle,
`~/.cache/*`), `docker` (unused images, `docker image prune -f`), `coredump`, `archive` (an
archived session; deleting it means it can never be revived). Group them, total them, and say
which you would keep and why. Proposing is all you do unprompted.

## Deleting

- The person approves in the apps, or tells you in this session to delete specific items. Only
  then run `huginn-cleanup delete <id>...` with those ids. Never `rm`, never `find -delete`,
  never a path the report does not list. Each id is checked again before anything goes; report
  each result as it came back (freed, or refused and why).
- An `archive` item is deleted only through the apps (the daemon's archive code keeps the
  archive list consistent); `huginn-cleanup delete` refuses it on purpose.
- Transcripts: never without the person. `huginn-cleanup transcripts --older-than <days>
  --compress` gzips them beside themselves (`<id>.jsonl.gz`; Huginn puts one back on its own
  before resuming it, or `huginn-cleanup restore <file.jsonl.gz>`); `--delete` removes them for
  good. Prefer compress when they are worth keeping; live sessions are always skipped, and so is
  every conversation that a chat, a round's run, a project or an archived session still needs.
  When it says that a record cannot be read, nothing was touched: do what the sentence says (a
  chat like that is in the app's list as "Damaged chat"), after asking the person, and do not work
  around it. Claude Code also deletes its own transcripts after `cleanupPeriodDays` (in
  `~/.claude/settings.json`), those of chats included.

## Never deleted, whatever is asked

The cleanup refuses, on the real path after links: anything holding credentials (keys, tokens,
`.ssh`, `.gnupg`, `.aws` and the like); system folders (`/etc`, `/usr`, `/boot`, `/bin`, `/sbin`,
`/lib*`, `/proc`, `/sys`, `/dev`, `/run`, `/var/lib` except crash dumps); the daemon's own state;
Claude Code's settings, state and project memory; a live session's transcript or working folder;
a conversation that a chat, a round's run, a project or an archived session still needs;
a git tree with uncommitted changes; anything outside the home, `/tmp`, `/var/tmp`, `/var/log`
and the crash-dump folder; and anything on the person's own keep list,
`<DATA_DIR>/cleanup/keep` (one path per line). Do not try to work around a refusal; say it.
