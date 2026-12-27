'use strict';
// The buddy's clock: the person's local time, when it is dark there, seasons by
// hemisphere, and what its days are called.

const { test } = require('node:test');
const assert = require('node:assert');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const C = require('../lib/buddy/clock');
const { townOf } = require('../lib/buddy/zones');
const S = require('../lib/buddy/state');

test('it is dark from eleven until five, and while it is in its bed from the evening until it gets up', () => {
  const dark = (hour, abed) => C.clockFacts(Date.UTC(2026, 11, 11, 0, hour * 60), { abed }).dark;
  const hours = [0, 4.9, 5, 8.9, 9, 14, 20.9, 21, 22.9, 23];
  assert.deepStrictEqual(hours.filter((h) => dark(h, false)), [0, 4.9, 23]);
  assert.deepStrictEqual(hours.filter((h) => dark(h, true)), [0, 4.9, 5, 8.9, 21, 22.9, 23], 'asleep by day it lies in the sun');
  assert.deepStrictEqual(hours.filter((h) => C.clockFacts(Date.UTC(2026, 11, 11, 0, h * 60), { upAgain: true }).dark), [0, 4.9, 21, 22.9, 23], 'the sun does not come out again for whoever gets up in the evening');
  assert.deepStrictEqual([true, false, undefined, 'yes'].map((abed) => C.clockFacts(0, { abed }).night), [true, false, false, false]);
});

/** When it gets dark over a place on a day, by the clock of there: [light, red, dark] in minutes. */
const sun = (north, east, day, offset) => { const { light, red, dark } = C.sunOver([north, east], Date.parse(`${day}T12:00:00Z`), offset); return [light, red, dark]; };
const hm = (minute) => `${String(Math.floor(minute / 60)).padStart(2, '0')}:${String(minute % 60).padStart(2, '0')}`;

test('the sun goes down when it does there, to a few minutes', () => {
  // Sunrise and sunset as almanacs have them, by the clock of the place.
  for (const [town, north, east, day, offset, up, down] of [
    ['London', 51.51, -0.13, '2026-12-21', 0, 8 * 60 + 4, 15 * 60 + 53], ['London', 51.51, -0.13, '2026-06-21', 60, 4 * 60 + 43, 21 * 60 + 21],
    ['New York', 40.71, -74.01, '2026-03-20', -240, 6 * 60 + 59, 19 * 60 + 8], ['Los Angeles', 34.05, -118.24, '2026-12-25', -480, 6 * 60 + 56, 16 * 60 + 49],
    ['Sydney', -33.87, 151.21, '2026-12-21', 660, 5 * 60 + 41, 20 * 60 + 5], ['Tokyo', 35.68, 139.69, '2026-09-23', 540, 5 * 60 + 29, 17 * 60 + 38],
    ['Quito', -0.23, -78.5, '2026-06-21', -300, 6 * 60 + 12, 18 * 60 + 19], ['Reykjavik', 64.15, -21.94, '2026-03-20', 0, 7 * 60 + 26, 19 * 60 + 45],
  ]) {
    const [light, red, dark] = sun(north, east, day, offset);
    assert.ok(Math.abs(red + 10 - down) <= 3 && dark === red + 30, `${town}, ${day}: red from ${hm(red)}, dark at ${hm(dark)}, and it sets at ${hm(down)}`);
    assert.ok(Math.abs(light - Math.max(5 * 60, up - 20)) <= 3, `${town}, ${day}: light at ${hm(light)}, and it rises at ${hm(up)}`);
  }
});

