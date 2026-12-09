declare module 'node:test' {
    export interface NekoNodeTestOptions {
        skip?: boolean | string;
        todo?: boolean | string;
    }

    export type NekoNodeTestCallback = (context: NekoNodeTestContext) => unknown | Promise<unknown>;

    export interface NekoNodeTestContext {
        name: string;
        diagnostic(message: string): void;
        test(name: string, fn: NekoNodeTestCallback): unknown;
        test(name: string, options: NekoNodeTestOptions, fn?: NekoNodeTestCallback): unknown;
        skip(message?: string): void;
        todo(message?: string): void;
    }

    export interface NekoNodeTestDescribe {
        (name: string, fn: NekoNodeTestCallback): unknown;
        (name: string, options: NekoNodeTestOptions, fn?: NekoNodeTestCallback): unknown;
        skip(name: string, options?: NekoNodeTestOptions, fn?: NekoNodeTestCallback): unknown;
        todo(name: string, options?: NekoNodeTestOptions, fn?: NekoNodeTestCallback): unknown;
        only: NekoNodeTestDescribe;
    }

    export interface NekoNodeTestRunner {
        (name: string, fn: NekoNodeTestCallback): unknown;
        (name: string, options: NekoNodeTestOptions, fn?: NekoNodeTestCallback): unknown;
        skip(name: string, options?: NekoNodeTestOptions, fn?: NekoNodeTestCallback): unknown;
        todo(name: string, options?: NekoNodeTestOptions, fn?: NekoNodeTestCallback): unknown;
        only: NekoNodeTestRunner;
        before(fn: NekoNodeTestCallback): void;
        after(fn: NekoNodeTestCallback): void;
        beforeEach(fn: NekoNodeTestCallback): void;
        afterEach(fn: NekoNodeTestCallback): void;
        describe: NekoNodeTestDescribe;
        it: NekoNodeTestRunner;
        run(): void;
        mapStackLine(line: string): string;
        formatError(error: unknown): string;
        default: NekoNodeTestRunner;
    }

    export const only: NekoNodeTestRunner;
    export function skip(name: string, options?: NekoNodeTestOptions, fn?: NekoNodeTestCallback): unknown;
    export function todo(name: string, options?: NekoNodeTestOptions, fn?: NekoNodeTestCallback): unknown;
    export function before(fn: NekoNodeTestCallback): void;
    export function after(fn: NekoNodeTestCallback): void;
    export function beforeEach(fn: NekoNodeTestCallback): void;
    export function afterEach(fn: NekoNodeTestCallback): void;
    export const describe: NekoNodeTestDescribe;
    export const it: NekoNodeTestRunner;
    export function run(): void;
    export function mapStackLine(line: string): string;
    export function formatError(error: unknown): string;

    const __nekoNodeDefaultExport: NekoNodeTestRunner;
    export default __nekoNodeDefaultExport;
}

declare module 'test' {
    export * from 'node:test';
    export { default } from 'node:test';
}
