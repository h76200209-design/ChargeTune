using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;

namespace ChargeTune.Offline
{
    internal sealed class BatteryTable
    {
        internal int Entry;
        internal string Variant;
        internal int[] Temperatures, Voltage;
        internal Property[] Wired;
        internal Dictionary<string, Property> Protocols;

        private static string FindNode(Overlay overlay, string name, string property)
        {
            var candidates = overlay.Fields.Where(f => f.Name == property &&
                f.Path.EndsWith("/__overlay__/oplus," + name, StringComparison.Ordinal)).ToList();
            Binary.Require(candidates.Count == 1, "条目 #" + overlay.Number + " 无法定位唯一的 " + name + " 节点。");
            return candidates.Single().Path;
        }

        internal static IEnumerable<BatteryTable> Parse(Overlay overlay)
        {
            string wired = FindNode(overlay, "wired", DeviceTree.Screen);
            string comm = FindNode(overlay, "comm", DeviceTree.Temperature);
            string ufcs = FindNode(overlay, "ufcs_charge", DeviceTree.Protocol);
            string pps = FindNode(overlay, "pps_charge", DeviceTree.Protocol);
            var variants = overlay.Fields.Where(f => f.Name == DeviceTree.Screen &&
                f.Path.StartsWith(wired + "/silicon_p_", StringComparison.Ordinal)).Select(f => f.Path.Substring(wired.Length));

            foreach (string suffix in new[] { "" }.Concat(variants))
            {
                Binary.Require(suffix == "" || Regex.IsMatch(suffix, @"\A/silicon_p_[A-Za-z0-9_]+\z"), "电芯标识异常。");
                Func<string, string, Property> field = (path, name) => {
                    var f = overlay.Find(path + suffix, name);
                    Binary.Require(f != null, "条目 #" + overlay.Number + " 缺少属性 " + name);
                    return f;
                };
                var battery = new BatteryTable {
                    Entry = overlay.Number,
                    Variant = suffix == "" ? "标准" : suffix.Substring(1),
                    Temperatures = field(comm, DeviceTree.Temperature).Values,
                    Voltage = field(comm, DeviceTree.Voltage).Values,
                    Wired = new[] { field(wired, DeviceTree.Screen), field(wired, DeviceTree.Low), field(wired, DeviceTree.High) },
                    Protocols = new Dictionary<string, Property> {
                        { "PD", field(wired, DeviceTree.PD) }, { "QC", field(wired, DeviceTree.QC) },
                        { "UFCS", field(ufcs, DeviceTree.Protocol) }, { "PPS", field(pps, DeviceTree.Protocol) }
                    }
                };
                int width = battery.Temperatures.Length + 1;
                Binary.Require(width >= 3 && width <= 16 &&
                    battery.Temperatures.All(t => t >= -500 && t <= 1000 && t % 10 == 0) &&
                    battery.Temperatures.Skip(1).Select((t, i) => t > battery.Temperatures[i]).All(v => v) &&
                    battery.Voltage.Length == width && battery.Wired[0].Values.Length == width &&
                    battery.Wired.Skip(1).All(f => f.Values.Length == width * 7) &&
                    battery.Wired.All(f => f.Values.All(v => v >= 0 && v <= 30000)) &&
                    battery.Protocols.Values.All(f => f.Values.Length == 1 && f.Values[0] > 0 && f.Values[0] <= 30000),
                    "条目 #" + overlay.Number + " 的温区或电流矩阵不匹配。");
                yield return battery;
            }
        }
    }

    internal sealed class Profile
    {
        internal string Id, Name;
        internal McaCharge Quick;
        internal readonly SortedDictionary<int, Property> Levels = new SortedDictionary<int, Property>();
        internal readonly List<BatteryTable> Batteries = new List<BatteryTable>();
        internal bool Xiaomi { get { return Levels.Count != 0; } }
        internal IEnumerable<int> Entries
        {
            get { return Quick != null ? new[] { Quick.Entry } : Xiaomi ? (IEnumerable<int>)Levels.Keys : Batteries.Select(b => b.Entry).Distinct(); }
        }

        internal int[] Currents
        {
            get { return Levels.First().Value.Values.Select(v => v / 1000).ToArray(); }
        }

        internal int[] Thresholds
        {
            get
            {
                return Enumerable.Range(30, 21).Where(deg => Batteries.All(b => b.Temperatures.Contains(deg * 10))).ToArray();
            }
        }

        internal void AddXiaomi(Overlay overlay)
        {
            var fields = overlay.Fields.Where(f => f.Name == DeviceTree.Mitigation && overlay.Chargers.Contains(f.Path)).ToList();
            Binary.Require(fields.Count == 1, "条目 #" + overlay.Number + " 无法唯一确认充电限流表。");
            var values = fields[0].Values;
            Binary.Require(values.Length >= 2 && values.Length <= 32 &&
                values.All(v => v >= 1000 && v <= 30000000 && v % 1000 == 0) &&
                values.Skip(1).Select((v, i) => v < values[i]).All(v => v), "限流表格式不支持。");
            Binary.Require(!Xiaomi || values.SequenceEqual(Levels.First().Value.Values), "同机型各条目的限流表不同。");
            Levels.Add(overlay.Number, fields[0]);
        }

