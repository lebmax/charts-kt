const fs = require('fs');
const path = require('path');
const {execFileSync} = require('child_process');

const root = path.resolve(__dirname, '..');
const baseline = process.argv[2] || 'feature/chart-pipeline-optimization';
const modules = ['maps-kt-charts-core', 'maps-kt-charts', 'maps-kt-charts-plotly'];

function declarations(text) {
  const result = new Map();
  let owner;
  for (const line of text.split(/\r?\n/)) {
    const header = line.match(/\bclass ([^\s:{]+).*\{$/);
    if (header) {
      owner = header[1];
      result.set(owner, new Set());
    } else if (line === '}') {
      owner = undefined;
    } else if (owner && /^\s+(public|protected) /.test(line)) {
      result.get(owner).add(line.trim().replace(/\bfinal /g, ''));
    }
  }
  return result;
}

const missing = [];
for (const module of modules) {
  const file = `${module}/api/${module}.api`;
  const before = declarations(execFileSync('git', ['show', `${baseline}:${file}`], {cwd: root, encoding: 'utf8'}));
  const after = declarations(fs.readFileSync(path.join(root, file), 'utf8'));
  for (const [owner, members] of before) {
    if (!after.has(owner)) missing.push(`${file}: removed ${owner}`);
    else for (const member of members) {
      if (!after.get(owner).has(member)) missing.push(`${file}: ${owner}: ${member}`);
    }
  }
}
if (missing.length) {
  console.error(missing.join('\n'));
  process.exitCode = 1;
} else {
  console.log(`All previous chart JVM API classes and member descriptors are present (${baseline}).`);
}
