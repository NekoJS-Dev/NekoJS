declare module 'node:timers' {
    export type NekoTimerId = number;
    export type TimerCallback = (...args: unknown[]) => void;

    export function setTimeout(callback: TimerCallback, delay?: number, ...args: unknown[]): NekoTimerId;
    export function clearTimeout(id: unknown): void;
    export function setInterval(callback: TimerCallback, delay?: number, ...args: unknown[]): NekoTimerId;
    export function clearInterval(id: unknown): void;
    export function setImmediate(callback: TimerCallback, ...args: unknown[]): NekoTimerId;
    export function clearImmediate(id: unknown): void;

    export interface NekoTimersModule {
        setTimeout: typeof setTimeout;
        clearTimeout: typeof clearTimeout;
        setInterval: typeof setInterval;
        clearInterval: typeof clearInterval;
        setImmediate: typeof setImmediate;
        clearImmediate: typeof clearImmediate;
    }

    const __nekoNodeDefaultExport: NekoTimersModule;
    export default __nekoNodeDefaultExport;
}

declare module 'timers' {
    export * from 'node:timers';
    export { default } from 'node:timers';
}

declare module 'node:timers/promises' {
    export function setTimeout<T = undefined>(delay?: number, value?: T): Promise<T>;
    export function setImmediate<T = undefined>(value?: T): Promise<T>;
    export function setInterval<T = undefined>(delay: number, value?: T): AsyncIterable<T>;

    export interface NekoTimersPromisesModule {
        setTimeout: typeof setTimeout;
        setImmediate: typeof setImmediate;
        setInterval: typeof setInterval;
    }

    const __nekoNodeDefaultExport: NekoTimersPromisesModule;
    export default __nekoNodeDefaultExport;
}

declare module 'timers/promises' {
    export * from 'node:timers/promises';
    export { default } from 'node:timers/promises';
}