        public override string ToString() { return Name + "  ·  " + Id; }

        internal static int? Number(IDictionary<string, string> input, string key, int min, int max)
        {
            string text;
            if (!input.TryGetValue(key, out text) || String.IsNullOrWhiteSpace(text)) return null;
            int value;
            Binary.Require(Int32.TryParse(text.Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out value) &&
                value >= min && value <= max, key + " 应为 " + min + "–" + max + " 的整数。");
            return value;
        }

        // The same plan drives the preview and exported bytes.
        internal List<Edit> Plan(IDictionary<string, string> input)
        {
            if (Quick != null) return Quick.Plan(input);
            var edits = new List<Edit>();
            Action<Property, int[], string> add = (field, next, label) => {
                if (!field.Values.SequenceEqual(next)) edits.Add(new Edit(field, next, label));
            };
            if (Xiaomi)
            {
                var old = Currents;
                int[] values = old.Select((v, i) => Number(input, "档位 " + (i + 1), 1, old[0]) ?? v).ToArray();
                Binary.Require(values.Skip(1).Select((v, i) => v < values[i]).All(v => v), "各档电流必须逐档递减。");
                foreach (var table in Levels)
                    add(table.Value, values.Select(v => v * 1000).ToArray(), "#" + table.Key + "  " + Id);
            }
            else
            {
                int? normal = Number(input, "有线电流", 1, 30000), hot = Number(input, "高温电流", 1, 30000);
                int start = Number(input, "高温起点", 30, 50) ?? 45;
                Binary.Require(!hot.HasValue || Thresholds.Contains(start),
                    "高温起点可选 " + String.Join("、", Thresholds) + " °C。");
                Binary.Require(!hot.HasValue || !normal.HasValue || hot <= normal, "高温电流不能高于常温。");
                foreach (var battery in Batteries)
                {
                    string label = "#" + battery.Entry + "  " + battery.Variant;
                    foreach (var field in battery.Wired)
                    {
                        int[] next = field.Values.Select((v, i) => {
                            int col = i % (battery.Temperatures.Length + 1);
                            bool high = col > 0 && battery.Temperatures[col - 1] >= start * 10;
                            int? cap = high ? hot ?? normal : normal;
                            return Math.Min(v, cap ?? v);
                        }).ToArray();
                        add(field, next, label);
                    }
                    foreach (var pair in battery.Protocols)
                    {
                        int? cap = Number(input, pair.Key, 1, 30000);
                        if (cap.HasValue) add(pair.Value, new[] { Math.Min(cap.Value, pair.Value.Values[0]) }, label + "  " + pair.Key);
                    }
                }
            }
            Binary.Require(edits.Count > 0, "没有可应用的变化，请调整目标值。");
            return edits;
        }
    }

    internal sealed class Edit
    {
        internal readonly Property Field;
        internal readonly int[] Values;
        internal readonly string Label, Before, After;
        internal readonly string Unit;
        internal readonly int Count;

        internal Edit(Property field, int[] next, string label, string suffix = "mA")
        {
            Field = field;
            Unit = suffix;
            Values = next;
            var changes = Enumerable.Range(0, next.Length).Where(i => field.Values[i] != next[i]).ToArray();
            Count = changes.Length;
            int unit = field.Name == DeviceTree.Mitigation ? 1000 : 1;
            string kind = field.Name == DeviceTree.Screen ? "亮屏" : field.Name == DeviceTree.Low ?
                "低压" : field.Name == DeviceTree.High ? "高压" : field.Name == DeviceTree.Mitigation ? "热限流" : "";
            Label = label + (kind == "" ? "" : "  " + kind);
            Before = String.Join(" / ", changes.Select(i => field.Values[i] / unit).Distinct());
            After = String.Join(" / ", changes.Select(i => next[i] / unit).Distinct());
        }
    }

    internal sealed class DtboImage
    {
        internal readonly string Sha;
        internal readonly int Payload, EntryCount, FileSize;
        internal readonly IntegrityInfo Integrity;
        internal readonly List<Profile> Profiles = new List<Profile>();
        internal bool Bare { get { return Profiles.First().Quick != null && FileSize == Payload; } }
        internal bool PayloadOnly { get { return !Bare && (!Integrity.FullImage || (!Profiles.First().Xiaomi && Profiles.First().Quick == null)); } }
        internal bool AnalysisOnly { get { return Bare || (!PayloadOnly && (!Integrity.ExactSize || Integrity.Kind == Offline.Integrity.Mismatch)); } }
        internal string Extension { get { return PayloadOnly ? ".bin" : ".img"; } }

