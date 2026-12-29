function __nekoGetItem(value, key) {
  if (key instanceof __nekoSliceSpec) return __nekoSlice(value, key.start, key.stop, key.step);
  const range = __nekoIsRange(value);
  if (typeof value === "string" || Array.isArray(value) || range) {
    const items = typeof value === "string" ? Array.from(value) : value;
    key = __nekoPyIndex(key);
    if (key < 0) key += items.length;
    if (key < 0 || key >= items.length) throw new IndexError("index out of range");
    return range ? items.at(key) : items[key];
  }
  if (__nekoRecord(value)) {
    if (!__nekoHas(value, key)) throw new KeyError(String(key));
    return value[__nekoSlot(value, key)];
  }
  const get = __nekoSpecial(value, "__getitem__");
  if (get) return get(key);
  if (__nekoPrototype(value)) throw new TypeError("object is not subscriptable");
  return value[key];
}
