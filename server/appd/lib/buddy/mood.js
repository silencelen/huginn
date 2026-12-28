'use strict';
// How the buddy feels and what it is doing, from its feed, its genes and the clock.
//
// Pure and total: every input combination gives exactly one pose and one mood.
// The rules are an ordered list, most urgent first, so a buddy that is out of
// usage room sleeps even with a prompt waiting (nothing can answer it anyway),
// and a waiting prompt beats being busy (the person is what is needed).
//
// What it does of its own goes before what the sessions do: on many a server there is
// always one at work, and it would never be seen at anything else.
//
// Its likes and dislikes (from the genome) colour the result: a liked thing
// happening turns contentment into delight, a disliked one into grumpiness, and
// either makes the reaction stronger. Clients draw the pose; the mood is a word.

const { isSnapshot } = require('./feed');

const POP_OUT_MINUTES = 10;   // a prompt waiting this long makes it come out and wave
const LONELY_MINUTES = 240;   // hatched, petted, poked or played with at least this long ago, while the person is around
const PLAYED_MINUTES = 10;    // it is happy for so long after a game
const AROUND_MINUTES = 5;     // "around" = a client opened within this many minutes
const GLAD_AFTER_MINUTES = 120;

/** No walk for the pleasure of it while something weighs on it, or somebody has to be told something. */
const STAYS_IN = ['waiting', 'worried', 'huddled', 'tired'];

const POSE_FOR_TOOL = { read: 'reading', edit: 'hammering', command: 'stirring', web: 'spyglass', agent: 'sparks' };
/** How it does some of the things it does at home. All else it does as one that has nothing to do. */
const POSE_FOR = Object.freeze({ builds: 'hammering', plays: 'humming', reads: 'reading', paints: 'painting', hums: 'humming', naps: 'napping', looks: 'spyglass' });
/** What it does on the go: it stays in no place for that. */
const GOES_ABOUT = ['look', 'walks'];
/** The weather in which something is wrong on the server: it wears a helmet for as long as that lasts. */
const TROUBLE = ['outage', 'storm', 'fog'];

/** Which of the likeable or dislikeable things are happening right now. */
function happening(snap, clock, weather) {
  const recent = (m) => m !== null && m <= 1;
  return {
    'mornings': clock.hour >= 6 && clock.hour < 10,
    'evenings': clock.hour >= 18 && clock.hour < 22,
    'clear-skies': snap.server.known && weather === 'clear',
    'storms': weather === 'storm',
    'green-tests': snap.work.greenRecently,
    'busy-days': snap.work.turnsDay >= 20,
    // A day is only quiet once it has been watched for a while.
    'quiet-days': snap.work.known && snap.work.turnsDay <= 2 && clock.hour >= 12 && (snap.watchedMinutes === null || snap.watchedMinutes >= 360),
    'feasts': snap.own.lastTreat === 'feast',
    'fresh-room': freshRoom(snap),
    'being-petted': recent(snap.own.lastPetMinutes),
    'new-sessions': snap.sessions.startedRecently,
    'red-streaks': snap.work.redStreak >= 2,
    'long-waits': snap.waiting.oldestMinutes >= POP_OUT_MINUTES,
    'compactions': snap.context.compactedRecently,
    'being-poked': recent(snap.own.lastPokeMinutes),
  };
}

/** Room it did not have a moment ago: a reset, or another account, unless that one is nearly spent too. */
const freshRoom = (snap) => !snap.usage.low && (snap.usage.resetRecently || snap.usage.switchedRecently);

function weatherOf(snap) {
  const s = snap.server;
  if (s.outage) return 'outage';
  if (s.severity === 'critical' || s.load === 'strained') return 'storm';
  if (s.space === 'short') return 'fog';
  if ((s.alerts > 0 && s.severity === 'warning') || s.load === 'busy') return 'cloudy';
  return 'clear';
}

/** The account has nothing left: it sleeps until there is something again, by day as well. */
const nothingLeft = (snap) => !!snap.usage.tight && snap.usage.tight.percent === 0;

