using Microsoft.Win32;
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Markup;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Shell;
using System.Windows.Threading;

[assembly: AssemblyTitle("ChargeTune")]
[assembly: AssemblyProduct("ChargeTune")]
[assembly: AssemblyVersion("1.6.1.0")]
[assembly: AssemblyFileVersion("1.6.1.0")]

namespace ChargeTune
{
    internal static class Program
    {
        [STAThread]
        public static void Main()
        {
            try
            {
                var app = new Application();
                var monitor = SystemParameters.WorkArea;
                var window = new Window
                {
                    Title="ChargeTune 1.6.1", WindowStartupLocation=WindowStartupLocation.CenterScreen,
                    Width = Math.Min(1136,monitor.Width), Height = Math.Min(790,monitor.Height),
                    MinWidth = Math.Min(956,monitor.Width), MinHeight = Math.Min(696,monitor.Height),
                    Background = Brushes.AliceBlue
                };
                var shell = new Panel();
                shell.Attach(window);
                app.Run(window);
            }
            catch (Exception e)
            {
                MessageBox.Show("启动失败，请检查 .NET Framework 4.8。\n" + e.GetBaseException().Message, "ChargeTune");
            }
        }
    }

    internal sealed class Panel
    {
        internal readonly Grid Root;
        readonly LiquidOrb orb = new LiquidOrb();
        readonly TrendPlot plot = new TrendPlot();
        readonly DispatcherTimer timer = new DispatcherTimer {Interval=TimeSpan.FromSeconds(2)};
        readonly ComboBox devices;
        readonly Slider target, percent;
        readonly List<Button> presets = new List<Button>();
        Window window;
        string adb, serial;
        Reading state;
        bool busy, writing, ready, currentMode;
        int generation;
        DateTime messageUntil;

        internal T Find<T>(string name) where T : class { return (T)Root.FindName(name); }
        Button Button(string name) { return Find<Button>(name); }
        void Text(string name, string text) { Find<TextBlock>(name).Text = text; }
        void Show(string name, bool visible) { Find<UIElement>(name).Visibility = visible ? Visibility.Visible : Visibility.Collapsed; }
        bool IsLive { get { return Find<RadioButton>("LiveTab").IsChecked==true; } }
        Device Selected { get { return devices.SelectedItem as Device; } }
        bool Connected { get { return serial != null; } }
        int Maximum { get { return state==null ? 0 : currentMode ? state.MaxMilliAmps : state.MaxWatts; } }

