using GreeAC.App.Interop;
using GreeAC.App.Services;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;

namespace GreeAC.App;

public static class Program
{
    [STAThread]
    private static int Main(string[] args)
    {
        if (args.Contains("--install", StringComparer.OrdinalIgnoreCase))
        {
            Launcher.Install(desktop: args.Contains("--desktop", StringComparer.OrdinalIgnoreCase));
            return 0;
        }

        if (args.Contains("--uninstall", StringComparer.OrdinalIgnoreCase))
        {
            Launcher.Uninstall();
            return 0;
        }

        // Same AUMID as the Start menu shortcut: the window groups with the pinned taskbar icon.
        Win32.SetCurrentProcessExplicitAppUserModelID(Launcher.AppUserModelId);

        // Second launch (for example a click on the pinned taskbar icon while the app
        // sits in the tray): wake the running instance and exit before loading WinUI.
        using var mutex = new Mutex(initiallyOwned: true, @"Local\GreeAC.SingleInstance", out var isFirst);
        if (!isFirst)
        {
            TrayIcon.SignalRunningInstance();
            return 0;
        }

        WinRT.ComWrappersSupport.InitializeComWrappers();
        Application.Start(p =>
        {
            var context = new DispatcherQueueSynchronizationContext(DispatcherQueue.GetForCurrentThread());
            SynchronizationContext.SetSynchronizationContext(context);
            _ = new App(args);
        });

        GC.KeepAlive(mutex);
        return 0;
    }
}
