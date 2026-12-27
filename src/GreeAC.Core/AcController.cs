using GreeAC.Core.Model;
using GreeAC.Core.Protocol;

namespace GreeAC.Core;

public enum ConnectionStatus
{
    Searching,
    Connected,
    Reconnecting,
    NotFound,
}

/// <summary>Device data worth persisting between runs.</summary>
public sealed record SavedDevice(string Mac, string Address, string Name, string? Firmware, DeviceBinding Binding);

/// <summary>
/// Owns the connection to one air conditioner: discovery, binding, polling,
/// optimistic commands and recovery when the device changes IP.
/// Events are raised on the thread pool; the UI marshals them.
/// </summary>
public sealed class AcController : IAsyncDisposable
{
    /// <summary>Ignore polls for this long after a command so the UI does not snap back.</summary>
    private static readonly TimeSpan CommandSettleTime = TimeSpan.FromSeconds(2);

    private readonly CancellationTokenSource _life = new();
    private readonly SemaphoreSlim _connectGate = new(1, 1);
    private GreeDevice? _device;
    private Task? _pollLoop;
    private TaskCompletionSource _pollNow = NewSignal();
    private DateTime _lastCommandUtc = DateTime.MinValue;
    private int _failures;
    private volatile bool _forceScan;

    public AcState State { get; private set; } = new();

    public ConnectionStatus Status { get; private set; } = ConnectionStatus.Searching;

    public DeviceInfo? Device => _device?.Info;

    public DateTime? LastUpdatedUtc { get; private set; }

    /// <summary>
    /// Interval while nobody is looking. Kept long on purpose: the Wi-Fi module is a weak
    /// device and was seen to hang (answers ping, ignores port 7000).
    /// </summary>
    public static readonly TimeSpan IdlePollInterval = TimeSpan.FromMinutes(5);

    /// <summary>Polling interval; shorten while the window is visible.</summary>
    public TimeSpan PollInterval { get; set; } = IdlePollInterval;

    public event EventHandler<AcState>? StateChanged;

    public event EventHandler<ConnectionStatus>? StatusChanged;

    /// <summary>Raised after a new binding is obtained, so the host can persist it.</summary>
    public event EventHandler<SavedDevice>? DeviceSaved;

    /// <summary>Raised when a command fails and the optimistic state was rolled back.</summary>
    public event EventHandler<Exception>? CommandFailed;

    public void Start(SavedDevice? saved)
    {
        if (saved is not null && System.Net.IPAddress.TryParse(saved.Address, out var ip))
        {
            _device = new GreeDevice(new DeviceInfo(saved.Mac, ip, saved.Name, saved.Firmware, null), saved.Binding);
        }

        _pollLoop = Task.Run(() => PollLoopAsync(_life.Token));
    }

    /// <summary>Wakes the poll loop immediately (window opened, network came back).</summary>
    public void RefreshNow() => _pollNow.TrySetResult();

    /// <summary>Forgets the current device address and scans the network again.</summary>
    public void Rediscover()
    {
        _forceScan = true;
        RefreshNow();
    }

    /// <summary>
    /// Applies <paramref name="changes"/> optimistically, sends them, and rolls
    /// back if the device rejects or does not answer.
    /// </summary>
    public async Task<bool> SendAsync(IReadOnlyDictionary<string, int> changes)
    {
        var before = State;
        _lastCommandUtc = DateTime.UtcNow;
        SetState(State.Apply(changes));

        var device = _device;
        if (device is null)
        {
            SetState(before);
            CommandFailed?.Invoke(this, new InvalidOperationException("Ar-condicionado não conectado."));
            return false;
        }

        try
        {
            await device.SetAsync(changes, _life.Token).ConfigureAwait(false);
            _lastCommandUtc = DateTime.UtcNow;
            SetStatus(ConnectionStatus.Connected);
            return true;
        }
        catch (Exception ex) when (ex is not OperationCanceledException)
        {
            _lastCommandUtc = DateTime.MinValue;
            SetState(before);
            CommandFailed?.Invoke(this, ex);
            RefreshNow();
            return false;
        }
    }

