using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;

namespace ChargeTune.Offline
{
    // Xiaomi MCA stores numeric DC limits as both big-endian cells and
    // NUL-separated decimal tables. The model name alone is not an identity.
    internal sealed class McaCharge
    {
        const string Jeita = "mca_buckchg_jeita", Fast = "mca_strategy_quick_charge",
            Global = "mca_quick_charge_batt_para_gbl", Pd = "mca_protocol_pd_class";
        static readonly string[] Nodes = { Jeita, Jeita+"_gbl_para", Jeita+"_second_para", Fast, Global, Pd };
        static readonly HashSet<string> Keys = new HashSet<string> {
            "compatible","batt_para","temp_para","jeita_para","jeita_para_ffc",
            "batt_para_atl","batt_para_lwn","batt_para_cos","support-third-pps-power",
            "div_single_curr","div_max_curr","non_mi_pps_max_curr","max_power",
            "gl_third_pps_ibus_max","gl_third_pps_ibat_limit"
        };
        static readonly Regex Curve = new Regex(@"\A(?:volt_para[1-3]|(?:normal|ffc)_para_(?:atl|lwn|cos)_[0-9]+_[0-9]+)\z");

        internal static bool Retain(string node, string name)
        {
            if (node=="") return name=="xiaomi,miboard-id";
            if (node=="__symbols__") return Nodes.Contains(name);
            if (node=="strategy-fg")
                return name=="model-name" || name=="charge-full-design" || name=="adapt_power" || name=="compatible";
            if (node=="strategy_fg_override") return name=="model-name";
            if (!node.StartsWith("mca_", StringComparison.Ordinal) || !Nodes.Contains(node)) return false;
            return Keys.Contains(name) || Curve.IsMatch(name);
        }

        internal sealed class Row
        {
            internal int Low, High, Mv, Ma;
            internal readonly List<Property> Curves = new List<Property>();
        }
        internal sealed class Table
        {
            internal Property Field;
            internal string Title;
            internal readonly List<Row> Rows = new List<Row>();
        }

        readonly Overlay tree;
        readonly List<Property> power = new List<Property>(), current = new List<Property>();
        readonly Property third, ibus, ibat;
        internal readonly List<Table> Tables = new List<Table>();
        internal readonly string Id, DeviceName, Pack;
        internal readonly bool Shared, Pps;
        internal int Entry { get { return tree.Number; } }
        internal int MaxPower { get { return power.Min(f => f.Values[0]/Scale(f)); } }
        internal int MaxCurrent { get { return Tables.First(t=>t.Field.Name=="batt_para_atl").Field.Values.Max(); } }
        internal int MaxPps { get { return third.Values.Max(); } }
        internal int MaxInput { get { return ibus==null ? 0 : ibus.Values[0]; } }
        internal int MaxBattery { get { return ibat==null ? 0 : ibat.Values[0]; } }
        internal int HotEnd { get { return Math.Min(52, Tables.Where(t=>t.Field.Name!="temp_para").Min(t=>t.Rows.Last(r=>r.Ma>0).High)-1); } }

        internal static McaCharge Identify(Overlay tree)
        {
            var names = tree.Model.Split(' ');
            bool annibale = names.Contains("annibale",StringComparer.OrdinalIgnoreCase);
            bool warsaw = names.Contains("warsaw",StringComparer.OrdinalIgnoreCase);
            if (!annibale && !warsaw) return null;
            Binary.Require(annibale!=warsaw && names.Contains("SM8750"), "MCA 平台标记与已验证机型不符。");
            return new McaCharge(tree,warsaw);
        }

        static int Scale(Property f) { return f.Path.EndsWith("/"+Fast,StringComparison.Ordinal) ? 1000 : 1; }

        Property Require(string path, string name)
        {
            var f=tree.Find(path,name);
            Binary.Require(f!=null && f.Raw!=null,"缺少机型配置中的 "+name+"。");
            return f;
        }

        static string[] Parts(Property f)
        {
            Binary.Require(f.Raw.Length>1 && f.Raw.Last()==0 && f.Raw.All(b=>b==0 || b>=32 && b<127),
                f.Name+" 不是有效的字符串表。");
            return Encoding.ASCII.GetString(f.Raw,0,f.Raw.Length-1).Split('\0');
        }

