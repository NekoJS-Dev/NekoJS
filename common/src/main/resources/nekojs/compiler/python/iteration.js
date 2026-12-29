// A consumer may stop early or fail. Do not let JavaScript's IteratorClose
// forward return() to an iterator still owned by the caller.
class __nekoIterator {
  constructor(next) { this.next = next }
  [Symbol.iterator]() { return this }
}

const __nekoIter = function(values) {
  if (values instanceof Map) return values.keys()
  if (values instanceof __nekoIterator) return values
  if (typeof values?.[Symbol.iterator] === "function") {
    if (typeof values.next !== "function") return values
    return new __nekoIterator(() => values.next())
  }
  if (__nekoRecord(values)) return new __nekoDictView(values, "keys")
  throw new TypeError("expected an iterable")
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
