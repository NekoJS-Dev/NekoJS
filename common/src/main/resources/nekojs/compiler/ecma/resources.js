// Capture the disposal method at acquisition. A synchronous fallback for await using
// waits one turn but deliberately ignores any promise returned by Symbol.dispose.
(({Symbol, Object, Error, TypeError, SuppressedError, Reflect, Promise}) => {
  for (const key of ['dispose', 'asyncDispose']) {
    if (Symbol[key] === undefined) Object.defineProperty(Symbol, key, {value: Symbol.for('Symbol.' + key)});
  }
  const Suppressed = SuppressedError ?? class SuppressedError extends Error {
    constructor(error, suppressed) {
      super('An error was suppressed during disposal');
      Object.defineProperties(this, {
        name: {value:'SuppressedError', configurable:true, writable:true},
        error: {value:error, configurable:true, writable:true},
        suppressed: {value:suppressed, configurable:true, writable:true}
      });
    }
  };
  return () => {
    const stack = [];
    let failed = false, pending;
    function fail(error) {
      pending = failed ? new Suppressed(error, pending) : error;
      failed = true;
    }
    function add(value, async = false) {
      if (value == null) {
        if (async) stack.push({async});
        return value;
      }
      if (typeof value !== 'object' && typeof value !== 'function') throw new TypeError('Expected a disposable object');
      const awaited = async ? value[Symbol.asyncDispose] : undefined;
      const method = awaited ?? value[Symbol.dispose];
      if (typeof method !== 'function') throw new TypeError('Object is not disposable');
      stack.push({value, method, async, fallback: awaited == null});
      return value;
    }
    function close() {
      while (stack.length) {
        const entry = stack.pop();
        let result;
        try {
          if (entry.method) result = Reflect.apply(entry.method, entry.value, []);
        } catch (error) {
          fail(error);
        }
        if (entry.async) return Promise.resolve(entry.fallback ? undefined : result)
          .then(close, error => { fail(error); return close(); });
      }
      if (failed) throw pending;
    }
    return {add, fail, close};
  };
})
