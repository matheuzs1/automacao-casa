using System.Numerics;
using GreeAC.App.Interop;
using GreeAC.App.Services;
using GreeAC.Core;
using GreeAC.Core.Model;
using Microsoft.UI;
using Microsoft.UI.Composition;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Hosting;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Markup;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;
using Microsoft.UI.Xaml.Shapes;
using Windows.Foundation;
using Windows.Graphics;
using Windows.UI;
using Path = System.IO.Path;

namespace GreeAC.App;

public sealed partial class MainWindow : Window
{
    private const int WidthDip = 380;
    private const int HeightDip = 646;
    private static readonly TimeSpan TemperatureDebounce = TimeSpan.FromMilliseconds(350);

    // Dial geometry (canvas 248x248): a 270° arc open at the bottom.
    private const double DialCenter = 124;
    private const double DialRadius = 104;
    private const double DialStart = 135;
    private const double DialSweep = 270;

    private static readonly AcMode[] ModeOrder = [AcMode.Cool, AcMode.Heat, AcMode.Dry, AcMode.Fan, AcMode.Auto];

    private readonly AcController _controller;
    private readonly DispatcherQueue _ui;
    private readonly DispatcherQueueTimer _tempDebounce;
    private readonly DispatcherQueueTimer _statusReset;
    private readonly IntPtr _hwnd;
    private readonly Compositor _compositor;
    private readonly CompositionEasingFunction _decelerate;
    private readonly bool _animations = new Windows.UI.ViewManagement.UISettings().AnimationsEnabled;

    private readonly Dictionary<AcMode, (Button Button, Microsoft.UI.Xaml.Shapes.Path Icon, TextBlock Label)> _modeButtons = [];
    private readonly List<Border> _fanBars = [];
    private readonly List<Line> _ticks = [];
    private readonly Dictionary<ToggleButton, (Border Fill, Panel Content)> _toggleFills = [];
    private Border _fanAutoPill = null!;
    private TextBlock _fanAutoText = null!;

    private bool _updating;
    private bool _allowClose;
    private bool _everConnected;
    private bool _pulseRunning;
    private bool _cometRunning;
    private bool _glowRunning;
    private double _cometPeriod;
    private int _pendingTemperature;
    private bool _temperaturePending;
    private int _shownDigits = -1;
    private TextBlock _digitsFront;
    private TextBlock _digitsBack;
    private Color _modeColor;
    private AcMode _pillMode = (AcMode)(-1);
    private DateTime _lastAutoHideUtc = DateTime.MinValue;

    private double _dialShown = double.NaN;
    private double _dialTarget;
    private bool _dialAnimating;
    private bool _dragging;
    private TimeSpan _lastFrame;
    private int _litTicks = -1;

    public MainWindow(AcController controller)
    {
        _controller = controller;
        InitializeComponent();

        _ui = DispatcherQueue.GetForCurrentThread();
        _hwnd = WinRT.Interop.WindowNative.GetWindowHandle(this);
        _compositor = ElementCompositionPreview.GetElementVisual(Root).Compositor;
        _decelerate = _compositor.CreateCubicBezierEasingFunction(new Vector2(0.1f, 0.9f), new Vector2(0.2f, 1f));
        _digitsFront = DigitsA;
        _digitsBack = DigitsB;
        _modeColor = ModeBrush.Color;
        ShareModeBrush();

        _tempDebounce = _ui.CreateTimer();
        _tempDebounce.Interval = TemperatureDebounce;
        _tempDebounce.IsRepeating = false;
        _tempDebounce.Tick += (_, _) => CommitTemperature();

        _statusReset = _ui.CreateTimer();
        _statusReset.Interval = TimeSpan.FromSeconds(3);
        _statusReset.IsRepeating = false;
        _statusReset.Tick += (_, _) => RenderStatus(_controller.Status);

        ConfigureWindow();
        BuildDial();
        BuildModeBar();
        BuildFanBar();
        BuildSwingMenu();
        BuildToggleFills();
        PrepareVisuals();

        _controller.StateChanged += (_, state) => _ui.TryEnqueue(() => Render(state));
        _controller.StatusChanged += (_, status) => _ui.TryEnqueue(() => RenderStatus(status));
        _controller.CommandFailed += (_, _) => _ui.TryEnqueue(OnCommandFailed);

        Render(_controller.State);
        RenderStatus(_controller.Status);
    }

    private double Scale => Win32.GetDpiForWindow(_hwnd) / 96.0;

    private SolidColorBrush ModeBrush => (SolidColorBrush)Root.Resources["ModeBrush"];

    private SolidColorBrush TrackBrush => (SolidColorBrush)Root.Resources["TrackBrush"];

    private bool IsVisible => AppWindow.IsVisible;

    // ───────────────────────────── Window: flyout presentation ─────────────────────────────

    private void ConfigureWindow()
    {
        // Presented like a Windows 11 flyout (Quick Settings): no caption, no taskbar
        // button, not in Alt+Tab, always on top, dismissed when it loses focus.
        var presenter = OverlappedPresenter.Create();
        presenter.IsResizable = false;
        presenter.IsMaximizable = false;
        presenter.IsMinimizable = false;
        presenter.IsAlwaysOnTop = true;
        presenter.SetBorderAndTitleBar(true, false);
        AppWindow.SetPresenter(presenter);
        AppWindow.IsShownInSwitchers = false;
        Win32.RoundCorners(_hwnd);

        var icon = Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcon.ico");
        if (File.Exists(icon))
        {
            AppWindow.SetIcon(icon);
        }

        AppWindow.Resize(new SizeInt32((int)(WidthDip * Scale), (int)(HeightDip * Scale)));

        // Alt+F4 only hides: the app lives in the notification area.
        AppWindow.Closing += (_, e) =>
        {
            if (!_allowClose)
            {
                e.Cancel = true;
                HideWindow();
            }
        };

        // Light dismiss: clicking anywhere else closes the panel.
        Activated += (_, e) =>
        {
            if (e.WindowActivationState == WindowActivationState.Deactivated && IsVisible)
            {
                _lastAutoHideUtc = DateTime.UtcNow;
                HideWindow();
            }
        };

        Root.KeyDown += OnRootKeyDown;
    }

