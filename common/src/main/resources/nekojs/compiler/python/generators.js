// JavaScript iterator methods return result records, Python send/throw return
// yielded values or raise StopIteration. Keep the adapters separate so a
// yield-from expression can forward both exceptions and terminal values.
const __nekoResume = Symbol.for("nekojs.python.resume.v1")
function __nekoGenerator(iterator) {
  let pending = [], started = false, closed = false
  function resume(method, value) {
    const depth = __nekoHandled.length
    __nekoHandled.push(...pending)
    started = true
    try {
      const step = iterator[method](value)
      closed = step.done
      return step
    } catch (error) {
      closed = true
      if (__nekoExcIs(error, StopIteration)) {
        const failure = new RuntimeError("generator raised StopIteration")
        failure.cause = error
        throw failure
      }
      throw error
    } finally {
      pending = __nekoHandled.splice(depth)
    }
  }
  function result(step) {
    if (step.done) throw new StopIteration(step.value)
    return step.value
  }
  const generator = new __nekoIterator(value => resume("next", value))
  generator[__nekoResume] = resume
  generator.send = value => {
    if (!started && value != null) throw new TypeError("cannot send a value to a new generator")
    return result(resume("next", value))
  }
  generator.throw = error => result(resume("throw", __nekoException(error)))
  generator.close = () => {
    if (closed) return null
    let step
    try { step = resume("throw", new GeneratorExit()) }
    catch (error) {
      if (__nekoExcIs(error, GeneratorExit)) return null
      throw error
    }
    if (!step.done) throw new RuntimeError("generator ignored GeneratorExit")
    return step.value ?? null
  }
  return generator
}

function __nekoDelegate(source) {
  const iterator = __nekoIter(source)[Symbol.iterator]()
  const resume = iterator[__nekoResume]
  return {
    [Symbol.iterator]() { return this },
    next(value) {
      if (resume) return resume("next", value)
      if (value != null) throw new AttributeError("iterator has no send method")
      return iterator.next()
    },
    throw(error) {
      if (__nekoExcIs(error, GeneratorExit)) {
        iterator.close?.()
        throw error
      }
      if (resume) return resume("throw", error)
      throw error
    }
  }
}
