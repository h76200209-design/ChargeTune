using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;

namespace ChargeTune.Offline
{
    // DeviceTree.kt counterpart. Track offsets of charge-related cells only.
    internal sealed class Property
    {
        internal string Path, Name;
        internal int Offset;
        internal int[] Values;
        internal byte[] Raw;
        internal int[] TextCells;
    }

    internal sealed class Overlay
    {
        internal int Number;
        internal string Model = "";
        internal readonly HashSet<string> Chargers = new HashSet<string>();
        internal readonly List<Property> Fields = new List<Property>();

        internal Property Find(string path, string name)
        {
            var matches = Fields.Where(f => f.Name == name && f.Path == path).ToList();
            Binary.Require(matches.Count <= 1, "条目 #" + Number + " 重复定义了 " + name);
            return matches.FirstOrDefault();
        }
    }

    internal static class Binary
    {
        internal const int MaxSize = 64 * 1024 * 1024;

        internal static void Require(bool value, string reason)
        {
            if (!value) throw new InvalidDataException(reason);
        }

        internal static int Word(byte[] bytes, int at)
        {
            return bytes[at] << 24 | bytes[at + 1] << 16 | bytes[at + 2] << 8 | bytes[at + 3];
        }

        internal static void SetWord(byte[] bytes, int at, int value)
        {
            bytes[at] = (byte)(value >> 24);
            bytes[at + 1] = (byte)(value >> 16);
            bytes[at + 2] = (byte)(value >> 8);
            bytes[at + 3] = (byte)value;
        }

        internal static string Sha256(byte[] data)
        {
            using (var sha = SHA256.Create())
                return BitConverter.ToString(sha.ComputeHash(data)).Replace("-", "").ToLowerInvariant();
        }

        internal static byte[] ReadFile(string path)
        {
            using (var stream = File.Open(path, FileMode.Open, FileAccess.Read, FileShare.Read))
            {
                Require(stream.Length >= 40 && stream.Length <= MaxSize, "请选择不超过 64 MiB 的完整 DTBO 文件。");
                var data = new byte[(int)stream.Length];
                for (int at = 0; at < data.Length; )
                {
                    int n = stream.Read(data, at, data.Length - at);
                    Require(n != 0, "文件读取不完整。");
                    at += n;
                }
                return data;
            }
        }
    }

    internal sealed class DeviceTree
    {
        internal const string Mitigation = "qcom,thermal-mitigation";
        internal const string Screen = "oplus_spec,led_on-fccmax-ma";
        internal const string Low = "oplus_spec,fccmax-ma-lv";
        internal const string High = "oplus_spec,fccmax-ma-hv";
        internal const string PD = "oplus_spec,pd-iclmax-ma";
        internal const string QC = "oplus_spec,qc-iclmax-ma";
        internal const string Protocol = "oplus,curr_max_ma";
        internal const string Temperature = "oplus_spec,batt-them-thr";
        internal const string Voltage = "oplus_spec,fv-mv";
        private static readonly HashSet<string> Keys = new HashSet<string> {
            "model", "battery_charger", "oplus,project-id", "match-projects", Mitigation,
            Screen, Low, High, PD, QC, Protocol, Temperature, Voltage
        };

        internal int Size;
        internal readonly List<Overlay> Entries = new List<Overlay>();
        private int retainedBytes;

        internal DeviceTree(byte[] data)
        {
            Binary.Require(data != null && data.Length >= 40 && data.Length <= Binary.MaxSize,
                "文件大小无效，支持最多 64 MiB。");
            Binary.Require(Binary.Word(data, 0) == unchecked((int)0xd7b7ab1e),
                "未找到 DTBO 分区表。请导入设备的独立 DTBO 镜像。");
            Size = Binary.Word(data, 4);
            int header = Binary.Word(data, 8), stride = Binary.Word(data, 12), count = Binary.Word(data, 16);
            int first = Binary.Word(data, 20), version = Binary.Word(data, 28);
            Binary.Require(Size >= 32 && Size <= data.Length && header >= 32 && header <= Size &&
                first >= header && stride >= 32 && count > 0 && count <= 1024 &&
                first + (long)stride * count <= Size && (version == 0 || version == 1),
                "DTBO 分区表损坏或版本不支持。");
            var ranges = new List<Tuple<int, int, int>>();
            int tableEnd = first + stride * count;
            for (int i = 0; i < count; i++)
            {
                int at = first + i * stride;
                int length = Binary.Word(data, at), start = Binary.Word(data, at + 4);
                Binary.Require(length >= 40 && length <= Size && start >= tableEnd && start <= Size - length,
                    "条目 #" + i + " 超出镜像范围。");
                // Several table entries can share one physical DTB, but cannot partially overlap.
                if (ranges.Any(r => r.Item1 == start && r.Item2 == length)) continue;
                Binary.Require(!ranges.Any(r => r.Item1 < start + length && start < r.Item1 + r.Item2),
                    "设备树条目存在重叠。");
                ranges.Add(Tuple.Create(start, length, i));
            }
            foreach (var r in ranges) Entries.Add(ReadOverlay(data, r.Item1, r.Item2, r.Item3));
        }

