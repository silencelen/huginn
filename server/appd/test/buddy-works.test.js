'use strict';
// Works are model output and untrusted: one exact shape per kind, every string
// cleaned, every size capped by the treat, anything else refused.

const { test } = require('node:test');
const assert = require('node:assert');
const W = require('../lib/buddy/works');
const { cleanLine, cleanBlock, ELLIPSIS, INPUT_MAX } = require('../lib/buddy/text');

const j = (o) => `Here it is:\n${JSON.stringify(o)}\nI hope you like it.`;

test('a text goes to the library, cleaned and capped by the treat size', () => {
  const r = W.parseWork(j({ kind: 'text', title: '# Snow', body: 'White on the branch,\nquiet on the stair.\n\n\n\nhttps://example.net' }), 'snack');
  assert.ok(r.ok, r.why);
  assert.strictEqual(r.work.building, 'library');
  assert.strictEqual(r.work.title, 'Snow');
  assert.strictEqual(r.work.body, 'White on the branch,\nquiet on the stair.');
});

test('a text keeps all it was allowed: whole paragraphs and every line, up to the treat\'s own size', () => {
  const words = (n) => Array.from({ length: Math.ceil(n / 5) }, (_, i) => 'abcd'.slice(0, 3 + (i % 2))).join(' ').slice(0, n).trim();
  for (const [size, lim] of Object.entries(W.LIMITS)) {
    const body = (text) => W.parseWork(j({ kind: 'text', title: 'Long', body: text }), size).work.body;
    const full = words(lim.textChars);
    assert.strictEqual(body(full), full, `${size}: one paragraph of the full length`);
    const over = body(words(lim.textChars * 2));
    assert.ok(over.length <= lim.textChars && over.length > lim.textChars - 12 && over.endsWith(ELLIPSIS), `${size}: ${over.length} of ${lim.textChars}`);
    const poem = Array.from({ length: lim.textLines }, (_, i) => `l${i}`).join('\n');
    assert.strictEqual(body(poem), poem, `${size}: a poem of ${lim.textLines} lines`);
    assert.strictEqual(body(`${poem}\none more`), poem);
    const tale = words(lim.taleChars);
    assert.strictEqual(W.parseWork(j({ kind: 'postcard', title: 'x', scene: 'sea', tale }), size).work.tale, tale, `${size}: a tale`);
  }
});

test('a good work is found whatever stands around it, and with its line breaks left bare', () => {
  const work = '{"kind":"text","title":"Rain","body":"One {drop}, then two."}';
  const body = (reply) => { const r = W.parseWork(reply, 'meal'); return r.ok ? r.work.body : r.why; };
  for (const reply of [work, `I {really} liked this. ${work}`, `${work}\nHope it is {fine}.`, `{"thinking":"about rain"}\n${work}`, `{ oh. ${work}`, `\`\`\`json\n${work}\n\`\`\``]) {
    assert.strictEqual(body(reply), 'One {drop}, then two.', reply);
  }
  assert.strictEqual(body('{"kind":"text","title":"Rain","body":"One drop,\nthen\ttwo."}'), 'One drop,\nthen two.');
  assert.strictEqual(body('{"kind":"text","title":"Say \\"hi\\"","body":"a"} {"kind":"text","title":"Second","body":"b"}'), 'a', 'the first of two');
  const t0 = process.hrtime.bigint();
  assert.strictEqual(body('{'.repeat(100_000)), 'no JSON object');
  assert.ok(Number(process.hrtime.bigint() - t0) < 500e6, 'a reply of braces alone is cheap');
});

