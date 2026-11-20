const { chromium } = require('playwright');
const fs = require('fs/promises');
const path = require('path');
process.chdir(path.resolve(__dirname, '../../..'));

(async () => {
  const stage = process.argv[2] || 'before';
  const output = path.resolve('demo/charts/build/screenshots/optimization');
  await fs.mkdir(output, {recursive:true});
  const browser = await chromium.launch({executablePath:process.env.CHROME_BIN || (process.platform === 'win32' ? 'C:/Program Files/Google/Chrome/Application/chrome.exe' : undefined),headless:true,args:['--no-proxy-server']});
  const records = [];
  const errors = [];
  try {
    for (const viewport of [{width:1440,height:900},{width:390,height:844}]) {
      const page = await browser.newPage({viewport,hasTouch:viewport.width<500});
      page.on('pageerror',e=>errors.push(e.message));
      await page.goto('http://127.0.0.1:4173/',{waitUntil:'networkidle'});
      await page.waitForTimeout(2500);
      const client = await page.context().newCDPSession(page);
      for (const scenario of ['streaming','interaction']) {
        if(scenario==='interaction') {
          await page.mouse.click(viewport.width*3/8,24);
          await page.waitForTimeout(500);
        }
        await client.send('Tracing.start',{categories:'devtools.timeline',transferMode:'ReturnAsStream'});
        if(scenario==='streaming') await page.waitForTimeout(5000);
        else {
          for(let i=0;i<150;i++) {
            await page.mouse.move(70+(viewport.width-100)*(i%50)/50,140+(viewport.height-220)*(i%35)/35);
            if(i%25===0) await page.mouse.wheel(0,i%50===0?-40:40);
            await page.waitForTimeout(8);
          }
        }
        const done = new Promise(resolve=>client.once('Tracing.tracingComplete',resolve));
        await client.send('Tracing.end');
        const {stream} = await done;
        let trace='';
        while(true) {
          const chunk=await client.send('IO.read',{handle:stream});
          trace+=chunk.data;
          if(chunk.eof) break;
        }
        await client.send('IO.close',{handle:stream});
        const events=JSON.parse(trace).traceEvents;
        const durations=events.filter(e=>e.name==='FireAnimationFrame'&&e.ph==='X'&&Number.isFinite(e.dur)).map(e=>e.dur/1000).sort((a,b)=>a-b);
        records.push({stage,viewport,scenario,frames:durations.length,medianCallbackMs:durations[Math.floor(durations.length/2)]??null,p95CallbackMs:durations[Math.floor(durations.length*0.95)]??null,totalCallbackMs:durations.reduce((sum,value)=>sum+value,0)});
        await fs.writeFile(path.join(output,`${stage}-${viewport.width}-${scenario}-trace.json`),trace);
        await page.screenshot({path:path.join(output,`${stage}-${viewport.width}-${scenario}.png`)});
      }
      await client.detach();
      await page.close();
    }
  } finally {await browser.close();}
  const result={records,errors,note:'Main-thread FireAnimationFrame callback wall duration. Not GPU completion or physical presentation latency. Single browser run; diagnostic only.'};
  await fs.writeFile(path.resolve(`demo/charts/benchmarks/optimization-browser-${stage}.json`),JSON.stringify(result,null,2)+'\n');
  console.log(JSON.stringify(result));
  if(errors.length) process.exitCode=1;
})().catch(e=>{console.error(e);process.exitCode=1;});