        private static string Name(byte[] data, int start, int end)
        {
            int stop = Array.IndexOf<byte>(data, 0, start, Math.Min(end - start, 1025));
            Binary.Require(stop >= start, "FDT 字符串无效。");
            return Encoding.ASCII.GetString(data, start, stop - start);
        }

        private Overlay ReadOverlay(byte[] data, int start, int length, int number)
        {
            var overlay = new Overlay { Number = number };
            int size = Binary.Word(data, start + 4), nodes = Binary.Word(data, start + 8);
            int strings = Binary.Word(data, start + 12), namesLength = Binary.Word(data, start + 32);
            int nodesLength = Binary.Word(data, start + 36);
            string error = "条目 #" + number + " 的 FDT 结构不完整或格式不受支持。";
            Binary.Require(Binary.Word(data, start) == unchecked((int)0xd00dfeed) &&
                size >= 40 && size <= length && Binary.Word(data, start + 20) >= 17 &&
                nodesLength >= 12 && nodesLength <= size && nodes >= 40 && nodes <= size - nodesLength &&
                nodes % 4 == 0 && namesLength > 0 && namesLength <= size &&
                strings >= nodes + nodesLength && strings <= size - namesLength, error);
            var stack = new List<string>();
            var names = new Dictionary<int, string>();
            int pos = start + nodes, end = pos + nodesLength;
            bool sawRoot = false;
            while (pos <= end - 4)
            {
                int token = Binary.Word(data, pos);
                pos += 4;
                switch (token)
                {
                    case 1:
                        string node = Name(data, pos, end);
                        Binary.Require(stack.Count < 64 && (stack.Count == 0 ?
                            !sawRoot && node.Length == 0 : node.Length > 0 && node.IndexOf('/') < 0), error);
                        stack.Add(node);
                        sawRoot = true;
                        pos += (node.Length + 4) & ~3; // Padding is relative to the FDT.
                        break;
                    case 2:
                        Binary.Require(stack.Count > 0, error);
                        stack.RemoveAt(stack.Count - 1);
                        break;
                    case 3:
                        Binary.Require(stack.Count != 0 && pos <= end - 8, error);
                        int bytes = Binary.Word(data, pos), key = Binary.Word(data, pos + 4);
                        pos += 8;
                        Binary.Require(key >= 0 && key < namesLength && bytes >= 0 && bytes <= end - pos, error);
                        string name;
                        if (!names.TryGetValue(key, out name))
                        {
                            Binary.Require(names.Count < 32768, error);
                            name = Name(data, start + strings + key, start + strings + namesLength);
                            names.Add(key, name);
                        }
                        bool mca = McaCharge.Retain(stack[stack.Count - 1], name);
                        if ((Keys.Contains(name) || mca) && (stack.Count < 2 || stack[1] != "__local_fixups__"))
                        {
                            string path = String.Join("/", stack);
                            retainedBytes += path.Length + Math.Min(bytes, 8192);
                            Binary.Require(retainedBytes <= 8 * 1024 * 1024, "设备树充电属性数量异常。");
                            if (mca)
                            {
                                Binary.Require(bytes <= 8192 && overlay.Fields.Count < 1024, error);
                                var copy = new byte[bytes];
                                Buffer.BlockCopy(data, pos, copy, 0, bytes);
                                overlay.Fields.Add(new Property { Name = name, Path = path, Offset = pos, Raw = copy });
                            }
                            else if (name == "model")
                            {
                                if (path == "" && bytes > 0 && bytes <= 512)
                                    overlay.Model = Encoding.UTF8.GetString(data, pos, bytes).TrimEnd('\0');
                            }
                            else if (name == "battery_charger")
                            {
                                if (path == "/__fixups__" && bytes > 0 && bytes <= 8192)
                                {
                                    const string suffix = ":target:0";
                                    foreach (string target in Encoding.ASCII.GetString(data, pos, bytes).Split('\0'))
                                        if (target.EndsWith(suffix, StringComparison.Ordinal))
                                            overlay.Chargers.Add(target.Substring(0, target.Length - suffix.Length) + "/__overlay__");
                                }
                            }
                            else if (bytes >= 4 && bytes <= 1024 && bytes % 4 == 0)
                            {
                                Binary.Require(overlay.Fields.Count < 1024, error);
                                int[] values = new int[bytes / 4];
                                for (int i = 0; i < values.Length; i++) values[i] = Binary.Word(data, pos + 4 * i);
                                overlay.Fields.Add(new Property { Name = name, Path = path, Offset = pos, Values = values });
                            }
                        }
                        pos += (bytes + 3) & ~3;
                        break;
                    case 4: break;
                    case 9:
                        Binary.Require(sawRoot && stack.Count == 0, error);
                        return overlay;
                    default: throw new InvalidDataException(error);
                }
            }
            throw new InvalidDataException(error);
        }
    }

