export interface NekoUtilTypes {
  isPromise(value: unknown): value is Promise<unknown>
  isProxy(_value: unknown): _value is object
  isNativeError(value: unknown): value is Error
  isDate(value: unknown): value is Date
  isRegExp(value: unknown): value is RegExp
  isMap(value: unknown): value is Map<unknown, unknown>
  isSet(value: unknown): value is Set<unknown>
  isWeakMap(value: unknown): value is WeakMap<object, unknown>
  isWeakSet(value: unknown): value is WeakSet<object>
  isArrayBuffer(value: unknown): value is ArrayBuffer
  isSharedArrayBuffer(value: unknown): value is SharedArrayBuffer
  isAnyArrayBuffer(value: unknown): value is ArrayBufferLike
  isTypedArray(value: unknown): value is ArrayBufferView
  isUint8Array(value: unknown): value is Uint8Array
  isDataView(value: unknown): value is DataView
  isArgumentsObject(value: unknown): value is ArrayLike<unknown>
  isBoxedPrimitive(value: unknown): value is object
  isBooleanObject(value: unknown): value is Boolean
  isNumberObject(value: unknown): value is Number
  isStringObject(value: unknown): value is String
  isSymbolObject(value: unknown): value is Symbol
  isBigIntObject(value: unknown): value is BigInt
}

export interface NekoUtilModule {
  format(format: unknown, ...args: unknown[]): string
  readonly inspect: NekoInspect
  promisify(fn: Function): Function
  callbackify(fn: Function): Function
  deprecate<T extends Function>(fn: T, message: string, code?: string): T
  inherits(ctor: Function, superCtor: Function): void
  isDeepStrictEqual(left: unknown, right: unknown): boolean
  debuglog(_section?: unknown): Function
  readonly types: NekoUtilTypes
}

interface NekoUtilHost {
  structuredClone?: (value: unknown) => unknown
}
const host = globalThis as unknown as NekoUtilHost
const inspectCustom = Symbol.for('nodejs.util.inspect.custom')

function format(format: unknown, ...args: unknown[]): string {
  if (typeof format !== 'string') return [format, ...args].map(String).join(' ')
  let index = 0
  return (format as string).replace(/%[sdjifoO%]/g, token => {
    if (token === '%%') return '%'
    if (index >= args.length) return token
    const value = args[index++]
    if (token === '%j') {
      try { return JSON.stringify(value) } catch { return '[Circular]' }
    }
    return String(value)
  }) + (index < args.length ? ' ' + args.slice(index).map(String).join(' ') : '')
}

export interface NekoInspect {
  (value: unknown): string
  readonly custom: symbol
}
type AnyMap = Map<unknown, unknown>
type AnyWeakMap = WeakMap<object, unknown>

const inspect: NekoInspect = Object.assign(function inspect(value: unknown): string {
  if (value && typeof (value as any)[inspectCustom] === 'function') return String((value as any)[inspectCustom]())
  try { return JSON.stringify(value, null, 2) } catch { return String(value) }
}, { custom: inspectCustom })

function promisify(fn: Function): Function {
  return function promisified(this: unknown, ...args: unknown[]): Promise<unknown> {
    return new Promise((resolve, reject) => fn.call(this, ...args, (err: unknown, value: unknown) => {
      if (err) reject(err)
      else resolve(value)
    }))
  }
}

function callbackify(fn: Function): Function {
  return function callbackified(this: unknown, ...args: unknown[]): void {
    const cb = args.pop() as Function
    Promise.resolve(fn.call(this, ...args)).then(value => cb.call(this, null, value), err => cb.call(this, err))
  }
}

function deprecate<T extends Function>(fn: T, message: string, code?: string): T {
  let warned = false
  return function deprecated(this: unknown, ...args: unknown[]): unknown {
    if (!warned) {
      warned = true
      if (typeof console !== 'undefined' && typeof console.warn === 'function') console.warn(code ? `[${code}] ${message}` : message)
    }
    return (fn as any).apply(this, args)
  } as unknown as T
}

function inherits(ctor: Function, superCtor: Function): void {
  if (typeof ctor !== 'function') throw new TypeError('ctor must be a function')
  if (typeof superCtor !== 'function') throw new TypeError('superCtor must be a function')
  ;(ctor as any).super_ = superCtor
  ctor.prototype = Object.create(superCtor.prototype, {
    constructor: { value: ctor, enumerable: false, writable: true, configurable: true }
  })
}