        internal Panel()
        {
            using (var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("ChargeTune.Live.xaml"))
                Root = (Grid)XamlReader.Load(stream);
            Find<Grid>("Offline").Children.Add(new OfflineView());
            Find<Grid>("Orb").Children.Add(orb);
            Find<Grid>("Plot").Children.Add(plot);
            devices=Find<ComboBox>("Devices");
            target=Find<Slider>("Target");
            percent=Find<Slider>("Pct");
            adb = Bridge.Locate();
            Find<RadioButton>("LiveTab").Checked += delegate { Navigate(true); };
            Find<RadioButton>("OfflineTab").Checked += delegate { Navigate(false); };
            Find<RadioButton>("ByCurrent").Checked += delegate { ChangeMode(true); };
            Find<RadioButton>("ByWatts").Checked += delegate { ChangeMode(false); };
            target.ValueChanged += delegate { Preview(); };
            BindPowerGesture(target);
            BindPowerGesture(percent);
            percent.ValueChanged += delegate { Preview(); };
            devices.SelectionChanged += delegate { Controls(); };
            Button("Help").Click += delegate { Modal("HelpPanel",true); };
            Button("Dismiss").Click += delegate { Modal("HelpPanel",false); };
            Button("ChooseAdb").Click += delegate { PickAdb(); };
            Button("Scan").Click += async delegate { await Scan(); };
            Button("Link").Click += async delegate { await Connect(); };
            Button("Apply").Click += async delegate
            {
                if (writing || state==null || !state.CanControl || state.Conflict || Maximum<1) return;
                await Request(state.Command(currentMode,(int)target.Value,(int)percent.Value));
            };
            Button("Restore").Click += async delegate
            {
                if (writing || state==null) return;
                if (state.HasQueue) { await Request("cancel"); return; }
                bool clear=state.Conflict;
                if (clear && MessageBox.Show(window,"清除本模块的旧备份？将保留系统当前设置，清除后无法再恢复旧备份。","确认清除",MessageBoxButton.OKCancel,MessageBoxImage.Warning)!=MessageBoxResult.OK)
                    return;
                if (state!=null && clear==state.Conflict) await Request(clear ? "forget" : "restore");
            };
            Button("Export").Click += delegate { Export(); };
            Button("Thermal").Click += delegate { OpenThermal(); };
            Button("ToOffline").Click += delegate { Find<RadioButton>("OfflineTab").IsChecked=true; };
            Button("CancelTemp").Click += delegate { Modal("ThermalPanel",false); };
            Button("ApplyTemp").Click += async delegate { await SetThermal(false); };
            Button("ThermalOff").Click += async delegate { await SetThermal(true); };
            foreach (var input in Find<Grid>("ThermalFields").Children.OfType<TextBox>())
            {
                input.Padding = new Thickness(8,4,8,4);
                input.Margin = new Thickness(0,6,15,6);
                input.Foreground = (Brush)Root.FindResource("ink");
                input.BorderBrush = Brushes.LightSteelBlue;
                input.MaxLength=2;
            }
            for(int i=0;i<4;i++)
            {
                var b=new Button{Style=(Style)Root.FindResource("btn"),Height=33,Padding=new Thickness(4,0,4,0),Margin=new Thickness(4,0,4,0),FontSize=13};
                b.Click += async delegate {
                    if (!ready || b.Tag==null || writing) return;
                    target.Value=(int)b.Tag;
                    if(state!=null && state.CanInstant && Connected) await CommitGesture();
                };
                presets.Add(b);
                Find<System.Windows.Controls.Primitives.UniformGrid>("Presets").Children.Add(b);
            }
            timer.Tick += async delegate
            {
                if (!busy && Connected && IsLive)
                    await Request("status");
            };
            Reset();
        }

        internal void Attach(Window w)
        {
            window=w;
            WindowChrome.SetWindowChrome(w,new WindowChrome{CaptionHeight=74, GlassFrameThickness=new Thickness(0),
                ResizeBorderThickness=new Thickness(6), CornerRadius=new CornerRadius(8),UseAeroCaptionButtons=false});
            WindowChrome.SetIsHitTestVisibleInChrome(Find<Border>("Navigation"),true);
            WindowChrome.SetIsHitTestVisibleInChrome(Find<StackPanel>("Tools"),true);
            Button("Minimize").Click += delegate { w.WindowState=WindowState.Minimized; };
            Button("Maximize").Click += delegate { w.WindowState=w.WindowState==WindowState.Maximized ? WindowState.Normal : WindowState.Maximized; };
            Button("Close").Click += delegate { w.Close(); };
            w.Closing += (s,e)=>{ if (writing) { e.Cancel=true; Notice("正在核对写入结果，完成后可以关闭。",true); } };
            w.Closed += delegate { timer.Stop(); generation++; };
            w.KeyDown += (s,e)=> { if(e.Key==Key.Escape) { Modal("HelpPanel",false); Modal("ThermalPanel",false); } };
            var box = new Grid { ClipToBounds = true };
            box.Children.Add(Root);
            w.Content=box;
            Action resize=delegate
            {
                double width=Math.Max(1,box.ActualWidth), height=Math.Max(1,box.ActualHeight);
                double scale=Math.Min(1d,Math.Min(width/948,height/686));
                Root.LayoutTransform=new ScaleTransform(scale,scale);
                Button("Maximize").Content=w.WindowState==WindowState.Maximized?"\uE923":"\uE922";
                Button("Maximize").ToolTip=w.WindowState==WindowState.Maximized?"还原":"最大化";
            };
            box.SizeChanged += delegate { resize(); };
        }

        void Modal(string name, bool open)
        {
            Show(name,open);
            ((Grid)Root.Children[1]).IsEnabled=!open;
            if (open) Button(name=="HelpPanel" ? "Dismiss":"CancelTemp").Focus();
        }

        void Navigate(bool live)
        {
            Show("Live",live); Show("Offline",!live);
            if (!live) timer.Stop();
            else if (Connected)
            {
                timer.Start();
                if (!busy) Refresh();
            }
        }

