'use strict';
// Time as the buddy feels it: the person's local hour, where the sun is there, the season
// and the days that are special (calendar.js). Pure: the caller passes
// the time and the person's UTC offset (their client reports it), so the same
// inputs always give the same answer. And hostClock(), for how long something lasted.

const fs = require('node:fs');
const { isUsa, special } = require('./calendar');
const { townOf } = require('./zones');

const MINUTE = 60_000;
const DAY = 24 * 60 * MINUTE;

/** The hours of a night where its person is, in minutes after midnight. When it sleeps goes by them (state.js inBed). */
const HOURS = Object.freeze({
  /** However long they have been gone, it does not go to bed before this. */
  evening: 21 * 60,
  /** From here on until the morning it is late: nobody is called for anything then. Where nobody knows where the sun is it is dark from here on, too. */
  dark: 23 * 60,
  /** From here on it gets up as soon as they are there. */
  morning: 5 * 60,
  /** And here by itself, when nobody comes. */
  up: 9 * 60,
});
const isLate = (minuteOfDay) => minuteOfDay >= HOURS.dark || minuteOfDay < HOURS.morning;
/** The minutes since midnight at [nowMs], so many minutes from UTC. */
const minuteOf = (nowMs, utcOffsetMinutes = 0) => (((Math.floor(nowMs / MINUTE) + utcOffsetMinutes) % 1440) + 1440) % 1440;

/** How far under the edge the middle of the sun is as the last of it goes down, in degrees. */
const SINKS = -0.833;
const RAD = Math.PI / 180;
const [sin, cos] = [(d) => Math.sin(d * RAD), (d) => Math.cos(d * RAD)];
/** Where the sun is over the earth at [nowMs]: how far to the north, and how many minutes ahead of the clock it is. By the short formula of the almanacs. */
function sunAt(nowMs) {
  const days = nowMs / DAY - 10_957.5;
  const [mean, from] = [280.46 + 0.9856474 * days, 357.528 + 0.9856003 * days];
  const [along, leans] = [mean + 1.915 * sin(from) + 0.02 * sin(2 * from), 23.439];
  const right = Math.atan2(cos(leans) * sin(along), cos(along)) / RAD;
  return { north: Math.asin(sin(leans) * sin(along)) / RAD, ahead: 4 * ((((mean - right + 180) % 360) + 360) % 360 - 180) };
}
/** The sky is red from so many minutes before the sun has gone down, and dark so many after that. In the morning it is light so long before the sun is up. */
const RED = Object.freeze([10, 20]);
/** But never dark before the first of these, nor light still after the second: far in the north there are days without a night, and nights without a day. In minutes after midnight. */
const DUSKS = Object.freeze([15 * 60 + 30, 22 * 60 + 30]);

/**
 * The sun on the day of [nowMs], by a clock that is [offset] minutes from UTC, over [north] and [east] degrees: when its night is
 * over, when the sky turns red, and when it is dark, in minutes after midnight. To a few minutes, which is as exact as the place is.
 */
function sunOver([north, east], nowMs, offset = 0) {
  // As it is at noon there.
  const noon = Math.floor((nowMs + offset * MINUTE) / DAY) * DAY + (12 * 60 - 4 * east) * MINUTE;
  const sun = sunAt(noon);
  // At the date line a clock can be a day ahead of where it is, or behind.
  const high = (((12 * 60 - 4 * east - sun.ahead + offset) % 1440) + 1440) % 1440;
  const half = (Math.acos(Math.max(-1, Math.min(1, (sin(SINKS) - sin(north) * sin(sun.north)) / (cos(north) * cos(sun.north))))) / RAD) * 4;
  const dark = Math.round(Math.max(DUSKS[0], Math.min(DUSKS[1], high + half + RED[1])));
  return { light: Math.round(Math.max(HOURS.morning, Math.min(HOURS.up, high - half - RED[1]))), red: dark - RED[0] - RED[1], dark };
}
/** Where nobody knows where the sun is, it is dark by the clock. */
const BY_THE_CLOCK = Object.freeze({ light: HOURS.morning, red: HOURS.dark, dark: HOURS.dark });

