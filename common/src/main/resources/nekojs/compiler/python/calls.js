// A call evaluates each ** mapping and checks its keys before evaluating the
// next group. The carrier has no string keys in common with user arguments.
const __nekoKw = Symbol.for("nekojs.python.keywords.v1")
const __nekoCallable = Symbol.for("nekojs.python.callable.v1")
class __nekoKeywords {
  constructor() { this[__nekoKw] = __nekoEmptyDict() }
  set(key, value) {
    const result = this[__nekoKw]
    if (typeof key !== "string") throw new TypeError("keywords must be strings")
    if (Object.hasOwn(result, key)) throw new TypeError("multiple values for keyword argument '" + key + "'")
    __nekoPut(result, key, value)
    return this
  }
  merge(source) {
    if (!__nekoRecord(source)) throw new TypeError("keyword unpacking requires a dictionary")
    for (const key of __nekoKeys(source)) this.set(key, source[key])
    return this
  }
}

// Signature validation belongs to the function selected at run time. In
// particular an override need not have the same parameter names as its base.
function __nekoFunction(name, names, defaults, star, keywords, generator, body) {
  const arity = names.length
  const required = arity - defaults.length
  const fn = function(...args) {
    const last = args[args.length - 1]
    const supplied = last !== null && typeof last === "object" && last[__nekoKw]
    if (supplied) args.pop()
    const count = args.length
    if (!star && count > arity) throw new TypeError(name + "() received too many positional arguments")
    const rest = star ? args.splice(arity) : null
    const extra = keywords ? __nekoEmptyDict() : null
    if (supplied) {
      for (const key of __nekoKeys(supplied)) {
        const i = names.indexOf(key)
        if (i < 0) {
          if (!keywords) throw new TypeError(name + "() got an unexpected keyword '" + key + "'")
          __nekoPut(extra, key, supplied[key])
        } else {
          if (i < count) throw new TypeError(name + "() got multiple values for argument '" + key + "'")
          args[i] = supplied[key]
        }
      }
    }
    for (let i = count; i < arity; ++i) {
      if (Object.hasOwn(args, i)) continue
      if (i < required) throw new TypeError(name + "() missing required argument '" + names[i] + "'")
      args[i] = defaults[i - required]
    }
    if (star) args.push(__nekoTuple(rest))
    if (keywords) args.push(extra)
    return generator ? generator(body(...args)) : body(...args)
  }
  Object.defineProperties(fn, {name: {value:name}, [__nekoCallable]: {value:true}})
  return fn
}

function __nekoKeywordTarget(fn) {
  if (typeof fn !== "function" || !fn[__nekoCallable]) throw new TypeError("Expected a Python callable for keyword arguments")
  return fn
}
