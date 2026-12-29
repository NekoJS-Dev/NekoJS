// JS inheritance supplies instanceof and the prototype chain. Only the most
// derived class runs __init__. Calling a parent initializer is explicit.
const __nekoOwner = Symbol.for("nekojs.python.owner.v1")
function __nekoClass(type, populate) {
  const cls = new Proxy(type, {
    apply(target, receiver, args) { return new cls(...args) },
    construct(target, args, derived) {
      const instance = Reflect.construct(target, args, derived)
      if (derived !== cls) return instance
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
  const proto = Object.getPrototypeOf(cls.prototype)
  if (key === "__init__" && !("__init__" in proto)) return () => null
  if (typeof receiver === "function") return Reflect.get(Object.getPrototypeOf(cls), key, receiver)
  return Reflect.get(proto, key, receiver)
}
