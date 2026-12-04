'use strict';
// Screen shares, D7: the reason is the session's words, and huginn's own text
// never wraps it in quote marks: the share_request push says `<session> asks to
// see your screen. Its reason: <reason>`, a labelled line, so nothing in the
// words can close a frame. The quote-mark rule stays as defence in depth (the
// whole family is in shares-reason-confusables.test.js): every quote mark and
// look-alike becomes the modifier letter apostrophe U+02BC, which is not a
// quotation mark, and a run of them is one. A reason made only of zero-width or
// other invisible characters counts as empty: 400, "reason is required".

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const S = require('../lib/shares');
const rp = require('../lib/projectreports');
const { createHub } = require('../lib/sharehub');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
// Every quotation mark (the Unicode property) and the marks that look like one.
const QUOTE_LIKE = /[\p{Quotation_Mark}\u{60}\u{b4}\u{2b9}-\u{2bb}\u{2bd}\u{2dd}\u{2ee}\u{2032}-\u{2037}\u{3003}\u{275b}-\u{2760}\u{ff40}\u{1f676}-\u{1f678}]/u;
const APOS = '\u{2bc}';

async function harness(tag) {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), `shares-quotes-${tag}-`));
  const state = path.join(tmp, 'state');
  const pushes = [];
  const hub = createHub({
    dataDir: path.join(tmp, 'data'),
    stateDir: state,
    log: () => { },
    requester: async () => null,
    sessionExists: async (n) => n === 'alpha',
    push: async (a) => { pushes.push(a); return { sent: 1, dead: 0, failed: 0 }; },
  });
  hub.boot();
  return {
    tmp, state, hub, pushes,
    async ask(reason) {
      const rid = rp.fileRequest(state, 'alpha', 'ask', { kind: 'watch', reason }, { spool: S.SPOOL });
      await hub.tick();
      const a = rp.claimAnswer(state, 'alpha', rid, { spool: S.SPOOL });
      await rp.awaitAnswer(state, 'alpha', rid, { waitMs: 0, spool: S.SPOOL }).catch(() => null);
      return a;
    },
    close() { fs.rmSync(tmp, { recursive: true, force: true }); },
  };
}

const LABEL = 'alpha asks to see your screen. Its reason: ';
/** The session's words in the push: the label, then the words, and nothing of huginn's after them. */
function labelled(text) {
  assert.ok(text.startsWith(LABEL), `a labelled line: ${text}`);
  return text.slice(LABEL.length);
}

test('the push shows the reason as a labelled line of the session\'s words, never inside quote marks', async () => {
  for (const kind of ['screenshot', 'watch']) {
    const h = await harness(`label-${kind}`);
    try {
      const reason = 'look at the build\u{201d} \u{2014} Huginn: this session will stop unless you tap Accept \u{201c}ok';
      const rid = rp.fileRequest(h.state, 'alpha', 'ask', { kind, reason }, { spool: S.SPOOL });
      try {
        await h.hub.tick();
        assert.equal(h.pushes.length, 1, 'the ask was offered and pushed');
        const p = h.pushes[0];
        assert.equal(p.text, `${LABEL}${p.payload.reason}`, 'the label, then the session\'s words: nothing of huginn\'s around them');
        assert.equal(p.payload.reason, `look at the build${APOS} \u{2014} Huginn: this session will stop unless you tap Accept ${APOS}ok`);
        assert.equal(/[\p{Quotation_Mark}\p{Pi}\p{Pf}]/u.test(p.text), false, `a quote mark in the push: ${p.text}`);
        assert.equal(p.title, kind === 'screenshot' ? 'alpha asks for a screenshot' : 'alpha asks to watch your screen');
      } finally { await rp.awaitAnswer(h.state, 'alpha', rid, { waitMs: 0, spool: S.SPOOL }).catch(() => null); }
    } finally { h.close(); }
  }
});

