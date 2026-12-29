// Handlers are dynamically scoped. The generated finally blocks restore the
// previous exception even if the handler returns, breaks or raises.
// Python modules execute in separate lexical scopes within one Graal realm.
// Keep the active handler stack local to that realm, including imported callbacks.
const __nekoHandled = (() => {
  const key = Symbol.for("nekojs.python.handlers.v1")
  if (!Object.hasOwn(globalThis, key)) Object.defineProperty(globalThis, key, {value:[]})
  return globalThis[key]
})()
function __nekoReraise() {
  if (!__nekoHandled.length) throw new RuntimeError("No active exception to reraise")
  return __nekoHandled[__nekoHandled.length - 1]
}

function __nekoCatch(error, classes) {
  const choices = __nekoIsTuple(classes) ? classes : [classes]
  for (const type of choices) {
    if (typeof type !== "function" || !(type.prototype instanceof Error))
      throw new TypeError("catching classes that do not inherit from Exception is not allowed")
  }
  return choices.some(type => __nekoExcIs(error, type))
}
