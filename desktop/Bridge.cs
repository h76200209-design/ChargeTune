using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading.Tasks;

namespace ChargeTune
{
    internal sealed class Device
    {
        internal readonly string Serial;
        internal readonly string State;
        readonly string model;

        internal Device(string serial, string state, string name)
        {
            Serial = serial;
            State = state;
            model = name;
        }

        public override string ToString()
        {
            string state = State == "unauthorized" ? "未授权" : State == "offline" ? "离线" : State == "device" ? "" : "不可用";
            return (model.Length == 0 ? "" : model + "   ·   ") + Serial + (state.Length == 0 ? "" : "   ·   " + state);
        }
    }

    internal sealed class Reading
    {
        internal readonly DateTime At = DateTime.Now;
        internal string Driver, Model, Status, Error;
        internal string Queue, QueueKind;
        internal int? QueueAmount, QueuePercent;
        internal bool Instant;
        internal bool CanInstant { get { return Instant && Status=="充电中" && CanControl && !Conflict; } }
        internal bool SupportsQueue { get { return Queue=="pending" || Queue=="failed" || Queue=="idle"; } }
        internal bool HasQueue { get { return Queue=="pending" || Queue=="failed"; } }
        internal bool DeferPower { get { return SupportsQueue && Status!="充电中"; } }
        internal string QueueNote
        {
            get
            {
                if(Queue=="failed") return "上次预约未完成，请检查手机状态。可清除记录后重新设置。";
                if(Queue!="pending") return "";
                if(!Worker) return "手机预约后台未运行，请重新设置或取消。";
                return "手机已预约  "+QueueAmount+(QueueKind=="current"?" mA":" W")+
                    (QueuePercent.HasValue?" · "+QueuePercent+"%":"")+"，下次充电应用一次。";
            }
        }
        internal bool SamePowerState(Reading other)
        {
            return other.Ok && Driver==other.Driver && Model==other.Model && Family==other.Family &&
                DeferPower==other.DeferPower && Conflict==other.Conflict && Saved==other.Saved &&
                Manual==other.Manual && Enabled==other.Enabled && Queue==other.Queue &&
                QueueKind==other.QueueKind && QueueAmount==other.QueueAmount && QueuePercent==other.QueuePercent &&
                BaseWatts==other.BaseWatts && BaseMilliAmps==other.BaseMilliAmps &&
                BasePercent==other.BasePercent && MaxWatts==other.MaxWatts &&
                MaxMilliAmps==other.MaxMilliAmps && McaLevel==other.McaLevel &&
                Instant==other.Instant && Status==other.Status && McaSteps.SequenceEqual(other.McaSteps);
        }
        internal bool Saved, Conflict, Enabled, Ok, CanControl, Manual, Worker;
        internal int? Level, MilliAmps, Watts, Percent, BaseWatts, BaseMilliAmps, BasePercent;
        internal string Thermal, Stage, ThermalError;
        internal string Eclipse;
        internal bool Paused;
        // An absent field means an older module. Unknown explicit modes block
        // only the generic background policy, never the user's manual request.
        internal bool EclipseBlocks
        {
            get { return Paused || (!String.IsNullOrEmpty(Eclipse) && Eclipse!="none" && Eclipse!="official"); }
        }
        internal bool LinkagePaused
        {
            get { return EclipseBlocks && !String.IsNullOrEmpty(Thermal) && Thermal!="off"; }
        }
        internal bool LinkageAvailable
        {
            get { return Ok && !String.IsNullOrEmpty(Thermal) && !EclipseBlocks && !Conflict && Temperature.HasValue && (Cpus>0 || CanControl); }
        }
        internal string EclipseMessage
        {
            get
            {
                if (Paused && Eclipse=="official") return "小米专属 Eclipse 已恢复官方。请等待后台按原设置恢复自定义档。";
                if (LinkagePaused) return "自定义档已暂停。在手机 APK 中将小米专属 Eclipse 恢复为官方方案，自定义档将按原设置自动继续。";
                if (EclipseBlocks) return Explain("eclipse");
                return "小米专属 Eclipse 由手机 APK 管理。";
            }
        }
        internal string Family;
        internal int? McaLimit, McaLevel, SingleLimit, MultiLimit;
        internal string VoteState;
        internal bool McaMonitor { get { return Driver=="none" && (Family=="k90" || Family=="k90ultra"); } }
        internal int Warm, Hot, WarmCpu, HotCpu, Cpus;
        internal int MaxWatts, MaxMilliAmps, MinWatts, MinMilliAmps;
        internal bool CurrentDriver { get { return Driver == "qti" || Driver == "mca" || Driver == "sic" || Driver == "vote"; } }
        internal int[] McaSteps = new int[0];
        internal double? Voltage, Current, Temperature;
        internal double? Power { get { return Math.Abs(Current ?? 0) * (Current.HasValue ? Voltage : null); } }
        internal bool RestorePending
        {
            get { return Thermal=="off" && (ThermalError=="cpu" || ThermalError=="charge"); }
        }
        internal string ThermalWarning
        {
            get
            {
                if (RestorePending)
                    return "自定义档已关闭，"+(ThermalError=="cpu"?"部分 CPU 频率上限":"充电限制")+"未完全还原。请在自定义档中重试还原。";
                return String.IsNullOrEmpty(ThermalError) || ThermalError=="none" ? null : Explain(ThermalError);
            }
        }