    /// <summary>
    /// The checked visual state of ToggleButton snapshots its brush when the state is
    /// entered, so it would not follow the animated mode color. Make that plate
    /// transparent and paint our own fill (see <see cref="SetToggle"/>) with the live ModeBrush.
    /// </summary>
    private void ShareModeBrush()
    {
        var clear = new SolidColorBrush(Colors.Transparent);
        foreach (var key in new[] { "ToggleButtonBackgroundChecked", "ToggleButtonBackgroundCheckedPointerOver", "ToggleButtonBackgroundCheckedPressed" })
        {
            Root.Resources[key] = clear;
        }
    }

    /// <summary>Opens the panel above the notification area, right-aligned like Quick Settings.</summary>
    public void ShowFlyout()
    {
        Win32.GetCursorPos(out var cursor);
        var area = DisplayArea.GetFromPoint(new PointInt32(cursor.X, cursor.Y), DisplayAreaFallback.Primary);
        var work = area.WorkArea;
        var outer = area.OuterBounds;
        var size = new SizeInt32((int)(WidthDip * Scale), (int)(HeightDip * Scale));
        var margin = (int)(12 * Scale);

        var x = work.X + work.Width - size.Width - margin;
        var taskbarOnTop = work.Y > outer.Y;
        var y = taskbarOnTop ? work.Y + margin : work.Y + work.Height - size.Height - margin;
        AppWindow.MoveAndResize(new RectInt32(x, y, size.Width, size.Height));

        AppWindow.Show(true);
        Activate();
        Win32.SetForegroundWindow(_hwnd);

        // Programmatic focus: keyboard works (Esc, arrows) without a focus ring on open.
        PowerButton.Focus(FocusState.Programmatic);
        OnShown();
    }

    /// <summary>Tray click: open, or close if open. Ignores the click that just dismissed it.</summary>
    public void Toggle()
    {
        if (IsVisible)
        {
            HideWindow();
        }
        else if ((DateTime.UtcNow - _lastAutoHideUtc).TotalMilliseconds > 400)
        {
            ShowFlyout();
        }
    }

    public void HideWindow()
    {
        AppWindow.Hide();
        _controller.PollInterval = AcController.IdlePollInterval;
        ApplyMotion(_controller.State);
    }

    public void CloseForReal()
    {
        _allowClose = true;
        Close();
    }

    private void OnShown()
    {
        _controller.PollInterval = TimeSpan.FromSeconds(4);
        _controller.RefreshNow();
        ApplyMotion(_controller.State);
        PlayEntrance();
    }

    // ───────────────────────────── Build ─────────────────────────────

    private void BuildDial()
    {
        TrackArc.Data = Arc(DialStart, DialStart + DialSweep, DialRadius);
        CometArc.Data = Arc(200, 270, DialRadius - 22);

        for (var i = 0; i <= AcState.MaxTemperature - AcState.MinTemperature; i++)
        {
            var angle = DialStart + (DialSweep * i / (AcState.MaxTemperature - AcState.MinTemperature));
            var inner = PolarPoint(angle, DialRadius + 12);
            var outer = PolarPoint(angle, DialRadius + (i % 2 == 0 ? 17 : 15));
            var tick = new Line
            {
                X1 = inner.X, Y1 = inner.Y, X2 = outer.X, Y2 = outer.Y,
                StrokeThickness = 1.5,
                StrokeStartLineCap = PenLineCap.Round,
                StrokeEndLineCap = PenLineCap.Round,
                Stroke = TrackBrush,
            };
            _ticks.Add(tick);
            TickLayer.Children.Add(tick);
        }
    }

    private void BuildModeBar()
    {
        StyleSegmentHost(ModeBar);
        ModePill.SetValue(Grid.ColumnSpanProperty, 5);

        for (var i = 0; i < ModeOrder.Length; i++)
        {
            var mode = ModeOrder[i];
            var icon = new Microsoft.UI.Xaml.Shapes.Path
            {
                Data = IconGeometry(mode),
                Width = 16,
                Height = 16,
                Stretch = Stretch.Uniform,
                StrokeThickness = 1.4,
                StrokeStartLineCap = PenLineCap.Round,
                StrokeEndLineCap = PenLineCap.Round,
                StrokeLineJoin = PenLineJoin.Round,
                HorizontalAlignment = HorizontalAlignment.Center,
            };
            if (mode == AcMode.Dry)
            {
                icon.StrokeThickness = 1.3;
            }

            var label = new TextBlock { Text = ShortName(mode), FontSize = 11, HorizontalAlignment = HorizontalAlignment.Center };
            var button = new Button
            {
                Style = (Style)Application.Current.Resources["SegmentButtonStyle"],
                Content = new StackPanel { Spacing = 4, VerticalAlignment = VerticalAlignment.Center, Children = { icon, label } },
            };
            AutomationProperties.SetName(button, ModePalette.Name(mode));
            Grid.SetColumn(button, i);
            button.Click += (_, _) => Send(AcCommand.Mode(mode));
            ModeBar.Children.Add(button);
            _modeButtons[mode] = (button, icon, label);
            AttachPressSpring(button);
        }

        ModeBar.SizeChanged += (_, _) => PlaceModePill(_controller.State.Mode, animate: false);
    }

