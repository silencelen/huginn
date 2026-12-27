'use strict';
// The days that are special in the buddy's garden, by the date alone: the feasts, the longest night,
// and the day its family and its person met.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const C = require('../lib/buddy/calendar');

const DAY = 24 * 3600_000;
const HOUR = 3600_000;
const iso = (at) => new Date(at).toISOString().slice(0, 10);
/** Every special day of [year], as "MM-DD id name". */
function yearOf(year, o) {
  const out = [];
  for (let at = Date.UTC(year, 0, 1); at < Date.UTC(year + 1, 0, 1); at += DAY) {
    const it = C.dayOf(at, o);
    if (it) out.push(`${iso(at).slice(5)} ${it.id}${it.name ? ` ${it.name}` : ''}`);
  }
  return out;
}

test('the special days of a year, as they are where people have the feasts of the United States', () => {
  assert.deepStrictEqual(yearOf(2027, { usa: true }), [
    "01-01 new-year New Year's Day", '01-18 flag Martin Luther King Jr. Day', "02-14 valentine Valentine's Day", "02-15 flag Presidents' Day",
    "03-17 patrick St. Patrick's Day", '03-27 easter', '03-28 easter Easter Sunday', '03-29 easter', '05-31 flag Memorial Day', '06-19 flag Juneteenth',
    '07-04 fourth the Fourth of July', '09-06 flag Labor Day', '10-31 halloween Halloween', '11-11 flag Veterans Day', '11-25 thanksgiving Thanksgiving',
    '12-21 longest-night the longest night of the year', '12-24 christmas Christmas Eve', '12-25 christmas Christmas Day', '12-26 christmas', "12-31 new-year New Year's Eve",
  ]);
});

test('elsewhere there are those that people have everywhere, and in the south the longest night is in June', () => {
  const north = yearOf(2027);
  assert.deepStrictEqual(north.filter((d) => /flag|fourth|thanksgiving/.test(d)), []);
  assert.strictEqual(north.length, yearOf(2027, { usa: true }).length - 8);
  const longest = (o) => yearOf(2027, o).filter((d) => d.includes('longest'));
  assert.deepStrictEqual([longest({}), longest({ hemisphere: 'south' })].map(([d]) => d.slice(0, 5)), ['12-21', '06-21']);
});

test('Easter is on the Sunday it is on', () => {
  for (const day of ['2024-03-31', '2025-04-20', '2026-04-05', '2027-03-28', '2028-04-16', '2029-04-01', '2030-04-21', '2035-03-25', '2038-04-25', '2049-04-18', '2076-04-19', '2100-03-28']) {
    assert.deepStrictEqual(C.dayOf(Date.parse(`${day}T00:00:00Z`)), { id: 'easter', name: 'Easter Sunday' }, day);
  }
  for (let year = 2024; year < 2200; year++) assert.ok(yearOf(year).filter((d) => d.endsWith('Easter Sunday')).every((d) => new Date(`${year}-${d.slice(0, 5)}T00:00:00Z`).getUTCDay() === 0), `${year}`);
});

test('every name is one of the closed list, and every feast one of those', () => {
  const seen = { id: new Set(), name: new Set() };
  for (const hemisphere of ['north', 'south']) for (let at = Date.UTC(2026, 0, 1); at < Date.UTC(2028, 0, 1); at += DAY) {
    const { id, name } = C.dayOf(at, { hemisphere, usa: true }) || {};
    if (id) seen.id.add(id);
    if (name) seen.name.add(name);
  }
  assert.deepStrictEqual([...seen.id].sort(), [...C.IDS].sort());
  assert.deepStrictEqual([...seen.name].sort(), [...C.NAMES].sort());
  assert.strictEqual(new Set(C.NAMES).size, C.NAMES.length);
});

