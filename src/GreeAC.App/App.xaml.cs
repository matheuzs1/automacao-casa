using GreeAC.App.Interop;
using GreeAC.App.Services;
using GreeAC.Core;
using GreeAC.Core.Model;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;

namespace GreeAC.App;

public partial class App : Application
{
    private readonly bool _startInBackground;
    private AcController? _controller;
    private MainWindow? _window;
    private TrayIcon? _tray;
    private DispatcherQueue? _ui;

    public App(string[] args)
    {
        _startInBackground = args.Contains("--background", StringComparer.OrdinalIgnoreCase);

        // The host process is dotnet.exe, so WinUI would look for "dotnet.pri" next to it.
        // Point it at our own compiled resources (App.xbf, MainWindow.xbf, ...).
        ResourceManagerRequested += (_, e) =>
            e.CustomResourceManager = new Microsoft.Windows.ApplicationModel.Resources.ResourceManager(
                Path.Combine(AppContext.BaseDirectory, "GreeAC.pri"));

        InitializeComponent();
        UnhandledException += (_, e) =>
        {
            Log(e.Exception);
            e.Handled = true;
        };
    }

    protected override void OnLaunched(LaunchActivatedEventArgs args)
    {
        _ui = DispatcherQueue.GetForCurrentThread();
        _controller = new AcController();
        _controller.DeviceSaved += (_, device) => DeviceStore.Save(device);
        _controller.StateChanged += (_, _) => _ui.TryEnqueue(UpdateTray);
        _controller.StatusChanged += (_, _) => _ui.TryEnqueue(UpdateTray);

        _window = new MainWindow(_controller);

        _tray = new TrayIcon();
        _tray.LeftClick += () => _window.Toggle();
        _tray.ShowRequested += () => _window.ShowFlyout();
        _tray.MenuFactory = BuildTrayMenu;
        _tray.TaskbarThemeChanged += UpdateTray;
        UpdateTray();

        // Windows 11 parks new tray icons in the overflow (^). Promote ours once so it
        // sits next to Wi-Fi/volume; a later choice by the user in Settings is respected.
        TrayVisibility.EnsurePromoted();
        var promote = _ui.CreateTimer();
        promote.Interval = TimeSpan.FromSeconds(4);
        promote.IsRepeating = false;
        promote.Tick += (_, _) => TrayVisibility.EnsurePromoted();
        promote.Start();

        _controller.Start(DeviceStore.Load());

        if (!_startInBackground)
        {
            _window.ShowFlyout();
        }
    }

    private IReadOnlyList<TrayMenuItem> BuildTrayMenu()
    {
        var connected = _controller!.Status == ConnectionStatus.Connected;
        var state = _controller.State;
        return
        [
            new TrayMenuItem("Abrir", () => _window!.ShowFlyout(), IsDefault: true),
            TrayMenuItem.Separator,
            new TrayMenuItem(state.Power ? "Desligar o ar" : "Ligar o ar",
                connected ? () => _ = _controller.SendAsync(AcCommand.Power(!state.Power)) : null),
            TrayMenuItem.Separator,
            new TrayMenuItem("Iniciar com o Windows", () => StartupRegistration.Set(!StartupRegistration.IsEnabled), StartupRegistration.IsEnabled),
            new TrayMenuItem("Sair", Quit),
        ];
    }

    private void UpdateTray()
    {
        if (_tray is null || _controller is null)
        {
            return;
        }

        var connected = _controller.Status == ConnectionStatus.Connected;
        var s = _controller.State;
        string tip;
        if (!connected)
        {
            tip = _controller.Status == ConnectionStatus.NotFound ? "Ar-condicionado: não encontrado" : "Ar-condicionado: conectando…";
        }
        else
        {
            var room = s.RoomTemperature is int r ? $" · ambiente {r} °C" : string.Empty;
            tip = s.Power
                ? $"Ar-condicionado: {ModePalette.Name(s.Mode)} {s.TargetTemperature} °C{room}"
                : $"Ar-condicionado: desligado{room}";
        }

        _tray.Update(TrayIconRenderer.Render(s, connected), tip);
    }

    public async void Quit()
    {
        _tray?.Dispose();
        _tray = null;
        _window?.CloseForReal();
        if (_controller is not null)
        {
            await _controller.DisposeAsync();
        }

        Exit();
    }

    internal static void Log(Exception ex)
    {
        try
        {
            Directory.CreateDirectory(DeviceStore.Folder);
            File.AppendAllText(Path.Combine(DeviceStore.Folder, "error.log"), $"{DateTime.Now:O} {ex}\n\n");
        }
        catch (Exception)
        {
        }
    }
}
