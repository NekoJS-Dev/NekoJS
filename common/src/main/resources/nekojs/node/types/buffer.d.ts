declare module 'node:buffer' {
    export interface NekoHostBytes {
        buffer: ArrayBuffer;
    }

    export interface NekoBufferJson {
        type: 'Buffer';
        data: number[];
    }

    export interface NekoBlobOptions {
        type?: string;
    }

    export interface Buffer {
        readonly length: number;
        readonly byteLength: number;
        readonly buffer: ArrayBuffer;
        readonly byteOffset: number;
        toString(encoding?: string): string;
        bytes(): NekoHostBytes;
        slice(start?: number, end?: number): Buffer;
        subarray(start?: number, end?: number): Buffer;
        fill(value: unknown, start?: number, end?: number): Buffer;
        indexOf(needle: unknown, fromIndex?: number): number;
        includes(needle: unknown): boolean;
        write(value: string, offset?: number, encoding?: string): number;
        copy(target: unknown, targetStart?: number, sourceStart?: number, sourceEnd?: number): number;
        equals(other: unknown): boolean;
        compare(other: unknown): number;
        toJSON(): NekoBufferJson;
        readUInt8(offset: number): number;
        readInt8(offset: number): number;
        readUInt16LE(offset: number): number;
        readUInt16BE(offset: number): number;
        readInt16LE(offset: number): number;
        readInt16BE(offset: number): number;
        readUInt32LE(offset: number): number;
        readUInt32BE(offset: number): number;
        readInt32LE(offset: number): number;
        readInt32BE(offset: number): number;
        readFloatLE(offset: number): number;
        readFloatBE(offset: number): number;
        readDoubleLE(offset: number): number;
        readDoubleBE(offset: number): number;
        writeUInt8(value: number, offset: number): number;
        writeInt8(value: number, offset: number): number;
        writeUInt16LE(value: number, offset: number): number;
        writeUInt16BE(value: number, offset: number): number;
        writeInt16LE(value: number, offset: number): number;
        writeInt16BE(value: number, offset: number): number;
        writeUInt32LE(value: number, offset: number): number;
        writeUInt32BE(value: number, offset: number): number;
        writeInt32LE(value: number, offset: number): number;
        writeInt32BE(value: number, offset: number): number;
        writeFloatLE(value: number, offset: number): number;
        writeFloatBE(value: number, offset: number): number;
        writeDoubleLE(value: number, offset: number): number;
        writeDoubleBE(value: number, offset: number): number;
        [Symbol.iterator](): IterableIterator<number>;
        [index: number]: number;
    }

    export interface BufferConstructor {
        new (value?: unknown, encoding?: string): Buffer;
        (value?: unknown, encoding?: string): Buffer;
        from(value: unknown, encoding?: string): Buffer;
        alloc(size: number, fill?: unknown, encoding?: string): Buffer;
        allocUnsafe(size: number): Buffer;
        allocUnsafeSlow(size: number): Buffer;
        isBuffer(value: unknown): value is Buffer;
        byteLength(value: unknown, encoding?: string): number;
        isEncoding(encoding: string): boolean;
        concat(values: Buffer[], totalLength?: number): Buffer;
        compare(a: unknown, b: unknown): number;
    }

    export const Buffer: BufferConstructor;

    export class Blob {
        type: string;
        size: number;
        constructor(parts?: unknown[], options?: NekoBlobOptions);
        text(): Promise<string>;
        arrayBuffer(): Promise<ArrayBuffer>;
        slice(start?: number, end?: number, type?: string): Blob;
    }

    export const constants: {
        readonly MAX_LENGTH: number;
        readonly MAX_STRING_LENGTH: number;
    };

    export interface NekoBufferModule {
        readonly Buffer: BufferConstructor;
        readonly Blob: typeof Blob;
        readonly constants: typeof constants;
    }

    const __nekoNodeDefaultExport: NekoBufferModule;
    export default __nekoNodeDefaultExport;
}

declare module 'buffer' {
    export * from 'node:buffer';
    export { default } from 'node:buffer';
}