        string Route(string node)
        {
            var parts = Parts(Require("/__symbols__",node));
            Binary.Require(parts.Length==1 && Regex.IsMatch(parts[0],@"\A/fragment@[0-9]+/__overlay__/"+node+@"\z"),
                node+" 节点绑定与参考配置不一致。");
            return parts[0];
        }

        void Match(string path, string name, string expected)
        {
            Binary.Require(Parts(Require(path,name)).SequenceEqual(new[] {expected}),"设备树 "+name+" 与该机型不符。");
        }

        Property Words(string path, string name, int count, int max)
        {
            var f=Require(path,name);
            Binary.Require(f.Raw.Length==count*4, name+" 长度异常。");
            f.Values=Enumerable.Range(0,count).Select(i=>Binary.Word(f.Raw,i*4)).ToArray();
            Binary.Require(f.Values.All(v=>v>0 && v<=max),name+" 数值超出范围。");
            return f;
        }

        McaCharge(Overlay entry, bool ultra)
        {
            tree=entry;
            Id=ultra?"warsaw":"annibale";
            DeviceName=ultra?"REDMI K90 Ultra":"REDMI K90";
            Pack=ultra?"P12X_8550mah_100w":"P11_7100mah_100w";
            var board=Require("","xiaomi,miboard-id").Raw;
            Binary.Require(board.Length==8 && Binary.Word(board,0)==(ultra?12:11) && Binary.Word(board,4)==0,
                "MCA 主板标识与所选机型不符。");
            string fast=Route(Fast), prefix=fast.Substring(0,fast.Length-Fast.Length);
            string fg=prefix+"strategy-fg", jeita=Route(Jeita), secondary=Route(Jeita+(ultra?"_second_para":"_gbl_para"));
            string pd=Route(Pd), global=Route(Global);
            Binary.Require(new[] {jeita,secondary,pd,global}.All(p=>p.StartsWith(prefix,StringComparison.Ordinal)),
                "MCA 节点属于不同的硬件配置。");
            Match(fg,"model-name",Pack);
            Match(fg,"compatible","xiaomi,strategy_fg");
            Match(jeita,"compatible","mca,buckchg_jeita");
            Match(fast,"compatible","mca,quick_charger");
            Match(pd,"compatible","mca,protocol_pd");
            Binary.Require(Words(fg,"charge-full-design",1,30000).Values[0]==(ultra?8550:7100),
                "设计容量与已验证的硬件配置不符。");
            Shared=tree.Find(fg+"/strategy_fg_override","model-name")!=null;
            power.Add(Words(fast,"max_power",1,300000));
            power.Add(Words(pd,"max_power",1,300));
            power.Add(Words(fg,"adapt_power",1,300));
            current.Add(Words(fast,"div_single_curr",3,30000));
            current.Add(Words(fast,"div_max_curr",3,30000));
            third=Words(fast,"non_mi_pps_max_curr",3,30000);
            Pps=tree.Find(fast,"support-third-pps-power")!=null;
            if (tree.Find(fast,"gl_third_pps_ibus_max")!=null) ibus=Words(fast,"gl_third_pps_ibus_max",1,30000);
            if (tree.Find(fast,"gl_third_pps_ibat_limit")!=null) ibat=Words(fast,"gl_third_pps_ibat_limit",1,30000);

            var map=Parts(Require(fast,"batt_para"));
            bool custom = !ultra && map.SequenceEqual(new[]{"0","atl","temp_para","0","lwn","temp_para"});
            Binary.Require(custom || map.SequenceEqual(new[]{"0","atl","batt_para_atl","0",
                ultra?"coslight":"lwn",ultra?"batt_para_cos":"batt_para_lwn"}),"快充电芯映射未经验证。");
            if (custom) AddTable(fast,"temp_para","当前快充映射",11);
            AddTable(fast,"batt_para_atl","ATL 快充",11);
            AddTable(fast,ultra?"batt_para_cos":"batt_para_lwn",ultra?"COS 快充":"LWN 快充",11);
            if (!ultra) AddTable(global,"batt_para_lwn","全球版 LWN",11);
            AddTable(jeita,"jeita_para","主电芯 JEITA",8);
            AddTable(jeita,"jeita_para_ffc","主电芯 FFC",8);
            AddTable(secondary,"jeita_para","第二组 JEITA",8);
            AddTable(secondary,"jeita_para_ffc","第二组 FFC",8);
            Binary.Require(HotEnd>=30 && MaxPower>0,"缺少可用的限流区间。");
        }