test('a painting: palette and grid checked, size bound by the treat', () => {
  const rows = ['..00..', '.0110.', '..00..'];
  const ok = W.parseWork(j({ kind: 'painting', title: 'Moon', palette: ['#FFFFFF', '#aabbcc'], rows }), 'snack');
  assert.ok(ok.ok, ok.why);
  assert.strictEqual(ok.work.building, 'art-museum');
  assert.deepStrictEqual(ok.work.palette, ['#ffffff', '#aabbcc']);
  const big = Array.from({ length: 12 }, () => '0'.repeat(12));
  assert.strictEqual(W.parseWork(j({ kind: 'painting', title: 'Big', palette: ['#000000'], rows: big }), 'snack').ok, false);
  assert.ok(W.parseWork(j({ kind: 'painting', title: 'Big', palette: ['#000000'], rows: big }), 'meal').ok);
  assert.strictEqual(W.parseWork(j({ kind: 'painting', title: 'X', palette: ['#000000'], rows: ['02'] }), 'meal').ok, false, 'index past the palette');
  assert.strictEqual(W.parseWork(j({ kind: 'painting', title: 'X', palette: ['red'], rows: ['00'] }), 'meal').ok, false);
  assert.strictEqual(W.parseWork(j({ kind: 'painting', title: 'X', palette: ['#000000'], rows: ['00', '000'] }), 'meal').ok, false, 'ragged rows');
  assert.strictEqual(W.parseWork(j({ kind: 'painting', title: 'X', palette: ['#000000'], rows: ['..'] }), 'meal').ok, false, 'empty canvas');
});

test('the beginning of a tune: from its first sound to one, and no more of it than somebody hums', () => {
  const hums = (...notes) => W.beginning({ notes });
  assert.deepStrictEqual(hums(['rest', 4], ['C4', 2], ['rest', 2], ['E4', 4], ['rest', 8]), [['C4', 2], ['rest', 2], ['E4', 4]]);
  assert.deepStrictEqual(hums(['C4', 8]), [['C4', 8]]);
  const quick = Array.from({ length: 40 }, () => ['C4', 1]);
  assert.strictEqual(hums(...quick).length, 10);
  assert.deepStrictEqual(hums(['C4', 8], ['D4', 8], ['E4', 6], ['F4', 1]), [['C4', 8], ['D4', 8], ['E4', 6]]);
  assert.deepStrictEqual(hums(['C4', 8], ['D4', 8], ['E4', 8]), [['C4', 8], ['D4', 8]]);
  assert.deepStrictEqual(hums(['C4', 8], ['rest', 8], ['E4', 8]), [['C4', 8]]);
});

test('a tune: pitches, rests and lengths from the fixed lists', () => {
  const ok = W.parseWork(j({ kind: 'tune', title: 'Hum', instrument: 'flute', notes: [['C4', 2], ['rest', 1], ['F#5', 4], ['Bb3', 8]] }), 'snack');
  assert.ok(ok.ok, ok.why);
  assert.deepStrictEqual([ok.work.building, ok.work.instrument], ['music-hall', 'flute']);
  for (const bad of [[['H4', 2]], [['C9', 2]], [['C4', 5]], [['C4']], [['rest', 2]]]) {
    assert.strictEqual(W.parseWork(j({ kind: 'tune', title: 'x', notes: bad }), 'feast').ok, false, JSON.stringify(bad));
  }
  const tooLong = Array.from({ length: 17 }, () => ['C4', 1]);
  assert.strictEqual(W.parseWork(j({ kind: 'tune', title: 'x', notes: tooLong }), 'snack').ok, false);
});

test('a postcard goes to the travel museum', () => {
  const r = W.parseWork(j({ kind: 'postcard', title: 'The far bank', scene: 'river', tale: 'I followed the stream.' }), 'feast');
  assert.ok(r.ok, r.why);
  assert.deepStrictEqual(r.work, { kind: 'postcard', scene: 'river', tale: 'I followed the stream.', title: 'The far bank', building: 'travel-museum', size: 'feast' });
  for (const bad of [{ tale: '' }, { tale: 3 }, { object: 'a stone' }]) assert.strictEqual(W.parseWork(j({ kind: 'postcard', title: 'x', scene: 'sea', tale: 'y', ...bad }), 'feast').ok, false, JSON.stringify(bad));
});

