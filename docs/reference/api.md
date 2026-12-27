# HTTP API

`huginn-appd` serves the HTTP API that huginn core, the desktop app and the Android app use. You
can call it from your own scripts and tools.

> **The API is not yet versioned and may change between daemon releases.** The `/v1` prefix is
> not a stability promise. When a field is renamed, the old name is usually kept for one release.
> Every response carries the daemon's version in the `X-Huginn-Appd` header.

## Base URL

```text
https://<server>:8787/v1/...        from another computer
https://127.0.0.1:8787/v1/...       on the server itself
```

The port is `HUGINN_APPD_PORT` (default `8787`). One port serves both protocols: HTTPS to
everyone, plain HTTP only to the server itself. A plain HTTP request from another address gets
`426` with `{"error": "...", "tls": true}`.

Do not send the token over plain HTTP, even on the server. Plain HTTP cannot tell the daemon from
anything else: while the daemon is stopped or restarting, any account on the server can take the
port and read what a plain request carries. Huginn's own tools on the server use HTTPS pinned to
the daemon's key, as below.

## Authentication

Send the access token on every request:

```text
Authorization: Bearer <token>
```

The token is in `/etc/huginn-appd/token` on the server. It is root-equivalent: anything that holds
it can run commands on the server through sessions and act chats. See [Security](../security.md).

- A missing or wrong token gets `401 {"error": "unauthorized"}`. There is no rate limiting on
  authentication.
- `GET /v1/challenge` and `POST /v1/pair/redeem` are the only routes that need no token (see below).

```bash
# on the server, as root
PIN=$(openssl x509 -in /var/lib/huginn-appd/tls/cert.pem -pubkey -noout \
  | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | openssl enc -base64)
curl -s -k --pinnedpubkey "sha256//$PIN" \
  -H @<(printf 'Authorization: Bearer %s\n' "$(cat /etc/huginn-appd/token)") https://127.0.0.1:8787/v1/ping
```

