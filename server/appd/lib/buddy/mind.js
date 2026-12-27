'use strict';
/**
 * The buddy's own mind: what it may decide by itself, and how it comes to that.
 *
 * Once a day, when the day is over, it thinks that over in one small call (sealed.js, the task "day"). It writes a line
 * in its diary, and says what is on its mind, what it would like to make next, where it likes to be and what it likes
 * to do there, what it brings home, and whether it has an idea to ask its person about, or makes something small
 * without asking. Now and then it goes on a trip for some days (outing.js): whether, and where to, it says then, too, and
 * once it is there when it comes home, and what it will tell there. Once it knows its person a little it finds a name for them, and
 * when it is old it writes a letter to the child that comes after it, and gives that a name. It chooses from the lists here, and no more of them are open to it
 * than fits its age: a hatchling does as its parent did, and the longer it lives, the more it has ways of its own.
 *
 * ⚠ NOTHING IT ANSWERS IS TAKEN AS IT IS. Each part is read by itself and has to be one of those it was offered; one that
 * is not is left out, and takes no other with it. Its own words go through text.cleanLine.
 *
 * ⚠ AND IT IS TOLD NO MORE THAN BEFORE. Of the day there are counts and fixed words, as from the feed: promptLines()
 * takes what factsOf() made and nothing else. All of it is of the world it lives in (world.js), and what it writes down is, too:
 * a line that speaks of anything else is left out, or it would know of that from then on.
 */

const crypto = require('node:crypto');
const { stream } = require('./rng');
const { cleanLine } = require('./text');
const { KINDS: WORKS, jsonObjects, named } = require('./works');
const { kindOf } = require('./days');
const { deepFreeze } = require('./feed');
const { THOUGHTS } = require('./thoughts');
const { HOURS } = require('./clock');
const { NAMES: CALLED } = require('./calendar');
const OUT = require('./outing');
const { atLeisure } = require('./nature');
const { unfit } = require('./genome');
const { WISHES } = require('./soul');
const { SPOTS, WORK: OUTSIDE, PERSON, gamesOf, isOurs, times, many, capital } = require('./world');

const MINUTE = 60_000;
const DAY = 24 * 60 * MINUTE;

/** What it can like to do best there, and the pose for each (mood.js). */
const PASTIMES = Object.freeze({
  reading: 'reading a book', spyglass: 'looking far through a spyglass', cooking: 'cooking soup', mending: 'mending things',
  humming: 'humming a tune', painting: 'painting', watering: 'watering the flowers', napping: 'taking a nap in the sun',
});
const POSES = Object.freeze({ reading: 'reading', spyglass: 'spyglass', cooking: 'stirring', mending: 'hammering', humming: 'humming', painting: 'painting', watering: 'watering', napping: 'napping' });
/** What it can find and bring home, and where it can put that. */
const THINGS = Object.freeze({
  lantern: 'a lantern', flowerpot: 'a pot of flowers', bench: 'a small bench', windmill: 'a paper windmill', birdhouse: 'a bird house',
  pumpkin: 'a pumpkin', shell: 'a big shell', stones: 'a tower of stones', mushroom: 'a red mushroom', gnome: 'a garden gnome',
});
const CORNERS = Object.freeze({
  door: "beside the silo's door", silo: 'on the other side of the silo', tree: 'at the foot of the tree', path: 'by the path', meadow: 'out on the meadow',
  library: 'beside the library', 'art-museum': 'beside the art museum', 'music-hall': 'beside the music hall', 'travel-museum': 'beside the travel museum',
});
const HOUSES = Object.freeze(['library', 'art-museum', 'music-hall', 'travel-museum']);
/** What each kind of work looks like in a thought of it. */
const THOUGHT_OF = Object.freeze({ text: 'book', painting: 'painting', tune: 'tune', postcard: 'ship' });
const SIZES = Object.freeze(['snack', 'meal', 'feast']);

const DIARY_MAX = 140;
const ABOUT_MAX = 60;
const ASKS_MAX = 120;
const LETTER_MAX = 320;
/** A name for its person has so many letters and words at most, and one for its child so many letters. */
const CALL_MAX = 24;
const CALL_WORDS = 4;
const NAME_LETTERS = Object.freeze([3, 10]);
/** So many things are on its mind at once. */
const MIND_MAX = 3;

/** A favourite stays one for at least so many days; something is brought home, and its person asked, this often at most. */
const STAYS_DAYS = 6;
const HOME_DAYS = 3;
const ASKS_DAYS = 3;
/** What it calls its person stays for so long: they are to know that it is them. */
const CALLED_DAYS = 30;
/** Something small without being asked: once a week at most. */
const MAKES_EVERY_MS = 7 * DAY;
/** An idea nobody answers is let go after this long, and so is something small it had no quiet moment for. */
const IDEA_LASTS_MS = 3 * DAY;

/** What happens often goes by so many days, once there are enough of them. */
const OFTEN_DAYS = 14;
const OFTEN_LEAST = 5;
/** Its person was up late on a day with so many steps of five minutes in the dark (days.js), and is so often with that many such days. */
const LATE_STEPS = 3;
const LATE_DAYS = 4;
/** They do something with it, or come by early, on many days when it is so many of those. */
const MANY_DAYS = 4;

