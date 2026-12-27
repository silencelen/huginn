'use strict';
/**
 * The town the buddy's garden is in, once its person has set one: which towns there are of a name, and what the weather is like
 * there just now. Both are asked of Open-Meteo (https://open-meteo.com), which wants no key from who earns nothing with it. Its
 * weather is CC BY 4.0, and so are the towns, which it has from GeoNames: whoever shows them says so beside them (CREDIT).
 *
 * ⚠ ALL IT IS TOLD IS THE NAME THAT IS LOOKED FOR, AND WHERE THE TOWN IS, TO A TENTH OF A DEGREE: ten kilometres, which is as
 * exact as the weather is. Never whose it is, what asks, or what it is for. And it is told nothing before somebody looks for a town.
 */

const { placeFrom } = require('./state');

const TOWNS_URL = 'https://geocoding-api.open-meteo.com/v1/search';
const WEATHER_URL = 'https://api.open-meteo.com/v1/forecast';
/** Nobody waits longer than this for an answer, and none is read that is longer than this. */
const WAIT_MS = 10_000;
const ANSWER_MAX = 256 * 1024;
/** How long a name can be that is looked for, in characters, and how many towns there are to pick from. */
const NAME_CHARS = Object.freeze([2, 80]);
const MOST_TOWNS = 10;
const ASKED_TOWNS = 2 * MOST_TOWNS;
/** The names that were looked for lately are not asked for again, and in a minute it is asked for so many others at most. */
const KEPT_NAMES = 50;
const PER_MINUTE = 30;
const MINUTE = 60_000;

/** The kinds of weather there are, by the number the weather services have for them (WMO 4677): what falls, and how much of it. */
const FALLS = Object.freeze({
  51: ['rain', 0], 53: ['rain', 0], 55: ['rain', 0], 56: ['rain', 0], 57: ['rain', 0],
  61: ['rain', 0], 63: ['rain', 1], 65: ['rain', 2], 66: ['rain', 0], 67: ['rain', 2],
  71: ['snow', 0], 73: ['snow', 1], 75: ['snow', 2], 77: ['snow', 0],
  80: ['rain', 0], 81: ['rain', 1], 82: ['rain', 2], 85: ['snow', 0], 86: ['snow', 2],
  95: ['rain', 1], 96: ['rain', 2], 97: ['rain', 2], 98: ['rain', 2], 99: ['rain', 2],
});
const FOGS = Object.freeze([45, 48]);
/** From which share of the sky, in percent, there are some clouds, many, or nothing else, and from which wind, in km/h, a fresh one and a strong one. */
const CLOUDS = Object.freeze([25, 60, 88]);
const WINDS = Object.freeze([20, 40]);
/** Up to so much snow on the ground, in metres, there is as good as none, and from so much on it is a white garden. In between it is as it was. */
const LIES = Object.freeze([0.008, 0.02]);
/** With more of the sky than this behind clouds, in percent, the sun does not come through. */
const SUN_TO = 60;
/** From this cold on there is ice on a pond, and from this warmth on there is none, in degrees. In between nobody can say. */
const ICE = Object.freeze([-0.5, 1.5]);
/** It has rained in a quarter of an hour with more than this in it, in millimetres. So many of them before now it is asked for. */
const RAINED_FROM = 0.05;
const QUARTERS = 4;
const QUARTER = 15;

/** Where that is from, in the words those ask for, each with its link: for whoever shows the town that is set with its weather, and [places] to pick from. */
const OPEN_METEO = 'https://open-meteo.com/';
const GEONAMES = Object.freeze({ text: 'Location data based on GeoNames', url: 'https://www.geonames.org/' });
const CREDIT = Object.freeze({
  town: Object.freeze([{ text: 'Weather data by Open-Meteo.com', url: OPEN_METEO }, { text: 'CC BY 4.0', url: 'https://creativecommons.org/licenses/by/4.0/' }, GEONAMES]),
  places: Object.freeze([GEONAMES, { text: 'Open-Meteo.com', url: OPEN_METEO }]),
});

const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);
/** How many of these lines [v] has come over. */
const over = (v, lines) => (Number.isFinite(v) ? lines.filter((line) => v >= line).length : 0);

/**
 * The weather of an answer: { falls: 'rain' | 'snow' | null, much: 0…2 (how hard), thunder, fog, clouds: 0…3 (none, some, many,
 * nothing else), wind: 0…2, lies: whether there is snow on the ground, or null when
 * nobody can say, sun: whether that comes through, ices: whether there is ice on a pond, or
 * null when nobody can say, rained: how many minutes ago it has last rained within the last hour, or null }. Null for one that says nothing.
 */
function weatherFrom(body) {
  const now = isObj(body) && isObj(body.current) ? body.current : null;
  if (!now || !Number.isInteger(now.weather_code)) return null;
  const [falls, much] = FALLS[now.weather_code] || [null, 0];
  const fog = FOGS.includes(now.weather_code);
  const warm = now.temperature_2m;
  return {
    falls, much, thunder: now.weather_code >= 95, fog, wind: over(now.wind_speed_10m, WINDS),
    // It does not rain out of a blue sky.
    clouds: Math.max(over(now.cloud_cover, CLOUDS), falls ? 2 : 0), lies: liesIn(now.snow_depth),
    sun: Number.isFinite(now.cloud_cover) && now.cloud_cover < SUN_TO, ices: !Number.isFinite(warm) || (warm > ICE[0] && warm < ICE[1]) ? null : warm <= ICE[0], rained: rainedIn(body.minutely_15),
  };
}
const liesIn = (deep) => (!Number.isFinite(deep) || deep <= LIES[0] ? false : deep >= LIES[1] || null);
/** How many minutes before now the last of these quarters of an hour with rain in it was over: the last of all of them is over about now. Or null. */
function rainedIn(quarters) {
  const [rain, showers] = ['rain', 'showers'].map((k) => (isObj(quarters) && Array.isArray(quarters[k]) ? quarters[k].slice(-QUARTERS) : []));
  const many = Math.max(rain.length, showers.length);
  for (let ago = 0; ago < many; ago++) if ((Number(rain.at(-1 - ago)) || 0) + (Number(showers.at(-1 - ago)) || 0) > RAINED_FROM) return ago * QUARTER;
  return null;
}

