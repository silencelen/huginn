'use strict';
// The life book: a buddy's age, measured by its own life.
//
// A buddy ages by living, not by the calendar: each of its own model turns (a
// line it said, a treat it ate) writes pages into its book in proportion to the
// tokens that turn used, and play (a pet, a poke, a visit) writes a little too.
// Treats fill it fastest, since they are the most living it does. The book holds
// BOOK_PAGES pages, like a context window; when it is full the buddy lays an egg.
//
// Stages take different shares of the book and fill at different speeds, so a
// hatchling grows up in days, the grown years are the long middle, and elder
// age is a short last stretch. With the estimates below (a daily person: about a
// dozen lines, a snack a day, a meal every few days, a feast a week, a few pets),
// one life lasts about a season: hatchling ~3 days, fledgling ~2 weeks, grown
// ~9 weeks, elder ~1-2 weeks. The speeds are first estimates, to be tuned
// against real token counts once the buddy talks.

const BOOK_PAGES = 1000;
const PAGE_TOKENS = 1000;            // tokens of its own turns per raw page
const OUTPUT_TOKEN_WEIGHT = 4;       // what it writes counts more than what it reads

/** Stages: where each ends in the book (pages) and how fast pages land there. */
const STAGES = Object.freeze([
  { id: 'hatchling', end: 150, speed: 3.0 },
  { id: 'fledgling', end: 400, speed: 0.9 },
  { id: 'grown', end: 850, speed: 0.3 },
  { id: 'elder', end: 1000, speed: 0.6 },
]);

/** Raw pages for play; small next to a turn. */
const PLAY_PAGES = Object.freeze({ pet: 0.25, poke: 0.25, game: 0.25, visit: 0.1, dress: 0.1 });

function newBook() {
  return { pages: 0, stage: STAGES[0].id, full: false };
}

function stageAt(pages) {
  for (const s of STAGES) if (pages < s.end) return s.id;
  return STAGES[STAGES.length - 1].id;
}

/** Raw pages for one of its own model turns, from that turn's token counts. */
function turnPages({ inputTokens = 0, outputTokens = 0 } = {}) {
  const tin = Number.isFinite(inputTokens) && inputTokens > 0 ? inputTokens : 0;
  const tout = Number.isFinite(outputTokens) && outputTokens > 0 ? outputTokens : 0;
  return (tin + OUTPUT_TOKEN_WEIGHT * tout) / PAGE_TOKENS;
}

/**
 * Write raw pages into the book. The stage's speed applies page by page, so a big
 * write that crosses into the next stage slows down (or speeds up) there.
 * @returns {{ book, events: string[] }} a NEW book; events are 'stage:<id>' and 'full'
 */
function write(book, rawPages) {
  if (book.full || !(rawPages > 0)) return { book, events: [] };
  let pages = book.pages;
  let raw = rawPages;
  for (const s of STAGES) {
    if (raw <= 0) break;
    if (pages >= s.end) continue;
    const room = s.end - pages;            // book pages left in this stage
    const need = room / s.speed;           // raw pages that would fill it
    if (raw >= need) { pages = s.end; raw -= need; } else { pages += raw * s.speed; raw = 0; }
  }
  pages = Math.min(BOOK_PAGES, pages);
  const next = { pages, stage: stageAt(pages), full: pages >= BOOK_PAGES };
  const events = [];
  if (next.stage !== book.stage) {
    // Name every stage entered, in order, even if one write skipped through several.
    const from = STAGES.findIndex((s) => s.id === book.stage);
    const to = STAGES.findIndex((s) => s.id === next.stage);
    for (let i = from + 1; i <= to; i++) events.push(`stage:${STAGES[i].id}`);
  }
  if (next.full && !book.full) events.push('full');
  return { book: next, events };
}

/** Percent of the book written, 0-100, for display. */
function percent(book) {
  return Math.floor((book.pages / BOOK_PAGES) * 100);
}

module.exports = { BOOK_PAGES, PAGE_TOKENS, OUTPUT_TOKEN_WEIGHT, STAGES, PLAY_PAGES, newBook, stageAt, turnPages, write, percent };