/**
 * The ordered rules: the first that matches decides pose and mood. What the sessions do comes after all of them (moodOf).
 * @param o.away   it is on a journey
 * @param o.joy    its person is back after a long time, and nothing else matters for a while
 * @param o.risen  it has just got up
 */
function baseState(snap, clock, { away, joy, risen }) {
  if (away) return { pose: 'away', mood: 'travelling', reason: 'travelling' };
  if (joy) return { pose: 'glad', mood: 'glad', reason: 'back-at-last' };
  const pokedAwake = snap.own.lastPokeMinutes !== null && snap.own.lastPokeMinutes <= 2;
  if (nothingLeft(snap)) return { pose: 'asleep', mood: 'resting', reason: 'usage-empty' };
  if (clock.night && snap.waiting.count === 0 && !pokedAwake) return { pose: 'asleep', mood: 'sleeping', reason: 'night' };
  if (clock.night && pokedAwake) return { pose: 'idle', mood: 'sleepy', reason: 'poked-awake' };
  if (snap.server.outage) return { pose: 'huddled', mood: 'huddled', reason: 'outage' };
  if (snap.waiting.count > 0) return { pose: 'waiting', mood: 'waiting', reason: 'prompt-waiting' };
  if (snap.context.percent !== null && snap.context.percent >= 90) return { pose: 'worried', mood: 'worried', reason: 'context-full' };
  if (snap.context.compactedRecently) return { pose: 'worried', mood: 'worried', reason: 'compactions' };
  if (snap.work.failing) return { pose: 'worried', mood: 'anxious', reason: 'red-tests' };
  if (snap.work.mended) return { pose: 'glad', mood: 'glad', reason: 'green-tests' };
  if (risen) return { pose: 'stretching', mood: 'refreshed', reason: 'just-up' };
  // Also while there is work: that is what the rest of it goes to.
  if (snap.usage.low) return { pose: 'tired', mood: 'tired', reason: 'usage-low' };
  if (freshRoom(snap)) return { pose: 'stretching', mood: 'refreshed', reason: 'fresh-room' };
  if (snap.attention.backFromMinutes >= GLAD_AFTER_MINUTES) return { pose: 'glad', mood: 'glad', reason: 'person-back' };
  if (snap.own.lastPlayMinutes !== null && snap.own.lastPlayMinutes < PLAYED_MINUTES) return { pose: 'idle', mood: 'delighted', reason: 'played' };
  if (snap.work.turnsDay >= 20) return { pose: 'idle', mood: 'pleased', reason: 'well-fed' };
  return { pose: 'idle', mood: 'content', reason: 'calm' };
}

/** The poses with nothing in its paws, and those in which it holds nothing up. */
const FREE_HANDED = ['idle', 'worried', 'huddled', 'stretching', 'glad', 'tired'];
const SLEEPS = ['asleep', 'napping'];

/** What it does with the sessions while they are at work. */
const working = ({ work: { recentTool } }) => ({ pose: POSE_FOR_TOOL[recentTool] || 'hammering', mood: 'busy', reason: `working-${recentTool || 'turns'}` });

/**
 * @param snap    a snapshot from feed.summarize
 * @param genome  from genome.js (likes, dislike)
 * @param clock   from clock.clockFacts
 * @param o.egg   whether it has an egg, to which it reads when there is nothing else to do, and for its share of the time while there is
 * @param o.pastime    the pose of what it does in its free time, when it is at something now (mind.js poseAt, again.js poseOf), or null
 * @param o.keen   whether it gets up from a nap to play (nature.js isKeen)
 * @param o.away   whether it is on a journey
 * @param o.joy    whether its person has just come back after a long time
 * @param o.risen  whether it has just got up
 * @param o.greets  whether they have just come back after some hours: it is glad of that first, and goes on with what it does after it
 * @param o.does   what it does out on a trip of its own (outing.js doesAt), or at home for what it builds there (builds.js isAt) or plays, or
 *                 null: that is all it does while nothing keeps it from that, by the light of its fire or of the stars too
 * @returns {{ pose, mood, energy, weather, outfit, warns, zoomies, sign, popOut, wander, stroll,
 *             settled, keen, intensity, liked: string[], disliked: string[], reasons: string[], why }}
 *          `settled`: it is busy with something of its own, or reads to its egg, and stays at the place it likes best, or
 *          where it is on its trip. `keen`: it feels like playing. One that naps mostly does not. `why`: the one of the
 *          reasons its mood comes from
 */