The pin is the daemon's own public key, so curl refuses any other listener before it sends the
token (see [TLS and pinning](#tls-and-pinning); if you set `HUGINN_APPD_TLS_CERT`, read that file
instead). The header is read from a process substitution, so the token never shows in the
process list, where any other account on the server could read it.

## TLS and pinning

The daemon serves a self-signed certificate (or your own; see
[Server configuration](server-config.md#use-your-own-certificate)). Huginn's clients do not use a
certificate authority. They pin the certificate after the daemon proves it holds the token:

1. Open a TLS connection accepting any certificate, and compute `F`, the lowercase hex SHA-256 of
   the leaf certificate's DER encoding as your handshake saw it.
2. Without the token, request `GET /v1/challenge?nonce=<N>`, where `N` is 16 to 64 random hex
   characters.
3. Accept only if the response's `tls.proof` equals
   `HMAC-SHA256(token, "huginn-tls-v1:" + N + ":" + F)`. Compare in constant time, and never use the
   fingerprint the response reports.
4. From then on, send the token only over connections whose leaf certificate has fingerprint `F`.
   If the certificate changes, run the proof again before trusting the new one.

The full contract, with a test vector, is in [TLS protocol](../dev/protocol-tls.md).

For a script, a simpler equivalent is to pin the certificate's public key, read once from the
server over SSH:

```bash
# on the server: the public-key pin of the daemon's certificate
openssl x509 -in /var/lib/huginn-appd/tls/cert.pem -pubkey -noout \
  | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | openssl enc -base64
```

```bash
# on another computer
curl -s -k --pinnedpubkey 'sha256//<pin from above>' \
  -H @<(printf 'Authorization: Bearer %s\n' "$TOKEN") https://192.168.1.20:8787/v1/ping
```

`-k` skips the certificate-authority check, and `--pinnedpubkey` still refuses any other key. The
pin changes when the certificate is replaced.

## Conventions

- **JSON in and out.** Request bodies are JSON (`Content-Type: application/json`), at most 256 KiB
  unless a route says otherwise. Responses are JSON unless a route serves a file or a stream.
- **Errors** are a non-2xx status with `{"error": "<a sentence>"}`. Some `409` responses carry the
  current object instead, so a client can show what it collided with.
- **`503` means tmux could not be read.** A session route answers `404` only when tmux says the
  session does not exist. When tmux cannot be reached, or reports no server while the daemon
  cannot confirm there is none (see [The tmux service](server-config.md#the-tmux-service)), the
  route answers `503`, changes nothing, and can be retried. A create answers `503` instead of
  starting a tmux server it cannot vouch for.
- **Timestamps are Unix epoch seconds.** The exception is `/v1/headroom` (and the `headroom` block
  in `/v1/status`), which uses milliseconds throughout. A field ending in `Sec` is always seconds.
- **`X-Huginn-Client: <id>`** identifies one client installation (up to 64 characters). Send a
  stable value: the daemon uses it for the screen-size lease, the clients list and per-client
  state.
- **Session names** start with a letter, digit or underscore, continue with letters, digits, `_`,
  `-` or `.`, are at most 50 characters, and are lowercase. Chats, rounds, devices, projects,
  archived sessions and scratchpad pages are identified by UUIDs.

## Streams

| Stream | How |
|---|---|
| Changes | `GET /v1/watch?stream=1` is a server-sent event stream. An `event: state` frame arrives when sessions, chats or usage change; a comment line (`: ka <time>`) every 25 seconds proves the connection is alive; `event: bye` after 30 minutes means reconnect. Without `stream=1`, the route is a long poll: pass the last `hash` you saw. It answers `503` when tmux cannot be read, never an empty session list. While announcements are held (`POST /v1/alerts/hold`), a phone registered for push gets the digest from when the hold began, in all three forms. |
| A chat run | `POST /v1/chats/<id>/messages?stream=1` answers with an event stream of the run. Each event has an `id:` (its sequence number) and one of the types `started`, `delta`, `assistant`, `tool_start`, `tool`, `result`, `error`, `done`. Reattach after a dropped connection with `GET /v1/chats/<id>/stream?since=<last id>`; the daemon replays what you missed. |
| A session's screen | `GET /v1/sessions/<name>/screen?hash=<h>&wait=<ms>` holds the request until the screen differs from `h`, or the wait ends. |

## Routes

All routes need the token except `GET /v1/challenge` and `POST /v1/pair/redeem`.

### Daemon and server

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/challenge` | **Unauthenticated: no token.** `?nonce=<16-64 hex>` returns `{version, tls: {v, fp, proof}}` over HTTPS, and `{proof, version}` over plain HTTP (this host only, by default) for clients older than 3.11. Limited to 20 requests per second per address. |
| POST | `/v1/pair/code` | `{routes?: [string]}`: mint a one-time pairing code for a phone's QR. `routes` is 1 to 4 `https://` origins (host an IP address or DNS name, optional port, at most 200 characters each; no user, path or query), else `400`; without it, the address you dialled and the server's own addresses. Answers `{code, expiresAt, fp, link}`: `code` is 24 Crockford base32 characters (show it grouped `XXXX-XXXX-...`), `expiresAt` epoch seconds 10 minutes out, `fp` the daemon's certificate fingerprint (as `tls.fp`), `link` the QR payload `huginn://pair?v=1&c=<code>&fp=<fp>&u=<route>...` (at most 400 characters; a `routes` list that would pass that is `400`). Single use; at most 3 outstanding, a 4th drops the oldest; kept in memory only, so a restart drops them. See [pairing](../dev/protocol-tls.md#pairing-a-phone). |
| POST | `/v1/pair/redeem` | **Unauthenticated: no token. HTTPS only.** `{code}` (dashes and case ignored) returns `{token, fp}` and consumes the code. Unknown, used, expired and malformed codes all answer the same `404 {"error": "invalid_code"}`; a body that is not JSON (or over 1 KB) is `400`; plain HTTP is `403` and the code is not looked at. Limited to 5 requests a minute per address and 30 a minute overall (`429`, which consumes nothing). Every success sends the `device_paired` push (Telegram when push reaches no device). A client pins `fp` from the QR for this request. |
| GET | `/v1/ping` | `{ok, version, host, via: {addr, port}, secure}`: liveness, and which of the server's addresses you reached. Requires the bearer token, like every route except the challenge and the pairing redeem. |
| GET | `/v1/status` | Server health: uptime, load, disk, Claude Code version, the server's addresses, session and chat counts, usage summary, quick-action wording, `cycleOnDeploy` and the current runtime generation (`runtime: {gen, claude, since}`; see [Runtime generation and restart](#runtime-generation-and-restart)). `tmux: {unit, inDaemon, error, lost}`: the systemd unit holding the tmux server (or `null`), whether it shares the daemon's cgroup (`null` = not known), why the last server start was refused (`null` once one answers), and `lost: {count, at, cause, restoring, auto}` — how many sessions are [lost with their tmux server](#sessions-lost-with-their-tmux-server), the newest `lostAt` (seconds, or `null`), that loss's cause (or `null`), whether a restore is running, and whether that restore is the automatic one. |
| PATCH | `/v1/quick-actions` | Change the wording behind the quick-reply buttons. Current values come with `/v1/status`. |
| GET | `/v1/models` | The models the installed Claude Code offers, merged with those Anthropic's Models API lists for the signed-in account (cached 30 min). `?local=1` adds models served by local-AI devices. `pending` (present only when non-empty): `{id, display, family, needs}` rows a newer published Claude Code adds, from the host's update watcher. Never pickable; `needs` is the version that brings them. |
| GET | `/v1/watch` | Change signal. See [Streams](#streams). |
| GET | `/v1/clients` | Which clients have checked in, and how recently. |

### Claude account and usage

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/account` | The Claude account the server is signed in to. |
| POST | `/v1/account/login` | Start an interactive sign-in in a `login` session; returns the sign-in URL. |
| GET | `/v1/account/login/state` | How the sign-in is going. |
| POST | `/v1/account/login/code` | `{code}`: paste the code from the sign-in page. |
| POST | `/v1/account/logout` | `{confirm: "logout"}`: sign the server out. |
| GET | `/v1/accounts` | Saved logins. `?plan=1` adds each one's usage. |
| POST | `/v1/accounts/<slug>/activate` | Make a saved login the active one. |
| POST | `/v1/accounts/<slug>/refresh` | Refresh a saved login's credentials now. |
| DELETE | `/v1/accounts/<slug>` | Forget a saved login. |
| GET | `/v1/plan` | Plan usage: the numbers Claude Code's `/usage` shows. |
| GET | `/v1/usage` | Token and cost summary for today and the last 7 days, from the daemon's own ledger of the transcripts (`source: "huginn"`; cost at list rates, `costIsEstimate`). `correlation` is the latest weekly ccusage comparison, or null. |
| GET | `/v1/headroom` | The whole usage picture: every account's limits, what is stalled or held, and why. Timestamps in milliseconds. |
| PATCH | `/v1/headroom/settings` | Thresholds, model order, default model, auto-resume and account switching. A changed `defaultModel` is also written to Claude Code's `~/.claude/settings.json`, which is what new sessions start on, and a 409 says when that write failed. A default changed in Claude Code is taken up by the daemon within two usage checks. |
| GET, POST | `/v1/autoswitch` | Deprecated alias for the account-switching part of `/v1/headroom/settings`. |
| GET | `/v1/settings/claude` | `{fastModeDefault, fastModePerSession, feedbackOff, statusLine}`: the Claude Code settings the apps show, read from the sessions account's `settings.json` (`fastMode`, `fastModePerSessionOptIn`, the three feedback keys the installer turns off, and whether Huginn's status line is installed). |
| PATCH | `/v1/settings/claude` | `{fastModeDefault: true \| false}`: write `fastMode` in that file, for every new session and chat. Written through a link, keeping the file's mode and everything else in it; `409` if the file cannot be parsed. Answers as the GET. |

### Sessions

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/sessions` | Sessions and their states. A session whose Claude is waiting on its own `start_session` request reads `attention` here (and in `/v1/watch`) until the request is answered or expires; the send queue still treats it as working. One that Claude Code stopped because the server's account changed reads `attention` too, with `needs: "account"` (see [A session stopped over its account](#a-session-stopped-over-its-account)). Every row carries `runtime` (see [Runtime generation and restart](#runtime-generation-and-restart)). Every row also carries `peerName` (string or null): Claude Code's own name for the session, its ListAgents/SendMessage address, read from Claude Code's session registry by the session's `claudeSessionId` only, and only when it differs from the session's address: its tmux name, or for a project member its `<slug>/<role>` (after a `/rename` typed in the pane, or for a session started before huginn passed `--name`); `null` when they match or nothing is known. With two live registry rows for one session id, the one of the pane's own Claude Code process wins. `?preview=1` adds titles (`title`: the title somebody last gave the session with `/rename` when that is not one of its own names, else Claude Code's `ai-title`), activity previews and the background work: `bgShells`, `bgAgents`, `bgMonitors` (Claude Code's own count off the pane, beside the tasks directory) and `bgTask`, with `bgStale: true` when the tasks directory's scan, made off the event loop, has not come back within its bound (5 s): the counts are then the last ones read. `state`, `stateSince`, `claudeSessionId` and `hasTranscript` are read from the session's state file; for a live session that has none (the hook has had no event since the file was lost) they come from the session's own process — the Claude session id from its `--resume`/`--session-id` argument, else the registry, else its project record, else the one transcript in its working directory that is newer than the session and no other session's; the state from that transcript's turn boundary; the working directory from `/proc` — and the daemon then seeds the state file, so the row reads like any other from then on. A session whose id cannot be named with a transcript on disk stays `null`. Every row carries `ccQueue`: the messages a person typed that wait in Claude Code's own input queue, `{certain, count, items: [{id, text, at, editable, truncated}]}`, or `null` without a transcript (what Claude Code queues itself, such as a task notification, is never listed). `?queue=count` sends `{certain, count}` only; the items are on `/screen`. |
| GET | `/v1/sessions/recent-dirs` | The directories recent sessions started in (the server default first), for the create dialog. |
| GET | `/v1/sessions/lost` | The sessions [lost with their tmux server](#sessions-lost-with-their-tmux-server) and not back yet: `{sessions: [{name, cwd, claudeSessionId, lostAt, cause, project}]}`, oldest session first. `lostAt` in seconds; `cause` one of `oom`, `signal`, `exit-code`, `normal`, `unknown`, `no-unit`, or `null` before the daemon has looked; `project` the slug of the project the session belongs to, or `null`. |
| POST | `/v1/sessions/restore` | `{names?: [string]}`: bring back those lost sessions (all of them without `names`), each on its own conversation, paced as the automatic restore is. `202 {restoring: true, names}`, the run going on in the background; `400` for a name that is not lost (or a `names` that is not 1 to 500 names, or nothing lost); `409` while a restore is running, or when the tmux server a session was in still runs; `503` when no tmux server can be started (the reason, as for a create). Sends no push. |
| POST | `/v1/sessions` | `{name, cwd?}`: create a session running Claude Code, in `cwd` (an existing directory on the server) or the server default. |
| DELETE | `/v1/sessions/<name>` | End the session at once. |
| POST | `/v1/sessions/<name>/rename` | `{name}`: rename it. Queued messages move with it; `409` if one is still being typed after 15 seconds. When the name changed and Claude Code (2.1.258 or later) runs in the pane, `/rename <new name>` is queued into the session through the send queue's automated lane (held by a running turn, a dialog and a draft in the box), so its messaging address follows; `addressQueued` (boolean) says whether it was. Never for a project member, whose address is `<slug>/<role>`. |
| GET | `/v1/sessions/<name>/screen` | The terminal screen. `?cols=&rows=` report your size; `?live=1` also resizes the pane for you (one client at a time holds this lease); `?history=` adds scrollback; `?hash=&wait=` long-polls. While Claude Code's side question (`/btw`) overlay is up it carries `side: {id, question, answer, answering, cut}`, read off the pane (Claude Code writes none of it to the transcript): `answer` is what the overlay shows, `''` while `answering`; `cut` means the pane does not show all of it. No `side` key when none is open. A frame carries `ccQueue` (as on the session row) and `ccQueueHash`, which is the same while the queue is the same: send it back as `?qheld=` and a frame whose queue has not changed leaves `ccQueue` out. While one of its messages is deleted or reworded all of them are out of Claude Code's queue for some seconds, and are typed back one by one: it says `changing: true` then, and lists them as they were before that. A request that waits for a change of the screen is answered when that begins and when it is over. |
| DELETE | `/v1/sessions/<name>/size` | Release your screen-size lease. |
| GET | `/v1/sessions/<name>/transcript` | The conversation as structured events. `?offset=` continues from a position; such a page also names waiting messages from an earlier page that have since left Claude Code's queue: `deliveredQueued` (delivered: drop their waiting mark) and `pulledQueued`, present only when not empty (pulled back out by Edit or Delete, never sent: drop the message, one per entry, oldest first). `?until=` reads backwards: pass a page's `windowStart` to get the page that ends where it begins (`windowStart` 0 is the start of the conversation). `?offset=` with `?until=` reads the records between them, the newest `limit` of them, ending at most 64 MiB past `offset`, and at the last whole record when `until` falls inside one: `nextOffset` says where the page ends, so a reader going forward a page at a time goes on from there. The person's own bubbles (`kind: "user"`) carry `at`, the byte of the record that drew them: the position `/transcript/index` gives the same message. A `system` event with a `body` is a headline over a longer text: `fold: "peer"` is a message from another session or a subagent's report, `fold: "compact"` is the summary written after a compaction. A `tool` event from the `send_file` tool carries `file: {id, name, mime, size, image, caption}`, fetched from `/v1/outbox/<id>`. |
| GET | `/v1/sessions/<name>/agent-requests` | Permission requests from the session's BACKGROUND agents: a subagent asking for a tool with no dialog on the session's screen. `{requests: [{id, agentId, agentType, tool, input, command, askedAt, expiresAt, digest}]}` (`command` is the Bash command, else `null`; times in ms; `digest` is the sha256 of the request's tool and whole input, keys sorted). Such a request never makes the session `attention` and never holds a send; the session row carries `agentRequests: N` instead. At `expiresAt` an unanswered request goes back to Claude Code undecided, which declines it for the agent. |
| POST | `/v1/sessions/<name>/agent-requests/<id>` | `{decision: "allow" \| "deny", digest}`: answer one by id. An Allow must carry the `digest` of the request it approves (a Deny need not); `412` when it is missing or names another request. `404` when it is no longer waiting, `409` when its dialog is on the screen (answer it there). |
| POST | `/v1/sessions/<name>/keys` | `{text?, keys?, scratchpadId?, shell?}`: type into the session. `text` alone fills the prompt without sending; add `keys: ["Enter"]` to send. `shell: true` runs `text` as a Claude Code **shell-mode** (`!`) command, on purpose: the server types the `!` itself, then the command, then Enter, and accepts the shell-mode submit for that one send; `text` is one line (a leading `!` is dropped), `scratchpadId` is not allowed with it, and the Enter is implied: `keys` is left out or `["Enter"]` (any other key is a `400`), and the send is a submit either way — never counted as typing in the live view, so never held as a draft. Without the flag a message that starts with `!`, or a send into a prompt already in shell mode, is refused with `409` and nothing is typed. So is any message or command for a session in which only a shell is left, which would run it; the answer then has `reason: "shell"` as well. To give that shell a command, send `text` alone, one line of it, then `keys: ["Enter"]` (several lines sent alone are refused as well where they had to wait, behind a question for one, and only a shell is left by then: it would run all but the last of them); but not where `typed: true` stands beside the `reason`: that text was typed before Claude Code had ended, and may be at the shell's prompt, not run. A message or command for a Claude Code that is starting, or that waits for an editor with a window of its own to be closed, is typed once its prompt box is there: the answer can take eight seconds, and is a `409`, with nothing typed, when no box has come by then or only a shell is left in the pane. That one has no `reason`: the message was meant for the Claude Code that was starting. Allowed keys: `Enter`, `Escape`, `Tab`, `BTab`, `Space`, `BSpace`, `DC`, `IC`, arrows, `Home`, `End`, `PPage`, `NPage`, `C-a` to `C-z`, `M-a` to `M-z`, `F1` to `F12`. |
| POST | `/v1/sessions/<name>/queued/<id>/delete`, `/v1/sessions/<name>/queued/<id>/edit` | Delete or reword one queued message. `<id>` is a send still held in appd's own queue (the send answer's `sendId`), changed in place with nothing typed, or an item of Claude Code's own queue (`ccQueue.items[].id`), changed through the pane. `edit` takes `{text}`; empty text deletes. When messages are delivered does not change. Answers `200 {ok, result}`, plus `error` when there is one, `blockedBy` for `busy`, `unsent` (the messages that were not typed back, also beside a change that was made) and the session's `ccQueue` after the edit, in which every message has a new `id`. `first` is the `id` an item had before it was typed back the first time, and stays the same for as long as the message waits, also when the session gets another name (a restart of the daemon ends it: every item then goes by the `id` it has); the first `id` of a message and its last ones are still taken for it, and never for another one that says the same. A change asked for while another one is made in the same session waits for that, and is made then. `result` is one of: `deleted`; `edited`; `already_delivered` (it was delivered already); `gone` (the message isn't in Claude Code's queue any more; the session's queue in the reply no longer lists it); `unknown` (appd could not tell, or could not finish: see `error` and `unsent`); `busy` (a dialog, a question or a draft held the edit, or the prompt was not empty); `not_editable` (not a message the person typed, or one that would run as a shell command). `400` without `text` on `edit`, `413` for text that is too long. |
| GET | `/v1/sessions/<name>/typing` | What is waiting to be typed into the session, and what holds it. |
| GET | `/v1/sessions/<name>/questions` | What the session is asking, as requests: `{questions: [{id, kind, toolName, agentId?, agentType?, mcpServer?, input, suggestions?, fingerprint, since, bound, fallback}]}`. `kind` is `ask` (an AskUserQuestion: `input.questions`), `permission` (any other tool: `input` is the tool's own input, `suggestions` what "always allow" would grant), `plan` (`input.plan`, `input.planFilePath`) or `session` (Claude asked for a new session with its `start_session` tool: `input: {directory, prompt, name}` — `name` null when it left the choice to you — plus `requester: {sessionName, chatId}` saying who asked and `expiresAt` (ms), an hour after it was asked; after that it is gone). `bound` means answerable through the route below; `fallback: "screen"` otherwise. The same list rides `/screen` as `questions`. |
| POST | `/v1/sessions/<name>/questions/<id>` | Answer one request, with its `fingerprint` (required). An ask: `{answers: {"<question text>": string \| string[]}, annotations?, response?}` with every question answered (a list only for a multi-select). A permission: `{behavior: "allow", updatedPermissions?}` (entries from `suggestions` only) or `{behavior: "deny", message?}`. A plan: `{behavior: "allow", mode?: "auto"}` or `{behavior: "deny", message}`. A session request: `{behavior: "allow", start: true, id: "<this question's id>", name?}` creates the session in `input.directory` (named `name`, else the request's name, else after the directory) and queues `input.prompt` to it through the send queue, answering `200 {ok, via: "daemon", started: true, name, cwd, delivered, queued}` — or the create's own `400`/`409` with `error` and the still-waiting `question`, so you can answer again with another `name` or decline. **`start: true` and the echoed `id` are required**: they are what the session card sends after showing the whole prompt, and an allow without them (the permission shape `{behavior: "allow"}`, a wrong or missing `id`) is refused `409 {reason: "unsupported", error: "this request needs the session card — update the app"}` with the request left waiting — not declined, nothing started. For a session request the `fingerprint` is a full content hash over `{directory, prompt, name}` (treat it as opaque; do not assume its length), so a request whose file was rewritten after the card was drawn no longer matches and is refused `409 {reason: "changed"}` with nothing started. `{behavior: "deny", message?}` answers `200 {ok, via: "daemon", started: false}` and the prompt goes nowhere. Otherwise `200 {ok, via: "hook" \| "keys"}`; `409 {reason: "gone" \| "changed" \| "unbound"}`. |
| POST | `/v1/sessions/<name>/answer` | `{option, fingerprint}`, or `{options: [...], fingerprint}` for a multiple choice: answer the question on screen by its row number. With a question's `fingerprint` from the registry the answer goes through that request's hook; with the pane's it types the row. A question of kind `session` is never answered by row: `409 {reason: "unsupported"}`, the request stays waiting, and only `POST .../questions/<id>` with the session card's body starts it. `409` (`gone`, `changed`, `undetected`) if that question is gone. |
| POST | `/v1/sessions/<name>/side/dismiss` | `{id}` from `side`: close that side question with ONE Esc, sent only when a read of the pane taken right before the send still shows it (an Esc with no overlay up would interrupt a running turn). `200 {ok, sent, closed}` (`closed` false: the Esc went and the overlay was still drawn when appd stopped watching). `409` with no key sent: `gone` (no overlay), `changed` (another one is up, in `side`), `pending` (an Esc already went to it and the pane has not changed since), `moved` (the check made inside tmux as the key was due found the overlay no longer as read), `scrolled` (the pane is in tmux copy mode, which would take the Esc itself; nothing is sent and nothing is remembered: leave copy mode and dismiss again). |
| POST | `/v1/sessions/<name>/soft-end` | `{phrase?, auto?, force?}`: ask Claude Code to wrap up, then end the session once it settles. |
| POST | `/v1/sessions/<name>/restart` | `{force?: true}`: quit the session's Claude Code with `/exit` at a safe point and bring the same conversation back on the current runtime generation, in the same tmux session (see [Runtime generation and restart](#runtime-generation-and-restart)). `202 {queued: true, blockedBy}` with `blockedBy` `null` or what holds it: `running`, `dialog`, `draft`, `background`, `background-unread` (the background work could not be counted: the tasks directory's scan has not come back within its bound, or failed; `force` does not skip it), `attached`, `load`. `409 {reason: "restarting"}` when one is already queued or running; `409 {reason: "no-claude"}` when no Claude session is recorded here (nothing to resume); `404`; `503` when tmux cannot be observed. |
| POST | `/v1/sessions/<name>/compact` | Ask the session to compact its context. |
| GET | `/v1/sessions/<name>/context` | `{context, model, breakdown}`: the live context window and model (from the status line, see below) and the last `/context` table Claude Code wrote, parsed: `breakdown: {asOf (ms), uuid, totalTokens, maxTokens, percent, categories: [{id, name, tokens, percent, kind}], autocompactWindow, autocompactSource, model: {display, id}, mcpTools: [{name, tokens}], mcpAvailable: [name], skills: [{name, tokens}]}`, or `null` until the session has run `/context`. `kind` is `used`, `free`, `buffer` or `deferred`; ids are Claude Code's (`system_prompt`, `system_tools`, `mcp_tools`, `mcp_instructions`, `mcp_tools_deferred`, `system_tools_deferred`, `custom_agents`, `memory_files`, `skills`, `messages`, `autocompact_buffer`, `compact_buffer`, `free_space`). |
| POST | `/v1/sessions/<name>/context/refresh` | Type `/context` into the session, through the send queue: `202 {queued, delivered, blockedBy}`. Sent mid-turn, Claude Code runs it when the turn ends; the next GET has the table. `409 {reason, error}` when it cannot be queued: `shell` (no Claude Code here, or its prompt is in shell mode), `dialog` (a question is on screen), `busy` (the same command is already waiting). |
| POST | `/v1/sessions/<name>/fast` | `{on: true \| false}`: type `/fast on` or `/fast off` into the session, through the same queue with the same answers. With `fastModePerSessionOptIn` set (the installer sets it), this changes only this session. |
| POST | `/v1/sessions/<name>/archive` | Wrap up and archive the session. |
| POST | `/v1/sessions/<name>/meta` | `{goals?, notes?, autoResume?}`: per-session notes and settings. |
| GET | `/v1/sessions/<name>/suggestions` | Suggested next messages at a turn boundary. |
| GET | `/v1/sessions/<name>/overview` | What the run has spent and done. |
| GET | `/v1/sessions/<name>/graph` | A map of the run and its agents. |
| GET | `/v1/sessions/<name>/agents` | The agents behind a fan-out. `?all=1` adds every workflow member. |
| GET | `/v1/sessions/<name>/transcript/index` | The person's own messages over the whole transcript, for an overview such as the scroll ruler: `{messages: [{at, ts, text}], size, dropped, claudeSessionId}`, oldest first. `at` is the message's byte in the paging space (page back with `until` until `windowStart <= at` and it is loaded; a page bubble's `at` names it, except that a message typed while Claude was busy is placed at its enqueue and a page that splits the enqueue from its delivery draws it lower), `ts` seconds, `text` one line of at most 60 characters (an ellipsis when cut) with no control, bidi, zero-width or tag characters. Never a tool result, a side chain, a peer's message, a command or a notification. `size` is the byte the index reaches (the end of the last whole record). The newest 5000 are kept and `dropped` counts the older ones. Cached per transcript and read on from where it stopped as the session grows; the first ask on a very large transcript takes a few seconds (about 3 s for 1 GB) without holding up other requests. A daemon older than this answers `404`. |
| GET | `/v1/sessions/<name>/agents/<agentId>/transcript` | One agent's transcript. |
| POST | `/v1/sessions/<name>/headroom/undo` | Put a session back on the model the usage ladder moved it off. |

Every session row (`GET /v1/sessions`) and `GET /v1/sessions/<name>/screen` carry what Claude Code's
own status line last reported for the session, when the server's status line is installed (it is,
by `server/setup.sh`): `context: {used, window, modelWindow, windowSource, percent, exceeds200k}`
(tokens; `null` before the first response), `model` (the display name, for example `Fable 5.1`), `effort` (`low` to `max`),
`fast: {on, available, reason}` (`reason` is Claude Code's own sentence when fast mode cannot be
used, read off the screen; `available` is decided on the preview list and the screen, and `true` on
the plain list), `limits: {fiveHour, sevenDay, spend}` (each `{usedPercent, resetsAt}` in seconds,
or `null`) and `cost: {usd, durationMs, apiMs, linesAdded, linesRemoved}`. Each is `null` without
a record, and a record older than six hours or from another Claude session under the same name is
ignored. `context.window` is the window the session compacts at, which is what Claude Code itself
counts against, and `percent` is of it; `modelWindow` is the model window the status line reports (`0`
when it gave none). `windowSource` says where `window` came from, first source that has one:
`ceiling` (the context ceiling a project session's running process was launched with, see Projects,
while it is under the model window and the session's context is at or under it: a reading past it
means the record is stale and the next source decides), `context` (the session's newest
`/context` table on its current transcript, its auto-compact window), `settings` (`autoCompactWindow`
from `CLAUDE_CODE_AUTO_COMPACT_WINDOW`, `modelSettings.<model id>` or the top level of the user and
project settings files, applied only while the session is still under it), `model` (the status
line's own window), or `null` (no window known). `contextPercent` keeps being served for older
clients, filled from `context.percent`, else from a status line drawn in the `[name] Model · ctx N%`
shape.

A project session launched with a context ceiling is measured against it: `window` is the ceiling,
`percent` is `used` as a share of it, and `modelWindow` keeps the model window Claude Code reported.
Claude Code's own status line keeps reporting the model's window under a ceiling, so without this a
session a quarter of the way to its compaction would read 4%. The ceiling is the one the running
process was launched with (`contextCeiling` on its project row): a `PATCH` of the project's
`contextWindow` changes nothing here until the session is launched again. `GET
/v1/sessions/<name>/context` does the same.

### Sessions lost with their tmux server

Every tmux session runs inside one tmux server. When that server dies with the daemon still running
(an OOM kill, a crash), every session dies with it. Such a session is **lost with its server**, not
ended: its registry row is kept and marked (`lostAt`), and the next server's "no such session" is
never taken as an end.

The first look that finds the server gone (another server answering, or none while systemd says its
unit has none) waits 20 seconds, then reads why it stopped from the journal of the unit that held it
(read-only) and records it on each lost row as the cause:

| Cause | What the unit's journal said | Brought back by itself? |
|---|---|---|
| `oom` | killed by the OOM killer (`Failed with result 'oom-kill'`) | yes |
| `signal` | killed by a signal, or a core dump | yes |
| `exit-code` | exited with an error status | yes |
| `unknown` | a unit, but nothing readable about the stop | yes |
| `normal` | a clean stop (`Deactivated successfully`: somebody ran `tmux kill-server` or stopped the unit) | no |
| `no-unit` | — the server was in no service unit (a `cc` over SSH). Every server runs with `exit-empty off`, so none ends by itself: it crashed or was killed, read like `unknown` | yes |

The automatic restore brings every lost session back on its own conversation (`claude --resume`,
a project session in its project's launch shape), smallest transcript first and a session with no
transcript last, one every 8 seconds, each only once `MemAvailable` is at least 4 GiB or 20% of the
memory, whichever is more, but never more than half of it (re-read every 15 seconds; after 30
minutes of waiting the rest stay lost). Only sessions that were alive count: a session missing from
the lost server's last listing had ended before it stopped and is dropped, and sessions sharing one
conversation bring it back once (a project's lead or member first, then the one seen most recently;
the others are dropped, but a project session is never dropped: it stays lost). A conversation that
already runs elsewhere — in another tmux session, or in a Claude process outside tmux — is never
started a second time, and its session is never dropped for it: it is looked at once more after the
run's other sessions (the other Claude may be its own, still exiting) and brought back if its
conversation runs nowhere by then; else it is held — it stays lost, for `POST /v1/sessions/restore`
once the other one has ended — and the end push names it with where its conversation still runs.
Only an id somebody said counts as running: the title hook's state file, Claude Code's own session
registry, or what the session was launched on — never the daemon's guess from the newest transcript
in a folder. A loss the daemon noticed survives a restart of the daemon before
its check (the lost server's last listing, its unit and when it was noticed are kept in
`lost-restore.json`), and a cause the journal said is never replaced by a later `unknown` or
`no-unit`. It does not run when the previous
automatic restore began less than 30 minutes earlier; the sessions then stay lost. `normal`
sessions are brought back only by `POST /v1/sessions/restore`: not at the next start of the daemon,
not after a reboot either. A daemon stopped in the middle of a restore finishes it at its next start
(a restore somebody asked for whatever the cause). A start with no tmux server tells a reboot from
a restart of the daemon by the kernel's boot id (kept only once the reboot's restore has recorded
its sessions, so a daemon stopped before that still reads the reboot at its next start): a reboot brings back every recorded session but
the `normal` ones, a restart after a loss is judged as the loss (cause, the 30 minutes); either way
through the same pacing. `HUGINN_APPD_LOST_RESTORE=0`
in `site.conf` turns the automatic restore off; the routes keep working.
A project session brought back by any of these (and by a reopen) is launched with its context
ceiling again (see Projects), since a resumed conversation does not keep it — an adopted member,
which appd did not launch, on the plain `claude --resume <id>` with the flag added.

### Session names and `--name`

A session's tmux name is also its Claude Code name: every launch huginn makes passes `--name <tmux name>` (a project member `--name <slug>/<role>`) — `POST /v1/sessions` and `start_session`, a reboot or lost-server restore, a restart's relaunch (which strips every `--name`, `--name=`, `-n` spelling the old command line had and passes exactly one), an archive revive, the archive card's `resumeCommand`, and `cc`. Only on a Claude Code known to take the flag (2.1.258 or later); an older or not yet known version is launched without it. Every other name rides as one shell word, except a name holding `'`, `\` or `!` (no login shell may misread it: fish reads `\'` inside single quotes as a quote), a control character, or more than 200 characters, which is launched without it. The version is read off the install, or asked once at daemon start (`claude --version`). See `docs/design/session-names.md`.

### A session stopped over its account

Claude Code 2.1.339 and later binds a session to the login it was started with. Once the server is signed in
to another account, one of the session's next requests is refused and its turn ends there, in the middle of
its work, with nothing on its screen to answer. Such a session reads `state: "attention"` with
`needs: "account"`, and its `stateSince` is when it stopped. The field is absent on any other session. It is on
the row of `GET /v1/sessions`, on the project's member (with `needsYou: true`), and beside `state` on
`GET /v1/sessions/<name>/transcript`. Claude Code's other refusals of a login (`Nothing was sent: …`) read the
same; the last line of the conversation says which it is, and what to do.

The watch digest names it in `needs: {<name>: "account"}` (always there, empty when no session is stopped so), and
**there `sessions[<name>]` is not `attention`** but the word of the session's own hook, `running` or `idle`. A client
that rings for every name that turns `attention` in the digest rings for none of these, and the daemon's one notice
tells of them all ([Push: sessions stopped over their account](#push-sessions-stopped-over-their-account)). A client
that knows `needs` shows such a session as one that needs its person; where no push reaches it, it has one notice of
its own for all of them. A client takes a listed session that leaves the digest's `headroom.stalled` for resumed, so one
that is refused when its usage limit is over, or asks its question then, is named there until it has chosen.

A message to such a session is typed at once, as into an idle one, and brings up Claude Code's question of which
account it goes on with. While that is up the session goes on reading `attention`, as a rule without `needs`, and
the question is offered on `GET .../screen` like any other. Nothing answers it by itself. The stop is over with
that question, when a message has started a turn again (its person's, or the one below), or with the session.

A session that is idle when the account changes is not stopped: its next message brings the same question up, and it
reads `attention` then, without `needs`. A conversation that the daemon opens again after the change (from the archive,
after a reboot or a lost tmux server, with its project) opens with the question, and reads the same. No hook of Claude
Code's is known to report that question, so the daemon looks at the pane for it. It does so only for the sessions that
run when the server comes to be signed in to another account (by the daemon itself, by
`POST /v1/accounts/<slug>/activate`, or by a sign-in, which it notices within five minutes) and for those it opens
again, and not for one whose transcript says that it was started with that account. Such a pane is looked at once,
and again only when it has drawn something since, but not in the middle of a turn. That is over when Claude has
answered after the question, when "don't ask again" was chosen for that pair of accounts in any session, when the
session's own account is in use again, or when Claude still answers a day later. A question that is on the screen by
then stands until it is answered, whatever account is in use, and is announced once.

Neither of the two is restarted by the daemon's own sweep (`autoWhy: "account"`, below) until it has chosen. A session
that may have to choose, because the last 8 MB of its transcript do not say which account it was started with, is
restarted like any other, and asks then if it has to. An end that waits for a session to settle (`soft-end`, or an
archive that has it wrap up first) is called off by a stop. Restarted by hand a stopped session still reads
`attention`, until a message has been answered.

**One answer sets the others going** (3.30.16). `Continue, and don't ask again`, chosen in any session, in an app or in a
terminal, holds for all that go from the one account to the other: Claude Code keeps the pair in
`approvedAccountMoves` of `~/.claude.json` and asks none of them. When a pair turns up there, the daemon sends
`Go on from where you stopped.` to every session that stands stopped at that moment and was started with the first account
of the pair, while the server is signed in to the second. That is all it does: it answers the question for nobody. It
looks at the file every ten seconds while a session is stopped, and once after its start and after every switch. It takes
a pair at the second look that finds it, so a session that stopped within three seconds after the answer goes on as well.

- They go on one after the other, twenty seconds apart, in the order they stopped. Each reads `needs: "account"` until its
  turn.
- Left out are a session whose `autoResume` is off (its own, or the global one), one that is being ended, archived or
  restarted or waits for that, and one whose question is on its screen already.
- So is one that stopped more than a day ago, by the time of the stop in its transcript, also where that day ends while it
  waits for its turn: what it was at may have been done or overtaken by others since. It still reads `needs: "account"`,
  and waits for its person.
- The message goes through the session's own queue, as an automated one. A draft in the box, a dialog or a running turn
  holds it, and the next session has its turn meanwhile. Right before it is typed the session is looked at once more: if
  somebody has written to it by then, or the stop is over, the message is dropped.
- It is typed only where Claude Code itself is known to read it, by the processes that have the pane's terminal and not by
  what the screen shows, and that is asked again right before the paste and right before the Enter. So nothing goes to a
  shell that is left once Claude Code was killed or put aside (Ctrl+Z) or that is in front in another window, to an editor
  or a pager, or to another conversation, which may also stand in the session's own pane once its own was put into the
  background (`←` in the empty box); nor, inside Claude Code, into shell mode, the transcript, or the box of a subagent.
  Such a session stays in line and reads `needs: "account"` until its Claude Code is back at its empty box.
- Nobody goes on while the active account's usage is at the step-down level or above, or while a hold on new work
  (`STOP`) is armed; for a session on Fable its own window and hold count, too. After another switch, also one that comes
  right after the answer, the rest wait until Claude Code would not ask them: on the account that was answered for, on
  their own, or on a third one that is answered for good as well. An answer counts for a day.
- When the server is signed in to their own account again before anybody has answered, Claude Code asks none of them, so no
  answer can come that sets the others going. Each goes on with a message of its own.
- One message for a stop, whatever happens. That it was sent is on disk before it is queued, so where the daemon ends in
  between, that session is left stopped rather than told twice. One that stops again, or that asks all the same (Claude
  Code keeps the pair by organization as well), is left to its person.
- What was answered before does not count: the pairs are compared with those known at the last look, which are kept over a
  restart. So an answer given while the daemon was down is seen, and the first start of 3.30.16 sets nobody going.
- The account that a session was started with is looked for in the last 64 MB of its transcript, and `~/.claude.json` is
  read up to a size of 8 MB. Where either is not enough, the daemon's log says so once, and nobody is set going by it.

### Runtime generation and restart

A Claude Code process loads its MCP servers, hooks, settings and binary once, at start, so a
session started before a deploy or a `claude update` keeps the old wiring until it is restarted.
The daemon hashes what a session loads — the `claude` binary's identity (its real path, size and
modification time), the sessions account's `~/.claude/settings.json` (all of it but `fastMode`,
the one key the daemon writes itself), the user-scope `mcpServers` of `~/.claude.json`, and the
daemon's own version, which stands for the hooks and the MCP server it installed — into a short
**generation**, re-reads the inputs every minute, and records the generation on every session it
launches (a session started outside the daemon takes the generation current at its birth).

Every session row carries `runtime: {stale, gen, current, claude, currentClaude, restarting}`:
`gen` is the generation the session was launched under (`null` when none was recorded, which is a
session that was running before the daemon learned generations and counts as stale once),
`current` the daemon's, `claude` and `currentClaude` the Claude Code versions, `stale` whether
the two generations differ, and `restarting` whether the session's Claude is being cycled right
now. `/v1/watch` hashes `stale` and `restarting` and carries them as `runtime: {<name>: {stale,
restarting}}`, so a client learns of either without polling rows.
A stale row also carries `auto`: whether the daemon will cycle the session by itself, and when it
will not, `autoWhy`: `off` (cycling is off), `attached` (a terminal is attached; the sweep never picks
one), `gaveup` (two failed relaunches), `unpickable` (not addressable, or no Claude session id to
resume) or `account` (the session [has yet to choose](#a-session-stopped-over-its-account) how it goes on under
the account in use, and would open with that question; once it has chosen, the daemon cycles it like any other).
Clients promise an automatic update only when `auto` is true.

`POST /v1/sessions/<name>/restart` queues the restart as a send-queue job. At a turn boundary
with an empty prompt the daemon re-checks the safe point — idle by the state file and the
transcript, no dialog, nothing in the box, no background work, no attached terminal, the host
inside the CPU-pressure lull the release cuts wait for — captures the `claude` process's flags
from `/proc`, asks it to quit with `/exit`, and relaunches it in the same tmux session and
directory with the same flags and `--resume <claudeSessionId>` in place of any `--resume` or
`-c`. Background work is counted the way Claude Code counts it: the tasks directory (shells and
agents) and the mode hint under the prompt (`⏵⏵ auto mode on · 1 shell, 1 monitor · ↓ to manage`),
which is the only place a Monitor shows. `/exit` has three outcomes on Claude Code 2.1.316 and
the cycle reads the pane for which: the process ends; Claude Code draws its "Background work is
running" prompt (work it counts that the daemon could not see), which the cycle backs out of with
Esc — never answers — and holds as `background` for five minutes; or the command is taken and
nothing happens, in which case `/exit` is tried once more and a second no-op leaves the process
running (a signal only when no prompt is drawn at all). A project session is relaunched as the
reboot restore launches it: its persona, its effort, its model only when nothing resumes.
Messages queued meanwhile wait and are delivered once the prompt is back; nothing is dropped.
`{force: true}` skips the `attached` hold and the load gate for that one restart and nothing
else. A session that had no state file is cycled once its id has been derived and seeded (see
`GET /v1/sessions`); `409 no-claude` is only for a session nothing names with a transcript on
disk, and the sweep never takes one. A job that finds no turn boundary within ten minutes gives up (the row reads `stale`
again); a relaunch that fails is retried once after 60 s and then left `stale` for a manual
restart. The journal has one line per outcome, `restart: <name>: <old gen> -> <new gen>`.

With `HUGINN_APPD_CYCLE_ON_DEPLOY` on, the default (`0` in `site.conf` turns it off; `/v1/status`
reports it as `cycleOnDeploy`), the daemon cycles stale sessions on its own: one at a time, each
at its own safe point, 30 s apart, and only while the host is in its lull. Each pass walks the
stale sessions — never tried under this generation first, oldest first; the tried behind them in
the order they were tried — reads each one's safe point as it stands, and takes the first that
is at one. A sweep job that still cannot cycle its session (a hold appeared, Claude Code's exit
prompt said work is running, no turn boundary within a minute) yields at once: the session is
backed off — 10 min, then 30, 60, 2 h, 4 h, 6 h, reset by a new generation — and goes to the
back of the line, and the next candidate is taken in the same pass. An attached session is
skipped and stays `stale` for a manual restart. The journal gets one line per decision (`restart
sweep: picked <name> (…)`, `restart sweep: <name>: … backed off <wait>`, `restart: <name>: <old
gen> -> <new gen>`) and a summary at most hourly (`restart sweep: N stale, M cycled, K backed
off in the last …`). A session under restart is exempt from the project reconcile, the
restore-registry prune, the state sweep and the alert watcher, so a cycle sends no
`session_finished` or `session_resolved`.

### Chats

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/chats` | Chats, newest first. |
| POST | `/v1/chats` | `{mode: "ask" \| "act", model?, effort?, fast?, title?, host?, notify?}`: create a chat; `host` is a device id to run it on instead of the server; `fast` (`true`, `false` or `null`, the default) pins fast mode for its runs, passed to Claude Code as `--settings '{"fastMode":…}'`; `null` leaves the host default (`PATCH /v1/settings/claude`). `notify: false` makes a chat whose finished runs are not announced, for a client that shows the answer itself: no `chat_finished` alert, and the chat is left out of `GET /v1/watch`, so a watching phone posts nothing for it either. It is still listed, read and continued like any other chat, carries `notify: false` in its record, and the setting cannot be changed afterwards. Returns the chat with its `id` (`201`). |
| GET | `/v1/chats/<id>` | The chat, its transcript and any text still arriving, and `questions`: what its Claude is asking you (only `session` requests — a chat run draws no dialogs), in the shape of a session's `GET /questions`. |
| PATCH | `/v1/chats/<id>` | `{title?, model?, effort?, fast?, mode?}`: rename it, or change what the next turn runs with. |
| DELETE | `/v1/chats/<id>` | Delete it. Refused while a run is active. With `?ifEmpty=1`, deletes it only if nothing was ever sent in it and answers `409` otherwise; the clients send this when the person leaves an empty chat. |
| POST | `/v1/chats/<id>/messages` | `{text, scratchpadId?}`: send a message. `?stream=1` streams the run; otherwise `202`. A message sent while a run is active is queued. |
| GET | `/v1/chats/<id>/stream` | `?since=<id>`: reattach to a running run. Besides the turn's events, a `questions` event (`{questions: [...]}`) whenever the chat's question list changes while the run is alive. |
| GET | `/v1/chats/<id>/questions` | `{questions: [...]}`: the chat's waiting `session` requests, as above. |
| POST | `/v1/chats/<id>/questions/<qid>` | Answer one, with its `fingerprint`: the same body and answers as a session's `POST /questions/<id>` for kind `session` — an allow needs `start: true` and the echoed `id` here too, else `409 {reason: "unsupported"}` and the request stays. |
| POST | `/v1/chats/<id>/cancel` | Stop the run. |
| GET | `/v1/chats/<id>/transcript` | The chat as structured events, like a session's. |
| GET | `/v1/chats/<id>/suggestions` | Suggested next messages. |

See [Security](../security.md#chats-ask-and-act) for what each mode may do.

#### Claude's own tools

Chats and sessions have huginn's MCP server (`huginn`), with tools whose results the server reads back
and whose requests it surfaces to you:

- `report(summary, path?, urgent?)` and `reports(all?)`, for project members and leads: see
  "Reports and the lead's digest" under Projects.
- `screen_share_request(kind, reason)`, `watch_start(reason)`, `screenshot(shareId?)`, `watch_next(shareId,
  timeoutSec?)` and `watch_stop(shareId)`, for a session in tmux: **ask** you to share your screen, and
  hand Claude the frames as image results. See [Screen shares](#screen-shares).
- `send_file(path, caption?)` copies a file into the outbox (`GET /v1/outbox/<id>`); the transcript's
  `tool` event carries `file`.
- `start_session(directory, prompt, name?)` **asks** you for a new session. The call parks a request
  that appears as a question of kind `session` on the asking session's card
  (`GET /v1/sessions/<name>/questions`) or chat (`GET /v1/chats/<id>/questions`), with the directory,
  the prompt verbatim and the name, and blocks until you answer or an hour passes. The tool returns
  exactly what the server did: `{"started": true, "name", "cwd"}` after the session was created and
  the prompt queued to it, else `{"started": false, "reason"}` (`declined` / `declined: <your words>`,
  `expired`, `cancelled`, `withdrawn`, or why it could not be made). Nothing is started, and the
  prompt is sent nowhere, unless you approve. The `directory` must be an absolute path to an existing
  directory on the server (checked when the tool is called and again when you approve). While a
  request waits you are told once: the asking session reads `attention` (a `session_attention`
  push), and a chat gets a `chat_attention` push (see
  [Push: a waiting session request](#push-a-waiting-session-request)).

### Files

| Method | Path | What it does |
|---|---|---|
| POST | `/v1/uploads` | The raw file as the body (not multipart), with its `Content-Type`; `?name=` gives the original name. Up to 128 MB. Returns `{ok, path, bytes, ext, readable}`; name `path` in a message so Claude Code can open the file. |
| GET | `/v1/uploads/<name>` | An uploaded file. |
| GET | `/v1/outbox/<id>` | A file Claude sent with its `send_file` tool, by the id on the transcript's `tool` event (`file.id`). Images come back inline as their image type; anything else as `application/octet-stream`, `Content-Disposition: attachment`. Only ids the server minted are served. |
| GET | `/v1/files/image` | `?path=<path>[&session=<name>]`: an image on the server that a transcript names, from the uploads, the scratchpads, Claude Code's scratch folder, or the named session's working folder. |

### Screen shares

A session asks to see your screen with huginn's MCP tools (below); you accept on one of your clients, and
frames come up from that client until the share ends. Nothing is captured before an Accept. Design:
[screen-share.md](../design/screen-share.md).

A share: `{id, session, requestedAt, kind: "screenshot"|"watch", reason, state, client: null|{id, kind, name},
target: "screen"|"window"|null, lastFrame: null|{seq, at, w, h, mime, bytes}, endedAt, endedBy}`. `state` is
`offered` -> `accepted` (the first Accept) -> `live` (the first frame) -> `ended`, or `offered` -> `declined` |
`expired` (no answer in 120 s). `endedBy` is `user`, `session`, `expired`, `client` or `daemon` (a restart
ends every open share). **`reason` is the session's words**: show it as a labelled line of them, as the push
does (`<session> asks to see your screen. Its reason: <reason>`), never inside quote marks and never as
huginn's own text, so nothing in the words can close a frame. It is at most 200 characters after NFKC, with
controls, bidi and line separators removed and square brackets shown as parentheses; as defence in depth it
also holds no quote mark: every one of the quote family (the Unicode quotation marks, Pi and Pf, the UTS #39
look-alikes of `"` and `'`) and every quote-shaped accent with nothing visible under it is shown as `ʼ`,
U+02BC, a run of them as one. A reason with nothing visible in it, only zero-width characters for one, is no
reason: 400. Times are ms.

**A client captures only from its own action**: its own Accept on the card, or its own "Share screen" tap. It
never starts because the digest shows a share accepted for its id: any token holder can send any
`X-Huginn-Client`, so the digest saying "accepted by you" is not the person's consent on this device.

**After a restart** every open share has ended (`endedBy: "daemon"`). An ask a session parked before the
restart is answered `{state: "ended", endedBy: "daemon"}` and never offered again (the daemon before may have
shown its card already); the session asks anew. The 60 s wait after a Decline or an expiry survives the
restart (it is read back from the stored shares).

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/shares` | `{shares}`: the open ones and those that ended in the last 24 h, newest first. The watch digest (`GET /v1/watch`, the stream too) carries the open ones as `shares`, in its hash, so an offer, an Accept or an end wakes a parked client; a frame does not. |
| POST | `/v1/shares` | `{session, kind, reason}` -> 201 `{share}`, offered: a card on every client and a `share_request` push. A client's own "Share screen" adds `client: {name?, kind?}` and `target`: the share is accepted at once, bound to the caller's `X-Huginn-Client`, no card, no push. 400 bad input, 404 no such session, 409 the session has an open share already, 429 (with `Retry-After`) a card within 60 s of that session's last Decline or expiry. |
| POST | `/v1/shares/<id>/accept` | `{target: "screen"|"window", name?, kind?}` with `X-Huginn-Client` (required; 400 without it or with another `target`): 200 `{share}`. The FIRST Accept binds the share to that client; any later one is 409, as is an Accept of a share that has ended. `name`/`kind` describe the client (at most 60/24 characters). |
| POST | `/v1/shares/<id>/decline` | 200 `{share}` (`declined`, `endedBy: "user"`; a second Decline is 200 too); 409 once accepted (stop it instead) or ended. |
| POST | `/v1/shares/<id>/stop` | Every stop is the person's Stop: from any client and with any `by` (Android's own "Stop sharing" arrives as the accepted client's stop, which a client cannot tell from its own end), as is the session's `watch_stop`. 200 `{share}`: `ended` (an offer stopped is `declined`), and no frame the session was not handed yet is ever handed over, a screenshot share's one frame included. `endedBy` is `user`, or `client` when the accepted client sends `{by: "client"}` (its capture ended); that withholds the same. A client never calls stop after its own screenshot frame: it just stops capturing, and the share ends once the session has been given the frame. Idempotent. |
| POST | `/v1/shares/<id>/frames` | The frame, raw, `Content-Type: image/jpeg` or `image/png`, with `X-Huginn-Share-Seq` (a whole number that grows), `X-Huginn-Share-At` (capture time, ms, within a day of the server's clock) and `X-Huginn-Share-Size` (`WxH`, long edge at most 1568, equal to the image's own). Only from the accepted client (403), only while accepted or live (409; a screenshot share takes one frame), at most 1.5 MiB (413, refused while it streams), another type 415, a header that breaks these rules 400, magic bytes checked (400), one at a time and at most one per 2.5 s per share, counted from the end of the last frame's body (429). An upload that sends no byte for 15 s, or is not whole 120 s after its body began, is answered 408 and its connection closed; nothing of it is kept, and the share takes the next frame (a slow upload that keeps sending is not cut before the 120 s). On a 408 or a 429 the client waits, re-encodes the frame smaller if the upload was slow, and sends again: nothing is lost but that frame. 201 `{seq}`; 507 when the server's disk is full (500 for another failure to store it). |
| GET | `/v1/shares/<id>/frames/latest` | The newest frame (`image/jpeg`/`image/png`, `X-Huginn-Share-Seq`), for a client's own preview; 404 before its first frame and once the share is not accepted or live. |

Frames live in the server's data folder, `shares/<id>/` (0700; frames and `share.json` 0600): the last
`HUGINN_APPD_SHARE_REPLAY_MIN` minutes of a share (default 10, the newest frame always). When a share ends,
for any reason (a stop, an expiry, its session gone, a daemon restart), every frame the session was not handed
is deleted at once; the frames it was handed (in its transcript anyway) stay, deleted 24 h after the share
ended, and by the storage cleanup's `share_replays` rule.

**The tools.** `screen_share_request(kind, reason)` waits up to 125 s and returns `{"state", "shareId"}`
(`accepted`, `declined`, `expired`; `ended` with `endedBy: "daemon"` when huginn restarted while it waited;
`state: null` with a `reason` when refused or unanswered).
`watch_start(reason)` is the same with kind `watch`. `screenshot(shareId?)` returns the newest frame of the
session's open share as an image block (`{type: "image", data, mimeType}`) and a text line; an accepted share
with no frame yet is waited on up to 20 s, and a screenshot share ends once its frame was handed over. The
client sends that one frame and stops capturing; it never calls stop for that. Any stop before the frame was
handed over (the person's on any client, Android's own "Stop sharing", `{by: "client"}`, the session's
`watch_stop`), a restart, or 120 s after the Accept passing keeps it from the session.
`watch_next(shareId, timeoutSec <= 60)` returns the newest frame newer than the last one the session was given,
or the text `no change in N s`. `watch_stop(shareId)` ends it (`endedBy: "session"`). A session only ever
gets its own shares: the request is checked like a report's (the asking process holds it open and runs in a
pane of the session its spool names), and another session's id is answered as unknown. No frame of a share
that is not open is ever handed out.

### Rounds

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/rounds` | Scheduled runs. |
| POST | `/v1/rounds` | `{title, prompt, goal?, schedule, ...}`: create one. `schedule` is one of `{kind: "daily", at: "HH:MM", tz?}`, `{kind: "weekly", days: [0-6], at, tz?}` (0 is Sunday), `{kind: "monthly", dates: [1-31], at, tz?}` (a date a month does not have is skipped that month) or `{kind: "interval", everyMinutes: 5-10080, tz?}`. `tz` is an IANA zone name; without it the round uses the server's zone. |
| GET, PATCH, DELETE | `/v1/rounds/<id>` | View, change or delete a round. |
| POST | `/v1/rounds/<id>/run` | Run it now. |
| POST | `/v1/rounds/<id>/ack` | Mark its latest report as read and dealt with. |
| POST | `/v1/rounds/polish` | `{field: "prompt" \| "goal", ...}`: a suggested rewording of that field, never applied by itself. |

### Archived sessions

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/archive` | Archived sessions, newest first, each with a `resumeCommand`. |
| GET, DELETE | `/v1/archive/<id>` | View or forget one. |
| GET | `/v1/archive/<id>/transcript` | Its conversation. |
| POST | `/v1/archive/<id>/revive` | Start it again in a new session. `409` if it is already running — in any tmux session, or in a Claude process outside tmux (Claude Code's own session registry). |

### Server storage

The daemon's side of `huginn-cleanup` (see the `huginn-server` skill's `cleanup.md`). Scans, deletes and transcript jobs run the CLI as a child process, one at a time; a route that needs the cleanup while a job runs answers `409 {error: "scan_running"}` (a scan) or `409 {error: "cleanup_running"}` (a delete or transcripts job). Every item is re-checked before it is deleted; a refusal names its reason.

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/cleanup` | The last report (`v`, `scannedAt`, `disk`, `auto`, `items`, `transcripts` with `byAge` buckets for 7, 14, 30, 60 and 90 days, `reclaimableBytes`, `errors`) plus `settings: {autoEnabled, autoDisabledByEnv, compressTranscripts, notifyPercent, notifyReclaimableBytes}`, `scanning` (bool), `scanStartedAt` (ms or null) and `scanError` (the last background scan's failure, or null). `404 {error: "no_report", settings, scanning, scanStartedAt, scanError}` before the first scan. An item's `kind` is `transcripts`, `worktree`, `big_file`, `cache`, `docker`, `coredump` or `archive` (an archived session; deleting it forgets it from `/v1/archive`). |
| POST | `/v1/cleanup/scan` | Starts a scan in the background and answers `202 {scanning: true, startedAt}`. Poll `GET /v1/cleanup` until `scanning` is false; a scan can take minutes. |
| POST | `/v1/cleanup/delete` | `{ids: [..]}` (item ids from the report): `{results: [{id, ok, freedBytes, error?}], report}`, results in the order asked. `503` when tmux cannot say which sessions are live. |
| POST | `/v1/cleanup/transcripts` | `{olderThanDays: 7\|14\|30\|60\|90, action: "delete"\|"compress"}`: transcripts of ended sessions older than that. `{ok, count, freedBytes, skippedLive, errors, report, scanning}`; a fresh scan starts afterwards. |
| PATCH | `/v1/cleanup/settings` | `{autoEnabled?, compressTranscripts?}` (booleans): `{ok, settings}`. `409` for `autoEnabled: true` while `HUGINN_CLEANUP=off` is set in the daemon's environment, which wins. |

A transcript the cleanup compressed (`<id>.jsonl.gz`) is gunzipped back before the daemon resumes it (revive, restart, reboot restore, a chat's next turn).

### Projects

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/projects` | Projects. A `404` means the daemon has no projects feature. |
| POST | `/v1/projects` | `{name, kind, brief, cwd?, contextWindow?, budget?}`: start a project and its lead session. `kind` is `software`, `infra`, `hardware`, `docs`, `research` or `other`. `contextWindow` is the context ceiling of its sessions (below); absent means 400000, `null` leaves Claude Code's own, and anything else that is not a whole number from 100000 to 1000000 is a `400` saying so. `budget` is a soft weekly budget, `{weeklyUsd}` or `null` (below); absent means none. |
| GET, PATCH | `/v1/projects/<id>` | View or change one. `PATCH` needs the current `rev`; an archived project refuses every change with `409` (reopen it first). `contextWindow` may be changed there (the same values as on create, `400` otherwise) and applies to sessions launched after it: a running session keeps its window, and its context figure, until it is launched again (a restore, a reopen, a restart). `budget` may be set, changed or cleared there with the same values as on create (`400` otherwise); a project row carries it as `budget` (`{weeklyUsd}` or `null`). |
| DELETE | `/v1/projects/<id>` | Delete it. `?end=graceful` (or `{end: "graceful" \| "now"}`) also ends its sessions. The record is gone either way; an ended project cannot be reopened. |
| POST | `/v1/projects/<id>/reopen` | Reopen a project the person archived (or the daemon did: its lead was gone). It becomes `active` (`endedAt` and `endedReason` cleared, `rev` + 1) with its members rebuilt from the records it kept: for every role it had (its manifest's, `formerMembers`, any member still on the record), the newest row recorded for that role. A member that left on purpose (`reason` `ended` or `removed`) is not brought back. Then the lead and every member whose session is not running are started again on their own conversations, in the project's launch shape; one already running is left as it is. A conversation that already runs under another name (another tmux session, or a Claude process outside tmux) is looked for before anything is written: the lead's is a `409` naming where it runs; a member's keeps that member out of the roster (kept in `formerMembers`, its conversation id included) and is named in `elsewhere`. Answers `{project, restored, missing, notResumable, failed, elsewhere}`: `restored` the sessions started (names), `missing` the roles with nothing recorded (none is invented), `notResumable` the restored sessions started fresh because their conversation is gone from disk, `failed` the ones that could not be started, `elsewhere` the members not brought back because their conversation runs under another name. `409` for a project that is not archived, while another reopen of it is running, when another open project now has one of its sessions, or when the lead's conversation runs elsewhere; `503` when no tmux server can be had, or tmux will not say which conversations run. Every refusal leaves the record unchanged. |
| GET | `/v1/projects/<id>/reports` | The reports members filed with huginn's `report` tool, newest last (at most 50): `{reports: [{id, role, name, claudeName, at (ms), summary, path, urgent, deliveredAt, unconfirmed}], undelivered, notices: [{role, kind, at}]}`. `unconfirmed` (boolean) is true for a report whose digest was typed to the lead but whose send could not be confirmed: it counts as delivered and is never typed again, but stays unread: the lead's plain `reports` pull hands it over. `notices` are the watch's lines waiting for the lead's next digest that are still true (`kind` is `quiet`, `stalled`, `waiting`, `ended`, `lost` — lost with the tmux server and being brought back — or `kept` — lost with the tmux server and waiting for `POST /v1/sessions/restore` — or `budget`, the project's own line about its soft budget, whose `role` is `null`). `undelivered` counts a report in a digest still waiting for the lead's turn. Report text is a peer session's, not the owner's. `404` for an unknown project. |
| GET | `/v1/projects/<id>/dashboard` | Live totals and per-member state. The answer leaves within about a second: a member whose transcript is still being read carries `pending: true` with its last known numbers (or zero), `pending` counts such members, and the next poll has the rest. What each member costs: `requests` (distinct API calls, counted once each like the token totals; Claude Code's `<synthetic>` records are none), `avgContext` (context tokens per request: input, cache read and cache write), `messagesIn` (one `<cross-session-message>` enqueue per message received), `messagesOut` (one `SendMessage` call per message sent), `reportsFiled` (the reports it filed among those the store keeps, the newest 300), `compactions`, and `spendShare` (its share of the project's estimated spend, a number from 0 to 1, not rounded for display: a whole number of 2^-40ths of the whole, within 1e-12 of the ratio; the apps round it and say "under 1% of the spend" for a share between 0 and 0.01; the shares never add up to more than 1, in whatever order they are added; `0` only when the member spent nothing, or the project spent nothing; `null` while its transcript has not been read). `totals` carries `requests`, `avgContext` (weighted by requests), `messagesIn`, `messagesOut` and `reports` (the reports the store keeps, the newest 300) for the project. `budget` is `null`, or for a project with a soft budget `{weeklyUsd, weekStart (ms), spentUsd, percent}`: `weekStart` and `spentUsd` are `null` until the week's first look, `percent` is whole percent rounded down. It also carries `unpriced: true` when some of the week's use is of a model the daemon's price table does not know (counted as $0 in `spentUsd`), `incomplete: true` while some member's conversation could not be read in full (a folder or file of it failed for a reason other than its absence: what could be read is counted, and the rest waits for a look that can read it), and `stale: true` when the daemon's last look could not be kept (its ledger could not be written; the figure is the one before it) or its ledger cannot be read (unreadable, or past its size cap: `weekStart`, `spentUsd` and `percent` are then `null`, since the last figure is not known; this is not "not measured yet"); each is sent only when true. |
| POST | `/v1/projects/<id>/spawn` | `{approve: true, manifestRev}`: approve the lead's proposal and create its members. |
| POST | `/v1/projects/<id>/discard` | Send a proposal back to the lead. |
| POST | `/v1/projects/<id>/approve-change` | `{rev, token}`: carry out the roster change the lead proposed for a running project (see `pendingChange` below). Added roles are spawned, removed ones are asked to wrap up (never killed), re-roled ones are told their new task; the lead is told. Both fields are required (`400` without). `409` with the current project when `rev` is not the change on offer, or when `token` is not the token of the change now waiting — the lead rewrote its block after the card was drawn; redraw from the project returned. |
| POST | `/v1/projects/<id>/decline-change` | `{token?}`: drop the pending roster change and tell the lead. With a `token` that is not the current change's, `409` with the current project, as approve. |
| POST | `/v1/projects/<id>/message` | `{from, to, text}`: pass a message from one member to another. |
| POST | `/v1/projects/<id>/members` | `{name?, role}`: add a running session as a member (a record edit; nothing is launched); its row's `claudeName` is the name Claude Code registered for it, or the `<slug>/<role>` label when it has none, and `claudeNameNative` says which (see Roster). `{role, description, spawn: true, cwd?, model?, effort?, context?}`: create a NEW member in a running project, the way an approved manifest does; `description` is its whole first message. Both respect the member limit. |
| PATCH | `/v1/projects/<id>/members/<role>` | `{label}`: give any member, the lead included, a display name the apps show; trimmed, at most 40 characters, no control, direction, zero-width, separator or tag characters; `""` or `null` clears it. A record edit and nothing more: nothing is typed into a session, and the tmux name, the peer address and `claudeName` never change. Every member row carries `label` (text or null). Sent together with `description`: 400. |
| PATCH | `/v1/projects/<id>/members/<role>` | `{description}`: give a member a new task; it is typed into the member, framed as owner-approved. When the member's context is 100k tokens or more, `/compact` is typed first and the task follows once the compaction is in its transcript (or after three minutes, whichever comes first). The role word itself cannot change while the session runs (`409`). |
| DELETE | `/v1/projects/<id>/members/<role>` | Remove a member from the record; the session keeps running. With `?end=1` (or `{end: true}`) the member is asked to wrap up and end (the soft-end) and stays in the record, with `endedAt` set, until its session is gone. `end=now` is refused: a member is never ended outright. |

**Context ceiling.** Every project session is launched with `--autocompact <tokens>`, so it
compacts there instead of near the end of a 1M window. The ceiling is the session's own `context`
(a manifest session, or the owner's direct add, may set one), else the project's `contextWindow`
(`null` leaves Claude Code's default). Both are whole numbers from 100000 to 1000000. On the
owner's direct add anything else but `null` is a `400`; in a manifest the lead wrote, a whole number
outside that range is brought into it and anything else is `null`. A project written before the
ceiling existed has no `contextWindow` and is launched as before, without the flag, until one is
set. The flag is passed at every launch of a project session — the lead's, every spawn (an approved
manifest or roster change, the owner's direct add) — and again at every relaunch, because a resumed
conversation does not keep it: a reboot's restore, the restore after a lost server and `POST
/v1/sessions/restore`, a reopen, and a restart onto a new runtime. An adopted member, which appd
did not launch, is brought back by those restores on the plain `claude --resume <id>` with the flag
added (no persona; its `--name` is the address recorded at adopt); a restart onto a new runtime replays the command line it
was started with, its `--name` replaced by that address. It is passed only on a Claude Code
that takes it (2.1.304 or later); an unknown version is launched without it. A session outside every
project never gets it. A project row carries `contextWindow` and `lead.contextCeiling`, and every
member row `context` (its own setting) and `contextCeiling` (what its running session was launched
with, `null` for none). `contextCeiling` is written when a launch succeeds and only when it changes,
so a project's `rev` moves for it only then; the `200` of a reopen carries the record as it stands
after its sessions are back, that write included.

**Reports and the lead's digest.** A member files a result with the `report` tool of huginn's
MCP server (`{summary, path?, urgent?}`), and the lead can read its reports with the `reports`
tool (`{all?}`). Both go through a spool under the state directory (`.reports/<session>/`), and the
daemon answers within a second. A request counts only while the process it names holds it open
and runs inside a pane of the session its spool folder names; one parked under another session's
name, a link, a non-file or a request over 16 KiB is refused unread. Only a member of an active or
paused project may file a report (not its lead, not a member winding down, not one lost with its
tmux server until it is restored) and only the lead may read them. The daemon types the lead one
`[Huginn] Project digest` when the lead is idle and the oldest item has waited 20 seconds; an
urgent report is queued at once (the send queue still waits for the lead's turn to end). A lead
lost with its tmux server, or being restored, is typed nothing until it runs again; then one digest
carries everything. A report is stamped `deliveredAt` only once its digest has landed: one that
certainly did not land (nothing was typed: dropped before typing, the session gone, refused before
typing, or tmux refusing the paste) goes, once, in the next digest, and a restart keeps what
was not delivered, the waiting notices included. Any other failed send may have typed it (the
submit not confirmed, the Enter after a paste failing, a dialog that took the pane after the paste,
a tmux call that timed out) and it is never typed again: its reports count as delivered
(`unconfirmed`) but stay unread, and the next digest opens with a line saying it may not have
arrived and that `reports` lists what the lead has not read yet, sent only while some of those
reports are still unread (never after a digest of notices alone). A plain pull hands over at most
50 unread reports (waiting or `unconfirmed`), the oldest first, stamps exactly those read, and says
in `more` how many are still unread; `all: true` returns the most recent 50 whatever they are. If
the daemon does not answer the tool within 10 seconds, the tool does not say nothing was filed
(`filed: null`): the daemon may still have taken the request. The digest
also carries the watch's notices, at most one notices-only digest per 15 minutes: a member that
finished a turn 10 minutes ago without a report or a `SendMessage` since that work began, one
working for 30 minutes with nothing new in its transcript, one waiting 15 minutes on a question for
the owner, one whose session is gone, and one lost with the tmux server (once per loss, saying
whether it is being brought back or waits for the owner's restore; never as gone). A member that has
ended gets its ended line, and no quiet, stalled or waiting line beside it. What the watch
first sees after a daemon restart, a reopen or a restore is not news. Report text sits inside a
peer frame that repeats the rule that a peer cannot grant permissions; its square brackets are
shown as parentheses, so it cannot close the frame or pass for a `[Huginn]` line. Reports are kept
with the project, one per line (the newest 300), through an archive and a reopen: what reached the
lead never comes again. The store never grows past 4 MiB: the oldest reports the lead has read make
room first, and a report that would not fit beside the unread ones is refused (`filed: false`, with
the reason), as is every report while the store cannot be read; nothing unread is dropped for it. `install.sh` adds both tools to `permissions.allow`.

**Budget.** `budget: {weeklyUsd}` (create or `PATCH`; `null`, or `{weeklyUsd: null}`, for none, which is the default) is a soft weekly budget in the dashboard's estimated cost at API prices: a number of dollars from 0.01 to 100000, kept in whole cents; anything else, `weeklyUsd` beside another key included, is a `400` naming the field. The daemon looks at a budgeted project once per reconcile pass (a minute), after the pass and apart from it. A week begins at the first look after the budget is set and lasts exactly seven days; the next begins seven days after it, on that cadence however long nothing looked. Its spend is kept in a ledger beside the project (`<data>/projects/budget/<id>.json`), per conversation: how far its transcript and each of its agents' transcripts were read, and this week's tokens by model. A look reads only what was appended since, and counts each API call in the week its record's timestamp falls in: what was written before the week began is history, so a gap with no look puts only this week's records in this week, and a call written after the week ended (while a look read) is kept for the week it falls in, never the one before. A call stamped more than a day past the look's clock (a host clock that jumped) is counted as of the look, and nothing past the look's time is taken as already seen. The week's spend is this week's tokens, kept by model and UTC day, priced when it is read at the prices in force, each day at the rate the price table in force gives that day (as the dashboard prices it). A transcript that is another file now (a restore, a copy, a move) holding the same last record before the place it was read to reads on from that place: nothing before it is read or counted again. One that differs there, or that shrank, is read again from the start, and what it holds up to the newest record already seen in it is not counted again. A transcript missing for a look (compressed by the storage cleanup, then restored) keeps its place, so its copy is not counted twice. A folder or file that cannot be read for a reason other than its absence (the agents' folder, the transcript, one agent's transcript, or a read that fails partway) keeps its place as it was until a later look can read it, while the rest of the conversation is read and counted; meanwhile the dashboard's `budget` says `incomplete: true` (through the week's turn, until a look reads that conversation with nothing held back), and nothing already counted is read again. The ledger never grows past the size the daemon reads back (8 MiB): the conversations that ended before the week began are let go first, and if it would still be too big the last one is kept, nothing is said, and the dashboard's `budget` says `stale: true` until it fits. So a member that leaves the record still counts until the week ends, one lost and restored on its own conversation (or brought back by a reopen) is one entry, one restored without it is another conversation, and a session adopted mid-week counts its records from the week's start. The first time in a week the spend reaches 50%, 80% and 100% of the figure in force, the lead gets a `[Huginn]` line (in its next digest, never typed at it while it works; a drafting or proposed project's lead once the project runs) and the owner a [`project_budget`](#push-project_budget) push: one line and one push a look, with the highest threshold reached. Each is said once a week, and a restart, a reopen or a restore does not say it again. Nothing is ever stopped or slowed. Clearing the budget ends its week; setting one where there was none starts a new week at the next look; a new figure keeps the week and is judged on its own: every threshold the spend has not reached under the new figure may be said again, and one the spend is already past under it and that was not said is said at the next look.

**Roster.** Each member's persona lists its peers by the name each answers to: `<slug>/<role>` for a
member appd spawned, the name Claude Code registered for an adopted one (its `claudeName`, with the
role beside it in parentheses). An adopted member's row says where its `claudeName` came from:
`claudeNameNative` is `true` when it was read off Claude Code's native registry at adopt, and `false`
when the session had no registered name and `claudeName` holds the `<slug>/<role>` label, which is not
its address (it may be the address of the member the adopt replaced, still running). It is `null` on a
row the adopt route did not write: a spawned member, or a row from before the field. An adopted member
is listed only when `claudeNameNative` is `true`; a label, or an adopted row from before the field, is
left out. A re-role does not change this: the field stays what the adopt wrote. A recorded name that is
not letters, digits, `_`, `.` and `-` in one or two parts around a single slash is never echoed: that
peer is left out of the list. When members are added, ended or dropped, every running member is typed
one `[Huginn]` line with the new list.

A project row (`GET /v1/projects`, and `row` in the detail) carries `pendingChange`: `null`, or
the roster change the lead proposed for a running project, waiting for Approve or Decline:

```
pendingChange: {
  rev: int,                    // the manifest rev this becomes when approved; pass it to approve-change
  token: string,               // 64 hex (a whole sha256) of {added, removed, changed, summary}; pass it to approve-change.
                               // Opaque: compare it, never assume its length.
                               // The rev is the same for every proposal until one is applied; the token changes
                               // whenever the words on the card do, so a stale card cannot approve a rewritten block
  summary: string | null,      // the lead's one line
  added:   [ {role, firstPrompt, cwd, model, effort, mode, context?} ],   // spawned on approve; context only when set
  removed: [ {role} ],                                          // asked to wrap up on approve
  changed: [ {role, firstPrompt} ],                             // told the new task on approve
  problem: string | null,      // set when the change cannot be applied as proposed (the member limit); approve answers 409 with it
  receivedAt: unix seconds
}
```

The lead proposes a change by writing its manifest block again, describing the roster it now
wants; the daemon diffs it against the running members. A block that changes nothing proposes
nothing. The project's `status` stays `active` while a change waits.

A project record (`GET /v1/projects/<id>`'s `project`) also carries `formerMembers`: the members
taken off its roster, oldest first, at most 50. Each is the member's row as it was (`role`, `name`,
`claudeName`, `claudeNameNative`, `sessionId`, `cwd`, `model`, `effort`, `mode`, `context`,
`contextCeiling`, `firstPrompt`, `spawnedAt`, `endedAt`)
plus `droppedAt` (unix seconds) and `reason`: `gone` (its session was gone and nobody had asked it to
end), `ended` (it had been asked to wrap up), `removed` (the owner removed it from the record)
 or `replaced` (a new member took its role). A record
written before this field existed has none; `POST …/reopen` then brings back the lead only and
lists every member role as `missing`.

### Devices

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/devices` | Enrolled devices, their scopes and when they were last seen. |
| GET | `/v1/devices/<id>` | One device. |
| PATCH | `/v1/devices/<id>` | `{watch: true \| false}`: alert when this device stops checking in. |
| DELETE | `/v1/devices/<id>` | Unenrol it: stop offering it work. |

`POST /v1/devices`, `POST /v1/devices/<id>/beat`, `GET /v1/devices/<id>/work` and
`POST /v1/devices/<id>/work/<runId>/events` are the device runner's own protocol, used by huginn
core. They are not meant for scripts.

### Hosted apps

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/apps` | Web apps listed in Huginn, with the kinds a new one can be. |
| POST | `/v1/apps` | Add one. The daemon checks it is reachable from every address its clients use, and refuses with `422` and the firewall rules that would fix it when it is not. |
| PATCH, DELETE | `/v1/apps/<id>` | Change or remove one. |
| POST | `/v1/apps/<id>/probe` | Check it again now. |
| GET | `/v1/apps/<id>/icon` | Its icon. |
| PUT | `/v1/apps/routes` | `{addrs, name?}`: the addresses this client reaches the server on (keyed by `X-Huginn-Client`), and the client's name for itself. Each address becomes one every app must answer on; a failing one is listed with `pinnedBy`, the clients that saved it. |
| DELETE | `/v1/apps/routes/<addr>` | Forget an address every client reported, so apps no longer have to answer there: for a retired address. A client that still saves it reports it again at its next launch. `404` when no client reports it. |

`/v1/consoles` and the paths under it are a deprecated spelling of `/v1/apps`.

### Scratchpads

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/scratchpads` | Scratchpad pages. The first call creates **Main**. |
| POST | `/v1/scratchpads` | `{name, content?}`: create a page. |
| GET, PATCH, DELETE | `/v1/scratchpads/<id>` | View, save or delete a page. `PATCH` needs the current `rev`; a stale one gets `409` with the current page. Main cannot be renamed or deleted. |

### Notifications

| Method | Path | What it does |
|---|---|---|
| GET, POST | `/v1/alerts` | Server-sent alerts through the relay script: `{enabled, mode: "fallback" \| "always"}`. `GET` also returns `hold` (`{since, until, by}` in epoch seconds, or `null`) and `held`, the number of alerts a hold is keeping back. |
| POST | `/v1/alerts/hold` | `{seconds, by?}`: hold announcements for `seconds` (1 to 120), for a display that mirrors a phone's notifications and is showing Huginn itself; `by` (up to 40 characters) names the holder in the log. Begins a hold or extends the live one, so the holder repeats the call while it is showing. While a hold is live, session, project and chat alerts are decided as usual and kept back, and a phone registered for push is answered on `GET /v1/watch` with the digest from when the hold began, so it posts nothing of its own; other clients see every change. Answers `{hold: {since, until, by}, held: [{key, kind, subject, title, text, at}]}`, `held` being what is kept back, for the holder to show itself. A hold repeated without a break for 10 minutes ends on the call that crosses it, which answers `{hold: null, released: true, held}`; the next call begins a new one. When a hold ends, what was kept back is sent if it is still true. `400` when `seconds` is not a number in range or `by` is not a string. Not kept across a restart; what is kept back is. |
| DELETE | `/v1/alerts/hold` | End the hold now, if there is one, and send what it kept back: `{hold: null, held}`, with `held` as it stood before sending. |
| GET | `/v1/push` | Whether push is set up, and the registered phones (never their tokens). |
| POST | `/v1/push/register` | `{installId, token, model?}`: register a phone for push. |

### Desktop updates

| Method | Path | What it does |
|---|---|---|
| GET | `/v1/desktop-kt/manifest` | An update feed for older desktop releases. Current releases update from GitHub. |
| GET | `/v1/desktop-kt/<file>` | A file from that feed. |

### Push: a waiting session request

A session waiting on its own `start_session` request reads `attention` while the request waits, so it gets the ordinary `session_attention` push, once, and a `session_resolved` when the request is answered or expires. Built from a question of kind `session`, that push carries **no buttons**: `options` is empty, as for `project_change` below, and the text names the directory and who asked (`session <name> asks to start a session in <directory>`). The prompt Start would paste fits only on the card, so the notification opens the session and the card answers. A client must not draw Start or Decline from this push, whatever `options` a daemon sends; `POST .../answer` refuses a session request by row anyway.

A chat has no `attention` state, so a request from a chat is its own push, `chat_attention`: `subject` is the chat id, `title` is `<chat title> needs you` (`A chat needs you` for an untitled chat), `text` the request's line (`a chat asks to start a session in <directory>`), `fingerprint` the request's content token, and `options` empty. It is sent once per request, through the same channels as `chat_finished` (Telegram carries it too when push reaches no device), and nothing is sent when the request is answered or expires. Like the session push it has **no buttons**: it opens the chat, whose card (`GET /v1/chats/<id>/questions`) answers.

A session that asks which account it goes on with (Claude Code's `This session belongs to another account`) gets its `session_attention` push with **no buttons** too: the rows of that question are the person's e-mail addresses, so `options` and `fingerprint` are empty, and `text` says only that it asks (`Claude Code session <name> was started with another account, and asks how to go on.`). The notification opens the session, whose `GET .../screen` has the question with its rows.

### Push: sessions stopped over their account

A session that reads `needs: "account"` (see [A session stopped over its account](#a-session-stopped-over-its-account)) is announced once per stop, about a minute after it stopped, together with every other that stopped in that minute, in one push of the kind `sessions_stopped`. What stops after that is in the next one, ten minutes later at the earliest, which names those that were announced and still stand stopped as well, behind the new ones: a client gives these pushes one place, where the later takes that of the one before. **No buttons**: `options` and `fingerprint` are empty, and no address is in the text.

- Several: no `subject`, `title` `<n> sessions need you`, `text` e.g. `3 Claude Code sessions stopped: a, b, c. They were started with another account. Your next message to each brings up the question of how it goes on.` It names ten at most (`… and 3 more`). Where at least two of them were started with the same account, and one answer would set every one of them going, it goes on: `Answer one of them with "Continue, and don't ask again", and the others from that account go on by themselves.`
- One alone has the session as its `subject`, the `title` of any session that needs its person, and `text` `Claude Code session <name> stopped: it was started with another account. Your next message to it brings up the question of how it goes on.`
- Where a login was refused for another reason, the text says so instead: `Claude Code session <name> stopped: it could not go on with its sign-in. The last line of its conversation says what to do.`, or `They could not go on with the sign-in they were started with. The last line of each conversation says what to do.` for several.
- Where the next message brings up no question, because the server is back on the account they were started with or that question was answered for good, the text says `Your next message to it sets it going.` (`to each`). Where that is so for some of several, it says `Your next message to each sets it going, or brings up the question of how it goes on.`

One that goes on before its push, or by itself after such an answer, is not announced, also while it waits for its turn. When nobody has gone on for five minutes, those that are still in line are: with `They will go on by themselves, but not while new work is held or the account's usage is nearly used up. Your next message to each sets it going at once.` while that is what holds them, or else, where a draft or a program in front holds one of them, `It should go on by itself, but could not so far. Your next message to it sets it going.` So are those that would be asked after all, after another switch, and one that still stands stopped two minutes after the last of these messages; where they had been announced before the answer, they are announced again. One that asks its question gets the push of that question, whether its stop was announced or not: the message that brought it up may have been another session's. Telegram carries the notice of the stops when its own push reaches no device, also while an app checks in: that is no sign that anybody was told of these. One that reached nobody is tried again every minute, for as long as the sessions stand stopped, and is in the journal once. An alert hold keeps it back like the others. Which stops were announced is kept with the alert state, so a restart of the daemon announces none again. A client that does not know the kind posts it as a plain notification.

### Push: `account_switch`

Sent when the daemon has switched the account by itself, whatever `/v1/alerts` says; Telegram carries it when push reaches no device. `title` is `Switched Claude account`, `subject` the login that is active now, `text` why, and what becomes of the sessions that run, e.g. `a@example.com hit 95% (5-hour) — now on b@example.com at 12%. 2 running sessions (build, docs) will stop at one of their next steps, and then ask how to go on. 1 more may. 1 on an older Claude Code keeps the old account until it restarts.` It names a session (ten at most) when its Claude Code is 2.1.339 or later, the last `session-owner` record in the last 8 MB of its transcript names another account, and that pair of accounts was not answered with "don't ask again"; it counts one of which that is not known. A choice made for one session alone is written nowhere, so such a session may be named although it goes on. It is sent as soon as that is known, two minutes after the switch at the latest.

### Push: `storage`

Sent when a new cleanup report shows the disk at or over `notifyPercent`, or at least `notifyReclaimableBytes` that can be freed, at most once every 24 hours (a restart does not send it again). `title` is `Huginn server storage`, `text` e.g. `Disk 92% full. 38 GB can be freed — open Server storage to choose.`; no buttons. It opens Settings, Server storage.

### Push: `device_paired`

Sent once for every successful `POST /v1/pair/redeem`, never for a refused one. `title` is `A new device paired with Huginn`, `subject` the client address the redeem came from, `text` names that address and the time (UTC) and says to replace the token if the pairing was not yours; `options` is empty (**no buttons**). Telegram carries it when push reaches no device. It never contains the code or the token.

### Push: `share_request`

Sent once when a session's screen-share request is offered (never for a share you started on a client).
`subject` is the session, `title` `<session> asks for a screenshot` or `<session> asks to watch your
screen`, `text` `<session> asks to see your screen. Its reason: <reason>` (the session's words as a labelled
line, never inside quote marks of huginn's, so nothing in them can close a frame; they hold no quote mark
either), `options` empty (**no buttons**:
Accept happens on the card, which the watch digest's `shares` draws), `payload: {shareId, session, kind,
reason}`. No frame data and nothing secret. A push that fails is logged; the share is offered all the same.
It goes out **even under an alert hold**, on purpose: a card lives 120 s and a hold can last 10 min, so a held
request would expire before the person saw it. The digest's `shares` are live under a hold too.

### Push: `sessions_lost`

Sent about the [sessions lost with their tmux server](#sessions-lost-with-their-tmux-server), push only; no buttons, no `subject`. An automatic restore sends two per loss: when it starts (`title` `Terminal server stopped`, `text` e.g. `The terminal server stopped (noticed at 3:07 PM, out of memory). Bringing back 21 sessions on their own conversations, smallest first.`) and when it ends (`title` `Sessions restored`, `text` e.g. `21 of 21 sessions are back.` or `19 of 21 are back; 2 could not be recreated: a, b.`, naming a session that came back without its conversation, the ones running again already, the ones held because their conversation still runs elsewhere — `a is held: its conversation still runs in pid 4242` — and the ones still kept). The restore after a reboot sends one only when it leaves sessions down (`title` `Sessions after the restart`), naming every session: the ones back, the ones of them that came back without their conversation, the ones kept and the ones held — a held session is never offered as one that can be brought back (`text` e.g. `After the restart, 19 of 21 sessions are back: a, b, c, d, e, f, g, h and 11 more; 1 is kept and can be brought back: x; y is held: its conversation still runs in the session z.`); one that brought every session back sends none. A loss that is not restored by itself sends one (`Terminal server stopped`): a clean stop (`The terminal server was shut down (noticed at 3:07 PM). 2 sessions are kept and can be brought back.`), a loss less than 30 minutes after the last automatic restore began, or one no server could be started for. A server that was in no unit sends none. A client that does not know the kind posts it as a plain notification.

### Push: `project_budget`

Sent the first time in a week a project with a soft budget reaches 50%, 80% or 100% of it (see **Budget** under Projects), push only; **no buttons** (`options` is empty). `subject` is the project id, `title` `<project name> — <percent>% of its weekly budget`, `text` e.g. `About $40.10 of $50.00 this week (estimated). The lead hears it in its next digest; nothing is stopped.` (for an active or paused project; a drafting or proposed one says `The lead hears it once the project runs; nothing is stopped.`, and one with no lead `Nothing is stopped.`), `payload: {projectId, percent, spentUsd, weeklyUsd}`, and `fingerprint` `<project id>:budget:<week start>:<50|80|100>`. Two thresholds reached in one look send one push, with the higher. It carries nothing but the project's name and id and the numbers. A client that does not know the kind posts it as a plain notification; the apps do (opening the project from it is not wired yet).

### Push: `project_change`

Sent when a lead proposes a roster change. `payload: {projectId, rev, token}` (`changeRev` duplicates `rev`); `options` is empty — the push carries **no buttons**. The text Approve would type into members (the lead's new task for a re-roled role, the whole first prompt of an added one) fits only on the project page's card, so approval happens there: `POST /v1/projects/<id>/approve-change {rev, token}` and `POST /v1/projects/<id>/decline-change {token}` are the page's calls, and the push's `text` says to open the project. A client must not draw Approve from this push, whatever `options` a daemon sends. The `fingerprint` carries the token, so a proposal the lead rewrote is a new notification, not an update of the one being read.

### Push: a project's sessions

A project session is the lead or a member of a project that is not archived: a `GET /v1/sessions` row whose `project` is set. A project's sessions hand work to one another, so they are announced as one project:

- **No `session_finished`** for a project session, lead or member. Any other session still gets one when a run of at least 5 minutes ends, unless a terminal was attached to it while it ran.
- **`project_idle`**, once per working burst of the project. A burst starts when any of its sessions starts running and ends when every one of them has been quiet, neither `running` nor `attention`, for 5 minutes; a session that runs again sooner extends the same burst. The push is sent when the burst ends, and only if it worked at least 5 minutes, from its first run start to the last moment any of its sessions was running. `subject` is the project id, `title` `<project name> is idle`, `text` `Worked <duration>; <roles> ran.` (the roles that ran, in the order they first ran, the lead as `lead`: `Worked 42m; lead, guide, vault ran.`), `options` empty (**no buttons**) and `payload: {projectId}`: a tap opens the project. It goes through the same channels as `session_finished` (Telegram carries it when push reaches no device) and is not withheld for an attached terminal. Nothing is sent for a project archived or deleted before its sessions went quiet. A burst rides the alert watcher's saved observation, so one open across a daemon restart is kept; switching alerts on starts afresh and announces nothing already true.
- **`session_attention`** for a project session keeps its `subject` (the session name, so a tap opens that member) and its `text`; its `title` is `<project name> · <role> needs you`, `lead` for the lead. Any other session's is `<name> needs you`.