    private void BuildFanBar()
    {
        StyleSegmentHost(FanBar);

        _fanAutoText = new TextBlock { Text = "Auto", FontSize = 11, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold };
        _fanAutoPill = new Border
        {
            CornerRadius = new CornerRadius(8),
            Background = ModeBrush,
            Opacity = 0,
        };
        _fanAutoText.Margin = new Thickness(9, 4, 9, 5);
        var autoContent = new Grid { Children = { _fanAutoPill, _fanAutoText } };
        var auto = new Button { Style = (Style)Application.Current.Resources["SegmentButtonStyle"], Height = 36, Padding = new Thickness(2), Content = autoContent, Margin = new Thickness(0, 0, 6, 0) };
        AutomationProperties.SetName(auto, "Ventilação automática");
        auto.Click += (_, _) => Send(AcCommand.Fan(FanSpeed.Auto));
        FanButtons.Children.Add(auto);
        AttachPressSpring(auto);

        for (var level = 1; level <= 5; level++)
        {
            var speed = (FanSpeed)level;
            var bar = new Border
            {
                Width = 6,
                Height = 6 + (level * 4),
                CornerRadius = new CornerRadius(3),
                VerticalAlignment = VerticalAlignment.Bottom,
                Margin = new Thickness(0, 0, 0, 7),
                Background = ModeBrush,
                Opacity = 0.22,
            };
            var button = new Button { Style = (Style)Application.Current.Resources["SegmentButtonStyle"], Width = 22, Height = 40, Padding = new Thickness(0), Content = bar, VerticalContentAlignment = VerticalAlignment.Stretch };
            AutomationProperties.SetName(button, $"Ventilação {ModePalette.Name(speed)}");
            button.Click += (_, _) => Send(AcCommand.Fan(speed));
            FanButtons.Children.Add(button);
            _fanBars.Add(bar);
            AttachPressSpring(button);
        }
    }

    private void BuildSwingMenu()
    {
        foreach (var swing in Enum.GetValues<VerticalSwing>())
        {
            var item = new RadioMenuFlyoutItem { Text = ModePalette.Name(swing), GroupName = "swing", Tag = swing };
            item.Click += (_, _) => Send(AcCommand.Swing(swing));
            SwingMenu.Items.Add(item);
            if (swing == VerticalSwing.FullSwing)
            {
                SwingMenu.Items.Add(new MenuFlyoutSeparator());
            }
        }
    }

    /// <summary>
    /// Puts a ModeBrush fill under each toggle's content, faded in when checked.
    /// (BrushTransition would snapshot the color and miss later mode-color animations.)
    /// </summary>
    private void BuildToggleFills()
    {
        foreach (var tile in new[] { TurboTile, QuietTile, SleepTile, SwingTile, LightTile, HealthTile, XFanTile, SaveTile })
        {
            var content = (Panel)tile.Content;
            content.HorizontalAlignment = HorizontalAlignment.Center;
            content.VerticalAlignment = VerticalAlignment.Center;
            tile.Content = null;
            var fill = new Border { CornerRadius = new CornerRadius(9), Background = ModeBrush, Opacity = 0 };
            var host = new Grid { Children = { fill, content } };
            tile.Padding = new Thickness(0);
            tile.HorizontalContentAlignment = HorizontalAlignment.Stretch;
            tile.VerticalContentAlignment = VerticalAlignment.Stretch;
            tile.Content = host;
            _toggleFills[tile] = (fill, content);
        }

        var glyph = (FontIcon)PowerButton.Content;
        PowerButton.Content = null;
        var powerContent = new Grid { Children = { glyph } };
        var powerFill = new Border { CornerRadius = new CornerRadius(22), Background = ModeBrush, Opacity = 0 };
        PowerButton.HorizontalContentAlignment = HorizontalAlignment.Stretch;
        PowerButton.VerticalContentAlignment = VerticalAlignment.Stretch;
        PowerButton.Content = new Grid { Children = { powerFill, powerContent } };
        _toggleFills[PowerButton] = (powerFill, powerContent);
    }

    /// <summary>Sets a toggle's state and paints it: mode color + white content when on.</summary>
    private void SetToggle(ToggleButton toggle, bool isChecked)
    {
        toggle.IsChecked = isChecked;
        if (!_toggleFills.TryGetValue(toggle, out var parts))
        {
            return;
        }

        FadeTo(parts.Fill, isChecked ? 1 : 0);
        var foreground = isChecked
            ? new SolidColorBrush(Colors.White)
            : (Brush)Application.Current.Resources["TextFillColorPrimaryBrush"];
        foreach (var child in parts.Content.Children)
        {
            switch (child)
            {
                case FontIcon icon:
                    icon.Foreground = foreground;
                    break;
                case TextBlock text:
                    text.Foreground = foreground;
                    break;
            }
        }
    }

    /// <summary>Subtle hover/press plates for transparent segment buttons (no gray slab over the pill).</summary>
    private static void StyleSegmentHost(FrameworkElement host)
    {
        host.Resources["ButtonBackgroundPointerOver"] = new SolidColorBrush(Color.FromArgb(0x14, 0x80, 0x80, 0x80));
        host.Resources["ButtonBackgroundPressed"] = new SolidColorBrush(Color.FromArgb(0x24, 0x80, 0x80, 0x80));
        host.Resources["ButtonBorderBrushPointerOver"] = new SolidColorBrush(Colors.Transparent);
        host.Resources["ButtonBorderBrushPressed"] = new SolidColorBrush(Colors.Transparent);
    }

    private Geometry IconGeometry(AcMode mode)
    {
        var key = mode switch
        {
            AcMode.Cool => "IconCool",
            AcMode.Heat => "IconHeat",
            AcMode.Dry => "IconDry",
            AcMode.Fan => "IconFan",
            _ => "IconAuto",
        };
        return (Geometry)XamlBindingHelper.ConvertValue(typeof(Geometry), (string)Root.Resources[key]);
    }

