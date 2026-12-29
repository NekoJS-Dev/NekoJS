export interface NekoModuleApi {
  createRequire(metaUrl: string): NekoRequire
  readonly builtinModules: string[]
  isBuiltin(id: unknown): boolean
}

const modulesTable = globalThis.__nekoScriptModules

export interface NekoRequire {
  (id: string): unknown
  resolve(id: string): string
}

function createRequire(metaUrl: string): NekoRequire {
  return globalThis.__nekoScriptLoader.createRequire(metaUrl)
}

function builtinModuleNames(): string[] {
  return Object.keys(modulesTable).filter(id => !id.startsWith('node:') ||
    !Object.hasOwn(modulesTable, id.slice(5)) || modulesTable[id.slice(5)] !== modulesTable[id])
}

function isBuiltin(id: unknown): boolean {
  return Object.hasOwn(modulesTable, String(id))
}

const moduleApi: NekoModuleApi = {
  createRequire,
  get builtinModules(): string[] { return builtinModuleNames() },
  isBuiltin
}

module.exports = moduleApi