        async void Refresh() { await Request("status"); }

        void Notice(string text,bool warning=false)
        {
            Text("Message",text);
            Find<TextBlock>("Message").ToolTip=text;
            Find<System.Windows.Shapes.Ellipse>("Dot").Fill = warning ? Brushes.IndianRed : Connected ? Brushes.DarkCyan : Brushes.CornflowerBlue;
            messageUntil=DateTime.UtcNow.AddSeconds(6);
        }

        void PickAdb()
        {
            var picker=new OpenFileDialog {Title="选择 Android SDK 中的 adb.exe",Filter="Android Debug Bridge|adb.exe",CheckFileExists=true};
            if (picker.ShowDialog(window)!=true) return;
            if (!String.Equals(Path.GetFileName(picker.FileName),"adb.exe",StringComparison.OrdinalIgnoreCase))
            { Notice("请选择 adb.exe。",true); return; }
            adb=picker.FileName;
            devices.ItemsSource=null;
            Reset();
        }

        internal async Task Scan()
        {
            if (busy || Connected) return;
            if (adb==null) { PickAdb(); if (adb==null) return; }
            busy=true; Controls(); Notice("正在扫描已连接的设备…");
            var bridge=new Bridge(adb);
            string selected=Selected==null?null:Selected.Serial;
            try
            {
                var list=await Task.Run(()=>bridge.Scan());
                devices.ItemsSource=list;
                devices.SelectedItem = list.Count==1 ? list[0] : list.Find(d=>d.Serial==selected);
                Text("Prompt",list.Count==0 ? "没有可用设备，请检查 USB 调试" : "请选择一台手机");
                Notice(list.Count==0 ? "未发现设备。请确认数据线和 USB 调试状态。" :
                    list.Count + " 台设备。连接前请确认手机已授权这台电脑。");
            }
            catch (Exception e) { devices.ItemsSource=null; Notice(e.Message,true); }
            finally { busy=false; Controls(); }
        }

        internal async Task Connect()
        {
            if (Connected && !writing) { Reset(); Notice("已断开。手机上的设置保持不变。"); return; }
            if (busy || Selected==null || adb==null) return;
            if (Selected.State!="device") { Notice("设备尚未授权或处于离线状态，请检查手机后重新扫描。",true); return; }
            Reset();
            serial=Selected.Serial;
            plot.Rows.Clear();
            Trend();
            Notice("正在读取手机模块，请在手机上检查 root 授权…");
            await Request("status");
        }

        void BindPowerGesture(Slider slider)
        {
            Reading before=null;
            int session=0;
            bool wasCurrent=false;
            slider.AddHandler(Thumb.DragStartedEvent,new DragStartedEventHandler((s,e)=>{
                before=ready && !writing && Connected && state!=null && state.CanInstant ? state : null;
                session=generation;
                wasCurrent=currentMode;
            }),true);
            slider.AddHandler(Thumb.DragCompletedEvent,new DragCompletedEventHandler(async (s,e)=>{
                var old=before;
                before=null;
                if(e.Canceled || old==null || session!=generation || writing || state==null || !Connected) return;
                if(wasCurrent!=currentMode || !old.SamePowerState(state))
                {
                    Notice("手机状态已变化，未提交。",true);
                    return;
                }
                await CommitGesture();
            }),true);
        }
        async Task CommitGesture()
        {
            if(!ready || !IsLive || !state.CanInstant || Maximum<1) return;
            await Request(state.Command(currentMode,(int)target.Value,(int)percent.Value));
        }

