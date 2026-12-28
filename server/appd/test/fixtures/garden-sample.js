'use strict';
// What is behind three gardens, with none, one and two trees more for the old ones; three gardens, their houses small, larger and large; and a
// shelf of the library: all as the server says it, but without the pixels. The apps' tests go by that, and read it as the apps do.
// To write it anew after a change: node server/appd/test/fixtures/garden-sample.js

const path = require('node:path');
const fs = require('node:fs');
const { behind } = require('../../lib/buddy/layers');
const { garden, LAND, TURF, shiftOf } = require('../../lib/buddy/garden');
const { partsOf, room } = require('../../lib/buddy/rooms');
const { BUILDING_FOR } = require('../../lib/buddy/works');
const { works } = require('./buddy-works');

const FILE = path.join(__dirname, '../../../../mobile/core/src/commonTest/kotlin/com/silencelen/huginn/GardenSample.kt');
/** One old one, and as many as it takes for another tree and yet another; with a few clouds, and with many. */
const GARDENS = [[1, 1], [7, 2], [13, 1]].map(([many, clouds]) => ({ season: 'summer', night: true, moon: 8, clouds, elders: Array.from({ length: many }, (_, i) => i + 1) }));

/** Without its pixels. */
const plain = (it) => JSON.stringify(it, (key, value) => (key === 'rows' || key === 'palette' ? undefined : value));
const raw = (text) => `"""\n${text.replaceAll('$', () => "${'$'}")}\n"""`;

function sample() {
  const all = GARDENS.map((o) => {
    const { clouds, far } = behind(o);
    return { wide: LAND.wide + shiftOf(o.elders.length), line: TURF, behind: { clouds, far: far.map(({ palette, rows, ...it }) => it) } };
  });
  const text = `[\n${all.map((it) => JSON.stringify(it)).join(',\n')}\n]`;
  const lands = [0, 1, 2].map((size) => plain(garden({ houses: Object.fromEntries(Object.values(BUILDING_FOR).map((h) => [h, size])), tree: 3, elders: [1, 2] })));
  return `package com.silencelen.huginn

/** What is behind three gardens, with none, one and two trees more for the old ones, as the server says it: written by server/appd/test/fixtures/garden-sample.js. */
internal val GARDEN_SAMPLE = ${raw(text)}

/** Three gardens without their pixels, their houses small, larger and large. */
internal val LAND_SAMPLE = ${raw(`[\n${lands.join(',\n')}\n]`)}

/** A shelf of the library with three books, without its pixels. */
internal val SHELF_SAMPLE = ${raw(plain(room(partsOf('library', works('library', 3))[0].parts[0])))}
`;
}

module.exports = { sample, GARDENS, FILE };
if (require.main === module) fs.writeFileSync(FILE, sample());
