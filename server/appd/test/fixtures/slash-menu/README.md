# Slash-command menu captures

Real `tmux capture-pane -p -e` output, 80x24, from a throwaway `claude` session in a neutral
folder (session name `fixcap`), every hook off, after one short turn and a resume: `/exit` typed
into the idle box, no Enter yet. Enter on each of these menus runs `/exit` (the process ends);
that was checked on every capture. Read by `quit-slash-menu.test.js` and `quit-slash-menu-world.test.js`. They live here, not in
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
