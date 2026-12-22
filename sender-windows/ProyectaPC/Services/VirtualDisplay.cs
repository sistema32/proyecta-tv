using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32;
using Microsoft.Win32.SafeHandles;

namespace ProyectaPC.Services;

/// <summary>
/// The TV as a second screen: a virtual monitor from the Virtual Display Driver (VDD, MIT licence,
/// signed by SignPath Foundation), which the installer copies to Proyecta's "vdd" folder. Proyecta
/// installs it when asked (as administrator), keeps it switched off when nothing is cast, and has
/// Sunshine stream it: with dd_configuration_option = ensure_active Sunshine switches the virtual
/// monitor on, at the TV's resolution, when a stream starts, and back off when it ends.
/// </summary>
public static class VirtualDisplay
{
    public const string HardwareId = @"Root\MttVDD";
    /// <summary>The monitor name in the driver's EDID, as Windows and Sunshine report it.</summary>
    public const string MonitorName = "VDD by MTT";
    /// <summary>The driver reads its settings (monitor count, resolutions) from here.</summary>
    public const string SettingsDir = @"C:\VirtualDisplayDriver";

    private static readonly Guid DisplayClass = new("4d36e968-e325-11ce-bfc1-08002be10318");
    private const string OwnKey = @"Software\Proyecta";

    /// <summary>The driver package that came with Proyecta, or null.</summary>
    public static string? PackageInf()
    {
        var inf = Path.Combine(AppContext.BaseDirectory, "vdd", "MttVDD.inf");
        return File.Exists(inf) ? inf : null;
    }

    /// <summary>True when the virtual monitor's device exists on this PC.</summary>
    public static bool IsInstalled() => FindDevices().Count > 0;

    // ---- Installing (elevated) ----

    /// <summary>
    /// Runs elevated: creates the device and installs the driver, then remembers that Proyecta
    /// installed it (so uninstalling Proyecta removes it). Windows may ask once whether to trust
    /// drivers from SignPath Foundation. Returns a process exit code.
    /// </summary>
    public static int Install()
    {
        var inf = PackageInf();
        if (inf == null)
        {
            return 2;
        }
        var settings = Path.Combine(Path.GetDirectoryName(inf)!, "vdd_settings.xml");
        if (File.Exists(settings))
        {
            Directory.CreateDirectory(SettingsDir);
            var target = Path.Combine(SettingsDir, "vdd_settings.xml");
            if (!File.Exists(target))
            {
                File.Copy(settings, target);
            }
        }
        if (!IsInstalled())
        {
            CreateDevice();
        }
        if (!UpdateDriverForPlugAndPlayDevices(IntPtr.Zero, HardwareId, inf, InstallFlagForce, out _))
        {
            throw new Win32Exception(Marshal.GetLastWin32Error(), "No se pudo instalar el driver de pantalla virtual");
        }
        using (var key = Registry.LocalMachine.CreateSubKey(OwnKey))
        {
            key.SetValue("OwnsVdd", 1, RegistryValueKind.DWord);
        }
        return 0;
    }

    private static void CreateDevice()
    {
        var cls = DisplayClass;
        var set = SetupDiCreateDeviceInfoList(ref cls, IntPtr.Zero);
        if (set == InvalidHandle)
        {
            throw new Win32Exception(Marshal.GetLastWin32Error());
        }
        try
        {
            var data = new SpDevinfoData { cbSize = (uint)Marshal.SizeOf<SpDevinfoData>() };
            if (!SetupDiCreateDeviceInfoW(set, "Display", ref cls, null, IntPtr.Zero, DicdGenerateId, ref data))
            {
                throw new Win32Exception(Marshal.GetLastWin32Error());
            }
            var ids = Encoding.Unicode.GetBytes(HardwareId + "\0\0");
            if (!SetupDiSetDeviceRegistryPropertyW(set, ref data, SpdrpHardwareId, ids, (uint)ids.Length)
                || !SetupDiCallClassInstaller(DifRegisterDevice, set, ref data))
            {
                throw new Win32Exception(Marshal.GetLastWin32Error());
            }
        }
        finally
        {
            SetupDiDestroyDeviceInfoList(set);
        }
    }

