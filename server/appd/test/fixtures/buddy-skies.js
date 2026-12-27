'use strict';
// The skies there can be over the garden: each season in each weather, by day and by night.

const { SEASONS, WEATHERS } = require('../../lib/buddy/land');

const byDayAndNight = (all) => all.flatMap((sky) => [false, true].map((night) => ({ ...sky, night })));
/** Every one of them. */
const EVERY = byDayAndNight(SEASONS.flatMap((season) => [null, ...WEATHERS].map((weather) => ({ season, weather }))));
/** For whatever takes its time: each season without a weather, and each weather in one of them. */
const SOME = byDayAndNight([...SEASONS.map((season) => ({ season, weather: null })), ...WEATHERS.map((weather, i) => ({ season: SEASONS[i % SEASONS.length], weather }))]);
const inWords = ({ season, weather, night }) => `${season}, ${weather || 'no weather of its own'}, ${night ? 'night' : 'day'}`;

module.exports = { EVERY, SOME, inWords };
