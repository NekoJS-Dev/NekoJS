// String keys remain ordinary own data properties for JavaScript consumers.
// Python's insertion order and non-string keys live outside that string space.
const __nekoDictInfo = Symbol.for("nekojs.python.dict.v1")
const __nekoMethodInfo = Symbol.for("nekojs.python.method.v1")
function __nekoRecord(value) {
  if (value === null || typeof value !== "object") return false
  const proto = Object.getPrototypeOf(value)
  return proto === null || proto === Object.prototype
}

function __nekoKeys(value) {
  const meta = value[__nekoDictInfo]
  return meta ? Array.from(meta.entries.values(), e => e.key) : Object.keys(value)
}
function __nekoSize(value) {
  const meta = value[__nekoDictInfo]
  return meta ? meta.entries.size : Object.keys(value).length
}
function __nekoHas(value, key) {
  const meta = value[__nekoDictInfo]
  return meta ? meta.entries.has(key) : typeof key === "string" && Object.hasOwn(value, key)
}
function __nekoSlot(value, key) {
  if (typeof key === "string" || !value[__nekoDictInfo]) return key
  return value[__nekoDictInfo].entries.get(key)?.slot
}
function __nekoPut(value, key, item) {
  if (Object.isFrozen(value)) throw new TypeError("cannot change a frozen dictionary")
  const meta = value[__nekoDictInfo]
  let slot = key
  if (meta && typeof key !== "string") {
    let entry = meta.entries.get(key)
    if (!entry) {
      entry = {key, slot:Symbol()}
      meta.entries.set(key, entry)
      ++meta.version
    }
    slot = entry.slot
  }
  Object.defineProperty(value, slot, {value:item, enumerable:true, writable:true, configurable:true})
  return value
}
function __nekoRemove(value, key) {
  if (Object.isFrozen(value)) throw new TypeError("cannot change a frozen dictionary")
  const slot = __nekoSlot(value, key)
  const meta = value[__nekoDictInfo]
  if (meta && typeof key !== "string" && meta.entries.delete(key)) ++meta.version
  delete value[slot]
}