    private static string ShortName(AcMode mode) => mode switch
    {
        AcMode.Cool => "Frio",
        AcMode.Heat => "Quente",
        AcMode.Dry => "Seco",
        AcMode.Fan => "Ventilar",
        _ => "Auto",
    };

    // ───────────────────────────── Rendering ─────────────────────────────

    private void Render(AcState s)
    {
        _updating = true;
        try
        {
            SetToggle(PowerButton, s.Power);
            RoomText.Text = s.RoomTemperature is int room ? $"Ambiente {room}°" : "Ambiente --°";
            ReadoutModeIcon.Data = IconGeometry(s.Mode);

            if (!_temperaturePending && !_dragging)
            {
                ShowDigits(s.TargetTemperature);
                AnimateDialTo(s.TargetTemperature);
            }

            var tempEnabled = s.TargetTemperatureAvailable;
            MinusButton.IsEnabled = tempEnabled;
            PlusButton.IsEnabled = tempEnabled;

            // Mode bar.
            foreach (var (mode, parts) in _modeButtons)
            {
                parts.Button.IsEnabled = mode != AcMode.Heat || s.CanHeat;
            }

            PlaceModePill(s.Mode, animate: _pillMode >= 0);
            RecolorModeButtons(s.Mode);

            // Fan.
            FanValue.Text = s.Turbo ? "Turbo" : s.Quiet ? "Silenciosa" : ModePalette.Name(s.Fan);
            var isAuto = s.Fan == FanSpeed.Auto && !s.Turbo && !s.Quiet;
            FadeTo(_fanAutoPill, isAuto ? 1 : 0);
            _fanAutoText.Foreground = isAuto ? new SolidColorBrush(Colors.White) : (Brush)Application.Current.Resources["TextFillColorSecondaryBrush"];
            var lit = s.Turbo ? 5 : s.Quiet ? 1 : (int)s.Fan;
            for (var i = 0; i < _fanBars.Count; i++)
            {
                FadeTo(_fanBars[i], i < lit ? 1 : 0.22);
            }

            // Tiles.
            SetToggle(TurboTile, s.Turbo);
            TurboTile.IsEnabled = s.TurboAvailable;
            SetToggle(QuietTile, s.Quiet);
            SetToggle(SleepTile, s.Sleep);
            SetToggle(SwingTile, s.SwingVertical == VerticalSwing.FullSwing);
            SwingLabel.Text = s.SwingVertical is VerticalSwing.Off or VerticalSwing.FullSwing ? "Oscilar" : ModePalette.Name(s.SwingVertical);
            SetToggle(LightTile, s.Light);
            SetToggle(HealthTile, s.Health);
            SetToggle(XFanTile, s.XFan);
            SetToggle(SaveTile, s.PowerSave);
            foreach (var item in SwingMenu.Items.OfType<RadioMenuFlyoutItem>())
            {
                item.IsChecked = item.Tag is VerticalSwing v && v == s.SwingVertical;
            }

            // Off: everything stays usable (the unit accepts settings while off) but recedes.
            var dim = s.Power ? 1.0 : 0.55;
            FadeTo(ModeBar, dim);
            FadeTo(FanBar, dim);
            FadeTo(Tiles, dim);
            FadeTo(Readout, s.Power ? 1.0 : 0.7);

            AnimateModeColor(s.Power ? ModePalette.For(s.Mode) : ModePalette.Off);
            ApplyMotion(s);
            if (_controller.Status == ConnectionStatus.Connected && !_statusReset.IsRunning)
            {
                StatusText.Text = Subtitle(s, _temperaturePending ? _pendingTemperature : s.TargetTemperature);
            }
        }
        finally
        {
            _updating = false;
        }
    }

    private static string Subtitle(AcState s, int target)
    {
        if (!s.Power)
        {
            return "Desligado";
        }

        return s.Mode switch
        {
            AcMode.Fan => "Ventilando",
            AcMode.Auto => $"Automático · {target}°",
            _ => $"{ModePalette.Action(s.Mode)} até {target}°",
        };
    }

    private void RenderStatus(ConnectionStatus status)
    {
        if (status == ConnectionStatus.Connected)
        {
            _everConnected = true;
        }

        var busy = status is ConnectionStatus.Searching or ConnectionStatus.Reconnecting;
        StatusRing.IsActive = busy;
        StatusRing.Visibility = busy ? Visibility.Visible : Visibility.Collapsed;
        StatusText.Text = status switch
        {
            ConnectionStatus.Connected => Subtitle(_controller.State, _controller.State.TargetTemperature),
            ConnectionStatus.Reconnecting => "Reconectando…",
            ConnectionStatus.NotFound => "Sem conexão com o ar",
            _ => "Conectando…",
        };

        if (_everConnected)
        {
            SearchOverlay.Opacity = 0;
            SearchOverlay.IsHitTestVisible = false;
        }
        else
        {
            SearchOverlay.Opacity = 1;
            SearchOverlay.IsHitTestVisible = true;
            var notFound = status == ConnectionStatus.NotFound;
            SearchRing.IsActive = !notFound;
            SearchRing.Visibility = notFound ? Visibility.Collapsed : Visibility.Visible;
            SearchTitle.Text = notFound ? "Não encontrei o ar-condicionado" : "Procurando o ar-condicionado…";
            RetryButton.Visibility = notFound ? Visibility.Visible : Visibility.Collapsed;
        }
    }

    private void OnCommandFailed()
    {
        StatusText.Text = "O ar não respondeu";
        _statusReset.Stop();
        _statusReset.Start();
        Shake(DialHost);
    }

