// A call evaluates each ** mapping and checks its keys before evaluating the
// next group. The carrier has no string keys in common with user arguments.
class __nekoKeywords {
  constructor() { this[__nekoKw] = __nekoEmptyDict() }
  set(key, value) {
    const result = this[__nekoKw]
    if (typeof key !== "string") throw new TypeError("keywords must be strings")
    if (Object.hasOwn(result, key)) throw new TypeError("multiple values for keyword argument '" + key + "'")
    __nekoPut(result, key, value)
    return this
  }
  merge(source) {
    if (!__nekoRecord(source)) throw new TypeError("keyword unpacking requires a dictionary")
    for (const key of __nekoKeys(source)) this.set(key, source[key])
    return this
  }
}