function debuglog(_section?: unknown): Function {
  return function noopDebuglog(): void {}
}

function isDeepStrictEqual(left: unknown, right: unknown): boolean {
  return deepStrictEqualWithCycleGuard(left, right, new WeakMap())
}

// Break recursion when the same pair has already been compared.
function deepStrictEqualWithCycleGuard(left: unknown, right: unknown, seen: WeakMap<object, object[]>): boolean {
  if (Object.is(left, right)) return true
  if (typeof left !== typeof right) return false
  if (left === null || right === null) return false
  if (typeof left !== 'object') return false
  if ((left as object).constructor !== (right as object).constructor) return false
  const leftObject = left as object
  const rightObject = right as object
  const counterparts = seen.get(leftObject)
  if (counterparts && counterparts.indexOf(rightObject) >= 0) return true
  if (counterparts) counterparts.push(rightObject)
  else seen.set(leftObject, [rightObject])
  if (left instanceof Date) return Object.is((left as Date).getTime(), (right as Date).getTime())
  if (left instanceof RegExp) return String(left) === String(right)
  if (left instanceof Map) {
    if (left.size !== (right as Map<unknown, unknown>).size) return false
    for (const [key, value] of left) {
      if (!(right as Map<unknown, unknown>).has(key) || !deepStrictEqualWithCycleGuard(value, (right as Map<unknown, unknown>).get(key), seen)) return false
    }
    return true
  }
  if (left instanceof Set) {
    if (left.size !== (right as Set<unknown>).size) return false
    for (const value of left) if (!(right as Set<unknown>).has(value)) return false
    return true
  }
  if (ArrayBuffer.isView(left)) {
    if (!ArrayBuffer.isView(right) || left.byteLength !== (right as ArrayBufferView).byteLength) return false
    const leftBytes = new Uint8Array(left.buffer, left.byteOffset, left.byteLength)
    const rightBytes = new Uint8Array((right as any).buffer, (right as any).byteOffset, (right as any).byteLength)
    for (let i = 0; i < leftBytes.length; i++) if (!Object.is(leftBytes[i], rightBytes[i])) return false
    return true
  }
  const leftKeys = Reflect.ownKeys(left as object)
  const rightKeys = Reflect.ownKeys(right as object)
  if (leftKeys.length !== rightKeys.length) return false
  for (const key of leftKeys) {
    if (!Object.prototype.hasOwnProperty.call(right, key)) return false
    if (!deepStrictEqualWithCycleGuard((left as any)[key], (right as any)[key], seen)) return false
  }
  return true
}

function isArgumentsObject(value: unknown): value is ArrayLike<unknown> {
  return Object.prototype.toString.call(value) === '[object Arguments]'
}

type NekoCloneSeen = Map<unknown, unknown>
const nativeClone = host.structuredClone