    private async Task PollLoopAsync(CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            try
            {
                await PollOnceAsync(token).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested)
            {
                return;
            }
            catch (Exception)
            {
                // PollOnceAsync reports status itself; keep looping.
            }

            var delay = Status == ConnectionStatus.Connected
                ? PollInterval
                : RetryDelay(_failures);

            var signal = _pollNow;
            try
            {
                await Task.WhenAny(Task.Delay(delay, token), signal.Task).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                return;
            }

            if (signal.Task.IsCompleted)
            {
                _pollNow = NewSignal();
            }
        }
    }

    private async Task PollOnceAsync(CancellationToken token)
    {
        // After repeated failures the device may have moved to another IP: rescan, but only
        // now and then. A scan sweeps the whole subnet, so it must not run on every retry.
        if (_device is null || _forceScan || ShouldRescan(_failures))
        {
            _forceScan = false;
            await ConnectAsync(token).ConfigureAwait(false);
            if (_device is null)
            {
                return;
            }
        }

        var started = DateTime.UtcNow;
        try
        {
            var state = await _device.GetStateAsync(State, token).ConfigureAwait(false);
            _failures = 0;
            LastUpdatedUtc = DateTime.UtcNow;

            // A command sent while this poll was in flight wins over the stale reading.
            if (started > _lastCommandUtc + CommandSettleTime)
            {
                SetState(state);
            }

            SetStatus(ConnectionStatus.Connected);
        }
        catch (GreeProtocolException)
        {
            _failures++;
            SetStatus(ConnectionStatus.Reconnecting);
        }
    }

    /// <summary>Quick retries first (3, 6, 9 s...), then once a minute, then every 5 minutes.</summary>
    internal static TimeSpan RetryDelay(int failures) => failures switch
    {
        <= 10 => TimeSpan.FromSeconds(3 * Math.Max(1, failures)),
        <= 20 => TimeSpan.FromMinutes(1),
        _ => IdlePollInterval,
    };

    /// <summary>On the 3rd failure, then every 10th.</summary>
    internal static bool ShouldRescan(int failures) => failures == 3 || (failures > 3 && failures % 10 == 0);

    private async Task ConnectAsync(CancellationToken token)
    {
        await _connectGate.WaitAsync(token).ConfigureAwait(false);
        try
        {
            SetStatus(_device is null ? ConnectionStatus.Searching : ConnectionStatus.Reconnecting);

            var known = _device?.Info.Mac;
            var devices = await GreeDiscovery.ScanAsync(TimeSpan.FromSeconds(3), token).ConfigureAwait(false);
            var match = known is null
                ? devices.FirstOrDefault()
                : devices.FirstOrDefault(d => string.Equals(d.Mac, known, StringComparison.OrdinalIgnoreCase));

            if (match is null)
            {
                // With no known device nothing else counts failures, so back off here.
                _failures = _device is null ? _failures + 1 : Math.Max(_failures, 3);
                SetStatus(_device is null ? ConnectionStatus.NotFound : ConnectionStatus.Reconnecting);
                return;
            }

            if (_device is not null && known is not null)
            {
                _device.UpdateAddress(match.Address);
            }
            else
            {
                _device?.Dispose();
                _device = new GreeDevice(match);
            }

            try
            {
                // Re-bind after a move: the key survives, but a reset module issues a new one.
                await _device.GetStateAsync(State, token).ConfigureAwait(false);
            }
            catch (GreeProtocolException)
            {
                await _device.BindAsync(token).ConfigureAwait(false);
            }

            _failures = 0;
            if (_device.Binding is { } binding)
            {
                var info = _device.Info;
                DeviceSaved?.Invoke(this, new SavedDevice(info.Mac, info.Address.ToString(), info.Name, info.Firmware, binding));
            }
        }
        catch (GreeProtocolException)
        {
            _failures = Math.Max(_failures, 3);
            SetStatus(ConnectionStatus.NotFound);
        }
        finally
        {
            _connectGate.Release();
        }
    }

    private void SetState(AcState state)
    {
        if (state == State)
        {
            return;
        }

        State = state;
        StateChanged?.Invoke(this, state);
    }

    private void SetStatus(ConnectionStatus status)
    {
        if (status == Status)
        {
            return;
        }

        Status = status;
        StatusChanged?.Invoke(this, status);
    }

    private static TaskCompletionSource NewSignal() => new(TaskCreationOptions.RunContinuationsAsynchronously);

    public async ValueTask DisposeAsync()
    {
        _life.Cancel();
        if (_pollLoop is not null)
        {
            try
            {
                await _pollLoop.ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
            }
        }

        _device?.Dispose();
        _connectGate.Dispose();
        _life.Dispose();
    }
}
