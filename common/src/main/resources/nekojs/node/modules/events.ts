export interface EventEmitter {
  on(name: string | symbol, listener: NekoEventListener): this
  addListener(name: string | symbol, listener: NekoEventListener): this
  prependListener(name: string | symbol, listener: NekoEventListener): this
  once(name: string | symbol, listener: NekoEventListener): this
  prependOnceListener(name: string | symbol, listener: NekoEventListener): this
  off(name: string | symbol, listener: NekoEventListener): this
  removeListener(name: string | symbol, listener: NekoEventListener): this
  emit(name: string | symbol, ...args: unknown[]): boolean
  listeners(name: string | symbol): NekoEventListener[]
  rawListeners(name: string | symbol): NekoEventListener[]
  listenerCount(name: string | symbol): number
  eventNames(): Array<string | symbol>
  setMaxListeners(value: number): this
  getMaxListeners(): number
  removeAllListeners(name?: string | symbol): this
}

export interface EventEmitterConstructor {
  defaultMaxListeners: number
  readonly errorMonitor: symbol
  listenerCount(emitter: EventEmitter, name: string | symbol): number
  new (): EventEmitter
}

export interface NekoEventsModule {
  readonly EventEmitter: EventEmitterConstructor
  readonly errorMonitor: symbol
  defaultMaxListeners: number
  once(emitter: EventEmitter, name: string | symbol): Promise<unknown[]>
  on(emitter: EventEmitter, name: string | symbol): AsyncIterableIterator<unknown[]>
  listenerCount(emitter: EventEmitter, name: string | symbol): number
}

export type NekoEventListener = (...args: unknown[]) => void

// Observe errors without preventing an unhandled error from being thrown.
const errorMonitor = Symbol.for('events.errorMonitor')

const EventEmitter = class EventEmitter {
  private _events: Record<string | symbol, NekoEventListener[]>
  private _maxListeners: number | undefined

  constructor() {
    this._events = Object.create(null)
    this._maxListeners = undefined
  }

  on(name: string | symbol, listener: NekoEventListener): this { return this.addListener(name, listener) }

  addListener(name: string | symbol, listener: NekoEventListener): this {
    checkListener(listener)
    ;(this._events[name] ||= []).push(listener)
    this.warnIfExceeded(name)
    return this
  }

  prependListener(name: string | symbol, listener: NekoEventListener): this {
    checkListener(listener)
    ;(this._events[name] ||= []).unshift(listener)
    this.warnIfExceeded(name)
    return this
  }

  private warnIfExceeded(name: string | symbol): void {
    const max = this.getMaxListeners()
    if (!Number.isFinite(max) || max <= 0) return
    const list = this._events[name]
    if (list && list.length > max && !(list as unknown as Record<string, boolean>).warned) {
      ;(list as unknown as Record<string, boolean>).warned = true
      if (typeof console !== 'undefined' && typeof console.error === 'function') {
        console.error(`NekoJS warning: possible EventEmitter memory leak detected. ${list.length} ${String(name)} listeners added. Use emitter.setMaxListeners() to increase the limit.`)
      }
    }
  }

  private onceWrapper(name: string | symbol, listener: NekoEventListener): NekoEventListener {
    checkListener(listener)
    let fired = false
    const wrap: NekoEventListener = (...args: unknown[]): void => {
      if (fired) return
      fired = true
      this.off(name, wrap)
      listener.apply(this, args)
    }
    ;(wrap as unknown as Record<string, NekoEventListener>).listener = listener
    return wrap
  }

  once(name: string | symbol, listener: NekoEventListener): this {
    return this.on(name, this.onceWrapper(name, listener))
  }

  prependOnceListener(name: string | symbol, listener: NekoEventListener): this {
    return this.prependListener(name, this.onceWrapper(name, listener))
  }

  off(name: string | symbol, listener: NekoEventListener): this { return this.removeListener(name, listener) }

  removeListener(name: string | symbol, listener: NekoEventListener): this {
    const list = this._events[name]
    if (!list) return this
    const i = list.findIndex(candidate => candidate === listener || (candidate as unknown as Record<string, NekoEventListener>).listener === listener)
    if (i >= 0) list.splice(i, 1)
    if (list.length === 0) delete this._events[name]
    // Allow a new warning after the listener count drops back below the limit.
    else delete (list as unknown as Record<string, boolean>).warned
    return this
  }

  emit(name: string | symbol, ...args: unknown[]): boolean {
    if (name === 'error' && this._events[errorMonitor]) this.emit(errorMonitor, ...args)
    const list = this._events[name]
    if ((!list || list.length === 0) && name === 'error') {
      const error = args[0]
      if (error instanceof Error) throw error
      throw new Error('Unhandled error.' + (error === undefined ? '' : ' ' + String(error)))
    }
    if (!list || list.length === 0) return false
    for (const listener of [...list]) listener.apply(this, args)
    return true
  }

  listeners(name: string | symbol): NekoEventListener[] {
    return (this._events[name] || []).map(listener => (listener as unknown as Record<string, NekoEventListener>).listener || listener)
  }

  rawListeners(name: string | symbol): NekoEventListener[] {
    return [...(this._events[name] || [])]
  }

  listenerCount(name: string | symbol): number {
    return (this._events[name] || []).length
  }

  eventNames(): Array<string | symbol> {
    return Reflect.ownKeys(this._events).filter(name => (this._events[name] || []).length > 0)
  }

  setMaxListeners(value: number): this {
    const max = Number(value)
    if (Number.isNaN(max) || max < 0) throw new RangeError('n must be a non-negative number')
    this._maxListeners = max
    return this
  }

  getMaxListeners(): number {
    return this._maxListeners === undefined ? EventEmitter.defaultMaxListeners : this._maxListeners
  }

  removeAllListeners(name?: string | symbol): this {
    if (name === undefined) this._events = Object.create(null)
    else delete this._events[name]
    return this
  }

  static defaultMaxListeners: number = 10
  static errorMonitor: symbol = errorMonitor
  static listenerCount(emitter: EventEmitter, name: string | symbol): number { return emitter.listenerCount(name) }
}

