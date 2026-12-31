using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Markup;
using System.Windows.Media;
using Microsoft.Win32;
using ChargeTune.Offline;

namespace ChargeTune
{
    /// <summary>Offline-only editor. It never accesses an attached device or executes a file.</summary>
    public sealed class OfflineView : UserControl
    {
        private static readonly Brush Ink = Paint("#10282F"), Muted = Paint("#526B74"),
            Blue = Paint("#006C68"), Amber = Paint("#9B4B11"), Green = Paint("#00746F");
        private readonly DockPanel layout = new DockPanel();
        private readonly Grid workspace = new Grid();
        private readonly TextBlock status = Label("从电脑读取 DTBO 分区文件，修改后另存副本。", 13, Muted);
        private readonly Button choose;
        private StackPanel fields, preview;
        private readonly Dictionary<string, TextBox> inputs = new Dictionary<string, TextBox>();
        private Button export;
        private DtboImage image;
        private Profile profile;
        private string source;
        private bool working;

        public OfflineView()
        {
            FontFamily = new FontFamily("Microsoft YaHei UI, Microsoft YaHei, Segoe UI");
            Content = layout;
            var header = new DockPanel { Margin = new Thickness(4, 0, 4, 17) };
            choose = ActionButton("选择镜像", true, Browse);
            choose.MinWidth = 128;
            choose.VerticalAlignment = VerticalAlignment.Center;
            Attach(header, choose, Dock.Right);
            var title = new StackPanel { Margin = new Thickness(0, 0, 12, 0) };
            title.Children.Add(Label("离线镜像编辑", 23, Ink, true));
            status.Margin = new Thickness(0, 4, 0, 0);
            status.TextWrapping = TextWrapping.NoWrap;
            status.TextTrimming = TextTrimming.CharacterEllipsis;
            title.Children.Add(status);
            header.Children.Add(title);
            Attach(layout, header, Dock.Top);
            layout.Children.Add(workspace);
            AllowDrop = true;
            PreviewDragOver += OnDrag;
            PreviewDragEnter += OnDrag;
            PreviewDrop += OnDrop;
            ShowEmpty();
        }

        private static Brush Paint(string color)
        {
            var b = (SolidColorBrush)new BrushConverter().ConvertFromString(color);
            b.Freeze();
            return b;
        }

        private static TextBlock Label(string text, double size, Brush color, bool bold = false)
        {
            return new TextBlock {
                Text = text, FontSize = size, Foreground = color, TextWrapping = TextWrapping.Wrap,
                FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal,
                VerticalAlignment = VerticalAlignment.Center
            };
        }

        private static TextBlock Paragraph(string text, Brush color)
        {
            var p = Label(text, 13, color);
            p.Margin = new Thickness(0, 7, 0, 7);
            p.LineHeight = 21;
            return p;
        }

        private static void Attach(DockPanel parent, UIElement element, Dock edge)
        {
            DockPanel.SetDock(element, edge);
            parent.Children.Add(element);
        }

        // Static, application-owned templates only. Data from imported images is always plain text.
        private const string ButtonSkin = @"
<ControlTemplate xmlns='http://schemas.microsoft.com/winfx/2006/xaml/presentation' xmlns:x='http://schemas.microsoft.com/winfx/2006/xaml' TargetType='Button'>
  <Border x:Name='Frame' Background='{TemplateBinding Background}' CornerRadius='17' Padding='10,8'
          BorderThickness='1' BorderBrush='{TemplateBinding BorderBrush}'>
    <ContentPresenter HorizontalAlignment='Center' VerticalAlignment='Center'/>
  </Border>
  <ControlTemplate.Triggers>
    <Trigger Property='IsMouseOver' Value='True'><Setter TargetName='Frame' Property='Opacity' Value='0.8'/></Trigger>
    <Trigger Property='IsPressed' Value='True'><Setter TargetName='Frame' Property='Opacity' Value='0.6'/></Trigger>
    <Trigger Property='IsEnabled' Value='False'><Setter TargetName='Frame' Property='Opacity' Value='0.38'/></Trigger>
    <Trigger Property='IsKeyboardFocused' Value='True'><Setter TargetName='Frame' Property='BorderBrush' Value='#006F74'/></Trigger>
  </ControlTemplate.Triggers>
</ControlTemplate>";

