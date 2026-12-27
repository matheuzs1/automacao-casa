using System.Security.Cryptography;
using System.Text;

namespace PcRemote;

/// <summary>
/// One UDP datagram: 4-byte type | 12-byte IV | AES-256-GCM ciphertext | 16-byte tag.
/// Each type uses its own associated data, so one can never be passed off as another.
/// </summary>
public static class Wire
{
    public enum Kind { Request, Reply, Mouse, Keys }

    private const int MagicSize = 4, IvSize = 12, TagSize = 16;

    private static ReadOnlySpan<byte> Magic(Kind kind) => kind switch
    {
        Kind.Mouse => "PCM1"u8,
        Kind.Keys => "PCK1"u8,
        _ => "PCR1"u8,
    };

    private static ReadOnlySpan<byte> Context(Kind kind) => kind switch
    {
        Kind.Request => "PCR1>"u8,
        Kind.Reply => "PCR1<"u8,
        Kind.Mouse => "PCM1>"u8,
        _ => "PCK1>"u8,
    };

    public static bool Is(Kind kind, ReadOnlySpan<byte> packet) => packet.StartsWith(Magic(kind));

    public static byte[] Seal(byte[] key, string text, bool reply) => Seal(key, Encoding.UTF8.GetBytes(text), reply ? Kind.Reply : Kind.Request);

    public static byte[] Seal(byte[] key, ReadOnlySpan<byte> plain, Kind kind)
    {
        var packet = new byte[MagicSize + IvSize + plain.Length + TagSize];
        Magic(kind).CopyTo(packet);
        var iv = packet.AsSpan(MagicSize, IvSize);
        RandomNumberGenerator.Fill(iv);
        using var gcm = new AesGcm(key, TagSize);
        gcm.Encrypt(iv, plain, packet.AsSpan(MagicSize + IvSize, plain.Length), packet.AsSpan(packet.Length - TagSize), Context(kind));
        return packet;
    }

    /// <summary>Null for anything not sealed with our key.</summary>
    public static string? Open(byte[] key, ReadOnlySpan<byte> packet, bool reply) =>
        Open(key, packet, reply ? Kind.Reply : Kind.Request) is { } plain ? Encoding.UTF8.GetString(plain) : null;

    public static byte[]? Open(byte[] key, ReadOnlySpan<byte> packet, Kind kind)
    {
        var length = packet.Length - MagicSize - IvSize - TagSize;
        if (length < 0 || !packet.StartsWith(Magic(kind))) return null;
        var plain = new byte[length];
        try
        {
            using var gcm = new AesGcm(key, TagSize);
            gcm.Decrypt(packet.Slice(MagicSize, IvSize), packet.Slice(MagicSize + IvSize, length), packet[^TagSize..], plain, Context(kind));
            return plain;
        }
        catch (CryptographicException)
        {
            return null;
        }
    }
}
