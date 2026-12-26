'use strict';
/**
 * Loaded into a daemon under test (node --require): a disk that does not answer. While the file HG_HELD_READS is
 * there, whoever opens a path that contains what it says, off the event loop, waits, and that path goes into
 * HG_HELD_READS.waiting.
 */
const fs = require('node:fs');

const FILE = process.env.HG_HELD_READS;
const { open } = fs.promises;
const held = (file) => { try { return String(file).includes(fs.readFileSync(FILE, 'utf8') || '\0'); } catch { return false; } };

fs.promises.open = async (file, ...a) => {
  if (held(file)) fs.appendFileSync(`${FILE}.waiting`, `${file}\n`);
  while (held(file)) await new Promise((ok) => { setTimeout(ok, 20); });
  return open.call(fs.promises, file, ...a);
};