        private static Button ActionButton(string text, bool primary, RoutedEventHandler action)
        {
            var btn = new Button {
                Content = text, MinHeight = 38, Cursor = Cursors.Hand,
                Background = primary ? (Brush)new LinearGradientBrush(Color.FromRgb(9,123,244), Color.FromRgb(67,84,234), 18)
                    : Paint("#CAEEF9F8"),
                Foreground = primary ? Brushes.White : Blue, FontWeight = FontWeights.SemiBold,
                BorderBrush = primary ? Paint("#75FFFFFF") : Paint("#37037573"), FontSize = 14,
                Template = (ControlTemplate)XamlReader.Parse(ButtonSkin)
            };
            btn.Click += action;
            return btn;
        }

        private static Border Card(UIElement child)
        {
            var fill = new LinearGradientBrush(Color.FromArgb(223,255,255,255), Color.FromArgb(164,244,250,255), 60);
            return new Border {
                Background = fill, BorderBrush = Paint("#D6FFFFFF"), BorderThickness = new Thickness(1.2),
                CornerRadius = new CornerRadius(22), Padding = new Thickness(20), Child = child
            };
        }

        private static ScrollViewer Scroll(UIElement child)
        {
            return new ScrollViewer {
                Content = child, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto, PanningMode = PanningMode.VerticalOnly
            };
        }

        private static Border Divider()
        {
            return new Border { Height = 1, Margin = new Thickness(0, 12, 0, 12), Background = Paint("#16244453") };
        }

