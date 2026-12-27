'use strict';
// The town the buddy's garden is in: which there are of a name, and the weather there. A server of this test's own answers.

const { test } = require('node:test');
const assert = require('node:assert');
const http = require('node:http');
const { createTown, townsFrom, weatherFrom, nameFrom } = require('../lib/buddy/town');

const PARIS = { id: 1, name: 'Paris', latitude: 48.85341, longitude: 2.3488, timezone: 'Europe/Paris', country: 'France', admin1: 'Île-de-France', population: 2138551 };
const TEXAS = { id: 2, name: 'Paris', latitude: 33.66094, longitude: -95.55551, timezone: 'America/Chicago', country: 'United States', admin1: 'Texas' };
const RAINS = { utc_offset_seconds: 0, current: { time: '2026-12-25T20:00', interval: 900, weather_code: 63, cloud_cover: 100, wind_speed_10m: 24.5, snow_depth: 0 } };

/** A town whose questions go to [answers] here: (url, res) => . */
async function against(answers, o, body) {
  const asked = [];
  const server = http.createServer((req, res) => { const url = new URL(req.url, 'http://x'); asked.push({ path: url.pathname, query: Object.fromEntries(url.searchParams), headers: req.headers, method: req.method }); answers(url, res); });
  await new Promise((done) => server.listen(0, '127.0.0.1', done));
  const base = `http://127.0.0.1:${server.address().port}`;
  const lines = [];
  let now = 0;
  const town = createTown({ log: (l) => lines.push(l), uptime: () => now, townsUrl: `${base}/towns`, weatherUrl: `${base}/weather`, ...o });
  try { await body({ town, asked, lines, go: (ms) => { now += ms; } }); } finally { town.stop(); server.closeAllConnections(); await new Promise((done) => server.close(done)); }
}
const json = (v) => (_, res) => { res.setHeader('content-type', 'application/json'); res.end(JSON.stringify(v)); };

test('it finds the towns of a name, with what tells them from each other, where they are and their zone', () => against(json({ results: [PARIS, TEXAS] }), {}, async ({ town, asked }) => {
  assert.deepStrictEqual(await town.search('  paris '), { places: [
    { name: 'Paris', area: 'Île-de-France', country: 'France', north: 48.85, east: 2.35, tz: 'Europe/Paris' },
    { name: 'Paris', area: 'Texas', country: 'United States', north: 33.66, east: -95.56, tz: 'America/Chicago' },
  ] });
  // Nothing goes out but the name.
  const [{ path, query, headers, method }] = asked;
  assert.deepStrictEqual([asked.length, method, path, query], [1, 'GET', '/towns', { name: 'paris', count: '20', language: 'en', format: 'json' }]);
  assert.deepStrictEqual(Object.keys(headers).filter((h) => !['host', 'connection', 'accept', 'accept-language', 'accept-encoding', 'sec-fetch-mode', 'user-agent'].includes(h)), []);
  assert.strictEqual(headers['user-agent'], 'node');
}));

test('what is no town that could be set is not among them, and none is there twice', () => {
  const odd = [null, 7, [], {}, { ...PARIS, timezone: undefined }, { ...PARIS, timezone: 'Mars/Olympus' }, { ...PARIS, latitude: '48' }, { ...PARIS, longitude: 200 }, { ...PARIS, name: '' }, { ...PARIS, name: 'x'.repeat(200) }];
  assert.deepStrictEqual(townsFrom({ results: odd }), []);
  assert.deepStrictEqual(townsFrom({ results: [PARIS, { ...PARIS, id: 3, latitude: 48.9 }, TEXAS] }).map(({ area }) => area), ['Île-de-France', 'Texas']);
  assert.deepStrictEqual(townsFrom({ results: [{ ...PARIS, admin1: undefined, country: undefined }] }), [{ name: 'Paris', area: null, country: null, north: 48.85, east: 2.35, tz: 'Europe/Paris' }]);
  assert.strictEqual(townsFrom({ results: Array.from({ length: 40 }, (_, i) => ({ ...PARIS, admin1: `area ${i}` })) }).length, 10);
  for (const body of [null, 'x', [], {}, { results: null }, { results: 'x' }, { generationtime_ms: 0.5 }]) assert.deepStrictEqual(townsFrom(body), [], JSON.stringify(body));
});

