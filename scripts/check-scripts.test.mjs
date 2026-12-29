import { test } from 'node:test'
import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const run = fileURLToPath(new URL('./run-probe-types.mjs', import.meta.url))

test('project checks keep syntax and cross-file diagnostics and emit no user code', t => {
  const root = mkdtempSync(join(tmpdir(), 'neko-project-'))
  t.after(() => rmSync(root, {recursive:true, force:true}))
  const write = (file, source) => writeFileSync(join(root, file), source)
  const check = path => spawnSync(process.execPath, [run, '--project', path], {encoding:'utf8'})
  write('jsconfig.json', JSON.stringify({
    compilerOptions: {target:'ESNext', module:'ESNext', moduleResolution:'bundler',
      strict:true, skipLibCheck:true, noCheck:true, jsx:'preserve', paths:{'kit':['./kit.mts']}},
    include:['./*.ts','./*.mts','./*.tsx']
  }))
  write('kit.mts', 'export function label(n: number) { return String(n) }')
  write('entry.ts', 'import {label} from "kit"; label("oops")')
  write('broken.tsx', 'const x = <item>')
  const failed = check(root)
  assert.equal(failed.status, 1, failed.stderr)
  assert.match(failed.stderr, /broken\.tsx.*TS17008/)
  assert.match(failed.stderr, /entry\.ts.*TS2345/)
  write('entry.ts', 'import {label} from "./kit.mts"; label(42)')
  write('broken.tsx', 'export {}')
  const passed = check(join(root,'jsconfig.json'))
  assert.equal(passed.status, 0, passed.stderr)
  assert.deepEqual(readdirSync(root).sort(), ['broken.tsx','entry.ts','jsconfig.json','kit.mts'])
})
