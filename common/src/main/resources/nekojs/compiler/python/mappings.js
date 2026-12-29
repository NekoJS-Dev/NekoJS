function* __nekoMappingEntries(source) {
  if (!__nekoRecord(source)) throw new TypeError("expected a mapping")
  for (const key of __nekoKeys(source)) {
    const descriptor = Object.getOwnPropertyDescriptor(source, __nekoSlot(source, key))
    if (!descriptor || !("value" in descriptor)) throw new TypeError("dictionary unpacking needs data properties")
    yield [key, descriptor.value]
  }
}

function __nekoMerge(target, source) {
  for (const [key, value] of __nekoMappingEntries(source)) __nekoPut(target, key, value)
  return target
}

function __nekoUpdate(target, source) {
  if (__nekoRecord(source)) return __nekoMerge(target, source)
  for (const pair of __nekoIter(source)) {
    const [key, value] = __nekoUnpack(pair, 2)
    __nekoPut(target, key, value)
  }
  return target
}

function __nekoDict(...args) {
  if (args.length > 1) throw new TypeError("dict expected at most one positional argument")
  const result = __nekoEmptyDict()
  return args.length ? __nekoUpdate(result, args[0]) : result
}

function __nekoFrozenDict(...args) {
  return Object.freeze(__nekoDict(...args))
}