        static int Value(string text, int low, int high)
        {
            int value;
            Binary.Require(Int32.TryParse(text,NumberStyles.AllowLeadingSign,CultureInfo.InvariantCulture,out value) &&
                value>=low && value<=high, "MCA 温区、曲线或电流值无效。");
            return value;
        }

        void AddTable(string path,string name,string title,int width)
        {
            var f=Require(path,name);
            var s=Parts(f);
            Binary.Require(s.Length%width==0 && s.Length>=width*2 && s.Length<=width*64,name+" 温区表结构不符。");
            var table=new Table{Field=f,Title=title};
            for(int i=0;i<s.Length;i+=width)
            {
                var row=new Row { Low=Value(s[i],-65535,65535), High=Value(s[i+1],-65535,65535),
                    Ma=Value(s[i+4],0,30000), Mv=Value(s[i+5],3000,4700) };
                if(width==11) row.Mv=Math.Max(row.Mv,Value(s[i+6],3000,4700));
                Binary.Require(row.Low<row.High && (i==0 || row.Low==table.Rows.Last().High),name+" 温区不连续。");
                if(width==11 && name!="temp_para" && row.Ma>0)
                    for(int j=7;j<=8;j++)
                    {
                        var key=s[i+j];
                        if(key=="null") continue;
                        Binary.Require(Curve.IsMatch(key),"不支持的快充曲线 "+key);
                        var curve=Require(path,key);
                        if(curve.TextCells==null)
                        {
                            var items=Parts(curve);
                            Binary.Require(items.Length%3==0 && items.Length<=192,"快充电压曲线结构不符。");
                            // Match the phone editor. Keep the final termination current and
                            // every voltage transition intact even for very small targets.
                            curve.TextCells=Enumerable.Range(0,items.Length-1).Where(n=>n%3!=0).ToArray();
                            Value(items[items.Length-1],0,30000);
                            curve.Values=curve.TextCells.Select(n=>Value(items[n],0,30000)).ToArray();
                            for(int n=0;n<items.Length;n+=3) Value(items[n],2500,65535);
                        }
                        row.Curves.Add(curve);
                    }
                table.Rows.Add(row);
            }
            Binary.Require(table.Rows.Any(r=>r.Ma>0) && table.Rows.Last().Ma==0,name+" 无有效的限流或停充区。");
            f.Values=table.Rows.Select(r=>r.Ma).ToArray();
            f.TextCells=Enumerable.Range(0,f.Values.Length).Select(i=>width*i+4).ToArray();
            Tables.Add(table);
        }

        internal Dictionary<string,string> ReduceTen()
        {
            // Sample-derived, not a general conversion from input watts to battery current.
            var values=new Dictionary<string,string> {
                {"协议功率","90"}, {"快充电流","15400"}
            };
            if (MaxInput>0) values.Add("PPS 输入",Math.Min(MaxInput,4500).ToString());
            if (MaxBattery>0) values.Add("PPS 电池",Math.Min(MaxBattery,17600).ToString());
            return values;
        }

        internal int HotStart(int target)
        {
            return Tables.Where(t=>t.Field.Name!="temp_para")
                .SelectMany(t=>t.Rows).Where(r=>r.Ma>0 && r.High>target).Min(r=>r.Low);
        }

