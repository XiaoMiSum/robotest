#!/usr/bin/env node
import { main } from './main.js';

void main(process.argv.slice(2)).then((code) => {
  process.exitCode = code;
}).catch((err) => {
  const msg = err instanceof Error ? err.message : 'unknown error';
  console.error(`runner: ${msg}`);
  process.exitCode = 1;
});