/** While it has nothing else to do it does one thing for so long at a time (nature.js atLeisure). */
const AT_IT_MS = 20 * MINUTE;

const dayNumber = (day) => Date.parse(`${day}T00:00:00Z`) / DAY;
/** How many days there are from [a] to [b]. */
const apart = (a, b) => dayNumber(b) - dayNumber(a);
/** Whether so [many] days have gone by on [day] since [then]. One that is still to come is of a clock that was wrong: that is long ago. */
const gone = (then, day, many) => apart(then, day) < 0 || apart(then, day) >= many;
/** Of [all], { id: words }, those that [there] is a use for. */
const some = (all, there) => Object.fromEntries(Object.entries(all).filter(([id]) => there(id)));
const letters = (v) => (typeof v === 'string' ? v.toLowerCase().replace(/[^a-z]+/g, '') : '');

/** Which of [offers], { id: words }, was meant by what it [said], in those words or by its plain name, or null. */
const meant = (offers, said) => named(offers, said) || named(Object.fromEntries(Object.keys(offers).map((id) => [id, id])), said);

/** Words that say nothing of anybody. */
const NOBODY = Object.freeze(['person', 'human', 'user', 'owner', 'master', 'mistress', 'boss', 'null', 'none', 'nobody', 'unknown', 'name', 'nickname']);
const SMALL_WORDS = Object.freeze(['of', 'the', 'and', 'in', 'at', 'on', 'by', 'with']);
/** The letters a name is written with, here and in both apps. */
const LATIN = 'A-Za-z\\u00c0-\\u00d6\\u00d8-\\u00f6\\u00f8-\\u024f\\u1e00-\\u1eff';
const ONE_WORD = new RegExp(`^[${LATIN}]+$`);
const WORD = new RegExp(`^[${LATIN}][${LATIN}'\\u2019-]*$`);
/** What they do at work is none of its business, and it is told how often tests failed: no name for them is about that. */
const WORK = /^(?:test|cod(?:e|ing)|bugs?$|bugfix|debug|build|fix|mend|finish|turn(?:s|er)?$|session|server|deploy|commit|comput|program|prompt|claude|script|work|homework|task|jobs?$|office|engineer|develop|admin|software|hack|terminal|token|keyboard)/;
/** What it [said] for a name, on one line. Where there is an address or a path in it that is none at all. */
const asName = (said) => (typeof said === 'string' && !/[/@\\]/.test(said) ? cleanLine(said, 80).normalize('NFC') : '');
/** Letters that are no other one with something above it, as an address has them. */
const ALONE = Object.freeze({ '\u00f8': 'o', '\u00e6': 'ae', '\u0153': 'oe', '\u00df': 'ss', '\u0142': 'l', '\u0111': 'd', '\u00f0': 'd', '\u00fe': 'th', '\u0131': 'i' });
/** A word as it is compared with another: no accents, no capitals. */
const plain = (w) => letters(w.toLowerCase().replace(/[\u00f8\u00e6\u0153\u00df\u0142\u0111\u00f0\u00fe\u0131]/g, (c) => ALONE[c]).normalize('NFD').replace(/\p{M}+/gu, ''));
/** So long a word has to be to say anything of who it is. */
const TELLS_FROM = 3;
/** Whoever has an address there has not chosen what is behind its @. */
const EVERYBODYS = /^(?:gmail|googlemail|outlook|hotmail|live|msn|yahoo|ymail|icloud|me|mac|aol|proton(?:mail)?|pm|gmx|web|mail|email|fastmail|hey|zoho|yandex|qq|tutanota|posteo|example)$/;
/** What a box is called, and nobody. */
const BOXES = /^(?:hello|hallo|hey|info|contact|kontakt|mail|email|post|office|team|support|admin|home|house|studio|shop|sales|service|help|news|work|jobs|press|family|account|accounts|billing|webmaster|postmaster|noreply|reply)$/;
/** The words an [address] has before its @, and behind it where that is somebody's own: what they are called, more often than not. */
function wordsOfAddress(address) {
  if (typeof address !== 'string') return [];
  const [before, behind = ''] = address.split('@');
  const own = behind.toLowerCase().split('.').slice(0, -1).filter((w) => !EVERYBODYS.test(w));
  return [before, ...own].flatMap((part) => part.split(/[^\p{L}\p{M}]+/u)).map(plain).filter((w) => w.length >= TELLS_FROM && !SMALL_WORDS.includes(w) && !BOXES.test(w));
}
/** A word in the ways an address may have it: somebody called J\u00fcrgen is jurgen@ or juergen@. */
const spelt = (w) => { const p = plain(w); return [...new Set([p, p.replace(/([aou])e/g, '$1')])].filter((x) => x.length >= TELLS_FROM); };
/** Whether [w] is a piece of [theirs], one word of an address. So short a one is in many a good word by chance: it counts where that begins or ends. */
const isPiece = (w, theirs) => (w.length > TELLS_FROM ? theirs.includes(w) : theirs.startsWith(w) || theirs.endsWith(w));
/** Whether [theirs], one word of an address, is in the word [w], where that begins if it is a short one, or that is a piece of it. */
const alike = (w, theirs) => (theirs.length > TELLS_FROM ? w.includes(theirs) : w.startsWith(theirs)) || isPiece(w, theirs);
/** Whether a name made of these [words] is, or has in it, one of [theirs], or is a piece of one: "Jane", of "janedoe". */
const isTheirs = (words, theirs) => { const all = theirs.flatMap(spelt); return [...words, words.join('')].flatMap(spelt).some((w) => all.some((t) => alike(w, t))); };

