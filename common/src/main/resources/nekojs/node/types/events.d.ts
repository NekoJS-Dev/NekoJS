declare module 'node:events' {
    export type NekoEventListener = (...args: unknown[]) => void;

    export class EventEmitter {
        static defaultMaxListeners: number;
        static readonly errorMonitor: symbol;
        static listenerCount(emitter: EventEmitter, name: string | symbol): number;
        constructor();
        on(name: string | symbol, listener: NekoEventListener): this;
        addListener(name: string | symbol, listener: NekoEventListener): this;
        prependListener(name: string | symbol, listener: NekoEventListener): this;
        once(name: string | symbol, listener: NekoEventListener): this;
        prependOnceListener(name: string | symbol, listener: NekoEventListener): this;
        off(name: string | symbol, listener: NekoEventListener): this;
        removeListener(name: string | symbol, listener: NekoEventListener): this;
        emit(name: string | symbol, ...args: unknown[]): boolean;
        listeners(name: string | symbol): NekoEventListener[];
        rawListeners(name: string | symbol): NekoEventListener[];
        listenerCount(name: string | symbol): number;
        eventNames(): Array<string | symbol>;
        setMaxListeners(value: number): this;
        getMaxListeners(): number;
        removeAllListeners(name?: string | symbol): this;
    }

    export const errorMonitor: symbol;
    export let defaultMaxListeners: number;
    export function once(emitter: EventEmitter, name: string | symbol): Promise<unknown[]>;
    export function on(emitter: EventEmitter, name: string | symbol): AsyncIterableIterator<unknown[]>;
    export function listenerCount(emitter: EventEmitter, name: string | symbol): number;

    export interface NekoEventsModule {
        readonly EventEmitter: typeof EventEmitter;
        readonly errorMonitor: symbol;
        defaultMaxListeners: number;
        once: typeof once;
        on: typeof on;
        listenerCount: typeof listenerCount;
    }

    const __nekoNodeDefaultExport: NekoEventsModule;
    export default __nekoNodeDefaultExport;
}

declare module 'events' {
    export * from 'node:events';
    export { default } from 'node:events';
}
