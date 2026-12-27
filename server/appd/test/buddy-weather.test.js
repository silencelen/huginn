'use strict';
// The town the buddy's garden is in, as its person sets it: who is asked about it and when, and what a client hears of that.

const { test } = require('node:test');
const assert = require('node:assert');
const { timed, DAY } = require('./fixtures/buddy-rig');

const OSLO = { name: 'Oslo', area: 'Oslo', country: 'Norway', north: 59.91, east: 10.75, tz: 'Europe/Oslo' };
const PARIS = { name: 'Paris', area: null, country: 'France', north: 48.85, east: 2.35, tz: 'Europe/Paris' };
const FINE = { falls: null, much: 0, thunder: false, fog: false, clouds: 0, wind: 0, lies: false };
const SNOWS = { ...FINE, falls: 'snow', much: 1, clouds: 3, lies: true };
/** In the words those services ask for, each with its link. */
const GEONAMES = { text: 'Location data based on GeoNames', url: 'https://www.geonames.org/' };
const CREDIT = [{ text: 'Weather data by Open-Meteo.com', url: 'https://open-meteo.com/' }, { text: 'CC BY 4.0', url: 'https://creativecommons.org/licenses/by/4.0/' }, GEONAMES];

/** Somebody who knows of all towns what [says] says: (name) => the weather, null, or a promise of one of them. */
function told(says = () => FINE) {
  const asked = [];
  return { asked, says, stopped: false, async search(name) { asked.push(`which: ${name}`); return name === 'x' ? { status: 400, error: 'no name' } : { places: [OSLO] }; }, async weather(place) { asked.push(place.name); return this.says(place.name); }, stop() { this.stopped = true; } };
}
async function there(body, town = told(), more = {}) {
  const w = await timed({ town, ...more });
  const view = async () => (await w.call('GET', '/v1/buddy')).body;
  const sets = async (place) => { const r = await w.call('POST', '/v1/buddy/settings', { place }); assert.strictEqual(r.status, 200); return r.body; };
  try { assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200); await body({ ...w, town, view, sets, weather: async () => (await view()).town }); } finally { await w.close(); }
}

test('nobody is asked anything before a town is looked for or set', () => there(async ({ town, view, call, go, tick, sets }) => {
  for (let i = 0; i < 6; i++) { assert.strictEqual((await view()).town, null); await call('GET', '/v1/garden'); go(40); await tick(); }
  assert.deepStrictEqual(town.asked, []);
  // Nor once it is where the server is again.
  await sets(OSLO); await tick(); assert.deepStrictEqual(town.asked, ['Oslo']);
  assert.strictEqual((await sets(null)).town, null);
  go(40); await view(); await tick(); assert.deepStrictEqual([(await view()).town, town.asked.length], [null, 1]);
}));

test('the towns of a name come with who says so, and what is no name is refused', () => there(async ({ call, town }) => {
  assert.deepStrictEqual(await call('GET', '/v1/buddy/places?name=os%20lo'), { status: 200, body: { places: [OSLO], credit: [GEONAMES, { text: 'Open-Meteo.com', url: 'https://open-meteo.com/' }] } });
  assert.deepStrictEqual(town.asked, ['which: os lo']);
  assert.deepStrictEqual(await call('GET', '/v1/buddy/places?name=x'), { status: 400, body: { error: 'no name' } });
  assert.strictEqual((await call('POST', '/v1/buddy/places', { name: 'oslo' })).status, 405);
}));

test('a town that has been picked from the list can be set as it is there', () => there(async ({ call, sets }) => {
  const { places: [picked] } = (await call('GET', '/v1/buddy/places?name=oslo')).body;
  const { settings } = await sets(picked);
  assert.deepStrictEqual([settings.place, settings.zone, settings.hemisphere], [OSLO, 'Europe/Oslo', 'north']);
}));

test('the weather there is asked for as it is set, and then every half hour while somebody looks', () => there(async ({ town, sets, tick, weather, go, call, hub }) => {
  town.says = () => SNOWS;
  assert.deepStrictEqual((await sets(OSLO)).town, { weather: null, credit: CREDIT }, 'nobody waits for it');
  await hub.settle();
  assert.deepStrictEqual(await weather(), { weather: SNOWS, credit: CREDIT });
  for (let i = 0; i < 29; i++) { go(1); await weather(); await call('GET', '/v1/garden'); await tick(); }
  assert.deepStrictEqual(town.asked, ['Oslo']);
  go(1); town.says = () => FINE; await weather(); await hub.settle();
  assert.deepStrictEqual([town.asked.length, (await weather()).weather], [2, FINE]);
  // Whoever has the garden open asks for nothing else.
  for (let i = 0; i < 3; i++) { go(10); await call('GET', '/v1/garden'); await tick(); }
  assert.strictEqual(town.asked.length, 3);
}));

