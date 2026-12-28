'use strict';
/**
 * The world as the buddy knows it: where it lives, what it sees, hears and feels there just now, and what a day brought. All that a
 * model is told of that for it is put into words here.
 *
 * ⚠ IT LIVES THERE, AND HAS NEVER BEEN ANYWHERE ELSE. It has not heard of a server, a program or a screen, nor that it could be anything
 * but what it is. What goes on outside reaches it as it would reach somebody who lives in that garden: in what a raven tells, as a storm, or
 * as being tired. One word of ours in here would tell it what it does not know (test/buddy-world.test.js reads all there is).
 *
 * The buddy itself says all of it, in whole sentences, out of closed lists and counts: nothing that anybody has typed is in any of them.
 */

const { deepFreeze, isSnapshot } = require('./feed');
const { LANDS, hasSnow } = require('./outing');
const { moonIn } = require('./heavens');

const NUMBERS = ['no', 'one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight', 'nine', 'ten', 'eleven', 'twelve', 'thirteen', 'fourteen', 'fifteen', 'sixteen', 'seventeen', 'eighteen', 'nineteen'];
const TENS = ['', '', 'twenty', 'thirty', 'forty', 'fifty', 'sixty', 'seventy', 'eighty', 'ninety'];
const capital = (w) => w.charAt(0).toUpperCase() + w.slice(1);
const num = (n) => NUMBERS[n] || (n > 19 && n < 100 && Number.isInteger(n) ? `${TENS[Math.floor(n / 10)]}${n % 10 ? `-${NUMBERS[n % 10]}` : ''}` : String(n));
const a = (words) => `${/^[aeiou]/.test(words) ? 'an' : 'a'} ${words}`;
const times = (n) => (n === 1 ? 'once' : n === 2 ? 'twice' : `${num(n)} times`);
const many = (n, one, more = `${one}s`) => `${num(n)} ${n === 1 ? one : more}`;
const list = (all) => (all.length > 1 ? `${all.slice(0, -1).join(', ')} and ${all.at(-1)}` : all.join(''));
/** So many minutes, as somebody says it who has no clock. */
const long = (m) => (m < 10 ? 'a few minutes' : m < 25 ? 'a quarter of an hour' : m < 45 ? 'half an hour' : m < 100 ? 'an hour' : m < 10 * 60 ? many(Math.round(m / 60), 'hour') : m < 16 * 60 ? 'half a day' : m < 24 * 60 ? 'most of a day' : m < 48 * 60 ? 'a day' : many(Math.floor(m / (24 * 60)), 'day'));

// ---- what comes from outside -------------------------------------------------------------------------------------------------

/** What there is to be heard of what they do in there. */
const NOISE = Object.freeze({
  edit: 'They are hammering.', read: 'Pages are being turned.', command: 'Something is bubbling in a pot.', web: 'Somebody calls out for news from far away.', agent: 'Helpers run to and fro.',
});
/** It has all of that from Huginn, and has neither seen nor heard any of it itself. */
const from = (what, all) => (all.length ? [`${what}: ${all.join(' ')}`] : []);

/**
 * What the work of its person is to it: a workshop on the other side of the window, of which Huginn tells, who flies on both.
 *   place   what it knows of that      now   what there is to tell at the moment      day   what there was on a day
 *   loves   what of it one can love, or not like      lit   why there were rockets      news   what Huginn tells of it as it looks in of an evening
 */
