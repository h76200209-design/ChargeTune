using System;
using System.IO;
using System.Reflection;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace ChargeTune
{
    internal static class DesktopTest
    {
        static string path;
        static int checks;
        static Panel panel;
        static void Assert(bool ok,string label)
        {
            if(!ok) throw new Exception("Failed: "+label);
            checks++;
        }
        static void Reject(Action act,string label)
        {
            try { act(); } catch (Exception) { checks++; return; }
            throw new Exception("Accepted invalid "+label);
        }
        static void Pump()
        {
            var f = new DispatcherFrame();
            Dispatcher.CurrentDispatcher.BeginInvoke(DispatcherPriority.Background,new Action(()=>f.Continue=false));
            Dispatcher.PushFrame(f);
        }
        static void Wait(Task task)
        {
            for (int i=0;!task.IsCompleted && i<500;i++) { Pump(); Thread.Sleep(10); }
            Assert(task.IsCompleted,"async call completed");
            task.GetAwaiter().GetResult();
        }
        static void Snap(string name, bool small=false)
        {
            var root=panel.Root;
            int w=small?948:1136, h=small?686:790;
            var size=new Size(w,h);
            root.Measure(size);
            root.Arrange(new Rect(size));
            root.UpdateLayout();
            Pump();
            var bmp=new RenderTargetBitmap(w,h,96,96,PixelFormats.Pbgra32);
            bmp.Render(root);
            var png=new PngBitmapEncoder();
            png.Frames.Add(BitmapFrame.Create(bmp));
            using(var stream=File.Create(Path.Combine(path,name+".png"))) png.Save(stream);
        }
        static void Click(string name)
        {
            panel.Find<Button>(name).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        }
        static T Member<T>(string name) { return (T)typeof(Panel).GetField(name,BindingFlags.Instance|BindingFlags.NonPublic).GetValue(panel); }

        [STAThread]
        static int Main(string[] args)
        {
            try
            {
                path=args[0];
                var exe=Assembly.LoadFile(args[1]);
                Assert(exe.GetName().Version.ToString()=="1.6.1.0","embedded version");
                Assert(exe.GetManifestResourceStream("ChargeTune.Live.xaml")!=null,"XAML embedded");
                string fake=Path.Combine(path,"MockAdb.exe");
                Environment.SetEnvironmentVariable("CHARGETUNE_MOCK_FAULT",null);
                var bridge=new Bridge(fake);
                var devices=bridge.Scan();
                Assert(devices.Count==4 && devices[1].State=="unauthorized" && devices[2].State=="offline","enumerate");
                var op=bridge.Call("01XY","status");
                var qti=bridge.Call(devices[3].Serial,"status");
                Assert(op.CanControl && op.Saved && op.Enabled && op.Level==72 && Math.Abs(op.Power.Value-7.452)<.00001,"Oplus telemetry");
                Assert(qti.CanControl && qti.MaxWatts==12 && qti.MaxMilliAmps==3000,"Qti limits");
                Assert(bridge.Call("01XY",op.Command(false,15,75)).Ok,"Oplus write");
                Assert(bridge.Call(devices[3].Serial,qti.Command(false,7,0)).Ok,"Qti watts");
                Assert(bridge.Call(devices[3].Serial,qti.Command(true,1100,0)).Ok,"Qti current");
                Assert(!bridge.Call("01XY","restore").Saved && !bridge.Call("01XY","forget").Saved,"reset");
                Assert(bridge.Call("fail","status").Error=="range","nonzero command error");
                Reject(()=>bridge.Call("disconnect","status"),"offline");
                Reject(()=>bridge.Call("foo & bar","status"),"serial");
                Reject(()=>bridge.Call("01XY","status; exit"),"action");
                Reject(()=>op.Command(true,1100,80),"Oplus current");
                Reject(()=>qti.Command(false,13,0),"Qti watts");
                Reject(()=>qti.Command(true,3001,0),"Qti amps");
                Reject(()=>op.Command(false,5,101),"percentage");
                Reject(()=>Reading.Parse("ct=1\nok=1\ndriver=qti\ndriver=oplus"),"ambiguous output");
                var none=Reading.Parse("ct=1\nok=1\ndriver=none\nlevel=101\ntemp=\ncpus=4\nua=-500000");
                Assert(none.Power==null && none.Level==null && !none.CanControl,"missing data");
                Assert(Panel.CustomCommand(37,38,80,55)==null && Panel.CustomCommand(38,43,80,90)==null,"invalid curves");
                Assert(bridge.Call("01XY",Panel.CustomCommand(38,43,80,55)).Thermal=="custom","custom curve");
                Assert(bridge.Call("01XY","thermal off").Thermal=="off","turn off");
                foreach (string mode in new[]{"cool","pro","extreme"})
                {
                    var legacy=Reading.Parse("ct=1\nok=1\ndriver=none\nthermal="+mode);
                    Assert(legacy.Warm==(mode=="cool"?37:mode=="pro"?39:41) &&
                        legacy.Hot==(mode=="cool"?41:mode=="pro"?43:44),"legacy values "+mode);
                    Reject(()=>bridge.Call("01XY","thermal "+mode),"legacy preset submission");
                }
                Assert(Panel.CustomCommand(50,52,80,55)=="thermal custom 50 52 80 55","new maximum");
                Assert(Panel.CustomCommand(50,51,80,55)==null && Panel.CustomCommand(50,53,80,55)==null &&
                    Panel.CustomCommand(32,35,80,55)==null && Panel.CustomCommand(33,35,80,55)!=null,"custom limits");
                const string baseState="ct=1\nok=1\ndriver=none\ncpus=3\ntemp=378\nworker=1\nthermal=custom\n";
                Assert(Reading.Parse(baseState).LinkageAvailable,"old modules remain compatible");
                foreach (string mode in new[]{"cool","pro","extreme","danger","unknown","future",""})
                {
                    var locked=Reading.Parse(baseState+"eclipse="+mode+"\npaused=1");
                    Assert(locked.EclipseBlocks && !locked.LinkageAvailable && locked.LinkagePaused,"blocked "+mode);
                    Assert(!Reading.Parse(baseState+"eclipse="+mode).LinkageAvailable,"blocked without pause "+mode);
                }
                foreach(string mode in new[]{"none","official"})
                    Assert(Reading.Parse(baseState+"eclipse="+mode+"\npaused=0").LinkageAvailable,"available "+mode);
                Assert(!Reading.Parse(baseState+"eclipse=official\npaused=1").LinkageAvailable,"wait for worker");
                Assert(Panel.Rows(new[]{op,qti}).Length==3,"CSV rows");

                var app = new Application();
                SynchronizationContext.SetSynchronizationContext(new DispatcherSynchronizationContext());
                panel = new Panel();
                Snap("offline");
                string sampleDirectory = Environment.GetEnvironmentVariable("CHARGETUNE_SAMPLES");
                if (!string.IsNullOrEmpty(sampleDirectory))
                {
                    var offline=(OfflineView)panel.Find<Grid>("Offline").Children[0];
                    Wait(offline.LoadImage(Path.Combine(sampleDirectory,"真我GT7 Pro 17.0.0.111 dtbo.img")));
                    Snap("realme");
                    var k90=Path.Combine(sampleDirectory,"HyperOS3最终版2.0不带去温控.img");
                    var ultra=Path.Combine(Environment.CurrentDirectory,"../build/probe/k90ultra/warsaw_OS3.0.306.0.WHPCNXM_dtbo.img");
                    foreach(var file in new[]{k90,ultra})
                    {
                        if(!File.Exists(file)) continue;
                        Wait(offline.LoadImage(file));
                        var flags=BindingFlags.NonPublic | BindingFlags.Instance;
                        var inputs=(System.Collections.Generic.Dictionary<string,TextBox>)typeof(OfflineView).GetField("inputs",flags).GetValue(offline);
                        Assert(inputs.ContainsKey("常温功率") && inputs.ContainsKey("第三方 PPS"),"MCA controls");
                        var save=(Button)typeof(OfflineView).GetField("export",flags).GetValue(offline);
                        if(file==k90) offline.FillPreset();
                        else
                        {
                            inputs["常温功率"].Text="50";
                            inputs["高温功率"].Text="30";
                            inputs["降功率起点"].Text="45";
                            typeof(OfflineView).GetMethod("Review",flags).Invoke(offline,new object[]{null,null});
                        }
                        Assert(save.IsEnabled,"MCA preview");
                        Snap(file==k90?"annibale":"warsaw");
                        inputs["快充电流"].Text="1";
                        Assert(!save.IsEnabled,"MCA input invalidation");
                    }
                }
                panel.Find<RadioButton>("LiveTab").IsChecked=true;
                Snap("disconnected");
                typeof(Panel).GetField("adb",BindingFlags.Instance|BindingFlags.NonPublic).SetValue(panel,fake);
                Wait(panel.Scan());
                var list=panel.Find<ComboBox>("Devices");
                Assert(list.Items.Count==4,"device picker");
                list.SelectedIndex=1;
                Wait(panel.Connect());
                Assert(!panel.Find<Button>("Apply").IsEnabled,"no unauthorized write");
                list.SelectedIndex=0;
                Wait(panel.Connect());
                Assert(panel.Find<Button>("Apply").IsEnabled,"Oplus controls enabled");
                for (int i=0;i<56;i++)
                {
                    var row=Reading.Parse("ct=1\nok=1\ndriver=oplus\nlevel=72\ntemp=334\nuv=4140000\nua="+
                        (int)(3300000+500000*Math.Sin(i*.24)+150000*Math.Sin(i*.91))+
                        "\nstatus=Charging\nenabled=1\nwatts=15\npercent=75\nmax_w=120\nsaved=1\nconflict=0\nthermal=pro\nmanual=1\nworker=1\ncpus=3\ndevice=OPlus_DEMO");
                    typeof(Reading).GetField("At",BindingFlags.Instance|BindingFlags.NonPublic).SetValue(row,DateTime.Now.AddSeconds((i-55)*2));
                    if(i==0) Member<TrendPlot>("plot").Rows.Clear();
                    panel.Render(row,false);
                }
                Snap("oplus");
                Wait(panel.Request("watts 15 75"));
                Assert(Member<Reading>("state").Active=="15 W  ·  75%","write updates UI from server");
                Click("Thermal");
                Assert(panel.Find<TextBox>("Warm").Text=="39" && panel.Find<TextBox>("Hot").Text=="43","default temperatures");
                panel.Find<TextBox>("Warm").Text="50";
                panel.Find<TextBox>("Hot").Text="52";
                Wait((Task)typeof(Panel).GetMethod("SetThermal",BindingFlags.NonPublic|BindingFlags.Instance)
                    .Invoke(panel,new object[]{false}));
                Click("Thermal");
                Snap("thermal");
                Assert(panel.Find<Button>("ApplyTemp").IsEnabled && panel.Find<Button>("Cool")==null &&
                    panel.Find<Button>("Pro")==null && panel.Find<Button>("Extreme")==null &&
                    panel.Find<TextBox>("Warm").Text=="50" && panel.Find<TextBox>("Hot").Text=="52" &&
                    Member<Reading>("state").Thermal=="custom","custom only, maximum round trip");
                Click("CancelTemp");
                Environment.SetEnvironmentVariable("CHARGETUNE_MOCK_FAULT","eclipse");
                Wait(panel.Request("thermal custom 38 43 80 55"));
                Assert(panel.Find<TextBlock>("Message").Text.Contains("Eclipse") &&
                    Member<Reading>("state").EclipseBlocks,"Eclipse changed before submission");
                Wait(panel.Request("watts 15 75"));
                Assert(Member<Reading>("state").LinkagePaused && panel.Find<Button>("Apply").IsEnabled &&
                    panel.Find<Button>("Restore").IsEnabled,"manual power independent of Eclipse");
                Click("Thermal");
                Assert(!panel.Find<Button>("ApplyTemp").IsEnabled && panel.Find<Button>("ThermalOff").IsEnabled &&
                    panel.Find<TextBlock>("EclipseNote").Text.Contains("自动继续"),"disabled activation but optional shutdown");
                Click("CancelTemp");
                Wait(panel.Request("thermal off"));
                Assert(!Member<Reading>("state").LinkagePaused && Member<Reading>("state").Manual,"turn off while paused");
                Environment.SetEnvironmentVariable("CHARGETUNE_MOCK_FAULT",null);
                Wait(panel.Request("status"));
                foreach(string fault in new[]{"cpu","charge"})
                {
                    Environment.SetEnvironmentVariable("CHARGETUNE_MOCK_FAULT",fault);
                    Wait(panel.Request("thermal off"));
                    Assert(panel.Find<TextBlock>("Message").Text.Contains("未完全还原"),"partial restore warning");
                    Click("Thermal");
                    Assert(panel.Find<Button>("ThermalOff").IsEnabled &&
                        panel.Find<Button>("ThermalOff").Content.ToString()=="重试还原","retry allowed");
                    Assert(panel.Find<TextBlock>("ThermalHint").Text.Contains(fault=="cpu"?"CPU":"充电"),"specific warning");
                    if(fault=="cpu") Snap("retry",true);
                    Click("CancelTemp");
                    Environment.SetEnvironmentVariable("CHARGETUNE_MOCK_FAULT",null);
                    Wait(panel.Request("thermal off"));
                    Click("Thermal");
                    Assert(!panel.Find<Button>("ThermalOff").IsEnabled,"clear after recovery");
                    Click("CancelTemp");
                }
                Environment.SetEnvironmentVariable("CHARGETUNE_MOCK_FAULT","backup");
                Wait(panel.Request("status"));
                Assert(panel.Find<TextBlock>("Message").Text.Contains("重置自定义档") &&
                    !panel.Find<Button>("Apply").IsEnabled,"backup reset guidance");
                Environment.SetEnvironmentVariable("CHARGETUNE_MOCK_FAULT",null);
                list.SelectedIndex=3;
                Wait(panel.Connect());
                Snap("qti",true);
                Assert(panel.Find<Slider>("Target").Maximum==3000,"Qti current control");
                panel.Find<RadioButton>("ByWatts").IsChecked=true;
                Assert(panel.Find<Slider>("Target").Maximum==12,"Qti power control");
                Wait(panel.Request("watts 7"));
                Assert(panel.Find<Slider>("Target").Maximum==12,"stay in power mode");
                var conflict=Reading.Parse("ct=1\nok=1\ndriver=qti\nmax_ma=3000\nconflict=1\nsaved=1\nenabled=1");
                panel.Render(conflict,true);
                Assert(!panel.Find<Button>("Apply").IsEnabled && panel.Find<Button>("Restore").IsEnabled,"respect existing state");
                panel.Render(none,true);
                Assert(!panel.Find<Button>("Apply").IsEnabled,"monitor only");
                string mca="ct=1\nok=1\ndriver=none\nthermal=off\ntemp=334\nua=-1800000\nuv=4140000\nlevel=72\ncpus=3\nstatus=Charging\nfamily=";
                panel.Render(Reading.Parse(mca+"k90ultra\nmca_ma=6000\nmca_level=3"),true);
                Assert(panel.Find<TextBlock>("McaLimit").Text=="6000 mA" &&
                    panel.Find<TextBlock>("McaLevel").Text.Contains("档位 3") &&
                    panel.Find<Button>("Thermal").IsEnabled && !panel.Find<Button>("Apply").IsEnabled,"MCA monitor with thermal");
                Snap("mca-live",true);
                string wired=mca.Replace("driver=none","driver=mca")+"k90\nmca_level=0\nsaved=0\nconflict=0\nenabled=0\nmax_ma=13500\nmin_ma=500\nmin_w=3\nmax_w=55\nmca_steps=13500,11000,9000,8000,7000,6000,5000,4000,3500,3000,2500,2000,1500,1000,500";
                var dynamicTable=Reading.Parse(wired.Substring(0,wired.IndexOf("mca_steps=")).Replace("family=k90","family=none")+
                    "mca_steps=13500,10500,8500,6000,3500,1500,500\ninstant=1\nqueue=idle");
                Assert(dynamicTable.CanInstant && dynamicTable.Command(false,30,0)=="now mca watts 30","other-board gesture");
                var vote=Reading.Parse("ct=1\nok=1\ndriver=vote\nmin_ma=500\nmax_ma=20000\nmin_w=2\nmax_w=70\nuv=4000000\n"+
                    "enabled=1\nsaved=1\nconflict=0\nmanual=1\nstatus=Charging\ninstant=1\nqueue=idle\nvote_reason=ready\n"+
                    "vote_single=10500\nvote_multi=13500\nvote_state=masked\nma=10500\nbase_ma=17500\nbase_w=70\n");
                Assert(vote.CanInstant && vote.Command(false,70,0)=="now vote watts 70","quick vote gesture");
                Assert(vote.Active.Contains("10500") && vote.Active.Contains("13500"),"show both effective pump limits");
                Reject(()=>vote.Command(false,71,0),"vote target over limit");
                var sic=Reading.Parse("ct=1\nok=1\ndriver=sic\nmin_ma=500\nmax_ma=10500\nmin_w=2\nmax_w=70\nuv=4000000\n"+
                    "instant=1\nstatus=Charging\nsaved=0\nconflict=0\nenabled=1\nma=10500\nqueue=idle");
                Assert(sic.CanInstant && sic.Command(false,30,0)=="now sic watts 30","MCA current-only gesture");
                Reject(()=>sic.Command(true,10501,0),"SIC current above initial limit");
                var p11=Reading.Parse(wired);
                Assert(p11.CanControl && p11.Command(true,13500,0)=="current 13500","P11 five digit current");
                Assert(p11.Command(false,30,0)=="watts 30","MCA watts need no OPlus percent");
                Reject(()=>p11.Command(false,2,0),"request below MCA floor");
                Reject(()=>Reading.Parse(wired.Replace("13500,11000","500,11000")),"inverted MCA table");
                panel.Render(p11,true);
                Assert(panel.Find<TextBlock>("Driver").Text=="MCA 限档" &&
                    panel.Find<TextBlock>("Estimate").Text.Contains("档"),"MCA control and estimate");
                var high=Reading.Parse(wired.Replace("max_w=55","max_w=70").Replace("uv=4140000","uv=4000000")+
                    "\ninstant=1\nqueue=idle");
                Assert(high.Command(false,70,0)=="now mca watts 70","instant 70 W request");
                Reject(()=>high.Command(false,71,0),"reject 71 W");
                panel.Render(high,true);
                Assert(panel.Find<Slider>("Target").Maximum==70 &&
                    panel.Find<RadioButton>("ByWatts").IsChecked==true,"MCA starts in watt mode");
                panel.Find<Slider>("Target").Value=70;
                Assert(panel.Find<TextBlock>("Estimate").Text.Contains("13500 mA") &&
                    panel.Find<TextBlock>("Estimate").Text.Contains("54"),"MCA 70 W preview is bounded");
                Snap("mca-adjust",true);
                panel.Render(sic,true);
                panel.Find<Slider>("Target").Value=70;
                Assert(sic.Command(false,70,0)=="now sic watts 70" &&
                    panel.Find<TextBlock>("Estimate").Text.Contains("10500 mA") &&
                    panel.Find<TextBlock>("Estimate").Text.Contains("42"),"SIC 70 W preview is bounded");
                string pending=wired.Replace("status=Charging","status=Discharging")+
                    "\nqueue=pending\nqueue_kind=watts\nqueue_amount=24\nworker=1";
                var unplugged=Reading.Parse(pending);
                Assert(unplugged.Command(false,24,0)=="queue watts 24" &&
                    unplugged.Command(true,5000,0)=="queue current 5000","offline one-shot");
                Assert(!unplugged.SamePowerState(p11) && unplugged.SamePowerState(Reading.Parse(pending)),
                    "block stale cross-client control");
                panel.Render(unplugged,true);
                Assert(panel.Find<Slider>("Target").Value==24 &&
                    panel.Find<Button>("Apply").Content.ToString()=="更新预约" &&
                    panel.Find<Button>("Restore").Content.ToString()=="取消预约","pending power controls");
                Snap("scheduled-power",true);
                panel.Render(Reading.Parse(baseState+"family=k90ultra\neclipse=cool\npaused=1\nlevel=72\nua=1800000\nuv=4140000\nstatus=Charging"),true);
                Wait(panel.Request("thermal custom 38 43 80 55"));
                Assert(Member<Reading>("state").LinkagePaused,"request guard prevents a new custom profile");
                Click("Thermal");
                Assert(panel.Find<TextBlock>("LinkageSupport").Text=="仅 CPU 限频","CPU only");
                Snap("eclipse",true);
                panel.Render(Reading.Parse(baseState+"family=k90ultra\neclipse=official\npaused=0"),false);
                Assert(panel.Find<Button>("ApplyTemp").IsEnabled && panel.Find<Button>("ThermalOff").IsEnabled &&
                    panel.Find<TextBlock>("EclipseState").Text.Contains("官方"), "official resume while dialog open");
                Click("CancelTemp");
                panel.Render(Reading.Parse("ct=1\nok=1\ndriver=qti\nmax_ma=1000\nconflict=0\nsaved=0\nenabled=1\nthermal=off\ntemp=320\ncpus=0"),true);
                Click("Thermal");
                Assert(panel.Find<TextBlock>("LinkageSupport").Text=="仅限充" && !panel.Find<TextBox>("WarmCpu").IsEnabled &&
                    panel.Find<Button>("ApplyTemp").IsEnabled,"charge only");
                Click("CancelTemp");
                panel.Render(Reading.Parse(mca+"k90"),false);
                Assert(panel.Find<TextBlock>("McaLimit").Text=="未提供" &&
                    panel.Find<TextBlock>("McaName").Text=="REDMI K90","MCA missing telemetry");
                panel.Render(none,false);
                Assert(panel.Find<Button>("ToOffline").Visibility==Visibility.Collapsed,"other monitor types unaffected");
                Wait(panel.Connect());
                Click("Help"); Snap("help"); Click("Dismiss");
                // Use the published binary itself for a native WPF window outside the user's screen.
                var actual=exe.GetType("ChargeTune.Panel",true);
                var handler=Activator.CreateInstance(actual,true);
                var wnd=new Window{Width=1136,Height=790,Top=-24000,Left=-24000,WindowStartupLocation=WindowStartupLocation.Manual,
                                   ShowActivated=false,ShowInTaskbar=false,Opacity=0};
                actual.GetMethod("Attach",BindingFlags.Instance | BindingFlags.NonPublic).Invoke(handler,new object[]{wnd});
                wnd.Show();
                Pump();
                Assert(wnd.Content!=null && new System.Windows.Interop.WindowInteropHelper(wnd).Handle!=IntPtr.Zero,"published EXE window");
                wnd.Close();
                Console.WriteLine("PASS {0} desktop checks",checks);
                return 0;
            }
            catch(Exception ex) { Console.WriteLine(ex); return 1; }
        }
    }
}
