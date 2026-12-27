using System.ComponentModel;
using System.Diagnostics;
using System.IO.Pipes;
using System.Runtime.InteropServices;

namespace PcRemote;

/// <summary>
/// A service lives apart from the desktop and cannot move its pointer or type. This starts a small helper
/// ("PcRemote.dll --pointer") in the session on screen and feeds it through a pipe.
///
/// The helper runs as the system, like the service: otherwise the pointer would freeze over
/// administrator windows, permission prompts and the lock screen, which a real mouse does not.
/// </summary>
public sealed class DesktopInput(Action<string> log, bool asService) : IInput
{
    private Stream? pipe;
    private int session = -1;
    private long retryAt;

    public void Move(int dx, int dy) => Send(InputHelper.Move, dx, dy);
    public void Wheel(int vertical, int horizontal) => Send(InputHelper.Wheel, vertical, horizontal);
    public void Button(MouseButton button, bool down) => Send(InputHelper.Press, (int)button, down ? 1 : 0);

    public void Type(char unit) => Send(InputHelper.Text, unit, 0);
    public void Key(int code, bool down) => Send(InputHelper.Key, code, down ? 1 : 0);

    public void Rest()
    {
        // The helper ends when its pipe closes.
        pipe?.Dispose();
        pipe = null;
    }

    private void Send(int what, int a, int b)
    {
        try
        {
            var active = WTSGetActiveConsoleSessionId();
            if (asService && pipe is not null && active != session) Rest();
            if (pipe is null)
            {
                if (Environment.TickCount64 < retryAt) return;
                session = active;
                pipe = asService ? StartInSession(active) : StartHere();
            }
            Span<byte> frame = stackalloc byte[InputHelper.FrameSize];
            MemoryMarshal.Write(frame, what);
            MemoryMarshal.Write(frame[4..], a);
            MemoryMarshal.Write(frame[8..], b);
            pipe.Write(frame);
            pipe.Flush();
        }
        catch (Exception e) when (e is IOException or Win32Exception)
        {
            log($"pointer helper: {e.Message}");
            Rest();
            retryAt = Environment.TickCount64 + 1000;
        }
    }

    private static string Dll => Path.Combine(AppContext.BaseDirectory, "PcRemote.dll");

    private static Stream StartHere()
    {
        var info = new ProcessStartInfo(Environment.ProcessPath!) { RedirectStandardInput = true, UseShellExecute = false, CreateNoWindow = true };
        info.ArgumentList.Add(Dll);
        info.ArgumentList.Add("--pointer");
        return Process.Start(info)!.StandardInput.BaseStream;
    }

    private static Stream StartInSession(int session)
    {
        const uint allAccess = 0xF01FF, noWindow = 0x08000000;
        const int impersonation = 2, primary = 1, tokenSessionId = 12, useStdHandles = 0x100;

        nint own = 0, token = 0;
        var server = new AnonymousPipeServerStream(PipeDirection.Out, HandleInheritability.Inheritable);
        try
        {
            Check(OpenProcessToken(-1, 0x2 | 0x8, out own));
            Check(DuplicateTokenEx(own, allAccess, 0, impersonation, primary, out token));
            Check(SetTokenInformation(token, tokenSessionId, ref session, sizeof(int)));
            var startup = new StartupInfo
            {
                Size = Marshal.SizeOf<StartupInfo>(),
                Desktop = @"winsta0\default",
                Flags = useStdHandles,
                StdInput = server.ClientSafePipeHandle.DangerousGetHandle(),
            };
            var command = new System.Text.StringBuilder($"\"{Environment.ProcessPath}\" \"{Dll}\" --pointer");
            Check(CreateProcessAsUserW(token, null, command, 0, 0, true, noWindow, 0, AppContext.BaseDirectory, ref startup, out var process));
            CloseHandle(process.Process);
            CloseHandle(process.Thread);
            server.DisposeLocalCopyOfClientHandle();
            return server;
        }
        catch
        {
            server.Dispose();
            throw;
        }
        finally
        {
            if (own != 0) CloseHandle(own);
            if (token != 0) CloseHandle(token);
        }
    }

