declare module 'node:assert' {
    export interface NekoAssertOptions {
        message?: string;
        actual?: unknown;
        expected?: unknown;
        operator?: string;
    }

    export interface NekoAssertErrorOptions extends NekoAssertOptions {}

    export type NekoAssertExpected =
        | RegExp
        | (new (...args: unknown[]) => Error)
        | ((error: unknown) => boolean)
        | Record<string, unknown>;
    export type NekoSyncFn = () => unknown;
    export type NekoMaybeAsyncFn = (() => unknown) | Promise<unknown>;

    export class AssertionError extends Error {
        name: string;
        code: string;
        actual: unknown;
        expected: unknown;
        operator: string | undefined;
        generatedMessage: boolean;
        constructor(options?: NekoAssertErrorOptions);
    }

    export interface NekoAssert {
        (value: unknown, message?: string): void;
        ok(value: unknown, message?: string): void;
        equal(actual: unknown, expected: unknown, message?: string): void;
        notEqual(actual: unknown, expected: unknown, message?: string): void;
        strictEqual(actual: unknown, expected: unknown, message?: string): void;
        notStrictEqual(actual: unknown, expected: unknown, message?: string): void;
        deepEqual(actual: unknown, expected: unknown): boolean;
        deepStrictEqual(actual: unknown, expected: unknown, message?: string): void;
        notDeepEqual(actual: unknown, expected: unknown, message?: string): void;
        notDeepStrictEqual(actual: unknown, expected: unknown, message?: string): void;
        throws(fn: NekoSyncFn, expected?: NekoAssertExpected | string, message?: string): unknown;
        doesNotThrow(fn: NekoSyncFn, expected?: NekoAssertExpected | string, message?: string): void;
        rejects(fn: NekoMaybeAsyncFn, expected?: NekoAssertExpected | string, message?: string): Promise<unknown>;
        doesNotReject(fn: NekoMaybeAsyncFn, expected?: NekoAssertExpected | string, message?: string): Promise<void>;
        match(value: unknown, regexp: RegExp, message?: string): void;
        doesNotMatch(value: unknown, regexp: RegExp, message?: string): void;
        ifError(value: unknown): void;
        fail(actual?: unknown, expected?: unknown, message?: string, operator?: string): void;
        AssertionError: typeof AssertionError;
        default: NekoAssert;
    }

    export function fail(actual?: unknown, expected?: unknown, message?: string, operator?: string): void;
    export function ok(value: unknown, message?: string): void;
    export function equal(actual: unknown, expected: unknown, message?: string): void;
    export function notEqual(actual: unknown, expected: unknown, message?: string): void;
    export function strictEqual(actual: unknown, expected: unknown, message?: string): void;
    export function notStrictEqual(actual: unknown, expected: unknown, message?: string): void;
    export function deepEqual(actual: unknown, expected: unknown): boolean;
    export function deepStrictEqual(actual: unknown, expected: unknown, message?: string): void;
    export function notDeepEqual(actual: unknown, expected: unknown, message?: string): void;
    export function notDeepStrictEqual(actual: unknown, expected: unknown, message?: string): void;
    export function throws(fn: NekoSyncFn, expected?: NekoAssertExpected | string, message?: string): unknown;
    export function doesNotThrow(fn: NekoSyncFn, expected?: NekoAssertExpected | string, message?: string): void;
    export function rejects(fn: NekoMaybeAsyncFn, expected?: NekoAssertExpected | string, message?: string): Promise<unknown>;
    export function doesNotReject(fn: NekoMaybeAsyncFn, expected?: NekoAssertExpected | string, message?: string): Promise<void>;
    export function match(value: unknown, regexp: RegExp, message?: string): void;
    export function doesNotMatch(value: unknown, regexp: RegExp, message?: string): void;
    export function ifError(value: unknown): void;

    const __nekoNodeDefaultExport: NekoAssert;
    export default __nekoNodeDefaultExport;
}

declare module 'assert' {
    export * from 'node:assert';
    export { default } from 'node:assert';
}

declare module 'node:assert/strict' {
    export * from 'node:assert';
    import type { NekoAssert } from 'node:assert';
    export function deepEqual(actual: unknown, expected: unknown, message?: string): void;
    export interface NekoStrictAssert extends Omit<NekoAssert, 'deepEqual' | 'default'> {
        (value: unknown, message?: string): void;
        deepEqual: typeof deepEqual;
        default: NekoStrictAssert;
    }
    const __nekoNodeDefaultExport: NekoStrictAssert;
    export default __nekoNodeDefaultExport;
}

declare module 'assert/strict' {
    export * from 'node:assert/strict';
    export { default } from 'node:assert/strict';
}
