const __nekoKw = Symbol.for("nekojs.python.keywords.v1")
const __nekoCallable = Symbol.for("nekojs.python.callable.v1")

// Signature validation belongs to the function selected at run time. In
// particular an override need not have the same parameter names as its base.
function __nekoFunction(name, signature, generator, body) {
  const {names, defaults, positional, limited, star, keywords} = signature
  const fn = function(...args) {
    const last = args[args.length - 1]
    const supplied = last !== null && typeof last === "object" && last[__nekoKw]
    if (supplied) args.pop()
    const count = args.length
    if (!star && count > positional) throw new TypeError(name + "() received too many positional arguments")
    const rest = star ? args.splice(positional) : null
    const extra = keywords ? keywords() : null
    if (supplied) {
      for (const key of __nekoKeys(supplied)) {
        const i = names.indexOf(key)
        if (i < limited) {
          if (!keywords) throw new TypeError(name + "() got an unexpected keyword '" + key + "'")
          __nekoPut(extra, key, supplied[key])
        } else {
          if (i < Math.min(count, positional)) throw new TypeError(name + "() got multiple values for argument '" + key + "'")
          args[i] = supplied[key]
        }
      }
    }
    for (let i = Math.min(positional, count); i < names.length; ++i) {
      if (Object.hasOwn(args, i)) continue
      if (!Object.hasOwn(defaults, i)) throw new TypeError(name + "() missing required argument '" + names[i] + "'")
      args[i] = defaults[i]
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