/** From which minute after midnight it is dark on [day], 'YYYY-MM-DD', by such a clock (clockFacts). */
function darkFrom(day, { utcOffsetMinutes: offset = 0, zone = null, place = null } = {}) {
  const at = place || townOf(zone);
  return at ? sunOver(at, Date.parse(`${day}T12:00:00Z`) - offset * MINUTE, offset).dark : BY_THE_CLOCK.dark;
}

/** So close to the equator, in degrees, there is no winter, and the trees have their leaves all year. */
const WARM = 27;
/** Meteorological seasons, flipped for the southern hemisphere. */
function seasonOf(month, hemisphere) {
  const north = ['winter', 'winter', 'spring', 'spring', 'spring', 'summer',
    'summer', 'summer', 'autumn', 'autumn', 'autumn', 'winter'][month];
  if (hemisphere !== 'south') return north;
  return { winter: 'summer', summer: 'winter', spring: 'autumn', autumn: 'spring' }[north];
}

/** The time zones south of the equator, the old names of some too: by their region, and * for all of one. */
const SOUTH = Object.freeze({
  Africa: 'Blantyre Brazzaville Bujumbura Dar_es_Salaam Gaborone Harare Johannesburg Kigali Kinshasa Luanda Lubumbashi Lusaka Maputo Maseru Mbabane Nairobi Windhoek',
  America: 'Araguaina Argentina Asuncion Bahia Belem Buenos_Aires Campo_Grande Catamarca Cordoba Coyhaique Cuiaba Eirunepe Fortaleza Guayaquil Jujuy La_Paz Lima Maceio Manaus Mendoza '
    + 'Montevideo Noronha Porto_Acre Porto_Velho Punta_Arenas Recife Rio_Branco Rosario Santarem Santiago Sao_Paulo',
  Asia: 'Dili Jakarta Jayapura Makassar Pontianak Ujung_Pandang',
  Atlantic: 'South_Georgia St_Helena Stanley',
  Indian: 'Antananarivo Chagos Christmas Cocos Comoro Kerguelen Mahe Mauritius Mayotte Reunion',
  Pacific: 'Apia Auckland Bougainville Chatham Easter Efate Enderbury Fakaofo Fiji Funafuti Galapagos Gambier Guadalcanal Kanton Marquesas Nauru Niue Norfolk Noumea Pago_Pago Pitcairn '
    + 'Port_Moresby Rarotonga Samoa Tahiti Tongatapu Wallis',
  US: 'Samoa',
  Antarctica: '*', Australia: '*', Brazil: '*', Chile: '*', NZ: '*', 'NZ-CHAT': '*',
});
/** Which half of the world a time zone is in, by its name: 'north' or 'south'. */
function halfOf(zone) {
  const [region, place] = String(zone || '').split('/');
  const there = Object.hasOwn(SOUTH, region) ? SOUTH[region] : '';
  return there === '*' || there.split(' ').includes(place) ? 'south' : 'north';
}

/**
 * @param nowMs
 * @param opts { utcOffsetMinutes = 0, hemisphere = 'north', abed: whether it is in its bed, upAgain: that it was this evening already,
 *               zone: the name of the time zone, for the feasts people have there, place: [north, east] in degrees, for the sun; without
 *               one that is where the zone is, met: when they met, as their clock said it }
 * @returns { hour, minuteOfDay, weekday (0 = Sunday), night, late, bedtime, dark, dusk, season, feast, feastDay, today, met, fireworks }
 *          `night`: that of the buddy, in which it sleeps; `late`: it is that hour, or the buddy sleeps, and nobody is called for
 *          anything; `bedtime`: it is that hour, or the buddy has gone to bed for the night, and all of the family sleep (while its
 *          person is away for long it naps by day as well, and then they are up); `dark`: the sky's, from soon after the sun has
 *          gone down until it comes up. Where nobody knows where that is it is dark by the clock, or when the buddy goes to bed
 *          before that, and stays so when it gets up again in the evening. `dusk`: it is dark within half an hour, and the sky is
 *          red: in minutes after midnight [from, to], or null. `feast`: the special day the garden is dressed for, and `feastDay`
 *          which one that is ('YYYY-MM-DD'), `today`: what this one is called, `met`: how many years it is since they met, on
 *          that day and for a few after it, and `fireworks`: [from, to] of those there are today or tonight; all as in
 *          calendar.js, or null.
 */