    /// <summary>
    /// Runs elevated: removes the device and the driver package, if Proyecta installed them
    /// (or always, when <paramref name="evenIfNotOurs"/>). Returns a process exit code.
    /// </summary>
    public static int Uninstall(bool evenIfNotOurs)
    {
        if (!evenIfNotOurs)
        {
            using var key = Registry.LocalMachine.OpenSubKey(OwnKey);
            if (!(key?.GetValue("OwnsVdd") is int owns && owns == 1))
            {
                return 0;
            }
        }
        var infs = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var cls = DisplayClass;
        var set = SetupDiGetClassDevsW(ref cls, null, IntPtr.Zero, 0);
        if (set != InvalidHandle)
        {
            try
            {
                foreach (var data in Devices(set))
                {
                    var copy = data;
                    var inf = DriverInf(set, ref copy);
                    if (inf != null)
                    {
                        infs.Add(inf);
                    }
                    SetupDiCallClassInstaller(DifRemove, set, ref copy);
                }
            }
            finally
            {
                SetupDiDestroyDeviceInfoList(set);
            }
        }
        foreach (var inf in infs)
        {
            SetupUninstallOEMInfW(inf, SuoiForceDelete, IntPtr.Zero);
        }
        using (var key = Registry.LocalMachine.OpenSubKey(OwnKey, writable: true))
        {
            key?.DeleteValue("OwnsVdd", throwOnMissingValue: false);
        }
        return 0;
    }

    private static List<string> FindDevices()
    {
        var found = new List<string>();
        var cls = DisplayClass;
        var set = SetupDiGetClassDevsW(ref cls, null, IntPtr.Zero, 0);
        if (set == InvalidHandle)
        {
            return found;
        }
        try
        {
            foreach (var _ in Devices(set))
            {
                found.Add(HardwareId);
            }
        }
        finally
        {
            SetupDiDestroyDeviceInfoList(set);
        }
        return found;
    }

    /// <summary>The virtual monitor devices in a device set (matched by hardware id).</summary>
    private static IEnumerable<SpDevinfoData> Devices(IntPtr set)
    {
        var result = new List<SpDevinfoData>();
        for (uint i = 0; ; i++)
        {
            var data = new SpDevinfoData { cbSize = (uint)Marshal.SizeOf<SpDevinfoData>() };
            if (!SetupDiEnumDeviceInfo(set, i, ref data))
            {
                break;
            }
            var buffer = new byte[2048];
            if (SetupDiGetDeviceRegistryPropertyW(set, ref data, SpdrpHardwareId, out _, buffer, (uint)buffer.Length, out var size)
                && HasHardwareId(Encoding.Unicode.GetString(buffer, 0, (int)Math.Min(size, (uint)buffer.Length))))
            {
                result.Add(data);
            }
        }
        return result;
    }

    /// <summary>True if a REG_MULTI_SZ list of hardware ids contains the virtual monitor's.</summary>
    internal static bool HasHardwareId(string multiSz) =>
        multiSz.Split('\0', StringSplitOptions.RemoveEmptyEntries)
            .Any(id => id.Equals(HardwareId, StringComparison.OrdinalIgnoreCase));

    private static string? DriverInf(IntPtr set, ref SpDevinfoData data)
    {
        var handle = SetupDiOpenDevRegKey(set, ref data, DicsFlagGlobal, 0, DiregDrv, KeyRead);
        if (handle == InvalidHandle)
        {
            return null;
        }
        using var safe = new SafeRegistryHandle(handle, ownsHandle: true);
        using var key = RegistryKey.FromHandle(safe);
        return key.GetValue("InfPath") as string;
    }

    // ---- Keeping it off when nothing is cast (runs as the user) ----

