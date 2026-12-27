'use strict';
// soul.md: who a buddy is, in its own words, filled in from its genes.
//
// The soul is the only description of itself a buddy's model calls ever get. It
// is a madlib: fixed sentences with blanks the genome fills (its looks, its five
// personality axes, its voice, what it likes and dislikes, its leanings), then
// the ways it has come to have, what it has learned in its life so far, and, from
// the second generation on, one saying handed down from its parent. At the end it
// says where it lives (world.js placeOf).
//
// The soul is kept from the person in the apps, on purpose: it is the buddy's
// inner life. Its leanings are written loosely on purpose: nothing here
// ties a leaning to a building, and the buddy decides what its leanings mean
// when it spends a treat.

const { partById, SLOTS } = require('./genome');
const { stream } = require('./rng');
const { cleanLine } = require('./text');
const { WORK } = require('./world');

const LEARNED_MAX = 12;
const LEARNED_LINE_MAX = 120;

const AXIS_PHRASES = {
  'bold-shy': ['I am bold, and I like to go first.', 'I am fairly brave.', 'I am brave when it matters.',
    'I am a little shy.', 'I am shy, and I like to watch from the edge of things.'],
  'chatty-quiet': ['I talk a lot.', 'I like a chat.', 'I talk when I have something to say.',
    'I am quiet.', 'I say very little, and mean all of it.'],
  'tidy-messy': ['I keep everything in its place.', 'I like things neat.', 'I am tidy enough.',
    'I am a bit messy.', 'I leave small messes wherever I go.'],
  'warm-prickly': ['I am warm, and glad of company.', 'I am friendly.', 'I am friendly once I know somebody.',
    'I can be prickly.', 'I am prickly, but loyal underneath.'],
  'curious-content': ['I want to know everything.', 'I am curious.', 'I wonder about some things.',
    'I am content with what I know.', 'I am perfectly content with things as they are.'],
};

const VOICE_PHRASES = {
  'plain': 'I speak plainly and keep it short.',
  'poetic': 'I speak in pictures and rhythms.',
  'old-fashioned': 'I speak in an old-fashioned way, as if from an older book.',
  'terse': 'I use as few words as I can.',
  'bubbly': 'I speak in a bright, bubbly rush.',
};

const THING_WORDS = {
  'mornings': 'mornings', 'evenings': 'evenings', 'clear-skies': 'clear skies', 'storms': 'storms', 'quiet-days': 'quiet days',
  'feasts': 'a good feast', 'fresh-room': 'waking up rested', 'being-petted': 'being petted', 'long-waits': 'long waits', 'being-poked': 'being poked',
  // And what it hears of the work of its person.
  ...WORK.loves,
};

const LEANING_MAIN = {
  'words': 'Most of all, words come easily to me.',
  'pictures': 'Most of all, I notice colours and shapes everywhere.',
  'music': 'Most of all, I hum, when I am happy and sometimes when I am not.',
  'journeys': 'Most of all, I wonder what lies past the edge of the garden.',
  'collecting': 'Most of all, I keep small things that catch my eye.',
  'stories': 'Most of all, I love a story, especially an old one.',
  'stars': 'Most of all, I like to watch the sky at night.',
  'tinkering': 'Most of all, I like to see how things fit together.',
};

const LEANING_MINOR = {
  'words': 'Now and then the right words find me.',
  'pictures': 'Now and then I see a picture where others see nothing.',
  'music': 'Now and then a tune gets stuck in me.',
  'journeys': 'Now and then I long to wander.',
  'collecting': 'Now and then I tuck something away for later.',
  'stories': 'Now and then I tell myself a story.',
  'stars': 'Now and then I count the stars.',
  'tinkering': 'Now and then I fiddle with things.',
};

const ORDINALS = ['first', 'second', 'third', 'fourth', 'fifth', 'sixth', 'seventh', 'eighth', 'ninth', 'tenth'];

function ordinal(n) {
  if (n >= 1 && n <= ORDINALS.length) return ORDINALS[n - 1];
  const s = ['th', 'st', 'nd', 'rd'];
  const v = n % 100;
  return `${n}${s[(v - 20) % 10] || s[v] || s[0]}`;
}

function listWords(items) {
  if (items.length <= 1) return items.join('');
  return `${items.slice(0, -1).join(', ')} and ${items[items.length - 1]}`;
}

