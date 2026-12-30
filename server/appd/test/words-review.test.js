'use strict';
// A review of the plain words: two sentences beside what the program does.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const cleanup = require('../lib/cleanup');
const { world, mkfile, age, DAY } = require('./cleanup-world');

const REPO = path.join(__dirname, '..', '..', '..');
const read = (p) => fs.readFileSync(path.join(REPO, p), 'utf8');

// "session" and "chat" are two things in the apps. A chat in the list keeps its conversation; that of one that is in no list any more
// goes with the ended sessions'. So the question on the storage page says what becomes of the chats.
test('the conversation of a chat that is in no list goes with the ended sessions\', and the storage page says what becomes of chats', async (t) => {
  const w = world('words'); t.after(() => w.cleanup && w.cleanup());
  const id = 'c0a80101-0000-4000-8000-00000000c4a7';
  // What `claude -p` leaves of a chat's run (entrypoint sdk-cli): a file like a session's, beside them.
  const f = path.join(w.home, '.claude', 'projects', '-srv-work', `${id}.jsonl`);
  mkfile(f, `${JSON.stringify({ type: 'user', entrypoint: 'sdk-cli', sessionId: id, message: { content: 'a chat' } })}\n`);
  age(f, 40);
  const res = await cleanup.transcripts(30, 'delete', w.ctx());
  assert.strictEqual(res.count, 1);
  assert.strictEqual(fs.existsSync(f), false, 'the chat\'s conversation is gone');
  const said = /"(Delete the conversations [^"]*)"/.exec(read('mobile/ui/src/commonMain/kotlin/com/silencelen/huginn/ui/ServerStorageView.kt'))[1];
  assert.match(said, /chat/i, `the question before it says: ${said}`);
});

// `huginn devices` with nothing on the list sends people to a switch; it has to carry the name the switch has.
test('the switch the terminal sends people to is one the desktop app has', () => {
  const tool = read('server/bin/huginn-devices');
  const said = /\\"([^"\\]+)\\" in the desktop app/.exec(tool)[1];
  const app = read('mobile/app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/ui/settings/ThisMachine.kt');
  assert.ok(app.includes(`title = "${said}"`), `the desktop app has no switch called "${said}"`);
});
