function __nekoLess(a, b, depth = 0) {
  if (depth > 128) throw new RecursionError("recursive sequence comparison")
  if (a instanceof Set && b instanceof Set) {
    if (a.size >= b.size) return false
    for (const value of a) if (!b.has(value)) return false
    return true
  }
  if (Array.isArray(a) && Array.isArray(b) && __nekoIsTuple(a) === __nekoIsTuple(b)) {
    for (let i = 0; i < Math.min(a.length, b.length); ++i) {
      if (!__nekoEqual(a[i], b[i])) return __nekoLess(a[i], b[i], depth + 1)
    }
    return a.length < b.length
  }
  if (typeof a === "string" && typeof b === "string") {
    let i = 0
    while (i < a.length && i < b.length) {
      const x = a.codePointAt(i), y = b.codePointAt(i)
      if (x !== y) return x < y
      i += x > 65535 ? 2 : 1
    }
    return a.length < b.length
  }
  if (__nekoNumeric(a) && __nekoNumeric(b)) return a < b
  const result = __nekoBinary(a, b, "__lt__", "__gt__")
  if (result !== __nekoNotImplemented) return __nekoTruthy(result)
  throw new TypeError("values cannot be ordered")
}
function __nekoOrder(a, b, operator) {
  if (operator.length === 2 && __nekoEqual(a, b)) return true
  return operator[0] === "<" ? __nekoLess(a, b) : __nekoLess(b, a)
}
function __nekoCompare(a, b) { return __nekoLess(a, b) ? -1 : __nekoLess(b, a) ? 1 : 0 }
