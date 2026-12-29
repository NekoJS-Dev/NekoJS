// Python dictionary methods are distinct from dictionary entries. Plain
// JavaScript and host receivers keep their own properties and calling context.
function __nekoMethod(receiver, key, fallback, min, max) {
  const string = typeof receiver === "string"
  const array = Array.isArray(receiver)
  const set = receiver instanceof Set
  const dict = __nekoRecord(receiver)
  if (!string && !array && !set && !(dict && receiver[__nekoDictInfo])
      && receiver != null && key in Object(receiver)) {
    const method = receiver[key]
    if (typeof method !== "function" || method[Symbol.for("nekojs.python.callable.v1")]) return method
    return method.bind(receiver)
  }
  const list = array && !__nekoIsTuple(receiver)
  const mutableSet = set && !Object.isFrozen(receiver)
  let supported
  switch (key) {
    case "get": case "keys": case "items": case "values": supported = dict; break
    case "update": supported = mutableSet || dict; break
    case "pop": supported = mutableSet || dict || list; break
    case "copy": supported = set || dict || list; break
    case "remove": supported = list || mutableSet; break
    case "discard": case "add": supported = mutableSet; break
    case "count": case "index": supported = string || array; break
    case "append": case "extend": case "sort": case "reverse": case "insert": supported = list; break
    default: supported = string
  }
  if (!supported) throw new AttributeError("object has no attribute '" + key + "'")
  const bound = (...args) => {
    if (args.length < min || args.length > max) throw new TypeError("invalid arguments to " + key + "()")
    return fallback(receiver, ...args)
  }
  if (key === "format") Object.defineProperty(bound, Symbol.for("nekojs.python.callable.v1"), {value:true})
  Object.defineProperty(bound, __nekoMethodInfo, {value:[fallback, receiver]})
  return bound
}
