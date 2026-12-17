// Runs the next-best-test simulation off the main thread (about a second of maths per update).
import { loadNextTest, nextTest } from './nbt.js';
import { TESTS } from './labs.js';

let M = null;
onmessage = async e => {
  const { id, obs, P, organs } = e.data;
  try {
    if (!M) {
      await loadNextTest();
      M = Object.fromEntries(await Promise.all(organs.map(async o => [o, await fetch(`data/organs/${o}.json`).then(r => r.json())])));
    }
    postMessage({ id, r: nextTest(obs, P, M, TESTS) });
  } catch (err) { postMessage({ id, error: String(err) }); }
};