        internal static string Format(double? value, int digits)
        {
            return value.HasValue ? value.Value.ToString("F" + digits, CultureInfo.InvariantCulture) : "—";
        }

        internal string Active
        {
            get
            {
                if (!CanControl) return "仅监测";
                if (Driver=="vote")
                    return (VoteState=="masked" ? "其他限流 · " : VoteState=="changed" ? "需重新应用 · " : "") +
                        "单泵 "+SingleLimit+" / 多泵 "+MultiLimit+" mA";
                if (!Enabled) return "系统默认";
                if (Driver == "oplus")
                    return Watts.HasValue && Percent.HasValue ? Watts + " W  ·  " + Percent + "%" : "已开启慢充";
                return MilliAmps.HasValue ? MilliAmps + " mA" : "已开启限流";
            }
        }

        static string Get(Dictionary<string,string> fields, string key)
        {
            string value;
            return fields.TryGetValue(key, out value) ? value : "";
        }

        static int? Number(Dictionary<string,string> fields, string key, int min, int max)
        {
            int value;
            return int.TryParse(Get(fields,key), NumberStyles.AllowLeadingSign, CultureInfo.InvariantCulture, out value)
                   && value >= min && value <= max ? (int?)value : null;
        }

        internal static Reading Parse(string raw)
        {
            var lines = raw.Trim().Split(new[] {'\n','\r'},StringSplitOptions.RemoveEmptyEntries);
            if (lines.Length == 0 || lines[0] != "ct=1")
                throw new InvalidDataException("手机模块没有响应。请检查模块是否启用、ADB 的 root 授权和模块版本。");
            var data = new Dictionary<string,string>(StringComparer.Ordinal);
            foreach (string line in lines)
            {
                int at = line.IndexOf('=');
                if (at < 1 || data.ContainsKey(line.Substring(0,at))) throw new InvalidDataException("手机模块返回的数据格式异常。");
                data.Add(line.Substring(0,at), line.Substring(at+1).Trim());
            }
            int? ok = Number(data,"ok",0,1);
            if (!ok.HasValue) throw new InvalidDataException("模块状态不完整。");
            var r = new Reading();
            r.Ok = ok == 1;
            r.Error = Get(data,"error");
            r.Driver = Get(data,"driver");
            r.Instant = Get(data,"instant")=="1";
            if (r.Ok && !r.CurrentDriver && r.Driver != "oplus" && r.Driver != "none")
                throw new InvalidDataException("尚不支持该手机模块版本。");
            r.Model = Get(data,"device");
            r.Family = Get(data,"family");
            r.McaLimit = Number(data,"mca_ma",0,60000);
            r.McaLevel = Number(data,"mca_level",0,255);
            r.Level = Number(data,"level",0,100);
            r.Temperature = Number(data,"temp",-500,1000) / 10d;
            r.Current = Number(data,"ua",-60000000,60000000) / 1000000d;
            r.Voltage = Number(data,"uv",1000000,20000000) / 1000000d;
            switch (Get(data,"status"))
            {
                case "Charging": r.Status = "充电中"; break;
                case "Discharging": r.Status = "放电中"; break;
                case "Full": r.Status = "已充满"; break;
                case "Not_charging": r.Status = "未充电"; break;
                default: r.Status = "状态未知"; break;
            }
            r.Queue = Get(data,"queue");
            if(r.Queue=="pending")
            {
                r.QueueKind=Get(data,"queue_kind");
                r.QueueAmount=Number(data,"queue_amount",1,r.QueueKind=="current"?30000:120);
                r.QueuePercent=Number(data,"queue_pct",1,100);
                if(!r.QueueAmount.HasValue || (r.QueueKind!="watts" && r.QueueKind!="current"))
                    throw new InvalidDataException("手机预约参数损坏，请在手机上清除预约。");
            }
            var saved = Number(data,"saved",0,1);
            var conflict = Number(data,"conflict",0,1);
            var enabled = Number(data,"enabled",0,1);
            r.Saved = saved == 1;
            r.Conflict = conflict == 1;
            r.Enabled = enabled == 1;
            r.Manual = (Number(data,"manual",0,1) ?? (r.Saved ? 1 : 0)) == 1;
            r.Thermal = Get(data,"thermal");
            r.Eclipse = Get(data,"eclipse");
            if (data.ContainsKey("eclipse") && r.Eclipse=="") r.Eclipse="unknown";
            r.Paused = Number(data,"paused",0,1)==1;
            r.Stage = Get(data,"stage");
            r.ThermalError = Get(data,"therm_error");
            // Older named presets are shown as their stored numbers. All
            // subsequent saves use the single custom profile.
            bool cool=r.Thermal=="cool", extreme=r.Thermal=="extreme";
            r.Warm = Number(data,"warm",33,50) ?? (cool?37:extreme?41:39);
            r.Hot = Number(data,"hot",35,52) ?? (cool?41:extreme?44:43);
            r.WarmCpu = Number(data,"warm_cpu",50,95) ?? (cool?70:extreme?90:80);
            r.HotCpu = Number(data,"hot_cpu",35,95) ?? (cool?45:extreme?70:55);
            r.Cpus = Number(data,"cpus",0,128) ?? 0;
            r.Worker = Number(data,"worker",0,1) == 1;
            r.BaseWatts = Number(data,"base_w",1,120);
            r.BaseMilliAmps = Number(data,"base_ma",1,r.Driver=="qti"?3000:30000);
            r.BasePercent = Number(data,"base_pct",1,100);
            r.Watts = Number(data,"watts",1,65534);
            r.Percent = Number(data,"percent",1,100);
            r.MilliAmps = Number(data,"ma",1,30000);
            r.MaxWatts = Number(data,"max_w",0,120) ?? 0;
            r.MaxMilliAmps = r.CurrentDriver ? Number(data,"max_ma",0,r.Driver=="qti"?3000:30000) ?? 0 : 0;
            r.MinMilliAmps = Number(data,"min_ma",1,30000) ?? 1;
            r.MinWatts = Number(data,"min_w",1,120) ?? 1;
            if(r.Driver=="vote")
            {
                r.SingleLimit=Number(data,"vote_single",0,30000);
                r.MultiLimit=Number(data,"vote_multi",0,30000);
                r.VoteState=Get(data,"vote_state");
                if(Get(data,"vote_reason")!="ready" || !r.SingleLimit.HasValue || !r.MultiLimit.HasValue ||
                   r.MaxWatts>70 || r.MinMilliAmps<500 || r.MaxMilliAmps>20000 || r.MaxMilliAmps<r.MinMilliAmps ||
                   !new[]{"idle","active","masked","changed"}.Contains(r.VoteState))
                    throw new InvalidDataException("MCA 快充投票读数无效。");
            }
            if(r.Driver=="mca")
            {
                r.McaSteps=Get(data,"mca_steps").Split(',').Select(s=>{
                    int v;
                    return int.TryParse(s,NumberStyles.None,CultureInfo.InvariantCulture,out v)?v:0;
                }).ToArray();
                if (r.McaSteps.Length<2 || r.McaSteps.Length>32 || r.McaSteps.First()<=r.McaSteps.Last() ||
                    r.McaSteps.Any(n=>n<1 || n>30000) || r.MinMilliAmps!=r.McaSteps.Last() ||
                    !r.McaSteps.Contains(r.MaxMilliAmps) || !r.McaLevel.HasValue || r.McaLevel>r.McaSteps.Length ||
                    r.McaSteps.Zip(r.McaSteps.Skip(1),(a,b)=>a<b).Any(b=>b))
                    throw new InvalidDataException("MCA 有线限流表无效。");
            }
            r.CanControl = r.Ok && saved.HasValue && conflict.HasValue && enabled.HasValue &&
                           (r.CurrentDriver || r.Driver == "oplus");
            return r;
        }

