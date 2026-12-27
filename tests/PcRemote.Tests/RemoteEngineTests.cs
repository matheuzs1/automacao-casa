using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text.Json.Nodes;
using Xunit;

namespace PcRemote.Tests;

public class RemoteEngineTests
{
    private sealed class FakePower : IPower
    {
        public bool SomeoneSignedIn { get; set; } = true;
        public int Error;
        public readonly List<string> Calls = [];
        public readonly TaskCompletionSource<Answer> Answer = new();
        public Answer Ask(int seconds) => Answer.Task.Result;
        public int Shutdown(bool force) { lock (Calls) Calls.Add($"shutdown:{force}"); return Error; }
        public int Sleep() { lock (Calls) Calls.Add("sleep"); return 0; }
        public void StayAwake() { lock (Calls) Calls.Add("awake"); }
    }

    private sealed class FakeMouse : IInput
    {
        public readonly List<string> Log = [];
        public void Move(int dx, int dy) => Log.Add($"move {dx},{dy}");
        public void Wheel(int v, int h) => Log.Add($"wheel {v},{h}");
        public void Button(MouseButton button, bool down) => Log.Add($"{button} {(down ? "down" : "up")}");
        public void Type(char unit) => Log.Add($"type {unit}");
        public void Key(int code, bool down) => Log.Add($"key {code} {(down ? "down" : "up")}");
        public void Rest() => Log.Add("rest");
    }

    private readonly byte[] key = RandomNumberGenerator.GetBytes(32);
    private readonly FakePower power = new();
    private readonly FakeMouse mouse = new();
    private readonly RemoteEngine engine;

    public RemoteEngineTests() => engine = new RemoteEngine(key, power, mouse, TimeProvider.System);

    private JsonNode Send(object body) => Open(engine.Handle(Pack(body)))!;
    private byte[] Pack(object body) => Wire.Seal(key, System.Text.Json.JsonSerializer.Serialize(body), reply: false);
    private JsonNode? Open(byte[]? reply) => reply is null ? null : JsonNode.Parse(Wire.Open(key, reply, reply: true)!);
    private string Ticket() => (string)Send(new { c = "x" })["n"]!;
    private string[] Calls { get { lock (power.Calls) return [.. power.Calls]; } }

    private string OpenMouse()
    {
        var ticket = Ticket();
        Assert.True((bool)Send(new { c = "x", @do = "mouse", n = ticket })["ok"]!);
        return ticket;
    }

    private byte[] Mouse(string session, uint seq, int x = 0, int y = 0, int wheel = 0, ushort left = 0, ushort right = 0, bool ask = false)
    {
        var p = new byte[MouseSession.PacketSize];
        Convert.FromHexString(session).CopyTo(p, 0);
        BinaryPrimitives.WriteUInt32BigEndian(p.AsSpan(16), seq);
        p[20] = ask ? (byte)1 : (byte)0;
        BinaryPrimitives.WriteInt32BigEndian(p.AsSpan(21), x);
        BinaryPrimitives.WriteInt32BigEndian(p.AsSpan(25), y);
        BinaryPrimitives.WriteInt32BigEndian(p.AsSpan(29), wheel);
        BinaryPrimitives.WriteUInt16BigEndian(p.AsSpan(37), left);
        BinaryPrimitives.WriteUInt16BigEndian(p.AsSpan(39), right);
        return Wire.Seal(key, p, Wire.Kind.Mouse);
    }

    [Fact]
    public void Mouse_survives_lost_late_and_repeated_packets()
    {
        var s = OpenMouse();
        Assert.Null(engine.Handle(Mouse(s, 1, x: 5, y: -3)));
        var third = Mouse(s, 3, x: 20, y: 0);
        engine.Handle(third);
        engine.Handle(Mouse(s, 2, x: 9, y: 9));
        engine.Handle(third);
        Assert.Equal(["move 5,-3", "move 15,3"], mouse.Log);
    }

