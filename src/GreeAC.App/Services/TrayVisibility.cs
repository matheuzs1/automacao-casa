using Microsoft.Win32;

namespace GreeAC.App.Services;

/// <summary>
/// Windows 11 keeps per-icon visibility in HKCU\Control Panel\NotifyIconSettings\{id}\IsPromoted.
/// New icons have no value and land in the overflow menu. We set it once; if the user later
/// hides the icon in Settings (IsPromoted = 0) that choice is kept.
/// </summary>
internal static class TrayVisibility
{
    private const string SettingsKey = @"Control Panel\NotifyIconSettings";

    public static void EnsurePromoted()
    {
        try
        {
            using var root = Registry.CurrentUser.OpenSubKey(SettingsKey);
            if (root is null)
            {
                return;
            }

            foreach (var name in root.GetSubKeyNames())
            {
                using var entry = root.OpenSubKey(name, writable: true);
                if (entry is null)
                {
                    continue;
                }

                var path = entry.GetValue("ExecutablePath") as string;
                var tip = entry.GetValue("InitialTooltip") as string;
                var isOurs = path is not null
                    && path.EndsWith(@"\dotnet.exe", StringComparison.OrdinalIgnoreCase)
                    && tip is not null
                    && tip.StartsWith("Ar-condicionado", StringComparison.Ordinal);

                if (isOurs && entry.GetValue("IsPromoted") is null)
                {
                    entry.SetValue("IsPromoted", 1, RegistryValueKind.DWord);
                }
            }
        }
        catch (Exception ex)
        {
            App.Log(ex);
        }
    }
}
