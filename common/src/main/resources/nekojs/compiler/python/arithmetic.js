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
function __nekoDivmod(a, b, floating = false) {
  if (!floating && __nekoInteger(a) && __nekoInteger(b)) {
    const x = BigInt(a), y = BigInt(b)
    if (!y) throw new ZeroDivisionError("integer division or modulo by zero")
    let q = x / y, r = x % y
    if (r !== 0n && (r < 0n) !== (y < 0n)) { q--; r += y }
    return __nekoTuple([__nekoCompact(q), __nekoCompact(r)])
  }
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
function __nekoFloorDiv(a, b, floating) { return __nekoDivmod(a, b, floating)[0] }

function __nekoPower(a, b, modulus, floating = false) {
  if (modulus != null) {
    if (floating || !__nekoInteger(a) || !__nekoInteger(b) || !__nekoInteger(modulus))
      throw new TypeError("three-argument pow requires integers")
    if (!modulus) throw new ValueError("pow modulus must be nonzero")
    const m = BigInt(__nekoAbs(modulus))
    let x = BigInt(a) % m, n = BigInt(b)
    if (x < 0n) x += m
    if (n < 0n) {
      let u = x, v = m, s = 1n, t = 0n
      while (v) {
        const q = u / v
        ;[u, v] = [v, u % v]
        ;[s, t] = [t, s - q * t]
      }
      if (u !== 1n) throw new ValueError("base is not invertible for the given modulus")
      x = (s + m) % m
      n = -n
    }
    let value = 1n % m
    while (n) {
      if (n & 1n) value = value * x % m
      n >>= 1n
      x = x * x % m
    }
    return __nekoCompact(modulus < 0 && value ? value - m : value)
  }
  if (!floating && __nekoInteger(a) && __nekoInteger(b) && b >= 0) {
    const x = BigInt(a), y = BigInt(b)
    if (!y || x === 1n) return 1
    if (!x) return 0
    if (x === -1n) return (y & 1n) ? -1 : 1
    const magnitude = __nekoAbs(x)
    if (y * BigInt(magnitude.toString(2).length - 1) > 16777216n)
      throw new OverflowError("power result is too large")
    return __nekoCompact(x ** y)
  }
  a = __nekoNumber(a)
  b = __nekoNumber(b)
  if (a === 0 && b < 0) throw new ZeroDivisionError("zero cannot be raised to a negative power")
  return a ** b
}