    [Fact]
    public void Mouse_taps_holds_and_fine_scrolling()
    {
        var s = OpenMouse();
        engine.Handle(Mouse(s, 1, left: 2));
        engine.Handle(Mouse(s, 2, left: 3, right: 2));
        engine.Handle(Mouse(s, 3, left: 4, right: 2, wheel: -20));
        engine.Handle(Mouse(s, 4, left: 4, right: 2, wheel: -70));
        Assert.Equal(["Left down", "Left up", "Left down", "Right down", "Right up", "Left up", "wheel -60,0"], mouse.Log);
    }

    [Fact]
    public async Task Vanished_phone_releases_the_button_once()
    {
        var s = OpenMouse();
        engine.Handle(Mouse(s, 1, left: 1));
        await Task.Delay(2500);
        Assert.Equal(["Left down", "Left up"], mouse.Log);
        engine.Handle(Mouse(s, 2, left: 2));
        engine.Handle(Mouse(s, 3, left: 4));
        Assert.Equal(["Left down", "Left up", "Left down", "Left up"], mouse.Log);
    }

    private byte[] Keys(string session, uint first, params (byte Kind, int Value)[] strokes)
    {
        var p = new byte[KeySession.HeaderSize + strokes.Length * KeySession.StrokeSize];
        Convert.FromHexString(session).CopyTo(p, 0);
        BinaryPrimitives.WriteUInt32BigEndian(p.AsSpan(16), first);
        for (var i = 0; i < strokes.Length; i++)
        {
            p[KeySession.HeaderSize + i * 3] = strokes[i].Kind;
            BinaryPrimitives.WriteUInt16BigEndian(p.AsSpan(KeySession.HeaderSize + i * 3 + 1), (ushort)strokes[i].Value);
        }
        return Wire.Seal(key, p, Wire.Kind.Keys);
    }

    [Fact]
    public void Keys_run_once_in_order_and_are_confirmed()
    {
        var s = OpenMouse();
        uint Done(byte[] packet) => (uint)Open(engine.Handle(packet))!["k"]!;
        (byte, int) T(char c) => (KeySession.Text, c);
        Assert.Equal(2u, Done(Keys(s, 0, T('o'), T('i'))));
        Assert.Equal(2u, Done(Keys(s, 0, T('o'), T('i'))));          // reply was lost, sent again
        Assert.Equal(2u, Done(Keys(s, 5, T('!'))));                   // something before it is missing
        Assert.Equal(4u, Done(Keys(s, 1, T('i'), T(' '), T('ç'))));   // overlaps what is already done
        Assert.Equal(["type o", "type i", "type  ", "type ç"], mouse.Log);
    }

    [Fact]
    public async Task Vanished_phone_releases_modifiers()
    {
        var s = OpenMouse();
        engine.Handle(Mouse(s, 1));
        engine.Handle(Keys(s, 0, (KeySession.Down, 0x11), (KeySession.Down, 3), (KeySession.Up, 0x12)));
        await Task.Delay(2500);
        Assert.Equal(["key 17 down", "key 17 up"], mouse.Log);
        engine.Handle(Keys(s, 3, (KeySession.Up, 0x11)));
        Assert.Equal(2, mouse.Log.Count);
    }

    [Fact]
    public void Keys_need_the_current_session()
    {
        var old = OpenMouse();
        OpenMouse();
        Assert.False((bool)Open(engine.Handle(Keys(old, 0, (KeySession.Text, 'x'))))!["ok"]!);
        Assert.Null(engine.Handle(Wire.Seal(RandomNumberGenerator.GetBytes(32), new byte[23], Wire.Kind.Keys)));
        Assert.Empty(mouse.Log);
    }

    [Fact]
    public void Mouse_needs_the_current_session()
    {
        var old = OpenMouse();
        engine.Handle(Mouse(old, 1, left: 1));
        var s = OpenMouse();
        Assert.Equal(["Left down", "Left up"], mouse.Log);
        Assert.False((bool)Open(engine.Handle(Mouse(old, 9, x: 50)))!["ok"]!);
        Assert.True((bool)Open(engine.Handle(Mouse(s, 1, ask: true)))!["ok"]!);
        Assert.Equal(2, mouse.Log.Count);
        Assert.Null(engine.Handle(Wire.Seal(RandomNumberGenerator.GetBytes(32), new byte[MouseSession.PacketSize], Wire.Kind.Mouse)));
    }

