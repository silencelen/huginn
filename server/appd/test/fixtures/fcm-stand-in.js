'use strict';
// Loaded into a test's daemon with --require: what it sends to phones is written down, one line of JSON each, in the file PUSHED, and nothing of it leaves
// this machine. Anything else that is not of this machine is refused.
const fs = require('node:fs');
const { PUSHED } = process.env;
const real = globalThis.fetch;
if (PUSHED) {
  globalThis.fetch = async (input, init) => {
    const { hostname } = new URL(input && input.url ? input.url : input);
    const says = (o) => new Response(JSON.stringify(o), { status: 200, headers: { 'content-type': 'application/json' } });
    if (hostname === 'oauth2.googleapis.com') return says({ access_token: 'stand-in', expires_in: 3600 });
    if (hostname === 'fcm.googleapis.com') { fs.appendFileSync(PUSHED, `${JSON.stringify(JSON.parse(init.body).message.data)}\n`); return says({ name: 'projects/x/messages/1' }); }
    if (hostname !== '127.0.0.1') throw new Error(`a test goes nowhere else: ${hostname}`);
    return real(input, init);
  };
}
