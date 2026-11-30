const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs/promises');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { chromium } = require('playwright');
const sharp = require('sharp');

async function main() {
    const runDirectory = path.resolve(process.argv[2]);
    const run = JSON.parse(await fs.readFile(path.join(runDirectory, 'run.json'), 'utf8'));
    const output = path.join(runDirectory, 'browser');
    await fs.mkdir(output);
    const browser = await chromium.launch({
        executablePath: process.env.CHROME_BIN || 'C:/Program Files/Google/Chrome/Application/chrome.exe',
        headless: true,
        args: ['--no-proxy-server'],
    });
    const results = [];
    try {
        for (const candidate of run.results.filter(item => ['charts-kt', 'plotly'].includes(item.candidate))) {
            assert.equal(candidate.execution, 'passed');
            const exports = candidate.artifacts.filter(item => item.file.endsWith('.html'));
            assert.equal(exports.length, 2);
            for (const artifact of exports) {
                const file = path.join(runDirectory, artifact.file);
                const bytes = await fs.readFile(file);
                assert.equal(crypto.createHash('sha256').update(bytes).digest('hex'), artifact.sha256);
                for (const viewport of [{ width: 1280, height: 800 }, { width: 390, height: 844 }]) {
                    const page = await browser.newPage({ viewport });
                    const errors = [];
                    page.on('pageerror', error => errors.push(error.message));
                    try {
                        const scriptResponse = page.waitForResponse(response => response.url().endsWith('/plotly-2.35.3.min.js'));
                        await page.goto(pathToFileURL(file).href, { waitUntil: 'networkidle' });
                        const response = await scriptResponse;
                        assert.equal(response.status(), 200);
                        const engineSha = crypto.createHash('sha256').update(await response.body()).digest('hex');
                        await page.waitForFunction(() => {
                            const plot = document.querySelector('.js-plotly-plot');
                            return plot && plot._fullLayout && plot.querySelector('.main-svg');
                        });
                        const observed = await page.evaluate(() => {
                            const plot = document.querySelector('.js-plotly-plot');
                            const rectangle = plot.getBoundingClientRect();
                            return {
                                version: Plotly.version,
                                width: rectangle.width,
                                viewportWidth: window.innerWidth,
                                horizontalOverflow: document.documentElement.scrollWidth > window.innerWidth,
                                traces: plot.data.map(trace => ({ type: trace.type, x: trace.x, y: trace.y, z: trace.z })),
                                heatmapImages: plot.querySelectorAll('.heatmaplayer image').length,
                                barPaths: plot.querySelectorAll('.barlayer .point path').length,
                            };
                        });
                        assert.equal(observed.version, '2.35.3');
                        if (artifact.file.endsWith('grid.html')) {
                            assert.deepEqual(observed.traces[0].z, [[1, null, 3], [4, 5, 6]]);
                            assert.equal(observed.heatmapImages, 1);
                        } else {
                            assert.deepEqual(observed.traces.flatMap(trace => Array.from(trace.y)), [3, 4, 2]);
                            assert.equal(observed.barPaths, 3);
                        }
                        assert.deepEqual(errors, []);
                        const screenshot = `${artifact.file.replace('.html', '')}-${viewport.width}.png`;
                        const pixels = await page.screenshot({ path: path.join(output, screenshot), fullPage: true });
                        const stats = await sharp(pixels).stats();
                        const variation = stats.channels.slice(0, 3).reduce((sum, channel) => sum + channel.stdev, 0);
                        assert.ok(variation > 15, `Blank export: ${screenshot}`);
                        results.push({ candidate: candidate.candidate, file: artifact.file, viewport,
                            engineSha256: engineSha, observed, screenshot, errors });
                    } finally {
                        await page.close();
                    }
                }
            }
        }
        assert.equal(results.length, 8);
        const report = { browser: browser.version(), playwright: require('playwright/package.json').version,
            scope: 'Static HTML exports only; not Kotlin host lifecycle, native rendering, or performance.', results };
        await fs.writeFile(path.join(output, 'browser.json'), JSON.stringify(report, null, 2) + '\n', { flag: 'wx' });
        process.stdout.write(`Verified ${results.length} rendered exports\n`);
    } finally {
        await browser.close();
    }
}

main().catch(error => {
    process.stderr.write(error.stack + '\n');
    process.exitCode = 1;
});