test('a name is asked for once, however it is written and however many look for it at a time', () => {
  let n = 0;
  return against((url, res) => { n++; setTimeout(() => json({ results: [PARIS] })(url, res), 30); }, {}, async ({ town, asked }) => {
    const all = await Promise.all(['Paris', 'paris', ' PARIS  '].map((name) => town.search(name)));
    assert.ok(all.every(({ places }) => places.length === 1));
    assert.strictEqual((await town.search('pArIs')).places.length, 1);
    assert.deepStrictEqual([n, asked.length], [1, 1]);
  });
});

test('what is no name is not asked for', () => against(json({ results: [] }), {}, async ({ town, asked }) => {
  for (const name of [undefined, null, 7, {}, '', ' ', 'x', ' y ', '\u0000\u200b', 'x'.repeat(81)]) {
    const { status, error, places } = await town.search(name);
    assert.deepStrictEqual([status, /2 to 80 characters/.test(error), places], [400, true, undefined], JSON.stringify(name));
  }
  assert.strictEqual(asked.length, 0);
  assert.deepStrictEqual(['São\tPaulo', 'A\u030angstro\u0308m', "Coeur d'Alene", '東京', 'x'.repeat(80)].map(nameFrom), ['São Paulo', 'Ångström', "Coeur d'Alene", '東京', 'x'.repeat(80)]);
  assert.deepStrictEqual(await town.search('Nowhere at all'), { places: [] });
}));

test('it does not ask for more than a person can type', () => against(json({ results: [TEXAS] }), {}, async ({ town, asked, go }) => {
  const found = { places: townsFrom({ results: [TEXAS] }) };
  for (let i = 0; i < 30; i++) assert.deepStrictEqual(await town.search(`town ${i}`), found);
  assert.strictEqual((await town.search('town 30')).status, 429);
  assert.deepStrictEqual([await town.search('town 7'), asked.length], [found, 30], 'those it knows it has at once');
  go(61_000);
  assert.deepStrictEqual([await town.search('town 30'), asked.length], [found, 31]);
}));

test('a name nobody knew is asked for again', () => {
  const answers = [{ results: [] }, { generationtime_ms: 1 }, { results: [PARIS] }];
  return against((url, res) => json(answers.shift())(url, res), {}, async ({ town }) => {
    const many = [];
    for (let i = 0; i < 4; i++) many.push((await town.search('Paris')).places.length);
    assert.deepStrictEqual(many, [0, 0, 1, 1]);
  });
});

test('however many wait for a name that nobody can say anything about, the journal has one line of that', () => against((_, res) => { setTimeout(() => { res.statusCode = 503; res.end(); }, 30); }, {}, async ({ town, lines, asked }) => {
  const all = await Promise.all(Array.from({ length: 200 }, () => town.search('Paris')));
  assert.deepStrictEqual([new Set(all.map(({ status }) => status)), lines.length, asked.length], [new Set([502]), 1, 1]);
}));

test('the name of a town is one line of plain words, whoever says it', () => {
  const [{ name, area, country }] = townsFrom({ results: [{ ...PARIS, name: ' Pa\u0000ris\n\u202egnp.exe', admin1: 'Île-de\t-France\u200b', country: 'Fra\u0301nce' }] });
  assert.deepStrictEqual([name, area, country], ['Pa ris gnp.exe', 'Île-de -France', 'Fr\u00e1nce'.replace('\u00e1', 'á')]);
  assert.deepStrictEqual(townsFrom({ results: [{ ...PARIS, name: '\u202e\u0000 ' }] }), []);
});