// Preserve cycles and shared references while cloning supported values.
function cloneValue(value: unknown, seen: NekoCloneSeen): unknown {
  if (value === null || typeof value !== 'object') {
    if (typeof value === 'function') throw new TypeError('#<Function> could not be cloned.')
    return value
  }
  if (seen.has(value)) return seen.get(value)
  if (value instanceof Date) {
    const copy = new Date((value as Date).getTime())
    seen.set(value, copy)
    return copy
  }
  if (value instanceof RegExp) {
    const copy = new RegExp((value as RegExp).source, (value as RegExp).flags)
    seen.set(value, copy)
    return copy
  }
  if (value instanceof ArrayBuffer) {
    const copy = value.slice(0)
    seen.set(value, copy)
    return copy
  }
  if (typeof SharedArrayBuffer !== 'undefined' && value instanceof SharedArrayBuffer) {
    // Only the host can wrap the same shared memory in a distinct SharedArrayBuffer.
    const copy = typeof nativeClone === 'function' ? nativeClone(value) : value
    seen.set(value, copy)
    return copy
  }
  if (value instanceof Map) {
    const copy = new Map()
    seen.set(value, copy)
    for (const entry of value as Map<unknown, unknown>) {
      copy.set(cloneValue(entry[0], seen), cloneValue(entry[1], seen))
    }
    return copy
  }
  if (value instanceof Set) {
    const copy = new Set()
    seen.set(value, copy)
    for (const item of value as Set<unknown>) copy.add(cloneValue(item, seen))
    return copy
  }
  if (ArrayBuffer.isView(value)) {
    const ctor = (value as object).constructor as NekoTypedArrayCtor
    const buffer = cloneValue(value.buffer, seen) as ArrayBufferLike
    let copy: unknown
    if (value instanceof DataView) copy = new DataView(buffer, value.byteOffset, value.byteLength)
    else copy = new ctor(buffer, value.byteOffset, (value as Uint8Array).length)
    seen.set(value, copy)
    return copy
  }
  if (Array.isArray(value)) {
    const copy: unknown[] = []
    seen.set(value, copy)
    for (const item of value) copy.push(cloneValue(item, seen))
    return copy
  }
  const copy = Object.create(Object.getPrototypeOf(value))
  seen.set(value, copy)
  for (const key of Reflect.ownKeys(value)) {
    const descriptor = Reflect.getOwnPropertyDescriptor(value, key)
    if (!descriptor) continue
    if ('value' in descriptor) descriptor.value = cloneValue(descriptor.value, seen)
    Reflect.defineProperty(copy, key, descriptor)
  }
  return copy
}

interface NekoTypedArrayCtor { new (buffer: ArrayBufferLike, offset: number, length: number): unknown }

function structuredClone(value: unknown): unknown {
  return cloneValue(value, new Map())
}

function objectTag(value: unknown): string {
  return Object.prototype.toString.call(value)
}

function isBoxedPrimitive(value: unknown): value is object {
  const tag = objectTag(value)
  return tag === '[object Boolean]' || tag === '[object Number]' || tag === '[object String]' || tag === '[object Symbol]' || tag === '[object BigInt]'
}

const util: NekoUtilModule = {
  format,
  inspect,
  promisify,
  callbackify,
  deprecate,
  inherits,
  isDeepStrictEqual,
  debuglog,
  types: {
    isPromise: (value: unknown): value is Promise<unknown> => !!(value && typeof (value as any).then === 'function'),
    isProxy: (_value: unknown): _value is object => false,
    isNativeError: (value: unknown): value is Error => value instanceof Error,
    isDate: (value: unknown): value is Date => value instanceof Date,
    isRegExp: (value: unknown): value is RegExp => value instanceof RegExp,
    isMap: (value: unknown): value is AnyMap => value instanceof Map,
    isSet: (value: unknown): value is Set<unknown> => value instanceof Set,
    isWeakMap: (value: unknown): value is AnyWeakMap => value instanceof WeakMap,
    isWeakSet: (value: unknown): value is WeakSet<object> => value instanceof WeakSet,
    isArrayBuffer: (value: unknown): value is ArrayBuffer => value instanceof ArrayBuffer,
    isSharedArrayBuffer: (value: unknown): value is SharedArrayBuffer => typeof SharedArrayBuffer !== 'undefined' && value instanceof SharedArrayBuffer,
    isAnyArrayBuffer: (value: unknown): value is ArrayBufferLike => value instanceof ArrayBuffer || (typeof SharedArrayBuffer !== 'undefined' && value instanceof SharedArrayBuffer),
    isTypedArray: (value: unknown): value is ArrayBufferView => ArrayBuffer.isView(value) && !(value instanceof DataView),
    isUint8Array: (value: unknown): value is Uint8Array => value instanceof Uint8Array,
    isDataView: (value: unknown): value is DataView => value instanceof DataView,
    isArgumentsObject,
    isBoxedPrimitive,
    isBooleanObject: (value: unknown): value is Boolean => objectTag(value) === '[object Boolean]',
    isNumberObject: (value: unknown): value is Number => objectTag(value) === '[object Number]',
    isStringObject: (value: unknown): value is String => objectTag(value) === '[object String]',
    isSymbolObject: (value: unknown): value is Symbol => objectTag(value) === '[object Symbol]',
    isBigIntObject: (value: unknown): value is BigInt => objectTag(value) === '[object BigInt]'
  }
}

module.exports = util
host.structuredClone = structuredClone
