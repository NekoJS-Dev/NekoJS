export interface PythonJson {
  loads(text: string): unknown
  dumps(value: unknown): string
}

class JSONDecodeError extends Error {}
Object.defineProperty(JSONDecodeError.prototype, Symbol.for('nekojs.python.exception.v1'), {value:'ValueError'})
Object.defineProperty(JSONDecodeError.prototype, 'name', {value:'JSONDecodeError'})

const mapping = Symbol.for('nekojs.python.dict.v1')
const quote = (text: string) => JSON.stringify(text).replace(/[\u007f-\uffff]/g,
  c => '\\u' + c.charCodeAt(0).toString(16).padStart(4, '0'))

function decode(text: string) {
  if (typeof text !== 'string') throw new TypeError('loads() expects a string')
  try {
    return JSON.parse(text, (key, value, context) => {
      if (typeof value !== 'number' || Number.isSafeInteger(value)) return value
      // Engines without source text must not silently round a large integer token.
      if (!context?.source) throw new RangeError('Cannot preserve this number without JSON source text')
      return /^-?[0-9]+$/.test(context.source) ? BigInt(context.source) : value
    })
  } catch (error) {
    if (error instanceof SyntaxError) throw new JSONDecodeError(error.message)
    throw error
  }
}

function dump(value: unknown) {
  const active = new Set()
  function encode(item, depth) {
    if (depth > 256) throw new RangeError('JSON nesting limit exceeded')
    if (item === null) return 'null'
    if (typeof item === 'string') return quote(item)
    if (typeof item === 'boolean' || typeof item === 'number' || typeof item === 'bigint') return String(item)
    if (typeof item !== 'object') throw new TypeError('Not a JSON value')
    if (active.has(item)) throw new JSONDecodeError('Circular reference detected')
    active.add(item)
    try {
      if (Array.isArray(item)) return '[' + item.map(v => encode(v, depth + 1)).join(', ') + ']'
      const proto = Object.getPrototypeOf(item)
      if (proto !== null && proto !== Object.prototype) throw new TypeError('Expected a dictionary')
      const entries = item[mapping]?.entries.values() ?? Object.keys(item).map(key => ({key, slot:key}))
      const parts = []
      for (const {key, slot} of entries) {
        if (key !== null && !['string', 'number', 'boolean', 'bigint'].includes(typeof key))
          throw new TypeError('Invalid JSON dictionary key')
        const entry = Object.getOwnPropertyDescriptor(item, slot)
        if (!entry || !Object.hasOwn(entry, 'value')) throw new TypeError('Expected a data property')
        parts.push(quote(String(key)) + ': ' + encode(entry.value, depth + 1))
      }
      return '{' + parts.join(', ') + '}'
    } finally {
      active.delete(item)
    }
  }
  return encode(value, 0)
}

const json: PythonJson = {loads: decode, dumps: dump}
module.exports = json
