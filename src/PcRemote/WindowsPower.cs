using System.Runtime.InteropServices;

namespace PcRemote;

public sealed class WindowsPower(Action<string> log) : IPower
{
    private static readonly TimeSpan AwakeFor = TimeSpan.FromMinutes(5);
    private long awakeUntil;

    public bool SomeoneSignedIn
    {
        get
        {
            const int userName = 5;
            if (!WTSQuerySessionInformationW(0, WTSGetActiveConsoleSessionId(), userName, out var buffer, out _)) return true;
            try { return !string.IsNullOrEmpty(Marshal.PtrToStringUni(buffer)); }
            finally { WTSFreeMemory(buffer); }
        }
    }

    public Answer Ask(int seconds)
    {
        // OK/Cancel with Cancel as default: a stray Enter must not shut the PC down.
        const uint style = 0x1 | 0x30 | 0x100 | 0x10000 | 0x40000;
        const string title = "Desligar o PC";
        var text = $"O celular pediu para desligar este PC. Ele desliga em {seconds} segundos.\n\nOK: desligar agora.\nCancelar: manter ligado.";
        if (!WTSSendMessageW(0, WTSGetActiveConsoleSessionId(), title, title.Length * 2, text, text.Length * 2, style, seconds, out var answer, true))
            log($"message failed: {Marshal.GetLastPInvokeError()}");
        return answer switch { 1 => Answer.Now, 2 => Answer.Cancel, _ => Answer.Timeout };
    }

    public int Shutdown(bool force)
    {
        EnableShutdownPrivilege();
        const uint planned = 0x80000000;
        var error = InitiateSystemShutdownExW(null, null, 0, force, false, planned) ? 0 : Marshal.GetLastPInvokeError();
        const int alreadyShuttingDown = 1115;
        if (force && error == alreadyShuttingDown)
        {
            // A polite shutdown is stuck waiting for a program. Push it through.
            const uint powerOff = 0x8, forceApps = 0x4;
            error = ExitWindowsEx(powerOff | forceApps, planned) ? 0 : Marshal.GetLastPInvokeError();
        }
        log($"shutdown force={force} error={error}");
        return error;
    }

    public int Sleep()
    {
        EnableShutdownPrivilege();
        log("sleep");
        var error = SetSuspendState(false, false, false) ? 0 : Marshal.GetLastPInvokeError();
        log($"back from sleep, error={error}");
        return error;
    }

    public void StayAwake()
    {
        var until = Environment.TickCount64 + (long)AwakeFor.TotalMilliseconds;
        if (Interlocked.Exchange(ref awakeUntil, until) > Environment.TickCount64) return;
        log("staying awake");
        new Thread(() =>
        {
            const uint continuous = 0x80000000, system = 0x1, display = 0x2;
            // The request belongs to this thread and ends with it.
            SetThreadExecutionState(continuous | system | display);
            while (Interlocked.Read(ref awakeUntil) is var end && end > Environment.TickCount64)
                Thread.Sleep((int)Math.Min(end - Environment.TickCount64 + 1, 60_000));
            SetThreadExecutionState(continuous);
        }) { IsBackground = true }.Start();
    }

    /// <summary>
    /// Schedules a shutdown two minutes away and calls it off at once. Shows whether Windows
    /// accepts the request from this account without turning anything off.
    /// </summary>
    public static string Probe()
    {
        EnableShutdownPrivilege();
        const uint planned = 0x80000000;
        if (!InitiateSystemShutdownExW(null, "Teste do controle pelo celular. Nada vai desligar.", 120, false, false, planned))
            return $"refused:{Marshal.GetLastPInvokeError()}";
        for (var i = 0; i < 20; i++)
        {
            if (AbortSystemShutdownW(null)) return "accepted";
            Thread.Sleep(250);
        }
        return $"accepted, abort failed:{Marshal.GetLastPInvokeError()}";
    }

    private static void EnableShutdownPrivilege()
    {
        if (!OpenProcessToken(-1, 0x28, out var token)) return;
        try
        {
            var p = new TokenPrivileges { Count = 1, Attributes = 2 };
            if (LookupPrivilegeValueW(null, "SeShutdownPrivilege", out p.Luid)) AdjustTokenPrivileges(token, false, ref p, 0, 0, 0);
        }
        finally { CloseHandle(token); }
    }

    [StructLayout(LayoutKind.Sequential, Pack = 4)]
    private struct TokenPrivileges { public uint Count; public long Luid; public uint Attributes; }

    [DllImport("advapi32", SetLastError = true)] private static extern bool OpenProcessToken(nint process, uint access, out nint token);
    [DllImport("advapi32", SetLastError = true, CharSet = CharSet.Unicode)] private static extern bool LookupPrivilegeValueW(string? system, string name, out long luid);
    [DllImport("advapi32", SetLastError = true)] private static extern bool AdjustTokenPrivileges(nint token, bool disableAll, ref TokenPrivileges state, int length, nint previous, nint returned);
    [DllImport("advapi32", SetLastError = true, CharSet = CharSet.Unicode)] private static extern bool InitiateSystemShutdownExW(string? machine, string? message, uint timeout, bool force, bool reboot, uint reason);
    [DllImport("advapi32", SetLastError = true, CharSet = CharSet.Unicode)] private static extern bool AbortSystemShutdownW(string? machine);
    [DllImport("user32", SetLastError = true)] private static extern bool ExitWindowsEx(uint flags, uint reason);
    [DllImport("kernel32")] private static extern bool CloseHandle(nint handle);
    [DllImport("kernel32")] private static extern uint SetThreadExecutionState(uint flags);
    [DllImport("kernel32")] private static extern int WTSGetActiveConsoleSessionId();
    [DllImport("powrprof", SetLastError = true)] [return: MarshalAs(UnmanagedType.U1)]
    private static extern bool SetSuspendState([MarshalAs(UnmanagedType.U1)] bool hibernate, [MarshalAs(UnmanagedType.U1)] bool force, [MarshalAs(UnmanagedType.U1)] bool noWake);
    [DllImport("wtsapi32", SetLastError = true, CharSet = CharSet.Unicode)] private static extern bool WTSSendMessageW(nint server, int session, string title, int titleBytes, string text, int textBytes, uint style, int timeout, out int answer, bool wait);
    [DllImport("wtsapi32", SetLastError = true)] private static extern bool WTSQuerySessionInformationW(nint server, int session, int what, out nint buffer, out int bytes);
    [DllImport("wtsapi32")] private static extern void WTSFreeMemory(nint buffer);
}

/// <summary>For tests: shows the real message but never turns anything off.</summary>
public sealed class RehearsalPower(Action<string> log) : IPower
{
    private readonly WindowsPower real = new(log);
    public bool SomeoneSignedIn => real.SomeoneSignedIn;
    public Answer Ask(int seconds) { var a = real.Ask(seconds); log($"answer: {a}"); return a; }
    public int Shutdown(bool force) { log($"WOULD shut down, force={force}"); return 0; }
    public int Sleep() { log("WOULD sleep"); return 0; }
    public void StayAwake() => log("WOULD stay awake");
}
