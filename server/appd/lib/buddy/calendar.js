'use strict';
/**
 * The days that are special in its garden: the feasts there are where its person is, the longest night, and every year the
 * day they met. Pure, and by the date alone: the caller says what day it is, and where.
 *
 * What a special day looks like is in festive.js, and what it has on for it in art.js.
 */

const DAY = 24 * 3600_000;
const HOUR = 60;

const date = (year, month, day) => Date.UTC(year, month - 1, day);
/** The same day every year. */
const on = (month, day) => (year) => date(year, month, day);
/** The [n]th [weekday] (0 is a Sunday) of [month], or the last one of it for -1. */
const the = (n, weekday, month) => (year) => {
  if (n < 0) { const last = date(year, month + 1, 0); return last - ((new Date(last).getUTCDay() - weekday + 7) % 7) * DAY; }
  const first = date(year, month, 1);
  return first + (((weekday - new Date(first).getUTCDay() + 7) % 7) + (n - 1) * 7) * DAY;
};
/** Easter Sunday in the calendar most of the world goes by (the reckoning of Meeus, Jones and Butcher). */
function easter(year) {
  const [a, b, c] = [year % 19, Math.floor(year / 100), year % 100];
  const h = (19 * a + b - (b >> 2) - Math.floor((b - Math.floor((b + 8) / 25) + 1) / 3) + 15) % 30;
  const l = (32 + 2 * (b % 4) + 2 * (c >> 2) - h - (c % 4)) % 7;
  const m = Math.floor((a + 11 * h + 22 * l) / 451);
  const n = h + l - 7 * m + 114;
  return date(year, Math.floor(n / 31), (n % 31) + 1);
}

/**
 * The feasts. [id] is what the garden and the buddy are dressed for, and [name] what that very day is called. Some begin on
 * the evening before, or go on for a day: [names] has those with a name of their own. `usa`: only where people have it.
 */
const FEASTS = Object.freeze([
  { id: 'new-year', on: on(1, 1), name: "New Year's Day", before: 1, names: { '-1': "New Year's Eve" } },
  { id: 'flag', on: the(3, 1, 1), name: 'Martin Luther King Jr. Day', usa: true },
  { id: 'valentine', on: on(2, 14), name: "Valentine's Day" },
  { id: 'flag', on: the(3, 1, 2), name: "Presidents' Day", usa: true },
  { id: 'patrick', on: on(3, 17), name: "St. Patrick's Day" },
  { id: 'easter', on: easter, name: 'Easter Sunday', before: 1, after: 1 },
  { id: 'flag', on: the(-1, 1, 5), name: 'Memorial Day', usa: true },
  { id: 'flag', on: on(6, 19), name: 'Juneteenth', usa: true },
  { id: 'fourth', on: on(7, 4), name: 'the Fourth of July', usa: true },
  { id: 'flag', on: the(1, 1, 9), name: 'Labor Day', usa: true },
  { id: 'halloween', on: on(10, 31), name: 'Halloween' },
  { id: 'flag', on: on(11, 11), name: 'Veterans Day', usa: true },
  { id: 'thanksgiving', on: the(4, 4, 11), name: 'Thanksgiving', usa: true },
  { id: 'christmas', on: on(12, 25), name: 'Christmas Day', before: 1, after: 1, names: { '-1': 'Christmas Eve' } },
]);
/** The longest night: in the south it is in June. */
const LONGEST = Object.freeze({ north: on(12, 21), south: on(6, 21) });
const LONGEST_NIGHT = Object.freeze({ id: 'longest-night', name: 'the longest night of the year' });
/** All that the garden can be dressed for, and all that a day can be called. */
const IDS = Object.freeze([...new Set([...FEASTS.map((f) => f.id), LONGEST_NIGHT.id])]);
const NAMES = Object.freeze([...FEASTS.flatMap((f) => [...Object.values(f.names || {}), f.name]), LONGEST_NIGHT.name]);

/** The time zones of the United States and what belongs to them, by their region: the places in them, or what those begin with. */
const USA = Object.freeze({
  America: 'Adak Anchorage Atka Boise Chicago Denver Detroit Fort_Wayne Indiana Indianapolis Juneau Kentucky Knox_IN Los_Angeles Louisville Menominee Metlakatla New_York Nome North_Dakota '
    + 'Phoenix Puerto_Rico Shiprock Sitka St_Thomas Virgin Yakutat',
  Pacific: 'Guam Honolulu Johnston Midway Pago_Pago Saipan Samoa Wake', US: '*', Navajo: '*', EST5EDT: '*', CST6CDT: '*', MST7MDT: '*', PST8PDT: '*',
});
/** Whether people have the feasts of the United States where this time zone is. */
function isUsa(zone) {
  const [region, place] = String(zone || '').split('/');
  const there = Object.hasOwn(USA, region) ? USA[region] : '';
  return there === '*' || there.split(' ').includes(place);
}