        internal string Command(bool useCurrent, int target, int percent)
        {
            if (!CanControl || Conflict) throw new InvalidOperationException("当前不可调节，请重新读取手机状态。");
            if (target < (useCurrent ? MinMilliAmps : MinWatts) || target > (useCurrent ? MaxMilliAmps : MaxWatts))
                throw new ArgumentOutOfRangeException("target","目标超出系统允许范围。");
            var prefix=DeferPower?"queue ":CanInstant?"now "+Driver+" ":"";
            if (useCurrent) return prefix + "current " + target;
            if (CurrentDriver) return prefix + "watts " + target;
            if (percent < 1 || percent > 100) throw new ArgumentOutOfRangeException("percent");
            return prefix + "watts " + target + " " + percent;
        }

        internal static string Explain(string code)
        {
            switch (code)
            {
                case "unsupported": return "当前驱动没有可用的调节接口。";
                case "conflict": return "系统已接管设置。核对当前值后可清除旧备份。";
                case "range": return "目标超出驱动允许范围，请按照最新上限重试。";
                case "invalid": return "参数无效，请检查模块版本。";
                case "busy": return "另一个客户端正在操作，请稍后重试。";
                case "denied": return "访问受限，请检查手机的 root 授权。";
                case "readback": return "读回校验失败，请在手机上核对实际设置。";
                case "backup": return "原始设置备份不可用，请检查手机模块。";
                case "voltage": return "暂时无法获取电池电压，请切换至电流模式。";
                case "restore": return "恢复失败，请检查驱动与原始设置。";
                case "disabled": return "手机模块已停用，请先在手机上启用。";
                case "sensor": return "温度数据缺失，暂时无法启动自定义档。";
                case "worker": return "自定义档服务未启动，请检查手机模块与重启状态。";
                case "eclipse": return "请先在手机 APK 中将小米专属 Eclipse 恢复为官方方案，再开启自定义档。";
                case "cpu": return "部分 CPU 簇不可调节，请在手机上核对。";
                case "charge": return "自定义档的充电限制未生效，请检查手机驱动。";
                case "io": return "驱动读写失败，请在手机上核对当前设置。";
                default: return "模块操作失败，请在手机上核对当前设置。";
            }
        }
    }