const WORK = Object.freeze({
  place: 'Huginn is an old raven who flies on both sides of the window. It brought the egg my family began with, and has never said from where. As it flies over the garden it calls down to me how things are on the other side. '
    + 'There is a workshop there, it says, with voices and hammering in it, and with a bell that rings each time something is done. I have never seen any of that myself.',
  now({ work: w, waiting, context, money }) {
    const L = [];
    const falls = w.failing || w.redStreak >= 2;
    if (w.running) L.push(`${capital(many(w.running, 'voice'))} ${w.running === 1 ? 'is' : 'are'} at work in the workshop.${w.recentTool ? ` ${NOISE[w.recentTool]}` : ''}`);
    else if (w.known && !waiting.count && !falls) L.push('All is quiet in the workshop.');
    if (falls) L.push('Something they are putting up there falls down again and again.');
    else if (w.mended) L.push('What kept falling down in the workshop stands now.');
    if (waiting.count) L.push(`${capital(num(waiting.count))} of the voices ${waiting.count === 1 ? 'is' : 'are'} calling for my person${waiting.oldestMinutes ? `, ${waiting.count === 1 ? '' : 'the first '}for ${long(waiting.oldestMinutes)} now` : ''}.`);
    if (context.compactedRecently) L.push('One of the voices has drawn a deep breath, and has forgotten half of what it was saying.');
    else if (context.percent !== null && context.percent >= 90) L.push('One of the voices is nearly out of breath.');
    if (money.overBudget) L.push(`${capital(num(money.overBudget))} in the workshop ${money.overBudget === 1 ? 'has used up all the wood it' : 'have used up all the wood they'} had for this week.`);
    return from('Huginn tells me of the other side', L);
  },
  day({ turns, sessions, projects, reds, mends }) {
    const L = [];
    if (turns) L.push(`The bell in the workshop rang ${times(turns)}.${sessions ? ` ${capital(many(sessions, 'new voice'))} ${sessions === 1 ? 'was' : 'were'} there.` : ''}`);
    if (projects) L.push(projects === 1 ? 'Something large was finished, and they cheered.' : `${capital(num(projects))} large things were finished, and they cheered.`);
    if (reds) L.push(`Something fell down there ${times(reds)}${mends ? `, and ${times(mends)} it stood again after that` : ''}.`);
    return from('Huginn told me of the other side', L);
  },
  loves: Object.freeze({
    'green-tests': 'hearing of something that holds', 'busy-days': 'days on which Huginn has much to tell', 'new-sessions': 'news of new voices',
    'red-streaks': 'hearing of things that fall down again and again', compactions: 'hearing of voices that forget half of what they were saying',
  }),
  why: Object.freeze({ 'long-wait': 'Huginn has just called down to me that a voice on the other side has been calling for my person for a while, and nobody comes.' }),
  lit: Object.freeze({ project: 'Huginn said that something large was finished on the other side', day: 'Huginn said that the bell on the other side would not stop today' }),
  news: Object.freeze({
    project: 'something large is finished in the workshop', mended: 'what kept falling down in the workshop stands now', busy: 'the bell in the workshop would not stop today', quiet: 'it was a quiet day in the workshop', day: 'it was a good day in the workshop',
  }),
});

/**
 * Who its person is to it: somebody very large, behind the window at the front of the garden, whom the old ones of its family tell of.
 *   place   what it knows of them, and whether it is the first of its family      now   whether they are there      day   what it saw of them on a day
 *   often   the same on many days
 */
const PERSON = Object.freeze({
  place: (first = false) => 'At the front of the garden is a great window. Behind it lives my person, who is many times larger than I am. They come when they like. Their hand fits through, and it is warm. '
    + `${first ? 'Huginn says' : 'The old ones tell'} that my person was there before the first egg, and never grows old.`,
  hatched: 'I hatched, and somebody very large was looking at me through the window. That was my person.',
  late: 'There is often light behind the window until late. Then I take a walk with my lantern, to keep my person company.',
  now({ lastOpenedMinutes: m, backFromMinutes: back, backMinutes: ago }) {
    if (back && ago <= 5) return [`My person has come to the window again, after ${long(back)}.`];
    if (m === null) return [];
    return [m <= 5 ? 'My person is here, at the window.' : m < 90 ? 'My person was at the window a while ago.' : `It is ${long(m)} since I saw my person.`];
  },
  day({ visits, pets, early, evening, late }) {
    return [
      visits ? `My person came to the window ${times(visits)}${pets ? ` and petted me ${times(pets)}` : ''}.` : !late && 'My person did not come to the window.',
      early && 'They were here early in the morning.', evening && 'They were here in the evening.', late && 'There was light behind the window until late.',
    ].filter(Boolean);
  },
  often: Object.freeze({
    late: 'There is light behind the window until late on many days.', early: 'My person comes early in the morning on many days.', evening: 'My person comes in the evening on most days.',
    petted: 'I am petted on most days.', plays: 'My person plays with me on many days.', fed: 'My person gives me treats on many days.',
  }),
});

// ---- the place ---------------------------------------------------------------------------------------------------------------

/** Where it can like it best, as it says so itself. A house is one of these once it stands. */
const SPOTS = Object.freeze({
  tree: "under the family's tree", silo: 'beside the silo', meadow: 'out on the meadow',
  library: 'by the library', 'art-museum': 'by the art museum', 'music-hall': 'by the music hall', 'travel-museum': 'by the travel museum',
});
/** The same inside one of its houses. */
const ROOMS = Object.freeze({ library: 'in the library', 'art-museum': 'in the art museum', 'music-hall': 'in the music hall', 'travel-museum': 'in the travel museum' });
/** What stands beside its home, with what is in there: by [whose] that is. */
const HOLDS = Object.freeze({
  library: (whose) => `the library with all ${whose} written`, 'art-museum': (whose) => `the art museum with all ${whose} painted`,
  'music-hall': (whose) => `the music hall with all the tunes ${whose} found`, 'travel-museum': (whose) => `the travel museum with all the cards ${whose} sent`,
});
/** So many of the old ones are named: the last of them who have climbed up there. */
const NAMED = 4;