/** Words like any other in a garden that many are called by as well, whole or in part. */
const EVERYDAY = new Set([
  'winter winters summer summers spring springs autumn day days night dawn eve evening morning noon late early may june april august sunday monday friday',
  'snow rain rains frost storm gale wind winds cloud clouds sky sun suns sunny moon moons star stars light thunder fog mist haze ice water waters dew drop drops shadow shade',
  'green white black brown gray grey gold golden silver blue red pink amber scarlet',
  'rose roses lily ivy holly violet daisy poppy iris heather fern moss reed reeds hazel olive ash oak oaks elm birch beech rowan willow berry cherry apple apples plum pear grass flower flowers',
  'leaf branch root tree trees bush thorn sage ginger basil clover garland seed seeds bloom blossom',
  'hill hills dale glen wood woods forest field fields meadow meadows park garden gardens lake pond brook brooks river rivers stream sea bay beach sand shore cliff stone stones rock rocks bank',
  'banks bridge ford marsh moor heath land hall tower church mill mills barn farm gate gates wall walls street lane way path west east north south well wells island valley mountain',
  'wolf fox bear hare swan crane raven crow robin wren finch jay lark dove bird birds fish frog snail lamb bull hawk drake bee bees moth cricket cat',
  'bell bells lamp candle drum harp song songs music piper ring rings crown pearl ruby crystal jewel penny cotton silk wool bread cake honey sugar pepper salt butter book books page pages ball',
  'kite boat key keys glass mirror cup basket lantern umbrella wing wings feather paint paper box button pocket ink',
  'king kings queen prince earl duke knight cook baker miller potter mason weaver taylor carter carpenter shepherd fisher hunter gardener painter singer walker friend child',
  'young old long short little small big good sweet wise strong sharp swift bright grand rich noble true gentle merry happy jolly proud brave bold stern wild still quiet deep warm cold hot hard',
  'soft new high low round half full slow near far even always other man men son sons',
  'love hope faith grace joy peace patience dream dreams wish luck will mark bill chase grant play dance rest march swing burns ends rows',
].join(' ').split(' '));
/** Those of them that are somebody's name more often than anything else: what it says to them, or writes down, may not even begin with one. */
const PEOPLES = new Set([
  'mark bill grant chase taylor carter mason jay dale glen penny earl drake basil rowan robin olive grace faith joy eve april june',
  'heather hazel iris rose lily ivy holly violet daisy poppy amber ruby pearl crystal',
].join(' ').split(' '));
/** And those that nobody is called by, not even where one of them stands before a comma: "Now, look." */
const NOBODYS = new Set([
  'you your yours her his him she they them now then here there soon once twice again first last next one two three ten every ever never very just only also too back away down over under',
  'out off the and but not all this that these those what who how why when where both some any many much more most yes well look come see wait waits hold stay keep watch listen tell give',
  'take let sit step stand catch throw open close goes make made find found get got put bring walk run turn jump hop dig sing sleep wake eat like want need know think feel hear say ask',
  'are was were can could shall should would must does did done has have had been being our mine its right left front behind beside between near than until while because since about after',
  'before into onto from with without under',
].join(' ').split(' '));