test('of an answer with thousands of towns it looks at no more than it has asked for', () => {
  let looked = 0;
  const results = Array.from({ length: 5_000 }, () => ({ get name() { looked++; return 7; } }));
  assert.deepStrictEqual(townsFrom({ results }), []);
  assert.ok(looked > 0 && looked <= 60, `${looked} looks`);
});

/** Services that are no use: each as what it answers, and what the journal has of that. */
const USELESS = [
  ['an error', (_, res) => { res.statusCode = 503; res.end('later'); }, 'it answered 503'],
  ['a refusal in its own words', (url, res) => { res.statusCode = 400; json({ error: true, reason: `no ${url.searchParams.get('name')}` })(url, res); }, 'it answered 400'],
  ['a page', (_, res) => res.end('<html>Hello</html>'), 'its answer makes no sense'],
  ['nothing', (_, res) => res.end(), 'its answer makes no sense'],
  ['a line that is cut', (_, res) => { res.setHeader('content-length', 50); res.write('{"results":'); res.destroy(); }, 'it cannot be reached'],
  ['no end', (_, res) => { const more = () => { if (!res.destroyed && res.write('x'.repeat(32_000))) setImmediate(more); else if (!res.destroyed) res.once('drain', more); }; more(); }, 'its answer is too long'],
  ['another address', (_, res) => { res.statusCode = 302; res.setHeader('location', '/elsewhere'); res.end(); }, 'it cannot be reached'],
  ['no answer', () => { }, 'no answer'],
];
for (const [what, answers, says] of USELESS) {
  test(`a service that gives ${what} is no use, and is asked again the next time`, () => against(answers, { waitMs: 400 }, async ({ town, asked, lines }) => {
    for (const n of [1, 2]) {
      const { status, error, places } = await town.search('Springfield');
      assert.deepStrictEqual([status, places, asked.length], [502, undefined, n]);
      assert.ok(!/Springfield|127\.0\.0\.1/.test(error));
    }
    assert.strictEqual(await town.weather({ north: 48.85, east: 2.35 }), null);
    assert.ok(asked.every(({ path }) => path !== '/elsewhere'));
    assert.strictEqual(lines.length, 3);
    assert.ok(lines.every((l) => l.includes(says) && !/Springfield|48\.|2\.3|127\.0/.test(l)), lines.join('\n'));
  }));
}

test('the weather is asked for where the town is to ten kilometres, and nothing else is said', () => against(json(RAINS), {}, async ({ town, asked }) => {
  assert.deepStrictEqual(await town.weather({ name: 'Paris', north: 48.85, east: -0.04, tz: 'Europe/Paris' }), { falls: 'rain', much: 1, thunder: false, fog: false, clouds: 3, wind: 1, lies: false, sun: false, ices: null, rained: null });
  assert.deepStrictEqual([asked[0].path, asked[0].query], ['/weather', { latitude: '48.9', longitude: '-0.0', current: 'weather_code,cloud_cover,wind_speed_10m,snow_depth,temperature_2m', minutely_15: 'rain,showers', past_minutely_15: '4', forecast_minutely_15: '1' }]);
}));

