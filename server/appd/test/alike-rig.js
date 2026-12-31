'use strict';
// What the tests of two questions that look alike share (routes-alike*.test.js): a helper's question as a window draws it that has no room for its place in
// the line, the requests of helpers that nobody answered in time, and an app that looks and answers. `rigOf()`: the rig (asks-rig.js). Not a test file.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const permhook = require('../lib/permhook');

const YES = ['Yes', 'Yes, and always allow access to /srv/x from this project', 'No'];
const command = 'mkdir plums';
/** The rows over the answers of a dialog in fixtures/prompts/asks-2.1.355. */
const drawn = (file) => {
  const all = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'asks-2.1.355', file), 'utf8').replace(/\u001b\[[0-9;]*m/g, '').split('\n').map((l) => l.trimEnd());
  return all.slice(all.findLastIndex((l) => /^─{20}/.test(l)), all.findIndex((l) => /^ ❯ 1\. Yes/.test(l)));
};
const rows = drawn('bash-helper-1-of-2-46.txt');

function alikeRig(rigOf) {
  const it = {};
  it.atWork = (s) => rigOf().until('it is seen at work', async () => ((await rigOf().api('/v1/sessions')).body.sessions || []).some((x) => x.name === s.name && x.state === 'running'));
  it.screen = async (s, query = '') => (await rigOf().api(`/v1/sessions/${s.name}/screen${query}`)).body;
  it.comes = (s, what = 'its question') => rigOf().until(what, async () => (await it.screen(s)).prompt);
  it.next = (s, before, what = 'the next one') => rigOf().until(what, async () => { const { prompt } = await it.screen(s); return prompt && prompt.fingerprint !== before && prompt; });
  it.answer = async (s, fingerprint, option) => {
    const r = await rigOf().post(`/v1/sessions/${s.name}/answer`, { option, fingerprint });
    return [r.status, r.body.reason || r.body.via || null];
  };
  it.stateOf = async (s, query = '') => ((await rigOf().api(`/v1/sessions${query}`)).body.sessions || []).find((x) => x.name === s.name) || {};
  let n = 0;
  /** The request of a helper that nobody answered in time: Claude Code asks for it in the session itself. What ends it is its command, once that has run. */
  it.handBack = (s, tool = 'Bash', input = { command }, ago = 0) => {
    const { state } = rigOf();
    const id = `${Date.now()}${String(n++).padStart(6, '0')}-1`;
    fs.mkdirSync(path.join(state, '.perm', s.name), { recursive: true });
    permhook.keepHandedBack(state, s.name, { v: 1, id, tool, input, sessionId: s.sid, ts: Date.now() - 20_000, agentId: id, agentType: 'general-purpose' }, Date.now() - ago + n);
    assert.ok(permhook.handedBack(state, s.name).some((r) => r.id === id));
    return { ends: () => permhook.drop(state, s.name, id) };
  };
  return it;
}

module.exports = { alikeRig, drawn, rows, YES, command };