test('where the sun does not go down, or does not come up, there is an evening and a morning all the same', () => {
  assert.deepStrictEqual(sun(69.65, 18.96, '2026-12-21', 60), [9 * 60, 15 * 60, 15 * 60 + 30], 'Tromso in the polar night');
  assert.deepStrictEqual(sun(69.65, 18.96, '2026-06-21', 120), [5 * 60, 22 * 60, 22 * 60 + 30], 'and under the midnight sun');
  for (const [north, east] of [[90, 0], [-90, 0], [0, 180], [0, -180], [66.56, 25]]) for (let day = 0; day < 365; day += 5) {
    const { light, red, dark } = C.sunOver([north, east], Date.UTC(2026, 0, 1 + day, 12), Math.round(east / 15) * 60);
    assert.ok([light, red, dark].every(Number.isInteger) && light >= 5 * 60 && light <= 9 * 60 && dark >= 15.5 * 60 && dark <= 22.5 * 60 && red === dark - 30, `${north}, ${east}, day ${day}: ${light}, ${red}, ${dark}`);
  }
});

test('at the date line, where a clock can be a day ahead of its place, the sun goes down when it does there', () => {
  // By the almanac: Nuku'alofa, Taveuni and Kiritimati are ahead of UTC and west of its line, Attu the other way round.
  for (const [town, north, east, day, offset, hour, minute] of [
    ["Nuku'alofa", -21.14, -175.2, '2027-01-15', 780, 19, 28], ["Nuku'alofa", -21.14, -175.2, '2027-06-21', 780, 18, 8],
    ['Taveuni', -16.85, -179.97, '2027-03-21', 720, 18, 10], ['Kiritimati', 1.87, -157.4, '2027-09-21', 840, 18, 26], ['Attu', 52.9, 172.9, '2027-03-21', -540, 21, 44],
  ]) {
    const [light, red, dark] = sun(north, east, day, offset);
    assert.ok(Math.abs(dark - 20 - (hour * 60 + minute)) <= 3, `${town}, ${day}: dark at ${hm(dark)}, and it sets at ${hour}:${minute}`);
    assert.ok(light < 9 * 60 + 1 && light >= 5 * 60 && red === dark - 30, town);
  }
  // Of all the zones there are none has the latest light and the latest evening on one day: that is no day at all.
  for (const zone of Intl.supportedValuesOf('timeZone')) {
    const place = townOf(zone);
    if (!place) continue;
    for (const month of [0, 3, 6, 9]) {
      const at = Date.UTC(2027, month, 21, 12);
      const { light, dark } = C.sunOver(place, at, S.offsetMinutes({ settings: { place: null, tz: null } }, at, zone));
      const middle = (light + dark) / 2;
      assert.ok((light === 540 && dark === 930) || (light === 300 && dark === 1350) || Math.abs(middle - 750) < 210, `${zone}, month ${month + 1}: light at ${hm(light)}, dark at ${hm(dark)}`);
      assert.ok(!(light === 540 && dark === 1350), zone);
    }
  }
});

test('on which minute a day gets dark one knows for any day', () => {
  const oslo = { zone: 'Europe/Oslo', utcOffsetMinutes: 60 };
  assert.deepStrictEqual([C.darkFrom('2026-12-21', oslo), C.darkFrom('2026-12-21', { zone: 'UTC' }), C.darkFrom('2026-12-21')], [C.sunOver(townOf('Europe/Oslo'), Date.UTC(2026, 11, 21, 11), 60).dark, 23 * 60, 23 * 60]);
  assert.ok(C.darkFrom('2027-06-21', { ...oslo, utcOffsetMinutes: 120 }) > 22 * 60);
  assert.strictEqual(C.darkFrom('2026-12-21', { ...oslo, place: [-33.9, 18.4] }), C.sunOver([-33.9, 18.4], Date.UTC(2026, 11, 21, 11), 60).dark, 'a town goes before the zone');
});