/** A word as a name is written, and one as any other is. */
const CAPITAL = /(?<![\p{L}\p{M}])\p{Lu}[\p{L}\p{M}]*/gu;
const SMALL = /(?<![\p{L}\p{M}])\p{Ll}[\p{L}\p{M}]*/gu;
/** Whether a sentence or a line of [text] begins at [at], where any word has a capital. */
function beginsAt(text, at) {
  let i = at - 1;
  while (i >= 0 && /[^\S\n]|["'*_(\u2018\u2019\u201c\u201d-]/.test(text[i])) i--;
  return i < 0 || /[.!?:\u2026\n]/.test(text[i]);
}
/**
 * Whether [text], which it says, writes or makes, calls anybody by one of [theirs] (wordsOfAddress), or by a piece of one, "Jane" of "janedoe": every
 * run of Claude Code is told the address, and what is said in the garden may be read by whoever stands by. A name has a capital, so "a green meadow" is
 * nobody. A word like any other, as those it was [asked] with in small letters are, is one of these with a capital as well, "The Green Umbrella": that
 * is a name only where somebody is called with it, "Good morning, Green", and in a [work], where any word may have one, where it is for them. One that
 * is mostly somebody's name, "Mark came late", is that in all but a work. What it was [told] in the middle of a sentence it has from us: its own name,
 * those of its family, and Huginn's.
 */
function callsThem(text, theirs, { told = '', asked = told, work = false } = {}) {
  if (typeof text !== 'string' || !theirs.length) return false;
  const of = [...new Set(theirs.flatMap(spelt))];
  const ours = new Set(['huginn', ...[...told.matchAll(CAPITAL)].filter((m) => !beginsAt(told, m.index)).map(([w]) => plain(w))]);
  const small = new Set((asked.match(SMALL) || []).map(plain));
  const all = [...text.matchAll(CAPITAL)].map((m) => ({ word: m[0], at: m.index, end: m.index + m[0].length }));
  const isWhole = (w) => spelt(w).some((x) => of.includes(x));
  return all.some(({ word, at, end }, i) => {
    const w = plain(word);
    if (w.length < TELLS_FROM || ours.has(w) || NOBODYS.has(w)) return false;
    const next = all[i + 1];
    // Both of their names, one after the other.
    if (next && next.at === end + 1 && (isWhole(word + next.word) || (isWhole(word) && isWhole(next.word)))) return true;
    if (!isWhole(word) && !spelt(word).some((x) => of.some((t) => isPiece(x, t)))) return false;
    if ((!EVERYDAY.has(w) && !small.has(w)) || (PEOPLES.has(w) && !work)) return true;
    if (work) return /\b(?:for|to|dear) $/i.test(text.slice(Math.max(0, at - 6), at)) && !/^[^\S\n]+\p{L}/u.test(text.slice(end));
    return !beginsAt(text, at) || /^["'\u2019\u201d)*_]{0,3}[,!?]/.test(text.slice(end, end + 4));
  });
}

/** Words nobody is called here, as the first ten digits of their SHA-1, so that they are not spelt out in this file. */
const RUDE = new Set([
  '02ac484597 03913c546d 0391a1e58f 05f7a21ed6 07e6b8da53 08bc5beda7 0a42b5a194 11ab3a5d9a',
  '11dbf66d28 15187634b1 18ff8eee97 19a38662e2 1ac5f68117 1f45855e40 1f956b5138 21554666d2',
  '2299b4893c 22bf5d4a65 266f83d202 26fe597d2a 2e71777dff 2f61cb7837 320d1a474a 327c4c086e',
  '35ed540678 3819597f17 3844f1150f 38cbc7bbe5 38d0f91a99 39f6f95327 3b19ecd69b 3c8294cc4a',
  '3e83b13d99 4217713050 422990f9e6 4372ce3b61 442ed28540 45c30192fc 46e6f40549 492774baf5',
  '4c6aab639a 4d18d6f702 4d6bc77ca3 4dbc8c31da 510a92bc34 5377f790ad 5514ae81cf 55d3893c8c',
  '56dceed650 57456e092e 5903347818 593c5f8b50 5edf257ab0 5f008f9f8e 60f1f4dff2 63aef6ff8e',
  '66280fb19d 680f5e4c62 68bb04bd54 6a3578663c 6aa460340b 6e15f87470 70428ab7a1 71bcdde688',
  '737de76734 771bd434e7 78c67c1265 7ab1de0cdc 7ce62fcd8e 7d9386c83f 7dfdacd39c 7f570751cd',
  '7fd86b25e0 819d7c152e 81b06facd9 829c380440 82da4c33e3 83bc168ee5 8423921994 852d6ec7cd',
  '85fe8de475 8603931c74 867268472c 8942c747dc 8a1613c21b 8b01d5cbb8 8bdd25c97f 8c4947e96c',
  '913beccad6 921f208a40 926dee3922 933e6ddaa2 9384dbba8f 968194af9b 9e1c10c4d7 9ee1a1f1f1',
  'a2cb5f7bb8 a32f14c1aa a7508aeb70 a7a9e7e595 a9c241cebb aacbe55a24 ab14d94055 ac04b70e6d',
  'b1ce540f48 b8e13f1d2f bb3ba88acf bbbb7904a7 bcee59cecb bf5afc18df bff272e9d6 c0e2b3a5d6',
  'c177922cb7 c226892104 c22d4a0c96 c2b3adda81 c413f78f97 c6bc29c358 c71230fc13 c7bb998c5a',
  'c976720ffb cabb6cdcf9 cd2fa4e40d cd736677c3 cecafb4d7a d4b5086754 d59e6a00d7 d64a57b064',
  'd76b1635e1 d7eb2aa54e dae844fddd dbdd6c9277 dcd6732d22 dd88611b3a de1027d680 dfb04e6fdc',
  'e18ba7e526 e25c8f72bd e3a8218643 e7099027c8 e8adcbdfd9 eb29088afc f1358a0772 f1ca6ecc68',
  'f4e0b1af37 f68f0f375d f73127d74a f781c8c460 f822e8929e f8a17e958f f9c8390832 fbb2bb52c4',
  'fbca8844b3 ffcecad0cb',
].join(' ').split(' '));
/** Shorter ones than this are in many a good word. */
const PIECE = 5;
/** What unfit() is for a name the dice make, for one that is found: that can be any word. */
const rude = (w) => unfit(plain(w)) || pieces(plain(w)).some((p) => RUDE.has(crypto.createHash('sha1').update(p).digest('hex').slice(0, 10)));
/** [w], and all there is in it that is long enough. */
const pieces = (w) => { const out = [w]; for (let from = 0; from + PIECE <= w.length; from++) for (let to = from + PIECE; to <= w.length; to++) out.push(w.slice(from, to)); return out; };

/**
 * A name for its person out of what it [said]: a few words with nothing but letters in them, each with a capital. Or null.
 * It finds one, and never uses the one they have ([theirs], wordsOfAddress).
 */
function callFrom(said, theirs = []) {
  const all = asName(said).replace(/[.,!?;:"]+/g, ' ').replace(/^\s*my\s+/i, '').trim().split(/\s+/);
  if (all.length > CALL_WORDS || !all.every((w) => WORD.test(w))) return null;
  const own = all.filter((w) => !SMALL_WORDS.includes(w.toLowerCase()));
  if (own.join('').length < 3 || own.every((w) => NOBODY.includes(w.toLowerCase()))) return null;
  const parts = own.flatMap((w) => w.split(/['\u2019-]+/)).filter(Boolean);
  if ([...own, ...parts, all.join('')].some(rude) || parts.some((w) => WORK.test(plain(w))) || isTheirs(own, theirs)) return null;
  const out = all.map((w, i) => (i && SMALL_WORDS.includes(w.toLowerCase()) ? w.toLowerCase() : capital(w))).join(' ');
  return out.length <= CALL_MAX ? out : null;
}

/** A name for its child out of what it [said]: one word that can be said, that nobody in its family has had, and that is not its person's ([theirs]). Or null. */
function nameFrom(said, taken = [], theirs = []) {
  const w = asName(said).replace(/["'.,!]+/g, '').trim().toLowerCase();
  const [least, most] = NAME_LETTERS;
  const can = ONE_WORD.test(w) && w.length >= least && w.length <= most && /[aeiouy\u00c0-\u024f]/u.test(w) && !NOBODY.includes(w);
  return can && !rude(w) && !isTheirs([w], theirs) && !taken.some((n) => n.toLowerCase() === w) ? capital(w) : null;
}

/** What of a day's counts is a game its person has played with it, at home or out on a trip. */
const GAMES = Object.freeze(['balls', 'finds', 'lifts', 'kites', 'roasts', 'stones', 'digs']);
/**
 * What happens often here, by the last of its [days] that are over: { late, early, evening, busy, quiet, petted, plays,
 * fed, stormy }. All of them are false until there have been a few.
 */
function habitsOf(days) {
  const last = days.filter((d) => d.kind !== null).slice(-OFTEN_DAYS);
  const often = (test, least) => last.length >= OFTEN_LEAST && last.filter(test).length >= least;
  const half = Math.ceil(last.length / 2);
  return {
    late: often((d) => d.late >= LATE_STEPS, LATE_DAYS), early: often((d) => d.early > 0, MANY_DAYS), evening: often((d) => d.evening > 0, half),
    busy: often((d) => d.kind === 'busy', half), quiet: often((d) => d.kind === 'quiet', half),
    petted: often((d) => d.pets > 0, half), plays: often((d) => GAMES.some((k) => d[k] > 0), MANY_DAYS), fed: often((d) => d.fed > 0, MANY_DAYS),
    stormy: often((d) => d.kind === 'stormy', 3),
  };
}

/**
 * The day it has to think over now: the last one there was, once it is in bed, or the next morning, and each only once.
 * Or null.
 * @param o.night    it is in its bed
 * @param o.thought  the last one it has thought over, also when the record of that day is gone or began anew
 * @param o.back     the day its person came back after a long time: those before it slept through
 */
function dueDay(days, { today, night, minuteOfDay, thought = null, back = null }) {
  // For whoever is up late with their buddy the day before goes on.
  if (!night && minuteOfDay < HOURS.morning) return null;
  const over = night && minuteOfDay >= HOURS.evening;
  const d = days.findLast((x) => x.day < today || (over && x.day === today));
  return d && d.line === undefined && d.day !== thought && !(back && d.day < back) && apart(d.day, today) <= 1 ? d.day : null;
}

/** Which of those spells it is at [t]. */
const spellAt = (t) => Math.floor(t / AT_IT_MS);
/** Its pose while it has nothing else to do at [t]: what it likes to do best for some of the time, and what is like it for some more. Null: none. [not]: the pastimes it cannot do just now. */
const poseAt = (seed, m, t, not = []) => POSES[atLeisure(seed, m, spellAt(t), { not })] || null;

/** What it thinks of just now, as pictures (thoughts.js): what it would like to make, and what else is on its mind. */
const thoughtsOf = (m) => [...new Set([...(m.wish ? [THOUGHT_OF[m.wish.kind]] : []), ...m.mind])];

/** Where it is on its trip, if it is on one, and since when, on the day [today]: for itself. */
function whereIs(outing, today) {
  if (!outing) return null;
  const { to, there, shelter } = OUT.LANDS[outing.to];
  if (outing.phase === 'packed') return `My bundle is packed: I am about to go to ${to} on foot, for some days.${outing.why ? ` ${outing.why}` : ''}`;
  const days = OUT.daysOf(outing, today);
  const since = days < 1 ? 'since today' : days < 2 ? 'since yesterday' : `for ${OUT.howLong(days)}`;
  return `I am on a trip and not at home just now: I have been ${there} ${since}, and I sleep in my ${shelter}.${outing.phase === 'back' ? ' I have packed, and walk home as soon as it is light.' : ''}`;
}

/** What it knows of its own ways, and of its person's, for its soul (soul.js). [where]: whereIs(). */
function waysOf(m, parent, habits, where = null) {
  const { spot, pastime } = m.ways;
  const theirs = (what) => (parent && parent.ways[what] && parent.ways[what] === m.ways[what] ? `, as ${parent.name} did` : '');
  return [
    where,
    spot && `The place I like best is ${SPOTS[spot]}${theirs('spot')}.`,
    pastime && `What I like to do best is ${PASTIMES[pastime]}${theirs('pastime')}.`,
    m.wish && `${WISHES}${m.wish.kind} about ${m.wish.about.replace(/[\s.,;:!?\u2026]+$/, '')}.`,
    m.calls && `My own name for my person is ${m.calls.name}${parent && parent.calls && parent.calls.name === m.calls.name ? `, as ${parent.name} called them` : ''}. I use it when I greet them, or write of them.`,
    habits.late && PERSON.late,
  ].filter(Boolean);
}

const FACTS = Symbol('buddy.mind.facts');

/**
 * What it is told when it thinks a day over, and what it may choose from.
 * @param o.day     the record of that day, and [before] those before it (days.js)
 * @param o.member  who thinks (state.js)
 * @param o.houses  those that stand     o.home  what has been brought home so far     o.taken  the corner something else stands in, or null
 * @param o.may     { home, ask, make, letter, name }: whether something may be brought home, its person asked, something
 *                  small made, a letter written to its child, and a name found for that
 * @param o.names   of all its family
 * @param o.today   { name, years } what that day is called, and how many years before they had met; as in the feed
 * @param o.trip    what there is to say of its trips: { may } whether it can leave tomorrow, and [last]: { to, days } where it was so
 *                  many days ago, or null; or, while it is out: { out, season, dark, may, must, takes } that trip (state.outing), from which minute on it was dark that day, whether it
 *                  can go home tomorrow or has to, and which of the things it found it takes with it
 * @param o.built   what it did that day at home, for what it builds there and with the others, in fixed sentences (builds.js didOn)
 * @param o.seed    of the family, so that what it is offered is not in the same order every day
 */
function factsOf({ day, before = [], member, houses = [], home = [], taken = null, may = {}, names = [], today = { name: '', years: 0 }, trip = null, built = [], seed }) {
  const own = member.book.stage !== 'hatchling';
  const by = stream(seed, 'offers', day.day);
  const mixed = (all) => Object.fromEntries(Object.entries(all).map((e) => [by.next(), e]).sort(([a], [b]) => a - b).map(([, e]) => e));
  const stands = (id) => !HOUSES.includes(id) || houses.includes(id);
  // What it has from its parent it may change whenever it likes; what it chose itself stays for a while.
  const free = (what) => own && (!member.ways.since[what] || gone(member.ways.since[what], day.day, STAYS_DAYS));
  const things = own && may.home ? some(THINGS, (id) => !home.some((h) => h.thing === id)) : {};
  const corners = some(CORNERS, (id) => stands(id) && id !== taken && !home.some((h) => h.corner === id));
  const both = Object.keys(things).length > 0 && Object.keys(corners).length > 0;
  const { calls } = member;
  // It has to know them a little, and what it has from its parent it may change whenever it likes.
  const finds = own && [...before, day].filter((d) => d.visits > 0).length >= OFTEN_LEAST && !(calls && calls.since && !gone(calls.since, day.day, CALLED_DAYS));
  const { out: on = null } = trip || {};
  const goes = own && !on && !!trip && trip.may;
  const back = (on && (trip.must ? 'must' : trip.may && 'may')) || null;
  const out = {
    day: day.day,
    weekday: new Date(`${day.day}T00:00:00Z`).getUTCDay(),
    kind: day.kind || kindOf(day, before, !!(today.name || today.years)),
    name: CALLED.includes(today.name) ? today.name : '',
    years: Math.round(today.years) || 0,
    counts: Object.fromEntries(['turns', 'sessions', 'projects', 'reds', 'mends', 'visits', 'early', 'evening', 'late', 'pets', ...GAMES, 'hops', 'golden', 'burnt', 'fed', 'works', 'storm', 'fog', 'rain', 'snow', 'slept', 'births'].map((k) => [k, Math.round(day[k] || 0)])),
    habits: habitsOf([...before, day]),
    built: [...built],
    trip: on ? { to: on.to, nth: OUT.daysOf(on, day.day) + 1, did: OUT.didOn(seed, on, day.day, trip.season, { late: day.late >= LATE_STEPS, storm: day.storm, fog: day.fog, rain: day.rain, slept: day.slept, dark: trip.dark }), takes: (back && OUT.FINDS[trip.takes]) || null } : goes || (trip && trip.last && !trip.last.days) ? { last: trip.last && { ...trip.last } } : null,
    offers: {
      mind: mixed(Object.fromEntries(Object.keys(THOUGHTS).map((id) => [id, id]))),
      // Where it is out there it likes other things, for a few days.
      spots: !on && free('spot') ? mixed(some(SPOTS, stands)) : {},
      pastimes: !on && free('pastime') ? mixed(PASTIMES) : {},
      things: both ? mixed(things) : {},
      corners: both ? mixed(corners) : {},
      ask: !!may.ask,
      make: own && !!may.make,
      calls: finds ? { now: calls ? calls.name : null } : null,
      letter: !!may.letter,
      names: may.name ? [...names] : null,
      go: goes ? mixed(Object.fromEntries(OUT.landsFor(trip.last).map((id) => [id, OUT.LANDS[id].to]))) : {},
      back,
    },
  };
  Object.defineProperty(out, FACTS, { value: true });
  return deepFreeze(out);
}

const WEEKDAYS = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
const KIND_WORDS = Object.freeze({ special: 'a day to remember', stormy: 'a stormy day', busy: 'a busy day', calm: 'a day like most', quiet: 'a quiet day' });
/** From so many minutes of rain or snow on there is something to be said of it. */
const WET_LEAST = 20;

/** Of its trips what there is to say in fixed sentences. */
function tripLines(trip) {
  if (!trip) return [];
  if (!trip.to) {
    if (!trip.last) return ['I have never been on a trip yet, further than the garden.'];
    const { there } = OUT.LANDS[trip.last.to];
    return [trip.last.days ? `I was last on a trip ${many(trip.last.days, 'day')} ago, ${there}.` : `I came home from my trip. I had been ${there}.`];
  }
  return [`I was ${OUT.LANDS[trip.to].there}, on my trip. It was ${trip.nth === 1 ? 'the day I came there' : `day ${trip.nth} of it`}.`, ...trip.did, ...(trip.takes ? [`I have found ${trip.takes} there that I take home with me.`] : [])];
}

/** The day, and what happens often, in fixed sentences. */
function dayLines({ weekday, kind, name, years, counts: c, habits, trip, built }) {
  const L = [`It was ${WEEKDAYS[weekday]}, ${KIND_WORDS[kind]}.`, ...tripLines(trip)];
  if (name) L.push(`It was ${name}.`);
  if (years) L.push(`${capital(many(years, 'year'))} before, my family and my person had met on that day.`);
  if (c.births) L.push('I hatched.');
  L.push(...built, ...gamesOf(c), ...PERSON.day(c), ...OUTSIDE.day(c));
  if (c.works) L.push(`I made ${many(c.works, 'thing')}.`);
  if (c.storm) L.push(`There was a storm over the garden for ${many(c.storm, 'minute')}.`);
  if (c.fog) L.push(`There was fog in the garden for ${many(c.fog, 'minute')}.`);
  // On a trip rain is with what it did there.
  if (c.rain >= WET_LEAST && !(trip && trip.to)) L.push(`It rained for ${c.rain >= 90 ? many(Math.round(c.rain / 60), 'hour') : many(c.rain, 'minute')}.`);
  if (c.snow >= WET_LEAST) L.push('It snowed.');
  // On a trip that is with what it did there.
  if (c.slept >= 60 && !(trip && trip.to)) L.push(`I was tired, and slept for ${many(Math.round(c.slept / 60), 'hour')} by day.`);
  L.push(...Object.keys(PERSON.often).filter((what) => habits[what]).map((what) => PERSON.often[what]));
  if (habits.busy) L.push('Most days here are busy.');
  if (habits.quiet) L.push('Most days here are quiet.');
  if (habits.stormy) L.push('There have been many storms lately.');
  return L;
}

/**
 * What it does with that: it fills in a page of its diary, whose lines are what is open to it that day. The page is an object as
 * readThoughts() reads it, and what stands on each line says what belongs there.
 * @param o.abed  it lies in its bed still; else it is up again, for nobody could say at night how rested it is
 */
function pageOf({ offers }, { abed = true } = {}) {
  const one = (of) => Object.values(of).map((w) => `"${w}"`).join(', ');
  const any = (of) => Object.keys(of).length > 0;
  const { calls, names } = offers;
  const lines = [
    '"diary": "one line about this day, at most 110 characters: one small particular thing that I did, saw, heard or thought"',
    `"mind": [what I am thinking of, one to three of ${one(offers.mind)}]`,
    `"wish": {"kind": one of ${WORKS.map((k) => `"${k}"`).join(', ')}, "about": "what I would like to make next, in two to six words"}`,
    any(offers.spots) && `"spot": the place I like best, one of ${one(offers.spots)}`,
    any(offers.pastimes) && `"pastime": what I like to do best there, one of ${one(offers.pastimes)}`,
    any(offers.things) && `"home": {"thing": one of ${one(offers.things)}, "place": one of ${one(offers.corners)}} if there is something I have found and want to bring home`,
    offers.ask && '"idea": {"text": "a text, a painting, a tune or a postcard that I would like to make now, for which I ask my person first, in one line of at most 90 characters", "size": "snack" for something small, "meal" for more, "feast" for something great} if there is something I really want to make',
    calls && (calls.now === null
      ? '"call": "a nickname for my person, of one to three words, that I find myself: for when they come to the window, or for what they do with me, and never for their work. It is not a first name. I call them that from now on"'
      : `"call": "a better nickname for my person than ${calls.now}, which is what I call them: of one to three words, for when they come to the window, or for what they do with me, and never for their work" if I have found one`),
    offers.letter && '"letter": "two or three sentences, at most 280 characters. I am old now, and before long there is an egg. The child that hatches from it will do here what I did, while I sit in the oak. I tell it something of my life here that it should know, and what I wish it. I do not write its name in it"',
    names && `"name": "the name I give that child: one word of ${NAME_LETTERS.join(' to ')} letters that I make up and that is easy to say. It is written over my letter. In my family there have been ${names.join(', ')}"`,
    any(offers.go) && `"go": {"to": one of ${one(offers.go)}, "why": "one line that says why, at most 90 characters"} if I want to set out on a trip tomorrow, on foot, for some days and with all I need in a bundle`,
    offers.back === 'may' && '"stay": true to stay where I am on my trip for longer, or false to walk home tomorrow',
    offers.back && `"story": "${offers.back === 'must' ? 'tomorrow I walk home. This is what I tell there' : 'what I tell at home'} about my trip, to the old ones and to my person: a little story of two or three sentences, at most 280 characters, about something I did, saw or found here"${offers.back === 'must' ? '' : ' if I walk home tomorrow'}`,
    offers.make && '"make": true to make something small tomorrow without being asked, or false',
  ].filter(Boolean);
  return [
    `${abed ? 'It is night. I lie in my bed, and before I fall asleep I think this day over.' : 'Before I begin with anything else I think over the day that is over.'} I choose what I really want, and not what comes first in a list.`,
    `I put it on one page of my diary that has these lines and nothing else on it.${/"\}? if I|\} if there/.test(lines.join('\n')) ? ' A line that has an "if" behind it I leave out when that is not so.' : ''}`,
    '{', lines.join(',\n'), '}',
  ].join('\n');
}

/** What [facts] say: { day: string[], task: string }, for one that lies in its bed, or is up again ([now], world.js nowOf). Throws for anything factsOf() did not make. */
function promptLines(facts, now = {}) {
  if (!facts || !facts[FACTS]) throw new TypeError('promptLines takes what factsOf() made');
  return { day: dayLines(facts), task: pageOf(facts, now) };
}

/**
 * What it answered, as far as it was offered that.
 * @param theirs  words its person may be called by, which are nobody's name here (wordsOfAddress). Null: nobody can say, and then it finds no names
 * @param words   { told, asked } what it was told for that, and in which words (callsThem)
 * @returns {null | { diary: string|null, mind: string[], wish: { kind, about }|null, spot: string|null, pastime: string|null,
 *   home: { thing, corner }|null, idea: { text, size }|null, make: boolean, calls: string|null, letter: string|null,
 *   name: string|null, go?: { to, why }|null, goesHome?: boolean, story?: string|null }}  null: there was nothing in it to use.
 *   go: it leaves for a trip; goesHome: it comes home from one, with that story, if there is one. Each only when it could say so
 */
function readThoughts(reply, facts, { theirs = [], words = {} } = {}) {
  const { offers } = facts;
  const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);
  const o = jsonObjects(reply).find((x) => ['diary', 'mind', 'wish'].some((k) => k in x));
  if (!o) return null;
  const line = (v, max) => { const said = typeof v === 'string' ? cleanLine(v, max, { spoken: true }) : ''; return said && !isOurs(said) && !callsThem(said, theirs || [], words) ? said : null; };
  const mind = (Array.isArray(o.mind) ? o.mind.slice(0, 12) : [o.mind]).map((v) => meant(offers.mind, v)).filter(Boolean);
  const wish = isObj(o.wish) ? { kind: WORKS.find((k) => letters(o.wish.kind) === k), about: line(o.wish.about, ABOUT_MAX) } : {};
  const home = isObj(o.home) ? { thing: meant(offers.things, o.home.thing), corner: meant(offers.corners, o.home.place) } : {};
  const idea = offers.ask && isObj(o.idea) ? line(o.idea.text, ASKS_MAX) : null;
  const name = offers.names && theirs ? nameFrom(o.name, offers.names, theirs) : null;
  const letter = offers.letter ? line(o.letter, LETTER_MAX) : null;
  const go = isObj(o.go) ? meant(offers.go, o.go.to) : null;
  const goesHome = offers.back === 'must' || (offers.back === 'may' && o.stay === false);
  // A letter to somebody of a name that cannot be is written once more.
  const called = offers.names && !name ? letters(o.name) : '';
  const out = {
    diary: line(o.diary, DIARY_MAX),
    mind: [...new Set(mind)].slice(0, MIND_MAX),
    wish: wish.kind && wish.about ? wish : null,
    spot: meant(offers.spots, o.spot),
    pastime: meant(offers.pastimes, o.pastime),
    home: home.thing && home.corner ? home : null,
    // One thing at a time: whoever asks waits for the answer.
    idea: idea && { text: idea, size: SIZES.find((s) => letters(o.idea.size) === s) || 'snack' },
    make: offers.make && !idea && o.make === true,
    calls: offers.calls && theirs ? callFrom(o.call, theirs) : null,
    letter: letter && called.length >= NAME_LETTERS[0] && letters(letter).includes(called) ? null : letter,
    name,
    ...(Object.keys(offers.go).length && { go: go && { to: go, why: line(o.go.why, OUT.WHY_MAX) } }),
    ...(offers.back && { goesHome, story: goesHome ? line(o.story, OUT.STORY_MAX) : null }),
  };
  return out.diary || out.mind.length || out.wish ? out : null;
}

module.exports = {
  SPOTS, PASTIMES, POSES, THINGS, CORNERS, HOUSES, DIARY_MAX, ABOUT_MAX, ASKS_MAX, LETTER_MAX, MIND_MAX, STAYS_DAYS, HOME_DAYS, ASKS_DAYS, CALLED_DAYS, MAKES_EVERY_MS, IDEA_LASTS_MS,
  CALL_MAX, NAME_LETTERS, apart, gone, callFrom, nameFrom, wordsOfAddress, callsThem, habitsOf, dueDay, spellAt, poseAt, thoughtsOf, whereIs, waysOf, factsOf, promptLines, readThoughts,
};
