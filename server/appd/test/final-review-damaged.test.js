'use strict';
// The final review: a chat whose record is damaged, by the released daemon and by this one, as the released apps see it.
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { rig, OLD, NEW } = require('./final-review-rig');

const ID = '11111111-1111-4111-8111-111111111111';
for (const [label, bin] of [['this one', NEW], ...(OLD ? [['the released one', OLD]] : [])]) {
  test(`a damaged chat: ${label}`, async (t) => {
    const r = rig(bin === NEW ? 'frdamn' : 'frdamo', {}, { bin });
    try {
      const d = path.join(r.tmp, 'data', 'chats', ID);
      fs.mkdirSync(d, { recursive: true });
      fs.writeFileSync(path.join(d, 'meta.json'), '{"id":"1111');
      await r.start();
      const list = await r.api('/v1/chats');
      const one = await r.api(`/v1/chats/${ID}`);
      const say = await r.post(`/v1/chats/${ID}/messages`, { text: 'hello' });
      const st = await r.api('/v1/status');
      const digest = await r.api('/v1/watch');
      t.diagnostic(JSON.stringify({ list: list.body, one: [one.status, one.body], say: [say.status, say.body], chats: st.body.chats, digest: JSON.stringify(digest.body).slice(0, 300) }));
      const del = await r.api(`/v1/chats/${ID}`, { method: 'DELETE' });
      t.diagnostic(JSON.stringify([del.status, del.body, fs.existsSync(d)]));
      assert.equal(list.status, 200);
      if (bin === NEW) assert.deepEqual([one.status, say.status, del.status, fs.existsSync(d)], [500, 500, 200, false]);
    } finally { await r.end(); }
  });
}
