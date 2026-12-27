using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using GreeAC.Core;
using GreeAC.Core.Crypto;
using GreeAC.Core.Protocol;

namespace GreeAC.App.Services;

/// <summary>Persists the bound device in %LOCALAPPDATA%\GreeAC. The device key is DPAPI-protected.</summary>
internal static class DeviceStore
{
    private sealed record Dto(string Mac, string Address, string Name, string? Firmware, int Cipher, string ProtectedKey);

    public static string Folder { get; } = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GreeAC");

    private static string FilePath => Path.Combine(Folder, "device.json");

    public static SavedDevice? Load()
    {
        try
        {
            if (!File.Exists(FilePath))
            {
                return null;
            }

            var dto = JsonSerializer.Deserialize<Dto>(File.ReadAllText(FilePath));
            if (dto is null)
            {
                return null;
            }

            var key = Encoding.UTF8.GetString(
                ProtectedData.Unprotect(Convert.FromBase64String(dto.ProtectedKey), null, DataProtectionScope.CurrentUser));
            return new SavedDevice(dto.Mac, dto.Address, dto.Name, dto.Firmware, new DeviceBinding(key, (CipherVersion)dto.Cipher));
        }
        catch (Exception)
        {
            // Corrupt or from another user: rediscover and bind again.
            return null;
        }
    }

    public static void Save(SavedDevice device)
    {
        try
        {
            Directory.CreateDirectory(Folder);
            var protectedKey = Convert.ToBase64String(
                ProtectedData.Protect(Encoding.UTF8.GetBytes(device.Binding.Key), null, DataProtectionScope.CurrentUser));
            var dto = new Dto(device.Mac, device.Address, device.Name, device.Firmware, (int)device.Binding.Cipher, protectedKey);
            File.WriteAllText(FilePath, JsonSerializer.Serialize(dto, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch (Exception)
        {
            // Not fatal: the app will bind again next launch.
        }
    }
}