    internal enum Integrity { Unknown, Mtk, Signed, Hash, Mismatch }

    // Recalculate a salted AVB digest only for a known, unsigned hash descriptor.
    internal sealed class IntegrityInfo
    {
        internal Integrity Kind;
        private int size, hashOffset;
        private byte[] salt;
        internal bool ExactSize;
        internal bool FullImage { get { return Kind == Integrity.Hash || Kind == Integrity.Mismatch; } }

        private static int Length(byte[] data, int at)
        {
            int value = Binary.Word(data, at + 4);
            Binary.Require(Binary.Word(data, at) == 0 && value >= 0 && value <= data.Length, "AVB 偏移超出范围。");
            return value;
        }

        private byte[] Digest(byte[] data)
        {
            using (var sha = SHA256.Create())
            {
                sha.TransformBlock(salt, 0, salt.Length, null, 0);
                sha.TransformBlock(data, 0, size, null, 0);
                sha.TransformFinalBlock(new byte[0], 0, 0);
                return sha.Hash;
            }
        }

        internal void Update(byte[] data)
        {
            Binary.Require(FullImage, "签名镜像不能原位重签。");
            Digest(data).CopyTo(data, hashOffset);
        }

        internal static IntegrityInfo Inspect(byte[] data, int payload)
        {
            var unknown = new IntegrityInfo();
            int end = data.Length;
            while (end > payload && data[end - 1] == 0) end--;
            if (end == payload) return unknown;
            int footer = -1;
            foreach (int offset in new[] { data.Length - 64, ((end + 4095) & ~4095) - 64 })
                if (offset >= payload && offset <= data.Length - 64 && Binary.Word(data, offset) == 0x41564266)
                {
                    footer = offset;
                    break;
                }
            if (footer < 0)
            {
                int cert = (payload + 3) & ~3;
                if (cert <= data.Length - 14 && Binary.Word(data, cert) == unchecked((int)0x88168858) &&
                    Encoding.ASCII.GetString(data, cert + 8, 5) == "cert1") return new IntegrityInfo { Kind = Integrity.Mtk };
                return unknown;
            }
            if (Binary.Word(data, footer + 4) != 1) return unknown;
            int original = Length(data, footer + 12), vb = Length(data, footer + 20), length = Length(data, footer + 28);
            if (original < payload || vb < original || length < 256 || vb + length > footer ||
                Binary.Word(data, vb) != 0x41564230) return unknown;
            int auth = Length(data, vb + 12), aux = Length(data, vb + 20);
            if (auth + aux + 256 != length) return unknown;
            bool signed = auth != 0 || Binary.Word(data, vb + 28) != 0;
            int pos = vb + 256 + auth + Length(data, vb + 96);
            int limit = pos + Length(data, vb + 104);
            if (limit > vb + length) return unknown;
            var result = new IntegrityInfo { size = original, ExactSize = payload == original };
            while (pos < limit)
            {
                if (limit - pos < 16 || Binary.Word(data, pos) != 0) return unknown;
                int tag = Binary.Word(data, pos + 4), next = pos + 16 + Length(data, pos + 8);
                if (next > limit || (next - pos) % 8 != 0) return unknown;
                if (tag == 0)
                {
                    if (next - pos < 32 || Length(data, pos + 16) + Length(data, pos + 24) + 34 > next - pos)
                        return unknown;
                }
                else if (tag == 2)
                {
                    if (next - pos < 136 || result.hashOffset != 0 || Length(data, pos + 16) != original ||
                        Encoding.ASCII.GetString(data, pos + 24, 7) != "sha256\0" ||
                        Binary.Word(data, pos + 56) != 4 || Binary.Word(data, pos + 64) != 32 ||
                        Encoding.ASCII.GetString(data, pos + 132, 4) != "dtbo") return unknown;
                    int saltLength = Binary.Word(data, pos + 60);
                    if (saltLength < 0 || saltLength > 128 || 136 + saltLength + 32 > next - pos) return unknown;
                    result.hashOffset = pos + 136 + saltLength;
                    result.salt = new byte[saltLength];
                    Array.Copy(data, pos + 136, result.salt, 0, saltLength);
                }
                else return unknown;
                pos = next;
            }
            if (result.hashOffset == 0) return unknown;
            result.Kind = signed ? Integrity.Signed :
                result.Digest(data).Select((value, i) => value == data[result.hashOffset + i]).All(v => v)
                    ? Integrity.Hash : Integrity.Mismatch;
            return result;
        }
    }
}
