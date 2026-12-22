using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;

namespace ProyectaPC.Services;

/// <summary>A window of this computer that could be shown alone on the TV.</summary>
public sealed record WindowChoice(IntPtr Handle, string Title, string App)
{
    public string Label => App.Length > 0 ? $"{Title}  ({App})" : Title;
}

/// <summary>
/// "Show only this window": with the TV as a second screen, the chosen window goes to the virtual
/// monitor (maximised) while casting, so the TV shows it and nothing else; afterwards it goes back
/// where it was.
/// </summary>
public static class WindowMover
{
    /// <summary>The windows someone would pick: visible, titled, on the taskbar, not Proyecta's.</summary>
    public static List<WindowChoice> List()
    {
        var own = Environment.ProcessId;
        var result = new List<WindowChoice>();
        EnumWindows((hwnd, _) =>
        {
            if (!IsWindowVisible(hwnd) || GetWindow(hwnd, GwOwner) != IntPtr.Zero
                || (GetWindowLong(hwnd, GwlExStyle) & WsExToolWindow) != 0 || IsCloaked(hwnd))
            {
                return true;
            }
            var length = GetWindowTextLength(hwnd);
            if (length == 0)
            {
                return true;
            }
            var title = new StringBuilder(length + 1);
            GetWindowText(hwnd, title, title.Capacity);
            GetWindowThreadProcessId(hwnd, out var pid);
            if (pid == own)
            {
                return true;
            }
            var app = "";
            try
            {
                using var p = Process.GetProcessById((int)pid);
                app = p.ProcessName;
            }
            catch (Exception ex) when (ex is ArgumentException or InvalidOperationException)
            {
            }
            result.Add(new WindowChoice(hwnd, title.ToString(), app));
            return true;
        }, IntPtr.Zero);
        return result;
    }

    public static bool Exists(IntPtr hwnd) => IsWindow(hwnd);

    /// <summary>True if the middle of the window is inside the rectangle.</summary>
    public static bool IsInside(IntPtr hwnd, (int X, int Y, int Width, int Height) area)
    {
        if (!GetWindowRect(hwnd, out var r))
        {
            return false;
        }
        return Contains(area, (r.Left + r.Right) / 2, (r.Top + r.Bottom) / 2);
    }

    internal static bool Contains((int X, int Y, int Width, int Height) a, int x, int y) =>
        x >= a.X && x < a.X + a.Width && y >= a.Y && y < a.Y + a.Height;

    /// <summary>Where the window is now (to put it back later), or null.</summary>
    public static byte[]? Placement(IntPtr hwnd)
    {
        var p = new WindowPlacement { length = Marshal.SizeOf<WindowPlacement>() };
        if (!GetWindowPlacement(hwnd, ref p))
        {
            return null;
        }
        var bytes = new byte[p.length];
        var handle = GCHandle.Alloc(bytes, GCHandleType.Pinned);
        try
        {
            Marshal.StructureToPtr(p, handle.AddrOfPinnedObject(), false);
        }
        finally
        {
            handle.Free();
        }
        return bytes;
    }

    /// <summary>Moves the window into the area and maximises it there.</summary>
    public static void MoveTo(IntPtr hwnd, (int X, int Y, int Width, int Height) area)
    {
        ShowWindow(hwnd, SwRestore);
        SetWindowPos(hwnd, IntPtr.Zero, area.X, area.Y, area.Width, area.Height, SwpNoZOrder | SwpNoActivate);
        ShowWindow(hwnd, SwMaximize);
    }

    /// <summary>Puts the window back where <see cref="Placement"/> found it.</summary>
    public static void Restore(IntPtr hwnd, byte[] placement)
    {
        var handle = GCHandle.Alloc(placement, GCHandleType.Pinned);
        try
        {
            var p = Marshal.PtrToStructure<WindowPlacement>(handle.AddrOfPinnedObject());
            ShowWindow(hwnd, SwRestore);
            SetWindowPlacement(hwnd, ref p);
        }
        finally
        {
            handle.Free();
        }
    }

    private static bool IsCloaked(IntPtr hwnd) =>
        DwmGetWindowAttribute(hwnd, DwmwaCloaked, out var cloaked, sizeof(int)) == 0 && cloaked != 0;

    private const int GwOwner = 4;
    private const int GwlExStyle = -20;
    private const int WsExToolWindow = 0x80;
    private const int DwmwaCloaked = 14;
    private const int SwRestore = 9;
    private const int SwMaximize = 3;
    private const uint SwpNoZOrder = 0x4;
    private const uint SwpNoActivate = 0x10;

    private delegate bool EnumWindowsProc(IntPtr hwnd, IntPtr lParam);

    [StructLayout(LayoutKind.Sequential)]
    private struct Rect
    {
        public int Left, Top, Right, Bottom;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct WindowPlacement
    {
        public int length;
        public int flags;
        public int showCmd;
        public int minX, minY;
        public int maxX, maxY;
        public Rect normal;
    }

    [DllImport("user32.dll")] private static extern bool EnumWindows(EnumWindowsProc proc, IntPtr lParam);
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr hwnd);
    [DllImport("user32.dll")] private static extern bool IsWindow(IntPtr hwnd);
    [DllImport("user32.dll")] private static extern IntPtr GetWindow(IntPtr hwnd, int cmd);
    [DllImport("user32.dll")] private static extern int GetWindowLong(IntPtr hwnd, int index);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowTextLength(IntPtr hwnd);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowText(IntPtr hwnd, StringBuilder text, int max);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr hwnd, out uint pid);
    [DllImport("user32.dll")] private static extern bool GetWindowRect(IntPtr hwnd, out Rect rect);
    [DllImport("user32.dll")] private static extern bool GetWindowPlacement(IntPtr hwnd, ref WindowPlacement placement);
    [DllImport("user32.dll")] private static extern bool SetWindowPlacement(IntPtr hwnd, ref WindowPlacement placement);
    [DllImport("user32.dll")] private static extern bool ShowWindow(IntPtr hwnd, int cmd);
    [DllImport("user32.dll")] private static extern bool SetWindowPos(IntPtr hwnd, IntPtr after, int x, int y, int cx, int cy, uint flags);
    [DllImport("dwmapi.dll")] private static extern int DwmGetWindowAttribute(IntPtr hwnd, int attribute, out int value, int size);
}
