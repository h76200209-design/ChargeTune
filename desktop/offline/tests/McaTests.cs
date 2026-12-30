using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using ChargeTune.Offline;

internal static class McaTests
{
    static void Check(bool ok,string message)
    {
        if (!ok) throw new Exception("Failed: "+message);
    }
    static void Reject(Action run)
    {
        try { run(); }
        catch (InvalidDataException) { return; }
        throw new Exception("Unexpected acceptance");
    }
    static byte[] Corrupt(byte[] bytes,string target)
    {
        var data=(byte[])bytes.Clone();
        int index=Encoding.ASCII.GetString(data).IndexOf(target,StringComparison.Ordinal);
        Check(index>=0,target);
        data[index]=(byte)'X';
        return data;
    }
    static void Main(string[] args)
    {
        try { Run(args); }
        catch(Exception e) { Console.WriteLine(e.Message); Console.WriteLine(e.StackTrace); Environment.ExitCode=1; }
    }
    static void Run(string[] args)
    {
        string samples=args[0], original=args[1];
        string reference=Path.Combine(samples,"HyperOS3最终版2.0不带去温控.img");
        var paths=new[]{
            reference,Path.Combine(samples,"HyperOS3最终版2.0不带去温控_降10W.img"),
            Environment.GetEnvironmentVariable("CHARGETUNE_K90_STOCK") ?? Path.Combine(original,"supplied-original.img"),
            Environment.GetEnvironmentVariable("CHARGETUNE_K90_4070") ?? Path.Combine(original,"dtbo.img"),
            Path.Combine(original,"k90ultra dtbo_a.img"),
            "build/probe/k90ultra/warsaw_OS3.0.306.0.WHPCNXM_dtbo.img",
            "build/probe/k90ultra/os4/warsaw_OS4.0.8.0.XHPCNXM_dtbo.img",
            Path.Combine(original,"K90_HyperOS4_60W_PPS_7100mAh_profile_candidate.img")
        };
        int tests=0;
        foreach(string path in paths)
        {
            if(!File.Exists(path)) {Console.WriteLine("SKIP "+path); continue;}
            Console.WriteLine(Path.GetFileName(path));
            var source=Binary.ReadFile(path);
            var image=new DtboImage(source);
            var profile=image.Profiles.Single();
            bool ultra=path.Contains("k90ultra") || path.Contains("warsaw");
            Check(profile.Id==(ultra?"warsaw":"annibale"),"identity");
            Check(image.Bare || image.Integrity.Kind==Integrity.Hash,"source hash");
            var q=profile.Quick;
            Check(q.Shared==path.Contains("warsaw_OS4"), "shared image");
            Console.WriteLine("  {0} {1} {2} W, {3} tables, {4}",q.DeviceName,q.Pack,q.MaxPower,q.Tables.Count,image.Integrity.Kind);
            if(path==reference)
            {
                var edits=q.ReduceTen();
                var result=image.Generate(source,profile,edits);
                var expected=Binary.ReadFile(paths[1]);
                Check(result.SequenceEqual(expected),"90 W exact bytes "+Binary.Sha256(result));
                Reject(()=>new DtboImage(Corrupt(source,"P11_7100")));
                Reject(()=>new DtboImage(Corrupt(source,"mca,quick_charger")));
                Reject(()=>new DtboImage(Corrupt(source,"Annibale")));
                var dest=Path.Combine("build","offlinetest",Guid.NewGuid().ToString("N")+".img");
                try
                {
                    Check(image.Export(path,dest,profile,edits)==Binary.Sha256(expected),"export");
                    Reject(()=>image.Export(path,dest,profile,edits));
                }
                finally { if(File.Exists(dest)) File.Delete(dest); }
                Console.WriteLine("  PASS exact 10 W reference, verified export, no overwrite");
            }
            var fields=new Dictionary<string,string>{{"常温功率","50"},{"高温功率","30"},{"降功率起点","45"},{"第三方 PPS","7500"}};
            var plan=profile.Plan(fields);
            var generated=image.Generate(source,profile,fields);
            var checkedImage=new DtboImage(generated);
            var edited=checkedImage.Profiles.Single().Quick;
            Check(checkedImage.Integrity.Kind==image.Integrity.Kind && generated.Length==source.Length,"output layout");
            Check(edited.MaxPps==7500,"PPS current");
            Check(edited.Tables.Count==q.Tables.Count,"table count");
            for(int n=0;n<q.Tables.Count;n++)
            {
                var table=q.Tables[n];
                for(int i=0;i<table.Rows.Count;i++)
                {
                    var before=table.Rows[i];
                    var after=edited.Tables[n].Rows[i];
                    Check(before.Low==after.Low && before.High==after.High && before.Mv==after.Mv, "thresholds and voltages");
                    int expected=Math.Min(before.Ma,Math.Min(17600,(before.High>45 && table.Field.Name!="temp_para"?40000000:60000000)/before.Mv));
                    Check(after.Ma==expected,"temperature and power");
                }
            }
            // Restore changed property spans in memory to compare the entire
            // remaining payload, including thermal, voltage, and override nodes.
            foreach(var change in plan)
            {
                var f=change.Field;
                int pos=f.Offset-8;
                Buffer.BlockCopy(source,pos,generated,pos,8+((f.Raw.Length+3)&~3));
            }
            Check(generated.Take(image.Payload).SequenceEqual(source.Take(image.Payload)),"isolated properties");
            Check(Binary.Sha256(source)==image.Sha,"input unchanged");
            var lowTarget = new Dictionary<string,string>{{"快充电流","2800"}};
            var lowOutput = image.Generate(source,profile,lowTarget);
            foreach(var edit in profile.Plan(lowTarget))
            {
                var prop=edit.Field;
                if(prop.TextCells==null || !(prop.Name.StartsWith("ffc_para_") || prop.Name.StartsWith("normal_para_"))) continue;
                int length=(int)Binary.Word(lowOutput,prop.Offset-8);
                string originalTail=Encoding.ASCII.GetString(prop.Raw).TrimEnd('\0').Split('\0').Last();
                string newTail=Encoding.ASCII.GetString(lowOutput,prop.Offset,length).TrimEnd('\0').Split('\0').Last();
                Check(originalTail==newTail,"last curve current changed");
            }
            Reject(()=>profile.Plan(new Dictionary<string,string>{{"常温功率","71"}}));
            Reject(()=>profile.Plan(new Dictionary<string,string>{{"高温功率","51"},{"常温功率","50"}}));
            Reject(()=>profile.Plan(new Dictionary<string,string>{{"降功率起点","45"}}));
            Reject(()=>profile.Plan(new Dictionary<string,string>{{"降功率起点","29"},{"高温功率","20"}}));
            Reject(()=>profile.Plan(new Dictionary<string,string>{{"快充电流","30000"}}));
            tests++;
        }
        Check(tests>0,"no MCA fixtures available");
        Console.WriteLine("PASS "+tests+" MCA fixtures, power, temperatures, PPS, bounds, integrity and isolation");
    }
}