    /// <summary>
    /// Switches the virtual monitor off if it is part of the desktop, so the mouse and windows do
    /// not go to a screen nobody sees. Windows turns a new monitor on after the driver is
    /// installed; Sunshine turns it on for a stream and off again after. Returns true if it
    /// switched one off.
    /// </summary>
    public static bool SwitchOff()
    {
        if (GetDisplayConfigBufferSizes(QdcOnlyActivePaths, out var pathCount, out var modeCount) != 0)
        {
            return false;
        }
        var paths = new DisplayconfigPathInfo[pathCount];
        var modes = new DisplayconfigModeInfo[modeCount];
        if (QueryDisplayConfig(QdcOnlyActivePaths, ref pathCount, paths, ref modeCount, modes, IntPtr.Zero) != 0)
        {
            return false;
        }
        var keep = new List<DisplayconfigPathInfo>();
        for (var i = 0; i < pathCount; i++)
        {
            if (!IsVirtualMonitor(paths[i].targetInfo.adapterId, paths[i].targetInfo.id))
            {
                keep.Add(paths[i]);
            }
        }
        // Nothing to do, or the virtual monitor is the only screen (never leave none)
        if (keep.Count == pathCount || keep.Count == 0)
        {
            return false;
        }
        var result = SetDisplayConfig((uint)keep.Count, keep.ToArray(), modeCount, modes,
            SdcApply | SdcUseSuppliedDisplayConfig | SdcAllowChanges | SdcSaveToDatabase);
        return result == 0;
    }

    /// <summary>
    /// Switches the virtual monitor on, extending the desktop (two TVs with different content: the
    /// second Sunshine shows it). Windows picks its resolution and puts it next to the others.
    /// True if it is on.
    /// </summary>
    public static bool SwitchOn()
    {
        if (ActiveMonitors().VirtualActive)
        {
            return true;
        }
        if (GetDisplayConfigBufferSizes(QdcAllPaths, out var pathCount, out var modeCount) != 0)
        {
            return false;
        }
        var paths = new DisplayconfigPathInfo[pathCount];
        var modes = new DisplayconfigModeInfo[modeCount];
        if (QueryDisplayConfig(QdcAllPaths, ref pathCount, paths, ref modeCount, modes, IntPtr.Zero) != 0)
        {
            return false;
        }
        var active = paths.Take((int)pathCount).Where(p => (p.flags & PathActive) != 0).ToList();
        for (var i = 0; i < pathCount; i++)
        {
            var p = paths[i];
            if ((p.flags & PathActive) != 0 || p.targetInfo.targetAvailable == 0
                || !IsVirtualMonitor(p.targetInfo.adapterId, p.targetInfo.id)
                // A source already showing another monitor cannot be used
                || active.Any(a => SameAdapter(a.sourceInfo.adapterId, p.sourceInfo.adapterId) && a.sourceInfo.id == p.sourceInfo.id))
            {
                continue;
            }
            p.flags |= PathActive;
            p.sourceInfo.modeInfoIdx = ModeIdxInvalid;
            p.targetInfo.modeInfoIdx = ModeIdxInvalid;
            var wanted = active.Append(p).ToArray();
            if (SetDisplayConfig((uint)wanted.Length, wanted, modeCount, modes,
                    SdcApply | SdcUseSuppliedDisplayConfig | SdcAllowChanges | SdcSaveToDatabase) == 0)
            {
                return true;
            }
        }
        return false;
    }

    private static bool SameAdapter(Luid a, Luid b) => a.LowPart == b.LowPart && a.HighPart == b.HighPart;

    /// <summary>How many monitors are part of the desktop now, and whether the virtual one is.</summary>
    public static (int Active, bool VirtualActive) ActiveMonitors()
    {
        if (GetDisplayConfigBufferSizes(QdcOnlyActivePaths, out var pathCount, out var modeCount) != 0)
        {
            return (0, false);
        }
        var paths = new DisplayconfigPathInfo[pathCount];
        var modes = new DisplayconfigModeInfo[modeCount];
        if (QueryDisplayConfig(QdcOnlyActivePaths, ref pathCount, paths, ref modeCount, modes, IntPtr.Zero) != 0)
        {
            return (0, false);
        }
        var any = false;
        for (var i = 0; i < pathCount; i++)
        {
            any |= IsVirtualMonitor(paths[i].targetInfo.adapterId, paths[i].targetInfo.id);
        }
        return ((int)pathCount, any);
    }

