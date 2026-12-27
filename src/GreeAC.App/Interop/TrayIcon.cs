using System.Runtime.InteropServices;

namespace GreeAC.App.Interop;

/// <summary>One entry of the tray context menu.</summary>
internal sealed record TrayMenuItem(string Text, Action? OnClick, bool Checked = false, bool IsDefault = false)
{
    public static readonly TrayMenuItem Separator = new("-", null);
}

/// <summary>
/// Notification-area icon backed by a hidden Win32 window. The same window
/// receives "show yourself" messages from a second launch (taskbar pin click).
/// </summary>
internal sealed class TrayIcon : IDisposable
{
    public const string WindowClass = "GreeAC.TrayHost";
    public const uint WM_TRAY = Win32.WM_APP + 1;
    public const uint WM_SHOWAPP = Win32.WM_APP + 2;

    private readonly Win32.WndProc _wndProc;
    private readonly uint _taskbarCreated;
    private readonly IntPtr _hwnd;
    private IntPtr _icon;
    private string _tooltip = "Ar-condicionado";
    private bool _added;

    public TrayIcon()
    {
        _wndProc = WndProc; // Keep the delegate alive for the lifetime of the window.
        _taskbarCreated = Win32.RegisterWindowMessage("TaskbarCreated");

        var wc = new Win32.WNDCLASSEX
        {
            cbSize = Marshal.SizeOf<Win32.WNDCLASSEX>(),
            lpfnWndProc = Marshal.GetFunctionPointerForDelegate(_wndProc),
            hInstance = Win32.GetModuleHandle(null),
            lpszClassName = WindowClass,
        };
        Win32.RegisterClassEx(ref wc);

        // A plain hidden top-level window: findable by FindWindow and gets the TaskbarCreated broadcast.
        _hwnd = Win32.CreateWindowEx(0, WindowClass, "GreeAC", 0, 0, 0, 0, 0, IntPtr.Zero, IntPtr.Zero, wc.hInstance, IntPtr.Zero);
        Win32.EnableDarkMenus();
    }

    public IntPtr Handle => _hwnd;

    public event Action? LeftClick;

    public event Action? ShowRequested;

    /// <summary>Raised when the light/dark taskbar setting changes, so the glyph can be redrawn.</summary>
    public event Action? TaskbarThemeChanged;

    /// <summary>Builds the context menu on demand so it reflects current state.</summary>
    public Func<IReadOnlyList<TrayMenuItem>>? MenuFactory { get; set; }

    /// <summary>Sets the icon (ownership of <paramref name="hIcon"/> transfers here) and tooltip.</summary>
    public void Update(IntPtr hIcon, string tooltip)
    {
        var old = _icon;
        _icon = hIcon;
        _tooltip = tooltip.Length > 127 ? tooltip[..127] : tooltip;
        Apply(_added ? Win32.NIM_MODIFY : Win32.NIM_ADD);
        _added = true;

        if (old != IntPtr.Zero)
        {
            Win32.DestroyIcon(old);
        }
    }

    private void Apply(uint message)
    {
        var data = new Win32.NOTIFYICONDATA
        {
            cbSize = Marshal.SizeOf<Win32.NOTIFYICONDATA>(),
            hWnd = _hwnd,
            uID = 1,
            uFlags = Win32.NIF_MESSAGE | Win32.NIF_ICON | Win32.NIF_TIP | Win32.NIF_SHOWTIP,
            uCallbackMessage = WM_TRAY,
            hIcon = _icon,
            szTip = _tooltip,
            szInfo = string.Empty,
            szInfoTitle = string.Empty,
        };
        Win32.Shell_NotifyIcon(message, ref data);
    }

    private IntPtr WndProc(IntPtr hWnd, uint msg, IntPtr wParam, IntPtr lParam)
    {
        if (msg == WM_TRAY)
        {
            switch ((uint)(lParam.ToInt64() & 0xFFFF))
            {
                case Win32.WM_LBUTTONUP:
                    LeftClick?.Invoke();
                    break;
                case Win32.WM_RBUTTONUP:
                case Win32.WM_CONTEXTMENU:
                    ShowMenu();
                    break;
            }

            return IntPtr.Zero;
        }

        if (msg == WM_SHOWAPP)
        {
            ShowRequested?.Invoke();
            return IntPtr.Zero;
        }

        if (msg == Win32.WM_SETTINGCHANGE && lParam != IntPtr.Zero
            && Marshal.PtrToStringUni(lParam) == "ImmersiveColorSet")
        {
            TaskbarThemeChanged?.Invoke();
        }

        if (msg == _taskbarCreated && _added)
        {
            // Explorer restarted: the icon is gone, add it again.
            Apply(Win32.NIM_ADD);
            return IntPtr.Zero;
        }

        return Win32.DefWindowProc(hWnd, msg, wParam, lParam);
    }

    private void ShowMenu()
    {
        var items = MenuFactory?.Invoke();
        if (items is null || items.Count == 0)
        {
            return;
        }

        var menu = Win32.CreatePopupMenu();
        try
        {
            for (var i = 0; i < items.Count; i++)
            {
                var item = items[i];
                if (ReferenceEquals(item, TrayMenuItem.Separator))
                {
                    Win32.AppendMenu(menu, Win32.MF_SEPARATOR, UIntPtr.Zero, null);
                    continue;
                }

                var flags = Win32.MF_STRING
                    | (item.Checked ? Win32.MF_CHECKED : 0)
                    | (item.IsDefault ? Win32.MF_DEFAULT : 0)
                    | (item.OnClick is null ? Win32.MF_GRAYED : 0);
                Win32.AppendMenu(menu, flags, (UIntPtr)(uint)(i + 1), item.Text);
            }

            Win32.GetCursorPos(out var pt);
            Win32.SetForegroundWindow(_hwnd); // Required, or the menu will not close on outside click.
            var chosen = Win32.TrackPopupMenuEx(
                menu, Win32.TPM_RETURNCMD | Win32.TPM_RIGHTBUTTON | Win32.TPM_BOTTOMALIGN | Win32.TPM_RIGHTALIGN,
                pt.X, pt.Y, _hwnd, IntPtr.Zero);
            Win32.PostMessage(_hwnd, Win32.WM_NULL, IntPtr.Zero, IntPtr.Zero);

            if (chosen > 0 && chosen <= items.Count)
            {
                items[chosen - 1].OnClick?.Invoke();
            }
        }
        finally
        {
            Win32.DestroyMenu(menu);
        }
    }

    /// <summary>Asks an already running instance to show its window. Returns false if none is running.</summary>
    public static bool SignalRunningInstance()
    {
        var hwnd = Win32.FindWindow(WindowClass, null);
        if (hwnd == IntPtr.Zero)
        {
            return false;
        }

        // We were launched by a user click, so we may hand our foreground right to the running instance.
        Win32.GetWindowThreadProcessId(hwnd, out var pid);
        Win32.AllowSetForegroundWindow(pid);
        return Win32.PostMessage(hwnd, WM_SHOWAPP, IntPtr.Zero, IntPtr.Zero);
    }

    public void Dispose()
    {
        if (_added)
        {
            Apply(Win32.NIM_DELETE);
            _added = false;
        }

        if (_icon != IntPtr.Zero)
        {
            Win32.DestroyIcon(_icon);
            _icon = IntPtr.Zero;
        }

        Win32.DestroyWindow(_hwnd);
    }
}
