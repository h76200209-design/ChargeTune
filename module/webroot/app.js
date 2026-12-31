(() => {
  "use strict";
  const byId = id => document.getElementById(id);
  // Compare columns relative to the decimal point. Leave the slider readout synchronous.
  const txt = (id, value) => {
    const el = byId(id), next = String(value), last = el.textContent;
    if (last === next) return;
    const numeric = /^\d+(?:\.\d+)?$/;
    if ((id !== "w" && id !== "level") || !numeric.test(last) || !numeric.test(next) ||
        !window.matchMedia?.("(prefers-reduced-motion: no-preference)").matches) {
      el.textContent = next;
      return;
    }
    const delta = last.split(".")[0].length - next.split(".")[0].length;
    const start = Number(next) > Number(last) ? "40%" : "-40%";
    const columns = Array.from(next, (ch, i) => {
      const digit = document.createElement("span");
      digit.textContent = ch;
      if (ch !== "." && last[i + delta] !== ch) {
        digit.animate?.([{transform: `translateY(${start})`, opacity:.35}, {transform:"none", opacity:1}],
          {duration:210, easing:"cubic-bezier(.23,1,.32,1)"});
      }
      return digit;
    });
    el.replaceChildren(...columns);
  };
  const show = (id, visible) => { byId(id).hidden = !visible; };
  const pressed = (id, active) => byId(id).setAttribute("aria-pressed", String(active));
  const integer = (value, min, max) => Number.isInteger(value) && value >= min && value <= max;
  const clamp = (n, min, max) => Math.max(min, Math.min(n, max));
  const display = (value, places = 0) => Number.isFinite(value) ? value.toFixed(places) : "—";
  // Input compatibility only. Editing a legacy profile always saves the custom slot.
  const legacy = {
    cool: [37, 41, 70, 45],
    pro: [39, 43, 80, 55],
    extreme: [41, 44, 90, 70],
  };
  const planNames = {cool:"旧档 · 清凉", pro:"旧档 · 均衡", extreme:"旧档 · 性能优先", custom:"自定义", off:"已关闭"};
  const stages = {normal:"常温", warm:"温热", hot:"高温", sensor:"缺少读数"};
  const states = {Charging:"充电中", Discharging:"放电中", Full:"已充满", Not_charging:"未充电", Unknown:"状态未知"};
  const messages = {
    unsupported:"驱动不支持此调节方式，请检查系统接口。",
    conflict:"系统或其他工具已接管设置。请先核对当前值。",
    range:"目标超出当前可用范围，请重新选择。",
    invalid:"参数不符合驱动要求，请重新选择。",
    busy:"另一个操作仍在进行，请稍后重试。",
    denied:"没有获得模块权限，请检查 root 授权。",
    readback:"驱动读回值不符，请检查实际设置。",
    backup:"未能确认原值备份，请检查模块状态。",
    voltage:"缺少有效电压，请改用电流模式。",
    restore:"未能验证恢复结果，请检查当前设置。",
    io:"无法访问设备接口，请检查驱动和模块。",
    disabled:"模块未启用，请启用模块并重启手机。",
    sensor:"没有可用的电池温度读数，无法开启自定义档。",
    cpu:"部分 CPU 频率上限未能核对，请检查驱动或其他调频工具。",
    charge:"自动限充已暂停或未能核对。请检查充电设置后重新应用。",
    eclipse:"请先在 ChargeTune APK 中将小米专属 Eclipse 恢复官方，再开启自定义档。",
    bridge:"请在支持 WebUI 的 KernelSU 或 APatch 管理器中打开本模块。",
    format:"模块返回的数据不完整。请确认模块已启用并重启手机。",
    timeout:"模块响应超时，请刷新并核对当前设置。",
    stale:"设备状态已变化，请重试。",
    changed:"充电状态或接口已变化，请重试。",
    worker:"自定义温控服务没有运行，请检查模块状态。",
  };
  const errorText = code => Object.hasOwn(messages, code) ? messages[code] : "操作未能完成，请刷新后检查设备状态。";
  const sliders = ["warm", "hot", "warm_cpu", "hot_cpu"];
  const mcaName = d => d?.family === "k90" ? "K90" : d?.family === "k90ultra" ? "K90 Ultra" : "";
  const keys = ["ok", "enabled", "manual", "vote_single", "vote_multi", "saved", "conflict", "level", "temp", "uv", "ua", "watts", "mca_level", "mca_ma",
    "percent", "ma", "min_w", "min_ma", "max_w", "max_ma", "base_w", "base_pct", "base_ma", "worker", "queue_amount", "queue_pct", "cpus", "paused", "instant", ...sliders];
  let model = null, offline = "", drawTemp = false, writing = false;
  let mode = "watts", amount = 15, ratio = 100, dirty = false, planDirty = false;
  let action = null, sequence = 0, inFlight = null, lastUpdate = 0;
  let samples = [];
  let initialTheme = "";
  const systemDark = matchMedia("(prefers-color-scheme: dark)");
  try { initialTheme = localStorage.getItem("ct.appearance"); } catch { /* Optional preference. */ }

  function theme(preference) {
    const dark = preference === "dark" || (preference !== "light" && systemDark.matches);
    document.documentElement.dataset.theme = dark ? "dark" : "light";
    byId("themeGlyph").setAttribute("d", dark
      ? "M7 12a5 5 0 1 1 10 0 5 5 0 1 1-10 0m5-10v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5"
      : "M21 13A9 9 0 1 1 11 3a8 8 0 0 0 10 10Z");
    byId("theme").setAttribute("aria-label", dark ? "切换到浅色" : "切换到深色");
    chart();
  }
  byId("theme").onclick = () => {
    initialTheme = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
    try { localStorage.setItem("ct.appearance", initialTheme); } catch { /* Keep in this session. */ }
    theme(initialTheme);
  };
  systemDark.addEventListener("change", () => theme(initialTheme));

  // Both managers expose the same native callback ABI. Only these commands ever reach it.
  function run(args) {
    const token = args.join(" ");
    const valid = /^(?:status|restore|forget|cancel|(?:queue |now (?:oplus|mca|qti|sic|vote) )?(?:current [1-9][0-9]{0,4}|watts [1-9][0-9]{0,2}(?: [1-9][0-9]{0,2})?)|thermal (?:off|custom \d\d \d\d \d\d \d\d))$/;
    if (!valid.test(token)) return Promise.reject("invalid");
    const command = "sh /data/adb/modules/chargetune/ctl.sh " + token;
    return new Promise((resolve, reject) => {
      if (typeof window.ksu?.exec !== "function") { reject("bridge"); return; }
      const name = "ctCallback_" + Date.now() + "_" + (++sequence);
      const timer = setTimeout(() => { delete window[name]; reject("timeout"); }, 10000);
      window[name] = (errno, stdout) => {
        clearTimeout(timer);
        delete window[name];
        try {
          const data = parse(stdout);
          if (data.ok !== 1) reject(data.error);
          else if (Number(errno) !== 0) reject("io");
          else resolve(data);
        } catch { reject("format"); }
      };
      try { window.ksu.exec(command, "{}", name); }
      catch { clearTimeout(timer); delete window[name]; reject("bridge"); }
    });
  }

  function parse(text) {
    if (typeof text !== "string" || text.length > 16384) throw Error();
    const lines = text.trim().split(/\r?\n/);
    if (lines[0] !== "ct=1") throw Error();
    const data = Object.create(null);
    for (const line of lines) {
      const pair = /^([a-z_]{1,24})=(.*)$/.exec(line.trim());
      if (!pair) continue;
      if (Object.hasOwn(data, pair[1])) throw Error();
      data[pair[1]] = pair[2];
    }
    for (const key of keys) {
      const raw = data[key];
      data[key] = /^[+-]?\d{1,10}$/.test(raw) ? Number(raw) : null;
    }
    if (!integer(data.ok, 0, 1)) throw Error();
    return data;
  }

  function limits() {
    if (!model) return {watts:0, current:0};
    return {
      watts: integer(model.max_w, 1, 120) && (model.driver === "oplus" || voltage(model)) ? model.max_w : 0,
      current: currentDriver() && integer(model.max_ma, 1, model.driver === "qti" ? 3000 : 30000) ? model.max_ma : 0,
    };
  }
  const validTemp = d => integer(d?.temp, -500, 1000);
  const voltage = d => integer(d?.uv, 1000000, 20000000) ? d.uv/1e6 : null;
  const current = d => integer(d?.ua, -60000000, 60000000) ? d.ua/1e6 : null;
  const output = d => voltage(d) !== null && current(d) !== null ? Math.abs(voltage(d)*current(d)) : null;
  const unit = () => mode === "watts" ? "W" : "mA";
  const targetLabel = () => amount + " " + unit();
  const isOplus = () => model?.driver === "oplus";
  const isMca = () => model?.driver === "mca";
  const currentDriver = () => isMca() || model?.driver === "qti" || model?.driver === "sic" || model?.driver === "vote";
  const instant = () => model?.instant === 1 && model.status === "Charging" && writable();
  const minimum = () => (mode === "current" ? model?.min_ma : model?.min_w) || 1;
  const hasDriver = () => isOplus() || currentDriver();
  const hasThermal = () => model && Object.hasOwn(planNames, model.thermal);
  const activeThermal = () => hasThermal() && model.thermal !== "off";
  // Older backends omit both fields. Any unrecognised Eclipse mode must block a new policy.
  const eclipseBlocks = () => !!model && (model.paused === 1 ||
    (model.eclipse !== undefined && !["none","official"].includes(model.eclipse)));
  const pausedThermal = () => activeThermal() && eclipseBlocks();
  const hasCpu = () => integer(model?.cpus, 1, 128);
  const scopeLabel = () => hasCpu() ? (hasDriver() ? "CPU 限频 + 限充" : "仅 CPU 限频")
    : hasDriver() ? "仅限充" : "无可用接口";
  const snapshot = () => model?.saved === 1 && model.conflict === 0;
  const writable = () => !!model && hasDriver() && model.conflict === 0 && integer(model.saved,0,1)
    && integer(model.enabled,0,1) && limits()[mode] > 0;
  const validPlan = p => integer(p[0],33,50) && integer(p[1],p[0]+2,52)
    && integer(p[2],50,95) && integer(p[3],35,p[2]);
  const readPlan = () => sliders.map(key => Number(byId(key).value));
  const canThermal = () => hasThermal() && !eclipseBlocks() && validTemp(model) && model.conflict === 0 && (hasDriver() || hasCpu());
  const canRestore = () => !!model && snapshot() && (model.manual !== 0 || !activeThermal());
  const pendingRestore = () => hasThermal() && !activeThermal() && ["cpu","charge"].includes(model.therm_error);
  const corruptProfile = () => !model && offline === "backup";
  const canTurnOff = () => activeThermal() || pendingRestore() || corruptProfile();
  const canForget = () => model?.conflict === 1;
  const deferPower = () => ["idle","pending","failed"].includes(model?.queue) && model.status !== "Charging";
  const hasQueue = () => ["pending","failed"].includes(model?.queue);
  const unplugged = () => !deferPower() && model?.status === "Discharging";
  const available = () => !document.hidden && !!model && Date.now() - lastUpdate < 10000;

  function command(kind) {
    if (kind === "thermalOff" && corruptProfile() && !document.hidden) return ["thermal", "off"];
    if (!available()) throw "stale";
    if (kind === "cancelQueue" && hasQueue()) return ["cancel"];
    if (kind === "restore" && canRestore()) return ["restore"];
    if (kind === "forget" && canForget()) return ["forget"];
    if (kind === "thermalOff" && canTurnOff()) return ["thermal", "off"];
    if (kind === "setPlan" && eclipseBlocks()) throw "eclipse";
    if (kind === "setPlan" && canThermal() && validPlan(readPlan())) return ["thermal", "custom", ...readPlan()];
    if (kind === "apply" && writable() && !unplugged() && integer(amount,minimum(),limits()[mode])) {
      const prefix = deferPower() ? ["queue"] : instant() ? ["now", model.driver] : [];
      if (mode === "current" && currentDriver()) return [...prefix,"current", amount];
      if (mode === "watts" && isOplus() && integer(ratio,1,100)) return [...prefix,"watts", amount, ratio];
      if (mode === "watts" && currentDriver() && voltage(model)) return [...prefix,"watts", amount];
    }
    throw "invalid";
  }

  function indicate(id, message = "", error = false) {
    txt(id, message);
    byId(id).classList.toggle("error",error);
    show(id, !!message);
  }
  function range(id, val, max, min = 1) {
    const field = byId(id);
    field.min = min;
    field.max = max;
    field.value = val;
    // Chromium places a one-point range at its start. Keep a locked upper bound on the right.
    field.style.direction = min === max ? "rtl" : "";
    field.style.setProperty("--progress", (min===max ? 100 : 100*(val-min)/(max-min)) + "%");
    field.disabled = writing || min===max;
  }

  function battery() {
    const d = model;
    const level = integer(d?.level, 0, 100) ? d.level : null;
    const power = output(d);
    const temp = validTemp(d) ? d.temp/10 : null;
    txt("w", display(power, power>=100 ? 1 : 2));
    txt("voltage",display(voltage(d),2));
    txt("current",display(current(d),2));
    txt("level",display(level));
    txt("temp", display(temp,1));
    txt("status", d ? (Object.hasOwn(states,d.status) ? states[d.status] : "未识别") : "未连接");
    byId("status").classList.toggle("charging", d?.status === "Charging");
    const device = /^[\w.-]{1,48}$/.test(d?.device || "") ? d.device : "";
    txt("device",mcaName(d) || device);
    show("device",!!device);
    byId("tide").setAttribute("transform", "translate(0,"+(level===null || level===0 ? 123 : level===100 ? -4 : 114-1.08*level)+")");
    document.querySelector(".orb").classList.toggle("live",
      d?.status === "Charging" && level!==null && level>0 && level<100);
    const time = Date.now();
    const last = samples[samples.length-1];
    const item = {time, power, temp};
    if (last && time-last.time < 1500) samples[samples.length-1] = item;
    else samples.push(item);
    samples = samples.filter(p => time-p.time < 120000);
    chart();
  }

  function chart() {
    const plot = byId("plot");
    const ctx = plot.getContext("2d");
    const {width:w, height:h} = plot.getBoundingClientRect();
    if (!w || !h) return;
    const scale = Math.min(window.devicePixelRatio || 1,3);
    plot.width = w*scale;
    plot.height = h*scale;
    ctx.scale(scale,scale);
    const styles = getComputedStyle(document.documentElement);
    const tone = styles.getPropertyValue("--chart").trim();
    const values = samples.map(p => drawTemp ? p.temp : p.power);
    const usable = values.filter(Number.isFinite);
    const u = drawTemp ? " °C" : " W";
    const n = drawTemp ? 1 : 2;
    const first = samples[0]?.time;
    const end = samples[samples.length-1]?.time;
    const time = ms => ms ? new Date(ms).toTimeString().slice(0,8) : "—";
    txt("oldest",time(first));
    txt("newest",time(end));
    const gradient = ctx.createLinearGradient(0,0,w,0);
    gradient.addColorStop(0,"#0bcabc");
    gradient.addColorStop(1,tone);
    const fill = ctx.createLinearGradient(0,0,0,h);
    fill.addColorStop(0,tone+"54");
    fill.addColorStop(1,tone+"03");
    ctx.lineWidth = .8;
    ctx.setLineDash([4,4]);
    ctx.strokeStyle = styles.getPropertyValue("--rule").trim();
    for (let i=0;i<4;i++) {
      const y=10+i*(h-20)/3;
      ctx.beginPath();ctx.moveTo(4,y);ctx.lineTo(w-4,y);ctx.stroke();
    }
    ctx.setLineDash([]);
    if (!usable.length) { txt("averages", model ? "暂无有效读数" : "等待设备连接"); return; }
    const peak = Math.max(...usable), low = Math.min(...usable);
    const mean = usable.reduce((sum,v) => sum+v,0) / usable.length;
    txt("averages","平均 " +display(mean,n)+u+"　　 峰值 "+display(peak,n)+u);
    const span = Math.max(peak-low,drawTemp ? 1 : .5);
    const base = (peak+low-span)/2;
    let line = [];
    function segment() {
      if (!line.length) return;
      ctx.beginPath();ctx.moveTo(...line[0]);
      for (let i=1;i<line.length;i++) ctx.lineTo(...line[i]);
      ctx.strokeStyle=gradient;ctx.lineJoin="round";ctx.lineWidth=2.4;ctx.stroke();
      ctx.lineTo(line[line.length-1][0],h);ctx.lineTo(line[0][0],h);
      ctx.fillStyle=fill;ctx.fill();
      line=[];
    }
    values.forEach((v,i) => {
      if (i>0 && samples[i].time - samples[i-1].time > 5200) segment();
      if (!Number.isFinite(v)) { segment(); return; }
      const x = first===end ? w-8 : 8+(w-16)*(samples[i].time-first)/(end-first);
      const y = h-12-(h-24)*(v-base)/span;
      line.push([x,y]);
      if (i===values.length-1 || !Number.isFinite(values[i+1]) || samples[i+1].time-samples[i].time>5200) {
        segment();
        ctx.beginPath();ctx.arc(x,y,4.5,0,Math.PI*2);
        ctx.fillStyle=tone;ctx.fill();ctx.strokeStyle="white";ctx.lineWidth=2;ctx.stroke();
      }
    });
  }

  function defaultTarget() {
    const bound = limits()[mode];
    const manual = model?.manual === 1;
    let target, pct;
    if (model?.queue === "pending" && model.queue_kind === mode) {
      target = model.queue_amount;
      pct = model.queue_pct;
    } else if (manual) {
      target = mode === "watts" ? model.base_w : model.base_ma;
      pct = model.base_pct;
    } else if (model?.enabled === 1 && !activeThermal()) {
      target = mode === "watts" ? model.watts : model.ma;
      pct = model.percent;
    }
    if (currentDriver() && mode === "watts" && !integer(target,1,bound)) {
      const currentLimit = manual ? model.base_ma : model.enabled === 1 ? model.ma : null;
      if (voltage(model) && integer(currentLimit,1,model.driver==="qti"?3000:30000)) {
        target = clamp(Math.round(currentLimit * voltage(model) / 1000),1,bound);
      }
    }
    ratio = integer(pct,1,100) ? pct : 100;
    amount = integer(target,1,bound) ? target : Math.min(mode==="watts" ? 15 : 1500, bound);
  }
  function updatePresetButtons(bound) {
    const group = byId("presets");
    const choices = isMca() || ["sic","vote"].includes(model.driver) ? (mode === "current" ? [1500,5000,9000] : [15,30,45])
      : mode === "current" ? [500,1000,1500,2000,2500,3000]
      : isOplus() ? [10,15,30,50] : [3,5,8,10,12,15,20];
    let values = choices.filter(p => p>=minimum() && p<=bound);
    if (!isOplus()) values = [...new Set([...values.slice(0,3),bound])];
    else if (values.length<4) values = [...new Set([...values,bound])];
    const label = values.join("_")+unit();
    if (group.dataset.label !== label) {
      group.dataset.label = label;
      group.replaceChildren();
      values.forEach(v => {
        const button = document.createElement("button");
        button.type = "button";
        button.value = v;
        button.textContent = v+" "+unit();
        button.onclick = () => stepTo(v);
        group.appendChild(button);
      });
    }
    for (const btn of group.children) {
      btn.disabled = writing;
      btn.setAttribute("aria-pressed",String(Number(btn.value) === amount));
    }
  }

  function drawControls() {
    if (!writable()) return;
    const bound = limits()[mode];
    amount = clamp(amount,minimum(),bound);
    txt("amount", amount);
    txt("unit",unit());
    byId("minus").disabled = writing || amount <= minimum();
    byId("plus").disabled = writing || amount >= bound;
    byId("target").setAttribute("aria-valuetext", targetLabel());
    range("target",amount,bound,minimum());
    updatePresetButtons(bound);
    txt("percent",ratio+"%");
    range("ratio",ratio,100);
    show("ratioRow",isOplus());
    show("mode",!isOplus());
    byId("byWatts").disabled = writing || !limits().watts || !voltage(model);
    byId("byMa").disabled = writing || !limits().current;
    pressed("byWatts",mode==="watts");
    pressed("byMa",mode==="current");
    show("estimate", !isOplus());
    if (!isOplus()) {
      let estimate = "";
      if (isMca()) {
        const limit = mode === "watts" ? Math.floor(amount * 1e9 / model.uv) : amount;
        const step = model.rows.findIndex(ma => ma <= limit && ma <= model.max_ma);
        const ma = model.rows[step];
        estimate = step < 0 ? "没有合适的档位" : "预计第 "+(step+1)+" 档 · "+ma+" mA"+
          (mode === "watts" ? " ≈ "+Math.floor(ma * model.uv / 1e8) / 10+" W" : "");
      } else if (mode==="watts" && voltage(model)) {
        const ma = Math.min(model.max_ma, Math.floor(amount * 1e9 / model.uv));
        estimate = ["sic","vote"].includes(model.driver) ? "预计上限 "+ma+" mA ≈ "+Math.floor(ma * model.uv / 1e8) / 10+" W" : "约 "+ma+" mA";
      } else {
        estimate = "电流上限 "+bound+" mA";
      }
      txt("estimate", estimate);
    }
    byId("apply").disabled = writing || unplugged() || !integer(amount,minimum(),bound) || (isOplus() && !integer(ratio,1,100));
    byId("restore").disabled = writing || !canRestore();
    txt("apply", writing ? "处理中…" : (deferPower() ? (model?.queue === "pending" ? "更新为 " : "预约 ") : "应用 ")+targetLabel());
    txt("powerNote", deferPower() ? "接电后生效一次" : unplugged() ? "请连接充电器"
      : instant() ? "松手即调 · 快捷值点按生效" : pausedThermal() ? "自定义档已暂停，功率仍可调节" : "重启后恢复");
  }

  function drawPower() {
    show("nextCharge", hasQueue());
    if (hasQueue()) {
      const pending = model.queue === "pending";
      const value = display(model.queue_amount) + (model.queue_kind === "watts" ? " W" : " mA");
      const pct = integer(model.queue_pct,1,100) ? " · " + model.queue_pct + "%" : "";
      txt("pendingText", !pending ? "预约未完成。" + errorText(model.queue_error)
        : model.worker !== 1 ? "预约后台未运行，请重新设置或取消。"
        : "已预约  ·  "+value+pct);
      txt("cancelQueue",pending ? "取消预约" : "清除记录");
      byId("cancelQueue").disabled = writing;
    }
    let reason = "";
    if (corruptProfile()) reason = "自定义配置读取失败。请在「温控」中确认重置配置。";
    else if (!model) reason = errorText(offline);
    else if (canForget()) reason = "系统或其他工具已接管充电控制。清除失效备份只会放弃旧记录，保留当前驱动设置。";
    else if (!hasDriver() && mcaName(model)) {
      const details = ["REDMI " + mcaName(model)];
      if (integer(model.mca_level,0,255)) details.push("温控档位 " + model.mca_level);
      if (integer(model.mca_ma,0,30000)) details.push("有线温控上限 " + model.mca_ma + " mA");
      reason = details.join(" · ") + "。未找到可写接口。";
    }
    else if (!hasDriver()) reason = "未检测到可用的限流或慢充接口，当前仅显示读数。";
    else if (!writable()) reason = "接口读数不完整，暂不能调节。请刷新或检查驱动权限。";
    txt("driver",!model ? "未连接" : isOplus() ? "系统慢充" : isMca() ? "MCA 限档" : model.driver==="vote" ? "MCA 快充投票" : model.driver==="sic" ? "MCA 限流" : hasDriver() ? "高通限流" : mcaName(model) ? "MCA 只读" : "仅监测");
    txt("reason",reason);
    show("blocked", !!reason);
    show("forget",canForget());
    byId("forget").disabled = writing;
    show("controls", !reason);
    if (reason) return;
    let actual = "未启用";
    if (model.enabled) actual = isOplus()
      ? display(model.watts)+" W · "+display(model.percent)+"%"
      : (isMca() ? "第 "+display(model.mca_level)+" 档 · " : "")+display(model.ma)+" mA";
    const stage = !activeThermal() ? "" : pausedThermal() ? " · 自定义已暂停"
      : model.therm_error === "charge" ? " · 限充暂停"
      : ["hot","warm","sensor"].includes(model.stage) ? " · 自动限充" : "";
    if (model.driver==="vote") actual=(model.vote_state==="masked" ? "其他限流 · " :
      model.vote_state==="changed" ? "需重新应用 · " : "")+"单泵 "+model.vote_single+" / 多泵 "+model.vote_multi+" mA";
    txt("active","当前 "+actual+stage);
    drawControls();
  }

  function updateCustom() {
    byId("hot").min = Number(byId("warm").value) + 2;
    byId("hot_cpu").max = Number(byId("warm_cpu").value);
    for (const key of sliders) {
      const f = byId(key);
      range(key,Number(f.value), Number(f.max), Number(f.min));
      txt(key+"Val", f.value + (key.endsWith("cpu") ? "%" : " °C"));
      f.disabled = f.disabled || !canThermal() || (key.endsWith("cpu") && !hasCpu());
    }
  }
  function warmRow() {
    const index = model.rows.findIndex(v => v <= 1500 && v <= model.max_ma);
    return index < 0 ? model.rows.length : index + 1;
  }
  function drawPlan() {
    show("warmCpuRow",hasCpu());
    show("hotCpuRow",hasCpu());
    updateCustom();
    const p = readPlan();
    txt("warmPoint",p[0]+" °C"); txt("hotPoint",p[1]+" °C");
    txt("warmLimit",hasCpu()? p[2]+"%":"—"); txt("hotLimit",hasCpu()? p[3]+"%":"—");
    txt("warmPower",isOplus() ? "15 W" : isMca() ? "第 "+warmRow()+" 档" : hasDriver() ? "1500 mA" : "—");
    txt("hotPower",isOplus() ? "8 W" : isMca() ? "第 "+model.rows.length+" 档" : hasDriver() ? "750 mA" : "—");
    byId("setPlan").disabled = writing || !canThermal() || !validPlan(p);
    byId("thermalOff").disabled = writing || !canTurnOff();
    txt("thermalOff", corruptProfile() ? "重置配置" : pendingRestore() ? "重试还原" : pausedThermal() ? "关闭自定义" : "关闭并还原");
    txt("setPlan", writing ? "处理中…" : model?.thermal === "custom" ? "保存修改" : activeThermal() ? "保存为自定义" : "保存并启用");
  }
  function drawEclipseNote() {
    let note = "";
    if (eclipseBlocks()) {
      const state = ["cool","pro","extreme","danger"].includes(model.eclipse) ? "小米专属 Eclipse 正在生效。"
        : model.eclipse === "official" ? "Eclipse 已恢复官方。" : "暂时无法确认小米专属 Eclipse 的状态。";
      const next = model.eclipse === "official" ? "请等待后台恢复自定义档。"
        : pausedThermal() ? "在 ChargeTune APK 中恢复官方后，自定义档会自动继续。"
        : "请先在 ChargeTune APK 中恢复官方，再开启自定义档。";
      note = state+next+(hasDriver() ? "手动功率可独立调节。" : "");
    } else if (model?.eclipse === "official") {
      note = "小米专属 Eclipse 已恢复官方，可在 ChargeTune APK 中管理。";
    } else if (model && (mcaName(model) || ["nuwa","odin"].includes(model.device))) {
      note = "小米专属 Eclipse 请在 ChargeTune APK 中管理。";
    }
    show("eclipseNote", !!note);
    txt("eclipseNote",note);
    byId("eclipseNote").classList.toggle("paused",eclipseBlocks());
  }
  function drawThermal() {
    const d = model;
    let issue = "";
    if (corruptProfile()) issue = "无法读取自定义配置。重置会清除损坏的配置，并关闭自定义档。";
    else if (!d) issue = errorText(offline);
    else if (!hasThermal()) issue = "未检测到自定义温控服务，请检查模块版本。";
    else if (pendingRestore()) issue = (d.therm_error === "cpu" ? "CPU 频率" : "充电设置")+"未能确认还原。请核对当前值后重试。";
    else if (eclipseBlocks()) issue = "";
    else if (activeThermal() && (!validTemp(d) || d.stage === "sensor")) {
      issue = d.stage === "sensor" ? "温度读数中断，后台按高温策略处理。请检查电池温度传感器。"
        : "当前缺少电池温度读数，后台将在检测到异常后按高温策略处理。";
    }
    else if (!validTemp(d)) issue = errorText("sensor");
    else if (!hasCpu() && !hasDriver()) issue = "未发现可用的 CPU 或充电调节接口。";
    else if (d.conflict) issue = "系统已接管设置。请先在功率调校中检查备份。";
    else if (activeThermal() && d.therm_error && d.therm_error!=="none") issue = errorText(d.therm_error);
    else if (activeThermal() && d.worker === 0) issue = errorText("worker");
    const stage = Object.hasOwn(stages,d?.stage) ? stages[d.stage] : "未识别";
    txt("stage",pausedThermal() ? "已暂停" : activeThermal() ? stage : eclipseBlocks() ? "暂不可用" : "未启用");
    byId("stage").classList.toggle("paused",eclipseBlocks());
    const profile = d?.thermal === "custom" ? "电池温度触发" : d?.thermal === "off" ? "按电池温度触发" : planNames[d?.thermal];
    txt("thermalStatus", hasThermal() ? profile
      +(activeThermal() && !pausedThermal() && d.worker===1 ? " · 后台运行中" : "") : "等待模块连接");
    txt("scope",d ? scopeLabel() : "");
    drawEclipseNote();
    const caps = (d?.caps || "").split(",").filter(item=>/^\d{1,3}:\d{4,8}$/.test(item))
      .slice(0,12).map(item=>display(Number(item.split(":")[1])/1e6,2)).join(" / ");
    txt("cluster", hasCpu() ? d.cpus+" 个 CPU 簇"+(caps ? " · 当前上限 "+caps+" GHz" : "") : "");
    show("cluster", hasCpu());
    txt("thermalNote", (hasCpu() ? "按各簇最高频率的比例限频，只下调上限。" : "")
      + "温度降至阈值以下 2 °C 后逐级恢复。保留系统温控，自定义设置重启后仍有效。");
    show("thermalIssue", !!issue);
    txt("thermalIssue",issue);
    drawPlan();
  }
  function accept(data) {
    if (!["oplus","qti","mca","sic","vote","none"].includes(data.driver)) throw "format";
    if (data.driver === "vote" && (data.vote_reason!=="ready" ||
        !["active","masked","idle","changed"].includes(data.vote_state) ||
        !integer(data.vote_single,0,30000) || !integer(data.vote_multi,0,30000) ||
        !integer(data.min_ma,500,20000) || !integer(data.max_ma,data.min_ma,20000) ||
        !integer(data.max_w,0,70))) throw "format";
    if (data.driver === "mca") {
      data.rows = (data.mca_steps || "").split(",").map(Number);
      if (!integer(data.rows.length,2,32) || data.rows[0] <= data.rows.at(-1) ||
          !data.rows.every((n,i,a) => integer(n,1,30000) && (!i || a[i-1]>=n)) ||
          data.min_ma !== data.rows.at(-1) || !data.rows.includes(data.max_ma) ||
          !integer(data.min_w,1,120) || !integer(data.mca_level,0,data.rows.length)) throw "format";
    }
    const changed = !model || model.driver !== data.driver || model.device !== data.device;
    if (model && (changed || model.eclipse !== data.eclipse || model.paused !== data.paused || model.thermal !== data.thermal)) {
      indicate("thermalResult");
      indicate("response");
    }
    const disconnected = data.status === "Discharging" && model?.status !== "Discharging";
    const newPending = data.queue === "pending" && (changed || model.queue !== "pending" ||
      model.queue_kind !== data.queue_kind || model.queue_amount !== data.queue_amount || model.queue_pct !== data.queue_pct);
    model = data;
    offline = "";
    lastUpdate = Date.now();
    if (changed) {
      samples = [];
      dirty = planDirty = false;
      mode = "watts";
    }
    if (disconnected) dirty = false;
    if (!dirty && newPending && (data.queue_kind === "watts" || data.queue_kind === "current")) mode = data.queue_kind;
    // Never carry a number across units when voltage or driver availability changes.
    if (!limits()[mode]) {
      mode = limits().current ? "current" : "watts";
      dirty = false;
    }
    if (dirty && amount > limits()[mode]) {
      amount = limits()[mode];
      indicate("response","当前可用上限发生变化，请重新核对目标。",true);
    }
    if (!dirty) defaultTarget();
    if (!planDirty) {
      const p = sliders.map(k=>model[k]);
      if (changed || activeThermal()) {
        const initial = activeThermal() && validPlan(p) ? p
          : Object.hasOwn(legacy,model.thermal) ? legacy[model.thermal] : legacy.pro;
        byId("hot").min = initial[0]+2;
        byId("hot_cpu").max = initial[2];
        sliders.forEach((k,i)=>{byId(k).value=initial[i];});
      }
    }
    drawPower(); drawThermal(); battery();
  }

  function refresh(manual = false) {
    if (inFlight) return inFlight;
    if (writing || document.hidden) return Promise.resolve();
    if (manual) {
      indicate("response");
      indicate("thermalResult");
    }
    byId("refresh").disabled = true;
    inFlight = run(["status"]).then(accept).catch(code => {
      model = null;
      offline = code;
      drawPower(); drawThermal(); battery();
    }).finally(() => {
      inFlight = null;
      byId("refresh").disabled = writing;
    });
    return inFlight;
  }

  function signature(kind) {
    if (!model) return "offline:"+offline;
    const relevant = ["device","driver","family","mca_level","mca_steps","instant","status","enabled","manual","saved","conflict","thermal","warm","hot","warm_cpu","hot_cpu",
      "percent","ma","watts","base_ma","base_w","base_pct","therm_error","cpus","queue","queue_kind","queue_amount","queue_pct","queue_driver"];
    if (kind === "setPlan" || kind === "thermalOff") relevant.push("eclipse","paused");
    return relevant.map(k=>model?.[k]??"").join("|");
  }
  async function apply(kind, previous, request) {
    if (writing) return;
    const result = kind==="setPlan" || kind==="thermalOff" ? "thermalResult" : "response";
    indicate(result, "正在核对驱动设置…");
    writing = true;
    byId("refresh").disabled = true;
    drawPower(); drawThermal();
    let failure = "";
    try {
      // Recheck the device at commit time even when an older prompt is still open.
      // Never queue an automatic retry if a write fails or its result is uncertain.
      const reset = kind === "thermalOff" && corruptProfile();
      if (inFlight) await inFlight;
      else {
        try { accept(await run(["status"])); }
        catch (code) { if (!reset || code !== "backup") throw code; }
      }
      if (kind === "setPlan" && eclipseBlocks()) throw "eclipse";
      if ((!reset && !available()) || previous !== signature(kind) || request.join(" ") !== command(kind).join(" ")) throw "stale";
      const response = await run(request);
      if (request[0] === "now" && (response.driver !== request[1] ||
          response.conflict !== 0 || response.manual !== 1 || response.saved !== 1 || response.enabled !== 1 ||
          (request[2] === "watts" ? response.base_w !== request[3] :
            request[1] === "mca" ? response.base_ma !== model.rows.find(n => n <= request[3] && n <= model.max_ma) :
              response.base_ma !== request[3]) ||
          (request[1] === "vote" && (!integer(response.base_ma,500,response.max_ma) ||
            !["active","masked"].includes(response.vote_state) ||
            !integer(response.vote_single,0,response.base_ma) || !integer(response.vote_multi,0,response.base_ma))) ||
          (["sic","mca"].includes(request[1]) && (!integer(response.base_ma,1,response.max_ma) ||
            !integer(response.ma,1,response.base_ma))) ||
          (request[1] === "oplus" && response.base_pct !== request[4]))) throw "readback";
      if (request[0] === "queue" && (response.queue !== "pending" || response.worker !== 1 ||
          response.queue_kind !== request[1] || response.queue_amount !== request[2] ||
          (request.length === 4 && response.queue_pct !== request[3]))) throw "readback";
      if (kind === "cancelQueue" && response.queue !== "idle") throw "readback";
      if (kind === "setPlan" || kind === "thermalOff") {
        if (response.thermal !== request[1]) throw "readback";
        if (response.therm_error && response.therm_error !== "none") {
          failure = (kind === "thermalOff" ? "自定义档已关闭，请核对还原结果。" : "方案已保存，部分设置仍需检查。")
            +errorText(response.therm_error);
        }
      }
      if (kind === "setPlan" || kind === "thermalOff") planDirty = false;
      else dirty = false;
    } catch (code) {
      failure = errorText(code);
    } finally {
      writing = false;
      byId("refresh").disabled = false;
    }
    await refresh();
    const success = {
      restore:pausedThermal() ? "已取消手动目标，自定义档仍处于暂停状态。"
        : activeThermal() ? "已取消手动目标，自定义档仍然有效。" : "已恢复手动调节前的设置。",
      forget:activeThermal() ? "已清除失效备份，自动限充已暂停。请核对设置后重新应用。" : "已清除失效备份，驱动设置保持不变。",
      thermalOff:"已关闭自定义档。",
      setPlan:pausedThermal() ? "方案已保存，自定义档已暂停。" : "已保存自定义档。",
      cancelQueue:"已清除预约，当前设置不变。",
      apply:request[0] === "queue" ? "已预约" : "目标已更新",
    };
    if (!model && !failure) failure = "操作已提交，暂时无法确认结果，请刷新。";
    indicate(result, failure || success[kind], !!failure);
    drawPower(); drawThermal();
  }

  function prepare(kind) {
    if (writing || action) return;
    const result = kind==="setPlan" || kind==="thermalOff" ? "thermalResult" : "response";
    let request;
    try { request = command(kind); }
    catch (code) { indicate(result,errorText(code),true); refresh(); return; }
    const previous = signature(kind);
    if (kind==="apply") { apply(kind,previous,request); return; }
    const confirms = {
      cancelQueue:["清除预约？","当前充电设置保持不变。"],
      forget:["清除失效备份？","原值将无法再从此备份恢复。当前的充电设置不会改变。"+(activeThermal() ? "自动限充将暂停，直到重新应用功率或自定义设置。":"")],
      restore:["恢复原值？","取消手动功率或限流目标。"+(pausedThermal() ? "自定义档仍会保持暂停。" : activeThermal() ? "自定义档仍可继续限充。" : "")],
      thermalOff:corruptProfile() ? ["重置自定义配置？","无法读取原有配置。确认后将覆盖旧配置并关闭自定义档，系统温控仍将保留。"]
        : pausedThermal() ? ["关闭自定义档？","关闭后，Eclipse 恢复官方时不会自动恢复自定义档。手动功率目标保持不变。"]
        : [pendingRestore() ? "重试还原自定义设置？" : "关闭并还原自定义档？","取消本模块的自定义设置，保留系统温控与手动功率目标。"],
      setPlan:["保存并启用自定义档？",scopeLabel()+"。温热阈值 "+request[2]+" °C，高温阈值 "+request[3]+" °C。"
        +(Object.hasOwn(legacy, model?.thermal) ? "本次将替换已有旧档。" : "")+"重启后继续生效。"],
    };
    const [title,description] = confirms[kind];
    txt("confirmTitle",title); txt("confirmText",description);
    action = () => apply(kind,previous,request);
    byId("confirm").showModal();
  }
  byId("confirm").oncancel = () => { action = null; };
  byId("cancel").onclick = () => { action = null; byId("confirm").close(); };
  byId("proceed").onclick = () => {
    const commit = action;
    action = null;
    byId("confirm").close();
    if (commit) commit();
  };
  for (const id of ["apply","restore","forget","cancelQueue","setPlan","thermalOff"]) byId(id).onclick = () => prepare(id);

  function selectPlot(temp) {
    drawTemp = temp;
    pressed("drawPower",!temp);pressed("drawTemp",temp);
    chart();
  }
  function tab(thermal) {
    show("tuning",!thermal);show("thermal",thermal);
    pressed("powerTab",!thermal);pressed("thermalTab",thermal);
    selectPlot(thermal);
  }
  function changeMode(next) {
    if (writing || next===mode || !model || !limits()[next]) return;
    mode = next; dirty = false; defaultTarget(); indicate("response"); drawControls();
  }
  function changeAmount(n) {
    if (writing || !writable()) return;
    amount = clamp(n,minimum(),limits()[mode]);dirty = true;
    indicate("response");drawControls();
  }
  byId("powerTab").onclick = () => tab(false);
  byId("thermalTab").onclick = () => tab(true);
  byId("drawPower").onclick = () => selectPlot(false);
  byId("drawTemp").onclick = () => selectPlot(true);
  byId("byWatts").onclick = () => changeMode("watts");
  byId("byMa").onclick = () => changeMode("current");
  let touch = null;
  function stepTo(value) {
    if (writing || !writable()) return;
    changeAmount(value);
    if (instant()) prepare("apply");
  }
  function beginDrag() {
    touch ??= {state:signature("apply"), mode, live:instant()};
  }
  function finishDrag() {
    const initial = touch;
    touch = null;
    if (!initial?.live || !instant() || writing || document.hidden) return;
    if (initial.state !== signature("apply") || initial.mode !== mode) {
      indicate("response",errorText("stale"),true);
      return;
    }
    prepare("apply");
  }
  for (const slider of ["target","ratio"]) {
    byId(slider).onpointerdown = () => { touch = null; beginDrag(); };
    byId(slider).onpointercancel = () => { touch = null; };
    byId(slider).onchange = finishDrag;
    byId(slider).onblur = () => { touch = null; };
  }
  byId("target").oninput = e => { beginDrag(); changeAmount(Number(e.target.value)); };
  byId("minus").onclick = () => stepTo(amount - (mode==="watts" ? 1 : 50));
  byId("plus").onclick = () => stepTo(amount + (mode==="watts" ? 1 : 50));
  byId("ratio").oninput = e => {
    if (writing) return;
    beginDrag();
    ratio = Number(e.target.value);
    dirty = true; indicate("response"); drawControls();
  };
  for (const key of sliders) byId(key).oninput = () => {
    planDirty = true; indicate("thermalResult"); drawPlan();
  };
  byId("refresh").onclick = () => refresh(true);
  document.addEventListener("visibilitychange", () => {
    touch = null;
    if (!document.hidden) { lastUpdate=0;refresh(); }
  });
  window.addEventListener("resize", chart);
  theme(initialTheme);
  refresh();
  setInterval(() => { if (!document.hidden && !action && !writing && !inFlight) refresh(); },2000);
})();
