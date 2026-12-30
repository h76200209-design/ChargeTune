using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using ChargeTune.Offline;
using Binary = ChargeTune.Offline.Binary;

internal static class EngineTests
{
    static void Check(bool ok, string what)
    {
        if (!ok) throw new Exception("FAILED " + what);
    }
    static void Reject(Action attempt)
    {
        try { attempt(); }
        catch (InvalidDataException) { return; }
        throw new Exception("Invalid input accepted");
    }
    static byte[] Load(string path)
    {
        var data = Binary.ReadFile(path);
        var image = new DtboImage(data);
        Console.WriteLine("{0} {1} {2} {3}", Path.GetFileName(path), image.Integrity.Kind, image.EntryCount, image.Sha);
        return data;
    }
    public static void Main(string[] args)
    {
        string dir = args[0];
        string original = Path.Combine(dir, "xiaomi13pro澎湃三dtbo_b.img");
        byte[] source = Load(original), expected = Load(Path.Combine(dir, "mi13pro  dtbo(实验版）.img"));
        var image = new DtboImage(source);
        var nuwa = image.Profiles.Single();
        Check(image.EntryCount == 57 && !image.PayloadOnly && !image.AnalysisOnly && nuwa.Id == "nuwa" &&
            nuwa.Entries.SequenceEqual(new[] {44,45,46}), "nuwa map");
        var edits = new Dictionary<string,string>{{"档位 2","2999"},{"档位 3","2998"},{"档位 4","2997"}};
        var generated = image.Generate(source, nuwa, edits);
        string working = Path.Combine("build", "offlinetest");
        string outPath = Path.Combine(working, Guid.NewGuid().ToString("N") + ".img");
        Check(Binary.Sha256(generated) == Binary.Sha256(expected), "nuwa exact bytes");
        Reject(() => image.Export(original, original, nuwa, edits));
        Reject(() => image.Export(original, outPath + ".bin", nuwa, edits));
        Check(image.Export(original, outPath, nuwa, edits) == Binary.Sha256(expected), "export sha");
        Reject(() => image.Export(original, outPath, nuwa, edits));
        Check(Binary.Sha256(Binary.ReadFile(outPath)) == Binary.Sha256(expected), "saved bytes");
        File.Delete(outPath);
        var next = new DtboImage(expected);
        var recovered = next.Generate(expected, next.Profiles.Single(), new Dictionary<string,string> {
            {"档位 2","1500"},{"档位 3","1000"},{"档位 4","500"}
        });
        Check(Binary.Sha256(recovered) == image.Sha && Binary.Sha256(source) == image.Sha, "nuwa undo");
        Reject(() => image.Generate(expected, nuwa, edits));
        foreach (string bad in new[] { "0","1e2","-1","3000","3001","900","","1500" })
            Reject(() => nuwa.Plan(new Dictionary<string,string>{{ "档位 2",bad }}));
        var malformed = new byte[256];
        int i = 0;
        foreach(int n in new[]{unchecked((int)0xd7b7ab1e),256,32,32,2,32,4096,0,100,96}) Binary.SetWord(malformed,4*i++,n);
        Binary.SetWord(malformed,64,100);
        Binary.SetWord(malformed,68,132);
        Reject(() => new DtboImage(malformed));
        Binary.SetWord(malformed,68,int.MaxValue);
        Reject(() => new DtboImage(malformed));
        Reject(() => new DtboImage(new byte[12]));
        Odin(Path.Combine(dir,"小米MIX4-odin-dtbo_a.img"),false);
        var reference = Path.Combine("build","probe","odin-OS1.0.2.0.UKMCNXM.img");
        if (File.Exists(reference)) Odin(reference,true);
        Oplus(Path.Combine(dir,"一加ace6至尊 201系统dtbo.img"),false);
        Oplus(Path.Combine(dir,"真我GT7 Pro 17.0.0.111 dtbo.img"),true);
        Console.WriteLine("PASS  exact generation, rollback, limits, isolation, signatures, invalid input, export");
    }
    static void Odin(string path, bool reference)
    {
        var source = Load(path);
        var image = new DtboImage(source);
        var profile = image.Profiles.Single();
        Check(profile.Id == "odin" && !image.PayloadOnly && image.AnalysisOnly != reference, "odin policy");
        Check(profile.Entries.SequenceEqual(reference ? new[]{7,21} : new[]{6,33}),"odin entries");
        var output = image.Generate(source,profile,new Dictionary<string,string>{{"档位 3","900"}});
        var updated = new DtboImage(output);
        Check(updated.Profiles.Single().Currents.SequenceEqual(new[]{3000,1500,900,500}) &&
            updated.Integrity.Kind == Integrity.Hash && updated.AnalysisOnly != reference,"odin rehash");
    }
    static void Oplus(string path, bool realme)
    {
        var source = Load(path);
        var image = new DtboImage(source);
        Check(image.PayloadOnly && image.Extension == ".bin" && image.EntryCount == (realme ? 6 : 15) &&
            image.Integrity.Kind == (realme ? Integrity.Signed : Integrity.Mtk), "signed output protection");
        Check(image.Profiles.Select(p=>p.Id).SequenceEqual(realme ? new[]{"24600","24671","24670"} : new[]{"25815"}), "project selection");
        var map = new Dictionary<string,int[]> { {"25815",new[]{14}},{"24600",new[]{0,4}},{"24671",new[]{1,5}},{"24670",new[]{2,3}} };
        foreach(var p in image.Profiles)
        {
            Check(p.Entries.SequenceEqual(map[p.Id]) && p.Batteries.Count == (realme ? 4 : 1), "project mapping");
            var edits = new Dictionary<string,string>{{"有线电流","1500"},{"高温电流","400"},{"高温起点","45"},{"PD","1200"},{"QC","1100"},{"PPS","2500"},{"UFCS","3500"}};
            var plan = p.Plan(edits);
            var result = image.Generate(source,p,edits);
            Check(result.Length == image.Payload,"payload size");
            var selected = new DtboImage(result).Profiles.Single(profile=>profile.Id==p.Id);
            foreach(var cell in selected.Batteries)
            {
                var row = cell.Wired[0].Values;
                Check(row.Length == (realme ? 9 : 11) && row.Last() == 0 && row[row.Length-2] == 400, "zero and high temp");
                Check(cell.Protocols["PPS"].Values.Single()==2500 && cell.Protocols["UFCS"].Values.Single()==3500, "protocols");
            }
            foreach(var change in plan)
                for (int i=0;i<change.Values.Length;i++)
                {
                    Check(change.Values[i]>=0 && change.Values[i]<=change.Field.Values[i],"monotonic limit");
                    Binary.SetWord(result,change.Field.Offset + i*4,change.Field.Values[i]);
                }
            for(int i=0;i<result.Length;i++) Check(source[i]==result[i],"unrelated bytes");
            Reject(() => p.Plan(new Dictionary<string,string>{{"高温起点","99"},{"高温电流","20"}}));
            Reject(() => p.Plan(new Dictionary<string,string>{{"有线电流","500"},{"高温电流","700"}}));
        }
    }
}
