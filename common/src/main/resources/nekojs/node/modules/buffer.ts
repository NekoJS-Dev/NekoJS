export interface Blob {
  type: string
  size: number
  text(): Promise<string>
  arrayBuffer(): Promise<ArrayBuffer>
  slice(start?: number, end?: number, type?: string): Blob
}

export interface BlobConstructor {
  new (parts?: unknown[], options?: NekoBlobOptions): Blob
}

export interface NekoBufferModule {
  readonly Buffer: BufferConstructor
  readonly Blob: BlobConstructor
  readonly constants: {
    readonly MAX_LENGTH: number
    readonly MAX_STRING_LENGTH: number
  }
}

const { runtime } = globalThis.__nekoNodeInternal

interface NekoHostBuffer {
  length(): number
  bytes(): NekoHostBytes
  get(i: number): number
  set(i: number, v: number): void
  slice(start: number, end: number): NekoHostBuffer
  fill(value: number, start: number, end: number): NekoHostBuffer
  indexOf(needle: unknown, from: number): number
  includes(needle: unknown): boolean
  copy(target: NekoHostBuffer, targetStart: number, sourceStart: number, sourceEnd: number): number
  equals(other: NekoHostBuffer): boolean
  compare(other: NekoHostBuffer): number
  toString(encoding?: string): string
  readUInt8(offset: number): number
  readInt8(offset: number): number
  readUInt16LE(offset: number): number
  readUInt16BE(offset: number): number
  readInt16LE(offset: number): number
  readInt16BE(offset: number): number
  readUInt32LE(offset: number): number
  readUInt32BE(offset: number): number
  readInt32LE(offset: number): number
  readInt32BE(offset: number): number
  readFloatLE(offset: number): number
  readFloatBE(offset: number): number
  readDoubleLE(offset: number): number
  readDoubleBE(offset: number): number
  writeUInt8(offset: number, value: number): void
  writeInt8(offset: number, value: number): void
  writeUInt16LE(offset: number, value: number): void
  writeUInt16BE(offset: number, value: number): void
  writeInt16LE(offset: number, value: number): void
  writeInt16BE(offset: number, value: number): void
  writeUInt32LE(offset: number, value: number): void
  writeUInt32BE(offset: number, value: number): void
  writeInt32LE(offset: number, value: number): void
  writeInt32BE(offset: number, value: number): void
  writeFloatLE(offset: number, value: number): void
  writeFloatBE(offset: number, value: number): void
  writeDoubleLE(offset: number, value: number): void
  writeDoubleBE(offset: number, value: number): void
}

export interface NekoHostBytes {
  buffer: ArrayBuffer
}
export interface NekoBufferJson {
  type: 'Buffer'
  data: number[]
}
export interface NekoBlobOptions {
  type?: string
}
type NekoAnyFn = (...a: unknown[]) => unknown

// Buffer instances wrap a host value in a proxy.
export interface Buffer {
  readonly length: number
  readonly byteLength: number
  readonly buffer: ArrayBuffer
  readonly byteOffset: number
  toString(encoding?: string): string
  bytes(): NekoHostBytes
  slice(start?: number, end?: number): Buffer
  subarray(start?: number, end?: number): Buffer
  fill(value: unknown, start?: number, end?: number): Buffer
  indexOf(needle: unknown, fromIndex?: number): number
  includes(needle: unknown): boolean
  write(value: string, offset?: number, encoding?: string): number
  copy(target: unknown, targetStart?: number, sourceStart?: number, sourceEnd?: number): number
  equals(other: unknown): boolean
  compare(other: unknown): number
  toJSON(): NekoBufferJson
  readUInt8(offset: number): number
  readInt8(offset: number): number
  readUInt16LE(offset: number): number
  readUInt16BE(offset: number): number
  readInt16LE(offset: number): number
  readInt16BE(offset: number): number
  readUInt32LE(offset: number): number
  readUInt32BE(offset: number): number
  readInt32LE(offset: number): number
  readInt32BE(offset: number): number
  readFloatLE(offset: number): number
  readFloatBE(offset: number): number
  readDoubleLE(offset: number): number
  readDoubleBE(offset: number): number
  writeUInt8(value: number, offset: number): number
  writeInt8(value: number, offset: number): number
  writeUInt16LE(value: number, offset: number): number
  writeUInt16BE(value: number, offset: number): number
  writeInt16LE(value: number, offset: number): number
  writeInt16BE(value: number, offset: number): number
  writeUInt32LE(value: number, offset: number): number
  writeUInt32BE(value: number, offset: number): number
  writeInt32LE(value: number, offset: number): number
  writeInt32BE(value: number, offset: number): number
  writeFloatLE(value: number, offset: number): number
  writeFloatBE(value: number, offset: number): number
  writeDoubleLE(value: number, offset: number): number
  writeDoubleBE(value: number, offset: number): number
  [Symbol.iterator](): IterableIterator<number>
  [index: number]: number
}

