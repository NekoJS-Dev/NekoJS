export type NekoAssertOptions = import('node:assert').NekoAssertOptions
export type NekoAssertErrorOptions = import('node:assert').NekoAssertErrorOptions
export type NekoAssertExpected = import('node:assert').NekoAssertExpected
export type NekoSyncFn = import('node:assert').NekoSyncFn
export type NekoMaybeAsyncFn = import('node:assert').NekoMaybeAsyncFn
export type AssertionError = import('node:assert').AssertionError
export type NekoAssert = import('node:assert').NekoAssert

export interface NekoStrictAssert {
  (value: unknown, message?: string): void
  ok: NekoAssert['ok']
  equal: NekoAssert['equal']
  notEqual: NekoAssert['notEqual']
  strictEqual: NekoAssert['strictEqual']
  notStrictEqual: NekoAssert['notStrictEqual']
  deepStrictEqual: NekoAssert['deepStrictEqual']
  notDeepEqual: NekoAssert['notDeepEqual']
  notDeepStrictEqual: NekoAssert['notDeepStrictEqual']
  throws: NekoAssert['throws']
  doesNotThrow: NekoAssert['doesNotThrow']
  rejects: NekoAssert['rejects']
  doesNotReject: NekoAssert['doesNotReject']
  match: NekoAssert['match']
  doesNotMatch: NekoAssert['doesNotMatch']
  ifError: NekoAssert['ifError']
  fail: NekoAssert['fail']
  AssertionError: NekoAssert['AssertionError']
  deepEqual(actual: unknown, expected: unknown, message?: string): void
  default: NekoStrictAssert
}

const base: NekoAssert = require('node:assert')

function strict(value: unknown, message?: string): void { base.ok(value, message) }
const strictAssert: NekoStrictAssert = Object.assign(strict, base, {
  equal: base.strictEqual,
  notEqual: base.notStrictEqual,
  deepEqual: base.deepStrictEqual,
  notDeepEqual: base.notDeepStrictEqual,
  default: strict
})

module.exports = strictAssert
