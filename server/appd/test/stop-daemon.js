'use strict';
// Stops a daemon a test started, and resolves once it has exited.
//
// A teardown that sent SIGTERM and removed the scratch folder straight after
// raced the daemon's own shutdown, which still writes there: on a slow runner
// the removal met a file made after it had emptied the folder, and the whole
// test file failed with ENOTEMPTY (CI, 2026-11-30). The folder goes after the
// daemon. A daemon still there after [ms] is killed outright.

async function stopDaemon(child, ms = 10_000) {
  if (!child || child.exitCode !== null || child.signalCode !== null) return;
  const gone = new Promise((resolve) => child.once('exit', resolve));
  const within = (t) => new Promise((resolve) => {
    const timer = setTimeout(() => resolve(false), t);
    gone.then(() => { clearTimeout(timer); resolve(true); });
  });
  try { child.kill('SIGTERM'); } catch { return; }
  if (await within(ms)) return;
  try { child.kill('SIGKILL'); } catch { return; }
  await within(5_000);
}

module.exports = { stopDaemon };
