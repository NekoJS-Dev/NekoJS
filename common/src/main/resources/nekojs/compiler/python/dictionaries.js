function __nekoEmptyDict() {
  const entries = new __nekoKeyTable()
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
