using System.Buffers;
using System.Security.Cryptography;
using System.Text;

namespace GreeAC.Core.Crypto;

/// <summary>Encryption scheme used by the Gree Wi-Fi module.</summary>
public enum CipherVersion
{
    /// <summary>Older firmware: AES-128-ECB, PKCS7, Base64.</summary>
    V1 = 1,

    /// <summary>Newer firmware (V2.x/V3.x): AES-128-GCM with a fixed nonce and AAD.</summary>
    V2 = 2,
}

public interface IGreeCipher
{
    CipherVersion Version { get; }

    string Key { get; }

    /// <summary>Encrypts a JSON payload. <c>Tag</c> is null for V1.</summary>
    (string Pack, string? Tag) Encrypt(string json);

    /// <summary>Decrypts a Base64 pack into the JSON payload it carries.</summary>
    string Decrypt(string pack, string? tag);
}

public static class GreeCipher
{
    public const string GenericKeyV1 = "a3K8Bx%2r8Y7#xDh";
    public const string GenericKeyV2 = "{yxAHAY_Lm6pbC/<";

    public static IGreeCipher Create(CipherVersion version, string? key = null) => version switch
    {
        CipherVersion.V1 => new CipherV1(key ?? GenericKeyV1),
        CipherVersion.V2 => new CipherV2(key ?? GenericKeyV2),
        _ => throw new ArgumentOutOfRangeException(nameof(version), version, null),
    };

    /// <summary>
    /// The device pads plaintext with junk after the closing brace, so keep
    /// everything up to and including the last '}'.
    /// </summary>
    internal static string TrimJson(string text)
    {
        var end = text.LastIndexOf('}');
        if (end < 0)
        {
            throw new CryptographicException("Decrypted payload is not JSON.");
        }

        return text[..(end + 1)];
    }

    /// <summary>
    /// Decodes Base64 leniently. The device sometimes emits non-canonical
    /// padding bits (for example "...RcW=="), which strict decoders may reject.
    /// </summary>
    internal static byte[] FromBase64(string value)
    {
        try
        {
            return Convert.FromBase64String(value);
        }
        catch (FormatException)
        {
            var source = Encoding.ASCII.GetBytes(value);
            var buffer = new byte[source.Length];
            if (System.Buffers.Text.Base64.DecodeFromUtf8(source, buffer, out _, out var written) == OperationStatus.Done)
            {
                return buffer[..written];
            }

            throw;
        }
    }
}

internal sealed class CipherV1(string key) : IGreeCipher
{
    private readonly byte[] _key = Encoding.ASCII.GetBytes(key);

    public CipherVersion Version => CipherVersion.V1;

    public string Key => Encoding.ASCII.GetString(_key);

    public (string Pack, string? Tag) Encrypt(string json)
    {
        using var aes = Aes.Create();
        aes.Key = _key;
        var cipher = aes.EncryptEcb(Encoding.UTF8.GetBytes(json), PaddingMode.PKCS7);
        return (Convert.ToBase64String(cipher), null);
    }

    public string Decrypt(string pack, string? tag)
    {
        using var aes = Aes.Create();
        aes.Key = _key;
        var plain = aes.DecryptEcb(GreeCipher.FromBase64(pack), PaddingMode.None);
        return GreeCipher.TrimJson(Encoding.UTF8.GetString(plain));
    }
}

internal sealed class CipherV2(string key) : IGreeCipher
{
    private static readonly byte[] Nonce = Convert.FromHexString("5440784449675a516c5e6313");
    private static readonly byte[] Aad = Encoding.ASCII.GetBytes("qualcomm-test");
    private const int TagSize = 16;

    private readonly byte[] _key = Encoding.ASCII.GetBytes(key);

    public CipherVersion Version => CipherVersion.V2;

    public string Key => Encoding.ASCII.GetString(_key);

    public (string Pack, string? Tag) Encrypt(string json)
    {
        var plain = Encoding.UTF8.GetBytes(json);
        var cipher = new byte[plain.Length];
        var tag = new byte[TagSize];
        using var gcm = new AesGcm(_key, TagSize);
        gcm.Encrypt(Nonce, plain, cipher, tag, Aad);
        return (Convert.ToBase64String(cipher), Convert.ToBase64String(tag));
    }

    public string Decrypt(string pack, string? tag)
    {
        if (string.IsNullOrEmpty(tag))
        {
            throw new CryptographicException("GCM payload is missing its authentication tag.");
        }

        var cipher = GreeCipher.FromBase64(pack);
        var plain = new byte[cipher.Length];
        using var gcm = new AesGcm(_key, TagSize);
        gcm.Decrypt(Nonce, cipher, GreeCipher.FromBase64(tag), plain, Aad);
        return GreeCipher.TrimJson(Encoding.UTF8.GetString(plain));
    }
}
