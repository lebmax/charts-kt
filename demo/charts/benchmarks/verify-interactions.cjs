const { chromium } = require('playwright');
const sharp = require('sharp');
const fs = require('fs/promises');
const path = require('path');
process.chdir(path.resolve(__dirname, '../../..'));

const output = path.resolve(process.env.CHART_SCREENSHOTS_DIR || 'demo/charts/build/screenshots/data-separation');

async function main() {
  await fs.mkdir(output, { recursive: true });
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_BIN || (process.platform === 'win32' ? 'C:/Program Files/Google/Chrome/Application/chrome.exe' : undefined),
    headless: true,
    args: ['--no-proxy-server'],
  });
  const errors = [];
  const results = [];
  try {
    for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
      const page = await browser.newPage({ viewport, hasTouch: viewport.width < 500 });
      page.on('pageerror', error => errors.push(error.message));
      await page.goto(process.env.CHART_DEMO_URL || 'http://127.0.0.1:4173/', { waitUntil: 'networkidle' });
      await page.waitForTimeout(3500);
      const prefix = viewport.width > 500 ? 'desktop' : 'mobile';
      const canvas = page.locator('canvas').first();
      const box = await canvas.boundingBox();
      if (!box || box.width < 300 || box.height < 600) throw new Error('Canvas framing is invalid');
      async function capture(name) {
        const image = await page.screenshot({ path: path.join(output, `${prefix}-${name}.png`) });
        const stats = await sharp(image).stats();
        const variance = stats.channels.slice(0, 3).reduce((sum, channel) => sum + channel.stdev, 0);
        if (variance < 15) throw new Error(`Blank rendering: ${prefix}-${name}`);
        return image;
      }
      await capture('streaming');
      const frames = await page.evaluate(() => new Promise(resolve => {
        const samples = [];
        let previous;
        function tick(now) {
          if (previous !== undefined) samples.push(now - previous);
          previous = now;
          if (samples.length >= 120) {
            samples.sort((a, b) => a - b);
            resolve({ medianMs: samples[60], p95Ms: samples[114] });
          } else requestAnimationFrame(tick);
        }
        requestAnimationFrame(tick);
      }));
      // Static time/log chart makes visual interaction comparisons deterministic.
      await page.mouse.click(viewport.width * 3 / 8, 24);
      await page.waitForTimeout(500);
      const before = await capture('time-log');
      await page.mouse.click(48, 92);
      await page.waitForTimeout(150);
      const hidden = await capture('legend-hidden');
      if (before.equals(hidden)) throw new Error('Legend toggle did not affect rendering');
      await page.mouse.click(48, 92);
      await page.waitForTimeout(150);
      const pixels = await sharp(await page.screenshot()).ensureAlpha().raw().toBuffer({ resolveWithObject: true });
      let target;
      for (let y = 135; y < viewport.height - 80 && !target; y++) {
        for (let x = 65; x < viewport.width - 20; x++) {
          const offset = (y * pixels.info.width + x) * 4;
          if (pixels.data[offset] > 220 && pixels.data[offset + 1] > 110 && pixels.data[offset + 1] < 190 && pixels.data[offset + 2] < 140) {
            target = { x, y };
            break;
          }
        }
      }
      if (!target) throw new Error('Could not locate observation point');
      await page.mouse.move(target.x, target.y, { steps: 12 });
      await page.waitForTimeout(200);
      await capture('point-hover');
      await page.mouse.click(target.x, target.y);
      await page.waitForTimeout(150);
      const selected = await capture('point-selected');
      await page.keyboard.down('Control');
      await page.mouse.click(target.x, target.y);
      await page.keyboard.up('Control');
      await page.waitForTimeout(150);
      const toggled = await capture('point-toggled');
      if (selected.equals(toggled)) throw new Error('Ctrl selection toggle did not affect rendering');
      await page.mouse.move(viewport.width * 0.55, viewport.height * 0.5);
      await page.mouse.wheel(0, -400);
      await page.waitForTimeout(300);
      const zoom = await capture('zoom');
      if (before.equals(zoom)) throw new Error('Zoom did not affect rendering');
      await page.mouse.move(viewport.width * 0.55, viewport.height * 0.5);
      await page.mouse.down();
      await page.mouse.move(viewport.width * 0.65, viewport.height * 0.6, { steps: 12 });
      await page.mouse.up();
      await capture('pan');
      await page.keyboard.down('Shift');
      await page.mouse.move(viewport.width * 0.25, viewport.height * 0.25);
      await page.mouse.down();
      await page.mouse.move(viewport.width * 0.7, viewport.height * 0.7, { steps: 12 });
      await page.mouse.up();
      await page.keyboard.up('Shift');
      await capture('selection');
      await page.mouse.dblclick(viewport.width * 0.55, viewport.height * 0.5);
      await capture('reset');
      if (viewport.width < 500) {
        const client = await page.context().newCDPSession(page);
        const x = viewport.width * 0.55;
        const y = viewport.height * 0.5;
        const prePinch = await page.screenshot();
        await client.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ id: 1, x: x - 30, y }, { id: 2, x: x + 30, y }] });
        for (let step = 1; step <= 8; step++) {
          await client.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ id: 1, x: x - 30 - step * 5, y }, { id: 2, x: x + 30 + step * 5, y }] });
          await page.waitForTimeout(25);
        }
        await client.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
        await page.waitForTimeout(200);
        const pinched = await capture('pinch');
        if (prePinch.equals(pinched)) throw new Error('Pinch did not affect rendering');
        await client.detach();
      }
      await page.mouse.click(viewport.width * 5 / 8, 24);
      await page.waitForTimeout(300);
      await capture('bars-group');
      await page.mouse.click(viewport.width / 2, 78);
      await page.waitForTimeout(200);
      await capture('bars-stack');
      await page.mouse.click(viewport.width * 5 / 6, 78);
      await page.waitForTimeout(200);
      await capture('bars-overlay');
      await page.mouse.click(viewport.width * 7 / 8, 24);
      await page.waitForTimeout(300);
      await page.mouse.move(viewport.width * 0.55, viewport.height * 0.5, { steps: 12 });
      await capture('heatmap');
      results.push({ viewport, canvas: box, frameCadence: frames });
      await page.close();
    }
    await fs.writeFile(path.join(output, 'results.json'), JSON.stringify({ results, errors }, null, 2));
    console.log(JSON.stringify({ results, errors }));
    if (errors.length) throw new Error('Browser errors recorded');
  } finally {
    await browser.close();
  }
}

main().catch(error => { console.error(error); process.exitCode = 1; });
