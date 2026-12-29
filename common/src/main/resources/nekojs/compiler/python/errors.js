class Exception extends Error {}
class ArithmeticError extends Exception {}
class LookupError extends Exception {}
class RuntimeError extends Exception {}
class ValueError extends Exception {}
class TypeError extends Exception {}
class AttributeError extends Exception {}
class NameError extends Exception {}
class UnboundLocalError extends NameError {}
class AssertionError extends Exception {}
class GeneratorExit extends Error {}
class StopAsyncIteration extends Exception {}
class StopIteration extends Exception {
  constructor(value = null) { super(value == null ? "" : String(value)); this.value = value }
}
class ImportError extends Exception {}
class OSError extends Exception {}
class EOFError extends Exception {}
class MemoryError extends Exception {}
class OverflowError extends ArithmeticError {}
class ZeroDivisionError extends ArithmeticError {}
class KeyError extends LookupError {}
class IndexError extends LookupError {}
class NotImplementedError extends RuntimeError {}
class RecursionError extends RuntimeError {}

// Every module has its own lexical prelude. Use the shared builtin identity for
// exception ancestry while keeping unrelated, equally named user classes apart.
const __nekoErrorKind = Symbol.for("nekojs.python.exception.v1")
for (const type of [Exception, ValueError, TypeError, AttributeError, NameError, UnboundLocalError,
    AssertionError, StopIteration, ImportError, OSError, EOFError, MemoryError, ArithmeticError,
    OverflowError, ZeroDivisionError, LookupError, KeyError, IndexError, RuntimeError,
    NotImplementedError, RecursionError, GeneratorExit, StopAsyncIteration]) {
  Object.defineProperty(type.prototype, "name", {value:type.name, configurable:true, writable:true})
  Object.defineProperty(type.prototype, __nekoErrorKind, {value:type.name})
}

function __nekoExcIs(error, type) {
  if (error instanceof type) return true
  if (!(error instanceof Error)) return false
  if (type === Exception) return error[__nekoErrorKind] !== "GeneratorExit"
  if (type === NameError && error instanceof ReferenceError) return true
  if (type === TypeError && error.name === "TypeError") return true
  if (!Object.hasOwn(type.prototype, __nekoErrorKind)) return false
  for (let proto = Object.getPrototypeOf(error); proto; proto = Object.getPrototypeOf(proto)) {
    if (proto[__nekoErrorKind] === type.name) return true
  }
  return false
}

function __nekoException(value, cause) {
  function instance(error) {
    if (typeof error === "function" && error.prototype instanceof Error) return new error()
    if (error instanceof Error) return error
    throw new TypeError("exceptions must derive from Exception")
  }
  const result = instance(value)
  if (cause !== undefined) result.cause = cause === null ? null : instance(cause)
  return result
}

function __nekoRead(value, name, local) {
  if (value !== undefined) return value
  if (local) throw new UnboundLocalError("local variable '" + name + "' referenced before assignment")
  throw new NameError("name '" + name + "' is not defined")
}