    private void RecolorModeButtons(AcMode selected)
    {
        var normal = (Brush)Application.Current.Resources["TextFillColorPrimaryBrush"];
        var onPill = new SolidColorBrush(Colors.White);
        foreach (var (mode, parts) in _modeButtons)
        {
            var isSelected = mode == selected;
            parts.Icon.Stroke = isSelected ? onPill : normal;
            parts.Label.Foreground = isSelected ? onPill : normal;
            parts.Label.FontWeight = isSelected ? Microsoft.UI.Text.FontWeights.SemiBold : Microsoft.UI.Text.FontWeights.Normal;
            if (mode == AcMode.Dry)
            {
                parts.Icon.Fill = null;
            }
        }
    }

    /// <summary>Slides the mode pill under the selected segment with a soft spring.</summary>
    private void PlaceModePill(AcMode mode, bool animate)
    {
        var width = (ModeBar.ActualWidth - ModeBar.Padding.Left - ModeBar.Padding.Right - 2) / ModeOrder.Length;
        if (width <= 0)
        {
            return;
        }

        ModePill.Width = width;
        var x = (float)(Array.IndexOf(ModeOrder, mode) * width);
        var visual = ElementCompositionPreview.GetElementVisual(ModePill);

        if (animate && _animations && IsVisible && mode != _pillMode)
        {
            var spring = _compositor.CreateSpringVector3Animation();
            spring.FinalValue = new Vector3(x, 0, 0);
            spring.DampingRatio = 0.72f;
            spring.Period = TimeSpan.FromMilliseconds(55);
            visual.StartAnimation("Translation", spring);
        }
        else
        {
            visual.StopAnimation("Translation");
            visual.Properties.InsertVector3("Translation", new Vector3(x, 0, 0));
        }

        _pillMode = mode;
    }

    // ───────────────────────────── Dial ─────────────────────────────

    private static Point PolarPoint(double degrees, double radius)
    {
        var a = degrees * Math.PI / 180;
        return new Point(DialCenter + (radius * Math.Cos(a)), DialCenter + (radius * Math.Sin(a)));
    }

    private static PathGeometry Arc(double from, double to, double radius)
    {
        var figure = new PathFigure { StartPoint = PolarPoint(from, radius), IsClosed = false, IsFilled = false };
        figure.Segments.Add(new ArcSegment
        {
            Point = PolarPoint(to, radius),
            Size = new Size(radius, radius),
            SweepDirection = SweepDirection.Clockwise,
            IsLargeArc = to - from > 180,
        });
        var geometry = new PathGeometry();
        geometry.Figures.Add(figure);
        return geometry;
    }

    private static double Fraction(double temperature) =>
        Math.Clamp((temperature - AcState.MinTemperature) / (AcState.MaxTemperature - AcState.MinTemperature), 0, 1);

    private void DrawDial(double temperature)
    {
        var f = Fraction(temperature);
        var end = DialStart + (DialSweep * f);
        ValueArc.Data = f < 0.004 ? null : Arc(DialStart, end, DialRadius);

        var p = PolarPoint(end, DialRadius);
        Canvas.SetLeft(Thumb, p.X - 13);
        Canvas.SetTop(Thumb, p.Y - 13);

        var lit = (int)Math.Round(temperature) - AcState.MinTemperature;
        if (lit != _litTicks)
        {
            _litTicks = lit;
            for (var i = 0; i < _ticks.Count; i++)
            {
                _ticks[i].Stroke = i <= lit ? ModeBrush : TrackBrush;
            }
        }
    }

    /// <summary>Glides the arc and thumb to a new value (critically damped, frame-synced).</summary>
    private void AnimateDialTo(double temperature)
    {
        _dialTarget = temperature;
        if (double.IsNaN(_dialShown) || !_animations || !IsVisible)
        {
            _dialShown = temperature;
            DrawDial(temperature);
            return;
        }

        if (!_dialAnimating)
        {
            _dialAnimating = true;
            _lastFrame = TimeSpan.Zero;
            CompositionTarget.Rendering += OnDialFrame;
        }
    }

    private void OnDialFrame(object? sender, object e)
    {
        var now = ((RenderingEventArgs)e).RenderingTime;
        var dt = _lastFrame == TimeSpan.Zero ? 1 / 60.0 : Math.Clamp((now - _lastFrame).TotalSeconds, 0, 0.05);
        _lastFrame = now;

        _dialShown += (_dialTarget - _dialShown) * (1 - Math.Exp(-dt * (_dragging ? 28 : 13)));
        if (Math.Abs(_dialTarget - _dialShown) < 0.004)
        {
            _dialShown = _dialTarget;
            CompositionTarget.Rendering -= OnDialFrame;
            _dialAnimating = false;
        }

        DrawDial(_dialShown);
    }

    private void OnDialPointerPressed(object sender, PointerRoutedEventArgs e)
    {
        var p = e.GetCurrentPoint(DialCanvas).Position;
        var distance = Math.Sqrt(Math.Pow(p.X - DialCenter, 2) + Math.Pow(p.Y - DialCenter, 2));
        if (distance < DialRadius - 34 || distance > DialRadius + 30 || !_controller.State.TargetTemperatureAvailable)
        {
            return;
        }

        _dragging = DialHost.CapturePointer(e.Pointer);
        DragTo(p);
        e.Handled = true;
    }

    private void OnDialPointerMoved(object sender, PointerRoutedEventArgs e)
    {
        if (_dragging)
        {
            DragTo(e.GetCurrentPoint(DialCanvas).Position);
            e.Handled = true;
        }
    }

    private void OnDialPointerReleased(object sender, PointerRoutedEventArgs e)
    {
        if (!_dragging)
        {
            return;
        }

        _dragging = false;
        DialHost.ReleasePointerCaptures();
        AnimateDialTo(_pendingTemperature);
    }