test('a time zone of the United States is one, and no other', (t) => {
  for (const zone of ['America/New_York', 'America/Los_Angeles', 'America/Phoenix', 'America/Indiana/Knox', 'America/North_Dakota/Center', 'America/Kentucky/Louisville', 'America/Puerto_Rico', 'Pacific/Honolulu', 'Pacific/Guam', 'US/Pacific', 'EST5EDT', 'Navajo']) assert.strictEqual(C.isUsa(zone), true, zone);
  for (const zone of ['America/Toronto', 'America/Mexico_City', 'America/Tijuana', 'America/Argentina/Buenos_Aires', 'Europe/London', 'Pacific/Auckland', 'UTC', 'Etc/GMT+5', '', null, undefined, 'America', 'America/', 'constructor', '*']) assert.strictEqual(C.isUsa(zone), false, `${zone}`);
  // Every zone there is, by the countries in this machine's own list of them.
  let list = '';
  try { list = fs.readFileSync('/usr/share/zoneinfo/zone.tab', 'utf8'); } catch { t.diagnostic('no list of zones on this machine'); }
  for (const [country, , zone] of list.split('\n').filter((l) => l && l[0] !== '#').map((l) => l.split('\t'))) assert.strictEqual(C.isUsa(zone), ['US', 'PR', 'GU', 'VI', 'AS', 'MP', 'UM'].includes(country), `${zone} in ${country}`);
});

test('the years since they met are over on the same date, and on the 28th of February for whoever met on the 29th', () => {
  const on = (day, met) => C.yearsOn(Date.parse(`${day}T00:00:00Z`), Date.parse(`${met}T18:30:00Z`));
  assert.deepStrictEqual(['2026-12-22', '2027-12-21', '2027-12-22', '2027-12-23', '2031-12-22', '2025-12-22'].map((d) => on(d, '2026-12-22')), [0, 0, 1, 0, 5, 0]);
  assert.deepStrictEqual(['2029-02-28', '2029-03-01', '2032-02-28', '2032-02-29'].map((d) => on(d, '2028-02-29')), [1, 0, 0, 4]);
});

test('a feast goes on until the morning after, and a cake waits for three days', () => {
  const met = Date.UTC(2025, 11, 25, 9);
  const at = (day, hour, o = {}) => C.special(Date.UTC(2026, 11, day) + hour * HOUR, { met, ...o });
  assert.deepStrictEqual([at(26, 23), at(27, 4), at(27, 5)].map((s) => [s.feast, s.since && iso(s.since), s.name]), [['christmas', '2026-12-26', null], ['christmas', '2026-12-26', null], [null, null, null]]);
  assert.deepStrictEqual([24, 25, 26, 28, 29].map((d) => at(d, 12).met), [null, { years: 1, ago: 0 }, { years: 1, ago: 1 }, { years: 1, ago: 3 }, null]);
  assert.strictEqual(at(25, 12, { met: null }).met, null);
  assert.strictEqual(C.special(Date.UTC(2025, 11, 25, 12), { met }).met, null, 'nor on the day itself');
});

test('there are fireworks in the first minutes of a year, and on the evening of the Fourth of July', () => {
  const lit = (at, o) => (C.special(at, o).fireworks || []).map((t) => new Date(t).toISOString().slice(0, 16));
  const [from, to] = ['2027-01-01T00:00', '2027-01-01T00:40'];
  assert.deepStrictEqual([Date.UTC(2026, 11, 31, 1), Date.UTC(2026, 11, 31, 23, 59), Date.UTC(2027, 0, 1), Date.UTC(2027, 0, 1, 0, 39)].map((at) => lit(at)), Array(4).fill([from, to]));
  assert.deepStrictEqual([lit(Date.UTC(2027, 0, 1, 0, 40)), lit(Date.UTC(2026, 11, 30, 23)), lit(Date.UTC(2027, 6, 4, 12))], [[], [], []]);
  assert.deepStrictEqual(lit(Date.UTC(2027, 6, 4, 12), { usa: true }), ['2027-07-04T21:00', '2027-07-04T23:00']);
  assert.deepStrictEqual(lit(Date.UTC(2027, 6, 4, 23), { usa: true }), []);
});
