using System.Buffers.Binary;

namespace PcRemote;

/// <summary>
/// The phone as a keyboard. Unlike the pointer, every stroke counts and order matters: strokes are
/// numbered, the phone repeats them until they are confirmed, and each is carried out once.
///
/// Packet (big endian): session 16 | number of the first stroke u32 | strokes, each: kind u8, value u16
/// </summary>
public sealed class KeySession(byte[] id, IInput input)
{
    public const int HeaderSize = 20, StrokeSize = 3;
    public const byte Text = 1, Down = 2, Up = 3;

    private readonly HashSet<int> held = [];

    /// <summary>How many strokes have been carried out.</summary>
    public uint Done { get; private set; }

    /// <summary>False when the packet belongs to another session.</summary>
    public bool Apply(ReadOnlySpan<byte> p)
    {
        if (p.Length < HeaderSize || (p.Length - HeaderSize) % StrokeSize != 0 || !p[..16].SequenceEqual(id)) return false;
        var number = BinaryPrimitives.ReadUInt32BigEndian(p[16..]);
        for (var rest = p[HeaderSize..]; rest.Length > 0; rest = rest[StrokeSize..], number++)
        {
            if (number < Done) continue;
            if (number > Done) break; // Something is missing before this one; it will be sent again.
            Done++;
            Stroke(rest[0], BinaryPrimitives.ReadUInt16BigEndian(rest[1..]));
        }
        return true;
    }

    /// <summary>A phone that vanished must not leave Ctrl or Alt stuck.</summary>
    public void Release()
    {
        foreach (var code in held) input.Key(code, false);
        held.Clear();
    }

    private void Stroke(byte kind, ushort value)
    {
        switch (kind)
        {
            case Text:
                input.Type((char)value);
                break;
            // Codes below 8 are mouse buttons; 255 is reserved.
            case Down when value is >= 8 and < 255:
                held.Add(value);
                input.Key(value, true);
                break;
            case Up when held.Remove(value):
                input.Key(value, false);
                break;
        }
    }
}
