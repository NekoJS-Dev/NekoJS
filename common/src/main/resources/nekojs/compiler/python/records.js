// String keys remain ordinary own data properties for JavaScript consumers.
// Python's insertion order and non-string keys live outside that string space.
const __nekoDictInfo = Symbol.for("nekojs.python.dict.v1")
const __nekoMethodInfo = Symbol.for("nekojs.python.method.v1")
function __nekoRecord(value) {
  if (value === null || typeof value !== "object") return false
  const proto = Object.getPrototypeOf(value)
  return proto === null || proto === Object.prototype
}

function __nekoEmptyDict() {
  const entries = new Map()
  const meta = {entries, version:0}
  const data = Object.defineProperty({}, __nekoDictInfo, {value:meta})
  return new Proxy(data, {
    get(target, name, receiver) {
      if (name === "toJSON" && !Object.hasOwn(target, name)) {
        return () => Object.fromEntries(Array.from(entries.values(), ({key, slot}) => [key, target[slot]]))
      }
      return Reflect.get(target, name, receiver)
    },
    defineProperty(target, name, descriptor) {
      if (!Reflect.defineProperty(target, name, descriptor)) return false
      if (typeof name === "string" && !entries.has(name)) {
        entries.set(name, {key:name, slot:name})
        ++meta.version
      }
      return true
    },
    deleteProperty(target, name) {
      if (!Reflect.deleteProperty(target, name)) return false
      if (typeof name === "string" && entries.delete(name)) ++meta.version
      return true
    },
    ownKeys() { return [__nekoDictInfo, ...Array.from(entries.values(), item => item.slot)] }
  })
}

function __nekoLiteral(entries) {
  const target = __nekoEmptyDict()
  for (const [key, value] of entries) __nekoPut(target, key, value)
  return target
}

function __nekoKey(key) { return typeof key === "boolean" ? Number(key) : key }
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
  return meta ? meta.entries.has(__nekoKey(key)) : typeof key === "string" && Object.hasOwn(value, key)
}
function __nekoSlot(value, key) {
  if (typeof key === "string" || !value[__nekoDictInfo]) return key
  return value[__nekoDictInfo].entries.get(__nekoKey(key))?.slot
}
function __nekoPut(value, key, item) {
  const meta = value[__nekoDictInfo]
  let slot = key
  if (meta && typeof key !== "string") {
    const id = __nekoKey(key)
    if (!meta.entries.has(id)) {
      meta.entries.set(id, {key, slot:Symbol()})
      ++meta.version
    }
    slot = meta.entries.get(id).slot
  }
  Object.defineProperty(value, slot, {value:item, enumerable:true, writable:true, configurable:true})
  return value
}
function __nekoRemove(value, key) {
  const slot = __nekoSlot(value, key)
  const meta = value[__nekoDictInfo]
  if (meta && typeof key !== "string" && meta.entries.delete(__nekoKey(key))) ++meta.version
  delete value[slot]
}
