'use strict';
// install.sh copies the daemon's files to a server. A module it leaves out is a daemon
// that does not start, and no other test would see it, since they all run from the
// source tree. So its copying lines are run here, into a scratch folder.

const { test, after } = require('node:test');
const assert = require('node:assert');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const SRC = path.join(__dirname, '..');
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'install-files-'));
after(() => fs.rmSync(root, { recursive: true, force: true }));
const copy = (src, dest) => execFileSync('bash', ['-euo', 'pipefail', '-c', copyingLines()], { env: { PATH: process.env.PATH, SRC: src, DEST: dest } });

/** The part of install.sh between its first step and its second: files only, no service, no token. */
function copyingLines() {
  const all = fs.readFileSync(path.join(SRC, 'install.sh'), 'utf8');
  const from = all.indexOf('# 1. the daemon\'s files');
  const to = all.indexOf('# 2. the token');
  assert.ok(from > 0 && to > from, 'install.sh still has its first two steps where this test looks for them');
  const lines = all.slice(from, to);
  assert.doesNotMatch(lines, /systemctl|\/etc\/|\/usr\/|\brm\b/, 'copying is all they do');
  return lines;
}

test('an installed daemon has every module and data file it requires', () => {
  const dest = path.join(root, 'installed');
  copy(SRC, dest);
  const seen = new Set();
  const missing = [];
  // Every relative require, from the daemon and from the programs installed beside it.
  const follow = (file) => {
    if (seen.has(file)) return;
    seen.add(file);
    for (const [, to] of fs.readFileSync(file, 'utf8').matchAll(/require\(\s*'(\.{1,2}\/[^']+)'\s*\)/g)) {
      let found = null;
      try { found = require.resolve(path.resolve(path.dirname(file), to)); } catch { missing.push(`${path.relative(dest, file)} requires ${to}`); }
      if (found && found.endsWith('.js')) follow(found);
    }
  };
  follow(path.join(dest, 'huginn-appd.js'));
  for (const f of fs.readdirSync(path.join(dest, 'mcp'))) follow(path.join(dest, 'mcp', f));
  assert.deepStrictEqual(missing, []);
  assert.ok(seen.size > 50 && [...seen].every((f) => f.startsWith(fs.realpathSync(dest)) || f.startsWith(dest)), `${seen.size} files, all of them the installed ones`);

  const files = (top) => fs.readdirSync(path.join(top, 'lib'), { recursive: true }).filter((f) => /\.(js|json)$/.test(f)).sort();
  assert.deepStrictEqual(files(dest), files(SRC));
  for (const f of files(SRC)) assert.ok(fs.readFileSync(path.join(SRC, 'lib', f)).equals(fs.readFileSync(path.join(dest, 'lib', f))), f);
});

test('modules that are only linked into lib/ are installed too', () => {
  const src = path.join(root, 'source');
  const dest = path.join(root, 'from-links');
  for (const d of ['lib', 'mcp', 'hooks', 'elsewhere/more']) fs.mkdirSync(path.join(src, d), { recursive: true });
  for (const f of ['huginn-appd.js', 'install-hooks.js', 'mcp/a.js', 'hooks/a', 'elsewhere/one.js', 'elsewhere/more/two.json']) fs.writeFileSync(path.join(src, f), `// ${f}\n`);
  fs.symlinkSync('../elsewhere/one.js', path.join(src, 'lib', 'one.js'));
  fs.symlinkSync('../elsewhere/more', path.join(src, 'lib', 'more'));
  copy(src, dest);
  assert.strictEqual(fs.readFileSync(path.join(dest, 'lib', 'one.js'), 'utf8'), '// elsewhere/one.js\n');
  assert.strictEqual(fs.readFileSync(path.join(dest, 'lib', 'more', 'two.json'), 'utf8'), '// elsewhere/more/two.json\n');
  assert.ok(!fs.lstatSync(path.join(dest, 'lib', 'one.js')).isSymbolicLink(), 'as files of their own');
});