function wordsOf(genome, slot) {
  const p = partById(slot, genome.parts[slot].id);
  return p ? p.words : '';
}

/** Add a Learned line: cleaned, never a repeat, newest kept when over the cap. */
function appendLearned(learned, line) {
  const clean = cleanLine(line, LEARNED_LINE_MAX);
  if (!clean) return learned.slice();
  const rest = learned.filter((l) => l.toLowerCase() !== clean.toLowerCase());
  return [...rest, clean].slice(-LEARNED_MAX);
}

/** The saying a child carries from its parent: one of the parent's Learned lines, or none. */
function familySaying(parentLearned, childSeedValue) {
  const lines = (parentLearned || []).map((l) => cleanLine(l, LEARNED_LINE_MAX)).filter(Boolean);
  if (!lines.length) return null;
  return stream(childSeedValue, 'saying').pick(lines);
}

/** Those parts of a soul that it, or one of its family, has written itself. */
const WRITTEN = Object.freeze({ saying: 'What we say in my family', letter: 'The letter my parent wrote to me', learned: 'What I have learned' });
/** And how the one of its ways begins that has such words in it as well: what it would like to make next (mind.js waysOf). */
const WISHES = 'I would like to make a ';
/** What the soul [md] says in words of ours alone, without those parts and that line. */
const given = (md) => md.split(/\n(?=## )/).filter((part) => !Object.values(WRITTEN).some((of) => part.startsWith(`## ${of}\n`))).join('\n')
  .split('\n').filter((line) => !line.startsWith(`- ${WISHES}`)).join('\n');

/**
 * The soul as markdown.
 * @param genome
 * @param opts { learned: string[], saying: string|null, letter: string|null, ways: string[], place: string[] }   letter: what its
 *   parent wrote to it, cleaned when that was read; ways: what it has come to like and does (mind.js waysOf); place: where it lives (world.js placeOf)
 */
function soulOf(genome, { learned = [], saying = null, letter = null, ways = [], place = [] } = {}) {
  const name = genome.name;
  const lineage = genome.generation === 1
    ? 'the first of my line'
    : `of the ${ordinal(genome.generation)} generation of my family`;

  const look = ['body', 'head', 'ears', 'eyes', 'tail', 'wings', 'feet']
    .filter((slot) => SLOTS.includes(slot))
    .map((slot) => wordsOf(genome, slot))
    .filter(Boolean);
  const pattern = wordsOf(genome, 'pattern');
  const palette = wordsOf(genome, 'palette');

  const out = [];
  out.push(`# ${name}`, '');
  let body = `I am ${name}, ${lineage}. I have ${listWords(look)}`;
  body += pattern ? `, with ${pattern}.` : '.';
  body += ` I am ${palette}.`;
  if (genome.shimmer) body += ' When the light catches me, I shimmer.';
  out.push(body, '');

  out.push(Object.keys(AXIS_PHRASES).map((axis) => AXIS_PHRASES[axis][genome.personality[axis] - 1]).join(' '), '');
  out.push(VOICE_PHRASES[genome.voice], '');
  out.push(`I love ${THING_WORDS[genome.likes[0]]} and ${THING_WORDS[genome.likes[1]]}. I do not like ${THING_WORDS[genome.dislike]}.`, '');
  out.push(`${LEANING_MAIN[genome.proclivities.main]} ${LEANING_MINOR[genome.proclivities.minor]}`);

  const s = saying ? cleanLine(saying, LEARNED_LINE_MAX) : '';
  if (s) out.push('', `## ${WRITTEN.saying}`, '', s);
  if (letter) out.push('', `## ${WRITTEN.letter}`, '', letter);
  if (ways.length) out.push('', '## My ways', '', ...ways.map((l) => `- ${l}`));
  const kept = learned.map((l) => cleanLine(l, LEARNED_LINE_MAX)).filter(Boolean).slice(-LEARNED_MAX);
  if (kept.length) out.push('', `## ${WRITTEN.learned}`, '', ...kept.map((l) => `- ${l}`));
  if (place.length) out.push('', '## Where I live', ...place.flatMap((p) => ['', p]));
  return `${out.join('\n')}\n`;
}

module.exports = { LEARNED_MAX, LEARNED_LINE_MAX, THING_WORDS, WISHES, soulOf, given, appendLearned, familySaying, ordinal };