    [Fact]
    public void Status_echoes_and_gives_a_ticket()
    {
        var s = Send(new { c = "abc" });
        Assert.Equal("abc", (string)s["c"]!);
        Assert.Equal(32, ((string)s["n"]!).Length);
        Assert.Null(s["left"]);
    }

    [Fact]
    public void Wrong_key_garbage_and_reflected_replies_get_silence()
    {
        Assert.Null(engine.Handle(Wire.Seal(RandomNumberGenerator.GetBytes(32), "{}", reply: false)));
        Assert.Null(engine.Handle([1, 2, 3]));
        Assert.Null(engine.Handle(Wire.Seal(key, "{\"c\":\"x\"}", reply: true)));
        Assert.Null(engine.Handle(Wire.Seal(key, "[]", reply: false)));
    }

    [Fact]
    public async Task Command_without_a_valid_ticket_does_nothing()
    {
        Assert.False((bool)Send(new { c = "x", @do = "sleep" })["ok"]!);
        Assert.False((bool)Send(new { c = "x", @do = "sleep", n = "made-up" })["ok"]!);
        await Task.Delay(1000);
        Assert.Empty(Calls);
    }

    [Fact]
    public async Task Repeated_command_runs_once()
    {
        var packet = Pack(new { c = "x", @do = "sleep", n = Ticket() });
        Assert.True((bool)Open(engine.Handle(packet))!["ok"]!);
        Assert.True((bool)Open(engine.Handle(packet))!["ok"]!);
        await Task.Delay(1200);
        Assert.Equal(["sleep"], Calls);
    }

    [Fact]
    public async Task Countdown_can_be_cancelled_from_the_phone()
    {
        Send(new { c = "x", @do = "shutdown", n = Ticket() });
        Assert.InRange((int)Send(new { c = "x" })["left"]!, 28, 30);
        var s = Send(new { c = "x", @do = "cancel", n = Ticket() });
        Assert.Null(s["left"]);
        // An OK pressed on the message left on screen must not count any more.
        power.Answer.SetResult(Answer.Now);
        await Task.Delay(300);
        Assert.Empty(Calls);
    }

    [Fact]
    public async Task Cancelling_at_the_pc_is_reported()
    {
        Send(new { c = "x", @do = "shutdown", n = Ticket() });
        power.Answer.SetResult(Answer.Cancel);
        await Task.Delay(300);
        var s = Send(new { c = "x" });
        Assert.Null(s["left"]);
        Assert.Equal("refused", (string)s["problem"]!);
        Assert.Empty(Calls);
    }

    [Fact]
    public async Task Ok_at_the_pc_shuts_down_once_without_force()
    {
        Send(new { c = "x", @do = "shutdown", n = Ticket() });
        power.Answer.SetResult(Answer.Now);
        await Task.Delay(300);
        Assert.Equal(["shutdown:False"], Calls);
        Assert.True((bool)Send(new { c = "x" })["stopping"]!);
    }

    [Fact]
    public async Task Countdown_ends_in_one_shutdown()
    {
        Send(new { c = "x", @do = "shutdown", n = Ticket() });
        await Task.Delay(TimeSpan.FromSeconds(RemoteEngine.CountdownSeconds - 2));
        Assert.Empty(Calls);
        await Task.Delay(3000);
        Assert.Equal(["shutdown:False"], Calls);
    }

    [Fact]
    public async Task Nobody_signed_in_shuts_down_right_away_and_failure_is_reported()
    {
        (power.SomeoneSignedIn, power.Error) = (false, 1271);
        Send(new { c = "x", @do = "shutdown", n = Ticket() });
        await Task.Delay(1200);
        Assert.Equal(["shutdown:False"], Calls);
        var s = Send(new { c = "x" });
        Assert.Equal("failed:1271", (string)s["problem"]!);
        Assert.False((bool)s["stopping"]!);
    }
}