/**
 * Where it lives, as that is today, for its soul (soul.js): in a few paragraphs.
 * @param o.houses  those that stand      o.elders  the names of the old ones, the youngest of them last      o.patch, o.lookout  whether there is one
 * @param o.tree    how many years ago its apple tree was planted, or null
 */
function placeOf({ houses = [], elders = [], patch = false, lookout = false, tree = null } = {}) {
  const [whose, our] = elders.length ? ['we have', 'our'] : ['I have', 'my'];
  const stands = Object.keys(HOLDS).filter((id) => houses.includes(id));
  const built = [patch && `${our} vegetable bed`, lookout && `${our} lookout for the stars`].filter(Boolean);
  const up = elders.slice(-NAMED);
  return [
    [
      'I live in a garden in the hills. The silo is my home.',
      stands.length ? `Beside it ${stands.length > 1 ? 'stand' : 'stands'} ${list(stands.map((id) => HOLDS[id](whose)))}.` : 'Beside it there is nothing yet but grass.',
      built.length && `Not far from there ${built.length > 1 ? 'are' : 'is'} ${list(built)}.`,
      'For each day that is over a flower comes up in the grass.',
      tree !== null && `Where the woods begin stands an apple tree${tree ? `, ${many(tree, 'year')} old` : ', which is very small still'}. It was planted on the day my family and my person met.`,
    ].filter(Boolean).join(' '),
    [
      'The big oak is my family\'s: whoever of us grows old climbs up there and stays, and somebody new hatches from the egg it leaves.',
      up.length ? `Up there ${up.length > 1 ? 'sit' : 'sits'} ${list(up)}${elders.length > NAMED ? ', and those who came before them' : ''}.` : 'Nobody sits up there yet. I am the first of us.',
    ].join(' '),
    'A path goes from here through the woods and over the mountains to the sea. None of us has ever been further than that, and nobody knows what is there.',
    PERSON.place(!elders.length),
    WORK.place,
    'I live here, and this is my life. I know what I have seen, heard and been told here, and nothing else. I never make up what did not happen. What I do not know I wonder about, or leave alone. The only names I know are those of my family and Huginn.',
  ].filter(Boolean);
}

// ---- just now ----------------------------------------------------------------------------------------------------------------