test('every kind of weather there is a number for is one the garden can have', () => {
  const of = (weather_code, more = {}) => weatherFrom({ current: { weather_code, cloud_cover: 0, wind_speed_10m: 0, snow_depth: 0, ...more } });
  for (let code = 0; code < 100; code++) {
    const { falls, much, thunder, fog, clouds, wind, lies } = of(code);
    assert.ok([null, 'rain', 'snow'].includes(falls) && [0, 1, 2].includes(much) && clouds >= (falls ? 2 : 0) && clouds <= 3 && wind === 0 && lies === false, `${code}`);
    assert.ok((falls || much === 0) && (!thunder || falls === 'rain') && !(fog && falls), `${code}`);
  }
  assert.deepStrictEqual([0, 2, 45, 51, 65, 75, 82, 86, 95, 99].map((c) => { const { falls, much, thunder, fog } = of(c); return [falls, much, thunder, fog]; }), [
    [null, 0, false, false], [null, 0, false, false], [null, 0, false, true], ['rain', 0, false, false], ['rain', 2, false, false], ['snow', 2, false, false], ['rain', 2, false, false], ['snow', 2, false, false], ['rain', 1, true, false], ['rain', 2, true, false],
  ]);
  assert.deepStrictEqual([0, 24, 25, 59, 60, 87, 88, 100].map((cloud_cover) => of(1, { cloud_cover }).clouds), [0, 0, 1, 1, 2, 2, 3, 3]);
  assert.deepStrictEqual([0, 19.9, 20, 39, 40, 150].map((wind_speed_10m) => of(1, { wind_speed_10m }).wind), [0, 0, 1, 1, 2, 2]);
  assert.deepStrictEqual([0, 0.008, 0.01, 0.019, 0.02, 1.4, null, undefined, 'x'].map((snow_depth) => of(1, { snow_depth }).lies), [false, false, null, null, true, true, false, false, false], 'a centimetre of it may be what is left, or what has come so far');
  assert.deepStrictEqual(weatherFrom({ current: { weather_code: 3 } }), { falls: null, much: 0, thunder: false, fog: false, clouds: 0, wind: 0, lies: false, sun: false, ices: null, rained: null }, 'what is left out is nothing');
  // The sun comes through where there are some clouds, also while it rains.
  assert.deepStrictEqual([[1, 0], [1, 59], [80, 40], [80, 60], [3, 100], [3, null]].map(([code, cloud_cover]) => of(code, { cloud_cover }).sun), [true, true, true, false, false, false]);
  // It takes some cold until there is ice on a pond, and some warmth until that is gone.
  assert.deepStrictEqual([-12, -0.5, -0.4, 0, 1.4, 1.5, 20, null, 'x'].map((temperature_2m) => of(1, { temperature_2m }).ices), [true, true, null, null, null, false, false, null, null]);
  for (const body of [null, 'x', [], {}, { current: null }, { current: {} }, { current: { weather_code: '3' } }, { current: { weather_code: 3.5 } }, { error: true, reason: 'no' }]) assert.strictEqual(weatherFrom(body), null, JSON.stringify(body));
});

test('it knows for an hour that it has rained, and how long ago that was over', () => {
  const ago = (minutely_15) => weatherFrom({ current: { weather_code: 1 }, minutely_15 }).rained;
  // Each number is what fell in the quarter of an hour before its time, and the last of these times is about now.
  assert.deepStrictEqual([[0, 0, 0, 0, 0.4], [0, 0, 0, 0.4, 0], [0, 0.4, 0, 0, 0], [0.4, 0, 0, 0, 0], [0, 0, 0, 0, 0], [0.03, 0.03, 0.05, 0, 0.01]].map((rain) => ago({ time: [], rain, showers: [0, 0, 0, 0, 0] })), [0, 15, 45, null, null, null]);
  assert.deepStrictEqual([ago({ rain: [0, 0, 0, 0, 0], showers: [0, 0, 0.3, 0, 0] }), ago({ rain: [0, 0, 0.03, 0, 0], showers: [0, 0, 0.03, 0, 0] })], [30, 30], 'a shower is rain, too, and both together');
  for (const none of [undefined, null, 'x', [], {}, { rain: null }, { rain: 'x', showers: 5 }, { rain: ['x', null, {}] }]) assert.strictEqual(ago(none), null, JSON.stringify(none));
});

test('when the server stops nobody waits for an answer, and nothing is said of that', () => against(() => { }, { waitMs: 60_000 }, async ({ town, lines }) => {
  const [search, weather] = [town.search('Paris'), town.weather({ north: 1, east: 1 })];
  setTimeout(() => town.stop(), 50);
  assert.deepStrictEqual([(await search).status, await weather, lines.filter((l) => /weather/.test(l))], [502, null, []]);
}));
