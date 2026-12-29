export interface SchemaIssue {
  readonly kind: 'type' | 'required' | 'cycle' | 'limit'
  readonly path: string
  readonly segments: readonly (string | number)[]
  readonly expected: string
  readonly actual: string
}

export type ParseResult<T> =
  | { readonly ok: true; readonly value: T }
  | { readonly ok: false; readonly issues: readonly SchemaIssue[] }

export interface DataSchema<T> {
  parse(value: unknown): T
  safeParse(value: unknown): ParseResult<T>
}

export interface NekoSchemaModule {
  readonly Schema: { of<T>(): DataSchema<T> }
}

// The compiler emits only data. Neither descriptors nor input properties are evaluated as code.
const has = Object.hasOwn
const own = Object.getOwnPropertyDescriptor
const MAX_DEPTH = 64
const MAX_ITEMS = 65536
const MAX_STRING = 1048576
const MAX_ISSUES = 20

function kind(value) {
  if (value === null) return 'null'
  if (Array.isArray(value)) return 'array'
  if (typeof value === 'number' && !Number.isFinite(value)) return 'non-finite number'
  return typeof value
}

function invalid() {
  throw new TypeError('[NEKO-1035] Invalid or unsupported schema descriptor')
}

// Descriptor access and value access use the same own-data-property rule.
function data(object, key) {
  if (object === null || typeof object !== 'object') invalid()
  const entry = own(object, key)
  if (!entry || !has(entry, 'value')) invalid()
  return entry.value
}

function record(value) {
  if (value === null || typeof value !== 'object') invalid()
  const proto = Object.getPrototypeOf(value)
  if (proto !== null && proto !== Object.prototype) invalid()
}

// Copy the validated plan into closure-owned data. Descriptors can be recursive
// through node indices, so validation never follows edges recursively.
function plan(descriptor) {
  record(descriptor)
  if (data(descriptor, 'version') !== 1) invalid()
  const graph = data(descriptor, 'nodes')
  if (!Array.isArray(graph)) invalid()
  const count = data(graph, 'length')
  if (count < 1 || count > 2048) invalid()
  let budget = MAX_ITEMS
  let characters = MAX_STRING
  function index(i) {
    if (!Number.isInteger(i) || i < 0 || i >= count) invalid()
    return i
  }
  function list(items, convert) {
    if (!Array.isArray(items) || Object.getPrototypeOf(items) !== Array.prototype) invalid()
    const length = data(items, 'length')
    if ((budget -= length) < 0 || Reflect.ownKeys(items).length !== length + 1) invalid()
    const values = []
    for (let i = 0; i < length; i++) values.push(convert(data(items, i)))
    return values
  }
  const root = index(data(descriptor, 'root'))
  const nodes = list(graph, node => {
    record(node)
    const tag = data(node, 'kind')
    switch (tag) {
      case 'string':
      case 'number':
      case 'boolean':
        return { kind: tag }
      case 'array':
      case 'nullable':
        return { kind: tag, item: index(data(node, 'item')) }
      case 'tuple': {
        const items = list(data(node, 'items'), index)
        const required = has(node, 'required') ? data(node, 'required') : items.length
        if (!Number.isInteger(required) || required < 0 || required > items.length) invalid()
        const rest = has(node, 'rest') ? index(data(node, 'rest')) : undefined
        return { kind: tag, items, required, rest }
      }
      case 'enum': {
        const values = list(data(node, 'values'), value => {
          if (!['string', 'number', 'boolean', 'null'].includes(kind(value))) invalid()
          if (typeof value === 'string' && (characters -= value.length) < 0) invalid()
          return value
        })
        if (values.length === 0) invalid()
        const summary = values.slice(0, 16).map(v => String(v).slice(0, 64)).join(' | ')
        return { kind: tag, values: new Set(values), summary }
      }
      case 'object': {
        const fields = new Map()
        list(data(node, 'fields'), field => {
          record(field)
          const name = data(field, 'name')
          if (typeof name !== 'string' || fields.has(name) || (characters -= name.length) < 0) invalid()
          const optional = has(field, 'optional') ? data(field, 'optional') : false
          if (typeof optional !== 'boolean') invalid()
          fields.set(name, { type: index(data(field, 'type')), optional })
        })
        const extra = has(node, 'index') ? index(data(node, 'index')) : undefined
        if (extra !== undefined && fields.size) invalid()
        return { kind: tag, fields, extra }
      }
      case 'union':
      case 'variant': {
        const nullable = has(node, 'nullable') ? data(node, 'nullable') : false
        if (typeof nullable !== 'boolean') invalid()
        const branches = list(data(node, 'branches'), index)
        if (!branches.length || branches.length > 512) invalid()
        if (tag === 'union') return { kind: tag, nullable, branches }
        const field = data(node, 'field')
        if (typeof field !== 'string' || (characters -= field.length) < 0) invalid()
        return { kind: tag, field, nullable, branches }
      }
      default:
        invalid()
    }
  })
  // Resolve every dispatch table up front. Only concrete object branches
  // with disjoint data tags are allowed, including for handwritten plans.
  for (const node of nodes) {
    if (node.kind === 'nullable' && nodes[node.item].kind === 'nullable') invalid()
    // The compiler flattens unions. Reject non-consuming edges in external plans.
    if (node.kind === 'union' && node.branches.some(i => ['union', 'nullable'].includes(nodes[i].kind))) invalid()
    if (node.kind !== 'variant') continue
    if (node.branches.length < 2) invalid()
    const cases = new Map()
    const summary = []
    for (const index of node.branches) {
      const branch = nodes[index]
      if (branch.kind !== 'object') invalid()
      const field = branch.fields.get(node.field)
      if (!field || field.optional || nodes[field.type].kind !== 'enum') invalid()
      for (const value of nodes[field.type].values) {
        if (--budget < 0 || cases.has(value)) invalid()
        cases.set(value, branch)
        if (summary.length < 16) summary.push(String(value).slice(0, 64))
      }
    }
    node.cases = cases
    node.summary = summary.join(' | ')
  }
  return { root, nodes }
}