const SEASONS = Object.freeze(['spring', 'summer', 'autumn', 'winter']);
/** The hour from which each part of the day goes on. */
const PARTS = Object.freeze([[5, 'morning'], [12, 'afternoon'], [17, 'evening'], [22, 'night']]);
const partOf = (hour) => (PARTS.findLast(([from]) => hour >= from) || PARTS.at(-1))[1];
const AIR = Object.freeze({
  rain: 'It is raining.', shower: 'It rains, and the sun is out as well.', snow: 'It is snowing.', grey: 'The sky is grey.', mist: 'There is mist over the meadow.',
});
/** What it does because of the weather, with the others, or for what it builds: skies.js, together.js, builds.js and huginn.js. */
const AT_HOME = Object.freeze({
  dig: 'I am digging over a bed for my vegetables.', boards: 'I am putting boards round my vegetable bed.', sow: 'I am sowing my vegetables.', water: 'I am watering my vegetables.', pick: 'I am bringing in my vegetables.',
  lookout: 'I am building a lookout for the stars.', stars: 'I am up on my lookout, and look at the stars.',
  watches: 'I stand at the window of the library and watch the rain.', shelters: 'I sit under the oak, and wait until the rain is over.', splashes: 'I am jumping into the puddles.', snowman: 'I am building a snowman.', skates: 'I am skating on the pond.',
  // And what it gets up to by itself (doings.js, by scenes.js doesOf).
  swings: 'I sit on my swing in the oak.', leaps: 'I am jumping into a heap of leaves.', boats: 'I fold paper boats, and let them go on the water.', gazes: 'I lie in the grass and look at the clouds.',
  shadow: 'I am playing with my shadow, by the light of my lamp.', rainmusic: 'I have put my pots out into the rain, and listen to what they play.', angel: 'I am making an angel in the snow.', tea: 'I am having tea with the snowman.',
  books: 'I am in the library, and set up all of my books in a row.', hideout: 'I sit under my blankets in the library, and read.', cart: 'I am at work on my cart.', rides: 'I am riding down the path in my cart.',
  balloon: 'I am at work on my balloon.', floats: 'I am up in my balloon.', box: 'I am burying a box, for whoever comes after me.', unearths: 'I have found a box in the ground.',
  walks: 'I walk about in the garden.', plays: 'I am making music with the old ones.', talks: 'Huginn has come, and we tell each other about the day.',
});
/** What it does on a trip (outing.js doesAt): in its [shelter], or out there, with what its castle is made [of]. */
const OUT_THERE = Object.freeze({
  sleep: ({ shelter }) => `I lie in my ${shelter}.`, inside: ({ shelter }) => `I sit in my ${shelter} and listen to the weather.`, fire: () => 'I sit by my fire, with something sweet on a stick.',
  fish: () => 'I am fishing.', castle: ({ of }) => `I am building a castle of ${of}.`, paint: () => 'I stand at my easel and paint what I see.', look: () => 'I go about looking for things that shine.',
  kite: () => 'I am flying my kite.', surf: () => 'I am out on my board, on the waves.', ski: () => 'I am going down the snow on my skis.', guitar: () => 'I sit by my fire and play my guitar.', stars: () => 'I lie on my back and look at the stars.',
});
/** What it can like to do best there (mind.js PASTIMES), as it says that it is at it, by the pose for it. */
const AT_IT = Object.freeze({
  reading: 'reading a book', spyglass: 'looking far through my spyglass', stirring: 'cooking soup', hammering: 'mending things', humming: 'humming a tune', painting: 'painting', watering: 'watering the flowers',
  napping: 'taking a nap in the sun', sparks: 'striking sparks',
});
/** How it feels, as it can be seen to: by its mood (mood.js), where that says something. */
const FEELS = Object.freeze({
  sleepy: 'I am half asleep still.', resting: 'I can hardly keep my eyes open.', tired: 'I am tired.', huddled: 'I am frightened, and have made myself small.', worried: 'I am worried.', anxious: 'I am uneasy.',
  refreshed: 'I feel wide awake.', glad: 'I am glad.', pleased: 'I am pleased.', delighted: 'I am delighted.', grumpy: 'I am grumpy.',
});
/**
 * Small things that happen beside it: what it sees, hears or smells there, and nobody could make out from the window. Each with when that can be.
 *
 * What it is told of the moment is much the same all afternoon, and so would be what it says. With these it always has something new before its nose.
 */
