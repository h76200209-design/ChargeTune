using System;
using System.Globalization;
using System.Text.RegularExpressions;
class MockAdb
{
    static int Main(string[] args)
    {
        if (String.Join(" ",args)=="devices -l")
        {
            Console.WriteLine("List of devices attached\n01XY device product:TEST model:OPlus_DEMO\n02BC unauthorized\n03DF offline\n192.0.2.18:2170 device model:Xiaomi_DEMO");
            return 0;
        }
        if (args.Length!=4 || args[0]!="-s" || args[2]!="shell")
            return 55;
        const string cmd = "su -c 'sh /data/adb/modules/chargetune/ctl.sh ";
        if(!args[3].StartsWith(cmd) || !args[3].EndsWith("'")) return 57;
        string action=args[3].Substring(cmd.Length).TrimEnd('\'');
        if (!Regex.IsMatch(action,@"^(status|watts 15 75|thermal (off|custom 38 43 80 55|custom 50 52 80 55)|current 1100|watts 7|restore|forget)$"))
            return 58;
        bool qti=args[1]=="192.0.2.18:2170";
        if (args[1]=="fail")
        {
            Console.WriteLine("ct=1\nok=0\nerror=range");
            return 1;
        }
        if (args[1]=="disconnect")
        {
            Console.Error.WriteLine("error: device offline");
            return 1;
        }
        string fault=Environment.GetEnvironmentVariable("CHARGETUNE_MOCK_FAULT");
        if (fault=="backup" && action=="status")
        {
            Console.WriteLine("ct=1\nok=0\nerror=backup");
            return 1;
        }
        if (fault=="eclipse" && action.StartsWith("thermal ") && action!="thermal off")
        {
            Console.WriteLine("ct=1\nok=0\nerror=eclipse\neclipse=pro\npaused=1");
            return 1;
        }
        bool charge=fault=="charge" && action=="thermal off";
        Console.WriteLine(charge?"ct=1\nok=0\nerror=readback":"ct=1\nok=1\nerror=none");
        Console.WriteLine("level=72\ntemp=334\nuv=4140000\nua=1800000\nstatus=Charging\ncpus=3\nworker=1\nstage=normal");
        if(fault=="cpu" || fault=="charge") Console.WriteLine("therm_error="+fault);
        if (fault=="eclipse")
        {
            Console.WriteLine("eclipse=pro");
            Console.WriteLine(action=="thermal off"?"paused=0\nthermal=off":"paused=1\nthermal=cool");
        }
        else Console.WriteLine("thermal="+(action.StartsWith("thermal ")?action.Split(' ')[1]:"off"));
        if(action.StartsWith("thermal custom "))
        {
            var parts=action.Split(' ');
            Console.WriteLine("warm="+parts[2]+"\nhot="+parts[3]+"\nwarm_cpu="+parts[4]+"\nhot_cpu="+parts[5]);
        }
        bool restored=action=="restore" || action=="forget";
        Console.WriteLine(restored?"enabled=0\nmanual=0\nconflict=0\nsaved=0":"enabled=1\nmanual=1\nconflict=0\nsaved=1");
        Console.WriteLine(qti?"driver=qti\ndevice=nuwa\nma=1100\nmax_ma=3000\nmax_w=12":"driver=oplus\ndevice=OPlus_DEMO\nwatts=15\npercent=75\nmax_w=120");
        return charge?1:0;
    }
}