// Callable and constructible forms share the same static API.
export interface BufferConstructor {
  new (value?: unknown, encoding?: string): Buffer
  (value?: unknown, encoding?: string): Buffer
  from(value: unknown, encoding?: string): Buffer
  alloc(size: number, fill?: unknown, encoding?: string): Buffer
  allocUnsafe(size: number): Buffer
  allocUnsafeSlow(size: number): Buffer
  isBuffer(value: unknown): value is Buffer
  byteLength(value: unknown, encoding?: string): number
  isEncoding(encoding: string): boolean
  concat(values: Buffer[], totalLength?: number): Buffer
  compare(a: unknown, b: unknown): number
}

// Host methods require the original NekoNodeBuffer because Graal cannot convert its proxy.
const bufferTargets = new WeakMap<object, NekoHostBuffer>()

function wrapBuffer(hostBuffer: NekoHostBuffer | null | undefined): Buffer | null | undefined {
  if (!hostBuffer) return hostBuffer as null | undefined
  const proxy = new Proxy(hostBuffer, {
    get(target, prop) {
      const t = target as NekoHostBuffer
      if (prop === 'length') return t.length()
      if (prop === 'byteLength') return t.length()
      if (prop === 'buffer') {
        // Copy the host byte array into a guest ArrayBuffer.
        // Later mutations to the buffer must not affect this snapshot.
        const out = new ArrayBuffer(t.length())
        const view = new Uint8Array(out)
        for (let i = 0; i < t.length(); i++) view[i] = t.get(i)
        return out
      }
      if (prop === 'byteOffset') return 0
      if (prop === Symbol.toStringTag) return 'Uint8Array'
      if (prop === Symbol.iterator) return function* () { for (let i = 0; i < t.length(); i++) yield t.get(i) }
      if (prop === 'toJSON') return () => ({ type: 'Buffer', data: Array.from({ length: t.length() }, (_, i) => t.get(i)) })
      if (prop === 'write') return (value: unknown, offset?: unknown, encoding?: string): number => {
        const start = Number(offset) || 0
        const src = unwrapBuffer(Buffer.from(String(value ?? ''), encoding || 'utf8'))
        if (!src) return start
        const written = Math.min(src.length(), t.length() - start)
        if (written > 0) src.copy(t, start, 0, written)
        return start + written
      }
      if (typeof prop === 'string' && /^\d+$/.test(prop)) return t.get(Number(prop))
      if (prop === 'slice' || prop === 'subarray') return (start, end) => wrapBuffer(t.slice(Number(start) || 0, end === undefined ? t.length() : Number(end))) as Buffer
      const value = (t as unknown as Record<string | symbol, unknown>)[prop]
      if (typeof value === 'function') {
        if (prop === 'fill') return (v, start, end) => {
        const from = Number(start) || 0
        const to = end === undefined ? t.length() : Number(end)
        if (typeof v === 'number') return wrapBuffer(t.fill(v & 255, from, to)) as Buffer
        // Repeat the UTF-8 byte sequence over the target range.
        const src = unwrapBuffer(Buffer.from(v, 'utf8'))
        if (src && src.length() > 0) {
          for (let offset = from; offset < to; offset += src.length()) {
            src.copy(t, offset, 0, Math.min(src.length(), to - offset))
          }
        }
        return wrapBuffer(t) as Buffer
      }
      if (prop === 'indexOf') return (needle, fromIndex) => {
        const from = Number(fromIndex) || 0
        // Negative offsets count from the end of the buffer.
        const start = from < 0 ? Math.max(t.length() + from, 0) : from
        return t.indexOf(needleBuffer(needle), start)
      }
      if (prop === 'includes') return (needle) => t.includes(needleBuffer(needle))
        if (prop === 'copy') return (targetBuf, targetStart, sourceStart, sourceEnd) => t.copy(unwrapBuffer(targetBuf) as NekoHostBuffer, Number(targetStart) || 0, Number(sourceStart) || 0, sourceEnd === undefined ? t.length() : Number(sourceEnd))
        if (prop === 'equals') return (other) => t.equals(unwrapBuffer(other) as NekoHostBuffer)
        if (prop === 'compare') return (other) => t.compare(unwrapBuffer(other) as NekoHostBuffer)
        if (prop === 'toString') return (encoding) => t.toString(encoding || 'utf8')
        // Multi-byte read methods
        if (prop === 'readUInt8') return (offset) => t.readUInt8(Number(offset))
        if (prop === 'readInt8') return (offset) => t.readInt8(Number(offset))
        if (prop === 'readUInt16LE') return (offset) => t.readUInt16LE(Number(offset))
        if (prop === 'readUInt16BE') return (offset) => t.readUInt16BE(Number(offset))
        if (prop === 'readInt16LE') return (offset) => t.readInt16LE(Number(offset))
        if (prop === 'readInt16BE') return (offset) => t.readInt16BE(Number(offset))
        if (prop === 'readUInt32LE') return (offset) => t.readUInt32LE(Number(offset))
        if (prop === 'readUInt32BE') return (offset) => t.readUInt32BE(Number(offset))
        if (prop === 'readInt32LE') return (offset) => t.readInt32LE(Number(offset))
        if (prop === 'readInt32BE') return (offset) => t.readInt32BE(Number(offset))
        if (prop === 'readFloatLE') return (offset) => t.readFloatLE(Number(offset))
        if (prop === 'readFloatBE') return (offset) => t.readFloatBE(Number(offset))
        if (prop === 'readDoubleLE') return (offset) => t.readDoubleLE(Number(offset))
        if (prop === 'readDoubleBE') return (offset) => t.readDoubleBE(Number(offset))
        if (prop === 'writeUInt8') return (v, offset) => { t.writeUInt8(Number(offset), Number(v)); return offset + 1 }
        if (prop === 'writeInt8') return (v, offset) => { t.writeInt8(Number(offset), Number(v)); return offset + 1 }
        if (prop === 'writeUInt16LE') return (v, offset) => { t.writeUInt16LE(Number(offset), Number(v)); return offset + 2 }
        if (prop === 'writeUInt16BE') return (v, offset) => { t.writeUInt16BE(Number(offset), Number(v)); return offset + 2 }
        if (prop === 'writeInt16LE') return (v, offset) => { t.writeInt16LE(Number(offset), Number(v)); return offset + 2 }
        if (prop === 'writeInt16BE') return (v, offset) => { t.writeInt16BE(Number(offset), Number(v)); return offset + 2 }
        if (prop === 'writeUInt32LE') return (v, offset) => { t.writeUInt32LE(Number(offset), Number(v)); return offset + 4 }
        if (prop === 'writeUInt32BE') return (v, offset) => { t.writeUInt32BE(Number(offset), Number(v)); return offset + 4 }
        if (prop === 'writeInt32LE') return (v, offset) => { t.writeInt32LE(Number(offset), Number(v)); return offset + 4 }
        if (prop === 'writeInt32BE') return (v, offset) => { t.writeInt32BE(Number(offset), Number(v)); return offset + 4 }
        if (prop === 'writeFloatLE') return (v, offset) => { t.writeFloatLE(Number(offset), Number(v)); return offset + 4 }
        if (prop === 'writeFloatBE') return (v, offset) => { t.writeFloatBE(Number(offset), Number(v)); return offset + 4 }
        if (prop === 'writeDoubleLE') return (v, offset) => { t.writeDoubleLE(Number(offset), Number(v)); return offset + 8 }
        if (prop === 'writeDoubleBE') return (v, offset) => { t.writeDoubleBE(Number(offset), Number(v)); return offset + 8 }
        return (value as NekoAnyFn).bind(t)
      }
      return value
    },
    set(target, prop, value) {
      const t = target as NekoHostBuffer
      if (typeof prop === 'string' && /^\d+$/.test(prop)) {
        t.set(Number(prop), Number(value))
        return true
      }
      ;(t as unknown as Record<string | symbol, unknown>)[prop] = value
      return true
    }
  })
  bufferTargets.set(proxy as unknown as object, hostBuffer)
  return proxy as unknown as Buffer
}

