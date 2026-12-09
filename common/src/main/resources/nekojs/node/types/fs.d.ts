declare module 'node:fs' {
    export interface NekoStats {
        dev: number;
        ino: number;
        mode: number;
        nlink: number;
        uid: number;
        gid: number;
        rdev: number;
        size: number;
        blksize: number;
        blocks: number;
        atimeMs: number;
        mtimeMs: number;
        ctimeMs: number;
        birthtimeMs: number;
        isFile(): boolean;
        isDirectory(): boolean;
        isSymbolicLink(): boolean;
        isBlockDevice(): boolean;
        isCharacterDevice(): boolean;
        isFIFO(): boolean;
        isSocket(): boolean;
        isOther(): boolean;
    }

    export interface NekoDirent {
        name: string;
        isFile(): boolean;
        isDirectory(): boolean;
        isSymbolicLink(): boolean;
        isBlockDevice(): boolean;
        isCharacterDevice(): boolean;
        isFIFO(): boolean;
        isSocket(): boolean;
    }

    export type NekoFsCallback<T = unknown> = (error: unknown, value?: T) => void;

    export interface NekoFsPromises {
        readFile(path: unknown, options?: unknown): Promise<import('node:buffer').Buffer | string>;
        writeFile(path: unknown, data: unknown, options?: unknown): Promise<void>;
        appendFile(path: unknown, data: unknown, options?: unknown): Promise<void>;
        mkdir(path: unknown, options?: unknown): Promise<void>;
        rm(path: unknown, options?: unknown): Promise<void>;
        unlink(path: unknown): Promise<void>;
        readdir(path: unknown, options?: unknown): Promise<string[] | NekoDirent[]>;
        stat(path: unknown): Promise<NekoStats>;
        lstat(path: unknown): Promise<NekoStats>;
        rename(oldPath: unknown, newPath: unknown): Promise<void>;
        copyFile(source: unknown, destination: unknown): Promise<void>;
        realpath(path: unknown): Promise<string>;
        access(path: unknown, mode?: unknown): Promise<void>;
    }

    export const F_OK: number;
    export const R_OK: number;
    export const W_OK: number;
    export const X_OK: number;

    export function existsSync(path: unknown): boolean;
    export function accessSync(path: unknown, mode?: unknown): void;
    export function readFileSync(path: unknown, options?: unknown): import('node:buffer').Buffer | string;
    export function writeFileSync(path: unknown, data: unknown, options?: unknown): void;
    export function appendFileSync(path: unknown, data: unknown, options?: unknown): void;
    export function mkdirSync(path: unknown, options?: unknown): void;
    export function rmSync(path: unknown, options?: unknown): void;
    export function unlinkSync(path: unknown): void;
    export function readdirSync(path: unknown, options?: unknown): string[] | NekoDirent[];
    export function statSync(path: unknown): NekoStats;
    export function lstatSync(path: unknown): NekoStats;
    export function renameSync(oldPath: unknown, newPath: unknown): void;
    export function copyFileSync(source: unknown, destination: unknown): void;
    export function realpathSync(path: unknown): string;
    export function readlinkSync(path: unknown): string;

    export function readFile(path: unknown, callback: NekoFsCallback<import('node:buffer').Buffer | string>): void;
    export function readFile(path: unknown, options: unknown, callback: NekoFsCallback<import('node:buffer').Buffer | string>): void;
    export function writeFile(path: unknown, data: unknown, callback: NekoFsCallback<void>): void;
    export function writeFile(path: unknown, data: unknown, options: unknown, callback: NekoFsCallback<void>): void;
    export function appendFile(path: unknown, data: unknown, callback: NekoFsCallback<void>): void;
    export function appendFile(path: unknown, data: unknown, options: unknown, callback: NekoFsCallback<void>): void;
    export function mkdir(path: unknown, callback: NekoFsCallback<void>): void;
    export function mkdir(path: unknown, options: unknown, callback: NekoFsCallback<void>): void;
    export function rm(path: unknown, callback: NekoFsCallback<void>): void;
    export function rm(path: unknown, options: unknown, callback: NekoFsCallback<void>): void;
    export function unlink(path: unknown, callback: NekoFsCallback<void>): void;
    export function readdir(path: unknown, callback: NekoFsCallback<string[] | NekoDirent[]>): void;
    export function readdir(path: unknown, options: unknown, callback: NekoFsCallback<string[] | NekoDirent[]>): void;
    export function stat(path: unknown, callback: NekoFsCallback<NekoStats>): void;
    export function lstat(path: unknown, callback: NekoFsCallback<NekoStats>): void;
    export function rename(oldPath: unknown, newPath: unknown, callback: NekoFsCallback<void>): void;
    export function copyFile(source: unknown, destination: unknown, callback: NekoFsCallback<void>): void;
    export function realpath(path: unknown, callback: NekoFsCallback<string>): void;
    export function access(path: unknown, callback: NekoFsCallback<void>): void;
    export function access(path: unknown, mode: number, callback: NekoFsCallback<void>): void;

    export const promises: NekoFsPromises;

    export interface NekoFsModule {
        readonly F_OK: number;
        readonly R_OK: number;
        readonly W_OK: number;
        readonly X_OK: number;
        existsSync: typeof existsSync;
        accessSync: typeof accessSync;
        readFileSync: typeof readFileSync;
        writeFileSync: typeof writeFileSync;
        appendFileSync: typeof appendFileSync;
        mkdirSync: typeof mkdirSync;
        rmSync: typeof rmSync;
        unlinkSync: typeof unlinkSync;
        readdirSync: typeof readdirSync;
        statSync: typeof statSync;
        lstatSync: typeof lstatSync;
        renameSync: typeof renameSync;
        copyFileSync: typeof copyFileSync;
        realpathSync: typeof realpathSync;
        readlinkSync: typeof readlinkSync;
        readFile: typeof readFile;
        writeFile: typeof writeFile;
        appendFile: typeof appendFile;
        mkdir: typeof mkdir;
        rm: typeof rm;
        unlink: typeof unlink;
        readdir: typeof readdir;
        stat: typeof stat;
        lstat: typeof lstat;
        rename: typeof rename;
        copyFile: typeof copyFile;
        realpath: typeof realpath;
        access: typeof access;
        readonly promises: NekoFsPromises;
    }

    const __nekoNodeDefaultExport: NekoFsModule;
    export default __nekoNodeDefaultExport;
}

