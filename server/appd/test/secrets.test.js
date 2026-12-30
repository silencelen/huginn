'use strict';
// lib/secrets.js: a password or a key does not leave with a notice, and nothing else is hidden with it.

const test = require('node:test');
const assert = require('node:assert/strict');
const { hideSecrets, hideInNotice, HIDDEN: X } = require('../lib/secrets');
const { notice } = require('../lib/askwords');
const { telegramText } = require('../lib/alerts');

// Put together here, so that no file has one that looks real.
const key = (start, n = 36) => start + 'aB3'.repeat(20).slice(0, n);

// Put together too: scripts/test-no-token-argv.sh looks for that header on every command line there is.
const AUTH = ['Author', 'ization'].join(''), auth = AUTH.toLowerCase(), BEARER = ['Bea', 'rer'].join('');

test('the value goes, and what it belongs to stays', () => {
  const said = {
    [`curl -H "${AUTH}: ${BEARER} correct-horse" https://example.net/a`]: `curl -H "${AUTH}: ${BEARER} ${X}" https://example.net/a`,
    [`curl -H '${auth}: correct-horse' x`]: `curl -H '${auth}: ${X}' x`,
    'curl -H "X-Api-Key: correct-horse"': `curl -H "X-Api-Key: ${X}"`,
    'curl -s -u alex:correct-horse https://example.net': `curl -s -u alex:${X} https://example.net`,
    "curl --user 'alex:correct-horse' x": `curl --user 'alex:${X}' x`,
    'PGPASSWORD=correct-horse psql -c "drop table a"': `PGPASSWORD=${X} psql -c "drop table a"`,
    "export GITHUB_TOKEN='correct-horse'; make": `export GITHUB_TOKEN='${X}'; make`,
    'tool --password correct-horse --all': `tool --password ${X} --all`,
    'tool --db-password=correct-horse --all': `tool --db-password=${X} --all`,
    'curl "https://example.net/?token=correct-horse&all=1"': `curl "https://example.net/?token=${X}&all=1"`,
    'git clone https://alex:correct-horse@example.net/a': `git clone https://alex:${X}@example.net/a`,
    [`curl -d '{"password": "correct-horse"}'`]: `curl -d '{"password": "${X}"}'`,
    'sshpass -p correct-horse ssh example.net': `sshpass -p ${X} ssh example.net`,
  };
  for (const [text, want] of Object.entries(said)) {
    assert.equal(hideSecrets(text), want);
    assert.equal(hideSecrets(want), want, 'twice is once');
  }
  for (const k of [key('sk-ant-'), key('ghp_'), key('github_pat_'), key('glpat-'), key('xoxb-'), `AKIA${'A1'.repeat(8)}`, key('AIza'), `${key('eyJ', 20)}.${key('', 20)}.${key('', 20)}`, `123456789:AA${key('', 33)}`]) {
    const out = hideSecrets(`echo ${k} > a`);
    assert.ok(out.endsWith(`${X} > a`) && !out.includes('aB3aB3') && !out.includes('A1A1'), out);
  }
  assert.equal(hideSecrets(`-----BEGIN ${'PRIVATE'} KEY-----\n${key('', 40)}\n-----END`), `-----BEGIN ${'PRIVATE'} KEY-----${X}-----END`);
});

test('nothing that a command does is hidden, however it is put into a value', () => {
  for (const bad of ['rm -rf ~', 'rm -rf /srv']) {
    for (const cmd of [
      `PASSWORD=$(${bad})`, `PASSWORD=\`${bad}\``, `PASSWORD="$(${bad})"`, `PASSWORD=x;${bad}`, `TOKEN=x&&${bad}`, `TOKEN=x|${bad}`, `PASSWORD=x\n${bad}`,
      `echo 'a PASSWORD='; ${bad}; echo 'b'`, `--password "; ${bad} #"`, `echo "${AUTH}: ${BEARER} "; ${bad}`, `curl -u "a:"; ${bad}`, `curl -u a:$(${bad})`,
      `echo '"password": "'; ${bad}`, `echo sk-ant-aaaaaaaaaaaaaaaa;${bad}`, `-----BEGIN PRIVATE KEY-----;${bad}`, `echo TOKEN=x >${bad}`,
    ]) assert.ok(hideSecrets(cmd).includes(bad), `${cmd} -> ${hideSecrets(cmd)}`);
  }
});

test('what is touched is not hidden, and what is no secret is left alone', () => {
  for (const t of ['rm -rf TOKEN=/../../home/alex', 'tool --token-file /srv/token', 'tool --password ~/x', 'tool --password --force', 'cat password.txt token', 'PASSWORD=$PASS make', 'PWD=x', 'docker run -u root:root a',
    'rsync -u alex:backup .', 'git commit -m "password: a new page"', 'The token is in the file.', 'Authorization: $AUTH', 'https://example.net:8080/a@b', '', 'sk-', 'a sk-learn b', 'npm test']) assert.equal(hideSecrets(t), t);
  assert.equal(hideSecrets(null), null);
});

test('a command of megabytes takes no time', () => {
  for (const s of ['curl ', 'password', '--a', 'a-', 'token = ', 'eyJ', 'a:', 'https://a:', `${auth}: `, '-----BEGIN ', 'curl -u ']) {
    const from = process.hrtime.bigint();
    hideSecrets(s.repeat(Math.ceil(1_000_000 / s.length)));
    const ms = Number(process.hrtime.bigint() - from) / 1e6;
    assert.ok(ms < 4000, `${JSON.stringify(s)}: ${Math.round(ms)} ms`);
  }
});

test('a notice with something hidden is not answered there, and says why', () => {
  const n = notice({ kind: 'permission', toolName: 'Bash', input: { command: 'PGPASSWORD=correct-horse psql -c "drop table a"' }, agentId: null });
  assert.deepEqual(n, { text: `Wants to run a command\n$ PGPASSWORD=${X} psql -c "drop table a"\nA password or key is hidden here. Open it to answer.`, whole: false });
  // Cut before it is hidden, its first half would stand there.
  const far = notice({ kind: 'permission', toolName: 'Bash', input: { command: `echo ${'a'.repeat(150)} --password ${'correct-horse-'.repeat(20)}` }, agentId: null });
  assert.doesNotMatch(far.text, /correct/);
});

test('every way out: the answers, the title and Telegram', () => {
  const a = hideInNotice({ kind: 'x', title: 'TOKEN=correct', text: 'TOKEN=correct', question: 'TOKEN=correct', options: [{ number: 1, label: "Yes, and don't ask again for: TOKEN=correct make" }] });
  assert.doesNotMatch(JSON.stringify(a), /correct/);
  assert.equal(a.options[0].number, 1);
  assert.doesNotMatch(telegramText({ kind: 'session_attention', title: 'a', text: 'x', question: 'TOKEN=correct make', options: [{ number: 2, label: 'for TOKEN=correct' }] }), /correct/);
  assert.doesNotMatch(telegramText({ kind: 'chat_finished', title: 'a', text: 'Set TOKEN=correct there.' }), /correct/);
});