function unwrapBuffer(value: unknown): NekoHostBuffer | undefined {
  const raw = bufferTargets.get(value as object)
  if (raw) return raw
  if (value && typeof (value as Record<string, unknown>).bytes === 'function') return value as unknown as NekoHostBuffer
  return undefined
}

// Use buffers directly and encode string needles with UTF-8.
function needleBuffer(needle: unknown): NekoHostBuffer | undefined {
  const unwrapped = unwrapBuffer(needle)
  if (unwrapped) return unwrapped
  if (typeof needle === 'string') return unwrapBuffer(Buffer.from(needle, 'utf8'))
  return undefined
}

// Keep each latin1 conversion within the argument stack limit.
function latin1FromByteValues(bytes: ArrayLike<number>): string {
  let out = ''
  const CHUNK = 8192
  for (let i = 0; i < bytes.length; i += CHUNK) {
    const end = Math.min(i + CHUNK, bytes.length)
    const chunk: number[] = []
    for (let j = i; j < end; j++) chunk.push(Number(bytes[j]) & 255)
    out += String.fromCharCode.apply(null, chunk)
  }
  return out
}

const blobData = new WeakMap<Blob, Buffer>()

function blobPart(part: unknown): Buffer {
  if (part instanceof Blob) return blobData.get(part) as Buffer
  if (Buffer.isBuffer(part)) return part
  if (ArrayBuffer.isView(part) || part instanceof ArrayBuffer ||
      (typeof SharedArrayBuffer !== 'undefined' && part instanceof SharedArrayBuffer)) return Buffer.from(part)
  return Buffer.from(String(part), 'utf8')
}