        internal async Task Request(string command)
        {
            int ticket=generation;
            var requestedState=state;
            while (busy && !writing && command!="status" && ticket==generation) await Task.Delay(50);
            if (busy || !Connected || ticket!=generation) return;
            if(command.StartsWith("thermal ") && command!="thermal off" && (state==null || !state.LinkageAvailable))
            {
                Notice(state!=null && state.EclipseBlocks?state.EclipseMessage:"暂时无法开启自定义档，请检查手机状态。",true);
                return;
            }
            string id=serial;
            var client=new Bridge(adb);
            busy=true;
            writing=command!="status";
            if (writing) { Notice("正在提交并核对设置…"); Controls(); }
            if (state==null) Controls();
            try
            {
                if (writing && requestedState!=null && requestedState.SupportsQueue && !command.StartsWith("thermal "))
                {
                    var check=await Task.Run(()=>client.Call(id,"status"));
                    if (ticket!=generation) return;
                    if (!requestedState.SamePowerState(check))
                    {
                        if(check.Ok) Render(check,true);
                        Notice("手机充电设置已变化，请核对后再次操作。",true);
                        return;
                    }
                }
                var value=await Task.Run(()=>client.Call(id,command));
                if (ticket!=generation) return;
                if(!value.Ok)
                {
                    if (command=="status" && value.Error!="busy") Reset();
                    if (command=="status" && value.Error=="backup")
                        Notice("自定义档配置无法读取。请在手机 APK 或模块 WebUI 重置自定义档，再重新连接。",true);
                    else if(value.Error=="eclipse" && state!=null)
                    {
                        // Eclipse may change between the last poll and a command.
                        state.Eclipse=value.EclipseBlocks?value.Eclipse:"unknown";
                        state.Paused=value.Paused;
                        UpdateLinkage();
                        Notice(state.EclipseMessage,true);
                    }
                    else if (command=="thermal off" && value.RestorePending)
                    {
                        Render(value,true);
                        Notice(value.ThermalWarning,true);
                    }
                    else Notice(Reading.Explain(value.Error),true);
                    return;
                }
                bool first=state==null;
                if (first || writing) messageUntil=DateTime.MinValue;
                Render(value,first || writing);
                if (command.StartsWith("queue ")) Notice(value.Queue=="pending" && value.Worker ? value.QueueNote : "未确认手机预约，请重新检测。",value.Queue!="pending" || !value.Worker);
                else if (command=="cancel") Notice(value.Queue=="idle"?"已清除预约，当前目标不变。":"未确认预约已取消，请重新检测。",value.Queue!="idle");
                else if (writing && value.ThermalWarning!=null) Notice(value.ThermalWarning,true);
                else if (writing) Notice(command=="forget"?"已清除旧备份，未更改系统设置。":
                    command=="restore"?"已取消手动功率设置，自定义档配置保持不变。":
                    command=="thermal off"?"已关闭自定义档，手动功率设置保持不变。":
                    command.StartsWith("thermal ")?"已保存自定义档设置。":"已核对手机端返回的设置。");
            }
            catch(Exception e)
            {
                if (ticket!=generation) return;
                Reset();
                Notice((command=="status"?"":"结果未确认，请重新连接核对。")+e.Message,true);
            }
            finally
            {
                if (ticket==generation)
                {
                    busy=false; writing=false; Controls();
                    if (Connected && IsLive) timer.Start();
                }
            }
        }

        void Reset()
        {
            generation++;
            timer.Stop();
            serial=null; state=null; busy=false; writing=false; ready=false;
            if (Find<Border>("ThermalPanel").Visibility==Visibility.Visible) Modal("ThermalPanel",false);
            orb.Level=null; orb.InvalidateVisual();
            foreach(string name in new[]{"Power","Temp","Voltage","Current","Active"}) Text(name,"—");
            Text("Stamp",""); Text("ChargeState","未连接"); Text("Driver","等待读取");
            Text("Prompt","点击扫描，选择已授权的手机");
            Text("Explain","连接后按手机驱动显示可调范围。拖动滑杆预览目标，点击应用才会写入。");
            Button("Thermal").Content="自定义档";
            Notice(adb==null?"请先指定 Android SDK 中的 adb.exe。":"已检测到 ADB，请扫描并选择要调节的手机。");
            Button("ChooseAdb").ToolTip=adb ?? "选择 Android SDK Platform-Tools 中的 adb.exe";
            Configure(false);
            Trend(); Controls();
        }

