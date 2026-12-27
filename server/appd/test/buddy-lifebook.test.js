'use strict';
// The life book: age comes from the buddy's own turns and from play, stages fill
// at their own speeds, and a full book is reported exactly once.

const { test } = require('node:test');
const assert = require('node:assert');
const B = require('../lib/buddy/lifebook');

test('a new book is an empty hatchling', () => {
  assert.deepStrictEqual(B.newBook(), { pages: 0, stage: 'hatchling', full: false });
});

test('stages split the book and the last one ends at the cover', () => {
  assert.strictEqual(B.STAGES[B.STAGES.length - 1].end, B.BOOK_PAGES);
  assert.strictEqual(B.stageAt(0), 'hatchling');
  assert.strictEqual(B.stageAt(149.9), 'hatchling');
  assert.strictEqual(B.stageAt(150), 'fledgling');
  assert.strictEqual(B.stageAt(400), 'grown');
  assert.strictEqual(B.stageAt(850), 'elder');
  assert.strictEqual(B.stageAt(1000), 'elder');
});

test('a hatchling fills fast and a grown buddy slowly: the same raw pages go further early', () => {
  const young = B.write(B.newBook(), 10).book.pages;
  const grown = B.write({ pages: 500, stage: 'grown', full: false }, 10).book.pages - 500;
  assert.ok(young > grown * 5, `${young} vs ${grown}`);
});

test('a write that crosses a stage slows down at the boundary and names the new stage', () => {
  const { book, events } = B.write({ pages: 140, stage: 'hatchling', full: false }, 10);
  // 10 book pages left at speed 3 take 10/3 raw; the other 6.67 raw land at 0.9.
  assert.ok(Math.abs(book.pages - (150 + (10 - 10 / 3) * 0.9)) < 1e-9, String(book.pages));
  assert.deepStrictEqual(events, ['stage:fledgling']);
});

test('one huge write names every stage it passes and fills the book once', () => {
  const first = B.write(B.newBook(), 1e6);
  assert.deepStrictEqual(first.events, ['stage:fledgling', 'stage:grown', 'stage:elder', 'full']);
  assert.strictEqual(first.book.pages, B.BOOK_PAGES);
  assert.strictEqual(first.book.full, true);
  const again = B.write(first.book, 50);
  assert.deepStrictEqual(again.events, []);
  assert.strictEqual(again.book, first.book, 'a full book is left as it is');
});

test('turn pages: writing counts more than reading; bad numbers count as nothing', () => {
  assert.strictEqual(B.turnPages({ inputTokens: 1000, outputTokens: 0 }), 1);
  assert.strictEqual(B.turnPages({ inputTokens: 0, outputTokens: 1000 }), B.OUTPUT_TOKEN_WEIGHT);
  assert.strictEqual(B.turnPages({ inputTokens: -5, outputTokens: NaN }), 0);
  assert.strictEqual(B.turnPages(), 0);
});

test('treats age it more than play', () => {
  const feast = B.turnPages({ inputTokens: 8000, outputTokens: 2000 });
  assert.ok(feast > 20 * B.PLAY_PAGES.pet);
});

test('a life at the estimated daily pace lasts about a season', () => {
  // A daily person: 12 lines, a snack, a meal every 3 days, a feast a week, 5 pets.
  const line = B.turnPages({ inputTokens: 1500, outputTokens: 60 });
  const snack = B.turnPages({ inputTokens: 2500, outputTokens: 200 });
  const meal = B.turnPages({ inputTokens: 4000, outputTokens: 800 });
  const feast = B.turnPages({ inputTokens: 8000, outputTokens: 2000 });
  const perDay = 12 * line + snack + meal / 3 + feast / 7 + 5 * B.PLAY_PAGES.pet;
  let book = B.newBook();
  let days = 0;
  const stageDays = {};
  while (!book.full && days < 1000) {
    const before = book.stage;
    book = B.write(book, perDay).book;
    days++;
    stageDays[before] = (stageDays[before] || 0) + 1;
  }
  assert.ok(days >= 50 && days <= 120, `a life took ${days} days`);
  assert.ok(stageDays.grown > stageDays.fledgling && stageDays.grown > stageDays.elder, JSON.stringify(stageDays));
  assert.ok(stageDays.hatchling <= 5, JSON.stringify(stageDays));
});

test('percent is whole and capped', () => {
  assert.strictEqual(B.percent({ pages: 715 }), 71);
  assert.strictEqual(B.percent({ pages: 1000 }), 100);
});
