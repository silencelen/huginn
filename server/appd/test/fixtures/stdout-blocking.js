'use strict';
// Preloaded (NODE_OPTIONS=--require) into the CONTROL daemon of
// stdout-stall.test.js, and nowhere else.
//
// It puts the daemon's stdout and stderr back into blocking mode, which is
// exactly what Node does NOT do on Linux: a pipe or socket stdout is opened
// O_NONBLOCK, so a full one queues writes instead of stopping the loop. With
// this preload a full pipe DOES stop the loop, and that test uses the
// difference to show its probe would see a stall if logging ever caused one.

for (const stream of [process.stdout, process.stderr]) {
  const handle = stream && stream._handle;
  if (handle && typeof handle.setBlocking === 'function') handle.setBlocking(true);
}
