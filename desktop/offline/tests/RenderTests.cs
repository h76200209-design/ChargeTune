using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using ChargeTune;

internal static class RenderTests
{
    private static readonly OfflineView View = new OfflineView();
    private static readonly Grid Frame = new Grid { Width = 900, Height = 580, Background = new LinearGradientBrush(Colors.LightCyan, Colors.LightSteelBlue, 30) };
    private static IEnumerable<T> Controls<T>(DependencyObject root)
    {
        for(int i=0; i<VisualTreeHelper.GetChildrenCount(root); i++)
        {
            var elem = VisualTreeHelper.GetChild(root, i);
            if(elem is T) yield return (T)(object)elem;
            foreach(var child in Controls<T>(elem)) yield return child;
        }
    }

    private static void Capture(string name)
    {
        Frame.Measure(new Size(900,580));
        Frame.Arrange(new Rect(0,0,900,580));
        Frame.UpdateLayout();
        var bitmap = new RenderTargetBitmap(900,580,96,96,PixelFormats.Pbgra32);
        bitmap.Render(Frame);
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(bitmap));
        using(var output = File.Create(Path.Combine("build","offlinetest",name + ".png"))) encoder.Save(output);
    }
    private static Button Find(string text)
    {
        return Controls<Button>(Frame).Single(b=>Convert.ToString(b.Content)==text);
    }
    private static void Click(string text)
    {
        var button = Find(text);
        button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Frame.UpdateLayout();
    }

    [STAThread] public static void Main(string[] args)
    {
        var app = new Application();
        var dispatcher = Dispatcher.CurrentDispatcher;
        dispatcher.InvokeAsync(async () => {
            try
            {
                Frame.Children.Add(View);
                Capture("empty");
                await View.LoadImage(Path.Combine(args[0],"xiaomi13pro澎湃三dtbo_b.img"));
                Capture("nuwa");
                var boxes = Controls<TextBox>(Frame).Where(b=>!b.IsReadOnly).ToList();
                boxes[1].Text = "1200";
                Click("预览");
                if(!Find("导出 .img").IsEnabled) throw new Exception("Preview did not enable export");
                Capture("preview");
                boxes[1].Text = "1300";
                if(Find("导出 .img").IsEnabled) throw new Exception("Invalidation failed");
                await View.LoadImage(Path.Combine(args[0],"真我GT7 Pro 17.0.0.111 dtbo.img"));
                Capture("gt7");
                Click("24670");
                Capture("gt7before");
                boxes = Controls<TextBox>(Frame).Where(b=>!b.IsReadOnly).ToList();
                boxes[0].Text = "1500";
                Click("预览");
                Capture("gt7selected");
                if(!Find("导出 .bin").IsEnabled) throw new Exception("Preview did not enable payload");
                Click("24671");
                Capture("gt7next");
                if(Find("导出 .bin").IsEnabled) throw new Exception("Selection invalidation failed");
                Console.WriteLine("PASS WPF load, preview, input invalidation, project selection.");
            }
            catch(Exception ex) { Console.Error.WriteLine(ex); Environment.ExitCode=1; }
            finally { dispatcher.InvokeShutdown(); }
        });
        Dispatcher.Run();
        GC.KeepAlive(app);
    }
}