    private void DragTo(Point p)
    {
        var angle = Math.Atan2(p.Y - DialCenter, p.X - DialCenter) * 180 / Math.PI;
        var a = angle - DialStart;
        while (a < 0)
        {
            a += 360;
        }

        if (a > DialSweep)
        {
            a = a > (DialSweep + 360) / 2 ? 0 : DialSweep; // In the bottom gap: snap to the nearer end.
        }

        var exact = AcState.MinTemperature + ((AcState.MaxTemperature - AcState.MinTemperature) * a / DialSweep);
        SetPendingTemperature((int)Math.Round(exact));
        AnimateDialTo(exact);
    }

    private void OnDialWheel(object sender, PointerRoutedEventArgs e)
    {
        var delta = e.GetCurrentPoint(DialHost).Properties.MouseWheelDelta;
        ChangeTemperatureBy(delta > 0 ? 1 : -1);
        e.Handled = true;
    }

    private void OnRootKeyDown(object sender, KeyRoutedEventArgs e)
    {
        switch (e.Key)
        {
            case Windows.System.VirtualKey.Escape:
                HideWindow();
                break;
            case Windows.System.VirtualKey.Up:
            case Windows.System.VirtualKey.Right:
                ChangeTemperatureBy(1);
                e.Handled = true;
                break;
            case Windows.System.VirtualKey.Down:
            case Windows.System.VirtualKey.Left:
                ChangeTemperatureBy(-1);
                e.Handled = true;
                break;
        }
    }

    // ───────────────────────────── Input ─────────────────────────────

    private async void Send(Dictionary<string, int> changes) => await _controller.SendAsync(changes);

    private void OnPowerClick(object sender, RoutedEventArgs e)
    {
        if (!_updating)
        {
            var on = PowerButton.IsChecked == true;
            SetToggle(PowerButton, on);
            Send(AcCommand.Power(on));
        }
    }

    private void OnTurboClick(object sender, RoutedEventArgs e) => SendToggle(TurboTile, AcCommand.Turbo);

    private void OnQuietClick(object sender, RoutedEventArgs e) => SendToggle(QuietTile, AcCommand.Quiet);

    private void OnSleepClick(object sender, RoutedEventArgs e) => SendToggle(SleepTile, AcCommand.Sleep);

    private void OnLightClick(object sender, RoutedEventArgs e) => SendToggle(LightTile, AcCommand.Light);

    private void OnHealthClick(object sender, RoutedEventArgs e) => SendToggle(HealthTile, AcCommand.Health);

    private void OnXFanClick(object sender, RoutedEventArgs e) => SendToggle(XFanTile, AcCommand.XFan);

    private void OnSaveClick(object sender, RoutedEventArgs e) => SendToggle(SaveTile, AcCommand.PowerSave);

    private void OnSwingClick(object sender, RoutedEventArgs e) =>
        SendToggle(SwingTile, on => AcCommand.Swing(on ? VerticalSwing.FullSwing : VerticalSwing.Off));

    private void SendToggle(ToggleButton toggle, Func<bool, Dictionary<string, int>> command)
    {
        if (!_updating)
        {
            var on = toggle.IsChecked == true;
            SetToggle(toggle, on);
            Send(command(on));
        }
    }

    private void OnMinusClick(object sender, RoutedEventArgs e) => ChangeTemperatureBy(-1);

    private void OnPlusClick(object sender, RoutedEventArgs e) => ChangeTemperatureBy(1);

    private void ChangeTemperatureBy(int delta)
    {
        if (!_controller.State.TargetTemperatureAvailable)
        {
            return;
        }

        var current = _temperaturePending ? _pendingTemperature : _controller.State.TargetTemperature;
        var next = Math.Clamp(current + delta, AcState.MinTemperature, AcState.MaxTemperature);
        SetPendingTemperature(next);
        AnimateDialTo(next);
    }

    private void SetPendingTemperature(int value)
    {
        if (_temperaturePending && value == _pendingTemperature)
        {
            return;
        }

        _pendingTemperature = value;
        _temperaturePending = true;
        ShowDigits(value);
        if (_controller.Status == ConnectionStatus.Connected)
        {
            StatusText.Text = Subtitle(_controller.State, value);
        }

        _tempDebounce.Stop();
        _tempDebounce.Start();
    }

    private void CommitTemperature()
    {
        if (_dragging)
        {
            // Keep waiting until the finger/mouse lets go.
            _tempDebounce.Start();
            return;
        }

        _temperaturePending = false;
        if (_pendingTemperature != _controller.State.TargetTemperature)
        {
            Send(AcCommand.TargetTemperature(_pendingTemperature));
        }
    }

    private void OnRediscoverClick(object sender, RoutedEventArgs e)
    {
        SearchRing.IsActive = true;
        SearchRing.Visibility = Visibility.Visible;
        RetryButton.Visibility = Visibility.Collapsed;
        SearchTitle.Text = "Procurando o ar-condicionado…";
        _controller.Rediscover();
    }

    // ───────────────────────────── Motion ─────────────────────────────

    private void PrepareVisuals()
    {
        foreach (var element in new UIElement[] { Header, DialHost, ModeBar, FanBar, Tiles, DigitsA, DigitsB, ModePill })
        {
            ElementCompositionPreview.SetIsTranslationEnabled(element, true);
        }

        ElementCompositionPreview.GetElementVisual(DigitsB).Opacity = 0;
        ElementCompositionPreview.GetElementVisual(PowerRing).Opacity = 0;
        ElementCompositionPreview.GetElementVisual(Comet).Opacity = 0;

        foreach (var element in new UIElement[]
                 {
                     PowerButton, MinusButton, PlusButton, TurboTile, QuietTile, SleepTile, SwingTile,
                     LightTile, HealthTile, XFanTile, SaveTile,
                 })
        {
            AttachPressSpring(element);
        }
    }