        internal List<Edit> Plan(IDictionary<string,string> input)
        {
            int? normal=Profile.Number(input,"常温功率",1,70)+10;
            int? hot=Profile.Number(input,"高温功率",1,70)+10;
            int? start=Profile.Number(input,"降功率起点",30,HotEnd);
            int? protocol=Profile.Number(input,"协议功率",1,MaxPower);
            int? limit=Profile.Number(input,"快充电流",1,MaxCurrent);
            int? pps=Profile.Number(input,"第三方 PPS",1,MaxPps);
            int? bus=Profile.Number(input,"PPS 输入",1,MaxInput);
            int? batt=Profile.Number(input,"PPS 电池",1,MaxBattery);
            Binary.Require(!start.HasValue || hot.HasValue,"设置降功率起点时，请同时填写高温功率。");
            Binary.Require(!(hot>normal),"高温功率不能超过常温功率。");
            var edits=new List<Edit>();
            Action<Property,int[],string,string> add=(f,values,title,unit)=>{
                if(!values.SequenceEqual(f.Values)) edits.Add(new Edit(f,values,title,unit));
            };
            Action<Property,int?,string> cap=(f,maximum,title)=>{
                if(maximum.HasValue && f!=null) add(f,f.Values.Select(v=>Math.Min(v,maximum.Value)).ToArray(),title,"mA");
            };
            if(protocol.HasValue)
                foreach(var prop in power)
                    add(prop,new[]{protocol.Value*Scale(prop)},prop.Name=="adapt_power"?"适配功率":
                        Scale(prop)==1000?"快充协议":"PD 协议",Scale(prop)==1000?"mW":"W");
            foreach(var prop in current) cap(prop,limit,prop.Name=="div_single_curr"?"单路快充":"快充总限流");
            cap(third,Math.Min(pps??Int32.MaxValue,limit??Int32.MaxValue),"第三方 PPS");
            cap(ibus,bus,"PPS 输入");
            cap(ibat,batt,"PPS 电池");

            var curves=new Dictionary<Property,int>();
            var changedCurves=new HashSet<Property>();
            foreach(var table in Tables)
            {
                var next=new List<int>();
                foreach(var row in table.Rows)
                {
                    int target=Math.Min(row.Ma,limit??Int32.MaxValue);
                    if(normal.HasValue) target=Math.Min(target,Math.Min(17600,normal.Value*1000000/row.Mv));
                    // Keep original temperature boundaries, stop bands and all voltages.
                    if(hot.HasValue && row.High>(start??Math.Min(45,HotEnd)) && table.Field.Name!="temp_para")
                        target=Math.Min(target,Math.Min(17600,hot.Value*1000000/row.Mv));
                    next.Add(target);
                    foreach(var curve in row.Curves)
                    {
                        int previous;
                        curves.TryGetValue(curve,out previous);
                        curves[curve]=Math.Max(target,previous);
                        if(target!=row.Ma) changedCurves.Add(curve);
                    }
                }
                add(table.Field,next.ToArray(),table.Title,"mA");
            }
            if (normal.HasValue || hot.HasValue || limit.HasValue)
                foreach(var c in curves.Where(pair=>changedCurves.Contains(pair.Key)))
                    cap(c.Key,c.Value,(c.Key.Path.EndsWith("/"+Global,StringComparison.Ordinal)?"全球版  ":"")+c.Key.Name);
            Binary.Require(edits.Count>0,"没有低于当前上限的目标。");
            return edits;
        }

        // Numeric strings can shrink when a lower limit has fewer digits.
        // Use FDT_NOP tokens to keep every other property's byte offset intact.
        internal static void WriteText(byte[] output,Edit edit)
        {
            var f=edit.Field;
            var text=Parts(f);
            for(int i=0;i<edit.Values.Length;i++)
            {
                int index=f.TextCells[i];
                Binary.Require(edit.Values[i]>=0 && edit.Values[i]<=f.Values[i] &&
                    Value(text[index],0,30000)==f.Values[i], "电流变化超出允许范围。");
                if(edit.Values[i]!=f.Values[i]) text[index]=edit.Values[i].ToString(CultureInfo.InvariantCulture);
            }
            var data=Encoding.ASCII.GetBytes(String.Join("\0",text)+"\0");
            int old=(f.Raw.Length+3)&~3, now=(data.Length+3)&~3;
            Binary.Require(data.Length<=f.Raw.Length && Binary.Word(output,f.Offset-8)==f.Raw.Length,"属性长度校验失败。");
            Binary.SetWord(output,f.Offset-8,data.Length);
            Array.Clear(output,f.Offset,old);
            Buffer.BlockCopy(data,0,output,f.Offset,data.Length);
            for(int at=now;at<old;at+=4) Binary.SetWord(output,f.Offset+at,4);
        }
    }
}
