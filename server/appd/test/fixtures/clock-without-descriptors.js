'use strict';
// What the buddy's clock says before, while and after this process can open no file. Run under a low `ulimit -n`.
const fs = require('node:fs');
const { hostClock } = require('../../lib/buddy/clock');

const up = hostClock({ everyMs: 0 });
const said = [up()];
const open = [];
try { for (;;) open.push(fs.openSync(__filename, 'r')); } catch { /* none left */ }
said.push(up());
for (const f of open) fs.closeSync(f);
setTimeout(() => { said.push(up()); process.stdout.write(JSON.stringify(said)); }, 50);