        void Controls()
        {
            bool free=!Connected && !busy;
            devices.IsEnabled=free;
            Show("Prompt",Selected==null);
            Button("ChooseAdb").IsEnabled=Button("Scan").IsEnabled=free;
            Button("Link").IsEnabled=!writing && (Connected || (free && Selected!=null));
            Button("Link").Content=Connected?"断开连接":"连接手机";
            bool available=state!=null && !writing && state.CanControl && !state.Conflict && Maximum>0;
            target.IsEnabled=percent.IsEnabled=Button("Apply").IsEnabled=available;
            Find<UIElement>("Presets").IsEnabled=available;
            Button("Restore").IsEnabled=state!=null && !writing && (state.HasQueue || state.Conflict || (state.Manual && state.CanControl));
            Button("Restore").Content=state!=null && state.HasQueue?(state.Queue=="pending"?"取消预约":"清除记录"):
                state!=null && state.Conflict?"清除旧备份":"恢复原设置";
            Button("Apply").Content=state!=null && state.DeferPower?(state.Queue=="pending"?"更新预约":"下次充电应用"):"应用设置";
            Button("Thermal").IsEnabled=state!=null && !writing && !String.IsNullOrEmpty(state.Thermal);
            Button("Export").IsEnabled=plot.Rows.Count>0;
        }
        internal void Render(Reading value,bool reset)
        {
            bool newDriver=state==null || value.Driver!=state.Driver || value.McaMonitor!=state.McaMonitor;
            bool changedQueue=state==null || value.Queue!=state.Queue || value.QueueAmount!=state.QueueAmount ||
                value.QueuePercent!=state.QueuePercent || value.QueueKind!=state.QueueKind;
            reset = reset || newDriver || changedQueue || value.Conflict!=state.Conflict;
            int previous=Maximum;
            state=value;
            orb.Level=value.Level; orb.InvalidateVisual();
            Text("ChargeState",value.Status);
            Text("Power",Reading.Format(value.Power,value.Power>=100 ? 1 : 2));
            Text("Temp",Reading.Format(value.Temperature,1));
            Text("Voltage",Reading.Format(value.Voltage,2));
            Text("Current",Reading.Format(value.Current,2));
            Text("Driver",value.Driver=="mca" ? "MCA 限档" : value.Driver=="vote" ? "MCA 快充投票" : value.Driver=="sic" ? "MCA 限流" : value.Driver=="qti" ? "高通限流" : value.Driver=="oplus"?"OPlus 慢充":"仅监测");
            Text("Active",value.Active);
            Text("Stamp",value.At.ToString("HH:mm:ss")+"  更新");
            UpdateLinkage();
            if (reset || previous!=Maximum || Maximum==0)
                Configure(value.CurrentDriver && (changedQueue && value.Queue=="pending" ?
                    value.QueueKind=="current" : newDriver ? value.Driver=="qti" ||
                        (value.BaseMilliAmps.HasValue && !value.BaseWatts.HasValue) : currentMode) &&
                    value.MaxMilliAmps>0,!reset);
            else Preview();
            if(value.McaMonitor)
            {
                Text("Driver","小米 MCA");
                Text("McaName",value.Family=="k90"?"REDMI K90":"REDMI K90 Ultra");
                Text("McaLimit",value.McaLimit.HasValue ? value.McaLimit+" mA" : "未提供");
                Text("McaLevel",(value.McaLevel.HasValue ? "温控档位 "+value.McaLevel+"  ·  " : "")+
                    "实际电流见左侧电池读数");
            }
            Text("Explain",value.HasQueue?value.QueueNote:
                value.DeferPower && value.CanControl && !value.Conflict?"当前未充电。预约后可断开电脑，手机会在下次充电时自动应用一次。":
                value.Conflict?"系统已接管设置，操作前请核对当前设置并清除旧备份。":
                value.McaMonitor?"小米 MCA 驱动未开放兼容的实时写入。请在「镜像编辑」中调整功率。"+
                    (value.Cpus>0?"自定义档支持 CPU 限频。":"暂未检测到可调 CPU 簇。"):
                !value.CanControl?"没有可用的慢充或限流接口。可在「自定义档」中查看 CPU 调节能力。":
                value.CanInstant?(value.Driver=="sic"?"松手即调 · 恢复到首次电流读数":"松手即调 · 点快捷值直接应用"):
                value.Driver=="mca"?"按本机快充表向下选档。":
                value.CurrentDriver?"按电池电压换算电流上限。":
                "功率与曲线比例为慢充请求，实际功率还受充电协议和温控影响。重启后手动设置失效。");
            plot.Rows.Add(value);
            if(plot.Rows.Count>1800) plot.Rows.RemoveAt(0);
            Trend();
            Controls();
            if (DateTime.UtcNow < messageUntil && !value.RestorePending) return;
            string stage = StageText(value);
            if(value.Conflict) Notice(Reading.Explain("conflict"),true);
            else if (value.ThermalWarning!=null) Notice(value.ThermalWarning,true);
            else Notice(value.Model+"  ·  "+stage+(value.Saved?"  ·  已保留原始设置":""));
        }

