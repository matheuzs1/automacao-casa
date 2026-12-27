using System.Drawing;
using System.Drawing.Drawing2D;
using GreeAC.App.Interop;
using GreeAC.Core.Model;
using Microsoft.Win32;

namespace GreeAC.App.Services;

/// <summary>
/// Draws the notification-area glyph in the style of the built-in system icons:
/// a monochrome outline (white on a dark taskbar, near-black on a light one).
/// On: AC unit with airflow. Off: unit only. Disconnected: dimmed unit.
/// </summary>
internal static class TrayIconRenderer
{
    private const int Supersample = 4;

    public static IntPtr Render(AcState state, bool connected)
    {
        var size = Math.Max(16, Win32.GetSystemMetricsForDpi(Win32.SM_CXSMICON, Win32.GetDpiForSystem()));
        var big = size * Supersample;
        var light = TaskbarIsLight();
        var alpha = connected ? 255 : 110;
        var ink = light ? Color.FromArgb(alpha, 26, 26, 26) : Color.FromArgb(alpha, 255, 255, 255);

        using var canvas = new Bitmap(big, big, System.Drawing.Imaging.PixelFormat.Format32bppArgb);
        using (var g = Graphics.FromImage(canvas))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);

            // Designed on a 16x16 grid, like Segoe Fluent icons.
            var u = big / 16f;
            using var pen = new Pen(ink, 1.3f * u) { StartCap = LineCap.Round, EndCap = LineCap.Round, LineJoin = LineJoin.Round };
            using var thin = new Pen(ink, 1.0f * u) { StartCap = LineCap.Round, EndCap = LineCap.Round };

            var showFlow = connected && state.Power;
            var top = showFlow ? 2.2f : 4.5f; // Center the unit vertically when there is no airflow.
            using (var body = RoundedRect(new RectangleF(1.4f * u, top * u, 13.2f * u, 6.2f * u), 2.0f * u))
            {
                g.DrawPath(pen, body);
            }

            g.DrawLine(thin, 4.4f * u, (top + 4.3f) * u, 11.6f * u, (top + 4.3f) * u);

            if (showFlow)
            {
                foreach (var x in new[] { 4.9f, 8f, 11.1f })
                {
                    g.DrawBezier(pen,
                        x * u, 10.6f * u,
                        (x + 1.1f) * u, 11.7f * u,
                        (x - 1.1f) * u, 13.0f * u,
                        x * u, 14.2f * u);
                }
            }
        }

        // Downsample for clean anti-aliased edges at 16-32 px.
        using var icon = new Bitmap(size, size, System.Drawing.Imaging.PixelFormat.Format32bppArgb);
        using (var g = Graphics.FromImage(icon))
        {
            g.InterpolationMode = InterpolationMode.HighQualityBicubic;
            g.PixelOffsetMode = PixelOffsetMode.HighQuality;
            g.Clear(Color.Transparent);
            g.DrawImage(canvas, new Rectangle(0, 0, size, size));
        }

        return icon.GetHicon();
    }

    private static bool TaskbarIsLight()
    {
        using var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
        return key?.GetValue("SystemUsesLightTheme") is int value && value == 1;
    }

    private static GraphicsPath RoundedRect(RectangleF r, float radius)
    {
        var d = radius * 2;
        var path = new GraphicsPath();
        path.AddArc(r.X, r.Y, d, d, 180, 90);
        path.AddArc(r.Right - d, r.Y, d, d, 270, 90);
        path.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
        path.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
        path.CloseFigure();
        return path;
    }
}
