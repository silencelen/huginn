# Slash-command menu captures

Real `tmux capture-pane -p -e` output from throwaway `claude` sessions in a neutral folder. The
first set (the `-80x24` files without `exiting` in the name): 80x24, session name `fixcap`, every
hook off, after one short turn and a resume. In the `exit-inline-v3*` and `exit-fullscreen-v3*`
ones `/exit` is typed into the idle box, no Enter yet; Enter on each of those menus runs `/exit`
(the process ends), which was checked on every capture. The `idle` and `cleared` ones have no
menu, as their rows say. The later captures (the 100x32 menu and every `exiting` file) come from
other throwaways with a full settings file and its hooks on, as their rows say. Read by
`quit-slash-menu.test.js` and `quit-slash-menu-world.test.js`. They live here, not in
`../prompts/`, because the prompt sweeps hold every capture there to being a dialog.

| file | shape it pins |
|---|---|
| `exit-inline-v322-80x24.txt` | **2.1.322 (2026-12-22)**, the inline renderer (`CLAUDE_CODE_DISABLE_ALTERNATE_SCREEN=1`; most long-running sessions draw this way): the box sits under the last message, `❯` + NBSP + `/exit` between its rules, and the menu takes the rows UNDER the box, the mode hint's among them: `  ❯ /exit   Exit the CLI` highlighted, then `    /context` and `    /usage-credits` with their descriptions, one wrapped onto a deep-indented line; blank rows after. Read as it is, the highlighted row is a dialog's (`a dialog opened before the Enter`). |
| `exit-inline-v355-80x24.txt` | **2.1.355**: the same shape; a `✉ You've got mail` line at the top, `/context` described as `Show what fills the context`. |
| `exit-fullscreen-v322-80x24.txt` | **2.1.322**, the fullscreen renderer (`"tui": "fullscreen"`): the box pinned to the bottom with the mode hint under it, and the menu drawn ABOVE the box, where nothing reads it as a dialog. |
| `exit-fullscreen-v355-80x24.txt` | **2.1.355**: the same, fullscreen. |
| `idle-inline-v355-80x24.txt` | **2.1.355**, the same throwaway's inline screen with the box EMPTY: the labelled top rule, `❯` + NBSP, the mode hint under the bottom rule. With `exit-inline-v355-80x24.txt` it draws the stand-in pane of `quit-slash-menu-world.test.js` (the whole quit path lifted): idle, then `/exit` typed and its menu. |
| `exit-inline-cleared-v322-80x24.txt` | **2.1.322**, the inline throwaway right after C-u was sent with `/exit` and its menu up (the restart's clear of its own /exit): the box empty, the menu gone, the mode hint back under the box, and 2.1.322's `Ctrl+Y to paste deleted text` under it. The `❯ /exit` / `⎿ Goodbye!` rows higher up are an earlier quit's, in the conversation. The process stayed up; `/exit` + Enter then quit it. |
| `exit-inline-cleared-v355-80x24.txt` | **2.1.355**: the same, after C-u: the box empty, the menu gone, the hint back. |
| `exit-inline-v355-100x32.txt` | **2.1.355**, the inline menu at 100x32 in a throwaway with no conversation yet (session name `diag`, a full settings file and its hooks on): the descriptions start at column 38 and `/usage-credits`' wraps there. The working folder in the banner is renamed (`/tmp/demo-proj`), nothing else changed. |
| `exit-inline-exiting-v322-80x24.txt` | **2.1.322**, the inline view about 0.2 s after the Enter on that menu, the process still running (with a full settings file and its hooks on): the last frame (box and menu) stays drawn and Claude Code's own `Resume this session with:` and the `claude … --resume <id>` line come at the bottom. Every capture from about 0.1 s after the Enter until the shell's prompt (about half a second) had this shape. Read as it is, a dialog: appd 3.30.12 held its restart on it while the /exit ran, and the session was left at its shell. |
| `exit-inline-exiting-v355-80x24.txt` | **2.1.355**: the same. |
| `exit-inline-exiting-v322-100x32.txt` | **2.1.322** at 100x32 (the description wrapped at column 38): the same exit frame; two earlier quits of the conversation higher up. |
| `exit-inline-exiting-v355-100x32.txt` | **2.1.355** at 100x32: the same. |
| `exit-fullscreen-exiting-v322-80x24.txt` | **2.1.322**, the fullscreen view about 0.2 s after the Enter: it has left its screen, and only the two exit lines show. No dialog to any read. |
| `exit-fullscreen-exiting-v355-80x24.txt` | **2.1.355**: the same, fullscreen. |

The `exiting` captures come from resumed throwaway conversations, with a full settings file and
its hooks on, captured every 0.1 s from the Enter until the shell's prompt.