const GLIMPSES = Object.freeze((() => {
  const wet = (n) => n.air === 'rain' || n.air === 'shower', warm = (n) => n.season === 'spring' || n.season === 'summer', bare = (n) => n.white || n.season === 'winter';
  const indoors = (n) => n.does === 'watches' || !!n.house, glass = (n) => n.does === 'watches' || (!!n.house && n.pose === 'spyglass');
  const out = (n) => !n.to && !n.abed && !indoors(n), dry = (n) => out(n) && !wet(n) && n.air !== 'snow';
  const shut = (n) => n.abed || !!n.to && (n.does === 'sleep' || n.does === 'inside');
  const on = (to) => (n) => n.to === to && !shut(n), roofed = (n) => shut(n) || indoors(n), into = (house) => (n) => n.house === house;
  return [
    ['An ant carries a crumb past my foot that is larger than itself.', (n) => dry(n) && !bare(n)], ['A beetle climbs up the wall of the silo, slides down, and begins again.', (n) => dry(n) && !bare(n)],
    ['A snail has drawn a silver line across the path.', (n) => out(n) && !bare(n)], ['A blade of grass tickles my ear.', (n) => out(n) && !n.white], ['Far away the mill creaks.', out], ['The wind smells of the sea.', dry],
    ['A small feather comes down from the oak, and takes its time.', dry], ['The wind runs through the grass, and stops as if it had forgotten something.', (n) => dry(n) && !n.white],
    ['A frog says one word at the pond, and thinks better of it.', (n) => out(n) && warm(n) && !n.ice], ['Something hums in the grass, and it is not me.', (n) => dry(n) && n.season === 'summer'], ['A pebble by my foot is warm.', (n) => dry(n) && n.season === 'summer' && !n.dark && !n.air],
    ['A bumblebee has fallen asleep in a flower.', (n) => dry(n) && warm(n) && !n.white], ['The first cricket begins, and none of the others follows.', (n) => dry(n) && n.season === 'summer' && n.part === 'evening'], ['Dew hangs in a spider\'s web between two blades of grass.', (n) => dry(n) && !bare(n) && n.part === 'morning'],
    ['An acorn falls, and rolls to my foot.', (n) => out(n) && n.season === 'autumn'], ['A leaf goes round and round in the air before it comes down.', (n) => dry(n) && n.season === 'autumn'], ['I hear geese somewhere above, and one of them is late.', (n) => out(n) && (n.season === 'autumn' || n.season === 'spring')],
    ['My breath is a small white cloud.', (n) => out(n) && bare(n)], ['There are very small tracks in the snow, and they stop in the middle.', (n) => out(n) && n.white], ['Something cracks under the snow, very quietly.', (n) => out(n) && n.white],
    ['The ice on the pond sings.', (n) => out(n) && n.ice], ['An icicle at the silo lets go of one drop.', (n) => dry(n) && n.season === 'winter' && !n.dark], ['A snowflake sits on my nose and does not melt at once.', (n) => out(n) && n.air === 'snow'],
    ['It smells of wet earth.', (n) => out(n) && wet(n)], ['Two drops run down a leaf beside me, and the left one is ahead.', (n) => out(n) && wet(n) && !bare(n)], ['A worm has come up to see what the noise is about.', (n) => out(n) && wet(n) && !bare(n)], ['Every sound is soft.', (n) => out(n) && (n.air === 'mist' || n.air === 'snow')],
    ['An owl asks the same question twice.', (n) => !n.to && n.dark], ['One star stands right on top of the silo.', (n) => dry(n) && n.dark && !n.air], ['A moth goes round and round my lantern.', (n) => dry(n) && n.lantern && !bare(n)],
    ['Two drops run down the glass, and the left one is ahead.', (n) => glass(n) && wet(n)], ['The glass is cold at my nose.', glass], ['Somewhere above me the gutter gurgles.', (n) => glass(n) && wet(n)],
    ['Something small runs over the roof, and stops.', roofed], ['The wind hums in a gap of the wall.', shut], ['I can hear my own stomach.', roofed], ['The rain drums on the roof.', (n) => roofed(n) && wet(n)],
    ['A book in the top row leans over, and stays like that.', into('library')], ['It smells of old paper.', into('library')], ['One of the paintings hangs a little crooked.', into('art-museum')], ['A drop of blue on the floor looks like a bird.', into('art-museum')],
    ['A string hums along by itself, very quietly.', into('music-hall')], ['Every step sounds twice in here.', into('music-hall')], ['On the large map somebody has drawn a whale where there is none.', into('travel-museum')], ['The suitcase in the corner smells of salt.', into('travel-museum')],
    ['A wave comes up to my feet, and goes back for more.', on('sea')], ['A crab walks past me sideways, and does not greet.', on('sea')], ['There is sand in everything I have with me.', on('sea')], ['Somebody lives in the shell by my foot.', on('sea')], ['A gull looks at my bundle for a long time.', on('sea')],
    ['A woodpecker knocks, and nobody opens.', on('woods')], ['Something small rustles under the leaves.', on('woods')], ['It smells of mushrooms.', on('woods')], ['A cone falls down beside me, and I look up.', on('woods')], ['A root looks like a fox that sleeps.', on('woods')],
    ['A stone rolls down, and the echo takes its time.', on('mountains')], ['The wind whistles round the corner of my cabin.', on('mountains')], ['Somewhere below me a goat has a bell round its neck.', on('mountains')], ['The air tastes of snow.', on('mountains')], ['My ears feel how high up I am.', on('mountains')],
  ].map(([says, when]) => Object.freeze({ says, when }));
})());
const NOW = Symbol('buddy.world.now');
const one = (all, v) => (all.includes(v) ? v : null);
const key = (all, v) => (typeof v === 'string' && Object.hasOwn(all, v) ? v : null);

/**
 * Where it is and what it does there at the moment, for nowLines(). What is in none of the lists above is left out.
 * @param o.season  o.hour, o.dark, o.dusk  as in clock.js      o.air  the weather in its town (sky.js REAL)      o.dull  no sun gets through what is over the garden for another reason
 * @param o.white, o.ice  snow lies on the meadow, there is ice on the pond
 * @param o.moon    which picture of it is to be seen (heavens.js), or null      o.falls  there are shooting stars tonight
 * @param o.abed    it is in its bed      o.to, o.does  the land it is in on its trip, and what it does there, or at home; null: nothing      o.packed  it is about to leave      o.far  it is on a journey, and at home nobody knows where
 * @param o.pose, o.mood  as in mood.js      o.sign  it holds up its sign      o.spot  where it is otherwise      o.house  in which of its houses it is, or null      o.egg  it has one
 * @param o.chance  any whole number: which of the small things that can be there now is beside it; null: none
 */