const Blob = class Blob {
  type: string
  size: number

  constructor(parts?: unknown[], options?: NekoBlobOptions) {
    this.type = String(options?.type || '')
    const data = Buffer.concat(Array.from(parts || [], blobPart))
    blobData.set(this, data)
    this.size = data.length
  }

  text(): Promise<string> {
    return Promise.resolve((blobData.get(this) as Buffer).toString('utf8'))
  }

  arrayBuffer(): Promise<ArrayBuffer> {
    return Promise.resolve((blobData.get(this) as Buffer).buffer)
  }

  slice(start?: number, end?: number, type?: string): Blob {
    return new Blob([(blobData.get(this) as Buffer).slice(start, end)], { type })
  }
}

const Buffer: BufferConstructor = function Buffer(value?: unknown, encoding?: string): Buffer {
  return (Buffer as BufferConstructor).from(value, encoding)
} as BufferConstructor

Buffer.from = function (value: unknown, encoding?: string): Buffer {
  const source = unwrapBuffer(value)
  if (source) return wrapBuffer(runtime.bufferConcat([source])) as Buffer
  if (value instanceof ArrayBuffer || (typeof SharedArrayBuffer !== 'undefined' && value instanceof SharedArrayBuffer)) {
    return wrapBuffer(runtime.bufferFromString(latin1FromByteValues(new Uint8Array(value)), 'latin1')) as Buffer
  }
  if (ArrayBuffer.isView(value)) {
    const view = new Uint8Array((value as ArrayBufferView).buffer, (value as ArrayBufferView).byteOffset, (value as ArrayBufferView).byteLength)
    return wrapBuffer(runtime.bufferFromString(latin1FromByteValues(view), 'latin1')) as Buffer
  }
  if (Array.isArray(value)) return wrapBuffer(runtime.bufferFromString(latin1FromByteValues(value), 'latin1')) as Buffer
  return wrapBuffer(runtime.bufferFromString(String(value ?? ''), encoding || 'utf8')) as Buffer
}
Buffer.alloc = function (size: number, fill?: unknown, encoding?: string): Buffer {
  const buf = wrapBuffer(runtime.bufferAlloc(Number(size) || 0)) as Buffer
  if (fill !== undefined && buf.length > 0) fillBuffer(buf, fill, encoding)
  return buf
}
Buffer.allocUnsafe = function (size: number): Buffer { return Buffer.alloc(size) }
Buffer.allocUnsafeSlow = function (size: number): Buffer { return Buffer.alloc(size) }
Buffer.isBuffer = function (value: unknown): value is Buffer { return !!unwrapBuffer(value) }
Buffer.byteLength = function (value: unknown, encoding?: string): number {
  const buffer = unwrapBuffer(value)
  if (buffer) return buffer.length()
  if (value instanceof ArrayBuffer || (typeof SharedArrayBuffer !== 'undefined' && value instanceof SharedArrayBuffer)) return value.byteLength
  if (ArrayBuffer.isView(value)) return (value as ArrayBufferView).byteLength
  return runtime.bufferByteLength(String(value ?? ''), encoding || 'utf8')
}
Buffer.isEncoding = function (encoding: string): boolean {
  return ['utf8', 'utf-8', 'utf16le', 'utf-16le', 'ucs2', 'ucs-2', 'ascii', 'latin1', 'binary', 'base64', 'base64url', 'hex'].includes(String(encoding).toLowerCase())
}
// Fill the whole buffer by repeating the encoded value.
function fillBuffer(buf: Buffer, fill: unknown, encoding?: string): void {
  if (typeof fill === 'number') {
    buf.fill(fill & 255, 0, buf.length)
    return
  }
  const src = unwrapBuffer(Buffer.from(fill, encoding || 'utf8'))
  if (!src || src.length() === 0) return
  const target = unwrapBuffer(buf)
  if (!target) return
  for (let offset = 0; offset < buf.length; offset += src.length()) {
    src.copy(target, offset, 0, Math.min(src.length(), buf.length - offset))
  }
}
Buffer.concat = function (values: Buffer[], totalLength?: number): Buffer {
  const sources = (values || []).map((v: Buffer) => unwrapBuffer(v)).filter(Boolean) as NekoHostBuffer[]
  const joined = totalLength === undefined ? runtime.bufferConcat(sources) : runtime.bufferConcat(sources, totalLength)
  return wrapBuffer(joined) as Buffer
}
Buffer.compare = function (a: unknown, b: unknown): number {
  const ua = unwrapBuffer(a), ub = unwrapBuffer(b)
  if (!ua && !ub) return 0
  if (!ua) return -1
  if (!ub) return 1
  return ua.compare(ub)
}