    /// <summary>
    /// Where the virtual monitor is on the desktop while it is on (Sunshine turns it on for a
    /// stream), or null when it is off.
    /// </summary>
    public static (int X, int Y, int Width, int Height)? Bounds()
    {
        if (GetDisplayConfigBufferSizes(QdcOnlyActivePaths, out var pathCount, out var modeCount) != 0)
        {
            return null;
        }
        var paths = new DisplayconfigPathInfo[pathCount];
        var modes = new DisplayconfigModeInfo[modeCount];
        if (QueryDisplayConfig(QdcOnlyActivePaths, ref pathCount, paths, ref modeCount, modes, IntPtr.Zero) != 0)
        {
            return null;
        }
        for (var i = 0; i < pathCount; i++)
        {
            var index = paths[i].sourceInfo.modeInfoIdx;
            if (IsVirtualMonitor(paths[i].targetInfo.adapterId, paths[i].targetInfo.id) && index < modeCount
                && modes[index].infoType == ModeInfoTypeSource)
            {
                return SourceRect(modes[index]);
            }
        }
        return null;
    }

    /// <summary>
    /// A source mode's rectangle. Its union starts with width, height, pixel format and the
    /// position (x, y): two 32-bit values in each of the first ulongs.
    /// </summary>
    private static (int X, int Y, int Width, int Height) SourceRect(DisplayconfigModeInfo mode) =>
        SourceRect(mode.u0, mode.u1, mode.u2);

    internal static (int X, int Y, int Width, int Height) SourceRect(ulong u0, ulong u1, ulong u2) =>
        ((int)(uint)(u1 >> 32), (int)(uint)u2, (int)(uint)u0, (int)(uint)(u0 >> 32));

    private static bool IsVirtualMonitor(Luid adapter, uint targetId)
    {
        var name = new DisplayconfigTargetDeviceName();
        name.header.type = DisplayconfigDeviceInfoGetTargetName;
        name.header.size = (uint)Marshal.SizeOf<DisplayconfigTargetDeviceName>();
        name.header.adapterId = adapter;
        name.header.id = targetId;
        return DisplayConfigGetDeviceInfo(ref name) == 0
               && name.monitorFriendlyDeviceName.Trim().Equals(MonitorName, StringComparison.OrdinalIgnoreCase);
    }

    // ---- Native ----

    private static readonly IntPtr InvalidHandle = new(-1);
    private const uint DicdGenerateId = 0x1;
    private const uint SpdrpHardwareId = 0x1;
    private const uint DifRegisterDevice = 0x19;
    private const uint DifRemove = 0x5;
    private const uint InstallFlagForce = 0x1;
    private const uint DicsFlagGlobal = 0x1;
    private const uint DiregDrv = 0x2;
    private const int KeyRead = 0x20019;
    private const uint SuoiForceDelete = 0x1;
    private const uint QdcOnlyActivePaths = 0x2;
    private const uint QdcAllPaths = 0x1;
    private const uint PathActive = 0x1;
    private const uint ModeIdxInvalid = 0xffffffff;
    private const uint SdcApply = 0x80;
    private const uint SdcUseSuppliedDisplayConfig = 0x20;
    private const uint SdcSaveToDatabase = 0x200;
    private const uint SdcAllowChanges = 0x400;
    private const uint DisplayconfigDeviceInfoGetTargetName = 2;
    private const uint ModeInfoTypeSource = 1;