test('by a place, or by that of its zone, it is dark when the sun is down, whatever it does itself; and red just before that', () => {
  const at = (hour, o = {}) => C.clockFacts(Date.UTC(2026, 11, 11, 0, Math.round(hour * 60)), { zone: 'Europe/London', ...o });
  const hours = [0, 4.9, 7, 8, 12, 15.5, 15.75, 15.9, 16.3, 17, 20.9, 21, 22.9, 23];
  for (const o of [{}, { abed: true }, { upAgain: true }]) assert.deepStrictEqual(hours.filter((h) => at(h, o).dark), [0, 4.9, 7, 16.3, 17, 20.9, 21, 22.9, 23], JSON.stringify(o));
  assert.deepStrictEqual(hours.filter((h) => at(h).dusk), [15.75, 15.9]);
  const { dusk } = at(15.9);
  assert.ok(dusk[1] - dusk[0] === 30 && dusk[0] <= 15.75 * 60 && dusk[1] > 15.9 * 60, `${dusk}`);
  // Late it is by the clock, and when it sleeps.
  assert.deepStrictEqual([hours.filter((h) => at(h).late), hours.filter((h) => !at(h, { abed: true }).late)], [[0, 4.9, 23], []]);
  // A place goes before the zone: in the north of the same one the sun has gone down before that.
  assert.deepStrictEqual([at(15.5, { place: [60.15, -1.15] }).dark, at(15.5).dark, at(17, { zone: null, place: [51.5, 0] }).dark, at(17, { zone: 'UTC' }).dark], [true, false, true, false]);
  // On the longest night it is dark at five wherever that is, and red before that. Where nobody knows where the sun is it is not.
  const longest = (h, zone = 'Asia/Singapore') => { const { dark, dusk } = C.clockFacts(Date.UTC(2026, 11, 21, 0, Math.round((h - 8) * 60)), { utcOffsetMinutes: 480, zone }); return dark || dusk; };
  assert.deepStrictEqual([16.4, 16.5, 16.9, 17, 22].map((h) => longest(h)), [null, [990, 1020], [990, 1020], true, true]);
  assert.deepStrictEqual([16.4, 16.5, 16.9, 17].map((h) => longest(h, null)), [null, null, null, true]);
});

test('every zone there is lies somewhere, by its older names too, and what is nowhere is none', (t) => {
  assert.deepStrictEqual([townOf('Europe/London'), townOf('europe/london'), townOf('US/Pacific'), townOf('Japan')], [[52, 0], [52, 0], [34, -118], [36, 140]]);
  for (const zone of ['UTC', 'Etc/UTC', 'Etc/GMT+3', 'GMT', 'EST5EDT', '', null, undefined, 7, 'constructor', '__proto__', 'Europe']) assert.strictEqual(townOf(zone), null, `${zone}`);
  // As far as this machine's own list goes. A new one is nowhere until it is in there: then the clock says when it is dark.
  let list = '';
  try { list = fs.readFileSync('/usr/share/zoneinfo/zone.tab', 'utf8'); } catch { t.diagnostic('no list of zones on this machine'); }
  const off = list.split('\n').filter((l) => l && l[0] !== '#').map((l) => l.split('\t')).filter(([, at, zone]) => {
    const [, ns, lat, ew, lon] = /^([+-])(\d+)([+-])(\d+)$/.exec(at);
    const degrees = (sign, v, whole) => (sign === '-' ? -1 : 1) * (Number(v.slice(0, whole)) + Number(v.slice(whole, whole + 2)) / 60);
    const is = townOf(zone);
    return !is || Math.abs(is[0] - degrees(ns, lat, 2)) > 0.51 || Math.abs(is[1] - degrees(ew, lon, 3)) > 0.51;
  });
  assert.ok(off.length <= 5, `${off.map(([, , zone]) => zone)}`);
});

