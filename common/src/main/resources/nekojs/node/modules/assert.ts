;(function () {
  interface NekoAssertHost {
    __nekoNodeDefine(ids: string[], value: unknown): void
  }

  interface NekoAssertOptions {
    message?: string
    actual?: unknown
    expected?: unknown
    operator?: string
  }

  interface NekoAssertErrorOptions extends NekoAssertOptions {}

  type NekoAssertExpected = RegExp | (new (...args: unknown[]) => Error) | ((error: unknown) => boolean) | Record<string, unknown>
  type NekoSyncFn = () => unknown
  type NekoMaybeAsyncFn = (() => unknown) | Promise<unknown>
  type NekoErrorCtor = new (...args: unknown[]) => Error
  type NekoErrorPredicate = (error: unknown) => boolean

  interface NekoAssert {
    (value: unknown, message?: string): void
    ok(value: unknown, message?: string): void
    equal(actual: unknown, expected: unknown, message?: string): void
    notEqual(actual: unknown, expected: unknown, message?: string): void
    strictEqual(actual: unknown, expected: unknown, message?: string): void
    notStrictEqual(actual: unknown, expected: unknown, message?: string): void
    deepEqual(actual: unknown, expected: unknown): boolean
    deepStrictEqual(actual: unknown, expected: unknown, message?: string): void
    notDeepEqual(actual: unknown, expected: unknown, message?: string): void
    notDeepStrictEqual(actual: unknown, expected: unknown, message?: string): void
    throws(fn: NekoSyncFn, expected?: NekoAssertExpected | string, message?: string): unknown
    doesNotThrow(fn: NekoSyncFn, expected?: NekoAssertExpected | string, message?: string): void
    rejects(fn: NekoMaybeAsyncFn, expected?: NekoAssertExpected | string, message?: string): Promise<unknown>
    doesNotReject(fn: NekoMaybeAsyncFn, expected?: NekoAssertExpected | string, message?: string): Promise<void>
    match(value: unknown, regexp: RegExp, message?: string): void
    doesNotMatch(value: unknown, regexp: RegExp, message?: string): void
    ifError(value: unknown): void
    fail(actual?: unknown, expected?: unknown, message?: string, operator?: string): void
    AssertionError: typeof AssertionError
    default: NekoAssert
  }

  class AssertionError extends Error {
    name: string
    code: string
    actual: unknown
    expected: unknown
    operator: string | undefined
    generatedMessage: boolean

    constructor(options: NekoAssertErrorOptions = {}) {
      const message = options.message || defaultMessage(options.actual, options.expected, options.operator)
      super(message)
      this.name = 'AssertionError'
      this.code = 'ERR_ASSERTION'
      this.actual = options.actual
      this.expected = options.expected
      this.operator = options.operator
      this.generatedMessage = !options.message
    }
  }

  function defaultMessage(actual: unknown, expected: unknown, operator: string | undefined): string {
    if (operator === 'ok') return `${inspect(actual)} == true`
    return `${inspect(actual)} ${operator || '=='} ${inspect(expected)}`
  }

  function inspect(value: unknown): string {
    try {
      if (typeof value === 'string') return `'${value}'`
      return JSON.stringify(value)
    } catch (_) {
      return String(value)
    }
  }

  function fail(actual?: unknown, expected?: unknown, message?: string, operator?: string): void {
    throw new AssertionError({ actual, expected, message, operator })
  }

  function ok(value: unknown, message?: string): void {
    if (!value) fail(value, true, message, 'ok')
  }

  function equal(actual: unknown, expected: unknown, message?: string): void {
    if (actual != expected) fail(actual, expected, message, '==')
  }

  function notEqual(actual: unknown, expected: unknown, message?: string): void {
    if (actual == expected) fail(actual, expected, message, '!=')
  }

  function strictEqual(actual: unknown, expected: unknown, message?: string): void {
    if (!Object.is(actual, expected)) fail(actual, expected, message, '===')
  }

  function notStrictEqual(actual: unknown, expected: unknown, message?: string): void {
    if (Object.is(actual, expected)) fail(actual, expected, message, '!==')
  }

  function deepStrictEqual(actual: unknown, expected: unknown, message?: string): void {
    if (!isDeepStrictEqualValues(actual, expected, activePairs())) fail(actual, expected, message, 'deepStrictEqual')
  }

  function notDeepStrictEqual(actual: unknown, expected: unknown, message?: string): void {
    if (isDeepStrictEqualValues(actual, expected, activePairs())) fail(actual, expected, message, 'notDeepStrictEqual')
  }

  function notDeepEqual(actual: unknown, expected: unknown, message?: string): void {
    if (isLooseDeepEqual(actual, expected, new WeakMap())) fail(actual, expected, message, 'notDeepEqual')
  }

  /** Node 宽松 deepEqual：原始值按 == 强制转换比较，结构按形状比较（不比较原型）。 */
  function deepEqual(a: unknown, b: unknown): boolean {
    return isLooseDeepEqual(a, b, new WeakMap())
  }

  type NekoSeenPairs = WeakMap<object, object[]>

  function seenBefore(seen: NekoSeenPairs, a: object, b: object): boolean {
    const counterparts = seen.get(a)
    if (counterwiseHas(counterparts, b)) return true
    if (counterparts) counterparts.push(b)
    else seen.set(a, [b])
    return false
  }

  function counterwiseHas(counterparts: object[] | undefined, b: object): boolean {
    return !!counterparts && counterparts.indexOf(b) >= 0
  }

  interface NekoActivePairs { left: WeakMap<object, object>; right: WeakMap<object, object> }
  type NekoCollection = Map<unknown, unknown> | Set<unknown>

  function activePairs(): NekoActivePairs {
    return { left: new WeakMap(), right: new WeakMap() }
  }

  function equalCollection(a: NekoCollection, b: NekoCollection, seen: NekoActivePairs): boolean {
    if (a.size !== b.size) return false
    // Primitive keys have a direct lookup. Structural keys must match one-to-one,
    // including their associated values when a map has several equal-looking keys.
    const structural = (key: unknown) => key !== null && typeof key === 'object'
    const remaining = Array.from(b.entries()).filter(entry => structural(entry[0]))
    for (const [key, value] of a.entries()) {
      if (!structural(key)) {
        if (!b.has(key)) return false
        if (b instanceof Map && !isDeepStrictEqualValues(value, b.get(key), seen)) return false
        continue
      }
      const index = remaining.findIndex(entry => isDeepStrictEqualValues(key, entry[0], seen)
        && (!(a instanceof Map) || isDeepStrictEqualValues(value, entry[1], seen)))
      if (index < 0) return false
      remaining.splice(index, 1)
    }
    return true
  }

  function isDeepStrictEqualValues(a: unknown, b: unknown, seen: NekoActivePairs): boolean {
    if (Object.is(a, b)) return true
    if (!a || !b || typeof a !== 'object' || typeof b !== 'object') return false
    if (Object.getPrototypeOf(a) !== Object.getPrototypeOf(b)) return false
    if (Array.isArray(a) !== Array.isArray(b)) return false
    if (seen.left.has(a) || seen.right.has(b)) return seen.left.get(a) === b && seen.right.get(b) === a
    seen.left.set(a, b)
    seen.right.set(b, a)
    try {
      return equalContents(a, b, seen)
    } finally {
      // A failed candidate must not make the next unordered comparison succeed.
      seen.left.delete(a)
      seen.right.delete(b)
    }
  }

  function binaryBytes(value: object): Uint8Array | undefined {
    if (value instanceof DataView) return new Uint8Array(value.buffer, value.byteOffset, value.byteLength)
    if (value instanceof ArrayBuffer || (typeof SharedArrayBuffer !== 'undefined' && value instanceof SharedArrayBuffer)) {
      return new Uint8Array(value)
    }
    return undefined
  }

  function equalContents(a: object, b: object, seen: NekoActivePairs): boolean {
    if (a instanceof Date) return Object.is((a as Date).getTime(), (b as Date).getTime())
    if (a instanceof RegExp) return String(a) === String(b)
    if ((a instanceof Map || a instanceof Set) && !equalCollection(a, b as NekoCollection, seen)) return false
    const left = binaryBytes(a), right = binaryBytes(b)
    if (left || right) {
      if (!left || !right || left.length !== right.length) return false
      for (let i = 0; i < left.length; i++) {
        if (left[i] !== right[i]) return false
      }
    }
    if (Array.isArray(a)) {
      if ((a as unknown[]).length !== (b as unknown[]).length) return false
      for (let i = 0; i < (a as unknown[]).length; i++) {
        if (!isDeepStrictEqualValues((a as unknown[])[i], (b as unknown[])[i], seen)) return false
      }
      return true
    }
    const aKeys = Object.keys(a)
    const bKeys = Object.keys(b)
    if (aKeys.length !== bKeys.length) return false
    for (const key of aKeys) {
      if (!Object.prototype.hasOwnProperty.call(b, key) || !isDeepStrictEqualValues((a as Record<string, unknown>)[key], (b as Record<string, unknown>)[key], seen)) return false
    }
    return true
  }

  function isLooseDeepEqual(a: unknown, b: unknown, seen: NekoSeenPairs): boolean {
    if (a == null && b == null) return true
    if (typeof a !== 'object' || typeof b !== 'object' || a === null || b === null) return a == b
    if (seenBefore(seen, a, b)) return true
    if (Array.isArray(a) !== Array.isArray(b)) return false
    if (a instanceof Date) return (a as Date).getTime() == (b as Date).getTime()
    if (a instanceof RegExp) return String(a) === String(b)
    const aKeys = Object.keys(a)
    const bKeys = Object.keys(b)
    if (aKeys.length !== bKeys.length) return false
    for (const key of aKeys) {
      if (!Object.prototype.hasOwnProperty.call(b, key) || !isLooseDeepEqual((a as Record<string, unknown>)[key], (b as Record<string, unknown>)[key], seen)) return false
    }
    return true
  }

  function throws(fn: NekoSyncFn, expected?: NekoAssertExpected | string, message?: string): unknown {
    if (typeof expected === 'string') {
      if (message === undefined) message = expected
      expected = undefined
    }
    if (typeof fn !== 'function') fail(fn, 'function', message, 'throws')
    try {
      fn()
    } catch (error) {
      if (expected && !matchesExpected(error, expected)) {
        throw error
      }
      return error
    }
    fail(undefined, expected || 'exception', message, 'throws')
  }

  function doesNotThrow(fn: NekoSyncFn, expected?: NekoAssertExpected | string, message?: string): void {
    if (typeof expected === 'string') {
      if (message === undefined) message = expected
      expected = undefined
    }
    if (typeof fn !== 'function') fail(fn, 'function', message, 'doesNotThrow')
    try {
      fn()
    } catch (error) {
      if (expected && !matchesExpected(error, expected)) throw error
      const reason = (error && (error as Error).message) || error
      fail(error, undefined, message || `Got unwanted exception: ${reason}`, 'doesNotThrow')
    }
  }

  /** fn 同步抛错按 rejection 处理（Node 语义），而非同步抛给调用方。 */
  function toMaybePromise(fn: NekoMaybeAsyncFn): unknown {
    try {
      const invocable = fn as NekoSyncFn
      return typeof fn === 'function' ? invocable() : fn
    } catch (error) {
      return Promise.reject(error)
    }
  }

  function rejects(fn: NekoMaybeAsyncFn, expected?: NekoAssertExpected | string, message?: string): Promise<unknown> {
    if (typeof expected === 'string') {
      if (message === undefined) message = expected
      expected = undefined
    }
    const promise = toMaybePromise(fn)
    return Promise.resolve(promise).then(
      () => fail(undefined, expected || 'rejection', message, 'rejects'),
      (error: unknown) => {
        if (expected && !matchesExpected(error, expected)) throw error
        return error
      }
    )
  }

  function doesNotReject(fn: NekoMaybeAsyncFn, expected?: NekoAssertExpected | string, message?: string): Promise<void> {
    if (typeof expected === 'string') {
      if (message === undefined) message = expected
      expected = undefined
    }
    const promise = toMaybePromise(fn)
    return Promise.resolve(promise).then(() => undefined, (error: unknown) => {
      if (expected && !matchesExpected(error, expected)) throw error
      const reason = (error && (error as Error).message) || error
      fail(error, undefined, message || `Got unwanted rejection: ${reason}`, 'doesNotReject')
    })
  }

  function matchesExpected(error: unknown, expected: NekoAssertExpected): boolean {
    if (expected instanceof RegExp) return expected.test(String((error && (error as Error).message) || error))
    if (typeof expected === 'function') {
      if (expected.prototype && error instanceof (expected as NekoErrorCtor)) return true
      if (expected === Error || expected.prototype instanceof Error) return false
      return (expected as NekoErrorPredicate)(error) === true
    }
    if (expected && typeof expected === 'object') {
      if (error === null || (typeof error !== 'object' && typeof error !== 'function')) return false
      const keys = new Set(Object.keys(expected))
      if (expected instanceof Error) {
        keys.add('name')
        keys.add('message')
      }
      for (const key of keys) {
        if (!(key in error)) return false
        const expectedValue = (expected as Record<string, unknown>)[key]
        const actualValue = (error as Record<string, unknown>)[key]
        if (expectedValue instanceof RegExp) {
          if (!expectedValue.test(String(actualValue))) return false
        } else if (!isDeepStrictEqualValues(actualValue, expectedValue, activePairs())) {
          return false
        }
      }
      return true
    }
    return true
  }

  function match(value: unknown, regexp: RegExp, message?: string): void {
    if (!(regexp instanceof RegExp)) fail(regexp, 'RegExp', message, 'match')
    if (!regexp.test(String(value))) fail(String(value), regexp, message, 'match')
  }

  function doesNotMatch(value: unknown, regexp: RegExp, message?: string): void {
    if (!(regexp instanceof RegExp)) fail(regexp, 'RegExp', message, 'doesNotMatch')
    if (regexp.test(String(value))) fail(String(value), regexp, message, 'doesNotMatch')
  }

  function ifError(value: unknown): void {
    if (value) throw value
  }

  function assert(value: unknown, message?: string): void { ok(value, message) }
  Object.assign(assert, {
    AssertionError,
    fail,
    ok,
    equal,
    notEqual,
    strictEqual,
    notStrictEqual,
    deepEqual,
    deepStrictEqual,
    notDeepEqual,
    notDeepStrictEqual,
    throws,
    doesNotThrow,
    rejects,
    doesNotReject,
    match,
    doesNotMatch,
    ifError
  })
  const assertModule = assert as NekoAssert
  assertModule.default = assertModule

  function strict(value: unknown, message?: string): void { ok(value, message) }
  Object.assign(strict, assert, {
    equal: strictEqual,
    notEqual: notStrictEqual,
    deepEqual: deepStrictEqual,
    notDeepEqual: notDeepStrictEqual,
    default: strict
  })
  const host = globalThis as unknown as NekoAssertHost
  host.__nekoNodeDefine(['assert', 'node:assert'], assertModule)
  host.__nekoNodeDefine(['assert/strict', 'node:assert/strict'], strict)
})()