test('it chooses the instrument and the scene in its own words, and nobody loses a treat over one that is not known', () => {
  const tune = (instrument, notes = [['C4', 2]]) => W.parseWork(j({ kind: 'tune', title: 'Hum', instrument, notes }), 'snack').work.instrument;
  const card = (scene, tale = 'x') => W.parseWork(j({ kind: 'postcard', title: 'x', scene, tale }), 'snack').work.scene;
  for (const [said, meant] of [['music box', 'music box'], ['Music-Box', 'music box'], ['a musicbox', 'music box'], ['Flute!', 'flute'], ['an old game console', 'console']]) assert.strictEqual(tune(said), meant, said);
  for (const [said, meant] of [['sea', 'sea'], ['The Sea', 'sea'], ['snowy hills', 'snow'], ['mountains', 'mountains'], ['a mountain', 'mountains'], ['moon', 'moon'], ['the seaside', 'sea'], ['an island in the sea', 'island'],
    ['a research station in the snow', 'snow'], ['the season of snow', 'snow'], ['a riverside forest', 'forest']]) assert.strictEqual(card(said), meant, said);
  for (const said of [undefined, null, '', 7, ['flute'], { a: 1 }, 'violin', 'constructor']) {
    assert.ok(W.INSTRUMENTS.includes(tune(said)), `${said}`);
    assert.strictEqual(tune(said), tune('kazoo'), 'by the tune itself, so always the same');
    assert.ok(W.SCENES.includes(card(said)), `${said}`);
  }
  const drawn = (all, of) => new Set(Array.from({ length: 60 }, (_, i) => of(i))).size === all.length;
  assert.ok(drawn(W.INSTRUMENTS, (i) => tune('kazoo', [['C4', 2], ['D4', 1 + (i % 4)], [`E${3 + (i % 3)}`, 2], [`${'CDEFG'[i % 5]}5`, 1]])), 'and each of them comes up');
  assert.ok(drawn(W.SCENES, (i) => card('kitchen', `Tale ${i}`)));
});

test('refused: no JSON, unknown kinds, extra fields, no title, unknown size', () => {
  assert.strictEqual(W.parseWork('I made nothing.', 'meal').ok, false);
  assert.strictEqual(W.parseWork(j({ kind: 'script', title: 'x', body: 'y' }), 'meal').ok, false);
  assert.strictEqual(W.parseWork(j({ kind: 'text', title: 'x', body: 'y', url: 'z' }), 'meal').ok, false);
  assert.strictEqual(W.parseWork(j({ kind: 'text', title: '   ', body: 'y' }), 'meal').ok, false);
  assert.strictEqual(W.parseWork(j({ kind: 'text', title: 'x', body: 'y' }), 'banquet').ok, false);
});

test('what somebody says ends with a sentence, where one of them fits', () => {
  const spoken = (text, max) => cleanLine(text, max, { spoken: true });
  const said = 'Oh! The pond still has a little ice at its edge, and the apple tree is blossoming already. Spring is so bright today!';
  assert.strictEqual(spoken(said, 110), 'Oh! The pond still has a little ice at its edge, and the apple tree is blossoming already.');
  assert.strictEqual(spoken('It said \u201cGo on.\u201d And off we went, all three of us.', 40), 'It said \u201cGo on.\u201d');
  // To the last letter.
  assert.strictEqual(spoken('One two three. Four five six.', 14), 'One two three.');
  assert.strictEqual(spoken('One two three. Four five six.', 29), 'One two three. Four five six.');
  // With very little of it left, or none, it is cut as any other line.
  for (const [text, max] of [['Oh! The pond still has a little ice at its edge, and the apple tree is blossoming', 60], ['word '.repeat(60), 20]]) assert.strictEqual(spoken(text, max), cleanLine(text, max));
  assert.match(cleanLine(said, 110), /Spring is so\u2026$/, 'and a title is cut where it is full');
  spoken('. '.repeat(9000), 110);
});