test('the host\'s own clock is asked once a second at most, counts the time it slept, and never goes back', () => {
  let own = 0;
  let host = 5_000_000;
  let asked = 0;
  const up = C.hostClock({ read: () => { asked++; return `${(host / 1000).toFixed(2)} 9.87\n`; }, own: () => own });
  assert.deepStrictEqual([up(), up()], [5_000_000, 5_000_000]);
  own = 999;
  assert.deepStrictEqual([up(), asked], [5_000_999, 1]);
  own = 1000;
  host = 5_000_990; // rounded down
  assert.deepStrictEqual([up(), asked], [5_000_999, 2]);
  own = 2000; // the process's clock stood still while the host slept for an hour
  host = 8_602_000;
  assert.deepStrictEqual([up(), asked], [8_602_000, 3]);
  own = 2500;
  assert.strictEqual(up(), 8_602_500);
});

test('a reading of it that fails says nothing: the clock goes on, and is neither wrong nor stopped after it', () => {
  let own = 0;
  let host = () => '5000.00 9.87\n';
  const up = C.hostClock({ read: () => host(), own: () => own });
  assert.strictEqual(up(), 5_000_000);
  // No file, an empty one, one cut short in three places, and one that says nothing.
  for (const bad of [() => { throw new Error('EMFILE'); }, () => '', () => '50', () => '500000', () => '5000000.00', () => '0.00 0.00\n', () => 'soon 9.87\n']) {
    host = bad;
    own += 1500;
    assert.strictEqual(up(), 5_000_000 + own);
  }
  own += 1500;
  host = () => '5099.00 9.87\n';
  assert.strictEqual(up(), 5_099_000, 'a good reading counts again');

  // The real one, in a process that has no file descriptor left for a moment.
  const out = execFileSync('sh', ['-c', `ulimit -n 64; exec '${process.execPath}' '${path.join(__dirname, 'fixtures', 'clock-without-descriptors.js')}'`], { encoding: 'utf8' });
  const [before, during, later] = JSON.parse(out);
  assert.ok(before > 0 && during - before < 10_000 && later - before < 10_000, out);
  assert.ok(during >= before && later > during, out);
});

test('the local hour follows the person\'s offset', () => {
  const t = Date.UTC(2026, 11, 21, 7, 30); // 07:30 UTC
  assert.strictEqual(C.clockFacts(t, { utcOffsetMinutes: 0 }).hour, 7);
  assert.strictEqual(C.clockFacts(t, { utcOffsetMinutes: -480 }).hour, 23);
  assert.strictEqual(C.clockFacts(t, { utcOffsetMinutes: -480 }).dark, true);
  assert.strictEqual(C.clockFacts(t, { utcOffsetMinutes: 60 }).dark, false);
  assert.deepStrictEqual([0, -480, 60, 825].map((offset) => C.minuteOf(t, offset)), [450, 23 * 60 + 30, 510, 21 * 60 + 15]);
});

test('seasons flip in the south', () => {
  assert.strictEqual(C.seasonOf(0, 'north'), 'winter');
  assert.strictEqual(C.seasonOf(0, 'south'), 'summer');
  assert.strictEqual(C.seasonOf(6, 'north'), 'summer');
  assert.strictEqual(C.seasonOf(9, 'south'), 'spring');
});

test('close to the equator there is no winter, wherever that is said: by the town that is set, or by the zone', () => {
  const seasons = (o) => [0, 3, 6, 9].map((month) => C.clockFacts(Date.UTC(2027, month, 15, 12), o).season);
  for (const zone of ['Asia/Singapore', 'Asia/Bangkok', 'Pacific/Honolulu', 'Asia/Dubai', 'Africa/Nairobi']) assert.deepStrictEqual(seasons({ zone, hemisphere: C.halfOf(zone) }), Array(4).fill('summer'), zone);
  assert.deepStrictEqual(seasons({ zone: 'Europe/London', place: [1.29, 103.85] }), Array(4).fill('summer'));
  assert.deepStrictEqual(seasons({ zone: 'Asia/Singapore', place: [51.51, -0.13] }), ['winter', 'spring', 'summer', 'autumn']);
  for (const [zone, first] of [['Europe/London', 'winter'], ['America/New_York', 'winter'], ['Asia/Tokyo', 'winter'], ['Australia/Sydney', 'summer'], ['UTC', 'winter']]) assert.strictEqual(seasons({ zone, hemisphere: C.halfOf(zone) })[0], first, zone);
});