        void ChangeMode(bool current)
        {
            if (ready && current!=currentMode)
            {
                Configure(current);
                Controls();
            }
        }

        void Configure(bool current,bool keep=false)
        {
            ready=false;
            bool qti=state!=null && state.CurrentDriver;
            double old=target.Value;
            currentMode=qti && (current || state.MaxWatts==0);
            Show("ModeTabs",qti);
            Find<RadioButton>("ByWatts").IsEnabled=qti && state.MaxWatts>0;
            Find<RadioButton>("ByCurrent").IsEnabled=qti && state.MaxMilliAmps>0;
            Find<RadioButton>(currentMode?"ByCurrent":"ByWatts").IsChecked=true;
            bool monitor=state!=null && state.McaMonitor;
            Show("McaStatus",monitor);
            Show("TargetGrid",!monitor);
            Show("ManualActions",!monitor || state.Conflict || state.HasQueue);
            Show("ToOffline",monitor && !state.Conflict);
            Show("Ratio",!qti && !monitor);
            Show("Estimate",qti);
            int max=state==null ? 120 : Maximum;
            string unit=currentMode ? "mA":"W";
            Text("TargetLabel",currentMode ? "电流上限":qti ? "功率上限" : "慢充目标");
            Text("Unit",unit);
            int min=state==null || max==0 ? 1 : currentMode ? state.MinMilliAmps : state.MinWatts;
            Text("Minimum",max>0?min+" "+unit:"—");
            Text("Maximum",max>0?max+" "+unit:"—");
            target.Minimum=1;
            target.Maximum=Math.Max(1,max);
            target.Minimum=min;
            target.LargeChange=currentMode?100:5;
            int initial=state==null ? 1 : currentMode ? state.BaseMilliAmps ?? (state.Enabled ? state.MilliAmps : null) ?? 1000 :
                  state.BaseWatts ?? (state.Enabled ? state.Watts : null) ??
                  (qti?(int)Math.Max(1,Math.Floor((state.BaseMilliAmps??state.MilliAmps??1000)*(state.Voltage??4)/1000d)):15);
            if(state!=null && state.QueueAmount.HasValue && (state.QueueKind=="current")==currentMode)
                initial=state.QueueAmount.Value;
            target.Value=Math.Min(target.Maximum,keep?old:initial);
            if (!keep) percent.Value=state==null?100:state.QueuePercent ?? state.BasePercent ?? (state.Enabled ? state.Percent : null) ?? 100;
            var candidates=state!=null && (state.Driver=="mca" || state.Driver=="sic" || state.Driver=="vote") ? (currentMode ? new[]{1500,5000,9000,12000} : new[]{15,30,45,Math.Min(70,max)}) : currentMode?new[]{500,1000,1500,2000}:qti?new[]{3,5,8,10}:new[]{10,15,30,60};
            var values=candidates.Where(n=>n>=min && n<=max).Distinct().ToList();
            if(values.Count<4 && max>0)
                values=Enumerable.Range(1,4).Select(i=>Math.Max(min,max*i/4)).Distinct().ToList();
            for(int i=0;i<presets.Count;i++)
            {
                var button=presets[i];
                button.Visibility=i<values.Count?Visibility.Visible:Visibility.Collapsed;
                if (i>=values.Count) continue;
                button.Tag=values[i];
                button.Content=values[i]+" "+unit;
            }
            Find<System.Windows.Controls.Primitives.UniformGrid>("Presets").Columns=Math.Max(1,values.Count);
            ready=true;
            Preview();
        }

