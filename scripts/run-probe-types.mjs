#!/usr/bin/env node
/**
 * Runs all Probe TypeScript typechecks and completion checks in parallel.
 *
 * Reads the sub-scripts defined in package.json so individual `npm run test:probe-*`
 * scripts remain the single source of truth while `npm run test:probe-types` executes
 * every independent `tsc` / `node` check across available CPU cores.
 */

import { spawn } from 'node:child_process';
import { readFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT_DIR = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const TSC_BIN = path.join(ROOT_DIR, 'node_modules', 'typescript', 'bin', 'tsc');

const pkg = JSON.parse(readFileSync(path.join(ROOT_DIR, 'package.json'), 'utf8'));
const scripts = pkg.scripts ?? {};

const TOP_LEVEL_TSCONFIGS = [
  ['-p', 'common/src/test/probe-ts/tsconfig.json', '--noEmit'],
  ['-p', 'common/src/test/probe-ts/tsconfig.node-types.json', '--noEmit'],
  ['-p', 'common/src/test/probe-ts/tsconfig.community.json', '--noEmit'],
];

const PROBE_SCRIPTS = [
  'test:probe-enum-heritage',
  'test:probe-generic-adapter',
  'test:probe-raw-input',
  'test:probe-bean-exclusion',
  'test:probe-wildcard-collection',
  'test:probe-constructor-input',
  'test:probe-dependency-closure',
  'test:probe-result-variance',
  'test:probe-character-projection',
  'test:probe-interface-merge',
  'test:probe-manual-references',
  'test:probe-object-projection',
  'test:probe-collection-input',
  'test:probe-static-shadowing',
  'test:probe-synthetic-contract',
  'test:probe-class-bounds',
  'test:probe-method-bounds',
  'test:probe-inherited-bean',
  'test:probe-event-imports',
  'test:probe-owner-generics',
  'test:probe-method-selectors',
  'test:probe-mixed-quote-import',
  'test:probe-wildcard-optional',
  'test:probe-erased-method-contract',
  'test:probe-sam-proxy-input',
  'test:probe-constable-values',
  'test:probe-capture-return-contract',
  'test:probe-complete-capture',
  'test:probe-stream-capture-return',
  'test:probe-bean-method-projection',
  'test:probe-script-input-shapes',
  'test:probe-i18n',
  'test:probe-script-output',
  'test:probe-api-modules',
  'test:probe-recipe-input-alias',
  'test:probe-native-recipe-handlers',
  'test:probe-global-type-simplification',
  'test:probe-mixin-hooks',
];

function collectTasks() {
  const tasks = TOP_LEVEL_TSCONFIGS.map((args) => ({
    label: `tsc ${args.join(' ')}`,
    cmd: process.execPath,
    args: [TSC_BIN, ...args],
  }));

  for (const scriptName of PROBE_SCRIPTS) {
    const raw = scripts[scriptName];
    if (!raw) {
      throw new Error(`Missing script "${scriptName}" in package.json`);
    }
    const parts = raw.split('&&').map((s) => s.trim()).filter(Boolean);
    for (const part of parts) {
      const tokens = part.split(/\s+/);
      const head = tokens[0];
      const rest = tokens.slice(1);
      if (head === 'tsc') {
        tasks.push({
          label: `${scriptName}: ${part}`,
          cmd: process.execPath,
          args: [TSC_BIN, ...rest],
        });
      } else if (head === 'node') {
        tasks.push({
          label: `${scriptName}: ${part}`,
          cmd: process.execPath,
          args: rest,
        });
      } else {
        throw new Error(`Unsupported command in "${scriptName}": ${part}`);
      }
    }
  }
  return tasks;
}

function runTask(task) {
  return new Promise((resolve) => {
    const child = spawn(task.cmd, task.args, {
      cwd: ROOT_DIR,
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let stdout = '';
    let stderr = '';
    child.stdout.on('data', (chunk) => { stdout += chunk; });
    child.stderr.on('data', (chunk) => { stderr += chunk; });
    child.on('error', (err) => {
      resolve({ task, code: 1, stdout, stderr: `${stderr}\n${err.message}` });
    });
    child.on('close', (code) => {
      resolve({ task, code: code ?? 1, stdout, stderr });
    });
  });
}

async function main() {
  const tasks = collectTasks();
  const envJobs = Number.parseInt(process.env.PROBE_TYPECHECK_JOBS ?? '', 10);
  const cpuCount = typeof os.availableParallelism === 'function'
    ? os.availableParallelism()
    : os.cpus().length;
  const concurrency = Number.isInteger(envJobs) && envJobs > 0
    ? envJobs
    : Math.max(2, Math.min(cpuCount, 8));

  const startMs = Date.now();
  console.log(`Running ${tasks.length} Probe typecheck tasks with concurrency=${concurrency}...`);

  let nextIndex = 0;
  const failures = [];

  async function worker() {
    while (true) {
      const idx = nextIndex++;
      if (idx >= tasks.length) return;
      const result = await runTask(tasks[idx]);
      if (result.code !== 0) {
        failures.push(result);
        console.error(`\n[FAIL] ${result.task.label} (exit ${result.code})`);
        if (result.stdout.trim()) console.error(result.stdout.trim());
        if (result.stderr.trim()) console.error(result.stderr.trim());
      }
    }
  }

  await Promise.all(Array.from({ length: Math.min(concurrency, tasks.length) }, () => worker()));

  const elapsedSec = ((Date.now() - startMs) / 1000).toFixed(1);
  if (failures.length > 0) {
    console.error(`\nProbe typecheck failed: ${failures.length}/${tasks.length} tasks failed in ${elapsedSec}s.`);
    process.exit(1);
  }
  console.log(`All ${tasks.length} Probe typecheck tasks passed in ${elapsedSec}s.`);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