test('a zone is in the half of the world its place is in', (t) => {
  for (const zone of ['Australia/Sydney', 'America/Sao_Paulo', 'America/Argentina/Buenos_Aires', 'America/Buenos_Aires', 'Africa/Johannesburg', 'Pacific/Auckland', 'NZ', 'Antarctica/Troll']) assert.strictEqual(C.halfOf(zone), 'south', zone);
  for (const zone of ['Europe/London', 'America/New_York', 'Asia/Tokyo', 'Pacific/Honolulu', 'Africa/Cairo', 'America/Boa_Vista', 'UTC', 'Etc/GMT+3', '', null, undefined, 'constructor', '*']) assert.strictEqual(C.halfOf(zone), 'north', `${zone}`);
  // Every zone there is, by the places in this machine's own list of them.
  let list = '';
  try { list = fs.readFileSync('/usr/share/zoneinfo/zone.tab', 'utf8'); } catch { t.diagnostic('no list of zones on this machine'); }
  for (const [, at, zone] of list.split('\n').filter((l) => l && l[0] !== '#').map((l) => l.split('\t'))) assert.strictEqual(C.halfOf(zone), at[0] === '-' ? 'south' : 'north', `${zone} at ${at}`);
});

test('the longest night begins at five in the afternoon, and goes on until the morning', () => {
  const at = (day, hour, o = {}) => C.clockFacts(Date.UTC(2026, 11, day, hour), o);
  assert.deepStrictEqual([16, 17, 22].map((h) => at(21, h).dark), [false, true, true]);
  assert.deepStrictEqual([17, 22].map((h) => at(20, h).dark), [false, false], 'only that one');
  assert.deepStrictEqual([at(21, 12), at(22, 4), at(22, 5)].map((f) => [f.feast, f.feastDay, f.today]),
    [['longest-night', '2026-12-21', 'the longest night of the year'], ['longest-night', '2026-12-21', null], [null, null, null]]);
  assert.deepStrictEqual([at(21, 18, { hemisphere: 'south' }).dark, C.clockFacts(Date.UTC(2026, 5, 21, 18), { hemisphere: 'south' }).dark], [false, true]);
});

test('the day is that of where its person is', () => {
  const eve = Date.UTC(2026, 11, 25, 6);
  assert.deepStrictEqual([-480, 0].map((utcOffsetMinutes) => C.clockFacts(eve, { utcOffsetMinutes }).today), ['Christmas Eve', 'Christmas Day']);
  const fourth = (zone) => C.clockFacts(Date.UTC(2027, 6, 5, 3, 30), { utcOffsetMinutes: -420, zone });
  assert.deepStrictEqual(['America/Los_Angeles', 'America/Tijuana', undefined].map((zone) => [fourth(zone).today, fourth(zone).feast]), [['the Fourth of July', 'fourth'], [null, null], [null, null]]);
  const { fireworks } = fourth('America/Los_Angeles');
  assert.deepStrictEqual(fireworks.map((at) => new Date(at).toISOString()), ['2027-07-05T04:00:00.000Z', '2027-07-05T06:00:00.000Z'], 'at nine there');
});

test('it waits up for the fireworks, from three hours before them until they are over', () => {
  const up = (day, hour, minute = 0) => C.waitsUp(Date.UTC(2026, 11, day, hour, minute), 0, 'Europe/Berlin');
  assert.deepStrictEqual([up(31, 20, 59), up(31, 21), up(32, 0), up(32, 0, 39), up(32, 0, 40), up(30, 22)], [false, true, true, true, false, false]);
  assert.deepStrictEqual(['America/Denver', 'Europe/Berlin'].map((zone) => C.waitsUp(Date.UTC(2027, 6, 4, 22), 0, zone)), [true, false]);
});
