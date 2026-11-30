'use strict';
// A pane's directory as tmux states it, once the pane has had time to get there.
//
// tmux reads `#{pane_current_path}` off the pane's process (/proc/<pid>/cwd),
// and that process starts in the tmux server's own directory and changes into
// the asked one a moment later: read at once on a slow runner, it was still the
// server's (CI, 2026-11-29/30). [read] → tmux's answer. Resolves to [want] as
// soon as tmux says so, or to whatever it still says after [ms].

async function paneDirectory(read, want, ms = 10_000) {
  const deadline = Date.now() + ms;
  for (;;) {
    const now = String(read()).trim();
    if (now === want || Date.now() > deadline) return now;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
}

module.exports = { paneDirectory };
