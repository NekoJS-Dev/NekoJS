declare module 'node:path' {
    export interface NekoParsedPath {
        root: string;
        dir: string;
        base: string;
        ext: string;
        name: string;
    }

    export interface NekoFormatInputPathObject {
        root?: string;
        dir?: string;
        base?: string;
        ext?: string;
        name?: string;
    }

    export interface NekoPathApi {
        readonly sep: string;
        readonly delimiter: string;
        join(...parts: string[]): string;
        resolve(...parts: string[]): string;
        normalize(path: string): string;
        dirname(path: string): string;
        basename(path: string, suffix?: string): string;
        extname(path: string): string;
        relative(from: string, to: string): string;
        isAbsolute(path: string): boolean;
        parse(path: string): NekoParsedPath;
        format(pathObject: NekoFormatInputPathObject): string;
        toNamespacedPath(path: string): string;
    }

    export interface NekoPathModule extends NekoPathApi {
        readonly posix: NekoPathApi;
        readonly win32: NekoPathApi;
    }

    export const sep: string;
    export const delimiter: string;
    export function join(...parts: string[]): string;
    export function resolve(...parts: string[]): string;
    export function normalize(path: string): string;
    export function dirname(path: string): string;
    export function basename(path: string, suffix?: string): string;
    export function extname(path: string): string;
    export function relative(from: string, to: string): string;
    export function isAbsolute(path: string): boolean;
    export function parse(path: string): NekoParsedPath;
    export function format(pathObject: NekoFormatInputPathObject): string;
    export function toNamespacedPath(path: string): string;
    export const posix: NekoPathApi;
    export const win32: NekoPathApi;

    const __nekoNodeDefaultExport: NekoPathModule;
    export default __nekoNodeDefaultExport;
}

declare module 'path' {
    export * from 'node:path';
    export { default } from 'node:path';
}
