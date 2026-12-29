// Special methods are resolved on the Python type, bypassing instance data.
// Symbol.for also recognizes instances constructed in another module.
const __nekoOwner = Symbol.for("nekojs.python.owner.v1")
const __nekoNotImplemented = Symbol.for("nekojs.python.NotImplemented")
function __nekoPrototype(value) {
  if (value == null || typeof value !== "object" && typeof value !== "function") return null
  const proto = Object.getPrototypeOf(value)
  return proto && Object.hasOwn(proto, __nekoOwner) ? proto : null
}

function __nekoSpecial(value, name) {
  const proto = __nekoPrototype(value)
  if (!proto || !(name in proto)) return undefined
  const method = Reflect.get(proto, name, value)
  if (typeof method !== "function") throw new TypeError(name + " is not callable")
  return method
}

function __nekoBinary(left, right, op, reflected) {
  const a = __nekoSpecial(left, op)
  const b = __nekoSpecial(right, reflected)
  const first = b && a && Object.prototype.isPrototypeOf.call(Object.getPrototypeOf(left), right)
      && Object.getPrototypeOf(left) !== Object.getPrototypeOf(right)
  if (first) {
    const result = b(left)
    if (result !== __nekoNotImplemented) return result
  }
  if (a) {
    const result = a(right)
    if (result !== __nekoNotImplemented) return result
  }
  return !first && b ? b(left) : __nekoNotImplemented
}

function __nekoMatmul(left, right) {
  const result = __nekoBinary(left, right, "__matmul__", "__rmatmul__")
  if (result === __nekoNotImplemented) throw new TypeError("unsupported operands for @")
  return result
}
