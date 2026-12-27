using System.Buffers.Binary;

namespace PcRemote;

public enum MouseButton { Left, Right, Middle }

/// <summary>The PC's pointer and keyboard. Wheel amounts are in Windows units, 120 per notch.</summary>
public interface IInput
{
    void Move(int dx, int dy);
    void Wheel(int vertical, int horizontal);
    void Button(MouseButton button, bool down);

    /// <summary>Types one UTF-16 unit, whatever the PC's keyboard layout.</summary>
    void Type(char unit);

    /// <summary>Presses or releases a key, by Windows virtual-key code.</summary>
    void Key(int code, bool down);

    /// <summary>Nobody is using the phone as mouse or keyboard any more.</summary>
    void Rest();
}

/// <summary>
/// The phone as a input. Packets carry running totals instead of steps, so a lost or repeated
/// packet does no harm: the next one brings the pointer to the right place. Buttons travel as a
/// count of presses and releases; an odd count means held.
///
/// Packet (big endian): session 16 | sequence u32 | flags u8 | x i32 | y i32 | wheel i32 | sideways wheel i32 | left u16 | right u16 | middle u16
/// </summary>
public sealed class MouseSession(byte[] id, IInput input)
{
    public const int PacketSize = 43;
    private const int WheelStep = 30;
    private const int MaxClicksAtOnce = 6;

    private uint sequence;
    private int x, y, wheel, side, wheelRest, sideRest;
    private readonly ushort[] edges = new ushort[3];

    public DateTimeOffset LastPacket { get; private set; }

    public static bool WantsAnswer(ReadOnlySpan<byte> p) => p.Length == PacketSize && (p[20] & 1) != 0;

    /// <summary>False when the packet belongs to another session.</summary>
    public bool Apply(ReadOnlySpan<byte> p, DateTimeOffset now)
    {
        if (p.Length != PacketSize || !p[..16].SequenceEqual(id)) return false;
        var next = BinaryPrimitives.ReadUInt32BigEndian(p[16..]);
        if (next <= sequence) return true; // Late or recorded: already accounted for.
        sequence = next;
        LastPacket = now;

        var (dx, dy) = (Step(ref x, p[21..]), Step(ref y, p[25..]));
        if (dx != 0 || dy != 0) input.Move(dx, dy);
        for (var b = 0; b < edges.Length; b++) Press(b, BinaryPrimitives.ReadUInt16BigEndian(p[(37 + 2 * b)..]));

        wheelRest += Step(ref wheel, p[29..]);
        sideRest += Step(ref side, p[33..]);
        // Fine steps scroll smoothly; smaller ones than this confuse older programs.
        var (v, h) = (wheelRest / WheelStep * WheelStep, sideRest / WheelStep * WheelStep);
        if (v != 0 || h != 0) input.Wheel(v, h);
        (wheelRest, sideRest) = (wheelRest - v, sideRest - h);
        return true;
    }

    /// <summary>A phone that vanished mid-drag must not leave a button stuck.</summary>
    public void Release()
    {
        for (var b = 0; b < edges.Length; b++)
            if (edges[b] % 2 != 0) Press(b, (ushort)(edges[b] + 1));
    }

    private static int Step(ref int total, ReadOnlySpan<byte> field)
    {
        var value = BinaryPrimitives.ReadInt32BigEndian(field);
        var step = unchecked(value - total);
        total = value;
        return step;
    }

    private void Press(int button, ushort count)
    {
        var changes = (ushort)(count - edges[button]);
        // After Release, the phone's own release arrives as a step back. Nothing left to do.
        if (changes == ushort.MaxValue) return;
        var down = edges[button] % 2 != 0;
        edges[button] = count;
        if (changes > MaxClicksAtOnce) changes = (ushort)(MaxClicksAtOnce - changes % 2);
        for (; changes > 0; changes--) input.Button((MouseButton)button, down = !down);
    }
}