    /// <summary>
    /// Animates XAML Opacity. (OpacityTransition cannot be combined with the Composition
    /// entrance animation on the same element; the two opacities multiply.)
    /// </summary>
    private void FadeTo(UIElement element, double to)
    {
        if (Math.Abs(element.Opacity - to) < 0.001)
        {
            return;
        }

        // Always via a storyboard (0 ms when hidden): a held animation would override a plain set.
        var animation = new DoubleAnimation
        {
            To = to,
            Duration = new Duration(TimeSpan.FromMilliseconds(_animations && IsVisible ? 300 : 0)),
            EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut },
        };
        Storyboard.SetTarget(animation, element);
        Storyboard.SetTargetProperty(animation, "Opacity");
        var storyboard = new Storyboard();
        storyboard.Children.Add(animation);
        storyboard.Begin();
    }

    /// <summary>Sections rise and fade in one after another, like Windows 11 flyouts.</summary>
    private void PlayEntrance()
    {
        if (!_animations)
        {
            return;
        }

        var sections = new UIElement[] { Header, DialHost, ModeBar, FanBar, Tiles };
        for (var i = 0; i < sections.Length; i++)
        {
            var visual = ElementCompositionPreview.GetElementVisual(sections[i]);
            var delay = TimeSpan.FromMilliseconds(i * 35);

            var rise = _compositor.CreateVector3KeyFrameAnimation();
            rise.InsertKeyFrame(0f, new Vector3(0, 22 + (i * 5), 0));
            rise.InsertKeyFrame(1f, Vector3.Zero, _decelerate);
            rise.Duration = TimeSpan.FromMilliseconds(460);
            rise.DelayTime = delay;
            rise.DelayBehavior = AnimationDelayBehavior.SetInitialValueBeforeDelay;

            var fade = _compositor.CreateScalarKeyFrameAnimation();
            fade.InsertKeyFrame(0f, 0f);
            fade.InsertKeyFrame(1f, 1f, _decelerate);
            fade.Duration = TimeSpan.FromMilliseconds(320);
            fade.DelayTime = delay;
            fade.DelayBehavior = AnimationDelayBehavior.SetInitialValueBeforeDelay;

            visual.StartAnimation("Translation", rise);
            visual.StartAnimation("Opacity", fade);
        }
    }

    /// <summary>Old number slides out, new one rolls in from the direction of change.</summary>
    private void ShowDigits(int value)
    {
        if (value == _shownDigits)
        {
            return;
        }

        var first = _shownDigits < 0;
        var up = value > _shownDigits;
        _shownDigits = value;

        if (first || !_animations || !IsVisible)
        {
            _digitsFront.Text = value.ToString();
            return;
        }

        var incoming = _digitsBack;
        var outgoing = _digitsFront;
        incoming.Text = value.ToString();
        _digitsFront = incoming;
        _digitsBack = outgoing;

        const float distance = 30f;
        var duration = TimeSpan.FromMilliseconds(280);
        Roll(incoming, up ? distance : -distance, 0, 0, 1, duration);
        Roll(outgoing, 0, up ? -distance : distance, 1, 0, duration);
    }

    private void Roll(UIElement element, float fromY, float toY, float fromOpacity, float toOpacity, TimeSpan duration)
    {
        var visual = ElementCompositionPreview.GetElementVisual(element);
        var move = _compositor.CreateVector3KeyFrameAnimation();
        move.InsertKeyFrame(0f, new Vector3(0, fromY, 0));
        move.InsertKeyFrame(1f, new Vector3(0, toY, 0), _decelerate);
        move.Duration = duration;

        var fade = _compositor.CreateScalarKeyFrameAnimation();
        fade.InsertKeyFrame(0f, fromOpacity);
        fade.InsertKeyFrame(1f, toOpacity, _decelerate);
        fade.Duration = duration;

        visual.StartAnimation("Translation", move);
        visual.StartAnimation("Opacity", fade);
    }

    private void AnimateModeColor(Color target)
    {
        if (target == _modeColor)
        {
            return;
        }

        _modeColor = target;
        var duration = new Duration(TimeSpan.FromMilliseconds(_animations && IsVisible ? 450 : 0));
        var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
        var storyboard = new Storyboard();

        void Add(DependencyObject target_, Color to)
        {
            var animation = new ColorAnimation { To = to, Duration = duration, EasingFunction = ease, EnableDependentAnimation = true };
            Storyboard.SetTarget(animation, target_);
            Storyboard.SetTargetProperty(animation, "Color");
            storyboard.Children.Add(animation);
        }

        Color WithAlpha(byte a) => Color.FromArgb(a, target.R, target.G, target.B);
        var light = Color.FromArgb(255, (byte)(target.R + ((255 - target.R) * 0.45)), (byte)(target.G + ((255 - target.G) * 0.45)), (byte)(target.B + ((255 - target.B) * 0.45)));

        Add(ModeBrush, target);
        Add(ArcStopA, light);
        Add(ArcStopB, target);
        Add(GlowStop, WithAlpha(0x44));
        Add(GlowMid, WithAlpha(0x16));
        Add(GlowEdge, WithAlpha(0x00));
        Add(CometStopA, WithAlpha(0x00));
        Add(CometStopB, WithAlpha(0xDD));
        storyboard.Begin();
    }

    /// <summary>Comet speed, glow and power pulse follow the unit; all idle while hidden.</summary>
    private void ApplyMotion(AcState s)
    {
        var active = s.Power && IsVisible && _animations;
        SetComet(active, CometPeriod(s));
        SetGlow(active);
        SetPulse(active);
        DialGlow.Opacity = s.Power ? 1 : 0.25;
    }

    private static double CometPeriod(AcState s)
    {
        if (s.Turbo)
        {
            return 1.4;
        }

        if (s.Quiet)
        {
            return 6.5;
        }

        return s.Fan switch
        {
            FanSpeed.Low => 5.5,
            FanSpeed.MediumLow => 4.5,
            FanSpeed.Medium => 3.6,
            FanSpeed.MediumHigh => 2.8,
            FanSpeed.High => 2.1,
            _ => 3.6,
        };
    }

    private void SetComet(bool on, double period)
    {
        var visual = ElementCompositionPreview.GetElementVisual(Comet);
        if (on && (!_cometRunning || Math.Abs(period - _cometPeriod) > 0.01))
        {
            visual.CenterPoint = new Vector3((float)DialCenter, (float)DialCenter, 0);

            // Continue from the current angle so speed changes never jump.
            var spin = _compositor.CreateScalarKeyFrameAnimation();
            spin.InsertExpressionKeyFrame(0f, "this.StartingValue");
            spin.InsertExpressionKeyFrame(1f, "this.StartingValue + 360", _compositor.CreateLinearEasingFunction());
            spin.Duration = TimeSpan.FromSeconds(period);
            spin.IterationBehavior = AnimationIterationBehavior.Forever;
            visual.StartAnimation("RotationAngleInDegrees", spin);

            if (!_cometRunning)
            {
                var fade = _compositor.CreateScalarKeyFrameAnimation();
                fade.InsertKeyFrame(1f, 1f, _decelerate);
                fade.Duration = TimeSpan.FromMilliseconds(500);
                visual.StartAnimation("Opacity", fade);
            }

            _cometRunning = true;
            _cometPeriod = period;
        }
        else if (!on && _cometRunning)
        {
            var fade = _compositor.CreateScalarKeyFrameAnimation();
            fade.InsertKeyFrame(1f, 0f, _decelerate);
            fade.Duration = TimeSpan.FromMilliseconds(350);
            visual.StartAnimation("Opacity", fade);
            visual.StopAnimation("RotationAngleInDegrees");
            _cometRunning = false;
        }
    }

    private void SetGlow(bool on)
    {
        var visual = ElementCompositionPreview.GetElementVisual(DialGlow);
        if (on && !_glowRunning)
        {
            visual.CenterPoint = new Vector3(105, 105, 0);
            var breathe = _compositor.CreateVector3KeyFrameAnimation();
            breathe.InsertKeyFrame(0f, new Vector3(0.94f, 0.94f, 1f));
            breathe.InsertKeyFrame(1f, new Vector3(1.05f, 1.05f, 1f));
            breathe.Duration = TimeSpan.FromSeconds(3.6);
            breathe.IterationBehavior = AnimationIterationBehavior.Forever;
            breathe.Direction = Microsoft.UI.Composition.AnimationDirection.Alternate;
            visual.StartAnimation("Scale", breathe);
            _glowRunning = true;
        }
        else if (!on && _glowRunning)
        {
            visual.StopAnimation("Scale");
            visual.Scale = Vector3.One;
            _glowRunning = false;
        }
    }

    private void SetPulse(bool on)
    {
        var visual = ElementCompositionPreview.GetElementVisual(PowerRing);
        if (on && !_pulseRunning)
        {
            visual.CenterPoint = new Vector3(22, 22, 0);
            var scale = _compositor.CreateVector3KeyFrameAnimation();
            scale.InsertKeyFrame(0f, new Vector3(1f));
            scale.InsertKeyFrame(1f, new Vector3(1.5f), _decelerate);
            scale.Duration = TimeSpan.FromMilliseconds(2400);
            scale.IterationBehavior = AnimationIterationBehavior.Forever;

            var fade = _compositor.CreateScalarKeyFrameAnimation();
            fade.InsertKeyFrame(0f, 0.32f);
            fade.InsertKeyFrame(1f, 0f, _decelerate);
            fade.Duration = TimeSpan.FromMilliseconds(2400);
            fade.IterationBehavior = AnimationIterationBehavior.Forever;

            visual.StartAnimation("Scale", scale);
            visual.StartAnimation("Opacity", fade);
            _pulseRunning = true;
        }
        else if (!on && _pulseRunning)
        {
            visual.StopAnimation("Scale");
            visual.StopAnimation("Opacity");
            visual.Opacity = 0;
            _pulseRunning = false;
        }
    }

    /// <summary>Gives buttons a soft spring "press" like native Fluent controls.</summary>
    private void AttachPressSpring(UIElement element)
    {
        element.AddHandler(UIElement.PointerPressedEvent, new PointerEventHandler((_, _) => Spring(element, 0.94f)), true);
        PointerEventHandler release = (_, _) => Spring(element, 1f);
        element.AddHandler(UIElement.PointerReleasedEvent, release, true);
        element.AddHandler(UIElement.PointerCanceledEvent, release, true);
        element.AddHandler(UIElement.PointerCaptureLostEvent, release, true);
        element.AddHandler(UIElement.PointerExitedEvent, release, true);
    }

    private void Spring(UIElement element, float scale)
    {
        if (!_animations)
        {
            return;
        }

        var visual = ElementCompositionPreview.GetElementVisual(element);
        visual.CenterPoint = new Vector3(element.ActualSize.X / 2, element.ActualSize.Y / 2, 0);
        var spring = _compositor.CreateSpringVector3Animation();
        spring.FinalValue = new Vector3(scale);
        spring.DampingRatio = 0.55f;
        spring.Period = TimeSpan.FromMilliseconds(45);
        visual.StartAnimation("Scale", spring);
    }

    private void Shake(UIElement element)
    {
        if (!_animations)
        {
            return;
        }

        var visual = ElementCompositionPreview.GetElementVisual(element);
        var shake = _compositor.CreateVector3KeyFrameAnimation();
        float[] xs = [0, -8, 7, -5, 3, 0];
        for (var i = 0; i < xs.Length; i++)
        {
            shake.InsertKeyFrame(i / (float)(xs.Length - 1), new Vector3(xs[i], 0, 0));
        }

        shake.Duration = TimeSpan.FromMilliseconds(420);
        visual.StartAnimation("Translation", shake);
    }
}
