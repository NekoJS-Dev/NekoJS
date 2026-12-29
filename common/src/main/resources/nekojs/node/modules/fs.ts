export type NekoFsPromises = import('node:fs/promises').NekoFsPromises

export interface NekoFsModule {
  readonly F_OK: number
  readonly R_OK: number
  readonly W_OK: number
  readonly X_OK: number
  existsSync(path: unknown): boolean
  accessSync(path: unknown, mode?: unknown): void
  readFileSync(path: unknown, options?: unknown): import('node:buffer').Buffer | string
  writeFileSync(path: unknown, data: unknown, options?: unknown): void
  appendFileSync(path: unknown, data: unknown, options?: unknown): void
  mkdirSync(path: unknown, options?: unknown): void
  rmSync(path: unknown, options?: unknown): void
  unlinkSync(path: unknown): void
  readdirSync(path: unknown, options?: unknown): string[] | NekoDirent[]
  statSync(path: unknown): NekoStats
  lstatSync(path: unknown): NekoStats
  renameSync(oldPath: unknown, newPath: unknown): void
  copyFileSync(source: unknown, destination: unknown): void
  realpathSync(path: unknown): string
  readlinkSync(path: unknown): string
  readFile(path: unknown, callback: NekoFsCallback<import('node:buffer').Buffer | string>): void
  readFile(path: unknown, options: unknown, callback: NekoFsCallback<import('node:buffer').Buffer | string>): void
  writeFile(path: unknown, data: unknown, callback: NekoFsCallback<void>): void
  writeFile(path: unknown, data: unknown, options: unknown, callback: NekoFsCallback<void>): void
  appendFile(path: unknown, data: unknown, callback: NekoFsCallback<void>): void
  appendFile(path: unknown, data: unknown, options: unknown, callback: NekoFsCallback<void>): void
  mkdir(path: unknown, callback: NekoFsCallback<void>): void
  mkdir(path: unknown, options: unknown, callback: NekoFsCallback<void>): void
  rm(path: unknown, callback: NekoFsCallback<void>): void
  rm(path: unknown, options: unknown, callback: NekoFsCallback<void>): void
  unlink(path: unknown, callback: NekoFsCallback<void>): void
  readdir(path: unknown, callback: NekoFsCallback<string[] | NekoDirent[]>): void
  readdir(path: unknown, options: unknown, callback: NekoFsCallback<string[] | NekoDirent[]>): void
  stat(path: unknown, callback: NekoFsCallback<NekoStats>): void
  lstat(path: unknown, callback: NekoFsCallback<NekoStats>): void
  rename(oldPath: unknown, newPath: unknown, callback: NekoFsCallback<void>): void
  copyFile(source: unknown, destination: unknown, callback: NekoFsCallback<void>): void
  realpath(path: unknown, callback: NekoFsCallback<string>): void
  access(path: unknown, callback: NekoFsCallback<void>): void
  access(path: unknown, mode: number, callback: NekoFsCallback<void>): void
  readonly promises: NekoFsPromises
}

const internal = globalThis.__nekoNodeInternal
const { runtime, callbackResult, promiseResult, encodingFromOptions, recursiveFromOptions, forceFromOptions } = internal
const { Buffer, wrapBuffer, unwrapBuffer } = globalThis.__nekoNodeBuffer

export interface NekoStats {
  dev: number
  ino: number
  mode: number
  nlink: number
  uid: number
  gid: number
  rdev: number
  size: number
  blksize: number
  blocks: number
  atimeMs: number
  mtimeMs: number
  ctimeMs: number
  birthtimeMs: number
  isFile(): boolean
  isDirectory(): boolean
  isSymbolicLink(): boolean
  isBlockDevice(): boolean
  isCharacterDevice(): boolean
  isFIFO(): boolean
  isSocket(): boolean
  isOther(): boolean
}

function wrapStats(stats: any): NekoStats {
  return {
    dev: 0,
    ino: 0,
    mode: 0,
    nlink: 0,
    uid: 0,
    gid: 0,
    rdev: 0,
    size: Number(stats.size()),
    blksize: 0,
    blocks: 0,
    atimeMs: Number(stats.atimeMs()),
    mtimeMs: Number(stats.mtimeMs()),
    ctimeMs: Number(stats.ctimeMs()),
    birthtimeMs: Number(stats.birthtimeMs()),
    isFile: (): boolean => stats.isFile(),
    isDirectory: (): boolean => stats.isDirectory(),
    isSymbolicLink: (): boolean => stats.isSymbolicLink(),
    isBlockDevice: (): boolean => false,
    isCharacterDevice: (): boolean => false,
    isFIFO: (): boolean => false,
    isSocket: (): boolean => false,
    isOther: (): boolean => stats.isOther()
  }
}

export interface NekoDirent {
  name: string
  isFile(): boolean
  isDirectory(): boolean
  isSymbolicLink(): boolean
  isBlockDevice(): boolean
  isCharacterDevice(): boolean
  isFIFO(): boolean
  isSocket(): boolean
}

interface NekoWriteFlag { append: boolean; exclusive: boolean }