function moodOf(snap, genome, clock, { egg = false, pastime = null, away = false, joy = false, risen = false, greets = false, does = null, keen = false } = {}) {
  if (!isSnapshot(snap)) throw new TypeError('moodOf takes a snapshot from feed.summarize()');
  const weather = weatherOf(snap);
  const around = snap.attention.lastOpenedMinutes !== null && snap.attention.lastOpenedMinutes <= AROUND_MINUTES;
  const base = baseState(snap, clock, { away, joy, risen });
  const free = !clock.night && (base.pose === 'idle' || (base.reason === 'person-back' && !greets));
  const { busy } = snap.work;
  const own = !free ? null : does ? POSE_FOR[does] || 'idle' : !clock.late ? (egg && (!busy || pastime) ? 'reading' : pastime) : null;
  if (own) base.pose = own;
  else if (free && busy) Object.assign(base, working(snap));
  // Up with its person in the dark.
  else if (free && clock.dark && base.pose === 'idle') base.pose = 'lantern';
  const now = happening(snap, clock, weather);
  const liked = genome.likes.filter((id) => now[id]);
  const disliked = now[genome.dislike] ? [genome.dislike] : [];

  let mood = base.mood;
  const reasons = [base.reason];
  if (disliked.length && ['content', 'pleased', 'busy'].includes(mood)) { mood = 'grumpy'; reasons.push(`disliked-${disliked[0]}`); }
  else if (liked.length && ['content', 'pleased'].includes(mood)) { mood = 'delighted'; reasons.push(`liked-${liked[0]}`); }

  const awake = base.pose !== 'asleep' && !away;
  // Out and about until it goes to bed.
  const out = awake && !clock.night;
  const popOut = out && base.pose === 'waiting' && snap.waiting.oldestMinutes >= POP_OUT_MINUTES;
  const untouched = (m) => m === null || m >= LONELY_MINUTES;
  // Whatever it is doing at the moment: its work comes and goes with every turn.
  // On its trip, and just before, it does not go looking for anybody.
  const why = reasons[reasons.length - 1];
  const lonely = out && !does && around && [snap.own.hatchedMinutes, snap.own.lastPetMinutes, snap.own.lastPokeMinutes, snap.own.lastPlayMinutes].every(untouched);
  if (lonely) reasons.push('lonely');

  // One that naps mostly does not feel like anything else.
  const up = base.pose !== 'napping' || keen;
  const helmet = !away && TROUBLE.includes(weather) && (awake || !clock.night);
  return {
    pose: base.pose,
    mood,
    energy: snap.usage.tight ? snap.usage.tight.percent : null,
    weather,
    // What it has on by itself. Not over its sleep at night: that is when backups are made.
    outfit: helmet ? 'helmet' : null,
    // And its sign that says what is wrong: it has put that up behind it while there is something else in its paws.
    warns: !helmet || SLEEPS.includes(base.pose) ? null : !own && FREE_HANDED.includes(base.pose) ? 'hand' : 'back',
    zoomies: !!(snap.model && snap.model.fast) && awake,
    sign: base.pose === 'waiting' ? snap.waiting.count : null,
    popOut,
    wander: popOut || (lonely && up),
    stroll: out && up && !STAYS_IN.includes(base.pose),
    settled: !!own && !GOES_ABOUT.includes(does),
    keen: up,
    intensity: Math.min(3, 1 + liked.length + disliked.length),
    liked,
    disliked,
    reasons,
    why,
  };
}

module.exports = { POP_OUT_MINUTES, LONELY_MINUTES, GLAD_AFTER_MINUTES, STAYS_IN, weatherOf, nothingLeft, moodOf };