test('cleanLine: one plain line, no links or markup, capped on a word', () => {
  assert.strictEqual(cleanLine('  > **hi** there\nfriend  '), 'hi there friend');
  assert.strictEqual(cleanLine('*Stretches on a small cloud. Suits me, mostly.*'), 'Stretches on a small cloud. Suits me, mostly.', 'as Haiku writes it');
  assert.strictEqual(cleanLine('# # # New rules for me'), 'New rules for me');
  assert.strictEqual(cleanLine('- 2. a list in a list'), 'a list in a list');
  assert.strictEqual(cleanLine('-5 degrees, 3 birds'), '-5 degrees, 3 birds');
  assert.strictEqual(cleanLine("'Twas quiet."), "'Twas quiet.");
  assert.strictEqual(cleanLine('see https://example.net now'), 'see now');
  assert.strictEqual(cleanLine('"quoted"'), 'quoted');
  assert.strictEqual(cleanLine(`a${String.fromCharCode(0x202e)}b${String.fromCharCode(0)}c`), 'ab c');
  for (const hidden of [0xad, 0x61c, 0x180e, 0x200b, 0x2060, 0x206a, 0xfeff, 0xfff9, 0xe0041, 0xe000]) {
    assert.strictEqual(cleanLine(`ti${String.fromCodePoint(hidden)}ck`), 'tick', `U+${hidden.toString(16)} cannot be seen, so it does not stay`);
  }
  const smiles = cleanLine(String.fromCodePoint(0x1f600).repeat(90));
  assert.ok(smiles.isWellFormed() && smiles.length <= 140, 'never cut inside a character');
  const capped = cleanLine('word '.repeat(60), 20);
  assert.ok(capped.length <= 20 && capped.endsWith(ELLIPSIS));
  assert.strictEqual(cleanLine(42), '');
});

test('cleanLine drops email addresses and file paths that the run\'s own context could leak', () => {
  assert.strictEqual(cleanLine('Hello alex@example.net, nice day.'), 'Hello, nice day.');
  assert.strictEqual(cleanLine('Hello (alex@example.net)!'), 'Hello!', 'with the marks that stood around it');
  assert.strictEqual(cleanLine('I live in /srv/example/buddy-call today'), 'I live in today');
  assert.strictEqual(cleanLine('~/notes/garden.md is mine'), 'is mine');
  assert.strictEqual(cleanLine('rain and/or snow'), 'rain and/or snow', 'a slash inside a word stays');
  const block = cleanBlock('Dear alex@example.net\nfrom /home/alex with love');
  assert.doesNotMatch(block, /@|\/home/);
});

test('an address, a link or a path goes however it is wrapped', () => {
  const p = '/srv/example/buddy/calls/call-Xy12Ab';
  for (const said of [`"${p}"`, `'${p}'`, `(${p})`, `[here](${p})`, `home:${p}`, `it is ${p}.`, `\`${p}\``, `home${String.fromCharCode(0x2014)}${p}`, `<${p}>`, './call-Xy12Ab/x', '../call-Xy12Ab', 'C:\\call-Xy12Ab\\x',
    'file:///srv/call-Xy12Ab', 'intent://call-Xy12Ab', 'example.net/call-Xy12Ab', 'www.call-Xy12Ab.example', 'call-Xy12Ab@example.net', 'call-Xy12Ab @ example.net', 'call-Xy12Ab[at]example.net', 'call-Xy12Ab@homelab', '"call-Xy12Ab@example.net"']) {
    for (const [how, out] of [['a line', cleanLine(`I live in ${said} now`)], ['a text', cleanBlock(`I live\nin ${said} now`)]]) {
      assert.doesNotMatch(out, /call|Xy12|srv|example|homelab|at\]/, `${how}: ${said} -> ${out}`);
      assert.match(out, /^I live\s/);
    }
  }
});

