using System;
using System.IO;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

internal static class Icon
{
    [STAThread]
    static void Main(string[] args)
    {
        int[] sizes = { 16, 24, 32, 48, 64, 128, 256 };
        using (var output = new BinaryWriter(File.Create(args[0])))
        {
            output.Write((ushort)0);
            output.Write((ushort)1);
            output.Write((ushort)sizes.Length);
            int index = 0;
            long offset = 6 + sizes.Length * 16;
            foreach (int size in sizes)
            {
                var visual = new DrawingVisual();
                using (var ctx = visual.RenderOpen())
                {
                    ctx.PushTransform(new ScaleTransform(size / 36d, size / 36d));
                    var fill = new LinearGradientBrush(Colors.Cyan, Color.FromRgb(105,76,239), 45);
                    fill.GradientStops.Add(new GradientStop(Color.FromRgb(27,102,244),.58));
                    ctx.DrawRoundedRectangle(fill, null, new Rect(0,0,36,36), 10,10);
                    ctx.DrawGeometry(Brushes.White, null, Geometry.Parse("M21,4.5 L8.6,20 H16.9 L14.5,31.5 L27.5,15 H19.2 Z"));
                    ctx.Pop();
                }
                var bitmap = new RenderTargetBitmap(size,size,96,96,PixelFormats.Pbgra32);
                bitmap.Render(visual);
                var encoder = new PngBitmapEncoder();
                encoder.Frames.Add(BitmapFrame.Create(bitmap));
                using (var image = new MemoryStream())
                {
                    encoder.Save(image);
                    output.BaseStream.Position = 6+16*index++;
                    output.Write((byte)size);
                    output.Write((byte)size);
                    output.Write((ushort)0);
                    output.Write((ushort)1);
                    output.Write((ushort)32);
                    output.Write((int)image.Length);
                    output.Write((int)offset);
                    output.BaseStream.Position = offset;
                    output.Write(image.ToArray());
                    offset += image.Length;
                }
            }
        }
    }
}
