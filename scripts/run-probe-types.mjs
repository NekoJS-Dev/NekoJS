#!/usr/bin/env node
// Run Probe type and completion checks in parallel, including tasks from package.json.
// Each TypeScript worker reuses parsed source files from node_modules across checks.

import { spawn } from 'node:child_process';
import { existsSync, readFileSync, statSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Worker, isMainThread, parentPort, workerData } from 'node:worker_threads';

const SCRIPT_PATH = fileURLToPath(import.meta.url);
const ROOT_DIR = path.resolve(path.dirname(SCRIPT_PATH), '..');

const TOP_LEVEL_TSCONFIGS = [
  { configPath: 'common/src/test/probe-ts/tsconfig.json', noEmit: true },
  { configPath: 'common/src/test/probe-ts/tsconfig.community.json', noEmit: true },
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
  'test:probe-workspaces',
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
  'test:probe-script-modules',
  'test:probe-recipe-input-alias',
  'test:probe-native-recipe-handlers',
  'test:probe-global-type-simplification',
  'test:probe-mixin-hooks',
];

async function runWorker() {
  const { default: ts } = await import('typescript');
  const { tasks, rootDir } = workerData;
  const nodeModulesSegment = `${path.sep}node_modules${path.sep}`;
  const libSourceCache = new Map();
  const formatHost = {
    getCurrentDirectory: () => rootDir,
    getCanonicalFileName: (f) => (ts.sys.useCaseSensitiveFileNames ? f : f.toLowerCase()),
    getNewLine: () => '\n',
  };

  const failures = [];

  for (const task of tasks) {
    const absConfigPath = path.resolve(rootDir, task.configPath);
    const configResult = ts.readConfigFile(absConfigPath, ts.sys.readFile);
    if (configResult.error) {
      failures.push({
        label: task.label,
        output: ts.formatDiagnostics([configResult.error], formatHost),
      });
      continue;
    }

    const parsed = ts.parseJsonConfigFileContent(
      configResult.config,
      ts.sys,
      path.dirname(absConfigPath),
      task.noEmit ? { noEmit: true } : undefined,
      absConfigPath,
    );

    if (parsed.errors.length > 0) {
      failures.push({
        label: task.label,
        output: ts.formatDiagnostics(parsed.errors, formatHost),
      });
      continue;
    }

    const options = { ...parsed.options, noEmit: true };
    if (task.project) {
      options.noCheck = false;
      options.allowImportingTsExtensions = true;
    }
    const baseHost = ts.createCompilerHost(options, /* setParentNodes */ true);
    const origGetSourceFile = baseHost.getSourceFile.bind(baseHost);

    baseHost.getSourceFile = (fileName, languageVersionOrOptions, onError, shouldCreateNewSourceFile) => {
      const normalized = path.resolve(fileName);
      if (!shouldCreateNewSourceFile && normalized.includes(nodeModulesSegment)) {
        const langKey = typeof languageVersionOrOptions === 'object' && languageVersionOrOptions !== null
          ? `${languageVersionOrOptions.languageVersion}:${languageVersionOrOptions.impliedNodeFormat ?? ''}:${languageVersionOrOptions.setExternalModuleIndicator ? 1 : 0}`
          : String(languageVersionOrOptions);
        const cacheKey = `${normalized}|${langKey}`;
        let cached = libSourceCache.get(cacheKey);
        if (!cached) {
          cached = origGetSourceFile(fileName, languageVersionOrOptions, onError, false);
          if (cached) {
            libSourceCache.set(cacheKey, cached);
          }
        }
        return cached;
      }
      return origGetSourceFile(fileName, languageVersionOrOptions, onError, shouldCreateNewSourceFile);
    };

    const program = ts.createProgram({
      rootNames: parsed.fileNames, options, host: baseHost, projectReferences: parsed.projectReferences,
    });
    const diagnostics = ts.getPreEmitDiagnostics(program);
    if (diagnostics.length > 0) {
      failures.push({
        label: task.label,
        output: ts.formatDiagnostics(diagnostics, formatHost),
      });
    }
  }

  parentPort.postMessage({ failures });
}

// Keep user projects separate from repository fixtures. Read the same config
// as the editor, including Probe paths, and never execute or emit user code.
function projectTasks(paths) {
  if (!paths.length) throw new Error('Supply a script directory or a tsconfig.json / jsconfig.json path.');
  const tscTasks = paths.map(input => {
    let configPath = path.resolve(input);
    if (statSync(configPath).isDirectory()) {
      const preferred = path.join(configPath, 'tsconfig.json');
      configPath = existsSync(preferred) ? preferred : path.join(configPath, 'jsconfig.json');
    }
    return { label: configPath, configPath, noEmit: true, project: true };
  });
  return { tscTasks, nodeTasks: [] };
}

