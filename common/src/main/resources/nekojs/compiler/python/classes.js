// C3 determines inherited attributes and cooperative super() order. The
// first base remains the actual JS prototype, including native exceptions.
const __nekoFields = Symbol.for("nekojs.python.fields.v1")
const __nekoMro = Symbol.for("nekojs.python.mro.v1")
function __nekoLinearize(bases) {
  if (new Set(bases).size !== bases.length) throw new TypeError("duplicate base class")
  const rows = bases.map(base => Array.from(base[__nekoMro] ?? [base]))
  rows.push(bases.slice())
  const result = []
  while (rows.some(row => row.length)) {
    let head
    for (const row of rows) {
      if (!row.length) continue
      const candidate = row[0]
      if (rows.every(other => !other.includes(candidate, 1))) { head = candidate; break }
    }
    if (!head) throw new TypeError("inconsistent method resolution order")
    result.push(head)
    for (const row of rows) {
      if (row[0] === head) row.shift()
    }
  }
  return result
}

function __nekoHasField(cls, key) { return cls[__nekoFields].has(key) }
function __nekoClass(type, populate, bases) {
  const cls = new Proxy(type, {
    apply(target, receiver, args) { return new cls(...args) },
    construct(target, args, derived) {
      let instance = Reflect.construct(target, args, derived)
      if (derived !== cls) return instance
      if ("__call__" in target.prototype) {
        const callable = (...items) => __nekoSpecial(callable, "__call__")(...items)
        Object.setPrototypeOf(callable, target.prototype)
        Object.defineProperty(callable, __nekoCallable, {value:true})
        instance = callable
      }
      const init = instance.__init__
      if (init !== undefined) {
        const returned = init(...args)
        if (returned != null) throw new TypeError("__init__ must return None")
      } else if (args.length && !(instance instanceof Error)) {
        throw new TypeError(target.name + "() takes no arguments")
      }
      return instance
    }
  })
  Object.defineProperty(type, __nekoCallable, {value:true})
  Object.defineProperties(type.prototype, {
    constructor: {value:cls, writable:true, configurable:true},
    [__nekoOwner]: {value:cls}
  })
  Object.defineProperty(type, __nekoFields, {value:new Set()})
  const order = __nekoLinearize(bases)
  Object.defineProperty(type, __nekoMro, {value:[cls, ...order]})
  if (bases.length > 1) {
    const copied = new Set()
    for (const base of order) {
      for (const key of base[__nekoFields] ?? []) {
        if (copied.has(key)) continue
        copied.add(key)
        const member = Object.getOwnPropertyDescriptor(base.prototype, key)
        const attr = Object.getOwnPropertyDescriptor(base, key)
        if (member) Object.defineProperty(type.prototype, key, member)
        if (attr && key !== "prototype") Object.defineProperty(type, key, attr)
      }
    }
  }
  populate(cls)
  return cls
}

function __nekoBound(fn, receiver) {
  const bound = fn.bind(undefined, receiver)
  Object.defineProperties(bound, {
    [__nekoCallable]: {value:true},
    [__nekoMethodInfo]: {value:[fn, receiver]}
  })
  return bound
}

function __nekoDefine(cls, key, kind, value) {
  cls[__nekoFields].add(key)
  const data = {configurable:true, writable:true, value}
  const property = get => ({configurable:true, get, set(v) {
    Object.defineProperty(this, key, {value:v, writable:true, configurable:true, enumerable:true})
  }})
  let member = data
  let attribute = data
  switch (kind) {
    case "property":
      member = {configurable:true, get() { return value(this) }}
      break
    case "setter": {
      const getter = Object.getOwnPropertyDescriptor(cls.prototype, key)
      if (!getter?.get) throw new AttributeError("setter requires a property")
      Object.defineProperty(cls.prototype, key, {...getter, set(item) { value(this, item) }})
      return
    }
    case "method":
      member = property(function() { return __nekoBound(value, this) })
      break
    case "classmethod":
      attribute = property(function() { return __nekoBound(value, this) })
      member = property(function() { return __nekoBound(value, this[__nekoOwner]) })
      break
    case "field":
      member = property(() => cls[key])
      break
  }
  if (key !== "prototype") Object.defineProperty(cls, key, attribute)
  if (key === "prototype" && kind === "field") member = data
  Object.defineProperty(cls.prototype, key, member)
  if (key === "__str__") Object.defineProperty(cls.prototype, "toString", member)
}

function __nekoSuper(cls, receiver, key) {
  const staticCall = typeof receiver === "function" && !__nekoPrototype(receiver)
  const owner = staticCall ? receiver : receiver[__nekoOwner]
  const order = owner[__nekoMro]
  for (let i = order.indexOf(cls) + 1; i < order.length; ++i) {
    const base = order[i]
    const target = staticCall ? base : base.prototype
    if (base[__nekoFields]?.has(key) ?? Object.hasOwn(target, key)) return Reflect.get(target, key, receiver)
  }
  if (key === "__init__") return () => null
  throw new AttributeError("super has no attribute '" + key + "'")
}