function clockFacts(nowMs, opts = {}) {
  const offset = Number.isFinite(opts.utcOffsetMinutes) ? opts.utcOffsetMinutes : 0;
  const there = offset * MINUTE;
  const local = new Date(nowMs + there);
  const minuteOfDay = minuteOf(nowMs, offset);
  const night = opts.abed === true;
  const place = opts.place || townOf(opts.zone);
  const sun = place ? sunOver(place, nowMs, offset) : BY_THE_CLOCK;
  const hemisphere = opts.hemisphere === 'south' ? 'south' : 'north';
  const day = special(nowMs + there, { hemisphere, usa: isUsa(opts.zone), met: Number.isFinite(opts.met) ? opts.met : null });
  // By the clock it is dark for whoever sleeps, too: the sun is up or down whatever anybody does.
  const abed = !place && ((night && minuteOfDay < HOURS.up) || ((night || opts.upAgain === true) && minuteOfDay >= HOURS.evening));
  // Some evenings are dark sooner than others, and then the sky is red before that.
  const falls = Math.min(sun.dark, day.dark ?? Infinity);
  const dark = minuteOfDay >= falls || minuteOfDay < sun.light || abed;
  const red = falls - (sun.dark - sun.red);
  return {
    hour: local.getUTCHours(),
    minuteOfDay,
    weekday: local.getUTCDay(),
    night,
    late: night || isLate(minuteOfDay),
    bedtime: isLate(minuteOfDay) || (night && (minuteOfDay < HOURS.up || minuteOfDay >= HOURS.evening)),
    dark,
    dusk: !dark && minuteOfDay >= red ? [red, falls] : null,
    season: place && Math.abs(place[0]) < WARM ? 'summer' : seasonOf(local.getUTCMonth(), hemisphere),
    feast: day.feast,
    feastDay: day.since === null ? null : new Date(day.since).toISOString().slice(0, 10),
    today: day.name,
    met: day.met,
    fireworks: day.fireworks && day.fireworks.map((at) => at - there),
  };
}

/**
 * A clock nobody sets: how long the host has been up, in ms, the time it slept included. It never goes back.
 * Asking the host reads a file, which in a container can take half a millisecond, and the buddy asks many
 * times in a row: so it is asked at most once in [everyMs], and in between the process's own clock is added,
 * which costs nothing but stands still while the host sleeps.
 *
 * ⚠ NOT os.uptime(). While that file cannot be opened (no descriptors left) it answers with the kernel's own clock
 * instead: in a container that is how long the machine around it has been up, which can be days longer, and after
 * one such answer a clock that never goes back would stand still for as long. A reading that fails is none, and so
 * is an empty file, or the beginning of one.
 */
function hostClock({ read = () => fs.readFileSync('/proc/uptime', 'latin1'), own = () => performance.now(), everyMs = 1000 } = {}) {
  let asked = -Infinity;
  let ahead = 0;
  let last = 0;
  return () => {
    const t = own();
    if (t - asked >= everyMs) {
      asked = t;
      let up = NaN;
      try { up = Number((/^(\d+\.\d+) /.exec(read()) || [])[1]) * 1000; } catch { /* the last one goes on */ }
      if (up > 0) ahead = up - t;
    }
    // The host's answer is rounded, so it can be a little behind the one before.
    last = Math.max(last, t + ahead);
    return last;
  };
}

/** Whether it waits up at [nowMs] for fireworks there are tonight, where that [zone] is. */
const waitsUp = (nowMs, offset, zone) => special(nowMs + offset * MINUTE, { usa: isUsa(zone) }).up;

module.exports = { HOURS, isLate, sunOver, darkFrom, minuteOf, seasonOf, halfOf, waitsUp, clockFacts, hostClock };