function collectTasks() {
  const pkg = JSON.parse(readFileSync(path.join(ROOT_DIR, 'package.json'), 'utf8'));
  const scripts = pkg.scripts ?? {};

  const tscTasks = TOP_LEVEL_TSCONFIGS.map((entry) => ({
    label: `tsc -p ${entry.configPath}${entry.noEmit ? ' --noEmit' : ''}`,
    configPath: entry.configPath,
    noEmit: entry.noEmit,
  }));
  const nodeTasks = [];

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
        const pIndex = rest.indexOf('-p');
        if (pIndex === -1 || !rest[pIndex + 1]) {
          throw new Error(`Unsupported tsc args in "${scriptName}": ${part}`);
        }
        tscTasks.push({
          label: `${scriptName}: ${part}`,
          configPath: rest[pIndex + 1],
          noEmit: rest.includes('--noEmit'),
        });
      } else if (head === 'node') {
        nodeTasks.push({
          label: `${scriptName}: ${part}`,
          args: rest,
        });
      } else {
        throw new Error(`Unsupported command in "${scriptName}": ${part}`);
      }
    }
  }
  return { tscTasks, nodeTasks };
}

function runNodeTask(task) {
  return new Promise((resolve) => {
    const child = spawn(process.execPath, task.args, {
      cwd: ROOT_DIR,
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let stdout = '';
    let stderr = '';
    child.stdout.on('data', (chunk) => { stdout += chunk; });
    child.stderr.on('data', (chunk) => { stderr += chunk; });
    child.on('error', (err) => {
      resolve({ label: task.label, ok: false, output: `${stdout}\n${stderr}\n${err.message}`.trim() });
    });
    child.on('close', (code) => {
      resolve({ label: task.label, ok: code === 0, output: `${stdout}\n${stderr}`.trim() });
    });
  });
}

function runTscWorker(tasks) {
  return new Promise((resolve, reject) => {
    const worker = new Worker(SCRIPT_PATH, {
      workerData: { tasks, rootDir: ROOT_DIR },
    });
    worker.on('message', (msg) => {
      if (msg.fatal) {
        reject(new Error(msg.fatal));
      } else {
        resolve(msg.failures);
      }
    });
    worker.on('error', reject);
    worker.on('exit', (code) => {
      if (code !== 0) {
        reject(new Error(`Typecheck worker exited with code ${code}`));
      }
    });
  });
}

async function main() {
  const { tscTasks, nodeTasks } = process.argv[2] === '--project'
    ? projectTasks(process.argv.slice(3)) : collectTasks();
  const totalCount = tscTasks.length + nodeTasks.length;
  const envJobs = Number.parseInt(process.env.PROBE_TYPECHECK_JOBS ?? '', 10);
  const cpuCount = typeof os.availableParallelism === 'function'
    ? os.availableParallelism()
    : os.cpus().length;
  const workerCount = Number.isInteger(envJobs) && envJobs > 0
    ? Math.min(envJobs, tscTasks.length)
    : Math.max(1, Math.min(cpuCount, 4, tscTasks.length));

  const startMs = Date.now();
  console.log(
    `Running ${tscTasks.length} Probe tsconfigs (${workerCount} TS workers) + ${nodeTasks.length} completion checks...`,
  );

  const buckets = Array.from({ length: workerCount }, () => []);
  tscTasks.forEach((task, idx) => {
    buckets[idx % workerCount].push(task);
  });

  const [workerFailureLists, nodeResults] = await Promise.all([
    Promise.all(buckets.map((bucket) => runTscWorker(bucket))),
    Promise.all(nodeTasks.map((task) => runNodeTask(task))),
  ]);

  const failures = [
    ...workerFailureLists.flat(),
    ...nodeResults.filter((r) => !r.ok).map((r) => ({ label: r.label, output: r.output })),
  ];

  const elapsedSec = ((Date.now() - startMs) / 1000).toFixed(1);
  if (failures.length > 0) {
    for (const failure of failures) {
      console.error(`\n[FAIL] ${failure.label}`);
      if (failure.output) console.error(failure.output.trim());
    }
    console.error(`\nProbe typecheck failed: ${failures.length}/${totalCount} tasks failed in ${elapsedSec}s.`);
    process.exit(1);
  }
  console.log(`All ${totalCount} Probe typecheck tasks passed in ${elapsedSec}s.`);
}

if (!isMainThread) {
  runWorker().catch((err) => {
    parentPort.postMessage({ fatal: err?.stack ?? String(err) });
    process.exit(1);
  });
} else {
  main().catch((err) => {
    console.error(err);
    process.exit(1);
  });
}
