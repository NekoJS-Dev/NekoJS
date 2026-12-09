declare module 'node:process' {
    export interface NekoMemoryUsage {
        rss: number;
        heapTotal: number;
        heapUsed: number;
        external: number;
        arrayBuffers: number;
    }

    export interface NekoCpuUsage {
        user: number;
        system: number;
    }

    export interface NekoHrtime {
        (previous?: [number, number]): [number, number];
        bigint(previous?: [number, number]): bigint;
    }

    export interface NekoStdStream {
        isTTY: boolean;
        write(chunk: unknown): boolean;
    }

    export interface NekoProcessModule {
        argv: string[];
        exitCode: number | string;
        readonly pid: number;
        readonly platform: string;
        readonly versions: Record<string, string>;
        readonly env: Record<string, string>;
        readonly stdout: NekoStdStream;
        readonly stderr: NekoStdStream;
        cwd(): string;
        chdir(path: string): void;
        exit(code?: number | string): void;
        uptime(): number;
        readonly hrtime: NekoHrtime;
        memoryUsage(): NekoMemoryUsage;
        cpuUsage(previousValue?: NekoCpuUsage): NekoCpuUsage;
        nextTick(callback: (...args: unknown[]) => void, ...args: unknown[]): void;
    }

    export const argv: string[];
    export let exitCode: number | string;
    export const pid: number;
    export const platform: string;
    export const versions: Record<string, string>;
    export const env: Record<string, string>;
    export const stdout: NekoStdStream;
    export const stderr: NekoStdStream;
    export function cwd(): string;
    export function chdir(path: string): void;
    export function exit(code?: number | string): void;
    export function uptime(): number;
    export const hrtime: NekoHrtime;
    export function memoryUsage(): NekoMemoryUsage;
    export function cpuUsage(previousValue?: NekoCpuUsage): NekoCpuUsage;
    export function nextTick(callback: (...args: unknown[]) => void, ...args: unknown[]): void;

    const __nekoNodeDefaultExport: NekoProcessModule;
    export default __nekoNodeDefaultExport;
}

declare module 'process' {
    export * from 'node:process';
    export { default } from 'node:process';
}