        private void Column(double share, UIElement child)
        {
            var card = Card(child);
            if (workspace.ColumnDefinitions.Count > 0) card.Margin = new Thickness(14, 0, 0, 0);
            Grid.SetColumn(card, workspace.ColumnDefinitions.Count);
            workspace.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(share, GridUnitType.Star) });
            workspace.Children.Add(card);
        }

        private void ShowEmpty()
        {
            var drop = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
            var symbol = new System.Windows.Shapes.Path {
                Data = Geometry.Parse("M9,2 H25 L37,14 V40 A4,4 0 0 1 33,44 H9 A4,4 0 0 1 5,40 V6 A4,4 0 0 1 9,2 Z M25,2 V14 H37 M21,21 V36 M14,29 L21,36 L28,29"),
                Stroke = Brushes.White, StrokeThickness = 2.3, StrokeLineJoin = PenLineJoin.Round,
                StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round,
                HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center
            };
            drop.Children.Add(new Border {
                Width = 82, Height = 82, CornerRadius = new CornerRadius(27),
                HorizontalAlignment = HorizontalAlignment.Center, Child = symbol, Margin = new Thickness(0,0,0,22),
                Background = new LinearGradientBrush(Color.FromRgb(34,209,232), Color.FromRgb(46,74,238), 62)
            });
            var heading = Label("将 DTBO 镜像拖到这里", 22, Ink, true);
            heading.TextAlignment = TextAlignment.Center;
            drop.Children.Add(heading);
            var sub = Paragraph("支持 .img 和 .bin 文件，最大 64 MiB", Muted);
            sub.TextAlignment = TextAlignment.Center;
            drop.Children.Add(sub);
            var button = ActionButton("从电脑打开", false, Browse);
            button.Width = 152;
            button.Margin = new Thickness(0,15,0,0);
            drop.Children.Add(button);
            Column(1.18, drop);

            var side = new StackPanel { Margin = new Thickness(4,3,4,3) };
            side.Children.Add(Label("支持的镜像", 18, Ink, true));
            side.Children.Add(Paragraph("选择机型导入镜像，程序会核对设备树。", Muted));
            foreach (var model in new[] {
                new[]{"REDMI K90","annibale   ·   P11","MCA 快充"},
                new[]{"REDMI K90 Ultra","warsaw   ·   P12X","MCA 快充"},
                new[]{"小米 13 Pro","nuwa","四档热限流"},
                new[]{"小米 MIX 4","odin","四档热限流"},
                new[]{"一加 Ace 6 至尊版","25815","11 个温区"},
                new[]{"真我 GT7 Pro","24600 / 24671 / 24670","9 个温区"}
            })
            {
                side.Children.Add(new Border {Height=1, Margin=new Thickness(0,8,0,8),Background=Paint("#16244453")});
                var row = new DockPanel { Background=Brushes.Transparent };
                var open=ActionButton(model[2]+"  ›",false,Browse);
                open.Tag=model[1].Split(' ')[0];
                open.FontSize=12;
                open.ToolTip="导入 "+model[0]+" 镜像";
                Attach(row, open, Dock.Right);
                var stack = new StackPanel();
                stack.Children.Add(Label(model[0], 15, Ink, true));
                stack.Children.Add(Label(model[1], 12, Muted));
                row.Children.Add(stack);
                side.Children.Add(row);
            }
            side.Children.Add(Divider());
            side.Children.Add(Paragraph("原文件保持不变。带厂商签名的镜像仅导出未签名载荷，不能直接刷入。", Muted));
            Column(1, Scroll(side));
        }

        private void Message(string text, Brush color)
        {
            status.Text = text;
            status.ToolTip = text;
            status.Foreground = color;
        }

        private void Busy(bool active)
        {
            working = active;
            choose.IsEnabled = workspace.IsEnabled = !active;
            Cursor = active ? Cursors.Wait : Cursors.Arrow;
        }

        private void OnDrag(object sender, DragEventArgs e)
        {
            e.Effects = !working && e.Data.GetDataPresent(DataFormats.FileDrop)
                ? DragDropEffects.Copy : DragDropEffects.None;
            e.Handled = true;
        }

        private async void OnDrop(object sender, DragEventArgs e)
        {
            e.Handled = true;
            if (working || !e.Data.GetDataPresent(DataFormats.FileDrop)) return;
            var paths = e.Data.GetData(DataFormats.FileDrop) as string[];
            if (paths == null || paths.Length != 1) Message("一次只能导入一个 DTBO 文件。", Amber);
            else await LoadImage(paths[0]);
        }

        private async void Browse(object sender, RoutedEventArgs e)
        {
            var dlg = new OpenFileDialog { Title = "选择 DTBO 镜像", Filter = "DTBO 镜像|*.img;*.bin|所有文件|*.*" };
            if (!working && dlg.ShowDialog(Window.GetWindow(this)) == true)
                await LoadImage(dlg.FileName, ((Button)sender).Tag as string);
        }

        internal async Task LoadImage(string path)
        {
            await LoadImage(path,null);
        }

        private async Task LoadImage(string path,string expected)
        {
            if (working) return;
            Busy(true);
            Message("正在核对镜像并读取充电策略…", Blue);
            try
            {
                var loaded = await Task.Run(() => new DtboImage(Binary.ReadFile(path)));
                if (expected!=null && !loaded.Profiles.Any(p=>p.Id==expected ||
                    expected=="24600" && (p.Id=="24671" || p.Id=="24670")))
                    throw new InvalidDataException("该文件识别为 "+loaded.Profiles.First().Name+"，与所选机型不符。");
                image = loaded;
                source = path;
                choose.Content = "更换镜像";
                ShowProfile(image.Profiles.First());
            }
            catch (Exception ex)
            {
                Message("导入失败  ·  " + ex.Message + (image == null ? "" : "  ·  仍显示上一个文件"), Amber);
            }
            finally { Busy(false); }
        }

        private void ShowProfile(Profile selected)
        {
            profile = selected;
            workspace.Children.Clear();
            workspace.ColumnDefinitions.Clear();
            inputs.Clear();
            fields = new StackPanel();
            preview = new StackPanel();
            Message(Path.GetFileName(source) + "    ·    " + (image.FileSize / 1048576d).ToString("0.##") +
                " MiB    ·    " + image.EntryCount + " 个设备树条目", Muted);

            var info = new StackPanel();
            info.Children.Add(Label(profile.Name, 18, Ink, true));
            if (image.Profiles.Count > 1)
            {
                info.Children.Add(Paragraph("选择目标项目号", Muted));
                var tabs = new System.Windows.Controls.Primitives.UniformGrid { Rows = 1 };
                foreach (var p in image.Profiles)
                {
                    var b = ActionButton(p.Id, p == profile, delegate { if (p != profile) ShowProfile(p); });
                    b.FontSize = 12;
                    b.Margin = new Thickness(0,0,2,0);
                    tabs.Children.Add(b);
                }
                info.Children.Add(tabs);
            }
            else info.Children.Add(Paragraph(profile.Id, Blue));
            info.Children.Add(Paragraph("目标条目  " + String.Join("、", profile.Entries.Select(i => "#" + i)), Muted));
            info.Children.Add(Divider());
            info.Children.Add(Label("镜像校验", 14, Ink, true));
            string message;
            switch (image.Integrity.Kind)
            {
                case Integrity.Mtk: message = "检测到联发科证书。仅导出载荷，需重新签名。"; break;
                case Integrity.Signed: message = "检测到 AVB 签名。仅导出载荷，需重新签名。"; break;
                case Integrity.Mismatch: message = "原有 AVB 摘要不符。输出仅供分析。"; break;
                case Integrity.Hash: message = image.AnalysisOnly ? "载荷长度不匹配。输出仅供分析。" : "AVB 摘要一致，无内嵌签名。"; break;
                default: message = image.Bare ? "独立 DTBO 载荷，无 AVB 摘要。另存的 .img 仅供分析。" : "无可验证的摘要。仅导出载荷。"; break;
            }
            info.Children.Add(Paragraph(message, image.AnalysisOnly || image.PayloadOnly ? Amber : Green));
            info.Children.Add(Label("源文件 SHA-256", 12, Muted, true));
            info.Children.Add(HashBox(image.Sha));
            info.Children.Add(Divider());
            if (profile.Quick!=null)
            {
                var q=profile.Quick;
                info.Children.Add(Label(q.Pack.Replace("_","  ·  ").Replace("mah"," mAh").Replace("100w","100 W"),13,Blue,true));
                info.Children.Add(Paragraph("只下调电流与协议上限，保留原温区、电压和停充条件。",Muted));
                if (q.Shared) info.Children.Add(Paragraph("共享镜像仅编辑 P12X 主配置，其他机型的覆盖表保持原样。",Amber));
                if (q.Tables.Any(t=>t.Field.Name=="temp_para"))
                    info.Children.Add(Paragraph("当前镜像使用合并快充表，高温目标仅应用到分温区表。",Amber));
                foreach(var t in q.Tables)
                {
                    var values=new StackPanel();
                    foreach(var r in t.Rows)
                        values.Children.Add(Label(r.Low+"–"+r.High+" °C  ·  "+(r.Ma==0?"停充":r.Ma+" mA  ·  "+r.Mv+" mV"),12,Muted));
                    info.Children.Add(new Expander { Header=Label(t.Title,12,Blue), Content=values,
                        Foreground=Blue, Margin=new Thickness(0,5,0,0), FontSize=12 });
                }
            }
            else if (profile.Xiaomi)
                info.Children.Add(Paragraph("档位必须逐档递减，最高不超过原第一档。提高后续档位会减弱热限流，可能导致电池过热。", Amber));
            else
            {
                info.Children.Add(Paragraph("按各电芯的原值分别限流，保留停充区与浮充电压。", Muted));
                foreach (var table in profile.Batteries)
                    info.Children.Add(BatteryRows(table));
            }
            Column(.93, Scroll(info));
            BuildInputs();
            Column(1.15, Scroll(fields));
            var results = new DockPanel();
            var actionRow = new System.Windows.Controls.Primitives.UniformGrid { Rows = 1, Margin = new Thickness(0, 12, 0, 0) };
            var review = ActionButton("预览", false, Review);
            review.Margin = new Thickness(0, 0, 6, 0);
            export = ActionButton("导出 " + image.Extension, true, Save);
            actionRow.Children.Add(review);
            actionRow.Children.Add(export);
            Attach(results, actionRow, Dock.Bottom);
            Attach(results, Label("改动预览", 18, Ink, true), Dock.Top);
            results.Children.Add(Scroll(preview));
            Column(1, results);
            InvalidatePreview();
        }

        private static TextBox HashBox(string hash)
        {
            var box = new TextBox {
                Text = hash, IsReadOnly = true, FontFamily = new FontFamily("Consolas"), FontSize = 12,
                BorderThickness = new Thickness(0), Foreground = Muted, Background = Brushes.Transparent,
                TextWrapping = TextWrapping.Wrap, Padding = new Thickness(0, 3, 0, 0)
            };
            AutomationProperties.SetName(box, "SHA-256");
            return box;
        }

        private static Expander BatteryRows(BatteryTable table)
        {
            var values = new StackPanel();
            var t = table.Temperatures;
            for (int i = 0; i < table.Voltage.Length; i++)
            {
                string range = i == 0 ? "< " + t[0] / 10 : i == t.Length ? "≥ " + t.Last() / 10 :
                    t[i - 1] / 10 + "–" + t[i] / 10;
                values.Children.Add(Label(range + " °C   ·   " + table.Wired[0].Values[i] + " mA   ·   " +
                    table.Voltage[i] + " mV", 12, Muted));
            }
            return new Expander {
                Header = Label("#" + table.Entry + "   " + table.Variant + "  ·  亮屏", 12, Blue),
                Margin = new Thickness(0, 5, 0, 0), Foreground = Blue, FontSize = 12, Content = values
            };
        }

        private void BuildInputs()
        {
            if(profile.Quick==null)
            {
                fields.Children.Add(Label(profile.Xiaomi ? "热限流档位" : "温区与协议", 18, Ink, true));
                fields.Children.Add(Paragraph(profile.Xiaomi ? "输入目标电流，留空保留原值。" : "仅降低上限。留空保留原值。", Muted));
            }
            if (profile.Quick!=null)
            {
                var q=profile.Quick;
                fields.Children.Add(Label("快充与温区",18,Ink,true));
                fields.Children.Add(Paragraph("常温和高温功率沿用旧版 +10 W 补偿，按各区电压换算电流。留空保留原值。",Muted));
                AddInput("常温功率","1–70 W","W");
                AddInput("高温功率","1–70 W","W");
                AddInput("降功率起点","30–"+q.HotEnd+" °C，默认 "+Math.Min(45,q.HotEnd),"°C");
                fields.Children.Add(Paragraph("起点向下取整到原温区下界，预览中显示实际起点。",Muted));
                fields.Children.Add(Divider());
                var top=new DockPanel();
                if(q.MaxPower==100 && q.MaxCurrent==17600)
                {
                    var preset=ActionButton("降 10 W",false,delegate { FillPreset(); });
                    preset.FontSize=13;
                    preset.ToolTip="填入 90 W 协议功率与 15400 mA 上限，清空其他目标并预览";
                    Attach(top,preset,Dock.Right);
                }
                top.Children.Add(Label("独立限值",16,Ink,true));
                fields.Children.Add(top);
                AddInput("协议功率","上限 "+q.MaxPower+" W","W");
                AddInput("快充电流","上限 "+q.MaxCurrent+" mA","mA");
                AddInput("第三方 PPS","上限 "+q.MaxPps+" mA","mA");
                if(q.MaxInput>0) AddInput("PPS 输入","上限 "+q.MaxInput+" mA","mA");
                if(q.MaxBattery>0) AddInput("PPS 电池","上限 "+q.MaxBattery+" mA","mA");
                fields.Children.Add(Paragraph("独立限值不加补偿。"+(q.Pps?"已检测到第三方 PPS 标记。":"未检测到第三方 PPS 开启标记，调整上限不会开启协议。"),Muted));
            }
            else if (profile.Xiaomi)
            {
                int[] values = profile.Currents;
                for (int i = 0; i < values.Length; i++)
                    AddInput("档位 " + (i + 1), "原值 " + values[i] + " mA", "mA");
            }
            else
            {
                AddInput("有线电流", "全温区上限", "mA");
                AddInput("高温电流", "高温区上限", "mA");
                AddInput("高温起点", "默认 45 °C", "°C");
                fields.Children.Add(Paragraph("起点可选 " + String.Join("、", profile.Thresholds) + " °C", Muted));
                foreach (var key in new[] {"PD", "QC", "PPS", "UFCS"})
                {
                    var values = profile.Batteries.Select(b => b.Protocols[key].Values[0]).Distinct();
                    AddInput(key, "原值 " + String.Join(" / ", values) + " mA", "mA");
                }
            }
            var clear = ActionButton("清空目标", false, delegate {
                foreach (var box in inputs.Values) box.Clear();
            });
            clear.Margin = new Thickness(0, 14, 0, 0);
            fields.Children.Add(clear);
        }

        private void AddInput(string key, string hint, string unit)
        {
            var row = new DockPanel { Margin = new Thickness(0, 6, 3, 6) };
            var caption = Label(unit, 12, Muted);
            caption.Width = 35;
            caption.TextAlignment = TextAlignment.Right;
            Attach(row, caption, Dock.Right);
            var input = new TextBox {
                FontSize = 15, FontWeight = FontWeights.SemiBold, Foreground = Ink, Background = Brushes.Transparent,
                TextAlignment = TextAlignment.Center, VerticalContentAlignment = VerticalAlignment.Center,
                BorderThickness = new Thickness(0), MaxLength = 12, ToolTip = key + " (" + unit + ")"
            };
            AutomationProperties.SetName(input, key + " (" + unit + ")");
            var border = new Border {
                Width = 82, Height = 36, Background = Paint("#CEFFFFFF"), BorderBrush = Paint("#46367275"),
                BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(12), Child = input
            };
            input.GotKeyboardFocus += delegate { border.BorderBrush = Blue; };
            input.LostKeyboardFocus += delegate { border.BorderBrush = Paint("#46367275"); };
            input.TextChanged += delegate { InvalidatePreview(); };
            inputs.Add(key, input);
            Attach(row, border, Dock.Right);
            var title = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            title.Children.Add(Label(key, 14, Ink, true));
            title.Children.Add(Label(hint, 12, Muted));
            row.Children.Add(title);
            fields.Children.Add(row);
        }

        internal void FillPreset()
        {
            foreach(var input in inputs.Values) input.Clear();
            foreach(var pair in profile.Quick.ReduceTen()) inputs[pair.Key].Text=pair.Value;
            Review(null,null);
        }

        private void InvalidatePreview()
        {
            export.IsEnabled = false;
            preview.Children.Clear();
            preview.Children.Add(Paragraph("填写目标值后，点击下方“预览”核对变更。编辑过程中不会改动源文件。", Muted));
            if (image.PayloadOnly || image.AnalysisOnly)
                preview.Children.Add(Paragraph("输出文件仅供离线分析，请勿直接刷入。", Amber));
        }

        private Dictionary<string,string> InputSnapshot()
        {
            return inputs.ToDictionary(pair => pair.Key, pair => pair.Value.Text);
        }

        private void Review(object sender, RoutedEventArgs e)
        {
            preview.Children.Clear();
            export.IsEnabled = false;
            try
            {
                var snapshot=InputSnapshot();
                var changes = profile.Plan(snapshot);
                preview.Children.Add(Paragraph(changes.Count + " 项属性  ·  " + changes.Sum(c => c.Count) + " 处数值", Blue));
                if(profile.Quick!=null)
                {
                    var q=profile.Quick;
                    foreach(string key in new[]{"常温功率","高温功率"})
                    {
                        var w=Profile.Number(snapshot,key,1,70);
                        if(w.HasValue) preview.Children.Add(Paragraph(key+"  "+w+" + 10 → "+(w+10)+" W",Blue));
                    }
                    if(!String.IsNullOrWhiteSpace(snapshot["高温功率"]))
                    {
                        int requested=Profile.Number(snapshot,"降功率起点",30,q.HotEnd)??Math.Min(45,q.HotEnd);
                        preview.Children.Add(Paragraph("设定 "+requested+" °C，按原温区最早从 "+q.HotStart(requested)+" °C 限流。",Amber));
                    }
                    if(image.AnalysisOnly || image.PayloadOnly) preview.Children.Add(Paragraph("仅供离线分析，请勿直接刷入。",Amber));
                }
                foreach (var change in changes)
                {
                    preview.Children.Add(Divider());
                    preview.Children.Add(Label(change.Label, 13, Ink, true));
                    var table=profile.Quick==null ? null : profile.Quick.Tables.Find(t=>t.Field==change.Field);
                    if(table==null)
                        preview.Children.Add(Paragraph(change.Before + "  →  " + change.After + " "+change.Unit, Muted));
                    else for(int i=0;i<table.Rows.Count;i++)
                    {
                        var r=table.Rows[i];
                        if (r.Ma!=change.Values[i])
                            preview.Children.Add(Paragraph(r.Low+"–"+r.High+" °C    "+r.Ma+" → "+change.Values[i]+" mA",Muted));
                    }
                }
                export.IsEnabled = true;
            }
            catch (InvalidDataException ex) { preview.Children.Add(Paragraph(ex.Message, Amber)); }
        }

        private async void Save(object sender, RoutedEventArgs e)
        {
            if (working || !export.IsEnabled) return;
            var dlg = new SaveFileDialog {
                Title = "另存新文件，不覆盖原件", Filter = "DTBO |*" + image.Extension, DefaultExt = image.Extension,
                FileName = "dtbo_" + profile.Id + (image.PayloadOnly ? "_需重签" : image.AnalysisOnly ? "_仅供分析" : "_patched") + image.Extension
            };
            if (dlg.ShowDialog(Window.GetWindow(this)) != true) return;
            var snapshot = InputSnapshot();
            string path = dlg.FileName;
            Busy(true);
            Message("正在校验原件、生成结果并读回核对…", Blue);
            try
            {
                string sha = await Task.Run(() => image.Export(source, path, profile, snapshot));
                Message("已导出并校验  ·  " + Path.GetFileName(path), Green);
                preview.Children.Clear();
                preview.Children.Add(Paragraph("文件已保存，SHA-256 校验一致。", Green));
                preview.Children.Add(HashBox(sha));
                preview.Children.Add(Paragraph(path, Muted));
                if (image.PayloadOnly || image.AnalysisOnly)
                    preview.Children.Add(Paragraph("仅供分析，请勿直接刷入。", Amber));
                export.IsEnabled = false;
            }
            catch (Exception ex) { Message("导出失败  ·  " + ex.Message, Amber); }
            finally { Busy(false); }
        }
    }
}
