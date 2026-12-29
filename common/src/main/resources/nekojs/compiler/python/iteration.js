// A consumer may stop early or fail. Do not let JavaScript's IteratorClose
// forward return() to an iterator still owned by the caller.
class __nekoIterator {
  constructor(next) { this.next = next }
  [Symbol.iterator]() { return this }
}

const __nekoIter = function(values) {
  const iter = __nekoSpecial(values, "__iter__")
  if (iter) {
    const value = iter()
    const next = __nekoSpecial(value, "__next__")
    if (next) return new __nekoIterator(() => __nekoStep(next, StopIteration))
    if (typeof value?.next !== "function") throw new TypeError("__iter__() must return an iterator")
    return value
  }
  const get = __nekoSpecial(values, "__getitem__")
  if (get) {
    let index = 0
    return new __nekoIterator(() => __nekoStep(() => get(index++), IndexError))
  }
  if (values instanceof Map) return values.keys()
  if (values instanceof __nekoIterator) return values
  if (typeof values?.[Symbol.iterator] === "function") {
    if (typeof values.next !== "function") return values
    return new __nekoIterator(() => values.next())
  }
  if (__nekoRecord(values)) return new __nekoDictView(values, "keys")
  throw new TypeError("expected an iterable")
}

function __nekoStep(next, end) {
  try { return {done:false, value:next()} } catch (error) {
    if (__nekoExcIs(error, end) || __nekoExcIs(error, StopIteration)) return {done:true}
    throw error
  }
}

function __nekoReversed(value) {
  if (__nekoIsRange(value)) return new __nekoIterator((() => {
    let i = value.length
    return () => i > 0 ? {done:false, value:value.at(--i)} : {done:true}
  })())
  const items = Array.isArray(value) ? value : Array.from(__nekoIter(value))
  let index = items.length
  return new __nekoIterator(() => index > 0 && index <= items.length
    ? {done:false, value:items[--index]} : {done:true})
}
