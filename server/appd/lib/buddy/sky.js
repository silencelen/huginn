'use strict';
/**
 * The weathers there can be over the garden beside what a season has by itself, and what each of them means for whoever is out there.
 * Those of the first kind are there because something is wrong on the server (hub.js TROUBLE), the others because it is like that in
 * the town the garden is in (skies.js).
 */

const TROUBLES = Object.freeze(['storm', 'fog']);
const REAL = Object.freeze(['rain', 'shower', 'snow', 'grey', 'mist']);
const WEATHERS = Object.freeze([...TROUBLES, ...REAL]);

const oneOf = (...all) => (weather) => all.includes(weather);
const isTrouble = oneOf(...TROUBLES);
/** It rains, and nothing worse: with the sun out it is a shower. */
const isRain = oneOf('rain', 'shower');
/** Nobody digs or waters in it, makes music out on the grass, or sits down there to hear a story. */
const isWet = oneOf('storm', 'rain', 'shower', 'snow');
/** One does not see far in it. */
const isHazy = oneOf('fog', 'mist');
/** A kite can be up in it. */
const flies = (weather) => !weather || weather === 'grey' || weather === 'snow';
/** Boats sail in it, and gulls fly. */
const isCalm = (weather) => !weather || weather === 'grey' || weather === 'shower';
/** The clouds are before the sun, the moon and the stars. */
const hidesSun = (weather) => !!weather && weather !== 'shower';

module.exports = { TROUBLES, REAL, WEATHERS, isTrouble, isRain, isWet, isHazy, flies, isCalm, hidesSun };