    [StructLayout(LayoutKind.Sequential)]
    private struct SpDevinfoData
    {
        public uint cbSize;
        public Guid ClassGuid;
        public uint DevInst;
        public IntPtr Reserved;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct Luid
    {
        public uint LowPart;
        public int HighPart;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct DisplayconfigRational
    {
        public uint Numerator;
        public uint Denominator;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct DisplayconfigPathSourceInfo
    {
        public Luid adapterId;
        public uint id;
        public uint modeInfoIdx;
        public uint statusFlags;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct DisplayconfigPathTargetInfo
    {
        public Luid adapterId;
        public uint id;
        public uint modeInfoIdx;
        public uint outputTechnology;
        public uint rotation;
        public uint scaling;
        public DisplayconfigRational refreshRate;
        public uint scanLineOrdering;
        public int targetAvailable;
        public uint statusFlags;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct DisplayconfigPathInfo
    {
        public DisplayconfigPathSourceInfo sourceInfo;
        public DisplayconfigPathTargetInfo targetInfo;
        public uint flags;
    }

    /// <summary>64 bytes: type, id, adapter and a 48-byte union this code never reads.</summary>
    [StructLayout(LayoutKind.Sequential)]
    private struct DisplayconfigModeInfo
    {
        public uint infoType;
        public uint id;
        public Luid adapterId;
        public ulong u0, u1, u2, u3, u4, u5;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct DisplayconfigDeviceInfoHeader
    {
        public uint type;
        public uint size;
        public Luid adapterId;
        public uint id;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct DisplayconfigTargetDeviceName
    {
        public DisplayconfigDeviceInfoHeader header;
        public uint flags;
        public uint outputTechnology;
        public ushort edidManufactureId;
        public ushort edidProductCodeId;
        public uint connectorInstance;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 64)]
        public string monitorFriendlyDeviceName;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)]
        public string monitorDevicePath;
    }

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern IntPtr SetupDiCreateDeviceInfoList(ref Guid classGuid, IntPtr hwndParent);

    [DllImport("setupapi.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern IntPtr SetupDiGetClassDevsW(ref Guid classGuid, string? enumerator, IntPtr hwndParent, uint flags);

    [DllImport("setupapi.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool SetupDiCreateDeviceInfoW(IntPtr set, string deviceName, ref Guid classGuid,
        string? description, IntPtr hwndParent, uint flags, ref SpDevinfoData data);

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern bool SetupDiSetDeviceRegistryPropertyW(IntPtr set, ref SpDevinfoData data, uint property,
        byte[] buffer, uint size);

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern bool SetupDiGetDeviceRegistryPropertyW(IntPtr set, ref SpDevinfoData data, uint property,
        out uint regType, byte[] buffer, uint size, out uint required);

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern bool SetupDiCallClassInstaller(uint function, IntPtr set, ref SpDevinfoData data);

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern bool SetupDiEnumDeviceInfo(IntPtr set, uint index, ref SpDevinfoData data);

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern IntPtr SetupDiOpenDevRegKey(IntPtr set, ref SpDevinfoData data, uint scope, uint profile,
        uint keyType, int access);

    [DllImport("setupapi.dll", SetLastError = true)]
    private static extern bool SetupDiDestroyDeviceInfoList(IntPtr set);

    [DllImport("setupapi.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool SetupUninstallOEMInfW(string infFileName, uint flags, IntPtr reserved);

    [DllImport("newdev.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool UpdateDriverForPlugAndPlayDevices(IntPtr hwndParent, string hardwareId, string fullInfPath,
        uint installFlags, out bool rebootRequired);

    [DllImport("user32.dll")]
    private static extern int GetDisplayConfigBufferSizes(uint flags, out uint numPaths, out uint numModes);

    [DllImport("user32.dll")]
    private static extern int QueryDisplayConfig(uint flags, ref uint numPaths, [Out] DisplayconfigPathInfo[] paths,
        ref uint numModes, [Out] DisplayconfigModeInfo[] modes, IntPtr topologyId);

    [DllImport("user32.dll")]
    private static extern int SetDisplayConfig(uint numPaths, DisplayconfigPathInfo[] paths, uint numModes,
        DisplayconfigModeInfo[] modes, uint flags);

    [DllImport("user32.dll")]
    private static extern int DisplayConfigGetDeviceInfo(ref DisplayconfigTargetDeviceName request);
}