        void Preview()
        {
            if (!ready) return;
            bool display=state!=null && Maximum>0;
            Text("TargetText",display?target.Value.ToString("0"):"—");
            Text("PctText",display?percent.Value.ToString("0")+"%":"—");
            if (display && state.Driver=="mca")
            {
                double limit=currentMode ? target.Value : (state.Voltage.HasValue && state.Voltage.Value>0 ? target.Value*1000/state.Voltage.Value : 0);
                int index=Array.FindIndex(state.McaSteps,n=>n<=limit && n<=state.MaxMilliAmps);
                Text("Estimate",index<0 ? "暂无可选档位" : "预计第 "+(index+1)+" 档 · "+state.McaSteps[index]+" mA"+
                    (currentMode ? "" : " ≈ "+Reading.Format(state.McaSteps[index]*state.Voltage/1000d,1)+" W"));
            }
            else if (display && (state.Driver=="sic" || state.Driver=="vote") && !currentMode && state.Voltage.GetValueOrDefault()>0)
            {
                int ma=Math.Min(state.MaxMilliAmps,(int)Math.Floor(target.Value*1000d/state.Voltage.Value));
                Text("Estimate","预计上限 "+ma+" mA ≈ "+Reading.Format(ma*state.Voltage/1000d,1)+" W");
            }
            else if (state!=null && state.CurrentDriver)
                Text("Estimate",!display || !state.Voltage.HasValue ? "当前无法估算功率" :
                    currentMode ? "按当前电压估算  ≈  "+Reading.Format(target.Value * state.Voltage / 1000d,2)+" W":
                    "换算限流  ≈  "+Reading.Format(target.Value * 1000d / state.Voltage,0)+" mA");
            foreach(var b in presets)
                b.Style=(Style)Root.FindResource(display && b.Tag!=null && (int)b.Tag==(int)target.Value?"primary":"btn");
        }

        void Trend()
        {
            var values=plot.VisibleRows().Where(r=>r.Power.HasValue).Select(r=>r.Power.Value).ToList();
            Text("TrendText", values.Count==0 ? "均值  —     峰值  —" :
                "均值  "+Reading.Format(values.Average(),2)+" W      峰值  "+Reading.Format(values.Max(),2)+" W");
            plot.InvalidateVisual();
        }

        internal static string[] Rows(IEnumerable<Reading> samples)
        {
            var rows=new List<string>{"采样时间,电量(%),电池侧功率(W),温度(°C),电压(V),有符号电流(A),充电状态"};
            foreach (var p in samples)
                rows.Add(string.Join(",",p.At.ToString("yyyy-MM-dd HH:mm:ss",CultureInfo.InvariantCulture),p.Level,
                    Reading.Format(p.Power,3),Reading.Format(p.Temperature,1),Reading.Format(p.Voltage,3),Reading.Format(p.Current,6),p.Status));
            return rows.ToArray();
        }
        void Export()
        {
            var dialog=new SaveFileDialog{Title="导出最近 1800 个样本",Filter="CSV 文件|*.csv",FileName="ChargeTune-"+DateTime.Now.ToString("yyyyMMdd-HHmmss")+".csv"};
            if (dialog.ShowDialog(window)!=true) return;
            try
            {
                var csv=Rows(plot.Rows);
                File.WriteAllLines(dialog.FileName,csv,new UTF8Encoding(true));
                Notice("已导出 "+(csv.Length-1)+" 条记录。");
            }
            catch (Exception ex) { Notice(ex.Message,true); }
        }

        static string ThermalName(string key)
        {
            switch(key)
            {
                case "cool": return "旧版清凉";
                case "pro": return "旧版均衡";
                case "extreme": return "旧版性能优先";
                case "custom": return "已开启";
                default: return "未开启";
            }
        }
        static string StageText(Reading r)
        {
            if (r.LinkagePaused) return "自定义档已暂停";
            if (r.Thermal=="off" || String.IsNullOrEmpty(r.Thermal)) return "已连接";
            if (!r.Worker) return "自定义档服务未运行";
            return r.Stage=="hot" ? "高温档" : r.Stage=="warm" ? "温热档" :
                   r.Stage=="sensor" ? "等待温度数据" : "温度监测中";
        }

        void OpenThermal()
        {
            if(state==null) return;
            Modal("ThermalPanel",true);
            UpdateLinkage();
            Find<TextBox>("Warm").Text=state.Warm.ToString();
            Find<TextBox>("Hot").Text=state.Hot.ToString();
            Find<TextBox>("WarmCpu").Text=state.WarmCpu.ToString();
            Find<TextBox>("HotCpu").Text=state.HotCpu.ToString();
        }

