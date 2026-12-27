using GreeAC.App.Interop;

namespace GreeAC.App.Services;

/// <summary>
/// How the app is started. Smart App Control blocks unsigned .exe files, so the app
/// runs as GreeAC.dll inside the Microsoft-signed dotnet.exe; conhost --headless
/// keeps that console host from flashing a window.
/// </summary>
internal static class Launcher
{
    public const string AppUserModelId = "GreeAC.ArCondicionado";
    public const string DisplayName = "Ar-condicionado";

    private static string ConhostPath => Path.Combine(Environment.SystemDirectory, "conhost.exe");

    private static string DotnetPath => Environment.ProcessPath ?? "dotnet.exe";

    private static string AppDll => Path.Combine(AppContext.BaseDirectory, "GreeAC.dll");

    private static string IconPath => Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcon.ico");

    public static string StartMenuShortcut => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.Programs), $"{DisplayName}.lnk");

    public static string DesktopShortcut => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), $"{DisplayName}.lnk");

    /// <summary>Arguments for conhost.exe that start this app (optionally with extra flags).</summary>
    public static string Arguments(string extra = "") =>
        $"--headless \"{DotnetPath}\" \"{AppDll}\"{(extra.Length > 0 ? " " + extra : string.Empty)}";

    /// <summary>Full command line, for the Run registry key.</summary>
    public static string CommandLine(string extra = "") => $"\"{ConhostPath}\" {Arguments(extra)}";

    /// <summary>Creates the Start menu (and desktop) shortcuts. Pin either to the taskbar.</summary>
    public static void Install(bool desktop)
    {
        Shortcut.Create(StartMenuShortcut, ConhostPath, Arguments(), AppContext.BaseDirectory, IconPath, AppUserModelId,
            "Controle do ar-condicionado Gree");
        if (desktop)
        {
            Shortcut.Create(DesktopShortcut, ConhostPath, Arguments(), AppContext.BaseDirectory, IconPath, AppUserModelId,
                "Controle do ar-condicionado Gree");
        }
    }

    public static void Uninstall()
    {
        foreach (var path in new[] { StartMenuShortcut, DesktopShortcut })
        {
            if (File.Exists(path))
            {
                File.Delete(path);
            }
        }

        StartupRegistration.Set(false);
    }
}
