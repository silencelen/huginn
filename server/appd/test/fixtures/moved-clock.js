'use strict';
// Loaded ahead of a daemon under test (`node --require`): its clock is as many ms off as the file MOVED_CLOCK says, at any moment.
// The machine's own (process.hrtime, performance.now, the timers) stays, as it does when somebody sets a clock.
const fs = require('node:fs');
const file = process.env.MOVED_CLOCK;
if (file) {
  const real = Date.now.bind(Date);
  let [off, at] = [0, 0];
  const moved = () => {
    if (real() - at > 20) { at = real(); try { off = Number(fs.readFileSync(file, 'utf8')) || 0; } catch { off = 0; } }
    return real() + off;
  };
  const Real = Date;
  global.Date = class Date extends Real {
    constructor(...a) { if (a.length) super(...a); else super(moved()); }
    static now() { return moved(); }
  };
}
