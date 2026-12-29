export interface NekoTimersModule {
  setTimeout(callback: TimerCallback, delay?: number, ...args: unknown[]): NekoTimerId
  clearTimeout(id: unknown): void
  setInterval(callback: TimerCallback, delay?: number, ...args: unknown[]): NekoTimerId
  clearInterval(id: unknown): void
  setImmediate(callback: TimerCallback, ...args: unknown[]): NekoTimerId
  clearImmediate(id: unknown): void
}

const { runtime } = globalThis.__nekoNodeInternal

// The host returns numeric timer IDs.
export type NekoTimerId = number
export type TimerCallback = (...args: unknown[]) => void

const timers: NekoTimersModule = {
  setTimeout: (callback: TimerCallback, delay?: number, ...args: unknown[]): NekoTimerId => runtime.timers().setTimeout(callback, Number(delay) || 0, ...args),
  clearTimeout: (id: unknown): void => { runtime.timers().clearTimeout(Number(id)) },
  setInterval: (callback: TimerCallback, delay?: number, ...args: unknown[]): NekoTimerId => runtime.timers().setInterval(callback, Number(delay) || 0, ...args),
  clearInterval: (id: unknown): void => { runtime.timers().clearInterval(Number(id)) },
  setImmediate: (callback: TimerCallback, ...args: unknown[]): NekoTimerId => runtime.timers().setImmediate(callback, ...args),
  clearImmediate: (id: unknown): void => { runtime.timers().clearImmediate(Number(id)) }
}

globalThis.__nekoNodeTimers = timers
module.exports = timers

globalThis.setTimeout = timers.setTimeout
globalThis.clearTimeout = timers.clearTimeout
globalThis.setInterval = timers.setInterval
globalThis.clearInterval = timers.clearInterval
globalThis.setImmediate = timers.setImmediate
globalThis.clearImmediate = timers.clearImmediate