    private static void Check(bool ok)
    {
        if (!ok) throw new Win32Exception(Marshal.GetLastPInvokeError());
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct StartupInfo
    {
        public int Size;
        public string? Reserved, Desktop, Title;
        public int X, Y, Width, Height, CharsX, CharsY, Fill, Flags;
        public short Show, Reserved2Size;
        public nint Reserved2, StdInput, StdOutput, StdError;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct ProcessInfo { public nint Process, Thread; public int ProcessId, ThreadId; }

    [DllImport("kernel32")] private static extern int WTSGetActiveConsoleSessionId();
    [DllImport("kernel32")] private static extern bool CloseHandle(nint handle);
    [DllImport("advapi32", SetLastError = true)] private static extern bool OpenProcessToken(nint process, uint access, out nint token);
    [DllImport("advapi32", SetLastError = true)] private static extern bool DuplicateTokenEx(nint token, uint access, nint attributes, int level, int type, out nint copy);
    [DllImport("advapi32", SetLastError = true)] private static extern bool SetTokenInformation(nint token, int what, ref int value, int size);
    [DllImport("advapi32", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CreateProcessAsUserW(nint token, string? application, System.Text.StringBuilder command, nint processAttributes, nint threadAttributes, bool inherit, uint flags, nint environment, string directory, ref StartupInfo startup, out ProcessInfo process);
}

/// <summary>The helper's side: reads frames and turns them into pointer and keyboard input until the pipe closes.</summary>
public static class InputHelper
{
    public const int FrameSize = 12, Move = 1, Wheel = 2, Press = 3, Text = 4, Key = 5;

    /// <summary>Some programs miss a click whose press and release arrive together.</summary>
    private const int ShortestClickMs = 15;

    private static long pressedAt;

    public static void Run()
    {
        using var input = Console.OpenStandardInput();
        var frame = new byte[FrameSize];
        while (input.ReadAtLeast(frame, FrameSize, throwOnEndOfStream: false) == FrameSize)
            Inject(BitConverter.ToInt32(frame, 0), BitConverter.ToInt32(frame, 4), BitConverter.ToInt32(frame, 8));
    }

    private static void Inject(int what, int a, int b)
    {
        switch (what)
        {
            case Move:
                Send(new MouseInput { X = a, Y = b, Flags = 0x1 });
                break;
            case Wheel:
                if (a != 0) Send(new MouseInput { Data = a, Flags = 0x800 });
                if (b != 0) Send(new MouseInput { Data = b, Flags = 0x1000 });
                break;
            case Press:
                var down = b != 0;
                if (down) pressedAt = Environment.TickCount64;
                else if (ShortestClickMs - (Environment.TickCount64 - pressedAt) is > 0 and var wait) Thread.Sleep((int)wait);
                // Left 2/4, right 8/16, middle 32/64. Swapped buttons are swapped back by Windows.
                Send(new MouseInput { Flags = (down ? 0x2u : 0x4u) << (2 * a) });
                break;
            case Text:
                Type((char)a);
                break;
            case Key:
                Strike(a, b != 0);
                break;
        }
    }

    private static void Type(char unit)
    {
        const int enter = 0x0D, tab = 0x09, shift = 0x10;
        const uint unicode = 0x4, up = 0x2;
        if (unit is '\n' or '\t')
        {
            Tap(unit == '\n' ? enter : tab);
            return;
        }
        if (Shortcut)
        {
            // Ctrl+C needs the C key itself, not the letter.
            var scan = VkKeyScanExW(unit, GetKeyboardLayout(GetWindowThreadProcessId(GetForegroundWindow(), 0)));
            if (scan != -1)
            {
                var shifted = (scan & 0x100) != 0 && !Held.Contains(shift);
                if (shifted) Strike(shift, true);
                Tap(scan & 0xFF);
                if (shifted) Strike(shift, false);
                return;
            }
        }
        Send(new KeyInput { Scan = unit, Flags = unicode });
        Send(new KeyInput { Scan = unit, Flags = unicode | up });
    }

    private static readonly HashSet<int> Held = [];

    /// <summary>Ctrl, Alt or the Windows key is down.</summary>
    private static bool Shortcut => Held.Contains(0x11) || Held.Contains(0x12) || Held.Contains(0x5B);

    private static void Tap(int code)
    {
        Strike(code, true);
        Strike(code, false);
    }

    private static void Strike(int code, bool down)
    {
        if (down) Held.Add(code);
        else Held.Remove(code);
        const uint extended = 0x1, up = 0x2;
        // Page Up to Down, Insert, Delete and the Windows keys share codes with the numeric pad.
        var flags = (code is >= 0x21 and <= 0x28 or 0x2D or 0x2E or 0x5B or 0x5C ? extended : 0) | (down ? 0 : up);
        Send(new KeyInput { Code = (ushort)code, Scan = (ushort)MapVirtualKeyW((uint)code, 0), Flags = flags });
    }

    private static void Send(MouseInput mouse) => Send(new Input { Mouse = mouse });
    private static void Send(KeyInput key) => Send(new Input { Kind = 1, Key = key });

    private static void Send(Input input)
    {
        if (Environment.TickCount64 - followedAt > 250) Follow();
        if (SendInput(1, ref input, Marshal.SizeOf<Input>()) == 1) return;
        Follow();
        SendInput(1, ref input, Marshal.SizeOf<Input>());
    }

    /// <summary>The lock screen and permission prompts live on another desktop. Stay on the one on screen.</summary>
    private static void Follow()
    {
        followedAt = Environment.TickCount64;
        const uint genericAll = 0x10000000;
        var desktop = OpenInputDesktop(0, false, genericAll);
        if (desktop == 0) return;
        var name = NameOf(desktop);
        if (name == currentName || !SetThreadDesktop(desktop))
        {
            CloseDesktop(desktop);
            return;
        }
        if (current != 0) CloseDesktop(current);
        (current, currentName) = (desktop, name);
    }

    private static string NameOf(nint desktop)
    {
        const int objectName = 2;
        var name = new char[64];
        return GetUserObjectInformationW(desktop, objectName, name, name.Length * sizeof(char), out var bytes) ? new string(name, 0, bytes / sizeof(char)) : "";
    }

    private static nint current;
    private static string? currentName;
    private static long followedAt = long.MinValue / 2;

    [StructLayout(LayoutKind.Sequential)]
    private struct MouseInput { public int X, Y, Data; public uint Flags, Time; public nint Extra; }

    [StructLayout(LayoutKind.Sequential)]
    private struct KeyInput { public ushort Code, Scan; public uint Flags, Time; public nint Extra; }

    /// <summary>Kind 0 is mouse, 1 is keyboard.</summary>
    [StructLayout(LayoutKind.Explicit)]
    private struct Input
    {
        [FieldOffset(0)] public int Kind;
        [FieldOffset(8)] public MouseInput Mouse;
        [FieldOffset(8)] public KeyInput Key;
    }

    [DllImport("user32")] private static extern uint MapVirtualKeyW(uint code, uint kind);
    [DllImport("user32", CharSet = CharSet.Unicode)] private static extern short VkKeyScanExW(char unit, nint layout);
    [DllImport("user32")] private static extern nint GetKeyboardLayout(uint thread);
    [DllImport("user32")] private static extern nint GetForegroundWindow();
    [DllImport("user32")] private static extern uint GetWindowThreadProcessId(nint window, nint process);
    [DllImport("user32", SetLastError = true, CharSet = CharSet.Unicode)] private static extern bool GetUserObjectInformationW(nint handle, int what, [Out] char[] value, int size, out int needed);

    [DllImport("user32", SetLastError = true)] private static extern uint SendInput(uint count, ref Input input, int size);
    [DllImport("user32", SetLastError = true)] private static extern nint OpenInputDesktop(uint flags, bool inherit, uint access);
    [DllImport("user32", SetLastError = true)] private static extern bool SetThreadDesktop(nint desktop);
    [DllImport("user32")] private static extern bool CloseDesktop(nint desktop);
}

/// <summary>For tests: moves and scrolls for real, only writes clicks and keys down.</summary>
public sealed class RehearsalInput(Action<string> log, IInput real) : IInput
{
    private int dx, dy, wheel, side, moves;
    public void Move(int x, int y) { real.Move(x, y); (dx, dy, moves) = (dx + x, dy + y, moves + 1); }
    public void Wheel(int v, int h) { (wheel, side) = (wheel + v, side + h); Report($"wheel {v},{h}"); }
    public void Button(MouseButton button, bool down) => Report($"{button} {(down ? "down" : "up")}");
    public void Type(char unit) => Report("one character");
    public void Key(int code, bool down) => Report($"key {code:X2} {(down ? "down" : "up")}");
    public void Rest() { Report("rest"); real.Rest(); }
    private void Report(string what) => log($"{what}   (total move {dx},{dy} in {moves}, wheel {wheel},{side})");
}
