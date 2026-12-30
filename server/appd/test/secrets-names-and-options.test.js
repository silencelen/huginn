'use strict';
// lib/secrets.js: names that end otherwise, options that only one program means so, and what is piped into a password. And what looks
// alike and is none.

const test = require('node:test');
const assert = require('node:assert/strict');
const { hideSecrets, HIDDEN: X } = require('../lib/secrets');
const { notice } = require('../lib/askwords');

const P = 'correct-horse';
// Put together here, so that no file has one that looks real.
const KEY = 'aB3'.repeat(11), HEX = '9f86d081'.repeat(4);

test('the value goes, and what it belongs to stays', () => {
  const said = [
    `SECRET_KEY=${P} make`, `DJANGO_SECRET_KEY='${P}' make`, `export STRIPE_SECRET_KEY=${P}`, `ENCRYPTION_KEY="${P}" node a.js`, `SECRET_KEY_BASE=${P} rails s`,
    `tool --secret-key ${P} --all`, `tool --encryption-key=${P}`, `curl -d '{"secret_key": "${P}"}' x`, `up --auth-key ${P}`,
    `VAULT_SECRET_ID=${KEY} vault login`, `APP_KEY=${KEY} make`, `session_key=${HEX}`, `license_key: ${KEY}`, `COOKIE_SECRET_CURRENT=${KEY}`,
    `mysql -uroot -p${P} shop -e "drop table a"`, `mysql -u root -p'${P}' shop`, `mysqldump -h db -p${P} shop > /srv/a.sql`, `mariadb-dump -p${P} shop`,
    `docker login -u alex -p ${P} example.net`, `sudo podman login -p "${P}" example.net`, `az login -u alex -p ${P}`,
    `redis-cli -h db -a ${P} flushall`, `redis-cli --pass ${P} keys a`,
    `echo ${P} | sudo -S rm -rf /srv/a`, `echo '${P}' | sudo -S -p '' rm -rf /srv/a`, `echo -n "${P}"|sudo -u alex -kS id`, `printf '%s\\n' ${P} | sudo --stdin id`,
    `echo ${P} | docker login -u alex --password-stdin example.net`, `echo "${P}" | tool registry login --password-stdin`,
    `Password: ${P}`, `user: alex\npassword: ${P}\nhost: a`, `Use this. Password: "${P}"`, 'Password: hunter',
  ];
  for (const text of said) {
    const want = [P, KEY, HEX, 'hunter'].reduce((t, v) => t.replaceAll(v, X), text);
    assert.equal(hideSecrets(text), want);
    assert.equal(hideSecrets(want), want, 'twice is once');
  }
  assert.equal(hideSecrets('Password: Xy12ab34 is for the old one'), `Password: ${X} is for the old one`);
});

test('what only looks alike stays as it is', () => {
  const harmless = [
    'psql -c "select a from b order by sort_key=name"', 'psql -c "update a set b=1 where primary_key=id"', 'foreign_key=user_id', `cache_key=${HEX} make`, `public_key=${KEY}`,
    'cache_key=user-1234-profile-v2', 's3_key=backups/2026/12/29/database', 'secret_name=db-login', 'aws secretsmanager get-secret-value --secret-id prod-db-2026', 'kubectl get secret db -o yaml',
    'mysql -u root -p shop', 'mysql -h db -P 3306 shop', 'mysqldump --port=3306 --protocol=tcp shop', 'mkdir -p src && mysql shop',
    'docker run -p 8080:80 login', 'docker login example.net', 'docker login -p --all', 'ssh -p 2222 alex@login.example.net', 'cp -a a b', 'redis-cli -n 2 keys user', 'grep -a redis-cli b',
    'echo done | sudo tee a', 'echo reboot | sudo -s', 'echo reboot | sudo bash -S', 'echo files | sudo xargs -S 5 rm', 'echo y | apt install a', 'echo --password-stdin | cat',
    'Password: required', 'password: optional', 'git commit -m "password: a new page"', 'git commit -m "password: non-empty is checked"', 'Passwords: see the file',
  ];
  assert.ok(harmless.length >= 20);
  for (const t of harmless) assert.equal(hideSecrets(t), t);
});

test('nothing that a command does is hidden with it', () => {
  for (const bad of ['rm -rf ~', 'rm -rf /srv']) {
    for (const cmd of [
      `mysql -p$(${bad}) shop`, `mysql -px;${bad}`, `mysql -p"x"&&${bad}`, `docker login -p \`${bad}\``, `docker login -p x|${bad}`, `redis-cli -a x\n${bad}`, `redis-cli -a "$(${bad})"`,
      `echo $(${bad}) | sudo -S id`, `echo x; ${bad} | sudo -S id`, `echo x | sudo -S ${bad}`, `echo '${bad}' | sudo -s`, `echo x | docker login --password-stdin; ${bad}`,
      `SECRET_KEY=$(${bad})`, `ENCRYPTION_KEY=x;${bad}`, `APP_KEY=${KEY}&&${bad}`, `Password: $(${bad})`, `Password: x\n${bad}`,
    ]) assert.ok(hideSecrets(cmd).includes(bad), `${cmd} -> ${hideSecrets(cmd)}`);
  }
  assert.equal(hideSecrets('echo rm | sudo -S sh -c "rm -rf /srv"'), `echo ${X} | sudo -S sh -c "rm -rf /srv"`);
});

test('a command of megabytes takes no time', () => {
  for (const s of ['a_key', 'secret-', 'secret_a=', 'a_key=', 'password: ', 'password: a ', 'mysql ', 'mysql -p', 'docker login ', 'redis-cli -a ', 'echo a | ', 'echo a | sudo -a ', 'echo a | sudo -u -u ', 'printf %s ', 'a', '-', 'a1']) {
    const from = process.hrtime.bigint();
    hideSecrets(s.repeat(Math.ceil(1_000_000 / s.length)));
    const ms = Number(process.hrtime.bigint() - from) / 1e6;
    assert.ok(ms < 4000, `${JSON.stringify(s)}: ${Math.round(ms)} ms`);
  }
});

test('the notice says that something is hidden, and the card in the app has all of it', () => {
  const q = { kind: 'permission', toolName: 'Bash', input: { command: `mysql -p${P} shop` }, agentId: null };
  assert.deepEqual(notice(q), { text: `Wants to run a command\n$ mysql -p${X} shop\nA password or key is hidden here. Open it to answer.`, whole: false });
  assert.equal(q.input.command, `mysql -p${P} shop`);
});
