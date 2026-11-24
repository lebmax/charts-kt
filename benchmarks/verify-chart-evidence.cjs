const fs = require('fs');
const path = require('path');
const {createHash} = require('crypto');
const {execFileSync} = require('child_process');

const root = path.resolve(__dirname, '..');
const hash = bytes => createHash('sha256').update(bytes).digest('hex');

function safeRepositoryPath(value, label) {
  if (typeof value !== 'string' || !value || value.includes('\0') ||
      path.posix.isAbsolute(value) || path.win32.isAbsolute(value) ||
      value.split(/[\\/]/).some(part => !part || part === '.' || part === '..')) {
    throw new Error(`${label} is not a safe repository-relative path`);
  }
  return value.replace(/\\/g, '/');
}

function isInsideRoot(repositoryRoot, candidate) {
  const relative = path.relative(repositoryRoot, candidate);
  return relative !== '..' && !relative.startsWith(`..${path.sep}`) && !path.isAbsolute(relative);
}

function verifyEvidence({repositoryRoot = root, reportDirectory, reportPaths}) {
  const resolvedRoot = path.resolve(repositoryRoot);
  const report = path.resolve(resolvedRoot, reportDirectory);
  if (!isInsideRoot(resolvedRoot, report)) throw new Error('Report path escapes repository');

  if (!reportPaths || !Array.isArray(reportPaths.reports)) throw new Error('Invalid report path mapping');
  const mappings = new Map();
  for (const entry of reportPaths.reports) {
    const original = safeRepositoryPath(entry.original, 'Mapped original path');
    const destination = safeRepositoryPath(entry.destination, 'Mapped destination path');
    if (!original.endsWith('.md') || destination !== original.slice(0, -3) + '.txt') {
      throw new Error(`Invalid Markdown report mapping: ${original}`);
    }
    if (!/^[a-f0-9]{64}$/.test(entry.sha256) || !/^(?:[a-f0-9]{40}|[a-f0-9]{64})$/.test(entry.gitBlob)) {
      throw new Error(`Invalid source hashes for mapped report: ${original}`);
    }
    if (mappings.has(original)) throw new Error(`Duplicate report mapping: ${original}`);
    mappings.set(original, {destination, sha256: entry.sha256, gitBlob: entry.gitBlob});
  }

  const manifest = fs.readFileSync(path.join(report, 'SHA256SUMS'), 'utf8');
  const lines = manifest.split(/\r?\n/);
  if (lines.at(-1) === '') lines.pop();
  if (!lines.length || !lines[0]) throw new Error('Empty evidence manifest');

  const reportRepositoryPath = path.relative(resolvedRoot, report).split(path.sep).join('/');
  for (const line of lines) {
    const match = /^([a-f0-9]{64})  (.+)$/.exec(line);
    if (!match) throw new Error(`Invalid checksum record: ${line}`);
    const [, expected, relative] = match;
    const safeRelative = safeRepositoryPath(relative, 'Evidence path');
    const original = path.posix.join(reportRepositoryPath, safeRelative);
    const mapping = mappings.get(original);
    if (!mapping && safeRelative.toLowerCase().endsWith('.md')) {
      throw new Error(`Unmapped Markdown evidence path: ${original}`);
    }
    if (mapping && mapping.sha256 !== expected) {
      throw new Error(`Manifest checksum differs from source mapping: ${original}`);
    }

    const repositoryPath = mapping ? mapping.destination : original;
    const file = path.resolve(resolvedRoot, ...repositoryPath.split('/'));
    if (!isInsideRoot(resolvedRoot, file)) throw new Error('Evidence path escapes repository');
    const indexed = execFileSync('git', ['show', `:${repositoryPath}`], {
      cwd: resolvedRoot,
      maxBuffer: 64 * 1024 * 1024,
      windowsHide: true
    });
    if (hash(fs.readFileSync(file)) !== expected || hash(indexed) !== expected) {
      throw new Error(`Evidence bytes changed on disk or in Git index: ${relative}`);
    }
    if (mapping) {
      const indexedBlob = execFileSync('git', ['rev-parse', `:${repositoryPath}`], {
        cwd: resolvedRoot,
        encoding: 'utf8',
        windowsHide: true
      }).trim();
      if (indexedBlob !== mapping.gitBlob) {
        throw new Error(`Git index blob differs from source mapping: ${original}`);
      }
    }
  }
  return lines.length;
}

if (require.main === module) {
  const reportPaths = JSON.parse(fs.readFileSync(path.join(root, 'migration/report-paths.json'), 'utf8'));
  const reportDirectory = process.argv[2] || 'demo/charts/benchmarks/regression-recovery';
  const count = verifyEvidence({reportDirectory, reportPaths});
  console.log(`Verified ${count} evidence SHA-256 sums on disk and in the Git index.`);
}

module.exports = {verifyEvidence};