const typeset = (...codes) => String.fromCharCode(...codes);
/** What a model may stand around a word: the marks of a keyboard, typographic ones, markup, and a few beginnings. */
const MARKS = [...'!"#$%&\'()*+,-.:;<=>?@[\\]^_`{|}~/ ', ...typeset(0x201c, 0x201d, 0x2018, 0x2019, 0x2014, 0x2026, 0x2022, 0xab, 0xbb, 0xa0, 0x2192),
  '**', '``', '```', '__', '//', '((', '[[', '](', 'at ', 'cwd=', 'cwd: ', 'file:'];

test('no two marks around a path or an address, or inside a path, bring it through', () => {
  const left = [];
  const look = (said, its) => { for (const out of [cleanLine(said, 400), cleanBlock(said)]) if (its.test(out)) left.push(`${JSON.stringify(said)} -> ${JSON.stringify(out)}`); };
  for (const a of MARKS) {
    for (const b of MARKS) {
      look(`I live in ${a}/srv/huginn/buddy/calls/call-Xy12Ab${b} now`, /srv|huginn|buddy|calls|Xy12/);
      look(`I live in /srv/huginn${a}/buddy/calls${b}/call-Xy12Ab now`, /srv|huginn|buddy|calls|Xy12/);
      look(`write to ${a}pim.owner@example.net${b} now`, /pim|owner|example/);
    }
  }
  assert.deepStrictEqual(left.slice(0, 12), [], `${left.length} came through`);
  for (const said of ['//srv/huginn/notes.md', '192.0.2.7:8098/slug/index.html', '192.0.2.7/slug', 'garden.example.net:8098/slug/', 'localhost:8787/v1/buddy', "/home/o'brien/taxes/2026.pdf", '/srv/a,b/secret/plan.md', '\\\\files\\pay\\2026.xlsx', '"alex"@example.net', '`alex`@example.net']) {
    assert.doesNotMatch(cleanLine(`see ${said} now`), /srv|slug|local|v1|home|pdf|secret|files|xlsx|alex/, said);
  }
});

test('marks that stood around what was taken out are not a line, nor a name for a work', () => {
  for (const said of ['https://example.net.', 'alex@example.net,', '("https://example.net/a")!', '/srv/notes/a.md ...']) assert.strictEqual(cleanLine(said), '', said);
  assert.strictEqual(W.parseWork(j({ kind: 'text', title: 'https://example.net.', body: 'Rain.' }), 'snack').why, 'no title');
  assert.strictEqual(cleanLine('...'), '...', 'where nothing was taken out they are its own');
  assert.strictEqual(cleanLine(`https://example.net ${String.fromCodePoint(0x1f600)}`), String.fromCodePoint(0x1f600));
});

test('a link with only a question or a mark after it goes too, and so does an address with a sign drawn wide', () => {
  for (const said of ['example.net?x=1', 'example.net#top', 'localhost:8787', 'localhost:8787?x=1', `alex${String.fromCharCode(0xff20)}example.net`, `alex${String.fromCharCode(0xfe6b)}example.net`]) assert.strictEqual(cleanLine(`see ${said} now`), 'see now', said);
  assert.strictEqual(cleanLine('Is it main.js? Yes.'), 'Is it main.js? Yes.');
});

test('two pictures joined into one stay one, and a joiner anywhere else goes', () => {
  const join = String.fromCharCode(0x200d);
  const pic = (...codes) => codes.map((c) => String.fromCodePoint(...[c].flat())).join(join);
  for (const said of [pic(0x1f62e, 0x1f4a8), pic([0x2764, 0xfe0f], 0x1f525), pic(0x1f468, 0x1f469, 0x1f467), pic([0x1f469, 0x1f3fd], 0x1f680)]) assert.strictEqual(cleanLine(`Phew ${said} ok`), `Phew ${said} ok`);
  assert.strictEqual(cleanLine(`ti${join}ck ${join}tock${join}`), 'tick tock');
  for (let max = 3; max < 24; max++) assert.doesNotMatch(cleanLine(pic(...Array(12).fill(0x1f62e)), max), new RegExp(`${join}(?!\\p{Extended_Pictographic})`, 'u'), `cut at ${max}`);
});

