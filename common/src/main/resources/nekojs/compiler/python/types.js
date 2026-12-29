const __nekoTypeName = Symbol.for("nekojs.python.type.v1")
const __nekoBuiltinTypes = new Map()
function __nekoType(name, constructor) {
  if (!__nekoBuiltinTypes.has(name)) {
    const fn = (...args) => constructor(...args)
    Object.defineProperties(fn, {name:{value:name}, [__nekoTypeName]:{value:name}})
    __nekoBuiltinTypes.set(name, fn)
  }
  return __nekoBuiltinTypes.get(name)
}
function __nekoInstance(value, classes, floating) {
  if (__nekoIsTuple(classes)) return classes.some(type => __nekoInstance(value, type, floating))
  if (typeof classes !== "function") throw new TypeError("isinstance() requires a type or tuple of types")
  switch (classes[__nekoTypeName]) {
    case "int": return typeof value === "bigint" || typeof value === "boolean" || Number.isInteger(value) && floating !== true
    case "float": return typeof value === "number" && (floating === true || !Number.isInteger(value))
    case "bool": return typeof value === "boolean"
    case "str": return typeof value === "string"
    case "list": return Array.isArray(value) && !__nekoIsTuple(value)
    case "tuple": return __nekoIsTuple(value)
    case "dict": return __nekoRecord(value)
    case "set": return value instanceof Set && !Object.isFrozen(value)
    case "frozenset": return value instanceof Set && Object.isFrozen(value)
    case "range": return __nekoIsRange(value)
  }
  const order = __nekoPrototype(value)?.[__nekoOwner]?.[Symbol.for("nekojs.python.mro.v1")]
  if (order?.includes(classes)) return true
  return classes.prototype instanceof Error ? __nekoExcIs(value, classes) : value instanceof classes
}

// A null entry matches the subject itself for Python's single-value builtins.
function __nekoMatchArgs(type, count, explicit) {
  const builtin = type[__nekoTypeName]
  if (builtin && builtin !== "range") {
    if (count !== 1) throw new TypeError(builtin + " accepts one positional pattern")
    return [null]
  }
  const names = type.__match_args__
  if (names !== undefined && !__nekoIsTuple(names)) throw new TypeError("__match_args__ must be a tuple")
  if (!names || names.length < count) throw new TypeError("too many positional class patterns")
  const seen = new Set(explicit)
  for (let i = 0; i < count; ++i) {
    const key = names[i]
    if (typeof key !== "string") throw new TypeError("__match_args__ entries must be strings")
    if (seen.has(key)) throw new TypeError("duplicate class pattern attribute " + key)
    seen.add(key)
  }
  return names
}

function __nekoTypeOf(value, floating) {
  if (value == null) return __nekoType("NoneType", () => null)
  for (const [name, type] of __nekoBuiltinTypes) {
    if (name === "NoneType" || name === "int" && typeof value === "boolean") continue
    if (__nekoInstance(value, type, floating)) return type
  }
  return value[__nekoOwner] ?? value.constructor
}
