export interface PythonMath {
  readonly pi: number
  readonly tau: number
  readonly e: number
  readonly inf: number
  readonly nan: number
  ceil(x: number): number
  floor(x: number): number
  trunc(x: number): number
  fabs(x: number): number
  sqrt(x: number): number
  exp(x: number): number
  log(x: number, base?: number): number
  log2(x: number): number
  log10(x: number): number
  pow(x: number, y: number): number
  sin(x: number): number
  cos(x: number): number
  tan(x: number): number
  asin(x: number): number
  acos(x: number): number
  atan(x: number): number
  atan2(y: number, x: number): number
  radians(x: number): number
  degrees(x: number): number
  hypot(...values: number[]): number
  isfinite(x: number): boolean
  isinf(x: number): boolean
  isnan(x: number): boolean
  gcd(...values: (number | bigint)[]): number | bigint
  lcm(...values: (number | bigint)[]): number | bigint
  factorial(n: number | bigint): number | bigint
  isqrt(n: number | bigint): number | bigint
}

class ValueError extends Error {}
Object.defineProperty(ValueError.prototype, Symbol.for('nekojs.python.exception.v1'), {value:'ValueError'})
Object.defineProperty(ValueError.prototype, 'name', {value:'ValueError'})

function number(value) {
  if (!['number','bigint','boolean'].includes(typeof value)) throw new TypeError('Expected a real number')
  const converted = Number(value)
  if (typeof value === 'bigint' && !Number.isFinite(converted)) throw new RangeError('Integer too large for float')
  return converted
}
function integer(value) {
  if (typeof value === 'bigint' || typeof value === 'boolean' || Number.isSafeInteger(value)) return BigInt(value)
  throw new TypeError('Expected an integer')
}
function compact(value) {
  return value <= 9007199254740991n ? Number(value) : value
}
function absolute(value) {
  const n = integer(value)
  return n < 0n ? -n : n
}
function gcd(a, b) {
  while (b !== 0n) {
    const remainder = a % b
    a = b
    b = remainder
  }
  return a
}
function unary(fn) {
  return x => {
    const value = number(x)
    const result = fn(value)
    if (Number.isNaN(result) && !Number.isNaN(value)) throw new ValueError('math domain error')
    return result
  }
}
function round(fn) {
  return x => {
    if (typeof x === 'bigint') return x
    const result = fn(number(x))
    if (!Number.isFinite(result)) throw new ValueError('Cannot convert non-finite value to integer')
    return Number.isSafeInteger(result) ? result : BigInt(result)
  }
}
function logarithm(x, fn) {
  const value = number(x)
  if (value <= 0) throw new ValueError('math domain error')
  return fn(value)
}

const math: PythonMath = {
  pi: Math.PI, tau: 2 * Math.PI, e: Math.E, inf: Infinity, nan: NaN,
  ceil: round(Math.ceil), floor: round(Math.floor), trunc: round(Math.trunc),
  fabs: unary(Math.abs), sqrt: unary(Math.sqrt), exp: unary(Math.exp),
  sin: unary(Math.sin), cos: unary(Math.cos), tan: unary(Math.tan),
  asin: unary(Math.asin), acos: unary(Math.acos), atan: unary(Math.atan),
  atan2: (y, x) => Math.atan2(number(y), number(x)),
  radians: x => number(x) * (Math.PI / 180),
  degrees: x => number(x) * (180 / Math.PI),
  hypot: (...values) => Math.hypot(...values.map(number)),
  isfinite: x => typeof x === 'bigint' || Number.isFinite(number(x)),
  isinf: x => typeof x !== 'bigint' && Math.abs(number(x)) === Infinity,
  isnan: x => typeof x !== 'bigint' && Number.isNaN(number(x)),
  log2: x => logarithm(x, Math.log2),
  log10: x => logarithm(x, Math.log10),
  log(x, base) {
    const result = logarithm(x, Math.log)
    if (base === undefined) return result
    const divisor = logarithm(base, Math.log)
    if (divisor === 0) throw new ValueError('Invalid logarithm base')
    return result / divisor
  },
  pow(x, y) {
    const a = number(x), b = number(y)
    const result = Math.pow(a, b)
    if ((Number.isNaN(result) && !Number.isNaN(a) && !Number.isNaN(b)) ||
        (a === 0 && b < 0 && Number.isFinite(b))) throw new ValueError('math domain error')
    return result
  },
  gcd(...values) {
    return compact(values.map(absolute).reduce(gcd, 0n))
  },
  lcm(...values) {
    return compact(values.map(absolute).reduce((a, b) => !a || !b ? 0n : a / gcd(a, b) * b, 1n))
  },
  factorial(value) {
    const n = integer(value)
    if (n < 0n) throw new ValueError('factorial() not defined for negative values')
    if (n > 65536n) throw new RangeError('factorial() exceeds the integer work limit')
    let result = 1n
    for (let i = 2n; i <= n; i++) result *= i
    return compact(result)
  },
  isqrt(value) {
    const n = integer(value)
    if (n < 0n) throw new ValueError('isqrt() argument must be nonnegative')
    if (n < 2n) return Number(n)
    let root = 1n << BigInt(Math.ceil(n.toString(2).length / 2))
    for (;;) {
      const next = (root + n / root) >> 1n
      if (next >= root) return compact(root)
      root = next
    }
  }
}
module.exports = math
