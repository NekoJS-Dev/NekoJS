// The ordered Map retains the first representative of each key. Primitive
// keys use native lookup. Composite keys use structural hash buckets and
// equality to distinguish collisions, including user-defined __hash__.
function __nekoHash(value, depth = 0) {
  if (depth >= 128) throw new RecursionError("recursive key")
  if (__nekoIsTuple(value)) {
    let hash = 0x345678
    for (const part of value) hash = Math.imul(hash ^ __nekoHash(part, depth + 1), 1000003)
    return hash ^ value.length
  }
  if (value instanceof Set && Object.isFrozen(value)) {
    let hash = 0
    for (const part of value) hash ^= __nekoHash(part, depth + 1)
    return hash
  }
  if (__nekoRecord(value) && Object.isFrozen(value)) {
    let hash = 0
    for (const key of __nekoKeys(value)) {
      hash ^= Math.imul(__nekoHash(key, depth + 1), 31) + __nekoHash(value[__nekoSlot(value, key)], depth + 1)
    }
    return hash
  }
  if (Array.isArray(value) || value instanceof Set || __nekoRecord(value))
    throw new TypeError("unhashable key")
  if (__nekoIsRange(value)) return value.length ^ (value.length ? value.start : 0) ^ (value.length > 1 ? value.step : 0)
  if (typeof value === "boolean" || typeof value === "number") return Number(value) | 0
  if (typeof value === "bigint") return Number(BigInt.asIntN(32, value))
  if (typeof value === "symbol") return __nekoHash(String(value))
  if (typeof value === "string") {
    let hash = 0
    for (const ch of value) hash = Math.imul(hash, 31) + ch.codePointAt(0) | 0
    return hash
  }
  const proto = __nekoPrototype(value)
  if (proto) {
    const method = __nekoSpecial(value, "__hash__")
    if (method) {
      const result = method()
      if (typeof result === "bigint") return Number(BigInt.asIntN(32, result))
      if (!Number.isInteger(result)) throw new TypeError("__hash__() must return an integer")
      return result | 0
    }
    if ("__eq__" in proto) throw new TypeError("unhashable key")
  }
  if (value == null) return 0
  const id = typeof value === "function" && value[__nekoMethodInfo] ? value[__nekoMethodInfo][0] : value
  if (!__nekoIdentity.has(id)) __nekoIdentity.set(id, ++__nekoSerial)
  return __nekoIdentity.get(id)
}
const __nekoIdentity = new WeakMap()
let __nekoSerial = 0

class __nekoKeyTable extends Map {
  constructor() { super(); this.buckets = new Map() }
  id(key, create = false) {
    if (typeof key === "boolean") return Number(key)
    if (typeof key === "number" && Number.isInteger(key) && !Number.isSafeInteger(key)) return BigInt(key)
    if (typeof key === "bigint" && Number.isSafeInteger(Number(key))) return Number(key)
    if (key == null || typeof key !== "object" && typeof key !== "function") return key
    const hash = __nekoHash(key)
    let bucket = this.buckets.get(hash)
    if (bucket) {
      for (const id of bucket) if (id.key === key || __nekoEqual(id.key, key)) return id
    }
    if (!create) return key
    if (!bucket) this.buckets.set(hash, bucket = new Set())
    const id = {hash, key}
    bucket.add(id)
    return id
  }
  get(key) { return super.get(this.id(key)) }
  has(key) { return super.has(this.id(key)) }
  set(key, item) { return super.set(this.id(key, true), item) }
  delete(key) {
    const id = this.id(key)
    if (!super.delete(id)) return false
    if (id != null && typeof id === "object") {
      const bucket = this.buckets.get(id.hash)
      bucket.delete(id)
      if (!bucket.size) this.buckets.delete(id.hash)
    }
    return true
  }
  clear() { this.buckets.clear(); super.clear() }
}