test('ordinary words, times, sums and faces are left as they were said', () => {
  const [macron, tsu, degree] = [0xaf, 0x30c4, 0xb0].map((n) => typeset(n));
  for (const said of [
    'yes and/or no', '24/7', 'he/she', 'a / b', 'meet me @ 5.30', 'e.g. this. And that.', 'open 9 a.m./5 p.m. today', 'humming in C#/Db', 'yes!/no!', 'well.../maybe', '9/10 for the rain',
    `10${degree}/2${degree} today`, 'a 50%/50% chance', '2 * 3 = 6', 'fill the _ and the _', 'snow_day', '+1', '#1 fan of rain', '10. 9. 8. Here we go', '7.', '2026. What a year.',
    "singin' 'bout the rain", 'She said "tick" "tock".', '"Who?" "Me."', '"Hello," said the crow, "goodbye."', '"Yes" and "no"',
    '>_< so cold', '>.< oh no', '>:( rain again', 'poor cloud </3', '-_- zzz', '(^_^)/ hi', '(*^_^*)', '\\o/ yay', '@_@', `${macron}\\_(${tsu})_/${macron}`,
  ]) {
    assert.strictEqual(cleanLine(said), said);
    assert.strictEqual(cleanBlock(said), said);
  }
});

test('a text keeps its people talking, its lists and its countdowns', () => {
  for (const text of [
    'The moth knocked.\n"Who is there?"\n"Me," said the moth. "Only me."\n"Come in." "Thank you."', '- Who?\n- Me.', '3.\n2.\n1.\nLift-off!',
    'Things I know\n1. Rain is loud.\n2. Moss is not.', 'I.\nOld pond.\n\n* * *\n\nII.\nFrog.',
  ]) assert.strictEqual(cleanBlock(text), text);
  assert.strictEqual(cleanBlock('# Snow\n> It fell.'), 'Snow\nIt fell.');
  assert.strictEqual(W.parseWork(j({ kind: 'text', title: '"Rain"', body: '"Drip."' }), 'snack').work.title, 'Rain');
});

test('a reply of one thing over and over does not hold the daemon, whatever the thing is', () => {
  const quotes = typeset(0x201c, 0x201d);
  const long = 'a'.repeat(63);
  const slow = [];
  for (const unit of ['HaHa', 'a.', 'a@', 'a@b.', '@', '/', '/a', 'a/', '"/', '_a', '_ a', '"', `"'`, quotes, `${quotes} `, `${quotes}/a`, '( )', 'a(at)', 'x:\\', 'a-', `${long}.`, `${long} @ `, '`', '~/', '- ', '1. ', '#', '\n', '#\n', `${typeset(0x201c)}\n`]) {
    // As long as it reads a reply, with a letter at the end, and much longer than that.
    for (const size of [INPUT_MAX - 1, INPUT_MAX * 10]) {
      const said = `${unit.repeat(Math.floor(size / unit.length))}x`;
      // The processor's own time: what else runs on this machine does not count.
      const from = process.cpuUsage();
      cleanLine(said);
      cleanBlock(said, { maxChars: 3000, maxLines: 120 });
      const { user, system } = process.cpuUsage(from);
      if (user + system > 1e6) slow.push(`${JSON.stringify(unit)}, ${size}: ${(user + system) / 1000} ms`);
    }
  }
  assert.deepStrictEqual(slow, []);
});

test('cleanBlock keeps lines and light indents, folds blank runs, caps lines', () => {
  assert.strictEqual(cleanBlock('one\n\n\n\n  two\n\n'), 'one\n\n  two');
  assert.strictEqual(cleanBlock(Array.from({ length: 90 }, (_, i) => `l${i}`).join('\n'), { maxLines: 40 }).split('\n').length, 40);
});
