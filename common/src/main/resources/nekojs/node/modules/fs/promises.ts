export type NekoStats = import('node:fs').NekoStats
export type NekoDirent = import('node:fs').NekoDirent

export interface NekoFsPromises {
  readFile(path: unknown, options?: unknown): Promise<import('node:buffer').Buffer | string>
  writeFile(path: unknown, data: unknown, options?: unknown): Promise<void>
  appendFile(path: unknown, data: unknown, options?: unknown): Promise<void>
  mkdir(path: unknown, options?: unknown): Promise<void>
  rm(path: unknown, options?: unknown): Promise<void>
  unlink(path: unknown): Promise<void>
  readdir(path: unknown, options?: unknown): Promise<string[] | NekoDirent[]>
  stat(path: unknown): Promise<NekoStats>
  lstat(path: unknown): Promise<NekoStats>
  rename(oldPath: unknown, newPath: unknown): Promise<void>
  copyFile(source: unknown, destination: unknown): Promise<void>
  realpath(path: unknown): Promise<string>
  access(path: unknown, mode?: unknown): Promise<void>
}

const promises: NekoFsPromises = require('node:fs').promises
module.exports = promises