/** Reject unsupported write flags and preserve exclusive creation for `wx`, `x` and `ax`. */
function writeFlagFromOptions(options: unknown, defaultFlag: string): NekoWriteFlag {
  let flag = defaultFlag
  if (options && typeof options === 'object' && typeof (options as Record<string, unknown>).flag === 'string') {
    flag = String((options as Record<string, unknown>).flag)
  }
  if (flag === 'w') return { append: false, exclusive: false }
  if (flag === 'wx' || flag === 'x') return { append: false, exclusive: true }
  if (flag === 'a') return { append: true, exclusive: false }
  if (flag === 'ax') return { append: true, exclusive: true }
  throw new Error(`Unsupported fs flag '${flag}' (supported: w, wx, x, a, ax)`)
}

function existsSync(path: unknown): boolean { return runtime.fs().existsSync(String(path)) }
function accessSync(path: unknown, mode?: unknown): void { runtime.fs().access(String(path), Number(mode) || 0) }
function readFileSync(path: unknown, options?: unknown): import('node:buffer').Buffer | string {
  const encoding = encodingFromOptions(options)
  if (encoding) return String(runtime.fs().readFileString(String(path), encoding))
  return wrapBuffer(runtime.fs().readFileBuffer(String(path)))
}
function writeData(path: unknown, data: unknown, options: unknown, defaultFlag: string): void {
  const flag = writeFlagFromOptions(options, defaultFlag)
  const buffer = unwrapBuffer(ArrayBuffer.isView(data) ? Buffer.from(data) : data)
  if (buffer) runtime.fs().writeFileBuffer(String(path), buffer, flag.append, flag.exclusive)
  else runtime.fs().writeFile(String(path), String(data ?? ''), encodingFromOptions(options) || 'utf8', flag.append, flag.exclusive)
}
function writeFileSync(path: unknown, data: unknown, options?: unknown): void { writeData(path, data, options, 'w') }
function appendFileSync(path: unknown, data: unknown, options?: unknown): void { writeData(path, data, options, 'a') }
function mkdirSync(path: unknown, options?: unknown): void { runtime.fs().mkdir(String(path), recursiveFromOptions(options)) }
function rmSync(path: unknown, options?: unknown): void { runtime.fs().rm(String(path), recursiveFromOptions(options), forceFromOptions(options)) }
function unlinkSync(path: unknown): void {
  try {
    runtime.fs().unlink(String(path))
  } catch (error) {
    const message = String(error)
    if (!message.includes('[NEKO-2006]')) throw error
    throw Object.assign(new Error(message), { code: 'EISDIR', cause: error })
  }
}
function withFileTypesFromOptions(options: unknown): boolean {
  return !!(options && typeof options === 'object' && (options as Record<string, unknown>).withFileTypes)
}
function toDirent(dir: string, name: string): NekoDirent {
  let stats: any
  try { stats = runtime.fs().lstat(runtime.path().join(dir, name)) } catch (_) { stats = undefined }
  return {
    name,
    isFile: (): boolean => !!stats && stats.isFile(),
    isDirectory: (): boolean => !!stats && stats.isDirectory(),
    isSymbolicLink: (): boolean => !!stats && stats.isSymbolicLink(),
    isBlockDevice: (): boolean => false,
    isCharacterDevice: (): boolean => false,
    isFIFO: (): boolean => false,
    isSocket: (): boolean => false
  }
}
function readdirSync(path: unknown, options?: unknown): string[] | NekoDirent[] {
  const dir = String(path)
  const names = Array.from<string>(runtime.fs().readdir(dir))
  if (!withFileTypesFromOptions(options)) return names
  return names.map((name) => toDirent(dir, name))
}
function statSync(path: unknown): NekoStats { return wrapStats(runtime.fs().stat(String(path))) }
function lstatSync(path: unknown): NekoStats { return wrapStats(runtime.fs().lstat(String(path))) }
function renameSync(oldPath: unknown, newPath: unknown): void { runtime.fs().rename(String(oldPath), String(newPath)) }
function copyFileSync(source: unknown, destination: unknown): void { runtime.fs().copyFile(String(source), String(destination)) }
function realpathSync(path: unknown): string { return String(runtime.fs().realpath(String(path))) }
function readlinkSync(path: unknown): string { return String(runtime.fs().readlink(String(path))) }

export type NekoFsCallback<T = unknown> = (error: unknown, value?: T) => void

function requireCallback(cb: unknown): NekoFsCallback {
  if (typeof cb !== 'function') throw new TypeError('Callback must be a function')
  return cb as NekoFsCallback
}

