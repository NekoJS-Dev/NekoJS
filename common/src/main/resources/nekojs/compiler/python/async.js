function __nekoAsyncIter(value) {
  if (typeof value?.[Symbol.asyncIterator] === "function") return value
  const start = __nekoSpecial(value, "__aiter__")
  if (!start) throw new TypeError("expected an asynchronous iterable")
  const iterator = start()
  if (typeof iterator?.[Symbol.asyncIterator] === "function") return iterator
  const next = __nekoSpecial(iterator, "__anext__")
  if (!next) throw new TypeError("expected an asynchronous iterator")
  return {
    [Symbol.asyncIterator]() { return this },
    async next() {
      try { return {value:await next(), done:false} }
      catch (error) {
        if (__nekoExcIs(error, StopAsyncIteration)) return {done:true}
        throw error
      }
    }
  }
}
