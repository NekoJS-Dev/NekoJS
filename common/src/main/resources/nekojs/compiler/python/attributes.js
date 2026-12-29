function __nekoAttr(value, key, ...defaults) {
  if (value != null && key in Object(value)) {
    if (defaults.length === 0) return value[key]
    try { return value[key] } catch (error) {
      if (!__nekoExcIs(error, AttributeError)) throw error
    }
  }
  if (defaults.length) return defaults[0]
  throw new AttributeError("object has no attribute '" + key + "'")
}
function __nekoHasAttr(value, key) {
  const missing = Symbol()
  return __nekoAttr(value, key, missing) !== missing
}
function __nekoDelAttr(value, key) {
  if (value == null || !Object.hasOwn(value, key) || !Reflect.deleteProperty(value, key))
    throw new AttributeError("object has no attribute '" + key + "'")
  return null
}
function __nekoSetAttr(value, key, item) {
  value[key] = item
  return null
}