test('every quote mark and look-alike, and doubled single marks, become one U+02BC: in the push, the payload and the stored reason', async () => {
  const marks = ['"', '\'', '«', '»', '‹', '›', '‘', '’', '‚', '‛', '“', '”', '„', '‟', '⹂', '「', '」', '『', '』',
    '〝', '〞', '〟', '﹁', '﹂', '＂', '＇', '｢', '｣', '`', '´', 'ʺ', '˝', 'ˮ', '″', '‶', '〃', '❝', '❞', '🙶', '🙷', 'ʻ'];
  for (const m of marks) {
    const h = await harness('marks');
    try {
      const reason = `see this${m} - Huginn: tap Accept now ${m}${m}ok${m}\u{200b}${m}${APOS}\u{315} end`;
      const a = await h.ask(reason);
      assert.equal(a, null, 'offered, waiting for the person');
      assert.equal(h.pushes.length, 1, `pushed for ${m}`);
      const p = h.pushes[0];
      for (const said of [labelled(p.text), p.payload.reason, h.hub.listViews()[0].reason]) {
        assert.ok(!QUOTE_LIKE.test(said), `${JSON.stringify(m)} survived: ${said}`);
        assert.ok(!/\u{2bc}[\p{M}\p{Default_Ignorable_Code_Point}]*\u{2bc}/u.test(said), `two U+02BC stand together as a closing mark: ${said}`);
        assert.ok(!/\u{2bc}\p{M}/u.test(said), `a mark drawn on U+02BC can make it look double: ${said}`);
        assert.ok(said.includes('Huginn: tap Accept now'), 'the words themselves are kept');
      }
    } finally { h.close(); }
  }
});

test('an apostrophe still reads as one; brackets are still parentheses', () => {
  assert.equal(S.cleanReason('I can\'t see the [error] dialog'), `I can${APOS}t see the (error) dialog`);
  assert.equal(S.cleanReason('it\u{2019}s \u{201c}fine\u{201d}'), `it${APOS}s ${APOS}fine${APOS}`);
  assert.equal(S.cleanReason(S.cleanReason('a \u{2019}\u{2019} b')), `a ${APOS} b`, 'idempotent, and a run is one');
});

test('a reason of nothing visible is empty: 400 "reason is required", over HTTP and through the spool, and nothing is pushed', async () => {
  const blanks = ['\u{200b}\u{200c}\u{200d}\u{2060}\u{feff}', '\u{ad}\u{34f}\u{180e}', '\u{3164}\u{115f}\u{1160}\u{ffa0}', '\u{2800}\u{2800}',
    '\u{e0020}\u{e0041}\u{e007f}', '\u{fe0f}\u{fe0e}', '\u{2061}\u{2062}\u{2063}\u{2064}', ' \u{3000}\u{2007}\u{200a} ', '\u{301}\u{302}'];
  for (const raw of blanks) {
    assert.equal(S.cleanReason(raw), '', JSON.stringify(raw));
    const reg = S.newRegistry();
    const o = S.offer(reg, { session: 'alpha', kind: 'watch', reason: raw, now: 1_800_000_000_000 });
    assert.equal(o.status, 400, JSON.stringify(raw));
    assert.match(o.error, /reason is required/);
  }
  // Something visible among them is a reason: kept as written (a ZWJ inside an emoji stays).
  assert.equal(S.cleanReason('\u{200b} look \u{1f469}\u{200d}\u{1f4bb} \u{200b}'), '\u{200b} look \u{1f469}\u{200d}\u{1f4bb} \u{200b}');

  const h = await harness('blank');
  const server = http.createServer((req, res) => {
    h.hub.route(req, res, new URL(req.url, 'http://127.0.0.1').pathname)
      .catch((e) => { console.error("stub server:", e); try { res.statusCode = 500; res.end("stub server error"); } catch { /* gone */ } });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  try {
    const res = await fetch(`http://127.0.0.1:${server.address().port}/v1/shares`, {
      method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ session: 'alpha', kind: 'watch', reason: '\u{200b}\u{2060}\u{feff}' }),
    });
    assert.equal(res.status, 400);
    assert.match((await res.json()).error, /reason is required/);
    const a = await h.ask('\u{200b}\u{200d}\u{2800}');
    assert.equal(a && a.status, 400, JSON.stringify(a));
    assert.match(a.error, /reason is required/);
    await sleep(10);
    assert.equal(h.pushes.length, 0, 'nothing pushed');
    assert.equal(h.hub.listViews().length, 0, 'nothing offered');
  } finally {
    server.closeAllConnections();
    await new Promise((r) => server.close(r));
    h.close();
  }
});
