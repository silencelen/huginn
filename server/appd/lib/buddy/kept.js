'use strict';
/**
 * What takes some time to make, and is asked for again and again: made once, and kept while somebody still wants it. Those asked
 * for last are kept, [many] of them at most and no more than [bytes] together, but the very last one always.
 * @returns (key, make) => what make() gave for that key, which has a [body] with a length; and whether there is something for one: has(key)
 */
function kept({ many, bytes }) {
  const all = new Map();
  const get = (key, make) => {
    const it = all.get(key) || make();
    all.delete(key);
    all.set(key, it);
    let size = 0;
    for (const { body } of all.values()) size += body.length;
    for (const [old, { body }] of all) {
      if (old === key || (all.size <= many && size <= bytes)) break;
      all.delete(old);
      size -= body.length;
    }
    return it;
  };
  get.has = (key) => all.has(key);
  return get;
}

module.exports = { kept };
