'use strict';
// What is hidden in a notice, at its bounds: words that are said of a password, and texts that are too long to be looked through.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { hideSecrets, HIDDEN } = require('../lib/secrets');
const { notice, row } = require('../lib/askwords');

test('whether a password is on or off is no password', () => {
  for (const word of ['on', 'off', 'enabled', 'disabled', 'Disabled.']) assert.equal(hideSecrets(`password: ${word}`), `password: ${word}`);
  assert.equal(hideSecrets('password: offline'), `password: ${HIDDEN}`);
});

test('a password at any place around the bound does not go out, nor what stands behind it', () => {
  const secret = 'Tr0ub4dor';
  for (const [before, after] of [['PASSWORD=', ''], ['echo ', ' | sudo -S id'], ['echo ', ' | docker login --password-stdin'], ['Password: ', '\n'], ['https://alex:', '@example.net/x'], ['curl -u alex:', ' https://example.net']]) {
    for (const at of [0, 30_000, 59_000, 59_990, 60_000, 63_950, 63_980, 63_990, 63_995, 64_000, 64_010, 200_000]) {
      const text = `${'x '.repeat(at / 2)}${before}${secret}${after} ${'y '.repeat(40_000)}`;
      const out = hideSecrets(text);
      assert.ok(!out.includes('Tr0ub'), `${before} at ${at}: ${out.slice(-120)}`);
      assert.ok(out.endsWith('…') && out.length < 64_100, 'it says that there is more');
    }
  }
  const short = 'z '.repeat(32_000);
  assert.equal(hideSecrets(short), short, 'one that is not longer stays whole');
});

test('a command that is longer than what is looked at is answered in the app, wherever its password stands', () => {
  for (const command of [`echo ${'a '.repeat(400_000)}`, `ls\n${'\n'.repeat(40_000)}rm -rf /srv`, `${'a '.repeat(20_000)} PASSWORD=Tr0ub4dor`, `PASSWORD=Tr0ub4dor ${'a '.repeat(400_000)}`]) {
    const n = notice({ toolName: 'Bash', input: { command } });
    assert.deepEqual([n.whole, n.text.includes('Tr0ub'), /Open it/.test(n.text), n.text.length < 1000], [false, false, true, true], n.text.slice(0, 300));
    assert.ok(!row(command).includes('Tr0ub'));
  }
});

test('a text of a megabyte takes no time, whatever it is made of', () => {
  for (const part of ['a-', '-a', 'a_', 'secret_', 'x=', 'password ', '://a:', 'echo ', '"', ' -p']) {
    const text = part.repeat(1024 * 1024 / part.length);
    const at = process.cpuUsage(); hideSecrets(text); const { user } = process.cpuUsage(at);
    assert.ok(user < 1_000_000, `${part}: ${user / 1000} ms`);
  }
});