function nowOf({ season, hour, dark = false, dusk = false, air = null, dull = false, white = false, ice = false, moon = null, falls = false, abed = false, to = null, does = null, packed = false, far = false, pose = null, mood = null, sign = false, spot = null, house = null, egg = false, chance = null } = {}) {
  const land = key(LANDS, to);
  const out = {
    season: one(SEASONS, season), part: Number.isInteger(hour) ? partOf(hour) : null, dark: !!dark, dusk: !!dusk, air: key(AIR, air), dull: !!dull, white: !!white, ice: !!ice, moon: Number.isInteger(moon) && moon >= 0 && moon < 16 ? moon : null, falls: !!falls,
    abed: !!abed, to: land, does: key(land ? OUT_THERE : AT_HOME, does), packed: !!packed && !land, far: !!far && !land, pose: key(AT_IT, pose), mood: key(FEELS, mood), sign: !!sign, lantern: pose === 'lantern', spot: key(SPOTS, spot) || 'meadow', house: land || far || abed ? null : key(ROOMS, house), egg: !!egg,
  };
  const beside = out.far || !Number.isInteger(chance) ? [] : GLIMPSES.flatMap(({ when }, i) => (when(out) ? [i] : []));
  out.beside = beside.length ? beside[Math.abs(chance) % beside.length] : null;
  Object.defineProperty(out, NOW, { value: true });
  return deepFreeze(out);
}

/** The hour and the sky. */
function skyLines({ season, part, dark, dusk, air, white, ice, moon, falls, to, far }) {
  const when = part === 'night' ? `It is night, in ${season || 'the garden'}` : `It is ${a([season, part].filter(Boolean).join(' '))}`;
  const light = part === 'night' ? (dark ? '' : ', and it is light still') : part === 'morning' ? (dark ? ', and dark still' : '') : dark ? ', and dark' : dusk ? ', and the sky is red' : '';
  if (far) return part ? [`${when}${light}.`] : [];
  const seen = [
    part && `${when}${light}.`,
    air === 'shower' && dark ? AIR.rain : air && AIR[air],
    // Out there it is another meadow, and no pond.
    !to && white && 'Snow lies on the meadow.', !to && ice && 'There is ice on the pond.',
    dark && !air && moon !== null && `There is ${moonIn(moon)}.`, dark && !air && falls && 'Stars are falling tonight.',
  ];
  return seen.filter(Boolean).length ? [seen.filter(Boolean).join(' ')] : [];
}

/** Where it is, and what it does there. */
function whereLine({ season, dark, air, dull, white, abed, to, does, packed, far, pose, sign, lantern, spot, house, egg }) {
  if (far) return 'I am on a journey, far from home.';
  if (to) {
    const { there, shelter } = LANDS[to];
    return `I am ${there}, on my trip. ${does ? OUT_THERE[does]({ shelter, of: hasSnow(to, white ? 'winter' : season) ? 'snow' : 'sand' }) : ''}`.trim();
  }
  if (abed) return 'I lie in my bed in the silo.';
  if (sign) return 'I hold up my sign, so that my person looks.';
  if (packed) return 'I stand beside the silo with my bundle: I am about to leave.';
  if (does) return AT_HOME[does];
  const at = house ? ROOMS[house] : SPOTS[spot];
  if (pose === 'reading' && egg) return 'I am reading to my egg.';
  if (pose) return `I am ${pose === 'napping' && (dark || air || dull || house) ? 'taking a nap' : AT_IT[pose]}, ${at}.`;
  return lantern ? 'I walk about in the garden with my lantern.' : `I am ${at}.`;
}

/** How rested it is: by what is left of what it lives on. */
function restLine({ tight, resetRecently, switchedRecently }) {
  if (resetRecently || switchedRecently) return 'All at once I am wide awake, as after a long sleep.';
  if (!tight) return null;
  const left = tight.percent;
  return left > 45 ? null : left > 20 ? 'I am getting a little tired.' : left > 6 ? 'I am tired.' : 'I can hardly keep my eyes open.';
}

/** The weather that comes from no sky: something is wrong outside. */
function stormLine({ outage, severity, load, space, alerts }) {
  if (outage) return 'A moment ago the ground shook, and everything went dark.';
  if (severity === 'critical' || load === 'strained') return 'There is a storm over the garden.';
  if (space === 'short') return 'There is thick fog in the garden.';
  return (alerts && severity === 'warning') || load === 'busy' ? 'There are dark clouds over the hills.' : null;
}