test('nobody asks for whoever does not look', () => there(async ({ town, sets, tick, weather, go, hub }) => {
  await sets(OSLO); await weather(); await hub.settle();
  for (let i = 0; i < 20; i++) { go(60); await tick(); }
  assert.deepStrictEqual(town.asked, ['Oslo']);
  // What was told so long ago is not what it is like now. As they come back it is asked at once.
  assert.strictEqual((await weather()).weather, null); await hub.settle();
  assert.deepStrictEqual([town.asked.length, (await weather()).weather], [2, FINE]);
}));

test('where nobody can say, the last one counts for some hours, and it is asked again ten minutes later', () => there(async ({ town, sets, weather, go, hub }) => {
  town.says = () => SNOWS; await sets(OSLO); await weather(); await hub.settle();
  town.says = () => null; go(30); await weather(); await hub.settle(); assert.strictEqual(town.asked.length, 2);
  go(9); await weather(); await hub.settle(); assert.deepStrictEqual([town.asked.length, (await weather()).weather], [2, SNOWS]);
  go(1); await weather(); await hub.settle(); assert.strictEqual(town.asked.length, 3);
  for (let i = 0; i < 14; i++) { go(10); await weather(); await hub.settle(); }
  assert.deepStrictEqual((await weather()).weather, null, 'three hours old');
  assert.strictEqual(town.asked.length, 17);
}));

test('another town has none of the weather of the one before it, whichever answer comes first', async () => {
  let says;
  await there(async ({ town, sets, weather, hub }) => {
    town.says = (name) => (name === 'Oslo' ? new Promise((ok) => { says = () => ok(SNOWS); }) : FINE);
    await sets(OSLO); await new Promise((ok) => setImmediate(ok));
    assert.strictEqual((await sets(PARIS)).town.weather, null);
    says(); await hub.settle();
    assert.deepStrictEqual([town.asked, (await weather()).weather], [['Oslo', 'Paris'], FINE]);
    // And back again, at once.
    town.says = () => SNOWS; assert.strictEqual((await sets(OSLO)).town.weather, null); await hub.settle();
    assert.deepStrictEqual((await weather()).weather, SNOWS);
  });
});

test('a town that is taken away and set again is asked for at once, and another name for it changes nothing', () => there(async ({ town, sets, weather, hub, go }) => {
  await sets(OSLO); await hub.settle();
  go(2);
  assert.deepStrictEqual([(await sets({ ...OSLO, area: null })).town.weather, (await sets(null)).town, town.asked.length], [FINE, null, 1]);
  await sets(OSLO); await hub.settle();
  assert.deepStrictEqual([(await weather()).weather, town.asked.length], [FINE, 2]);
  // Taken away while somebody is being asked: what they say then is of no town.
  let says;
  town.says = () => new Promise((ok) => { says = () => ok(SNOWS); });
  go(40); await weather(); await new Promise((ok) => setImmediate(ok));
  assert.strictEqual(town.asked.length, 3);
  await sets(null); says(); await hub.settle();
  town.says = () => SNOWS;
  await sets(OSLO); await hub.settle();
  assert.deepStrictEqual([(await weather()).weather, town.asked.length], [SNOWS, 4]);
}));

test('whoever tries many towns one after the other has it asked about six of them in a minute', () => there(async ({ town, sets, weather, go, hub }) => {
  for (let i = 0; i < 10; i++) { await sets(i % 2 ? PARIS : OSLO); await hub.settle(); }
  assert.strictEqual(town.asked.length, 6);
  go(1); await weather(); await hub.settle();
  assert.deepStrictEqual([town.asked.length, town.asked.at(-1), (await weather()).weather], [7, 'Paris', FINE]);
}));

test('a server that cannot look for towns says so, and one that stops asks for nothing more', async () => {
  await there(async ({ call, view, sets }) => {
    assert.strictEqual((await call('GET', '/v1/buddy/places?name=oslo')).status, 404);
    await sets(OSLO); assert.strictEqual((await view()).town, null);
  }, null);
  await there(async ({ town, sets, hub, go, call }) => { await sets(OSLO); await hub.settle(); hub.stop(); go(DAY / 60_000); await call('GET', '/v1/buddy'); assert.deepStrictEqual([town.stopped, town.asked], [true, ['Oslo']]); });
});
