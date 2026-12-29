function __nekoFloat(value = 0) {
  if (typeof value !== "string") return __nekoNumber(value)
  const text = value.trim()
  if (/^[+-]?inf(?:inity)?$/i.test(text)) return text.startsWith("-") ? -Infinity : Infinity
  if (/^[+-]?nan$/i.test(text)) return NaN
  if (!/^[+-]?(?:\d(?:_?\d)*(?:\.(?:\d(?:_?\d)*)?)?|\.\d(?:_?\d)*)(?:e[+-]?\d(?:_?\d)*)?$/i.test(text))
    throw new ValueError("could not convert string to float")
  return Number(text.replaceAll("_", ""))
}

function __nekoDiv(a, b) {
  a = __nekoNumber(a)
  b = __nekoNumber(b)
  if (b === 0) throw new ZeroDivisionError("division by zero")
  return a / b
}

// Compute quotient and remainder together so rounding near an exact integer
// cannot produce a quotient inconsistent with the sign-adjusted remainder.
function __nekoDivmod(a, b) {
  a = __nekoNumber(a)
  b = __nekoNumber(b)
  if (b === 0) throw new ZeroDivisionError("integer division or modulo by zero")
  let rest = a % b
  let quotient = (a - rest) / b
  if (rest !== 0 && (rest < 0) !== (b < 0)) {
    rest += b
    quotient -= 1
  }
  return __nekoTuple([Math.round(quotient), rest === 0 ? 0 : rest])
}
function __nekoFloorDiv(a, b) { return __nekoDivmod(a, b)[0] }

function __nekoPower(a, b) {
  a = __nekoNumber(a)
  b = __nekoNumber(b)
  if (a === 0 && b < 0) throw new ZeroDivisionError("zero cannot be raised to a negative power")
  return a ** b
}