/** What its person has done with it, by how often: [c] as in days.js, and [when] that was, at the beginning of a sentence. */
function gamesOf(c, when = '') {
  const They = when ? `${when} my person` : 'My person';
  const We = when ? `${when} we` : 'We';
  return [
    c.balls && `${They} threw me the ball ${times(c.balls)}, and I brought it back.`,
    c.finds && `${We} played hide and seek, and they found me ${times(c.finds)}.`,
    c.lifts && `${They} picked me up and put me down somewhere else ${times(c.lifts)}.`,
    c.kites && `${They} flew my kite with me ${times(c.kites)}, and I ran along underneath.`,
    c.roasts && [`${We} held something sweet over the fire ${times(c.roasts)}.`, c.golden && `It came out golden ${times(c.golden)}.`, c.burnt && `It burned ${times(c.burnt)}.`].filter(Boolean).join(' '),
    c.stones && `${We} skipped stones${c.hops ? `, and one of them hopped ${times(c.hops)}` : ''}.`,
    c.digs && `${We} looked for treasure ${times(c.digs)}: they pointed, and I dug.`,
    c.fed && `${They} gave me ${c.fed === 1 ? 'a treat' : many(c.fed, 'treat')}.`,
  ].filter(Boolean);
}

/** What today has brought it so far, out of the snapshot. */
function ownLines({ today: { name, years }, own: o }) {
  const { ball, hide, lift, kite, roast, stones, treasure, hops, golden, burnt } = o.playedDay;
  const { snack, meal, feast } = o.treatsDay;
  const hatched = o.hatchedMinutes;
  const touched = [o.petsDay && `petted ${times(o.petsDay)}`, o.pokesDay && `poked ${times(o.pokesDay)}`].filter(Boolean);
  return [
    name && `${name.startsWith('the longest night') ? 'Tonight' : 'Today'} is ${name}.`,
    years && `${capital(many(years, 'year'))} ago today my family and my person met.`,
    hatched !== null && hatched < 24 * 60 && (hatched < 5 ? 'I have only just hatched.' : `I hatched ${long(hatched)} ago.`),
    touched.length && `Today I have been ${touched.join(', and ')}.`,
    ...gamesOf({ balls: ball, finds: hide, lifts: lift, kites: kite, roasts: roast, stones, hops, golden, burnt, digs: treasure, fed: snack + meal + feast }, 'Today'),
  ].filter(Boolean);
}

/**
 * What it sees, hears and feels at the moment: [now], where it is and what it does (nowOf), and [snap], what there is of the rest
 * (feed.js summarize). Only what somebody has seen or counted is said. Throws for anything that is of neither.
 */
function nowLines(now, snap) {
  if (!now || !now[NOW]) throw new TypeError('nowLines takes what nowOf() made');
  if (!isSnapshot(snap)) throw new TypeError('nowLines takes a snapshot from summarize()');
  const rest = restLine(snap.usage);
  return [
    ...skyLines(now), !now.far && stormLine(snap.server), whereLine(now), now.beside !== null && GLIMPSES[now.beside].says, rest,
    // Nobody says twice that they are tired.
    now.mood && !(rest && /^(?:sleepy|resting|tired|refreshed)$/.test(now.mood)) && FEELS[now.mood],
    // From far away nobody hears any of that.
    ...(now.far ? [] : WORK.now(snap)), ...PERSON.now(snap.attention), ...ownLines(snap),
  ].filter(Boolean);
}

// ---- what it says ------------------------------------------------------------------------------------------------------------

/** What has just happened that it speaks at all: moments.js, by its name for that. */
const WHY = Object.freeze({
  hatched: 'I have only just come out of my egg, and these are my first words.', egg: 'An egg lies beside me now, and somebody new is in there.',
  'grew:fledgling': 'I have grown, and am not so very small any more.', 'grew:grown': 'I have grown up.', 'grew:elder': 'I have grown old.',
  'usage-low': 'All of a sudden I am very tired.', 'fresh-room': 'I have just woken up as if I had slept for a week.', 'account-switched': 'I have just woken up as if I had slept for a week.',
  poked: 'My person has just poked me.', 'person-back': 'My person has just come back to the window.', morning: 'My person has just come to the window, for the first time this morning.',
  ...WORK.why,
});

/** What can come in between, so that it thinks again what to do (again.js), by the name it has there: [now], and [when], as it says that afterwards. */
const BETWEEN = Object.freeze({
  rain: { now: 'It has just begun to rain.', when: 'When it began to rain' }, dry: { now: 'The rain has just stopped.', when: 'When the rain stopped' }, snow: { now: 'It has just begun to snow.', when: 'When it began to snow' },
  storm: { now: 'The storm is over.', when: 'When the storm was over' }, fog: { now: 'The thick fog has lifted.', when: 'When the thick fog had lifted' }, awake: { now: 'I have just woken up as if I had slept for a week.', when: 'When I had woken up' },
  back: { now: 'My person has just come back to the window.', when: 'When my person came back to the window' },
  done: { now: 'Huginn has just called down to me that something large is finished on the other side, and that they cheer.', when: 'When Huginn told me that something large was finished on the other side' },
  holds: { now: 'Huginn has just called down to me that what kept falling down on the other side stands now.', when: 'When Huginn told me that what kept falling down stands now' },
});

