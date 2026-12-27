'use strict';
/**
 * The colours of the buddy's land and its houses, those art/ draws them with and those the daemon needs for what it adds: a work in
 * its frame, a book on its shelf.
 */
// Each from its deepest shade to its light. Shades are cooler than the colour itself, and lights warmer.
const RAMPS = {
  leaf: ['#1c4540', '#27604a', '#3d8250', '#62a553', '#94c662', '#c9e486'],
  grass: ['#3a7450', '#4f8f53', '#68a95a', '#83bf62', '#a3d374', '#c8e795'],
  moss: ['#274a3e', '#38644a', '#4f8052', '#6f9d58', '#97ba66', '#c3d58a'],
  pine: ['#163a40', '#1f5049', '#2f6b52', '#4a8a5c', '#75aa6c', '#a9c98a'],
  bark: ['#38232e', '#553538', '#7a4f41', '#a0704d', '#c69663', '#e5c08c'],
  wood: ['#4a2c30', '#6d4337', '#94623f', '#ba854e', '#d8ab69', '#f0d198'],
  stone: ['#4b4d63', '#6c6f85', '#9295a6', '#b7b8bf', '#d9d6cf', '#f4efe2'],
  plaster: ['#8d7c86', '#b7a49b', '#d8c6ae', '#eee0c6', '#faf2de', '#fffdf4'],
  brick: ['#5a2c39', '#7f3d40', '#a35649', '#c27659', '#db9b75', '#efc59f'],
  blue: ['#1f2f56', '#2c4a78', '#3c6a98', '#5690b5', '#83b8cc', '#bfe0de'],
  red: ['#58223a', '#863240', '#b34645', '#d76851', '#ee966a', '#fbc896'],
  plum: ['#30224c', '#4a3570', '#694d97', '#8c6eba', '#b496d4', '#dbc6ec'],
  teal: ['#143846', '#1d565d', '#2c7975', '#499e8f', '#7cc3a8', '#bbe4c9'],
  gold: ['#6a3d2a', '#985f30', '#c78a39', '#eab54d', '#f9da7d', '#fff4ba'],
  rose: ['#6b3951', '#985563', '#c47a78', '#e4a392', '#f6cab5', '#ffe8d9'],
  thatch: ['#573b35', '#7c5b3f', '#a6814b', '#cba660', '#e5c883', '#f7e5b0'],
  cream: ['#9a8a92', '#c4b3a8', '#e2d3bd', '#f4e9d2', '#fcf7e8', '#ffffff'],
  sea: ['#1f4f7e', '#2d6d9d', '#4590b8', '#6bb2cb', '#9cd0d9', '#d5eee8'],
  sand: ['#8f6f62', '#b8946f', '#d8b985', '#ecd5a2', '#f8e8c2', '#fff7e0'],
  rock: ['#3f4560', '#5a6280', '#7d86a0', '#a2aabd', '#c8cdd6', '#eceeee'],
  iron: ['#1f2233', '#33384d', '#4f566d', '#747c91', '#a3aab8', '#d5d9de'],
};

module.exports = RAMPS;
