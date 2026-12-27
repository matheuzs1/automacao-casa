using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace PcRemote;

public enum Answer { Timeout, Now, Cancel }

/// <summary>What the PC can do. Return values are Win32 error codes, 0 meaning success.</summary>
public interface IPower
{
    bool SomeoneSignedIn { get; }

    /// <summary>Asks the person at the PC. Blocks until an answer or the timeout.</summary>
    Answer Ask(int seconds);

    int Shutdown(bool force);
    int Sleep();

    /// <summary>Keeps a PC woken from the network from dozing off again after two minutes.</summary>
    void StayAwake();
}

/// <summary>
/// Answers the phone. A status query returns a one-time ticket; a command must carry a fresh
/// ticket, so a recorded packet cannot be replayed. Anything not sealed with the key gets silence.
/// </summary>
public sealed class RemoteEngine(byte[] key, IPower power, IInput input, TimeProvider clock)
{
    public const int CountdownSeconds = 30;
    private const int MaxTickets = 256;
    private static readonly TimeSpan TicketLife = TimeSpan.FromSeconds(30);
    private static readonly TimeSpan BlockedAfter = TimeSpan.FromSeconds(40);
    private static readonly TimeSpan ProblemLife = TimeSpan.FromMinutes(1);
    private static readonly TimeSpan BlockedUntil = TimeSpan.FromMinutes(5);

    private static readonly TimeSpan MouseLost = TimeSpan.FromSeconds(1.5);
    private static readonly TimeSpan MouseIdle = TimeSpan.FromSeconds(60);

    /// <summary>Lets the reply leave before the network goes down.</summary>
    private static readonly TimeSpan ReplyGrace = TimeSpan.FromMilliseconds(700);

    private sealed class Countdown(DateTimeOffset deadline)
    {
        public DateTimeOffset Deadline { get; } = deadline;
        public CancellationTokenSource Stop { get; } = new();
    }

    private readonly Lock gate = new();
    private readonly Dictionary<string, DateTimeOffset> tickets = [];
    private readonly Dictionary<string, DateTimeOffset> used = [];
    private Countdown? countdown;
    private MouseSession? pointer;
    private KeySession? keys;
    private DateTimeOffset pointerOpened;
    private ITimer? pointerWatch;
    private DateTimeOffset? stoppingSince;
    private (string Text, DateTimeOffset At)? problem;

    public byte[]? Handle(ReadOnlySpan<byte> packet)
    {
        if (Wire.Is(Wire.Kind.Mouse, packet)) return Point(packet);
        if (Wire.Is(Wire.Kind.Keys, packet)) return Strike(packet);
        if (Wire.Open(key, packet, reply: false) is not { } text) return null;
        try
        {
            var request = JsonNode.Parse(text)!.AsObject();
            var accepted = request["do"] is not { } action || Accept((string?)request["n"], (string)action!, (bool?)request["force"] ?? false);
            return Wire.Seal(key, Status((string?)request["c"], accepted).ToJsonString(), reply: true);
        }
        catch (Exception e) when (e is JsonException or InvalidOperationException or FormatException or NullReferenceException)
        {
            return null;
        }
    }

    private byte[]? Point(ReadOnlySpan<byte> packet)
    {
        if (Wire.Open(key, packet, Wire.Kind.Mouse) is not { } p) return null;
        bool known;
        lock (gate) known = pointer?.Apply(p, clock.GetUtcNow()) ?? false;
        if (known && !MouseSession.WantsAnswer(p)) return null;
        return Wire.Seal(key, new JsonObject { ["c"] = "mouse", ["ok"] = known }.ToJsonString(), reply: true);
    }

    private byte[]? Strike(ReadOnlySpan<byte> packet)
    {
        if (Wire.Open(key, packet, Wire.Kind.Keys) is not { } p) return null;
        lock (gate)
        {
            var known = keys?.Apply(p) ?? false;
            return Wire.Seal(key, new JsonObject { ["c"] = "mouse", ["ok"] = known, ["k"] = known ? keys!.Done : 0 }.ToJsonString(), reply: true);
        }
    }

    private void OpenPointer(string ticket)
    {
        pointer?.Release();
        keys?.Release();
        var id = Convert.FromHexString(ticket);
        (pointer, keys) = (new MouseSession(id, input), new KeySession(id, input));
        pointerOpened = clock.GetUtcNow();
        pointerWatch ??= clock.CreateTimer(_ =>
        {
            lock (gate)
            {
                if (pointer is not { } session) return;
                var now = clock.GetUtcNow();
                var last = session.LastPacket == default ? pointerOpened : session.LastPacket;
                if (now - last > MouseLost)
                {
                    session.Release();
                    keys?.Release();
                }
                if (now - last <= MouseIdle) return;
                (pointer, keys) = (null, null);
                pointerWatch?.Dispose();
                pointerWatch = null;
                input.Rest();
            }
        }, null, TimeSpan.FromMilliseconds(500), TimeSpan.FromMilliseconds(500));
    }

