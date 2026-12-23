#!/usr/bin/env node
'use strict';
/**
 * A stand-in for `ssh`: `ssh-away.js <socket>` gives its terminal to whatever answers on that socket, as it is, and
 * ends with it. The host it runs on sees one program under that name, and nothing of what runs behind it.
 */
process.title = 'ssh';
const line = require('node:net').connect(process.argv[2]);
process.stdin.setRawMode(true);
process.stdin.pipe(line).pipe(process.stdout);
line.on('close', () => { process.stdin.setRawMode(false); process.exit(0); });
