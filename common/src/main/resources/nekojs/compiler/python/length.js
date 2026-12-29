const __nekoLen = function (value) {
  if (typeof value === "string") return Array.from(value).length
  if (value instanceof Map || value instanceof Set) return value.size
  if (__nekoRecord(value)) return __nekoSize(value)
  const length = __nekoMeasure(value)
  if (length !== undefined) return length
  if (value != null && typeof value.length === "number" && !__nekoPrototype(value)) return value.length
  throw new TypeError("object has no len()")
}
