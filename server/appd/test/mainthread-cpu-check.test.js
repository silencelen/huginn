'use strict';
// Checks of test/mainthread-cpu.js, the helper the seven speed checks bound the main thread's
// CPU time with. Records only: synthetic samples and log lines, a pid that cannot exist, and this
// process's own threads. No daemon, no port, no child process.
//
// FINDING (red until holdsWithCpu changes): a logged hold whose stretch began before the first CPU
// sample is counted from that first sample only, so a hold that ended before it reads 0 ms. Its own
// doc promises "an upper bound of the stretch's own CPU". Sequence (devices-offloop D): the seeded
// registry's GET answers, the test takes `from`, then the meter's first sample; the daemon's lag line
// for a hold that ran before that sample lands in run.out after `from`. The wall-clock bound failed
// on that line at 250 ms or more; the CPU bound reads it as 0 (or as the CPU after the first sample)
// and passes. A hold with no sample after it already reads Infinity (the check fails, never skips);
// a hold with no sample before it needs the same.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const { Worker } = require('node:worker_threads');
const { CPU_CEILING_MS, mainThreadCpuMs, cpuMeter, holdsWithCpu } = require('./mainthread-cpu');

const T = Date.parse('2026-01-01T00:00:10.000Z');
/** A lag line as the daemon logs it: ISO time, then the hold. */
const line = (t, ms) => `${new Date(t).toISOString()} loop: held ${ms} ms; in flight: nothing marked\n`;
/** This process's CPU time (all threads), in ms. */
const processCpuMs = () => { const u = process.cpuUsage(); return (u.user + u.system) / 1000; };

test('FINDING: a logged hold that ended before the first CPU sample does not read as 0 ms of CPU', () => {
  // A 400 ms hold logged at T; the meter's first sample is 30 ms later.
  const [h] = holdsWithCpu(line(T, 400), [[T + 30, 5000], [T + 230, 5010]]);
  assert.ok(h.cpu >= CPU_CEILING_MS, `a 400 ms hold that ended before the first sample read cpu ${h.cpu} ms`);
});

test('FINDING: a logged hold that began before the first CPU sample is not counted from that sample only', () => {
  // A 400 ms hold logged at T; the first sample 100 ms before the line, so most of the stretch precedes it.
  const [h] = holdsWithCpu(line(T, 400), [[T - 100, 5000], [T + 20, 5050]]);
  assert.ok(h.cpu >= CPU_CEILING_MS, `a 400 ms hold that began before the first sample read cpu ${h.cpu} ms`);
});

test('GUARD: a hold bracketed by samples reads the CPU between them; no sample after it, or no time stamp, reads Infinity', () => {
  const series = [[T - 600, 1000], [T - 450, 1010], [T + 40, 1320], [T + 90, 1330]];
  const [h] = holdsWithCpu(line(T, 300), series); // the stretch starts at T - 400: from T - 450 to T + 40
  assert.equal(h.ms, 300);
  assert.equal(h.cpu, 310);
  assert.equal(holdsWithCpu(line(T + 500, 300), series)[0].cpu, Infinity);
  assert.equal(holdsWithCpu('loop: held 300 ms; in flight: nothing marked\n', series)[0].cpu, Infinity);
});

test('GUARD: a pid with no /proc entry fails the read, and the meter turns it into a failed check, never a skip', () => {
  const missing = Number(fs.readFileSync('/proc/sys/kernel/pid_max', 'utf8')) + 1;
  assert.throws(() => mainThreadCpuMs(missing), /cannot read the main thread's CPU time/);
  const m = cpuMeter(missing);
  assert.ok(Number.isNaN(m.sample()));
  assert.throws(() => m.check(), /cannot read the main thread's CPU time/);
  assert.throws(() => cpuMeter(process.pid).check(), /no CPU sample/);
});

test('GUARD: the reads use the fs functions taken at load, so a patched fs neither slows nor counts them', () => {
  const names = ['openSync', 'readSync', 'closeSync', 'readFileSync'];
  const orig = names.map((n) => fs[n]);
  let calls = 0;
  let ms;
  try {
    for (const n of names) fs[n] = () => { calls++; throw new Error(`patched ${n}`); };
    ms = mainThreadCpuMs(process.pid);
  } finally { names.forEach((n, i) => { fs[n] = orig[i]; }); }
  assert.ok(Number.isFinite(ms) && ms > 0, `read ${ms}`);
  assert.equal(calls, 0);
});

test('GUARD: the main thread only, in ms: a spin on this thread counts, a worker thread\'s spin does not', async () => {
  const stopAt = Date.now() + 60_000;
  const m0 = mainThreadCpuMs(process.pid);
  const p0 = processCpuMs();
  let x = 0;
  while (processCpuMs() - p0 < 300 && Date.now() < stopAt) x += Math.sqrt(x + 1);
  const mainSpin = mainThreadCpuMs(process.pid) - m0;
  const procSpin = processCpuMs() - p0;
  assert.ok(procSpin >= 300, `the spin got ${procSpin} ms of CPU in 60 s`);
  assert.ok(mainSpin >= 200 && mainSpin <= procSpin + 50, `the main thread read ${mainSpin} ms of the process's ${procSpin} ms`);

  const w0 = mainThreadCpuMs(process.pid);
  const q0 = processCpuMs();
  await new Promise((resolve, reject) => {
    const w = new Worker(`
      const cpu = () => { const u = process.cpuUsage(); return (u.user + u.system) / 1000; };
      const c0 = cpu(); const stopAt = Date.now() + 60000; let x = 0;
      while (cpu() - c0 < 300 && Date.now() < stopAt) x += Math.sqrt(x + 1);
    `, { eval: true });
    w.on('error', reject);
    w.on('exit', resolve);
  });
  const mainIdle = mainThreadCpuMs(process.pid) - w0;
  const procBusy = processCpuMs() - q0;
  assert.ok(procBusy >= 300, `the worker got ${procBusy} ms of CPU in 60 s`);
  assert.ok(mainIdle < CPU_CEILING_MS, `the main thread read ${mainIdle} ms while a worker used ${procBusy} ms`);
});