    private JsonObject Status(string? echo, bool accepted)
    {
        lock (gate)
        {
            var now = clock.GetUtcNow();
            Forget(tickets, now);
            Forget(used, now);
            if (tickets.Count >= MaxTickets) tickets.Remove(tickets.MinBy(t => t.Value).Key);
            var ticket = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
            tickets[ticket] = now + TicketLife;

            if (stoppingSince is { } since)
            {
                if (now - since > BlockedUntil) stoppingSince = null;
                else if (now - since > BlockedAfter) problem = ("blocked", now);
            }
            if (problem is { } old && now - old.At > ProblemLife) problem = null;
            return new JsonObject
            {
                ["c"] = echo,
                ["n"] = ticket,
                ["ok"] = accepted,
                ["left"] = countdown is { } c ? Math.Max(0, (int)Math.Ceiling((c.Deadline - now).TotalSeconds)) : null,
                ["stopping"] = stoppingSince is not null,
                ["problem"] = problem?.Text,
            };
        }
    }

    private static void Forget(Dictionary<string, DateTimeOffset> map, DateTimeOffset now)
    {
        foreach (var old in map.Where(t => t.Value < now).Select(t => t.Key).ToList()) map.Remove(old);
    }

    private bool Accept(string? ticket, string action, bool force)
    {
        lock (gate)
        {
            if (ticket is null) return false;
            var now = clock.GetUtcNow();
            // The phone repeats a command when the reply is lost. Confirm it, do not run it twice.
            if (used.ContainsKey(ticket)) return true;
            if (!tickets.Remove(ticket, out var expires) || expires < now) return false;
            used[ticket] = now + TicketLife;

            switch (action)
            {
                case "shutdown":
                    problem = null;
                    if (force || !power.SomeoneSignedIn) { CancelCountdown(); Later(() => Stop(force)); }
                    else if (countdown is null) BeginCountdown(now);
                    return true;
                case "cancel":
                    CancelCountdown();
                    return true;
                case "sleep":
                    problem = null;
                    CancelCountdown();
                    Later(() => Report(power.Sleep()));
                    return true;
                case "awake":
                    power.StayAwake();
                    return true;
                case "mouse":
                    // The ticket doubles as the session's name; both sides already know it.
                    OpenPointer(ticket);
                    return true;
                default:
                    return false;
            }
        }
    }

    private void BeginCountdown(DateTimeOffset now)
    {
        var mine = countdown = new Countdown(now + TimeSpan.FromSeconds(CountdownSeconds));
        // Our own clock decides; the message on screen can only hurry it up or call it off.
        Task.Delay(TimeSpan.FromSeconds(CountdownSeconds), clock, mine.Stop.Token)
            .ContinueWith(_ => Finish(mine), CancellationToken.None, TaskContinuationOptions.OnlyOnRanToCompletion, TaskScheduler.Default);
        Task.Factory.StartNew(() =>
        {
            switch (power.Ask(CountdownSeconds))
            {
                case Answer.Now:
                    Finish(mine);
                    break;
                case Answer.Cancel:
                    lock (gate)
                    {
                        if (countdown != mine) return;
                        CancelCountdown();
                        problem = ("refused", clock.GetUtcNow());
                    }
                    break;
            }
        }, CancellationToken.None, TaskCreationOptions.LongRunning, TaskScheduler.Default);
    }

    private void Finish(Countdown mine)
    {
        lock (gate)
        {
            // Cancelled, or already carried out.
            if (countdown != mine) return;
            CancelCountdown();
        }
        Stop(force: false);
    }

    private void CancelCountdown()
    {
        countdown?.Stop.Cancel();
        countdown = null;
    }

    private void Stop(bool force)
    {
        lock (gate) stoppingSince = clock.GetUtcNow();
        var error = power.Shutdown(force);
        if (error != 0) lock (gate) stoppingSince = null;
        Report(error);
    }

    private void Report(int error)
    {
        if (error != 0) lock (gate) problem = ($"failed:{error}", clock.GetUtcNow());
    }

    private void Later(Action action) => Task.Delay(ReplyGrace, clock).ContinueWith(_ => action(), TaskScheduler.Default);
}