class TextEncoder {
  encoding: string

  constructor() {
    this.encoding = 'utf-8'
  }

  encode(input?: string): Uint8Array {
    return Uint8Array.from(Buffer.from(String(input ?? ''), 'utf8'))
  }
}

class TextDecoder {
  encoding: string

  constructor(encoding?: string) {
    const name = String(encoding ?? 'utf-8')
    if (!Buffer.isEncoding(name)) throw new RangeError('Unknown encoding: ' + name)
    this.encoding = name
  }

  decode(input?: unknown): string {
    if (input === null || input === undefined) return ''
    let buf: Buffer
    if (input instanceof ArrayBuffer) buf = Buffer.from(input)
    else if (ArrayBuffer.isView(input)) buf = Buffer.from(input)
    else buf = Buffer.from(String(input), 'latin1')
    return buf.toString(this.encoding)
  }
}

globalThis.TextEncoder = TextEncoder
globalThis.TextDecoder = TextDecoder
globalThis.btoa = function btoa(value: string): string { return Buffer.from(String(value ?? ''), 'latin1').toString('base64') }
globalThis.atob = function atob(value: string): string { return Buffer.from(String(value ?? ''), 'base64').toString('latin1') }

globalThis.__nekoNodeBuffer = { Buffer, Blob, wrapBuffer, unwrapBuffer }
const buffer: NekoBufferModule = {
  Buffer,
  Blob,
  constants: { MAX_LENGTH: 0x7FFFFFFF, MAX_STRING_LENGTH: 0x1FFFFFFFE }
}
module.exports = buffer
globalThis.Buffer = Buffer
