const assert = require('assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const {createHash} = require('crypto');
const {execFileSync} = require('child_process');
const {verifyEvidence} = require('./verify-chart-evidence.cjs');

const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'chart-evidence-self-test-'));
const reportDirectory = 'demo/charts/benchmarks/regression-recovery';
const reportPath = path.join(tempRoot, reportDirectory);
const reportFile = path.join(reportPath, 'RESULTS.txt');
const manifestFile = path.join(reportPath, 'SHA256SUMS');
const bytes = Buffer.from('temporary renamed evidence\r\nwith exact bytes\0', 'utf8');
const sha256 = createHash('sha256').update(bytes).digest('hex');
let fixtureGitBlob;
let passed = 0;

function git(...args) {
  return execFileSync('git', args, {cwd: tempRoot, encoding: 'utf8', windowsHide: true}).trim();
}

function writeManifest(relative = 'RESULTS.md') {
  fs.writeFileSync(manifestFile, `${sha256}  ${relative}\n`, 'utf8');
}

function mapping(destination = `${reportDirectory}/RESULTS.txt`, gitBlob = fixtureGitBlob) {
  return {
    reports: [{
      original: `${reportDirectory}/RESULTS.md`,
      destination,
      sha256,
      gitBlob
    }]
  };
}

function verify(reportPaths = mapping(), directory = reportDirectory) {
  return verifyEvidence({repositoryRoot: tempRoot, reportDirectory: directory, reportPaths});
}

function expectFailure(label, operation, expectedError) {
  assert.throws(operation, expectedError, label);
  passed++;
}

try {
  fs.mkdirSync(reportPath, {recursive: true});
  fs.writeFileSync(reportFile, bytes);
  writeManifest();
  git('init', '-q');
  git('add', '--', `${reportDirectory}/RESULTS.txt`);
  fixtureGitBlob = git('rev-parse', `:${reportDirectory}/RESULTS.txt`);

  assert.strictEqual(verify(), 1, 'explicit renamed Markdown mapping should verify');
  passed++;

  fs.unlinkSync(reportFile);
  expectFailure('missing mapped evidence', () => verify(), /ENOENT/);
  fs.writeFileSync(reportFile, bytes);

  fs.writeFileSync(reportFile, Buffer.from('corrupt evidence', 'utf8'));
  expectFailure('corrupt mapped evidence', () => verify(), /bytes changed/);
  fs.writeFileSync(reportFile, bytes);

  fs.writeFileSync(reportFile, Buffer.from('corrupt index evidence', 'utf8'));
  git('add', '--', `${reportDirectory}/RESULTS.txt`);
  fs.writeFileSync(reportFile, bytes);
  expectFailure('corrupt index with intact disk bytes', () => verify(), /bytes changed/);
  git('add', '--', `${reportDirectory}/RESULTS.txt`);

  expectFailure('wrong source blob', () => verify(mapping(`${reportDirectory}/RESULTS.txt`, '0'.repeat(40))), /blob differs/);
  const wrongHash = mapping();
  wrongHash.reports[0].sha256 = '0'.repeat(64);
  expectFailure('wrong source checksum', () => verify(wrongHash), /checksum differs/);

  expectFailure('unmapped Markdown evidence', () => verify({reports: []}), /Unmapped Markdown evidence path/);

  writeManifest('../outside.txt');
  expectFailure('manifest path escape', () => verify(), /safe repository-relative path/);
  writeManifest();

  expectFailure('mapping destination escape', () => verify(mapping('../outside.txt')), /safe repository-relative path/);
  expectFailure('report directory escape', () => verify(mapping(), '../outside'), /Report path escapes repository/);

  console.log(`Passed ${passed} chart evidence self-tests.`);
} finally {
  assert.strictEqual(path.dirname(path.resolve(tempRoot)), path.resolve(os.tmpdir()));
  assert.ok(path.basename(tempRoot).startsWith('chart-evidence-self-test-'));
  fs.rmSync(tempRoot, {recursive: true, force: true});
}