    internal sealed class Bridge
    {
        const string Module = "sh /data/adb/modules/chargetune/ctl.sh";
        static readonly Regex Serial = new Regex(@"^[a-zA-Z0-9_:\.\[\]%][a-zA-Z0-9_:\.\[\]%\-]{0,191}\z",RegexOptions.CultureInvariant);
        static readonly Regex Command = new Regex(@"^(status|restore|forget|cancel|(?:queue |now (?:qti|mca|oplus|sic|vote) )?(?:watts [1-9][0-9]{0,2}( [1-9][0-9]{0,2})?|current [1-9][0-9]{0,4})|thermal (off|custom( [0-9]{2}){4}))\z",RegexOptions.CultureInvariant);
        internal readonly string Binary;

        internal Bridge(string path) { Binary = path; }

        internal static string Locate()
        {
            var dirs = new List<string>();
            foreach (string key in new[] { "ANDROID_HOME", "ANDROID_SDK_ROOT" })
            {
                string sdk = Environment.GetEnvironmentVariable(key);
                if (!String.IsNullOrWhiteSpace(sdk)) dirs.Add(Path.Combine(sdk,"platform-tools"));
            }
            dirs.Add(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),@"Android\Sdk\platform-tools"));
            dirs.AddRange((Environment.GetEnvironmentVariable("PATH") ?? "").Split(';'));
            dirs.Add(@"D:\Android\platform-tools");
            foreach (string dir in dirs)
            {
                string d = dir.Trim(' ','"');
                if (!Regex.IsMatch(d,@"^[a-zA-Z]:[\\/]")) continue;
                try
                {
                    string file = Path.Combine(d,"adb.exe");
                    if (File.Exists(file)) return Path.GetFullPath(file);
                }
                catch (ArgumentException) { }
                catch (NotSupportedException) { }
            }
            return null;
        }

        internal static List<Device> Devices(string text)
        {
            var found = new List<Device>();
            foreach (var line in text.Split('\n'))
            {
                string[] fields = Regex.Split(line.Trim(),@"\s+");
                if (fields.Length < 2 || !Serial.IsMatch(fields[0])) continue;
                if (fields[1] != "device" && fields[1] != "offline" && fields[1] != "unauthorized") continue;
                string name = fields.FirstOrDefault(s => s.StartsWith("model:",StringComparison.Ordinal));
                found.Add(new Device(fields[0], fields[1], name == null ? "" : name.Substring(6).Replace('_',' ')));
            }
            return found;
        }

        internal List<Device> Scan() { return Devices(Run("devices -l", 10000, false)); }

        internal Reading Call(string selected, string action)
        {
            if (!Serial.IsMatch(selected) || !Command.IsMatch(action)) throw new ArgumentException("设备或命令格式错误。");
            // The shell receives only the pre-defined command and validated decimal arguments.
            return Reading.Parse(Run("-s " + selected + " shell \"su -c '" + Module + " " + action + "'\"", 14500, true));
        }

        string Run(string args, int timeout, bool module)
        {
            var info = new ProcessStartInfo
            {
                FileName = Binary, Arguments = args, UseShellExecute = false, CreateNoWindow = true,
                RedirectStandardError = true, RedirectStandardOutput = true,
                StandardOutputEncoding = Encoding.UTF8, StandardErrorEncoding = Encoding.UTF8,
                WorkingDirectory = Path.GetDirectoryName(Binary)
            };
            using (var process = Process.Start(info))
            {
                Task<string> output = process.StandardOutput.ReadToEndAsync();
                Task<string> errors = process.StandardError.ReadToEndAsync();
                if (!process.WaitForExit(timeout))
                {
                    try { process.Kill(); } catch (InvalidOperationException) { }
                    throw new TimeoutException("ADB 响应超时，请检查手机上的授权提示和当前设置。");
                }
                if (!Task.WaitAll(new Task[] { output, errors }, 2500)) throw new IOException("ADB 输出超时，请重新连接。");
                string result = output.Result.Trim();
                if (module && result.StartsWith("ct=1", StringComparison.Ordinal)) return result;
                if (process.ExitCode != 0 || module)
                {
                    string all = (errors.Result + result).ToLowerInvariant();
                    if (all.Contains("unauthorized")) throw new IOException("USB 调试尚未授权。");
                    if (all.Contains("device offline") || all.Contains("no devices") || all.Contains("device '"))
                        throw new IOException("手机已断开，请检查连接并重新扫描。");
                    if (all.Contains("permission denied") || all.Contains("not allowed") || all.Contains("su:"))
                        throw new IOException("无法获得 root 权限，请检查手机上的 Shell 授权。");
                    if (module) throw new IOException("无法读取 ChargeTune 模块，请检查安装、启用状态和 root 授权。");
                    throw new IOException("ADB 扫描失败，请检查工具路径。");
                }
                return result;
            }
        }
    }
}