function readFile(path: unknown, options?: unknown): Promise<import('node:buffer').Buffer | string> { return promiseResult(() => readFileSync(path, options)) }
function writeFile(path: unknown, data: unknown, options?: unknown): Promise<void> { return promiseResult(() => writeFileSync(path, data, options)) }
function appendFile(path: unknown, data: unknown, options?: unknown): Promise<void> { return promiseResult(() => appendFileSync(path, data, options)) }
function mkdir(path: unknown, options?: unknown): Promise<void> { return promiseResult(() => mkdirSync(path, options)) }
function rm(path: unknown, options?: unknown): Promise<void> { return promiseResult(() => rmSync(path, options)) }
function unlink(path: unknown): Promise<void> { return promiseResult(() => unlinkSync(path)) }
function readdir(path: unknown, options?: unknown): Promise<string[] | NekoDirent[]> { return promiseResult(() => readdirSync(path, options)) }
function stat(path: unknown): Promise<NekoStats> { return promiseResult(() => statSync(path)) }
function lstat(path: unknown): Promise<NekoStats> { return promiseResult(() => lstatSync(path)) }
function rename(oldPath: unknown, newPath: unknown): Promise<void> { return promiseResult(() => renameSync(oldPath, newPath)) }
function copyFile(source: unknown, destination: unknown): Promise<void> { return promiseResult(() => copyFileSync(source, destination)) }
function realpath(path: unknown): Promise<string> { return promiseResult(() => realpathSync(path)) }
function access(path: unknown, mode?: unknown): Promise<void> { return promiseResult(() => accessSync(path, mode)) }

const fsPromises: NekoFsPromises = {
  readFile,
  writeFile,
  appendFile,
  mkdir,
  rm,
  unlink,
  readdir,
  stat,
  lstat,
  rename,
  copyFile,
  realpath,
  access
}

const fs: NekoFsModule = {
  F_OK: 0,
  R_OK: 4,
  W_OK: 2,
  X_OK: 1,
  existsSync,
  accessSync,
  readFileSync,
  writeFileSync,
  appendFileSync,
  mkdirSync,
  rmSync,
  unlinkSync,
  readdirSync,
  statSync,
  lstatSync,
  renameSync,
  copyFileSync,
  realpathSync,
  readlinkSync,
  readFile(path: unknown, optionsOrCallback?: unknown, callback?: unknown): void {
    const hasOptions = typeof optionsOrCallback === 'object' || typeof optionsOrCallback === 'string'
    const cb = hasOptions ? callback : optionsOrCallback
    callbackResult(requireCallback(cb), () => readFileSync(path, hasOptions ? optionsOrCallback : undefined))
  },
  writeFile(path: unknown, data: unknown, optionsOrCallback?: unknown, callback?: unknown): void {
    const hasOptions = typeof optionsOrCallback === 'object' || typeof optionsOrCallback === 'string'
    const cb = hasOptions ? callback : optionsOrCallback
    callbackResult(requireCallback(cb), () => writeFileSync(path, data, hasOptions ? optionsOrCallback : undefined))
  },
  appendFile(path: unknown, data: unknown, optionsOrCallback?: unknown, callback?: unknown): void {
    const hasOptions = typeof optionsOrCallback === 'object' || typeof optionsOrCallback === 'string'
    const cb = hasOptions ? callback : optionsOrCallback
    callbackResult(requireCallback(cb), () => appendFileSync(path, data, hasOptions ? optionsOrCallback : undefined))
  },
  mkdir(path: unknown, optionsOrCallback?: unknown, callback?: unknown): void {
    const hasOptions = typeof optionsOrCallback === 'object'
    const cb = hasOptions ? callback : optionsOrCallback
    callbackResult(requireCallback(cb), () => mkdirSync(path, hasOptions ? optionsOrCallback : undefined))
  },
  rm(path: unknown, optionsOrCallback?: unknown, callback?: unknown): void {
    const hasOptions = typeof optionsOrCallback === 'object'
    const cb = hasOptions ? callback : optionsOrCallback
    callbackResult(requireCallback(cb), () => rmSync(path, hasOptions ? optionsOrCallback : undefined))
  },
  unlink(path: unknown, callback?: unknown): void {
    callbackResult(requireCallback(callback), () => unlinkSync(path))
  },
  readdir(path: unknown, optionsOrCallback?: unknown, callback?: unknown): void {
    const hasOptions = typeof optionsOrCallback === 'object' || typeof optionsOrCallback === 'string'
    const cb = hasOptions ? callback : optionsOrCallback
    callbackResult(requireCallback(cb), () => readdirSync(path, hasOptions ? optionsOrCallback : undefined))
  },
  stat(path: unknown, callback?: unknown): void {
    callbackResult(requireCallback(callback), () => statSync(path))
  },
  lstat(path: unknown, callback?: unknown): void {
    callbackResult(requireCallback(callback), () => lstatSync(path))
  },
  rename(oldPath: unknown, newPath: unknown, callback?: unknown): void {
    callbackResult(requireCallback(callback), () => renameSync(oldPath, newPath))
  },
  copyFile(source: unknown, destination: unknown, callback?: unknown): void {
    callbackResult(requireCallback(callback), () => copyFileSync(source, destination))
  },
  realpath(path: unknown, callback?: unknown): void {
    callbackResult(requireCallback(callback), () => realpathSync(path))
  },
  access(path: unknown, modeOrCallback?: unknown, callback?: unknown): void {
    const hasMode = typeof modeOrCallback === 'number'
    const cb = hasMode ? callback : modeOrCallback
    callbackResult(requireCallback(cb), () => accessSync(path, hasMode ? modeOrCallback : undefined))
  },
  promises: fsPromises
}

module.exports = fs