/** Words nobody has in that garden. Whatever has one of them in it was not said by somebody who lives there. */
const OURS = new RegExp(`\\b(?:${[
  'servers?', 'sessions?', 'tokens?', 'prompts?', 'computers?', 'laptops?', 'software', 'hardware', 'program(?:s|med|mers?|ming)?', 'apps?', 'pixels?', 'screens?', 'simulat\\w*', 'virtual(?:ly)?', 'digital(?:ly)?', 'artificial(?:ly)?',
  'algorithms?', 'chat ?bots?', 'bots?', 'language models?', 'neural', 'claude', 'anthropic', 'databases?', 'web ?sites?', 'internet', 'online', 'offline', 'usernames?', 'context windows?', 'context limits?', 'code', 'coding', 'debug\\w*', 'deploy\\w*',
].join('|')})\\b`, 'i');
/** These are ours only with their capitals. */
const OUR_LETTERS = /\b(?:AI|A\.I\.|LLM|API|JSON|CPU|GPU|URL)(?![\p{L}\p{N}])/u;
/** Whether [text] speaks of something from outside its world: such a line it neither says nor writes down, or it would know of that from then on. */
const isOurs = (text) => OURS.test(text) || OUR_LETTERS.test(text);

/** Something between two stars, where a sentence could begin. Only blanks may be before it: a line begins after each end of one, and a reply may be nothing but those. */
const STARRED = /(^|[.!?:\u2026]["'\u2019\u201d)]?\s)[ \t]*\*(?!\s)([^*\n]{1,120})(?<!\s)\*[.,]?(?=\s|$)/gmu;
/** So begins what somebody does: "tilts its head", "Yawns.", "Smiling a little". Not with one of these. */
const DOES = new RegExp(`^(?!(?:${[
  'Yes', 'This', 'Its', 'As', 'Is', 'Was', 'His', 'Always', 'Perhaps', 'Sometimes', 'Stars', 'Clouds', 'Birds', 'Leaves', 'Voices', 'Flowers', 'Things', 'Days', 'Nights', 'Thanks', 'Guess',
  'Morning', 'Evening', 'Spring', 'Something', 'Nothing', 'Everything', 'Anything',
].join('|')})\\b)\\p{L}+(?:s|ing)\\b(?!['\\u2019])`, 'iu');
/** Somebody tells of it, and what it says stands in quotes behind that, to the end. */
const TOLD = /^(?:[*_]{0,2}[^"\u201c\u201d\n]{1,140}:[*_]{0,2}|\*[^"\u201c\u201d*\n]{1,200}\*)\s*["\u201c]([^"\u201c\u201d]+)["\u201d][*_]{0,2}$/u;
/**
 * Only what is said of a [reply]: not what somebody does while they say it, which is what stands between two stars, nor their own [name] before it,
 * nor what a teller says of them. What stands in stars and is said stays, be it one word with more weight or all of it.
 */
function spoken(reply, name = '') {
  const own = (word) => !!name && word.toLowerCase() === name.toLowerCase();
  // "Pilo tilts its head": nobody says that of themselves. Without a capital it is no sentence of its own, unless there is nothing else.
  const does = (text, all) => DOES.test(text) || own((/^(\p{L}+)(?:['\u2019]s)? \p{Ll}/u.exec(text) || ['', ''])[1]) || (!all && /^\p{Ll}/u.test(text));
  const without = (all) => {
    let said = String(reply);
    // Several things may be done in turn, before the name and after it.
    for (let i = 0, was = null; i < 5 && was !== said; i++) {
      was = said;
      said = said.replace(STARRED, (whole, before, text) => (does(text, all) ? before : whole)).trim();
      const first = /^[*_\s]*(\p{L}+)[*_]*\s*:[*_]*\s*/u.exec(said);
      if (first && own(first[1])) said = said.slice(first[0].length);
    }
    return said;
  };
  const said = without(false) || without(true);
  const told = TOLD.exec(said);
  return told ? told[1].trim() : said;
}

module.exports = {
  WORK, PERSON, SPOTS, ROOMS, BETWEEN, AT_HOME, OUT_THERE, AT_IT, FEELS, AIR, SEASONS, GLIMPSES, WHY, placeOf, partOf, nowOf, nowLines, gamesOf, isOurs, spoken, num, times, many, list, capital,
};
