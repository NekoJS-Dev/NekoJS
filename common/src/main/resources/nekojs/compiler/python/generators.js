// An exception being handled inside a suspended generator belongs to that
// generator. Restore the caller's state while execution is suspended.
function __nekoGenerator(iterator) {
  let pending = []
  return new __nekoIterator((...args) => {
    const depth = __nekoHandled.length
    __nekoHandled.push(...pending)
    try {
      return iterator.next(...args)
    } catch (error) {
      if (__nekoExcIs(error, StopIteration)) {
        const failure = new RuntimeError("generator raised StopIteration")
        failure.cause = error
        throw failure
      }
      throw error
    } finally {
      pending = __nekoHandled.splice(depth)
    }
  })
}
