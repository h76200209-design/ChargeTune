using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Windows;
using System.Windows.Media;

namespace ChargeTune
{
    internal abstract class Graphic : FrameworkElement
    {
        protected static SolidColorBrush ColorOf(string value)
        {
            return new SolidColorBrush((Color)ColorConverter.ConvertFromString(value));
        }

        protected static LinearGradientBrush Gradient(string start, string end, double angle)
        {
            return new LinearGradientBrush(ColorOf(start).Color, ColorOf(end).Color, angle);
        }

        protected static void Label(DrawingContext dc, string text, double x, double y, double size,
                                    string color, bool bold = false, TextAlignment align = TextAlignment.Center)
        {
            var typeface = new Typeface(new FontFamily("Segoe UI, Microsoft YaHei UI"),
                                        FontStyles.Normal, bold ? FontWeights.Bold : FontWeights.Normal, FontStretches.Normal);
            var f = new FormattedText(text, CultureInfo.CurrentUICulture, FlowDirection.LeftToRight,
                                      typeface, size, ColorOf(color), 1d);
            f.TextAlignment = align;
            dc.DrawText(f,new Point(x,y-f.Height/2));
        }
    }

    internal sealed class LiquidOrb : Graphic
    {
        internal int? Level;

        protected override void OnRender(DrawingContext dc)
        {
            double s = Math.Min(ActualWidth,ActualHeight)/233;
            dc.PushTransform(new MatrixTransform(s,0,0,s,ActualWidth/2-100*s,ActualHeight/2-100*s));
            var center = new Point(100,100);
            var lit = new Pen(ColorOf("#00716E"),2.1);
            var dim = new Pen(ColorOf("#33274752"),2.1);
            for(int n=0;n<60;n++) {
                double a=(n-15)*Math.PI/30, x=Math.Cos(a), y=Math.Sin(a);
                double r=n%5==0 ? 116 : 112;
                dc.DrawLine(n*100 < Level.GetValueOrDefault()*60 ? lit : dim,
                    new Point(100+x*106,100+y*106),new Point(100+x*r,100+y*r));
            }
            var rim = Gradient("#FFFFFF","#56C7C1",53);
            rim.GradientStops.Add(new GradientStop(ColorOf("#64E5C6").Color,.44));
            dc.DrawEllipse(rim,new Pen(ColorOf("#ABFFFFFF"),1.5),center,99,99);
            var clip = new EllipseGeometry(center,94,94);
            dc.PushClip(clip);
            dc.DrawEllipse(Gradient("#127878","#062B38",82),null,center,95,95);
            if (Level.HasValue && Level>0)
            {
                double y = 194-Level.Value*1.88;
                for (int k=0;k<2;k++)
                {
                    double bend = Math.Min(20,Math.Min(y-6,194-y)) * (k==1?1:-1);
                    var g = new StreamGeometry();
                    using (var ctx = g.Open())
                    {
                        ctx.BeginFigure(new Point(-1,y),true,true);
                        ctx.BezierTo(new Point(68,y+bend),new Point(135,y-bend),new Point(201,y),true,true);
                        ctx.LineTo(new Point(201,205),true,false);
                        ctx.LineTo(new Point(-1,205),true,false);
                    }
                    var fill = Gradient("#13B698","#092A3E",90);
                    fill.GradientStops.Add(new GradientStop(ColorOf("#005A60").Color,.62));
                    dc.DrawGeometry(k==0 ? (Brush)ColorOf("#BA85FBDC") : fill,new Pen(ColorOf("#B0C0FFFF"),1.6),g);
                }
                foreach (var p in new[] {new Point(146,141),new Point(157,130),new Point(55,148),new Point(76,166)})
                    if (p.Y > y+9) dc.DrawEllipse(null,new Pen(ColorOf("#8EFFFFFF"),1),p,p.X%4+1,p.X%4+1);
            }
            var sheen = new RadialGradientBrush(Colors.Transparent,ColorOf("#AA8DFDDC").Color);
            sheen.GradientStops.Add(new GradientStop(Color.FromArgb(32,14,59,146),.75));
            dc.DrawEllipse(sheen,new Pen(ColorOf("#C9FFFFFF"),2.5),center,94,94);
            dc.DrawEllipse(Gradient("#83FFFFFF","#00FFFFFF",90),null,new Point(94,37),63,32);
            dc.DrawGeometry(null,new Pen(Brushes.White,4){StartLineCap=PenLineCap.Round,EndLineCap=PenLineCap.Round},
                            Geometry.Parse("M22,60A87,87 0 0 1 78,15"));
            dc.DrawGeometry(null,new Pen(ColorOf("#C181F3D9"),2),Geometry.Parse("M179,138A88,88 0 0 1 92,188"));
            dc.Pop();
            Label(dc,Level.HasValue ? Level.Value.ToString() : "—",90,97,Level==100?46:54,"#FFFFFF",true);
            Label(dc,"%",Level==100?148:134,103,21,"#FFFFFF",true);
            dc.Pop();
        }
    }

