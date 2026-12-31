// Run with Playwright (or playwright-core and its Chromium) present in the Node search path.
// No ADB, root, network access, or real battery device is used.
const fs = require('node:fs');
const { chromium } = require('playwright-core');
const path = require('node:path');
const {pathToFileURL} = require('node:url');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../module/webroot');
const output = path.resolve(__dirname, '../build/webuitest');
fs.mkdirSync(output, {recursive:true});
const url = pathToFileURL(path.join(root,'index.html')).href;
const states = {
  ct:1,ok:1,error:'none',driver:'oplus',device:'25815',level:73,temp:334,uv:4160000,ua:3667300,status:'Charging',
  enabled:1,watts:20,percent:80,max_w:120,saved:1,conflict:0,thermal:'off',warm:39,hot:43,warm_cpu:80,hot_cpu:55,stage:'normal',cpus:3,caps:'0:2100000,4:2600000,7:3000000',worker:1,manual:1,base_w:20,base_pct:80,therm_error:'none',
};
const commandPrefix='sh /data/adb/modules/chargetune/ctl.sh ';
const screenshot = async (page,file) => {
  const original = page.viewportSize();
  const height = await page.evaluate(()=>document.documentElement.scrollHeight);
  await page.setViewportSize({...original,height});
  await page.screenshot({path:path.join(output,file+'.png'),fullPage:true});
  const overflows = await page.evaluate(()=>[document.documentElement.scrollWidth,innerWidth]);
  assert.equal(overflows[0],overflows[1]);
  await page.setViewportSize(original);
};
(async()=>{
  const browser=await chromium.launch({headless:true,args:['--disable-gpu']});
  const errors = [];
  async function open(state={},mode='light',width=399) {
    const page = await browser.newPage({viewport:{width,height:885},isMobile:true,hasTouch:true,colorScheme:mode,deviceScaleFactor:1});
    page.on('pageerror',e=>errors.push(String(e)));
    page.on('request',req=>{if(!req.url().startsWith("file:"))errors.push(req.url())});
    page.on('console',msg=>{if(msg.type()==='error')errors.push(msg.text())});
    if(state) await page.addInitScript(({current,prefix})=>{
      window.data = {...current};
      window.calls = [];
      const now = Date.now.bind(Date);
      window.timeShift = 0;
      Date.now = () => now()+window.timeShift;
      window.ksu = {
        exec(command,opts,cb) {
          if(!command.startsWith(prefix)||opts!=="{}"||!/^ctCallback_\d+_\d+$/.test(cb)) throw Error('ABI mismatch');
          const parts = command.slice(prefix.length).split(" ");
          const [op,...args] = parts[0]==="now" ? parts.slice(2) : parts;
          window.calls.push(parts.join(" "));
          let d=window.data;
          if(window.inject && op!=="status") {
            const errno=window.inject;
            window.inject='';
            setTimeout(()=>window[cb](1,"ct=1\nok=0\nerror="+errno,""),5);
            return;
          }
          if(op==="queue") Object.assign(d,{queue:"pending",queue_kind:args[0],queue_amount:args[1],queue_pct:args[2]??"",worker:1});
          if(op==="cancel") Object.assign(d,{queue:"idle"});
          if(op==="watts"||op==="current"){
            const w = d.driver==="oplus"?args[0]:"";
            let ma = ["mca","sic","qti","vote"].includes(d.driver)?(op==="watts"?Math.floor(1e9*args[0]/d.uv):args[0]):"";
            if (["mca","sic"].includes(d.driver)) ma = Math.min(ma, d.max_ma);
            if (d.driver === "vote") Object.assign(d,{vote_single:Math.min(ma,10500),vote_multi:Math.min(ma,13500),
              vote_state:ma>10500?"masked":"active"});
            if (d.driver === "mca") {
              const steps=d.mca_steps.split(",").map(Number);
              d.mca_level=steps.findIndex(n=>n<=ma)+1;
              ma=steps[d.mca_level-1];
            }
            Object.assign(d,{manual:1,enabled:1,saved:1,base_w:op==="watts" ? args[0] : "",base_ma:ma,base_pct:args[1]??"",watts:w,ma,percent:args[1]??""});
          }
          if(op==="restore") Object.assign(d,{enabled:0,manual:0,saved:0});
          if(op==="forget") Object.assign(d,{conflict:0,saved:0,manual:0});
          if(op==="thermal") {
            const [mode,warm,hot,wc,hc] = args;
            d.thermal=mode;
            if(mode==='off' && Object.hasOwn(d,'paused')) d.paused=0;
            if(mode==='custom')Object.assign(d,{warm,hot,warm_cpu:wc,hot_cpu:hc});
          }
          let raw=window.bad?"bad":Object.entries(d).map(([k,v])=>k+'='+v).join("\r\n");
          setTimeout(()=>window[cb](0,raw,''),8);
        }
      };
    },{current:{...states,...state},prefix:commandPrefix});
    await page.goto(url);
    await page.waitForTimeout(95);
    return page;
  }
  const callLog = page=>page.evaluate(()=>calls.filter(x=>x!=='status'));
  const settled = page=>page.waitForFunction(()=>!document.getElementById('refresh').disabled,null,{timeout:5000});
  const change = async (page,updates)=>{
    await page.evaluate(kv=>Object.assign(data,kv),updates);
    // A foreground status poll can overlap the manual refresh. Wait for the real button to be available.
    await page.click('#refresh');
    await settled(page);
  };
  const set = (page,id,v)=>page.locator('#'+id).evaluate((el,val)=>{el.value=val;el.dispatchEvent(new Event("input",{bubbles:true}))},v);
  const confirm = async (p,id)=>{await p.click('#'+id);await p.click('#proceed');await settled(p)};
  const click = async (p,id)=>{await p.click('#'+id);await settled(p)};
  // Feed a session of simulated measurements through the normal bridge and sample path.
  const trend = p=>p.evaluate(async()=>{
    const refresh=document.getElementById("refresh");
    const end={...data};
    const temperatures=[0,0,1,1,2,2,2,3,3,2,3,3,4,5,5,5,6,6,5,6,7,7,8,8,9,10,10,10,9,9,10,11,11,12,13,13,14,14,14,15,15];
    for(const [i,t] of temperatures.entries()) {
      while(refresh.disabled) await new Promise(resolve=>setTimeout(resolve,10));
      data.temp=end.temp-15+t;
      data.ua=i===temperatures.length-1?end.ua:Math.round(end.ua*(.86+.06*Math.sin(i/2.1)+.02*Math.sin(i*2.73)+i/360));
      timeShift+=i===0 ? 120000 : 2000;
      refresh.click();
      while(refresh.disabled) await new Promise(resolve=>setTimeout(resolve,10));
    }
  });
  try {
    let p = await open();
    assert.equal(await p.textContent('#level'),'73');
    assert.equal(await p.textContent('#w'),'15.26');
    assert.equal(await p.textContent('#amount'),'20');
    // New columns appear on the more significant side, without stale digits in text or the accessibility tree.
    await p.emulateMedia({reducedMotion:"no-preference"});
    await change(p,{level:100,ua:2000000});
    assert.equal(await p.textContent('#level'),'100');
    assert.equal(await p.textContent('#w'),'8.32');
    assert.equal(await p.locator('#w span').count(),4);
    assert.equal(await p.locator('#level span').count(),3);
    await p.emulateMedia({reducedMotion:"reduce"});
    await change(p,{level:73,ua:3667300});
    assert.equal(await p.textContent('#level'),'73');
    assert.equal(await p.textContent('#w'),'15.26');
    assert.equal(await p.locator('#w span, #level span').count(),0);
    assert.deepEqual(await callLog(p),[]);
    await p.emulateMedia({reducedMotion:"no-preference"});
    await trend(p);
    assert.notEqual(await p.textContent('#oldest'),await p.textContent('#newest'));
    assert.match(await p.textContent('#averages'),/平均 .* W.*峰值 .* W/);
    await click(p,'drawTemp');
    assert.match(await p.textContent('#averages'),/平均 .* °C.*峰值 .* °C/);
    await click(p,'drawPower');
    await screenshot(p,'oplus');
    await p.click('#presets button[value="30"]');
    await set(p,'ratio',72);
    await p.waitForTimeout(2100);
    assert.deepEqual(await callLog(p),[]);
    assert.ok((await p.evaluate(()=>calls)).length>=2);
    assert.equal(await p.textContent('#amount'),'30');
    await click(p,'apply');
    assert.deepEqual(await callLog(p),['watts 30 72']);
    await p.click('#restore');await p.click('#cancel');
    assert.deepEqual(await callLog(p),['watts 30 72']);
    await confirm(p,'restore');
    assert.equal((await callLog(p)).at(-1),'restore');
    assert.equal(await p.isEnabled('#restore'),false);
    await change(p,{conflict:1,saved:1});
    await screenshot(p,'conflict');
    assert.equal(await p.isVisible('#apply'),false);
    await confirm(p,'forget');
    assert.equal((await callLog(p)).at(-1),'forget');
    await p.evaluate(()=>window.inject='readback');
    await click(p,'apply');
    assert.match(await p.textContent('#response'),/读回/);
    await change(p,{device:'<script>alert("ouch")</script>'});
    assert.equal(await p.textContent('#device'),'');
    // A stale confirmation or changed backend must never write to a rebound device.
    const before = await callLog(p);
    await p.evaluate(()=>{data.device='other';});
    await click(p,'apply');
    assert.deepEqual(await callLog(p),before);
    assert.match(await p.textContent('#response'),/变化/);
    await change(p,{device:'25815',status:'Discharging',ua:-500000});
    assert.equal(await p.isEnabled('#apply'),false);
    assert.equal(await p.textContent('#current'),'-0.50');
    assert.equal(await p.textContent('#w'),'2.08');
    await change(p,{status:'Charging',ua:3450000});
    assert.equal(await p.isEnabled('#apply'),true);
    await p.evaluate(()=>{data.status='Discharging'});
    await click(p,'apply');
    assert.deepEqual(await callLog(p),before);
    await change(p,{status:'Charging'});
    await p.click('#theme');
    assert.equal(await p.getAttribute('html','data-theme'),'dark');
    await p.click('#thermalTab');
    assert.equal((await p.textContent('#thermalTab')).trim(), '温控');
    assert.equal(await p.textContent('#thermalHeading'),'自定义');
    assert.equal(await p.locator('[data-plan]').count(),0);
    assert.match(await p.textContent('#thresholdNote'),/33–50.*35–52.*不改变原厂停充温度/);
    assert.doesNotMatch(await p.textContent('body'),/温度联动|定制温控|后台温控/);
    assert.equal(await p.textContent('#scope'),'CPU 限频 + 限充');
    const entries=[['cool','清凉',37,41,70,45],['pro','均衡',39,43,80,55],['extreme','性能优先',41,44,90,70]];
    const writesBefore = await callLog(p);
    for(const [thermal,oldName,warm,hot,warm_cpu,hot_cpu] of entries) {
      await change(p,{thermal,warm,hot,warm_cpu,hot_cpu});
      assert.ok((await p.textContent('#thermalStatus')).includes("旧档 · "+oldName));
      assert.equal(await p.inputValue('#warm'),String(warm));
      assert.equal(await p.inputValue('#hot'),String(hot));
      await p.click('#setPlan');
      assert.match(await p.textContent('#confirmText'),/替换已有旧档/);
      await p.click('#cancel');
      assert.deepEqual(await callLog(p),writesBefore);
    }
    await set(p,'warm',50);
    assert.equal(await p.inputValue('#hot'),'52');
    assert.equal(await p.isEnabled('#hot'),false);
    await confirm(p,'setPlan');
    assert.equal((await callLog(p)).at(-1),'thermal custom 50 52 90 70');
    assert.match(await p.textContent('#thermalStatus'),/^电池温度触发/);
    assert.equal(await p.locator('#hot').evaluate(el=>getComputedStyle(el).direction),'rtl');
    await trend(p);
    await screenshot(p,'thermal52');
    await set(p,'warm',33);await set(p,'hot',35);
    assert.equal(await p.isEnabled('#hot'),true);
    assert.equal(await p.locator('#hot').evaluate(el=>getComputedStyle(el).direction),'ltr');
    await confirm(p,'setPlan');
    assert.equal((await callLog(p)).at(-1),'thermal custom 33 35 90 70');
    await set(p,'warm',42);await set(p,'hot',40);
    await set(p,'warm_cpu',50);await set(p,'hot_cpu',70);
    assert.equal(await p.inputValue('#hot'),'44');
    assert.equal(await p.inputValue('#hot_cpu'),'50');
    await set(p,'warm',38);await set(p,'hot',43);await set(p,'warm_cpu',80);await set(p,'hot_cpu',60);
    await confirm(p,'setPlan');
    assert.equal((await callLog(p)).at(-1),'thermal custom 38 43 80 60');
    await change(p,{stage:'warm',temp:394,ua:3150673,device:'25815'});
    await trend(p);
    await screenshot(p,'custom');
    await set(p,'warm',40);
    await change(p,{temp:395});
    assert.equal(await p.inputValue('#warm'),'40');
    await confirm(p,'thermalOff');
    assert.equal((await callLog(p)).at(-1),'thermal off');
    await p.close();

    p = await open({queue:'idle',status:'Discharging',manual:0,enabled:0,worker:0});
    await set(p,'target',25); await set(p,'ratio',75);
    assert.match(await p.textContent('#apply'),/预约/);
    await click(p,'apply');
    assert.deepEqual(await callLog(p),['queue watts 25 75']);
    assert.match(await p.textContent('#pendingText'),/已预约.*25 W.*75%/);
    assert.equal(await p.textContent('#amount'),'25');
    assert.equal(await p.inputValue('#ratio'),'75');
    await screenshot(p,'standalone');
    await confirm(p,'cancelQueue');
    assert.equal((await callLog(p)).at(-1),'cancel');
    assert.equal(await p.isVisible('#nextCharge'),false);
    await change(p,{driver:'none',queue:'failed',queue_error:'range'});
    assert.equal(await p.isVisible('#cancelQueue'),true);
    await confirm(p,'cancelQueue');
    assert.equal(await p.isVisible('#nextCharge'),false);
    await p.close();

    p = await open({device:"other",family:"none",driver:"mca",max_ma:10500,min_ma:500,max_w:70,min_w:2,
      mca_level:2,instant:1,queue:"idle",mca_steps:"13000,10500,9000,7000,3500,1500,500",uv:4000000,ma:10500,manual:0,enabled:1});
    await set(p,"target",22);await set(p,"target",30);
    assert.deepEqual(await callLog(p),[]);
    await p.dispatchEvent("#target","change"); await settled(p);
    assert.deepEqual(await callLog(p),["now mca watts 30"]);
    assert.match(await p.textContent("#active"),/7000 mA/);
    await p.click("#presets button[value='15']");await settled(p);
    assert.equal((await callLog(p)).at(-1),"now mca watts 15");
    assert.equal(await p.getAttribute("#target","max"),"70");
    await p.click("#presets button[value='70']");await settled(p);
    assert.equal((await callLog(p)).at(-1),"now mca watts 70");
    assert.match(await p.textContent("#estimate"),/第 2 档.*10500 mA ≈ 42 W/);
    assert.match(await p.textContent("#active"),/10500 mA/);
    await screenshot(p,"instant-mca");
    await change(p,{status:"Discharging"});
    await set(p,'target',17);await p.dispatchEvent("#target","change");await settled(p);
    assert.equal((await callLog(p)).length,3);
    await click(p,"apply");assert.equal((await callLog(p)).at(-1),"queue watts 17");
    await p.close();

    p = await open({device:"other",driver:"vote",family:"none",max_ma:20000,min_ma:500,max_w:70,min_w:2,
      vote_single:10500,vote_multi:13500,vote_reason:"ready",vote_state:"idle",mca_reason:"flat",mca_count:15,
      instant:1,queue:"idle",uv:4000000,ma:10500,manual:0,enabled:0});
    await p.click("#presets button[value='30']");await settled(p);
    assert.deepEqual(await callLog(p),["now vote watts 30"]);
    assert.match(await p.textContent("#active"),/单泵 7500 .*多泵 7500/);
    await p.click("#presets button[value='70']");await settled(p);
    assert.equal((await callLog(p)).at(-1),"now vote watts 70");
    assert.match(await p.textContent("#active"),/其他限流 .*10500 .*13500/);
    await screenshot(p,"quick-vote");
    await p.close();

    p = await open({device:"annibale",driver:"sic",family:"k90",max_ma:10500,min_ma:500,max_w:70,min_w:2,
      mca_level:2,instant:1,queue:"idle",uv:4000000,ma:10500,manual:0,enabled:1});
    await p.click("#presets button[value='30']");await settled(p);
    assert.deepEqual(await callLog(p),["now sic watts 30"]);
    assert.match(await p.textContent("#active"),/7500 mA/);
    await p.click("#presets button[value='70']");await settled(p);
    assert.equal((await callLog(p)).at(-1),"now sic watts 70");
    assert.match(await p.textContent("#estimate"),/10500 mA ≈ 42 W/);
    assert.match(await p.textContent("#active"),/10500 mA/);
    await p.close();

    p = await open({device:'annibale',family:"k90",driver:"mca",max_ma:13500,min_ma:500,max_w:54,min_w:2,mca_level:0,
      mca_steps:"13500,11000,9000,8000,7000,6000,5000,4000,3500,3000,2500,2000,1500,1000,500",uv:4000000,manual:0,enabled:0});
    assert.equal(await p.textContent('#driver'),'MCA 限档');
    assert.equal(await p.getAttribute('#target','min'),'2');
    await set(p,'target',30);
    assert.match(await p.textContent('#estimate'),/第 5 档.*7000/);
    await screenshot(p,'mca-adjust');
    await click(p,'apply');
    assert.deepEqual(await callLog(p),['watts 30']);
    await p.click('#byMa');await set(p,'target',11000);await click(p,'apply');
    assert.equal((await callLog(p)).at(-1),'current 11000');
    await p.close();

    p = await open({device:'nuwa',driver:'qti',ma:1500,max_ma:3000,max_w:12,ua:1410000,base_ma:1500,base_w:'',watts:'',percent:'',thermal:'pro'},'dark');
    assert.equal(await p.textContent('#amount'),'6');
    await trend(p);
    await screenshot(p,'qti-w');
    await set(p,'target',8);await click(p,'apply');
    assert.deepEqual(await callLog(p),['watts 8']);
    assert.equal(await p.textContent('#amount'),'8');
    await p.click('#byMa');await set(p,'target',1450);await click(p,'plus');await click(p,'apply');
    assert.equal((await callLog(p)).at(-1),'current 1500');
    await screenshot(p,'qti-ma');
    await confirm(p,'restore');
    assert.match(await p.textContent('#response'),/自定义档仍然有效/);
    await change(p,{max_w:0,uv:''});
    assert.equal(await p.isEnabled('#byWatts'),false);
    assert.equal(await p.textContent('#w'),'—');
    await change(p,{level:'',temp:'',ua:'',driver:'none',max_ma:'',max_w:''});
    assert.equal(await p.textContent('#level'),'—');
    assert.equal(await p.isVisible('#apply'),false);
    await p.click('#thermalTab');
    assert.equal(await p.isEnabled('#setPlan'),false);
    assert.equal(await p.isEnabled('#thermalOff'),true);
    await change(p,{temp:358});
    assert.equal(await p.isEnabled('#setPlan'),true);
    await confirm(p,'setPlan');
    await change(p,{cpus:0});
    assert.equal(await p.isEnabled('#setPlan'),false);
    assert.equal(await p.textContent('#scope'),'无可用接口');
    await p.evaluate(()=>window.bad=true);
    await click(p,'refresh');
    assert.match(await p.textContent('#thermalIssue'),/数据不完整/);
    await p.close();

    p = await open({device:"annibale",family:"k90",driver:"none",mca_level:0,mca_ma:10500,
        manual:0,saved:0,enabled:0,max_ma:0,max_w:0,watts:"",percent:""}, "light", 390);
    assert.equal(await p.textContent("#driver"), "MCA 只读");
    assert.equal(await p.textContent("#device"), "K90");
    assert.match(await p.textContent("#reason"), /温控档位 0.*10500 mA/);
    assert.equal(await p.isVisible("#apply"), false);
    await screenshot(p,"k90");
    await change(p,{device:"warsaw",family:"k90ultra",mca_ma:""});
    assert.equal(await p.textContent("#device"), "K90 Ultra");
    assert.doesNotMatch(await p.textContent("#reason"), /10500/);
    await p.click("#thermalTab");
    assert.equal(await p.isEnabled("#setPlan"), true);
    assert.equal(await p.textContent('#scope'),'仅 CPU 限频');
    assert.match(await p.textContent('#eclipseNote'), /小米专属 Eclipse.*APK/);
    assert.equal(await p.textContent('#warmPower'),'—');
    await screenshot(p,'link-cpu');
    await p.close();

    p=await open({driver:'oplus',cpus:0,caps:'',eclipse:'none',paused:0},'dark',360);
    await p.click('#thermalTab');
    assert.equal(await p.textContent('#scope'),'仅限充');
    assert.equal(await p.isVisible('#warm_cpu'),false);
    assert.equal(await p.isEnabled('#setPlan'),true);
    assert.equal(await p.textContent('#warmLimit'),'—');
    await screenshot(p,'link-charge');
    await confirm(p,'setPlan');
    assert.deepEqual(await callLog(p),['thermal custom 39 43 80 55']);
    await p.close();

    p=await open({device:'nuwa',driver:'qti',ma:1500,max_ma:3000,max_w:12,ua:1421000,base_ma:1500,base_w:'',
        watts:'',percent:'',thermal:'pro',eclipse:'official',paused:0},'light',390);
    await p.click('#thermalTab');
    assert.equal(await p.isEnabled('#setPlan'),true);
    assert.match(await p.textContent('#eclipseNote'),/Eclipse.*官方/);
    await trend(p);
    await screenshot(p,'link-both');
    // Eclipse can change while the confirmation is open or while the backend processes a request.
    await p.click('#setPlan');
    await p.evaluate(()=>Object.assign(data,{eclipse:'pro',paused:1}));
    await click(p,'proceed');
    assert.deepEqual(await callLog(p),[]);
    assert.match(await p.textContent('#thermalResult'),/Eclipse/);
    await change(p,{eclipse:'pro',paused:1,stage:'hot'});
    assert.equal(await p.textContent('#stage'),'已暂停');
    assert.doesNotMatch(await p.textContent('#thermalStatus'),/运行中/);
    assert.match(await p.textContent('#eclipseNote'),/小米专属 Eclipse.*APK.*恢复官方.*自动继续/);
    assert.equal(await p.isEnabled('#thermalOff'),true);
    assert.equal(await p.isEnabled('#setPlan'),false);
    await screenshot(p,'eclipse-paused');
    await p.click('#powerTab');
    assert.match(await p.textContent('#powerNote'),/自定义档已暂停.*仍可调节/);
    await set(p,'target',7);
    await click(p,'apply');
    assert.deepEqual(await callLog(p),['watts 7']);
    await confirm(p,'restore');
    assert.match(await p.textContent('#response'),/仍处于暂停/);
    await p.click('#thermalTab');
    await change(p,{eclipse:'official',paused:0,stage:'normal'});
    assert.equal(await p.isEnabled('#setPlan'),true);
    assert.match(await p.textContent('#thermalStatus'),/均衡.*后台运行中/);
    assert.deepEqual(await callLog(p),['watts 7','restore']);
    await p.evaluate(()=>window.inject='eclipse');
    await confirm(p,'setPlan');
    assert.match(await p.textContent('#thermalResult'),/APK.*Eclipse.*恢复官方/);
    await change(p,{eclipse:'danger',paused:1});
    await confirm(p,'thermalOff');
    assert.equal((await callLog(p)).at(-1),'thermal off');
    assert.equal(await p.isEnabled('#thermalOff'),false);
    assert.equal(await p.isEnabled('#setPlan'),false);
    assert.doesNotMatch(await p.textContent('#eclipseNote'),/自动继续/);
    for(const eclipse of ['cool','pro','extreme','danger','unknown','unexpected']) {
      await change(p,{eclipse,paused:0});
      assert.equal(await p.isEnabled('#setPlan'),false);
      assert.match(await p.textContent('#eclipseNote'),/Eclipse/);
    }
    await screenshot(p,'eclipse-blocked');
    await change(p,{eclipse:'none',paused:0});
    assert.equal(await p.isEnabled('#setPlan'),true);
    assert.equal(await p.textContent('#stage'),'未启用');
    assert.deepEqual(await callLog(p),['watts 7','restore','thermal custom 39 43 80 55','thermal off']);
    await p.close();

    p = await open(null);
    assert.match(await p.textContent('#reason'),/WebUI/);
    assert.equal(await p.isVisible('#apply'),false);
    await screenshot(p,'missing');
    await p.close();

    p=await open({device:'verylongdevicename',driver:'qti',ma:1000,max_ma:3000,max_w:12,base_w:8},'dark',360);
    await set(p,'target',7);
    await change(p,{max_w:0,uv:''});
    assert.equal(await p.textContent('#unit'),'mA');
    assert.notEqual(await p.textContent('#amount'),'7');
    assert.deepEqual(await callLog(p),[]);
    await change(p,{driver:'none',cpus:0});
    await screenshot(p,'monitor360');
    await change(p,{driver:'oplus',max_w:120,cpus:3,uv:4180000,base_w:20});
    await trend(p);
    await screenshot(p,'oplus360');
    await p.click('#thermalTab');
    await screenshot(p,'thermal360');
    await p.close();

    p=await open({device:'reallyreallylongdevicecode999',driver:'qti',ma:1550,max_ma:3000,max_w:11,level:100},'light',320);
    await p.click('#byMa');
    await screenshot(p,'small');
    await p.click('#thermalTab');
    await screenshot(p,'small-thermal');
    await p.setViewportSize({width:1024,height:580});
    await screenshot(p,'wide');
    await p.close();
    assert.deepEqual(errors,[]);
    console.log('WebUI logic, ABI, Eclipse coexistence, capability states, errors and responsive checks passed.');
  } finally { await browser.close(); console.log(errors) }
})().catch(e=>{console.error(e);process.exitCode=1});
