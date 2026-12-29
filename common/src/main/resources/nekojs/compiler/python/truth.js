function __nekoMeasure(value) {
  const method = __nekoSpecial(value, "__len__")
  if (!method) return undefined
  const length = __nekoPyIndex(method())
  if (length < 0) throw new ValueError("__len__() must return a nonnegative integer")
  return length
}

function __nekoTruthy(value) {
  if (Array.isArray(value) || __nekoIsRange(value)) return value.length > 0
  if (value instanceof Map || value instanceof Set) return value.size > 0
  if (__nekoRecord(value)) return __nekoSize(value) > 0
  const truth = __nekoSpecial(value, "__bool__")
  if (truth) {
    const result = truth()
    if (typeof result !== "boolean") throw new TypeError("__bool__() must return a boolean")
    return result
  }
  const length = __nekoMeasure(value)
  return length === undefined ? Boolean(value) || Number.isNaN(value) : length !== 0
}
