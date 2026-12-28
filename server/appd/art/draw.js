'use strict';
/**
 * Draws the pictures the buddy's land is put together from, and leaves them where the daemon finds them:
 *
 *   node art/draw.js            all of them, into lib/buddy/drawn
 *   node art/draw.js <folder>   the same, somewhere else
 *
 * Drawing them takes about a minute, which is why no daemon does it. Run it after a change to anything in this folder and
 * commit what it leaves: test/buddy-drawn.test.js fails while the two do not go together.
 */
const fs = require('node:fs');
const path = require('node:path');
const { write } = require('./keep');
const { SEASONS, inSeason, snowed } = require('./seasons');
const { walk } = require('./walk');
const { SEATS, oak, nest } = require('./oak');
const { HOUSES, DOOR, house } = require('./houses');
const shelters = require('./shelters');
const moves = require('./moves');
const { rooms } = require('./rooms');
const { LOOKS } = require('../lib/buddy/walls');
const { outside } = require('./outside');
const { raven, distant, lantern, cloth } = require('./raven');
const { clothesline } = require('./line');
const { camps } = require('./inside');
const builds = require('./builds');
const { YEARS, apple } = require('./apple');
const { moons, ways } = require('./heaven');
const { weather } = require('./weather');
const { doings } = require('./doings');
const { toys } = require('./toys');

const OUT = path.join(__dirname, '..', 'lib', 'buddy', 'drawn');

/** All that looks another way in each season: the land, and what stands in it. */
function inOne(season) {
  const cold = season === 'winter';
  const all = { land: walk(season) };
  // Its gardens have the same leaves in spring as in summer.
  for (const name of HOUSES) for (const size of [0, 1, 2]) {
    const a = inSeason(season === 'spring' ? 'summer' : season, () => house(name, size));
    all[`${name} ${size}`] = Object.assign(cold ? snowed(a) : a, { foot: DOOR });
  }
  for (let many = 0; many <= SEATS.length; many++) for (const swings of many > 1 ? [true, false] : [true]) {
    const { back, front, seats } = inSeason(season, () => oak(many, swings));
    all[`oak ${many}${swings ? '' : ' plain'}`] = Object.assign(cold ? snowed(back) : back, { seats });
    if (swings) all[`oak ${many} front`] = front;
  }
  // Where snow lies its leaves have gone.
  for (let years = 0; years <= YEARS; years++) { const a = inSeason(cold ? 'bare' : season, () => apple(years, season)); all[`apple ${years}`] = cold ? Object.assign(snowed(a), { foot: a.foot }) : a; }
  const { hut, cabin, tent } = shelters;
  Object.assign(all, { hut: cold ? snowed(hut()) : hut(), cabin: cabin(cold || season === 'bare'), tent: cold ? snowed(tent()) : tent() }, builds.inSeason(season));
  return all;
}

function draw(out = OUT) {
  fs.mkdirSync(out, { recursive: true });
  const { fire, sails, clouds, boats, gull } = moves;
  const { 'hole earth': hole, chest } = toys();
  write(out, 'things', { nest: nest(), fire: fire(), sails: sails(), gull: gull(), ...Object.fromEntries(clouds().map((a, i) => [`cloud ${i}`, a])), ...Object.fromEntries(boats().map((a, i) => [`boat ${i}`, a])), ...outside(), moon: moons(), 'moon way': ways(), raven: raven(), 'raven far': distant(), 'raven lantern': lantern(), cloth: cloth(), ...clothesline(), ...builds.builds(), ...weather(), ...doings({ hole, chest: chest[1] }) });
  for (const season of SEASONS) write(out, season, inOne(season));
  for (const look of Object.keys(LOOKS)) write(out, `rooms-${look}`, rooms(look));
  write(out, 'rooms-away', camps());
}

module.exports = { OUT, draw };
if (require.main === module) draw(process.argv[2] && path.resolve(process.argv[2]));
