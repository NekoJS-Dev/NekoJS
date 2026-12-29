export interface NekoTimersPromisesModule {
  setTimeout<T = undefined>(delay?: number, value?: T): Promise<T>
  setImmediate<T = undefined>(value?: T): Promise<T>
  setInterval<T = undefined>(delay: number, value?: T): AsyncIterable<T>
}

const timers = require('node:timers')

const timerPromises: NekoTimersPromisesModule = {
  setTimeout: <T = undefined>(delay?: number, value?: T): Promise<T> => new Promise<T>(resolve => timers.setTimeout(() => resolve(value), delay)),
  setImmediate: <T = undefined>(value?: T): Promise<T> => new Promise<T>(resolve => timers.setImmediate(() => resolve(value))),
  setInterval: async function * <T = undefined>(delay: number, value?: T): AsyncIterable<T> {
    const queue: T[] = []
    let resume
    const id = timers.setInterval(() => {
      if (resume) {
        const next = resume
        resume = undefined
        next(value)
      } else {
        queue.push(value)
      }
    }, delay)
    try {
      while (true) {
        if (queue.length > 0) {
          yield queue.shift()
        } else {
          yield await new Promise<T>(resolve => { resume = resolve })
        }
      }
    } finally {
      timers.clearInterval(id)
    }
  }
}

module.exports = timerPromises
