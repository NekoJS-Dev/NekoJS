// Round the binary64 value itself. Scaling it in floating point first can
// turn a number just below a decimal midpoint into an apparent exact tie.
function __nekoDecimal(value, places) {
  const view = new DataView(new ArrayBuffer(8))
  view.setFloat64(0, Math.abs(value))
  const bits = view.getBigUint64(0)
  const exponent = Number(bits >> 52n)
  const fraction = bits & ((1n << 52n) - 1n)
  const mantissa = exponent === 0 ? fraction : fraction | (1n << 52n)
  const shift = (exponent || 1) - 1075
  let numerator = mantissa << BigInt(Math.max(0, shift))
  let denominator = 1n << BigInt(Math.max(0, -shift))
  if (places > 0) numerator *= 10n ** BigInt(places)
  if (places < 0) denominator *= 10n ** BigInt(-places)
  const quotient = numerator / denominator
  const twice = (numerator % denominator) * 2n
  return twice > denominator || (twice === denominator && (quotient & 1n)) ? quotient + 1n : quotient
}

function __nekoRound(value, digits = 0) {
  digits = __nekoPyIndex(digits)
  if (typeof value === "bigint") {
    if (digits >= 0) return value
    if (-digits > String(__nekoAbs(value)).length) return 0
    const base = 10n ** BigInt(-digits)
    const abs = __nekoAbs(value), q = abs / base, twice = abs % base * 2n
    const up = twice > base || twice === base && q % 2n === 1n
    return __nekoCompact((value < 0n ? -base : base) * (up ? q + 1n : q))
  }
  const number = __nekoNumber(value)
  if (!Number.isFinite(number) || number === 0 || digits > 323) return number
  if (digits < -308) return number < 0 ? -0 : 0
  const rounded = Number(__nekoDecimal(number, digits) + "e" + (-digits))
  return number < 0 ? -rounded : rounded
}
