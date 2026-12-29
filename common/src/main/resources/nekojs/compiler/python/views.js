// A view is live. Each iterator checks the structure it started with, but
// replacing a value does not invalidate an iterator or change key order.
class __nekoDictView {
  constructor(mapping, mode) { this.mapping = mapping; this.mode = mode }
  get length() { return __nekoSize(this.mapping) }
  [Symbol.iterator]() {
    const mapping = this.mapping, mode = this.mode
    const version = mapping[__nekoDictInfo]?.version
    const keys = __nekoKeys(mapping)
    return (function*() {
      for (let i = 0; i <= keys.length; ++i) {
        if (mapping[__nekoDictInfo]?.version !== version || __nekoSize(mapping) !== keys.length)
          throw new RuntimeError("dictionary changed size during iteration")
        if (i === keys.length) break
        const key = keys[i]
        if (mode === "keys") yield key
        else {
          const value = mapping[__nekoSlot(mapping, key)]
          yield mode === "values" ? value : __nekoTuple([key, value])
        }
      }
    })()
  }
}