/** The towns of an answer that can be set for the garden, each once. */
function townsFrom(body) {
  const all = isObj(body) && Array.isArray(body.results) ? body.results : [];
  const seen = new Set();
  // More than it was asked for are not looked at.
  return all.slice(0, ASKED_TOWNS).filter(isObj)
    .map((r) => placeFrom({ name: r.name, area: r.admin1 || null, country: r.country || null, north: r.latitude, east: r.longitude, tz: r.timezone }))
    .filter((place) => {
      const of = place && JSON.stringify([place.name, place.area, place.country]);
      return !!place && !seen.has(of) && !!seen.add(of);
    }).slice(0, MOST_TOWNS);
}

/** A name as it is looked for, or null for what is none. */
function nameFrom(v) {
  const name = typeof v === 'string' ? v.normalize('NFC').replace(/[\p{Cc}\p{Cf}\s]+/gu, ' ').trim() : '';
  return name.length >= NAME_CHARS[0] && name.length <= NAME_CHARS[1] ? name : null;
}

/**
 * @param o.fetch   how it is asked
 * @param o.uptime  ms that only ever go forward
 * @returns {{ search: (name) => Promise<{ places } | { error, status }>, weather: (place) => Promise<object | null>, stop: () => void }}
 */
function createTown({ fetch = globalThis.fetch, log = () => { }, uptime = () => performance.now(), townsUrl = TOWNS_URL, weatherUrl = WEATHER_URL, waitMs = WAIT_MS } = {}) {
  const gone = new AbortController();
  /** By the name in small letters: the towns there are of it, or the promise of them. */
  const names = new Map();
  let asked = [];

  async function ask(url, query) {
    const late = AbortSignal.any([gone.signal, AbortSignal.timeout(waitMs)]);
    // It goes where it is sent and nowhere else.
    const answer = await fetch(`${url}?${new URLSearchParams(query)}`, { signal: late, redirect: 'error', headers: { Accept: 'application/json' } });
    if (!answer.ok) { if (answer.body) await answer.body.cancel().catch(() => { }); throw new Error(`it answered ${answer.status}`); }
    const parts = [];
    let size = 0;
    for await (const part of answer.body) {
      size += part.length;
      if (size > ANSWER_MAX) throw new Error('its answer is too long');
      parts.push(part);
    }
    return JSON.parse(Buffer.concat(parts).toString('utf8'));
  }
  /** What went wrong, in few words, and never with what was asked for. */
  const why = (e) => (e && e.name === 'TimeoutError' ? 'no answer' : /^it(s| answered) /.test((e && e.message) || '') ? e.message : e instanceof SyntaxError ? 'its answer makes no sense' : `it cannot be reached${e && e.cause && e.cause.code ? ` (${e.cause.code})` : ''}`);

  return {
    async search(raw) {
      const name = nameFrom(raw);
      if (!name) return { status: 400, error: `the name of a town has ${NAME_CHARS[0]} to ${NAME_CHARS[1]} characters` };
      const key = name.toLowerCase();
      if (!names.has(key)) {
        const now = uptime();
        asked = asked.filter((at) => now - at < MINUTE);
        if (asked.length >= PER_MINUTE) return { status: 429, error: 'too many names in one minute: try again in a while' };
        asked.push(now);
        names.set(key, ask(townsUrl, { name, count: ASKED_TOWNS, language: 'en', format: 'json' }).then(townsFrom).then((places) => {
          // Nobody has to live with it for long that a town was not known once.
          if (!places.length) names.delete(key);
          return places;
        }).catch((e) => {
          names.delete(key);
          log(`buddy: no towns: ${why(e)}`);
          return null;
        }));
        if (names.size > KEPT_NAMES) names.delete(names.keys().next().value);
      }
      const places = await names.get(key);
      return places ? { places } : { status: 502, error: 'nobody can say just now which towns there are: try again in a while' };
    },
    /** What it is like there, or null if nobody can say. */
    async weather({ north, east }) {
      try {
        const is = weatherFrom(await ask(weatherUrl, { latitude: north.toFixed(1), longitude: east.toFixed(1), current: 'weather_code,cloud_cover,wind_speed_10m,snow_depth,temperature_2m', minutely_15: 'rain,showers', past_minutely_15: QUARTERS, forecast_minutely_15: 1 }));
        if (!is) log('buddy: no weather: its answer makes no sense');
        return is;
      } catch (e) {
        if (!gone.signal.aborted) log(`buddy: no weather: ${why(e)}`);
        return null;
      }
    },
    stop: () => gone.abort(),
  };
}

module.exports = { CREDIT, TOWNS_URL, WEATHER_URL, createTown, townsFrom, weatherFrom, nameFrom };