    internal sealed class TrendPlot : Graphic
    {
        internal readonly List<Reading> Rows = new List<Reading>();
        internal List<Reading> VisibleRows()
        {
            return Rows.Count==0 ? new List<Reading>() : Rows.Where(r => (Rows.Last().At - r.At).TotalSeconds <= 120).ToList();
        }
        protected override void OnRender(DrawingContext dc)
        {
            double w = ActualWidth-56, h = ActualHeight-35;
            if (w < 1 || h < 1) return;
            var rows=VisibleRows();
            var valid=rows.Where(x=>x.Power.HasValue).ToList();
            double max = valid.Count==0 ? 4 : Math.Max(1, Math.Ceiling(valid.Max(r=>r.Power.Value)*1.15));
            var grid = new Pen(ColorOf("#38265868"),1) { DashStyle = new DashStyle(new[] {4d,4d},0) };
            for (int i=0;i<=4;i++)
            {
                double v = max*(4-i)/4, y=8+i*h/4;
                dc.DrawLine(grid,new Point(40,y),new Point(40+w,y));
                Label(dc,v.ToString("0.##",CultureInfo.InvariantCulture),31,y,12,"#4F696E",false,TextAlignment.Right);
            }
            if (valid.Count==0)
            {
                Label(dc,rows.Count==0 ? "连接手机后显示功率曲线" : "暂无电流或电压读数",w/2+40,h/2+6,14,"#496976");
                return;
            }
            var end = rows.Last().At;
            double scale = Math.Max(20,(end-rows.First().At).TotalSeconds);
            Label(dc,end.AddSeconds(-scale).ToString("HH:mm:ss"),40,h+26,12,"#4F696E",false,TextAlignment.Left);
            Label(dc,end.ToString("HH:mm:ss"),40+w,h+26,12,"#4F696E",false,TextAlignment.Right);
            Point? previous = null;
            var area = Gradient("#420E9583","#00008776",90);
            var line = Gradient("#35C5A9","#00746F",0);
            line.MappingMode = BrushMappingMode.Absolute;
            line.StartPoint = new Point(40,0);
            line.EndPoint = new Point(40+w,0);
            var pen = new Pen(line,3.2);
            pen.StartLineCap = pen.EndLineCap = PenLineCap.Round;
            DateTime last = DateTime.MinValue;
            foreach (Reading r in rows)
            {
                if (!r.Power.HasValue) { previous = null; continue; }
                var p = new Point(40+w*(1-(end-r.At).TotalSeconds/scale),8+h*(1-r.Power.Value/max));
                if (previous.HasValue && (r.At-last).TotalSeconds < 5.5)
                {
                    Point q=previous.Value;
                    var g = new StreamGeometry();
                    using(var f=g.Open())
                    {
                        f.BeginFigure(q,true,true);
                        f.LineTo(p,false,false);
                        f.LineTo(new Point(p.X,h+8),false,false);
                        f.LineTo(new Point(q.X,h+8),false,false);
                    }
                    area.MappingMode=BrushMappingMode.Absolute;
                    area.EndPoint=new Point(0,h);
                    dc.DrawGeometry(area,null,g);
                    dc.DrawLine(pen,q,p);
                }
                else dc.DrawEllipse(ColorOf("#008A7C"),null,p,2.4,2.4);
                previous=p;
                last=r.At;
            }
            if (previous.HasValue)
                dc.DrawEllipse(ColorOf("#087D79"),new Pen(Brushes.White,2.5),previous.Value,5.5,5.5);
        }
    }
}
