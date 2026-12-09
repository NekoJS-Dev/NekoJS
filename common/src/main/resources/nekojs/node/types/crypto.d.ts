declare module 'node:crypto' {
    export interface NekoDigest {
        update(data: unknown, encoding?: string): NekoDigest;
        digest(): import('node:buffer').Buffer;
        digest(encoding: string): string;
        digest(encoding?: string): import('node:buffer').Buffer | string;
    }

    export function randomUUID(): string;
    export function randomBytes(size: number): import('node:buffer').Buffer;
    export function createHash(algorithm: string): NekoDigest;
    export function createHmac(algorithm: string, key: unknown): NekoDigest;
    export function timingSafeEqual(a: unknown, b: unknown): boolean;

    export interface NekoCryptoModule {
        randomUUID: typeof randomUUID;
        randomBytes: typeof randomBytes;
        createHash: typeof createHash;
        createHmac: typeof createHmac;
        timingSafeEqual: typeof timingSafeEqual;
    }

    const __nekoNodeDefaultExport: NekoCryptoModule;
    export default __nekoNodeDefaultExport;
}

declare module 'crypto' {
    export * from 'node:crypto';
    export { default } from 'node:crypto';
}
