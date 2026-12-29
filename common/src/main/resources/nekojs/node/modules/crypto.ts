export interface NekoCryptoModule {
  randomUUID(): string
  randomBytes(size: number): import('node:buffer').Buffer
  createHash(algorithm: string): NekoDigest
  createHmac(algorithm: string, key: unknown): NekoDigest
  timingSafeEqual(a: unknown, b: unknown): boolean
}

const { runtime } = globalThis.__nekoNodeInternal
const { wrapBuffer, unwrapBuffer } = globalThis.__nekoNodeBuffer

// Host hash and HMAC methods share the same shape.
interface NekoHostHash {
  updateBuffer(data: unknown): NekoHostHash
  updateString(data: string, encoding: string): NekoHostHash
  digestBuffer(): unknown
  digestString(encoding: string): string
}

export interface NekoDigest {
  update(data: unknown, encoding?: string): NekoDigest
  digest(): import('node:buffer').Buffer
  digest(encoding: string): string
  digest(encoding?: string): import('node:buffer').Buffer | string
}

function wrapHash(hostHash: NekoHostHash): NekoDigest {
  const handle: NekoDigest = {
    update(data: unknown, encoding?: string): NekoDigest {
      const buffer = unwrapBuffer(data)
      if (buffer) hostHash.updateBuffer(buffer)
      else hostHash.updateString(String(data ?? ''), encoding || 'utf8')
      return handle
    },
    digest(encoding?: string) {
      if (encoding === undefined) return wrapBuffer(hostHash.digestBuffer())
      return hostHash.digestString(encoding)
    }
  }
  return handle
}

const crypto: NekoCryptoModule = {
  // Return a random version 4 UUID.
  randomUUID(): string {
    return runtime.crypto().randomUUID()
  },
  randomBytes(size: number): import('node:buffer').Buffer {
    return wrapBuffer(runtime.crypto().randomBytes(Number(size) || 0))
  },
  createHash(algorithm: string): NekoDigest {
    return wrapHash(runtime.crypto().createHash(String(algorithm)))
  },
  createHmac(algorithm: string, key: unknown): NekoDigest {
    const keyBuffer = unwrapBuffer(key)
    const hostKey = keyBuffer || unwrapBuffer(globalThis.Buffer.from(key, 'utf8'))
    return wrapHash(runtime.crypto().createHmac(String(algorithm), hostKey))
  },
  timingSafeEqual(a: unknown, b: unknown): boolean {
    return runtime.crypto().timingSafeEqual(unwrapBuffer(a), unwrapBuffer(b))
  }
}

module.exports = crypto