function pathOf(parts) {
  return '$' + parts.map(part => typeof part === 'number' ? '[' + part + ']'
    : /^[A-Za-z_$][A-Za-z_$0-9]*$/.test(part) ? '.' + part : '[' + JSON.stringify(part) + ']').join('')
}

interface ValidationFrame {
  value: unknown
  exit?: boolean
  type?: number
  path?: PropertyKey[]
  parent?: unknown
  key?: PropertyKey
}

function validate(schema, input) {
  const budget = { available: MAX_ITEMS, fields: MAX_ITEMS * 4, characters: MAX_STRING }
  return validateBranch(schema, input, schema.root, [], new Set(), budget)
}

// Object and array traversal is iterative. Only an untagged union starts a nested
// branch. Failed alternatives share the work budget but never publish partial copies.
function validateBranch(schema, input, root, prefix, active, budget) {
  const issues = []
  const top = Object.create(null)
  const stack: ValidationFrame[] = [{ value: input, type: root, path: prefix, parent: top, key: 'value' }]
  function issue(path, expected, actual, reason = 'type') {
    if (issues.length < MAX_ISSUES) issues.push({ kind: reason, path: pathOf(path), segments: path, expected, actual })
  }
  while (stack.length && issues.length < MAX_ISSUES) {
    const frame = stack.pop()
    const { value, type, path, parent, key } = frame
    if (frame.exit) {
      active.delete(value)
      continue
    }
    if (path.length > MAX_DEPTH || --budget.available < 0) {
      issue(path, 'bounded JSON data', 'size or depth limit', 'limit')
      break
    }
    const actual = kind(value)
    let node = type == null ? null : schema.nodes[type]
    if (node?.kind === 'nullable') node = value === null ? null : schema.nodes[node.item]
    if (value === null && node?.nullable) {
      parent[key] = null
      continue
    }
    if (node?.kind === 'union') {
      let matched = false
      for (const branch of node.branches) {
        const result = validateBranch(schema, value, branch, path, new Set(active), budget)
        if (result.ok) {
          parent[key] = result.value
          matched = true
          break
        }
        const fatal = result.issues.find(issue => issue.kind === 'limit' || issue.kind === 'cycle')
        if (fatal) return { ok: false, issues: [fatal] }
      }
      if (!matched) issue(path, 'one of the declared alternatives', actual)
      continue
    }
    if (node?.kind === 'variant') {
      if (actual !== 'object') {
        issue(path, 'tagged object', actual)
        continue
      }
      const tag = own(value, node.field)
      if (!tag || !tag.enumerable || !has(tag, 'value')) {
        issue([...path, node.field], node.summary, tag ? 'accessor or hidden property' : 'missing',
          tag ? 'type' : 'required')
        continue
      }
      const selected = node.cases.get(tag.value)
      if (selected === undefined) {
        issue([...path, node.field], node.summary, kind(tag.value))
        continue
      }
      node = selected
    }
    if (node?.kind === 'enum') {
      if (!node.values.has(value)) {
        issue(path, node.summary, actual)
        continue
      }
    } else if (node && actual !== (node.kind === 'tuple' ? 'array' : node.kind)) {
      issue(path, node.kind, actual)
      continue
    }
    if (typeof value === 'string' && (budget.characters -= value.length) < 0) {
      issue(path, 'bounded string', 'size limit', 'limit')
      break
    }
    if (actual === 'boolean' || actual === 'string' || actual === 'number' || actual === 'null') {
      parent[key] = value
      continue
    }
    if (actual !== 'object' && actual !== 'array') {
      issue(path, 'JSON value', actual)
      continue
    }
    const array = actual === 'array'
    const prototype = Object.getPrototypeOf(value)
    if (array ? prototype !== Array.prototype : prototype !== Object.prototype && prototype !== null) {
      issue(path, 'plain JSON data', 'object instance')
      continue
    }
    if (active.has(value)) {
      issue(path, 'acyclic JSON data', 'cycle', 'cycle')
      continue
    }
    const keys = array ? null : Reflect.ownKeys(value as object)
    const size = array ? (value as unknown[]).length : keys.length
    if (size > budget.available || stack.length + size > MAX_ITEMS) {
      issue(path, 'bounded collection', 'size limit', 'limit')
      break
    }
    if (array && node?.kind === 'tuple' && (size < node.required ||
        (node.rest === undefined && size > node.items.length))) {
      const maximum = node.rest === undefined ? node.items.length : 'unbounded'
      issue(path, 'tuple of length ' + node.required + '..' + maximum, 'length ' + size)
      continue
    }
    if (array && Reflect.ownKeys(value as object).length !== size + 1) {
      issue(path, 'dense JSON array', 'sparse or extended array')
      continue
    }
    if (node?.kind === 'object') {
      if ((budget.fields -= node.fields.size) < 0) {
        issue(path, 'bounded object', 'field check limit', 'limit')
        break
      }
      for (const [name, field] of node.fields) {
        if (!field.optional && !has(value as object, name)) {
          issue([...path, name], schema.nodes[field.type].kind, 'missing', 'required')
          if (issues.length === MAX_ISSUES) break
        }
      }
    }
    const copy = array ? [] : Object.create(null)
    parent[key] = copy
    active.add(value)
    stack.push({ exit: true, value })
    for (let i = size - 1; i >= 0; i--) {
      const name = array ? i : keys[i]
      if (!array && (typeof name !== 'string' || (budget.characters -= name.length) < 0)) {
        issue(path, 'bounded JSON keys', 'invalid key or size limit', 'limit')
        break
      }
      const data = own(value, name)
      if (!data || !data.enumerable || !has(data, 'value')) {
        issue([...path, name], 'own data property', 'accessor or missing property')
        if (issues.length === MAX_ISSUES) break
        continue
      }
      const child = array
        ? (node?.kind === 'tuple' ? node.items[i] ?? node.rest : node?.item)
        : node?.fields.get(name)?.type ?? node?.extra
      stack.push({ value: data.value, type: child, path: [...path, name], parent: copy, key: name })
    }
  }
  return issues.length ? { ok: false, issues } : { ok: true, value: top.value }
}

const Schema = Object.freeze({
  of() {
    throw new TypeError('[NEKO-1035] Schema.of<T>() requires a direct named import in TypeScript or TSX')
  },
  fromDescriptor(descriptor) {
    const schema = plan(descriptor)
    return Object.freeze({
      safeParse(value) { return validate(schema, value) },
      parse(value) {
        const result = validate(schema, value)
        if (result.ok) return result.value
        const first = result.issues[0]
        const error: TypeError & { issues?: readonly SchemaIssue[] } = new TypeError('[NEKO-1036] ' + first.path + ' expected ' + first.expected + ', got ' + first.actual)
        error.issues = result.issues
        throw error
      }
    })
  }
})
const types: NekoSchemaModule = Object.freeze({ Schema })
module.exports = types
