# Mode-hint captures (composer panes, not dialogs)

Real `tmux capture-pane -p -e` output from a throwaway `claude` session in a neutral folder,
80x24. These are ordinary idle screens: a closed prompt box with Claude Code's mode hint under
it. They live here, not in `../prompts/`, because the prompt sweeps
(`quit-working-row-fix3.test.js`, `quit-working-row-n4.test.js`) hold every capture in that
folder to being a dialog, apart from a fixed list of exceptions.

| file | shape it pins |
|---|---|
| `agent-switcher-idle-80.txt` | **2.1.355**: an idle session after one turn. The box's top rule carries the session's name (`──── fixcap ─`), and the mode hint ends in `← 1 agent`, the agent switcher (2.1.316 drew `← for agents`), on every hint row whatever runs. |
| `agent-switcher-shell-80.txt` | **2.1.355**: the same with a `run_in_background` shell: the hint reads `⏸ manual mode on · 1 shell · ← 1 agent · ↓ to manage`, so the shell keeps its own count. |