        internal DtboImage(byte[] data)
        {
            var tree = new DeviceTree(data);
            EntryCount = tree.Entries.Count;
            Payload = tree.Size;
            FileSize = data.Length;
            Integrity = IntegrityInfo.Inspect(data, tree.Size);
            var profiles = new Dictionary<string, Profile>();
            if (EntryCount == 1 && Binary.Word(data, 16)==1)
            {
                var quick = McaCharge.Identify(tree.Entries[0]);
                if (quick != null)
                {
                    Profiles.Add(new Profile { Id = quick.Id, Name = quick.DeviceName, Quick = quick });
                    Sha = Binary.Sha256(data);
                    return;
                }
            }
            string[] ids = { "nuwa", "odin", "25815", "24600", "24671", "24670" };
            foreach (var entry in tree.Entries)
            {
                var names = entry.Model.Split(' ');
                var mi = ids.Take(2).Where(v => names.Contains(v, StringComparer.OrdinalIgnoreCase)).ToArray();
                var field = entry.Find("", "oplus,project-id");
                var project = field == null || field.Values.Length != 1 ? "" : field.Values[0].ToString(CultureInfo.InvariantCulture);
                bool gt = ids.Skip(3).Contains(project);
                bool ace = entry.Fields.Any(f => f.Path.EndsWith("/__overlay__/oplus_devinfo/main-sub", StringComparison.Ordinal)
                    && f.Name == "match-projects" && f.Values.Length == 1 && f.Values[0] == 25815);
                int matches = mi.Length + (gt ? 1 : 0) + (ace ? 1 : 0);
                if (matches == 0) continue;
                Binary.Require(matches == 1, "设备树包含冲突的机型标记。");
                string id = gt ? project : ace ? "25815" : mi[0];
                Profile p;
                if (!profiles.TryGetValue(id, out p))
                {
                    string name = gt ? "真我 GT7 Pro" : ace ? "一加 Ace 6 至尊版" : id == "nuwa" ? "小米 13 Pro" : "小米 MIX 4";
                    profiles.Add(id, p = new Profile { Id = id, Name = name });
                }
                if (mi.Length != 0) p.AddXiaomi(entry);
                else p.Batteries.AddRange(BatteryTable.Parse(entry));
            }
            Profiles.AddRange(ids.Where(profiles.ContainsKey).Select(id => profiles[id]));
            Binary.Require(Profiles.Count != 0, "未识别到支持的充电策略，源镜像未改动。");
            Binary.Require(Profiles.Select(p => p.Xiaomi).Distinct().Count() == 1, "设备树包含冲突的平台标记。");
            Sha = Binary.Sha256(data);
        }

        internal byte[] Generate(byte[] source, Profile profile, IDictionary<string, string> input)
        {
            Binary.Require(Profiles.Contains(profile) && source.Length == FileSize && Binary.Sha256(source) == Sha,
                "源文件已变化，请重新导入。");
            var output = new byte[PayloadOnly ? Payload : FileSize];
            Buffer.BlockCopy(source, 0, output, 0, output.Length);
            foreach (var edit in profile.Plan(input))
            {
                if (edit.Field.TextCells != null) { McaCharge.WriteText(output,edit); continue; }
                for (int i = 0; i < edit.Values.Length; i++)
                {
                    int at = edit.Field.Offset + 4 * i;
                    Binary.Require(Binary.Word(output, at) == edit.Field.Values[i], "原始属性不匹配。");
                    Binary.SetWord(output, at, edit.Values[i]);
                }
            }
            if (!PayloadOnly && !Bare)
            {
                Integrity.Update(output);
                Binary.Require(IntegrityInfo.Inspect(output, Payload).Kind == Offline.Integrity.Hash, "输出 AVB 摘要校验失败。");
            }
            if (profile.Quick!=null)
                Binary.Require(new DtboImage(output).Profiles.Single().Id==profile.Id, "输出机型复核失败。");
            return output;
        }

        internal string Export(string source, string target, Profile profile, IDictionary<string, string> input)
        {
            string path = Path.GetFullPath(target);
            Binary.Require(!String.Equals(Path.GetFullPath(source), path, StringComparison.OrdinalIgnoreCase) && !File.Exists(path),
                "请另存为新文件，不允许覆盖已有文件。");
            Binary.Require(String.Equals(Path.GetExtension(path), Extension, StringComparison.OrdinalIgnoreCase) &&
                Path.GetFileName(path).IndexOf(':') < 0, "请另存为 " + Extension + " 文件。");
            byte[] output = Generate(Binary.ReadFile(source), profile, input);
            string sha = Binary.Sha256(output);
            string temp = Path.Combine(Path.GetDirectoryName(path), ".chargetune-" + Guid.NewGuid().ToString("N") + ".tmp");
            bool created = false;
            try
            {
                using (var stream = new FileStream(temp, FileMode.CreateNew, FileAccess.ReadWrite, FileShare.None))
                {
                    created = true;
                    stream.Write(output, 0, output.Length);
                    stream.Flush(true);
                    stream.Position = 0;
                    using (var hash = System.Security.Cryptography.SHA256.Create())
                        Binary.Require(BitConverter.ToString(hash.ComputeHash(stream)).Replace("-", "").ToLowerInvariant() == sha,
                            "输出文件未通过读回校验。");
                }
                File.Move(temp, path); // Does not replace an existing destination.
                created = false;
                return sha;
            }
            finally { if (created) File.Delete(temp); }
        }
    }
}