declare module 'fs' {
    export * from 'node:fs';
    export { default } from 'node:fs';
}

declare module 'node:fs/promises' {
    export type NekoStats = import('node:fs').NekoStats;
    export type NekoDirent = import('node:fs').NekoDirent;

    export function readFile(path: unknown, options?: unknown): Promise<import('node:buffer').Buffer | string>;
    export function writeFile(path: unknown, data: unknown, options?: unknown): Promise<void>;
    export function appendFile(path: unknown, data: unknown, options?: unknown): Promise<void>;
    export function mkdir(path: unknown, options?: unknown): Promise<void>;
    export function rm(path: unknown, options?: unknown): Promise<void>;
    export function unlink(path: unknown): Promise<void>;
    export function readdir(path: unknown, options?: unknown): Promise<string[] | NekoDirent[]>;
    export function stat(path: unknown): Promise<NekoStats>;
    export function lstat(path: unknown): Promise<NekoStats>;
    export function rename(oldPath: unknown, newPath: unknown): Promise<void>;
    export function copyFile(source: unknown, destination: unknown): Promise<void>;
    export function realpath(path: unknown): Promise<string>;
    export function access(path: unknown, mode?: unknown): Promise<void>;

    const __nekoNodeDefaultExport: import('node:fs').NekoFsPromises;
    export default __nekoNodeDefaultExport;
}

declare module 'fs/promises' {
    export * from 'node:fs/promises';
    export { default } from 'node:fs/promises';
}
