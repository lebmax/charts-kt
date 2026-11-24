const {chromium} = require('playwright');
const sharp = require('sharp');
const fs = require('fs/promises');
const path = require('path');
process.chdir(path.resolve(__dirname, '../../..'));

async function blueLegendPixels(image) {
  const {data, info} = await sharp(image)
    .extract({left: 16, top: 170, width: 42, height: 32}).removeAlpha().raw().toBuffer({resolveWithObject: true});
  let count = 0;
  for (let i = 0; i < data.length; i += info.channels) {
    if (Math.abs(data[i] - 99) < 5 && Math.abs(data[i + 1] - 110) < 5 && Math.abs(data[i + 2] - 250) < 5) count++;
  }
  return count;
}

(async () => {
  const output = path.resolve(process.env.CHART_SCREENSHOTS_DIR || 'demo/charts/build/screenshots/composition');
  await fs.mkdir(output, {recursive: true});
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_BIN || (process.platform === 'win32' ? 'C:/Program Files/Google/Chrome/Application/chrome.exe' : undefined),
    headless: true,
    args: ['--no-proxy-server'],
  });
  const errors = [];
  const results = [];
  try {
    for (const viewport of [{width: 1440, height: 900}, {width: 390, height: 844}]) {
      const page = await browser.newPage({viewport, hasTouch: viewport.width < 500});
      page.on('pageerror', error => errors.push(error.message));
      await page.goto(process.env.CHART_DEMO_URL || 'http://127.0.0.1:4173/', {waitUntil: 'networkidle'});
      await page.waitForTimeout(2500);
      await page.mouse.click(viewport.width * 0.75, 80);
      await page.waitForTimeout(1000);
      async function capture(name) {
        return page.screenshot({path: path.join(output, `${viewport.width}-${name}.png`)});
      }
      const before = await capture('overlay');
      const stats = await sharp(before).stats();
      if (stats.channels.slice(0, 3).reduce((sum, c) => sum + c.stdev, 0) < 15) throw new Error('Blank chart');
      const visible = await blueLegendPixels(before);
      if (visible < 8) throw new Error('Source A legend was not visible');
      await page.mouse.click(48, 186);
      await page.waitForTimeout(200);
      const hidden = await blueLegendPixels(await capture('overlay-hidden'));
      if (hidden >= 4) throw new Error('Composite legend did not hide source A');
      await page.mouse.click(112, 126);
      await page.waitForTimeout(400);
      const separate = await blueLegendPixels(await capture('separate'));
      if (separate < 8) throw new Error('Composite visibility leaked into the original view');
      await page.mouse.click(112, 126);
      await page.waitForTimeout(400);
      const restored = await blueLegendPixels(await capture('overlay-restored'));
      if (restored >= 4) throw new Error('Composite presentation was lost after switching views');
      const frame = await page.screenshot();
      await page.waitForTimeout(900);
      const moving = await capture('streaming');
      if (frame.equals(moving)) throw new Error('Independent streaming did not update');
      await page.mouse.click(48, 186);
      await page.mouse.click(viewport.width / 2 + 96, 128);
      await page.mouse.move(viewport.width - 10, 130);
      await page.waitForTimeout(700);
      const paused = await capture('paused');
      await page.waitForTimeout(300);
      if (!paused.equals(await page.screenshot())) throw new Error('Pause did not stabilize the source data');
      const pixels = await sharp(paused).ensureAlpha().raw().toBuffer({resolveWithObject: true});
      let target;
      for (let y = 225; y < viewport.height - 80 && !target; y++) {
        for (let x = 65; x < viewport.width - 20; x++) {
          const offset = (y * pixels.info.width + x) * 4;
          if (Math.abs(pixels.data[offset] - 99) < 5 && Math.abs(pixels.data[offset + 1] - 110) < 5 && Math.abs(pixels.data[offset + 2] - 250) < 5) {
            target = {x, y};
            break;
          }
        }
      }
      if (!target) throw new Error('Source A point was not found');
      await page.mouse.move(target.x, target.y, {steps: 12});
      await page.waitForTimeout(200);
      const hover = await capture('hover');
      if (paused.equals(hover)) throw new Error('Hover did not affect the overlay');
      await page.mouse.click(target.x, target.y);
      await page.waitForTimeout(150);
      const selected = await capture('selected');
      await page.keyboard.down('Control');
      await page.mouse.click(target.x, target.y);
      await page.keyboard.up('Control');
      await page.waitForTimeout(150);
      if (selected.equals(await capture('selection-toggled'))) throw new Error('Selection toggle did not affect the overlay');
      await page.mouse.move(viewport.width * 0.55, viewport.height * 0.55);
      const beforeZoom = await page.screenshot();
      await page.mouse.wheel(0, -400);
      await page.waitForTimeout(200);
      const zoomed = await capture('zoom');
      if (beforeZoom.equals(zoomed)) throw new Error('Wheel zoom did not affect the overlay');
      await page.mouse.down();
      await page.mouse.move(viewport.width * 0.65, viewport.height * 0.65, {steps: 12});
      await page.mouse.up();
      await page.waitForTimeout(150);
      if (zoomed.equals(await capture('pan'))) throw new Error('Pan did not affect the overlay');
      await page.keyboard.down('Shift');
      await page.mouse.move(viewport.width * 0.25, viewport.height * 0.35);
      await page.mouse.down();
      await page.mouse.move(viewport.width * 0.7, viewport.height * 0.7, {steps: 12});
      await page.mouse.up();
      await page.keyboard.up('Shift');
      await capture('rectangle-selection');
      await page.mouse.dblclick(viewport.width * 0.55, viewport.height * 0.55);
      await page.waitForTimeout(150);
      await capture('reset');
      if (viewport.width < 500) {
        const client = await page.context().newCDPSession(page);
        const x = viewport.width * 0.55;
        const y = viewport.height * 0.6;
        const beforePinch = await page.screenshot();
        await client.send('Input.dispatchTouchEvent', {type: 'touchStart', touchPoints: [{id: 1, x: x - 30, y}, {id: 2, x: x + 30, y}]});
        for (let step = 1; step <= 8; step++) {
          await client.send('Input.dispatchTouchEvent', {type: 'touchMove', touchPoints: [{id: 1, x: x - 30 - step * 5, y}, {id: 2, x: x + 30 + step * 5, y}]});
          await page.waitForTimeout(25);
        }
        await client.send('Input.dispatchTouchEvent', {type: 'touchEnd', touchPoints: []});
        await page.waitForTimeout(150);
        if (beforePinch.equals(await capture('pinch'))) throw new Error('Pinch did not affect the overlay');
        await client.detach();
      }
      results.push({viewport, legendPixels: {visible, hidden, separate, restored}, moving: true, paused: true, interactions: ['hover', 'selection', 'ctrl-toggle', 'wheel', 'pan', 'shift-selection', 'reset', ...(viewport.width < 500 ? ['pinch'] : [])]});
      await page.close();
    }
  } finally {
    await browser.close();
  }
  const result = {results, errors};
  await fs.writeFile(path.join(output, 'results.json'), JSON.stringify(result, null, 2) + '\n');
  console.log(JSON.stringify(result));
  if (errors.length) process.exitCode = 1;
})().catch(error => {console.error(error); process.exitCode = 1;});
