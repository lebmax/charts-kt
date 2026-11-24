const fs = require('fs');
const path = require('path');
const {createHash} = require('crypto');
const {execFileSync} = require('child_process');

const root = path.resolve(__dirname, '..');
const report = path.resolve(root, process.argv[2] || 'demo/charts/benchmarks/regression-recovery');
const lines = fs.readFileSync(path.join(report, 'SHA256SUMS'), 'utf8').trim().split(/\r?\n/);
if (!lines.length || !lines[0]) throw new Error('Empty evidence manifest');
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
for (const line of lines) {
  const match = /^([a-f0-9]{64})  (.+)$/.exec(line);
  if (!match) throw new Error(`Invalid checksum record: ${line}`);
  const [, expected, relative] = match;
  if (path.isAbsolute(relative) || relative.split(/[\\/]/).includes('..')) throw new Error('Evidence path escapes report');
  const file = path.join(report, relative);
  const repositoryPath = path.relative(root, file).split(path.sep).join('/');
  const indexed = execFileSync('git', ['show', `:${repositoryPath}`], {cwd: root, maxBuffer: 64 * 1024 * 1024, windowsHide: true});
  if (hash(fs.readFileSync(file)) !== expected || hash(indexed) !== expected) {
    throw new Error(`Evidence bytes changed on disk or in Git index: ${relative}`);
  }
}
console.log(`Verified ${lines.length} evidence SHA-256 sums on disk and in the Git index.`);