/**
 * What the day [at] (its midnight, as if that were UTC) is, in the half of the world its person is in, and where they have
 * the feasts of the [usa] or not.
 * @returns { id, name }, with no name on a day that only belongs to a feast; or null
 */
function dayOf(at, { hemisphere = 'north', usa = false } = {}) {
  const year = new Date(at).getUTCFullYear();
  if (at === LONGEST[hemisphere === 'south' ? 'south' : 'north'](year)) return LONGEST_NIGHT;
  for (const f of FEASTS) if (!f.usa || usa) {
    // The first day of a year begins on the last one of the year before.
    for (const y of [year, year + 1]) {
      const days = Math.round((at - f.on(y)) / DAY);
      if (days >= -(f.before || 0) && days <= (f.after || 0)) return { id: f.id, name: days ? (f.names || {})[days] || null : f.name };
    }
  }
  return null;
}

const yearOf = (at) => new Date(at).getUTCFullYear();
/** The day [met] in another [year]: who met on the 29th of February has the 28th in most of them. */
function dayIn(year, met) {
  const m = new Date(met);
  const day = m.getUTCMonth() === 1 && m.getUTCDate() === 29 && new Date(date(year, 2, 29)).getUTCDate() !== 29 ? 28 : m.getUTCDate();
  return date(year, m.getUTCMonth() + 1, day);
}
/** How many years it is on the day [at] since [met], both midnights: 0 on any other day. */
const yearsOn = (at, met) => (yearOf(at) > yearOf(met) && at === dayIn(yearOf(at), met) ? yearOf(at) - yearOf(met) : 0);
/** How many whole years are over on that day. */
const yearsSince = (at, met) => Math.max(0, yearOf(at) - yearOf(met) - (at < dayIn(yearOf(at), met) ? 1 : 0));

/** From this hour of the day on (in minutes after midnight) it is dark, on the longest night, and on the evening there are fireworks. */
const DARK_FROM = Object.freeze({ 'longest-night': 17 * HOUR, fourth: 21 * HOUR });
/** When there are fireworks, in minutes after the midnight the day begins with. */
const FIREWORKS = Object.freeze({ 'new-year': [0, 40], fourth: [21 * HOUR, 23 * HOUR] });
/** Until then in the morning it is still the night of the day before. */
const MORNING = 5 * HOUR;
/** It waits up for them for so long, in ms. */
const WAITS_UP = 3 * 3600_000;
/** For so many days after the one they met on there is a cake still, if its person has not had it with them. */
const CAKE_KEEPS = 3;

const midnight = (local) => local - (((local % DAY) + DAY) % DAY);

/**
 * What there is of all that at the moment [local]: the time there, as if it were UTC.
 * @param o.met  when they met, in the same time. Null: they have not yet.
 * @returns {
 *   feast:  what the garden is dressed for, one of IDS, or null. After midnight it is still so until the morning.
 *   since:  the midnight the day of that feast began with, or null
 *   name:   what today is called, or null
 *   met:    { years, ago }: so many years were over [ago] days ago since they met, as long as there would be a cake for that; or null
 *   dark:   from which minute after midnight it is dark because of what today is, however far the sun is; or null
 *   fireworks: [from, to] of those there are today, or tonight, in the same time; or null
 *   up:     it does not go to bed now, for it waits for those }
 */
function special(local, { hemisphere = 'north', usa = false, met = null } = {}) {
  const today = midnight(local);
  const minute = Math.floor((local - today) / 60_000);
  const where = { hemisphere, usa };
  const it = dayOf(today, where);
  const evening = minute < MORNING ? dayOf(today - DAY, where) : null;
  const { id = null, name = null } = it || {};
  const feast = id || (evening && evening.id) || null;
  const dark = DARK_FROM[id] ?? null;
  const lit = [today, today + DAY].map((day) => ({ day, of: dayOf(day, where) })).find(({ day, of }) => of && of.name && FIREWORKS[of.id] && (of.id !== 'new-year' || new Date(day).getUTCDate() === 1) && day + FIREWORKS[of.id][1] * 60_000 > local);
  const fireworks = lit ? FIREWORKS[lit.of.id].map((m) => lit.day + m * 60_000) : null;
  let since = null;
  if (met !== null) for (let ago = 0; ago <= CAKE_KEEPS && !since; ago++) { const years = yearsOn(today - ago * DAY, midnight(met)); if (years) since = { years, ago }; }
  return {
    feast, since: feast && (id ? today : today - DAY), name, met: since, dark, fireworks,
    up: !!fireworks && local >= fireworks[0] - WAITS_UP,
  };
}

module.exports = { IDS, NAMES, FIREWORKS, isUsa, dayOf, yearsOn, yearsSince, midnight, special };
