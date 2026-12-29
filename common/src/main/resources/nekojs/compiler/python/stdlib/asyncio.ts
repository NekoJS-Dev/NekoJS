export interface PythonAsync {
  sleep<T = null>(delay: number, result?: T): Promise<T>
  gather<T>(...tasks: PromiseLike<T>[]): Promise<T[]>
  iscoroutine(value: unknown): boolean
}

// Delayed tasks use the owning generation's timer queue. No extra event loop
// or host thread is created to run guest callbacks.
const timers = require('node:timers/promises')
const asyncio: PythonAsync = {
  sleep(delay, result = null) {
    if (typeof delay !== 'number' || !Number.isFinite(delay)) throw new TypeError('Expected a finite delay in seconds')
    if (delay <= 0) return Promise.resolve(result)
    return timers.setTimeout(Math.ceil(delay * 1000), result)
  },
  gather(...tasks) {
    if (tasks.some(task => typeof task?.then !== 'function')) throw new TypeError('Expected awaitable tasks')
    return Promise.all(tasks)
  },
  iscoroutine(value) {
    return value instanceof Promise
  }
}
module.exports = asyncio
