const {chromium} = require('playwright');
const sharp = require('sharp');
const fs = require('fs/promises');
const path = require('path');
const {createHash} = require('crypto');

const root = path.resolve(__dirname, '../../..');
const baseUrl = process.env.CHART_DEMO_URL || 'http://127.0.0.1:4173/';
const stage = process.argv[2] || 'final';
if (!/^[a-z0-9-]+$/i.test(stage)) throw new Error('Invalid stage name');

async function main() {
  const directory = path.join(process.env.CHART_SCREENSHOTS_DIR || path.join(root, 'demo/charts/build/screenshots/hypotheses'), stage);
  await fs.mkdir(directory, {recursive: true});
  const results = process.env.CHART_RESULTS_DIR || path.join(__dirname, 'hypotheses');
  await fs.mkdir(results, {recursive: true});
  const destination = path.join(results, `wasm-${stage}.json`);
  try {
    await fs.access(destination);
    throw new Error(`Refusing to overwrite ${destination}`);
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
  }
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_BIN || 'C:/Program Files/Google/Chrome/Application/chrome.exe',
    headless: true,
    args: ['--no-proxy-server'],
  });
  const result = {
    stage,
    baseUrl,
    startedUtc: new Date().toISOString(),
    browser: browser.version(),
    records: [],
    errors: [],
    limits: 'Instrumented production Wasm bundle. First matched draw per identity/revision/view; not GPU completion, native allocation, physical presentation, or a paired speed comparison.',
  };
  try {
    for (const viewport of [{width: 1440, height: 900}, {width: 390, height: 844}]) {
      for (const parameters of [
        {size: 600, batch: 1, views: 1, scale: 'numeric'},
        {size: 100000, batch: 1, views: 1, scale: 'time'},
        {size: 100000, batch: 100, views: 3, scale: 'numeric'},
        {size: 600, batch: 100, views: 3, scale: 'time'},
      ]) {
        const page = await browser.newPage({viewport, hasTouch: viewport.width < 500});
        const errors = [];
        page.on('pageerror', error => errors.push(error.message));
        const url = new URL(baseUrl);
        url.search = new URLSearchParams({benchmark: 'pipeline', ...parameters}).toString();
        try {
          await page.goto(url.toString(), {waitUntil: 'networkidle'});
          const client = await page.context().newCDPSession(page);
          await client.send('Tracing.start', {categories: 'devtools.timeline', transferMode: 'ReturnAsStream'});
          await page.waitForFunction(() => window.__chartDiagnostics?.some(record => record.type === 'complete'), null, {timeout: 90000});
          const measurement = await page.evaluate(() => window.__chartDiagnostics.find(record => record.type === 'complete'));
          const tracingComplete = new Promise(resolve => client.once('Tracing.tracingComplete', resolve));
          await client.send('Tracing.end');
          const {stream} = await tracingComplete;
          let trace = '';
          while (true) {
            const chunk = await client.send('IO.read', {handle: stream});
            trace += chunk.data;
            if (chunk.eof) break;
          }
          await client.send('IO.close', {handle: stream});
          await client.detach();
          const prefix = `${viewport.width}-${parameters.size}-b${parameters.batch}-v${parameters.views}-${parameters.scale}`;
          const traceFile = path.join(directory, `${prefix}-trace.json`);
          await fs.writeFile(traceFile, trace);
          const durations = JSON.parse(trace).traceEvents
            .filter(event => event.name === 'FireAnimationFrame' && event.ph === 'X' && Number.isFinite(event.dur))
            .map(event => event.dur / 1000).sort((a, b) => a - b);
          const frameCallbackWorkMs = {
            count: durations.length,
            median: durations[Math.floor(durations.length / 2)] ?? null,
            p95: durations[Math.floor(durations.length * 0.95)] ?? null,
            total: durations.reduce((sum, value) => sum + value, 0),
            note: 'All frame callbacks in the capture window; includes unrelated/first-use frame work. Not cadence or revision-matched latency.',
          };
          result.records.push({viewport, parameters, measurement, frameCallbackWorkMs, traceFile, traceSha256: createHash('sha256').update(trace).digest('hex'), errors});
          if (errors.length) throw new Error(errors.join('\n'));
          const {counters, ingestion, publicationMarks, matchedDrawSamples, latencySummary} = measurement;
          if (counters.receivedPoints !== 100 * parameters.batch || counters.publishedRevisions !== 101) {
            throw new Error('Publication/ingestion counters disagree');
          }
          if (ingestion.A.size !== parameters.size || ingestion.A.firstSampleId !== 100 * parameters.batch ||
              ingestion.A.lastSampleId !== parameters.size + 100 * parameters.batch - 1 ||
              !ingestion.A.initialSnapshotPreserved || !ingestion.A.dataObjectSharedWithComposite ||
              !ingestion.B.dataObjectSharedWithComposite || !ingestion.B.snapshotObjectUnchanged || !ingestion.B.sourceIdentityStable) {
            throw new Error('Ingestion or independent-source identity changed');
          }
          if (!latencySummary.publishToDrawNs.count) throw new Error('No matched post-warm-up draws');
          const published = new Set(publicationMarks.map(mark => `${mark.sourceIdentity}:${mark.revision}`));
          for (const sample of matchedDrawSamples) {
            if (!published.has(`${sample.sourceIdentity}:${sample.revision}`) || sample.publishToDrawNs < 0 || sample.drawElapsedNs < 0) {
              throw new Error('Invalid revision match or duration');
            }
          }
          const last = publicationMarks[publicationMarks.length - 1];
          for (let view = 0; view < parameters.views; view++) {
            if (!matchedDrawSamples.some(sample => sample.view === view && sample.sourceIdentity === last.sourceIdentity && sample.revision === last.revision)) {
              throw new Error(`Final publication was not drawn in view ${view}`);
            }
          }
          const filename = `${prefix}.png`;
          const screenshot = await page.screenshot({path: path.join(directory, filename)});
          const stats = await sharp(screenshot).stats();
          if (stats.channels.slice(0, 3).reduce((sum, channel) => sum + channel.stdev, 0) < 15) {
            throw new Error('Blank diagnostic canvas');
          }
          const pixels = await sharp(screenshot).ensureAlpha().raw().toBuffer({resolveWithObject: true});
          const dataPixelsPerView = Array(parameters.views).fill(0);
          const viewHeight = pixels.info.height / parameters.views;
          for (let y = 0; y < pixels.info.height; y++) {
            const localY = y % viewHeight;
            if (localY < 80 || localY > viewHeight - 35) continue;
            for (let x = 65; x < pixels.info.width - 12; x++) {
              const offset = (y * pixels.info.width + x) * 4;
              const matches = [[38, 70, 83, 3], [42, 157, 143, 18], [231, 111, 81, 18]].some(color =>
                color.slice(0, 3).every((value, channel) => Math.abs(value - pixels.data[offset + channel]) < color[3]));
              if (matches) dataPixelsPerView[Math.min(parameters.views - 1, Math.floor(y / viewHeight))]++;
            }
          }
          result.records[result.records.length - 1].dataPixelsPerView = dataPixelsPerView;
          if (dataPixelsPerView.some(count => count < 20)) throw new Error('No series pixels inside a plot region');
        } finally {
          await page.close();
          await fs.writeFile(destination, JSON.stringify(result, null, 2) + '\n');
        }
      }
    }
  } catch (error) {
    result.errors.push(error.stack || error.message);
    throw error;
  } finally {
    result.finishedUtc = new Date().toISOString();
    await fs.writeFile(destination, JSON.stringify(result, null, 2) + '\n');
    await browser.close();
  }
  console.log(JSON.stringify({browser: result.browser, scenarios: result.records.length, errors: result.errors}));
}

main().catch(error => {console.error(error); process.exitCode = 1;});
