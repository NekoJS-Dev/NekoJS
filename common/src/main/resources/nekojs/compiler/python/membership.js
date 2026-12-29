const __nekoIn = function (item, values) {
  if (values instanceof Map || values instanceof Set) return values.has(item);
  if (Array.isArray(values)) return values.some(x => __nekoEqual(x, item));
  if (typeof values === "string") {
    if (typeof item !== "string") throw new TypeError("string membership requires a string");
    return values.includes(item);
  }
  if (__nekoRecord(values)) return __nekoHas(values, item);
  const contains = __nekoSpecial(values, "__contains__");
  if (contains) return __nekoTruthy(contains(item));
  if (__nekoPrototype(values)) values = __nekoIter(values);
  if (values != null && typeof values[Symbol.iterator] === "function") {
    const iterator = values[Symbol.iterator]();
    // Returning from a for-of loop would close a partially consumed generator.
    for (;;) {
      const entry = iterator.next();
      if (entry.done) return false;
      if (__nekoEqual(entry.value, item)) return true;
    }
  }
  throw new TypeError("expected an iterable");
};
