# Server configuration

Where Huginn Server keeps its files, every setting the daemon reads, and how to change them. Run
the commands on this page as root on the server.

## Files and locations

| Path | What it is | On update |
|---|---|---|
| `/usr/local/src/huginn/` | The release the installer ran from. `.huginn-ref` names it. | Replaced |
| `/opt/huginn-appd/` | The daemon: `huginn-appd.js`, `lib/`, `hooks/`, `install-hooks.js`. | Replaced |
| `/etc/huginn-appd/token` | The access token (mode 0600). Root-equivalent; see [Security](../security.md). | Kept |
| `/etc/huginn-appd/fcm-service-account.json` | Optional Firebase service-account key for instant Android push. | Yours |
| `/var/lib/huginn-appd/` | The daemon's data (mode 0700). See the table below. | Kept |
| `/etc/systemd/system/huginn-appd.service` | The daemon's systemd unit. | Replaced |
| `/etc/systemd/system/huginn-appd.service.d/hardening.conf` | The daemon's sandbox (kernel protections). | Replaced |
| `/etc/systemd/system/huginn-appd.service.d/site.conf` | **Your settings.** Written once at install. | Never touched |
| `/usr/local/bin/` | Host tools: `cc`, `huginn-status`, `huginn-sessions`, `huginn-rounds`, `huginn-devices`, `huginn-headroom`, `huginn-archive`, `huginn-projects`, `huginn-claude-title`, `huginn-statusline`, `huginn-llm`, `huginn-ask`. | Replaced, except copies edited here and newer than the release (`HUGINN_FORCE=1` replaces those too) |
| `/usr/local/lib/huginn/` | The state table the host tools share. | Replaced |
| `/root/.tmux.conf` | tmux configuration. A different existing file is saved first: as `/root/.tmux.conf.pre-huginn`, or as the first free `.pre-huginn.1`, `.2`, ... once that exists. No backup is overwritten. | Replaced |
| `/root/.claude/settings.json` | Claude Code settings. The installer merges Huginn's hooks into `hooks`, sets `statusLine` to Huginn's status line (chaining the one that was there) and adds a few settings where they are absent; see [Claude Code settings](#claude-code-settings-the-installer-writes). Everything else is left alone. | Hooks and status line re-merged |
| `/run/huginn-claude-state/` | Per-session state written by the hooks, and each session's status-line record under `.status/` (memory only, cleared at boot). | |
| `/etc/huginn/persona.md` | Optional text appended to the system prompt of chats, rounds and `huginn -p`/`-y`. Read on every run; no restart needed. | Yours |

Inside `/var/lib/huginn-appd/`:

| Path | What it holds |
|---|---|
| `tls/cert.pem`, `tls/key.pem` | The daemon's self-signed certificate and key. |
| `uploads/` | Attachments from the apps. Images are kept; other files are pruned after `HUGINN_APPD_UPLOAD_KEEP_DAYS`. |
| `chats/` | Chat transcripts. |
| `accounts/` | Saved Claude logins, with their OAuth credentials. |
| `archive/` | Archived sessions and copies of their transcripts. |
| `archiving/` | While a session is being archived, a file with its name, so that its person is told at the next start if the daemon was stopped in the middle. |
| `rounds/`, `projects/`, `scratchpads/`, `session-meta/` | Rounds and their reports, projects, scratchpad pages, per-session notes. |
| `session-maps/` | What was counted of each long session, so that a restart does not read the transcripts again: tokens, turns, names of changed files, up to 400 characters of each message and answer, and the text of the turn that was still open. Files 0600 in a folder 0700. A session's file goes when its transcript is deleted: within a minute, or at the next start if the daemon was stopped. At most 256 MB. You can delete the folder while the daemon is stopped. |
| `headroom/` and `*.json` | Usage state, settings, registered devices and phones. |
| `buddy/` | The buddy: its state, what the family has made, and what it wrote in its diary more than 400 days ago, with a copy of each that is used when the file is damaged or gone (the state's is at most a day old). A damaged file is kept beside it as `*.kept-<ms>`. |
| `usage/` | The daemon's usage ledger, the weekly `ccusage` comparison and that job's tries this week. |
| `children.json` | While the daemon runs a long job (a chat or round run, the buddy's words, the weekly `ccusage`, a storage cleanup), the pid and start time of each one. A daemon that was killed outright cannot stop its jobs, so the next start stops the ones still running, and only a process that is still the one recorded. Gone when nothing runs. |

Back up `/var/lib/huginn-appd` and `/etc/huginn-appd` together, and protect the backup: it holds
the token, every saved login and words from your sessions (`chats/`, `archive/`, `session-maps/`).
A backup keeps them after you delete a transcript; to leave the maps out, add
`--exclude=session-maps` to `tar`. Without them the sessions are counted again.

## Claude Code settings the installer writes

`server/setup.sh` edits the sessions account's `~/.claude/settings.json` (root's by default) with
`jq`, parsing it first and leaving a file it cannot parse exactly as it was. Besides the `hooks`
entries, it writes:

| Key | Value | Why |
|---|---|---|
| `statusLine` | `{"type": "command", "command": "/usr/local/bin/huginn-statusline"}` | Claude Code runs `huginn-statusline` on every redraw with its status JSON. The script records it under `/run/huginn-claude-state/.status/<session>` for the daemon (the live context window, model, effort, fast mode, limits and cost on every session) and prints the status line. A status line that was configured before Huginn's is kept as the argument after `--` (`huginn-statusline -- '<your command>'`), run with the same JSON, and its output is what you see; with none, the line is `<model> · ctx N%`. `padding` is kept. Running setup again leaves a command that is already Huginn's alone. |
| `fastModePerSessionOptIn` | `true` | `/fast` in one session, from the keyboard or from an app, changes that session only. |
| `feedbackSurveyRate`, `feedbackDrafts`, `env.CLAUDE_CODE_DISABLE_FEEDBACK_SURVEY` | `0`, `"off"`, `"1"` | No feedback prompts in a session nobody is watching; in the apps they read as a question. |

The last four are written only where the key is absent: a value you set yourself is never changed,
and nothing is removed. `HUGINN_KEEP_CLAUDE_FEEDBACK=1` at install time skips the three feedback
keys. The daemon's own update path (`server/appd/install.sh`, through
`install-hooks.js --claude-defaults`) writes the same four, so a daemon-only update agrees with a
full install. `uninstall.sh` removes Huginn's status line and puts the previous one back, and leaves
the four settings in place. `fastMode` itself (fast mode for every new session and chat) is yours;
the apps set it through `PATCH /v1/settings/claude`.

## Change a setting

The daemon reads its settings from environment variables set in systemd drop-ins. Put yours in
`site.conf`: installs and updates replace the unit and `hardening.conf`, and never touch any other
drop-in.

1. Edit `/etc/systemd/system/huginn-appd.service.d/site.conf`. Each setting is one
   `Environment=` line under `[Service]`; quote the whole assignment when the value has spaces:

   ```ini
   [Service]
   Environment=HUGINN_APPD_WORKDIR=/root/projects
   Environment=HUGINN_APPD_TELEGRAM_SCRIPT=/root/bin/send-alert.sh
   Environment="HUGINN_APPD_EXTRA_TOOLS=mcp__memory mcp__github"
   ```

2. Reload systemd and restart the daemon:

   ```bash
   systemctl daemon-reload
   systemctl restart huginn-appd
   ```

   Restarting does not end sessions. A chat that was running when the daemon stopped is recorded
   as interrupted.

3. Check what the daemon sees, and that it can still list your sessions:

   ```bash
   systemctl show huginn-appd -p Environment
   PIN=$(openssl x509 -in /var/lib/huginn-appd/tls/cert.pem -pubkey -noout \
     | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | openssl enc -base64)
   curl -s -k --pinnedpubkey "sha256//$PIN" \
     -H @<(printf 'Authorization: Bearer %s\n' "$(cat /etc/huginn-appd/token)") https://127.0.0.1:8787/v1/sessions
   ```

   The pin keeps the token from reaching anything but the daemon (see
   [API](api.md#authentication)). If you set `HUGINN_APPD_TLS_CERT`, read that file instead.

   An empty session list while sessions are running means the daemon cannot see tmux, usually
   because a drop-in changed its sandbox (for example by adding `PrivateTmp=yes`).

### A stricter sandbox

`hardening.conf` keeps the daemon, and the chats and rounds it starts, from changing the kernel,
but leaves the file system writable, so an Act chat can do what a session can. To confine them
further, add a drop-in of your own, for example `huginn-appd.service.d/strict.conf`:

```ini
[Service]
ProtectSystem=strict
ReadWritePaths=/var/lib/huginn-appd /run /root /tmp
```

Act chats and rounds can then write only to the paths listed (add your working directory if it
is elsewhere; every listed path must exist, or systemd refuses to start the daemon). Sessions are
not affected: they run in their own unit, `huginn-tmux.service`.

## Daemon settings

| Variable | Default | What it does |
|---|---|---|
| `HUGINN_APPD_PORT` | `8787` | Listen port, for HTTPS and loopback HTTP alike. |
| `HUGINN_APPD_BIND` | `0.0.0.0` | Listen address. `0.0.0.0` (every interface) keeps loopback reachable. A single other address does not, and the host tools and the install check talk to `127.0.0.1`; restrict access with a firewall instead. |
| `HUGINN_APPD_DATA` | `/var/lib/huginn-appd` | Data directory. |
| `HUGINN_APPD_CYCLE_ON_DEPLOY` | `1` | After the runtime generation changes (a deploy, `claude update`, a hooks or MCP change), restart stale, idle, unattached sessions one at a time so they pick up the new runtime (`runtime.stale` on the session rows; `POST /v1/sessions/<name>/restart` for one by hand). `0` leaves every session as it is until asked. |
| `HUGINN_APPD_TOKEN_FILE` | `/etc/huginn-appd/token` | The access token file. Read once at startup; at least 32 characters, or the daemon refuses to start. |
| `HUGINN_APPD_PLAINTEXT` | `local` | Who may use plain HTTP. `local`: the server itself only; everyone else gets `426` and must use HTTPS. `any`: everyone, which sends the token across the network unencrypted. Leave it at `local`. |
| `HUGINN_APPD_TLS_CERT`, `HUGINN_APPD_TLS_KEY` | unset | Your own certificate and key, instead of the self-signed pair. Set both or neither. See [Use your own certificate](#use-your-own-certificate). |
| `HUGINN_APPD_WORKDIR` | root's home directory | Where chats run. Claude Code loads project settings and skills from here. The installer sets it from `HUGINN_WORKDIR`. |
| `HUGINN_APPD_PROJECTS_DIR` | `/root/projects` | Where a project with no folder of its own is created (`<dir>/<name>`). Trust this folder in Claude Code once and every project under it is trusted. |
| `HUGINN_APPD_SOFT_END_PHRASE` | `Finish outstanding items, commit your work, and prepare to end the session.` | What a soft end types into the session. |
| `HUGINN_APPD_SOFT_END_AUTO` | on | After a soft end, end the session once it settles. `0`: type the phrase only. |
| `HUGINN_APPD_UPLOAD_KEEP_DAYS` | `7` | Days to keep uploads that are not images. Images are never pruned; chat history shows them. |
| `HUGINN_USAGE_CCUSAGE` | on for the installed daemon only (data folder `/var/lib/huginn-appd`, compared as resolved paths); off for any other `HUGINN_APPD_DATA` | Once a week (Sunday from 05:00 host time) run `ccusage` at the lowest CPU and I/O priority and keep its totals beside the daemon's own usage ledger for comparison (`usage/ccusage-<date>.json`, `correlation` on `/v1/usage`). `1`: run it anywhere. `0`: never run it. It reads the daemon's own Claude folder, and only one run happens on a machine at a time (a host-wide `flock` on `huginn-ccusage.lock` in the temp folder). A run that fails, passes its 20-minute limit or is cut off by a restart is stopped whole, with every process it started, and tried once more two hours later: at most two tries a Sunday, kept in `usage/correlation-attempts.json` so a restart does not reset them. A run that finds another one holding the lock is not a try and is retried on the next ten-minute tick. The Usage figures themselves never depend on it. |
| `HUGINN_TMUX_MEMORY_MAX` | RAM minus a reserve | The memory cap on the `huginn-tmux` unit the daemon starts for the tmux server, which also always gets `OOMPolicy=continue`, so one out-of-memory kill never ends every session. By default the cap is total memory minus a reserve of 15% of it (at least 1 GiB, at most 8 GiB), given to systemd in whole MiB: about 40.8 GiB on a 48 GiB box, 6.8 GiB on 8 GiB, 3 GiB on 4 GiB, and no cap on 1 GiB. Set a size (`43G`), not a percentage: inside an LXC container systemd reads `90%` against the host's RAM. `off`: no cap. It applies when the server is started. |
| `HUGINN_CCUSAGE_MEMORY_MAX` | the smaller of 6 GiB and 20% of RAM | On a systemd host the weekly `ccusage` run (`HUGINN_USAGE_CCUSAGE`) gets its own memory-capped scope, so a huge transcript folder makes the kernel stop that run at the cap, not something else on the box. The log then says `ccusage needed more than <size>` and the next tick tries again. A plain size such as `4G` or `2048M`; `off` or `0`: no cap. Anything else is refused with one log line and the run goes without a cap. |
| `HUGINN_APPD_EXTRA_TOOLS` | unset | Extra Claude Code tools for every chat and round, in both ask and act mode, and for `huginn -p`/`-y`. Space-separated, for example an MCP server's tools: `mcp__memory`. |
| `HUGINN_APPD_PERSONA_FILE` | `/etc/huginn/persona.md` | Text appended to the system prompt of chats, rounds and `huginn -p`/`-y`. No file, no persona. |
| `HUGINN_APPD_TELEGRAM_SCRIPT` | unset | Optional alert relay. The daemon runs `bash <script> --message <text> --source huginn-app`; the script delivers the text wherever you like and exits 0. |
| `HUGINN_FCM_KEY` | `/etc/huginn-appd/fcm-service-account.json` | Firebase service-account key for instant Android push. Works only with an app built against the same Firebase project. |
| `HUGINN_APPD_FIREWALL` | `generic` | How the hosted Apps page writes the firewall rules it suggests: `generic`, or `proxmox` for Proxmox VE guest-firewall syntax. |
| `HUGINN_APPD_FIREWALL_HOST`, `HUGINN_APPD_FIREWALL_FILE` | placeholders | With `proxmox`: the hypervisor and the firewall file the suggested rules name. |
| `HUGINN_API_KEY_FILE` | unset | Optional. A file holding an Anthropic API key; suggested replies are then generated through the API instead of from your Claude plan's usage. The [buddy](api.md#buddy) uses it only when its own settings say so. |
| `HUGINN_API_KEY_VAR` | unset | With `HUGINN_API_KEY_FILE`: read the key from this `NAME=value` line of an environment file instead of the whole file. |
| `HUGINN_API_MONTHLY_USD` | `5` | The most the API key may spend in a month, in dollars: `5`, `$5`, `2.50 USD` or `2,50`. A request that could go past it is not sent. Then suggested replies go back to your Claude plan, and a buddy that uses the key says nothing until the next month. `0`: nothing is sent. What cannot be read as an amount counts as `5`, and the log says so. |
| `HUGINN_BUDDY` | on | The server's [buddy](api.md#buddy). `0`: none, and its routes answer `404`. Once somebody looks for the town of its garden, or has set one, the server asks `geocoding-api.open-meteo.com` for towns of that name and `api.open-meteo.com` for the weather there. They are told that name, and where the town is to a tenth of a degree. |
| `HUGINN_CLAUDE_BIN` | `/usr/lib/node_modules/@anthropic-ai/claude-code/bin/claude.exe` | The Claude Code binary the model list is read from. Set it when Claude Code is installed somewhere other than npm's global directory. |
| `HUGINN_APPD_ARCHIVE_CAP` | 32 MiB | The largest transcript copy kept with an archived session, in bytes. |
| `HUGINN_APPD_STARTUP_GRACE_MS` | `60000` | How long messages to a new session wait for Claude Code's prompt to appear. Raise it on a slow server. Messages to a session that is brought back on its conversation wait 3 to 10 minutes for the prompt, by the length of the conversation. |

Do not set `ANTHROPIC_API_KEY` in a drop-in to feed the suggested-replies key: every Claude Code
process the daemon starts would inherit it and bill the API instead of your subscription. Use
`HUGINN_API_KEY_FILE`.

### Do not set

These exist for the daemon's test suite. Some redirect requests that carry your Claude
credentials, so never copy them into a production drop-in. The URL overrides are accepted
only for `https:` or loopback addresses, and the daemon logs a line at startup when one is in
force.

| Variable | Why it exists |
|---|---|
| `HUGINN_APPD_USAGE_URL`, `HUGINN_APPD_OAUTH_ACCOUNT_URL`, `HUGINN_APPD_OAUTH_TOKEN_URL` | Stub endpoints for plan usage, account identity and token refresh. They receive your access or refresh token. |
| `HUGINN_API_BASE` | Stub endpoint for the API key above. |
| `HUGINN_BUDDY_CLAUDE`, `HUGINN_BUDDY_TICK_MS`, `HUGINN_BUDDY_PRESSURE` | A stand-in for the `claude` the buddy speaks through, how often it looks around, and a folder of pressure files (`cpu.pressure`, `io.pressure`, `memory.pressure`) that says how busy the server is. |
| `HUGINN_BUDDY_TOWNS_URL`, `HUGINN_BUDDY_WEATHER_URL` | Stand-ins for the two addresses of Open-Meteo that the buddy's town and its weather come from. |
| `HUGINN_APPD_CLAUDE_DIR`, `HUGINN_CLAUDE_SETTINGS` | Move Claude Code's configuration directory and settings file away from the live ones. |
| `HUGINN_APPD_STATE_DIR`, `HUGINN_APPD_TMUX_SOCKET`, `HUGINN_APPD_CLAUDE_SCRATCH`, `HUGINN_HEADROOM_DIR` | Point the daemon at scratch state, a private tmux server, or a headroom directory the installed hooks do not watch. |
| `HUGINN_APPD_SYSTEMCTL` | A stand-in `systemctl` the daemon asks whether `huginn-tmux.service` has a main process. With a private tmux server it otherwise asks nobody, because the real one answers for the live unit, and a pid in that answer is sent `SIGUSR1`. |
| `HUGINN_APPD_PLAN_TTL_MS`, `HUGINN_APPD_NATIVE_GRACE_MS`, `HUGINN_APPD_CONSENT_GRACE_MS`, `HUGINN_APPD_PICKER_WAIT_MS`, `HUGINN_APPD_PICKER_LATE_MS`, `HUGINN_APPD_MIDS_SURE_MS`, `HUGINN_APPD_RUNTIME_RECHECK_MS`, `HUGINN_APPD_CYCLE_GAP_MS`, `HUGINN_APPD_RESTART_RETRY_MS`, `HUGINN_APPD_QUIT_WAIT_MS`, `HUGINN_APPD_EXIT_DIALOG_HOLD_MS`, `HUGINN_APPD_SWEEP_BACKOFF_MS`, `HUGINN_APPD_SWEEP_QUEUE_WAIT_MS`, `HUGINN_APPD_SWEEP_SUMMARY_MS`, `HUGINN_APPD_PRESSURE_FILE`, `HUGINN_APPD_DASHBOARD_CAP_MS`, `HUGINN_APPD_PROJECT_COUNT_KEEP_MS`, `HUGINN_APPD_LEASE_MS`, `HUGINN_APPD_LIVE_KEYS_WINDOW_MS`, `HUGINN_APPD_ROUNDS_TICK_MS`, `HUGINN_APPD_ROUND_WRAPUP_S`, `HUGINN_APPD_IMAGE_SERVE_MAX`, `HUGINN_APPD_OAUTH_LOCK_*`, `HUGINN_APPD_RECONCILE_MS`, `HUGINN_APPD_ADDRESS_RETRY_MS`, `HUGINN_APPD_ABSENT_CONFIRM_MS`, `HUGINN_APPD_USAGE_TICK_MS`, `HUGINN_APPD_USAGE_CCUSAGE_TIMEOUT_MS`, `HUGINN_APPD_CLEANUP_TIMEOUT_MS`, `HUGINN_APPD_GO_ON_LOOK_MS`, `HUGINN_APPD_GO_ON_GAP_MS`, `HUGINN_APPD_RESUME_LOOK_MS`, `HUGINN_APPD_RESUME_CAP_MS`, `HUGINN_APPD_RESTORE_IO_CHECK_MS`, `HUGINN_APPD_RESTORE_IO_WAIT_MS`, `HUGINN_APPD_RESTORE_IO_TOTAL_MS`, `HUGINN_APPD_RESTORE_REST_MS`, `HUGINN_APPD_USAGE_FIRST_MS`, `HUGINN_APPD_USAGE_WEEK_SAVE_MS`, `HUGINN_CLEANUP_CALM_CHECK_MS` | Shorten timers and limits so tests run in seconds. |
| `HUGINN_APPD_IO_PRESSURE_FILE`, `HUGINN_APPD_RESTORE_IO_MAX` | A stand-in for `/sys/fs/cgroup/io.pressure`, and the share of the last ten seconds (40 %) above which a restore waits for the disks. |
| `HUGINN_APPD_USAGE_CLOCK_OFFSET_MS`, `HUGINN_APPD_CCUSAGE_LOCK_FILE` | Move the weekly `ccusage` job's clock (by at most 14 days) so a test can put it on a Sunday morning, and give a test's stub `ccusage` a lock of its own, so a test never holds or waits on the host's. |

The headroom gate hook has its own settings (`HUGINN_HEADROOM_DIR`, `HUGINN_GATE_TIMEOUT`,
`HUGINN_GATE_POLL`, `HUGINN_GATE_STALE_S`). It runs inside Claude Code, not inside the daemon, so a
drop-in cannot set them.

## Use your own certificate

By default the daemon serves a self-signed certificate it created on first start. Clients pin it
through a proof bound to the token (see [Security](../security.md)), so they need no certificate
authority either way. A certificate from your own authority is useful when other tools, such as
your own scripts, should trust the daemon without pinning.

1. Put the certificate (leaf first, then any intermediates) and its private key where root can
   read them, for example `/etc/huginn-appd/tls/`.
2. Name both in `site.conf`:

   ```ini
   [Service]
   Environment=HUGINN_APPD_TLS_CERT=/etc/huginn-appd/tls/fullchain.pem
   Environment=HUGINN_APPD_TLS_KEY=/etc/huginn-appd/tls/privkey.pem
   ```

3. Reload and restart (see [Change a setting](#change-a-setting)).

The daemon checks at startup that both files exist and that the key belongs to the certificate,
and refuses to start otherwise; the reason is in its log. It reads the files only at startup, so
restart it after each renewal. Clients notice the new certificate and prove it again with the
token on their own.

The certificate's host name does not matter to Huginn clients. Do not put a reverse proxy that
terminates TLS in front of the daemon: clients pin the certificate the daemon itself serves, and
refuse the proxy's.

**Replace the self-signed certificate:** delete `/var/lib/huginn-appd/tls/cert.pem` and
`key.pem`, then restart the daemon. It creates a new pair, and clients prove it on their own.

## Logs

The daemon logs to the systemd journal. Its own lines carry the identifier `huginn-appd`:

```bash
journalctl -u huginn-appd -t huginn-appd -f        # the daemon only, following
journalctl -u huginn-appd -n 200                   # everything filed under the unit
```

The second form can also include syslog output from programs in sessions, when their tmux server
runs inside the daemon's service rather than in `huginn-tmux.service`; the daemon notes this once
in its own log.

Each request is logged as method, path, status and duration, for example
`GET /v1/ping 200 2ms`. To see refused tokens:

```bash
journalctl -u huginn-appd -t huginn-appd | grep ' 401 '
```

## The tmux service

Sessions live in one tmux server, shared by every client and by `cc` over SSH. When the daemon has
to create a session and no tmux server is running, it starts one as a transient systemd service,
`huginn-tmux.service`, so that:

- sessions keep running when the daemon restarts or updates;
- sessions started from the apps run outside the daemon's sandbox, with the same access as
  sessions started over SSH.

A tmux server that is already running is left where it is; for example one started by `cc` over
SSH stays in that login.

```bash
systemctl status huginn-tmux      # is the daemon-started tmux server running
tmux ls                           # the sessions in it
```

`systemctl stop huginn-tmux` ends every session in it. The server uninstaller stops it only when
no session is running.

The unit is also how the daemon tells "no sessions" from "could not tell". The session list is
empty only when tmux reports no server and `huginn-tmux.service` has no main process. If the unit
still has one, the socket was removed under a running server, and the daemon sends that process
`SIGUSR1`, which makes tmux recreate its socket. If systemd cannot be asked, the list is unknown
(`503`) until it answers: no project member, project or restore entry is written off, a session
route answers `503` rather than `404`, and a new session is refused rather than started on a
second tmux server. Each of these is one `tmux: …` line in the log, written when the answer
changes.

## See also

- [Install the server](../install/server.md): install options, updating and uninstalling.
- [Networking](../install/networking.md): ports, addresses and firewalls.
- [Security](../security.md): what the token and the sandbox protect, and a hardening checklist.
- [HTTP API](api.md): the routes the daemon serves.
