// Safe integers remain primitives accepted by the host. A result outside
// that range is recomputed from its original operands before it can escape.
function __nekoNumeric(value) {
  return typeof value === "number" || typeof value === "boolean" || typeof value === "bigint"
}

function __nekoNumber(value) {
  if (!__nekoNumeric(value)) throw new TypeError("expected a number")
  const number = Number(value)
  if (typeof value === "bigint" && !Number.isFinite(number)) throw new OverflowError("integer too large for float")
  return number
}

function __nekoInteger(value) {
  return typeof value === "bigint" || typeof value === "boolean" || Number.isSafeInteger(value)
}

function __nekoCompact(value) {
  return value >= -9007199254740991n && value <= 9007199254740991n ? Number(value) : value
}

function __nekoPositive(value) {
  return typeof value === "bigint" ? value : __nekoNumber(value)
}
function __nekoAbs(value) {
  const method = __nekoSpecial(value, "__abs__")
  if (method) return method()
  return typeof value === "bigint" ? value < 0n ? -value : value : Math.abs(__nekoNumber(value))
}

function __nekoArithmetic(a, b, op, floating) {
  const exact = !floating && __nekoInteger(a) && __nekoInteger(b)
  if (!exact || typeof a !== "bigint" && typeof b !== "bigint") {
    const x = __nekoNumber(a), y = __nekoNumber(b)
    const result = op === "+" ? x + y : op === "-" ? x - y : x * y
    if (!exact) return result
    if (Number.isSafeInteger(result)) return result || 0
  }
  const x = BigInt(a), y = BigInt(b)
  return __nekoCompact(op === "+" ? x + y : op === "-" ? x - y : x * y)
}
