'use strict';
// A conversation played against the real reader and the real index of the person's messages:
// `node person-recording.js <seed> <steps>` writes a line of JSON for each page that three
// clients' tails got, and beside it the whole index at that moment. The app's own test carries
// its index on from the pages and compares (mobile/core/src/jvmTest, PersonIndexRecordedTest).
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { readTranscript } = require('../lib/transcript');
const { personIndex } = require('../lib/personindex');

/** What the queue holds after the file was taken back: what was put in it and has not left it. */
function stillWaiting(file) {
  const queue = [];
  for (const l of fs.readFileSync(file, 'utf8').split('\n')) {
    let d = null;
    try { d = JSON.parse(l); } catch { continue; }
    if (d.operation === 'enqueue') queue.push(d.content);
    else if (d.operation === 'dequeue') queue.length = 0;
    else if (d.operation && queue.includes(d.content)) queue.splice(queue.indexOf(d.content), 1);
  }
  return queue;
}

async function record(seed, steps, put) {
  let state = seed >>> 0;
  const dice = (n) => { state = (Math.imul(state, 1103515245) + 12345) >>> 0; return (state >>> 8) % n; };
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'person-recording-'));
  const file = path.join(dir, 's.jsonl');
  let clock = Date.UTC(2026, 5, 1);
  const stamp = () => { clock += 200 + dice(9000); return new Date(clock).toISOString(); };
  const line = (o) => fs.appendFileSync(file, `${JSON.stringify(o)}\n`);
  const user = (content, more = {}) => line({ parentUuid: 'p', isSidechain: false, type: 'user', timestamp: stamp(), message: { role: 'user', content }, ...more });
  const human = (text, more = {}) => user(text, { origin: { kind: 'human' }, ...more });
  const said = (content) => line({ parentUuid: 'p', isSidechain: false, type: 'assistant', timestamp: stamp(), message: { role: 'assistant', content } });
  const queue = (operation, content) => line({ type: 'queue-operation', operation, timestamp: stamp(), ...(content != null && { content }) });
  const words = ['run the tests', '  two\n\n lines ', 'x'.repeat(59), 'y'.repeat(61), '\u{1f33f} '.repeat(40), 'no​width', 'a　wide one', 'the same', 'the same'];
  const text = (i) => (dice(3) ? words[dice(words.length)] : `number ${i}`);
  const clients = [1, 3, 11].map((every) => ({ every, offset: null }));
  const waiting = [];
  let t = 0;
  try {
    human('Begin');
    for (let i = 0; i < steps; i++) {
      const d = dice(100);
      let what = 'grows';
      if (d < 25) human(text(i));
      else if (d < 45) said([{ type: 'text', text: `Answer ${i}` }]);
      else if (d < 58) { said([{ type: 'tool_use', id: `t${++t}`, name: 'Bash', input: { command: 'ls' } }]); user([{ tool_use_id: `t${t}`, type: 'tool_result', content: 'ok' }]); }
      else if (d < 68) { const w = `${text(i)} ${i}`; waiting.push(w); queue('enqueue', w); }
      else if (d < 75 && waiting.length) queue('remove', waiting.shift());
      else if (d < 80 && waiting.length) { queue('dequeue'); for (const w of waiting.splice(0)) human(w); what = 'the queue is drained'; }
      else if (d < 83 && waiting.length) { queue('popAll', waiting.shift()); what = 'pulled back'; }
      else if (d < 86) user('<system-reminder>\nnot theirs\n</system-reminder>', { isMeta: true });
      else if (d < 88) human('of an agent', { isSidechain: true });
      else if (d < 90) { line({ type: 'system', subtype: 'compact_boundary', timestamp: stamp() }); user('What went before', { isCompactSummary: true }); what = 'compacted'; }
      else if (d < 92) for (let n = 0; n < 60; n++) said([{ type: 'text', text: `Long ${i}-${n}` }]);
      else if (d < 93) { fs.appendFileSync(file, '{"type":"user","mess'); what = 'half a line'; }
      else if (d < 94) {
        const all = fs.readFileSync(file, 'utf8').split('\n').slice(0, -1);
        fs.writeFileSync(file, `${all.slice(0, Math.max(1, all.length - 1 - dice(5))).join('\n')}\n`);
        waiting.splice(0, waiting.length, ...stillWaiting(file)); what = 'taken back';
      } else human([{ type: 'text', text: text(i) }]);
      for (const c of clients) {
        // A file that got shorter is seen by whoever looks before it has grown past where they were: a tail looks every 2.5 s.
        if (i % c.every && what !== 'taken back') continue;
        // Now and then a tail is read afresh, as after "Jump to latest".
        if (dice(60) === 0) c.offset = null;
        const page = readTranscript(file, { offset: c.offset, limit: 40 });
        put({ step: i, what, every: c.every, asked: c.offset, waiting: waiting.length, page: { ...page, claudeSessionId: 'c1' }, whole: { ...await personIndex(file), claudeSessionId: 'c1' } });
        c.offset = page.nextOffset;
      }
      // The rest of a half-written line is another line's beginning: it is broken, and stays so.
      if (what === 'half a line') fs.appendFileSync(file, '\n');
    }
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
}

if (require.main === module) {
  const [seed, steps] = process.argv.slice(2).map(Number);
  record(seed, steps, (o) => fs.writeSync(1, `${JSON.stringify(o)}\n`)).catch((e) => { console.error(e); process.exit(1); });
}
module.exports = { record };