        void UpdateLinkage()
        {
            string mode=state.RestorePending?"待还原":state.LinkagePaused?"已暂停":state.EclipseBlocks?"受限":state.Thermal=="off"?"":state.Worker?"已启用":"未运行";
            Button("Thermal").Content=mode==""?"自定义档  ›":"自定义档 · "+mode;
            Button("Thermal").ToolTip=state.EclipseBlocks?state.EclipseMessage:"按电池温度调节 CPU 和充电限制";
            if (Find<Border>("ThermalPanel").Visibility!=Visibility.Visible) return;
            bool cpu=state.Cpus>0, charge=state.CanControl, blocked=state.EclipseBlocks;
            Text("LinkageSupport",cpu?(charge?"CPU 限频与限充":"仅 CPU 限频"):charge?"仅限充":"无可调接口");
            string stored=state.RestorePending?"待还原":state.LinkagePaused && state.Thermal=="custom"?"已保存":ThermalName(state.Thermal);
            Text("ThermalState",stored+"  ·  "+StageText(state)+"  ·  "+state.Cpus+" 个 CPU 簇可调  ·  "+Reading.Format(state.Temperature,1)+" °C");
            Show("EclipsePanel",blocked || state.Eclipse=="official" || state.McaMonitor);
            Text("EclipseState","小米专属 Eclipse  ·  "+EclipseName(state.Eclipse));
            Text("EclipseNote",state.EclipseMessage);
            Find<Border>("EclipsePanel").Background=new SolidColorBrush(blocked?Color.FromRgb(255,239,213):Color.FromRgb(227,246,243));
            Text("WarmLimit",!charge?"不可用":state.Driver=="mca"?"按 1500 mA 选档":state.CurrentDriver?"1500 mA":"15 W");
            Text("HotLimit",!charge?"不可用":state.Driver=="mca"?"最低档":state.CurrentDriver?"750 mA":"8 W");
            Find<TextBox>("WarmCpu").IsEnabled=Find<TextBox>("HotCpu").IsEnabled=cpu;
            Find<Grid>("ThermalFields").IsEnabled=!blocked;
            bool can=state.LinkageAvailable;
            Button("ApplyTemp").IsEnabled=can;
            Button("ThermalOff").IsEnabled=state.Thermal!="off" || state.RestorePending;
            Button("ThermalOff").Content=state.RestorePending?"重试还原":"关闭自定义档";
            Text("ThermalHint",state.ThermalWarning ?? (blocked?
                state.LinkagePaused?"关闭自定义档后将停止自动恢复。手动功率设置保持不变。":"手动功率独立设置，支持范围由手机驱动决定。":
                can?"手机重启后自定义档继续生效。关闭自定义档会保留手动功率设置。":
                state.Conflict?"系统已接管充电，请先核对备份。":"需要有效的电池温度与可调接口。"));
        }

        static string EclipseName(string mode)
        {
            switch(mode)
            {
                case "official": return "官方方案";
                case "cool": return "夏日限定";
                case "pro": return "深度定制";
                case "extreme": return "极致性能";
                case "danger": return "丧心病狂";
                case "none": return "未检测到";
                default: return "状态未知";
            }
        }

        internal static string CustomCommand(int warm,int hot,int a,int b)
        {
            if (warm<33 || warm>50 || hot<warm+2 || hot>52 || a<50 || a>95 || b<35 || b>a) return null;
            return "thermal custom "+warm+" "+hot+" "+a+" "+b;
        }

        async Task SetThermal(bool off)
        {
            if (state==null || (!off && !state.LinkageAvailable)) return;
            string command="thermal off";
            if (!off)
            {
                Func<string,int> read=name=> {int v; return Int32.TryParse(Find<TextBox>(name).Text,out v)?v:0;};
                command=CustomCommand(read("Warm"),read("Hot"),read("WarmCpu"),read("HotCpu"));
                if (command==null) { Text("ThermalHint","请检查温度和 CPU 上限是否满足上述范围。"); return; }
            }
            Modal("ThermalPanel",false);
            await Request(command);
        }
    }
}
