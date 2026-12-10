'use strict';
// The CPU time a process's MAIN thread has used, read from /proc. The speed checks
// of the off-the-loop work bound it per ping, per page or per window, in place of
// the wall-clock time those take.
//
// Why: on a starved box (a loaded release gate, a CPU quota) a ping waits for the
// CPU, not for the loop. Every red the wall-clock ceilings showed there was the
// process not being scheduled (run-queue wait), never a synchronous call on the
// loop. A thread waiting to run gains no CPU time: starved runs measured at most
// 58 ms of it per window, against 517 ms and more for the bugs these checks guard
// (a page parsed on the loop, synchronous reads that hold it). The slowed-call
// records the checks keep (slow.log, syncHits, slow.calls) still name every
// injected synchronous call, at any load. Blind spot: a blocking call outside the
// slowed set waits off the CPU, so neither a record nor this bound sees it.
//
// /proc/<pid>/task/<pid>/schedstat reads "<ns on the CPU> <ns waiting to run>
// <time slices>"; the main thread's task id is the pid. The reads use fs functions
// taken when this file loads, so a test that patches fs.readSync or
// fs.readFileSync afterwards neither slows nor counts them.
const { openSync, readSync, closeSync } = require('node:fs');

/** The bound on a main thread's CPU time in one measured window, in ms. */
const CPU_CEILING_MS = 150;

/** CPU time (ms) the main thread of `pid` has used so far. Throws a plain error when /proc cannot say. */
function mainThreadCpuMs(pid) {
  const file = `/proc/${pid}/task/${pid}/schedstat`;
  let text;
  try {
    const fd = openSync(file, 'r');
    try {
      const buf = Buffer.alloc(256);
      text = buf.toString('latin1', 0, readSync(fd, buf, 0, buf.length, 0));
    } finally { closeSync(fd); }
  } catch (e) {
    throw new Error(`cannot read the main thread's CPU time from ${file} (${e.code || e.message}): this check needs Linux /proc and a live process`);
  }
  const ns = Number(text.split(' ')[0]);
  if (!Number.isFinite(ns) || ns < 0) throw new Error(`${file} does not start with a CPU time: ${JSON.stringify(text.slice(0, 80))}`);
  return ns / 1e6;
}

/**
 * Samples of `pid`'s main-thread CPU: `sample()` returns the CPU time (ms) now and keeps
 * [wall ms, CPU ms] in `series`, in time order. A read that fails is kept, not thrown,
 * so a pinger loop never dies on it; `check()` throws it, and a check calls `check()`
 * before it asserts a bound: an unreadable /proc fails the check, never skips it.
 */
function cpuMeter(pid) {
  const m = {
    pid,
    series: [],
    error: null,
    sample() {
      try {
        const cpu = mainThreadCpuMs(pid);
        m.series.push([Date.now(), cpu]);
        return cpu;
      } catch (e) {
        if (!m.error) m.error = e;
        return NaN;
      }
    },
    check() {
      if (m.error) throw m.error;
      if (!m.series.length) throw new Error(`no CPU sample of pid ${pid} was taken`);
    },
  };
  return m;
}

/**
 * The daemon's "loop: held N ms" lines in `out` (the lines the tests' `holds()` finds),
 * each with the CPU its main thread used across the stretch. The lag timer ticks every
 * `intervalMs`, so the stretch began N + intervalMs before the line's time stamp. The CPU
 * runs from the last sample at or before that start to the first sample at or after the
 * line: an upper bound of the stretch's own CPU. A line without a readable time stamp, with
 * no sample at or before its stretch's start, or with no sample after it, gets cpu Infinity:
 * the check fails on it, never skips it. So a check takes its first sample before anything
 * whose hold could land in the output it reads (the request before its mark in the output),
 * and its last one after.
 */
function holdsWithCpu(out, series, intervalMs = 100) {
  return [...String(out).matchAll(/(?:(\S+) )?loop: held (\d+) ms; in flight: ([^\n]*)/g)].map((m) => {
    const ms = Number(m[2]);
    const end = Date.parse(m[1]);
    const start = end - ms - intervalMs;
    let from = null;
    for (const s of series) { if (s[0] <= start) from = s; }
    const to = series.find((s) => s[0] >= end);
    const cpu = Number.isFinite(end) && from && to ? Math.round(to[1] - from[1]) : Infinity;
    return { ms, cpu, jobs: m[3] };
  });
}

module.exports = { CPU_CEILING_MS, mainThreadCpuMs, cpuMeter, holdsWithCpu };
