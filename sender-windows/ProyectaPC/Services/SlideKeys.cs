using System.Net;
using System.Net.Http;
using System.Runtime.InteropServices;

namespace ProyectaPC.Services;

/// <summary>
/// Turns slides on this computer from the TV: while casting, the TV keeps the remote's arrows
/// (and keys sent from a phone), this computer collects them with a waiting request and presses
/// them here. Only arrows and Page Up / Page Down, so nothing else can be typed from the TV, and
/// this computer opens the connection, so no port has to be opened in the firewall.
/// </summary>
public static class SlideKeys
{
    private const ushort VkPrior = 0x21, VkNext = 0x22, VkLeft = 0x25, VkUp = 0x26, VkRight = 0x27, VkDown = 0x28;

    /// <summary>The Windows virtual key for a key name from the TV, or null for anything else.</summary>
    public static ushort? VirtualKey(string key) => key switch
    {
        "left" => VkLeft,
        "right" => VkRight,
        "up" => VkUp,
        "down" => VkDown,
        "pageup" => VkPrior,
        "pagedown" => VkNext,
        _ => null,
    };

    /// <summary>Presses and releases the key in the window in front (PowerPoint, a PDF reader…).</summary>
    public static void Press(string key)
    {
        if (VirtualKey(key) is not ushort vk || !OperatingSystem.IsWindows())
        {
            return;
        }
        var inputs = new[]
        {
            KeyInput(vk, KeyEventFExtendedKey),
            KeyInput(vk, KeyEventFExtendedKey | KeyEventFKeyUp),
        };
        SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<Input>());
    }

    /// <summary>
    /// Collects keys from one TV until <paramref name="ct"/> is cancelled or the TV says this computer
    /// is no longer casting to it. <paramref name="press"/> runs for every key.
    /// </summary>
    public static async Task ListenAsync(Func<CancellationToken, Task<(HttpStatusCode Status, IReadOnlyList<string> Keys)>> wait,
        Action<string> press, CancellationToken ct, TimeSpan? retryDelay = null)
    {
        var delay = retryDelay ?? TimeSpan.FromSeconds(3);
        while (!ct.IsCancellationRequested)
        {
            try
            {
                var (status, keys) = await wait(ct);
                if (status == HttpStatusCode.Conflict)
                {
                    // Not casting there any more
                    return;
                }
                if (status == HttpStatusCode.NotFound)
                {
                    // A TV with an older app: it cannot send keys
                    return;
                }
                if (status != HttpStatusCode.OK)
                {
                    await Task.Delay(delay, ct);
                    continue;
                }
                foreach (var k in keys)
                {
                    if (VirtualKey(k) != null)
                    {
                        press(k);
                    }
                }
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested)
            {
                return;
            }
            catch (Exception e) when (e is HttpRequestException or TaskCanceledException)
            {
                // The Wi-Fi hiccupped: try again shortly
                try
                {
                    await Task.Delay(delay, ct);
                }
                catch (OperationCanceledException)
                {
                    return;
                }
            }
        }
    }

    private const uint InputKeyboard = 1;
    private const uint KeyEventFExtendedKey = 0x1, KeyEventFKeyUp = 0x2;

    private static Input KeyInput(ushort vk, uint flags) => new()
    {
        Type = InputKeyboard,
        U = new InputUnion { Ki = new KeybdInput { WVk = vk, DwFlags = flags } },
    };

    [StructLayout(LayoutKind.Sequential)]
    private struct Input
    {
        public uint Type;
        public InputUnion U;
    }

    // Sized like the largest member (MOUSEINPUT) so SendInput accepts the structure
    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)] public MouseInput Mi;
        [FieldOffset(0)] public KeybdInput Ki;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MouseInput
    {
        public int Dx, Dy;
        public uint MouseData, DwFlags, Time;
        public IntPtr DwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KeybdInput
    {
        public ushort WVk, WScan;
        public uint DwFlags, Time;
        public IntPtr DwExtraInfo;
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint count, Input[] inputs, int size);
}