function checkListener(listener: NekoEventListener): void {
  if (typeof listener !== 'function') throw new TypeError('listener must be a function')
}

interface NekoEventWaiter {
  resolve(result: IteratorResult<unknown[]>): void
  reject(error: unknown): void
}

function on(emitter: EventEmitter, name: string | symbol): AsyncIterableIterator<unknown[]> {
  const queued: unknown[][] = []
  const waiting: NekoEventWaiter[] = []
  let closed = false
  let failure: { error: unknown } | undefined

  function done(): IteratorResult<unknown[]> {
    return { done: true, value: undefined }
  }

  function push(...args: unknown[]): void {
    if (closed) return
    const waiter = waiting.shift()
    if (waiter) waiter.resolve({ done: false, value: args })
    else queued.push(args)
  }

  function close(): void {
    if (closed) return
    closed = true
    emitter.off(name, push)
    if (name !== 'error') emitter.off('error', fail)
    for (const waiter of waiting) waiter.resolve(done())
    waiting.length = 0
  }

  function fail(error: unknown): void {
    if (closed) return
    const waiter = waiting.shift()
    if (waiter) waiter.reject(error)
    else failure = { error }
    close()
  }

  emitter.on(name, push)
  if (name !== 'error') emitter.on('error', fail)
  return {
    [Symbol.asyncIterator]() { return this },
    next(): Promise<IteratorResult<unknown[]>> {
      const args = queued.shift()
      if (args) return Promise.resolve({ done: false, value: args })
      if (failure) {
        const error = failure.error
        failure = undefined
        return Promise.reject(error)
      }
      if (closed) return Promise.resolve(done())
      return new Promise((resolve, reject) => waiting.push({ resolve, reject }))
    },
    return() {
      close()
      queued.length = 0
      failure = undefined
      return Promise.resolve(done())
    }
  }
}

function oncePromise(emitter: EventEmitter, name: string | symbol): Promise<unknown[]> {
  return new Promise(resolve => emitter.once(name, (...args: unknown[]) => resolve(args)))
}

function listenerCountOf(emitter: EventEmitter, name: string | symbol): number {
  return emitter.listenerCount(name)
}

const events: NekoEventsModule = {
  EventEmitter,
  errorMonitor,
  get defaultMaxListeners(): number { return EventEmitter.defaultMaxListeners },
  set defaultMaxListeners(value: number) { EventEmitter.defaultMaxListeners = Number(value) },
  once: oncePromise,
  on,
  listenerCount: listenerCountOf
}

module.exports = events
