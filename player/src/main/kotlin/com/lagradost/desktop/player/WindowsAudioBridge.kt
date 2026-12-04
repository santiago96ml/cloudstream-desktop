package com.lagradost.desktop.player

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Port
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine

data class DetectedAudioDevice(
    val name: String,
    val isHeadphoneOrBluetooth: Boolean,
)

/**
 * Windows-specific audio utilities:
 * - Fast JVM-only active headphone / Bluetooth playback detection via JavaSound.
 * - Per-application WASAPI session ducking/isolation & exact restoration via CoreAudio COM.
 * - Shortcuts to Windows Volume Mixer & Sound settings.
 */
object WindowsAudioBridge {
    private val headphoneKeywords = listOf(
        "buds",
        "headphone",
        "auricular",
        "airpods",
        "bluetooth",
        "earbuds",
        "headset",
        "wh-1000",
        "jbl",
        "sony",
        "redmi",
    )

    private val excludedKeywords = listOf(
        "hands-free",
        "handsfree",
        "ag audio",
        "microphone",
        "micrófono",
        "microfono",
        "mic ",
    )

    @Serializable
    private data class SavedSessionVolume(
        val sessionId: String,
        val pid: Int,
        val volume: Float,
        val muted: Boolean,
    )

    @Serializable
    private data class SessionSnapshotPayload(
        val sessions: List<SavedSessionVolume> = emptyList(),
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val savedSessions = ConcurrentHashMap<String, SavedSessionVolume>()
    private val bridgeLock = Any()
    private val shutdownHookRegistered = AtomicBoolean(false)

    @Volatile
    private var lastAppliedDuckPercent: Int? = null

    private data class MixerCandidate(
        val cleanedName: String,
        val isPortMixer: Boolean,
        val isExplicitHeadphonePort: Boolean,
        val matchesKeyword: Boolean,
    )

    fun detectActiveHeadphones(): DetectedAudioDevice? = runCatching {
        val candidates = mutableListOf<MixerCandidate>()
        for (info in AudioSystem.getMixerInfo()) {
            val rawName = info.name?.trim().orEmpty()
            if (rawName.isEmpty()) continue
            val cleanedName = rawName.removePrefix("Port ").trim()
            val nameLower = cleanedName.lowercase(Locale.ROOT)
            val descLower = info.description.orEmpty().lowercase(Locale.ROOT)

            if (descLower.contains("capture")) continue
            if (excludedKeywords.any { nameLower.contains(it) || descLower.contains(it) }) continue

            val mixer = runCatching { AudioSystem.getMixer(info) }.getOrNull() ?: continue
            val srcLines = mixer.sourceLineInfo
            val tgtLines = mixer.targetLineInfo

            val hasSourceDataLine = srcLines.any { SourceDataLine::class.java.isAssignableFrom(it.lineClass) }
            val hasTargetDataLine = tgtLines.any { TargetDataLine::class.java.isAssignableFrom(it.lineClass) }
            val isPortMixer = descLower.contains("port") || rawName.startsWith("Port ")

            val hasMicPort = srcLines.any { line ->
                line is Port.Info && (line == Port.Info.MICROPHONE || line.name.contains("mic", ignoreCase = true))
            }
            if (hasMicPort || (hasTargetDataLine && !hasSourceDataLine)) continue

            val isHeadphonePort = tgtLines.any { line ->
                line is Port.Info && (line == Port.Info.HEADPHONE || line.name.contains("headphone", ignoreCase = true))
            }
            val hasPlaybackPort = isHeadphonePort || tgtLines.any { line ->
                line is Port.Info && (
                    line == Port.Info.SPEAKER ||
                        line == Port.Info.LINE_OUT ||
                        line.name.contains("speaker", ignoreCase = true)
                    )
            }
            if (!hasSourceDataLine && !hasPlaybackPort) continue

            val matchesKeyword = headphoneKeywords.any { nameLower.contains(it) }
            if (!matchesKeyword && !isHeadphonePort) continue

            candidates += MixerCandidate(
                cleanedName = cleanedName,
                isPortMixer = isPortMixer,
                isExplicitHeadphonePort = isHeadphonePort,
                matchesKeyword = matchesKeyword,
            )
        }

        if (candidates.isEmpty()) return@runCatching null

        // Prefer DirectSound full-name playback endpoints over truncated "Port ..." mixers.
        val deduped = mutableListOf<MixerCandidate>()
        for (candidate in candidates.sortedWith(
            compareBy<MixerCandidate> { it.isPortMixer }
                .thenByDescending { it.matchesKeyword }
                .thenByDescending { it.isExplicitHeadphonePort }
                .thenByDescending { it.cleanedName.length }
        )) {
            val candLower = candidate.cleanedName.lowercase(Locale.ROOT)
            val alreadyRepresented = deduped.any { existing ->
                val existLower = existing.cleanedName.lowercase(Locale.ROOT)
                existLower == candLower ||
                    (candidate.isPortMixer && existLower.startsWith(candLower)) ||
                    (existing.isPortMixer && candLower.startsWith(existLower))
            }
            if (!alreadyRepresented) {
                deduped += candidate
            }
        }

        deduped.firstOrNull()?.let { best ->
            DetectedAudioDevice(
                name = best.cleanedName,
                isHeadphoneOrBluetooth = true,
            )
        }
    }.getOrNull()

    fun setOtherAppsIsolated(isolate: Boolean, duckPercent: Int = 8): Boolean {
        if (!isWindows()) return false
        return synchronized(bridgeLock) {
            if (isolate) {
                ensureShutdownHook()
                val clampedPercent = duckPercent.coerceIn(0, 100)
                if (lastAppliedDuckPercent != null && lastAppliedDuckPercent != clampedPercent && savedSessions.isNotEmpty()) {
                    restoreSavedSessionsLocked()
                }
                val targetLevel = clampedPercent / 100.0f
                val selfPid = ProcessHandle.current().pid().toInt()
                val muteOthers = clampedPercent == 0
                val result = runPowerShellCoreAudio(
                    mode = "duck",
                    selfPid = selfPid,
                    targetLevel = targetLevel,
                    muteOthers = muteOthers,
                    restorePayload = null,
                ) ?: return@synchronized false

                val parsed = runCatching {
                    json.decodeFromString<SessionSnapshotPayload>(result)
                }.getOrNull() ?: return@synchronized false

                for (session in parsed.sessions) {
                    savedSessions.putIfAbsent(session.sessionId, session)
                }
                lastAppliedDuckPercent = clampedPercent
                true
            } else {
                lastAppliedDuckPercent = null
                restoreSavedSessionsLocked()
            }
        }
    }

    private fun restoreSavedSessionsLocked(): Boolean {
        if (savedSessions.isEmpty()) return true
        val snapshot = SessionSnapshotPayload(savedSessions.values.toList())
        val ok = runPowerShellCoreAudio(
            mode = "restore",
            selfPid = ProcessHandle.current().pid().toInt(),
            targetLevel = 1.0f,
            muteOthers = false,
            restorePayload = snapshot,
        ) != null
        if (ok) {
            savedSessions.clear()
        }
        return ok
    }

    fun restoreAllApps() {
        if (!isWindows()) return
        // Delegate under bridgeLock so an in-flight duck completes and is then restored cleanly.
        setOtherAppsIsolated(isolate = false)
    }

    fun openWindowsVolumeMixer(): Boolean = launchWindowsUri("ms-settings:apps-volume")

    fun openWindowsSpatialSoundSettings(): Boolean = launchWindowsUri("ms-settings:sound")

    private fun launchWindowsUri(uri: String): Boolean {
        if (!isWindows()) return false
        return runCatching {
            ProcessBuilder("cmd.exe", "/c", "start", "", uri)
                .redirectErrorStream(true)
                .start()
            true
        }.getOrDefault(false)
    }

    private fun ensureShutdownHook() {
        if (shutdownHookRegistered.compareAndSet(false, true)) {
            runCatching {
                Runtime.getRuntime().addShutdownHook(
                    Thread({ runCatching { restoreAllApps() } }, "WindowsAudioRestoreHook")
                )
            }
        }
    }

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)

    private fun runPowerShellCoreAudio(
        mode: String,
        selfPid: Int,
        targetLevel: Float,
        muteOthers: Boolean,
        restorePayload: SessionSnapshotPayload?,
    ): String? {
        val scriptFile = Files.createTempFile("cs-audio-bridge-", ".ps1")
        val restoreFile = if (restorePayload != null) {
            Files.createTempFile("cs-audio-restore-", ".json")
        } else {
            null
        }
        return try {
            Files.writeString(scriptFile, CORE_AUDIO_PS1, StandardCharsets.UTF_8)
            val cmd = mutableListOf(
                "powershell",
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy",
                "Bypass",
                "-File",
                scriptFile.toAbsolutePath().toString(),
                mode,
                selfPid.toString(),
                String.format(Locale.US, "%.4f", targetLevel),
                if (muteOthers) "1" else "0",
            )
            if (restoreFile != null && restorePayload != null) {
                Files.writeString(restoreFile, json.encodeToString(restorePayload), StandardCharsets.UTF_8)
                cmd += restoreFile.toAbsolutePath().toString()
            }

            val process = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return null
            }
            val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).readText().trim()
            if (process.exitValue() != 0) null else output
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { Files.deleteIfExists(scriptFile) }
            if (restoreFile != null) {
                runCatching { Files.deleteIfExists(restoreFile) }
            }
        }
    }

    private val CORE_AUDIO_PS1 = $$"""
        param(
            [string]$Mode,
            [int]$SelfPid,
            [string]$TargetLevelStr,
            [string]$MuteFlag,
            [string]$RestoreJsonPath = ""
        )

        $ErrorActionPreference = "Stop"

        $csharp = @"
        using System;
        using System.Collections.Generic;
        using System.Globalization;
        using System.Runtime.InteropServices;
        using System.Text;

        [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
        public class CloudStreamMMDeviceEnumeratorCom {}

        [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface ICsMMDeviceEnumerator {
            int EnumAudioEndpoints(int dataFlow, int dwStateMask, out ICsMMDeviceCollection ppDevices);
            int GetDefaultAudioEndpoint(int dataFlow, int role, out ICsMMDevice ppEndpoint);
        }

        [ComImport, Guid("0BD7A1BE-7A1A-44DB-8397-CC5392387B5E"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface ICsMMDeviceCollection {
            int GetCount(out int pcDevices);
            int Item(int nDevice, out ICsMMDevice ppDevice);
        }

        [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface ICsMMDevice {
            int Activate(ref Guid iid, int dwClsCtx, IntPtr pActivationParams, [MarshalAs(UnmanagedType.IUnknown)] out object ppInterface);
        }

        [ComImport, Guid("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface ICsAudioSessionManager2 {
            int GetAudioSessionControl(ref Guid AudioSessionGuid, int StreamFlags, out IntPtr SessionControl);
            int GetSimpleAudioVolume(ref Guid AudioSessionGuid, int StreamFlags, out IntPtr AudioVolume);
            int GetSessionEnumerator(out ICsAudioSessionEnumerator SessionEnum);
        }

        [ComImport, Guid("E2F5BB11-0570-40CA-ACDD-3AA01277DEE8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface ICsAudioSessionEnumerator {
            int GetCount(out int SessionCount);
            int GetSession(int SessionCount, out ICsAudioSessionControl Session);
        }

        [ComImport, Guid("F4B1A599-7266-4319-A8CA-E70ACB11E8CD"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface ICsAudioSessionControl {
            int GetState(out int pRetVal);
            int GetDisplayName([MarshalAs(UnmanagedType.LPWStr)] out string pRetVal);
            int SetDisplayName([MarshalAs(UnmanagedType.LPWStr)] string Value, ref Guid EventContext);
            int GetIconPath([MarshalAs(UnmanagedType.LPWStr)] out string pRetVal);
            int SetIconPath([MarshalAs(UnmanagedType.LPWStr)] string Value, ref Guid EventContext);
            int GetGroupingParam(out Guid pRetVal);
            int SetGroupingParam(ref Guid Override, ref Guid EventContext);
            int RegisterAudioSessionNotification(IntPtr NewNotifications);
            int UnregisterAudioSessionNotification(IntPtr NewNotifications);
        }

        [ComImport, Guid("bfb7ff88-7239-4fc9-8fa2-07c950be9c6d"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface ICsAudioSessionControl2 {
            int GetState(out int pRetVal);
            int GetDisplayName([MarshalAs(UnmanagedType.LPWStr)] out string pRetVal);
            int SetDisplayName([MarshalAs(UnmanagedType.LPWStr)] string Value, ref Guid EventContext);
            int GetIconPath([MarshalAs(UnmanagedType.LPWStr)] out string pRetVal);
            int SetIconPath([MarshalAs(UnmanagedType.LPWStr)] string Value, ref Guid EventContext);
            int GetGroupingParam(out Guid pRetVal);
            int SetGroupingParam(ref Guid Override, ref Guid EventContext);
            int RegisterAudioSessionNotification(IntPtr NewNotifications);
            int UnregisterAudioSessionNotification(IntPtr NewNotifications);
            int GetSessionIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string pRetVal);
            int GetSessionInstanceIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string pRetVal);
            int GetProcessId(out int pRetVal);
            [PreserveSig] int IsSystemSoundsSession();
            int SetDuckingPreference(bool optOut);
        }

        [ComImport, Guid("87CE5498-68D6-44E5-9215-6DA47EF883D8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        public interface ICsSimpleAudioVolume {
            int SetMasterVolume(float fLevel, ref Guid EventContext);
            int GetMasterVolume(out float pfLevel);
            int SetMute([MarshalAs(UnmanagedType.Bool)] bool bMute, ref Guid EventContext);
            int GetMute([MarshalAs(UnmanagedType.Bool)] out bool pbMute);
        }

        public static class CloudStreamCoreAudio {
            private static string EscapeJson(string s) {
                if (s == null) return "";
                var sb = new StringBuilder(s.Length + 8);
                foreach (char c in s) {
                    if (c == '\\') sb.Append("\\\\");
                    else if (c == '"') sb.Append("\\\"");
                    else if (c == '\r') sb.Append("\\r");
                    else if (c == '\n') sb.Append("\\n");
                    else if (c == '\t') sb.Append("\\t");
                    else sb.Append(c);
                }
                return sb.ToString();
            }

            public static string DuckOtherApps(int selfPid, float targetLevel, bool muteOthers) {
                var sb = new StringBuilder();
                sb.Append("{\"sessions\":[");
                bool first = true;
                Guid empty = Guid.Empty;
                ICsMMDeviceEnumerator enumerator = null;
                ICsMMDeviceCollection col = null;
                try {
                    enumerator = (ICsMMDeviceEnumerator)(new CloudStreamMMDeviceEnumeratorCom());
                    enumerator.EnumAudioEndpoints(0, 1, out col);
                    if (col == null) {
                        sb.Append("]}");
                        return sb.ToString();
                    }
                    int devCount = 0;
                    col.GetCount(out devCount);
                    Guid iidMgr = typeof(ICsAudioSessionManager2).GUID;
                    for (int d = 0; d < devCount; d++) {
                        ICsMMDevice dev = null;
                        object mgrObj = null;
                        ICsAudioSessionEnumerator sessEnum = null;
                        try {
                            col.Item(d, out dev);
                            if (dev == null) continue;
                            dev.Activate(ref iidMgr, 1, IntPtr.Zero, out mgrObj);
                            var mgr = mgrObj as ICsAudioSessionManager2;
                            if (mgr == null) continue;
                            mgr.GetSessionEnumerator(out sessEnum);
                            if (sessEnum == null) continue;
                            int sCount = 0;
                            sessEnum.GetCount(out sCount);
                            for (int i = 0; i < sCount; i++) {
                                ICsAudioSessionControl ctrl = null;
                                try {
                                    sessEnum.GetSession(i, out ctrl);
                                    if (ctrl == null) continue;
                                    var ctrl2 = ctrl as ICsAudioSessionControl2;
                                    var vol = ctrl as ICsSimpleAudioVolume;
                                    if (ctrl2 == null || vol == null) continue;

                                    int pid = 0;
                                    ctrl2.GetProcessId(out pid);
                                    if (pid <= 0 || pid == selfPid || ctrl2.IsSystemSoundsSession() == 0) continue;

                                    string instId = "";
                                    ctrl2.GetSessionInstanceIdentifier(out instId);
                                    if (string.IsNullOrEmpty(instId)) instId = "pid-" + pid + "-dev-" + d + "-" + i;

                                    float origVol = 1.0f;
                                    bool origMute = false;
                                    vol.GetMasterVolume(out origVol);
                                    vol.GetMute(out origMute);

                                    float newVol = Math.Min(origVol, targetLevel);
                                    if (newVol < 0f) newVol = 0f;
                                    if (newVol > 1f) newVol = 1f;
                                    vol.SetMasterVolume(newVol, ref empty);
                                    if (muteOthers) {
                                        vol.SetMute(true, ref empty);
                                    }

                                    if (!first) sb.Append(",");
                                    first = false;
                                    sb.Append("{\"sessionId\":\"").Append(EscapeJson(instId))
                                      .Append("\",\"pid\":").Append(pid.ToString(CultureInfo.InvariantCulture))
                                      .Append(",\"volume\":").Append(origVol.ToString("R", CultureInfo.InvariantCulture))
                                      .Append(",\"muted\":").Append(origMute ? "true" : "false")
                                      .Append("}");
                                } catch {
                                } finally {
                                    if (ctrl != null && Marshal.IsComObject(ctrl)) Marshal.ReleaseComObject(ctrl);
                                }
                            }
                        } catch {
                        } finally {
                            if (sessEnum != null && Marshal.IsComObject(sessEnum)) Marshal.ReleaseComObject(sessEnum);
                            if (mgrObj != null && Marshal.IsComObject(mgrObj)) Marshal.ReleaseComObject(mgrObj);
                            if (dev != null && Marshal.IsComObject(dev)) Marshal.ReleaseComObject(dev);
                        }
                    }
                } finally {
                    if (col != null && Marshal.IsComObject(col)) Marshal.ReleaseComObject(col);
                    if (enumerator != null && Marshal.IsComObject(enumerator)) Marshal.ReleaseComObject(enumerator);
                }
                sb.Append("]}");
                return sb.ToString();
            }

            public static void RestoreSessions(string[] sessionIds, int[] pids, float[] volumes, bool[] mutes) {
                var byId = new Dictionary<string, int>(StringComparer.Ordinal);
                for (int k = 0; k < sessionIds.Length; k++) {
                    if (!string.IsNullOrEmpty(sessionIds[k])) byId[sessionIds[k]] = k;
                }
                Guid empty = Guid.Empty;
                ICsMMDeviceEnumerator enumerator = null;
                ICsMMDeviceCollection col = null;
                try {
                    enumerator = (ICsMMDeviceEnumerator)(new CloudStreamMMDeviceEnumeratorCom());
                    enumerator.EnumAudioEndpoints(0, 1, out col);
                    if (col == null) return;
                    int devCount = 0;
                    col.GetCount(out devCount);
                    Guid iidMgr = typeof(ICsAudioSessionManager2).GUID;
                    for (int d = 0; d < devCount; d++) {
                        ICsMMDevice dev = null;
                        object mgrObj = null;
                        ICsAudioSessionEnumerator sessEnum = null;
                        try {
                            col.Item(d, out dev);
                            if (dev == null) continue;
                            dev.Activate(ref iidMgr, 1, IntPtr.Zero, out mgrObj);
                            var mgr = mgrObj as ICsAudioSessionManager2;
                            if (mgr == null) continue;
                            mgr.GetSessionEnumerator(out sessEnum);
                            if (sessEnum == null) continue;
                            int sCount = 0;
                            sessEnum.GetCount(out sCount);
                            for (int i = 0; i < sCount; i++) {
                                ICsAudioSessionControl ctrl = null;
                                try {
                                    sessEnum.GetSession(i, out ctrl);
                                    if (ctrl == null) continue;
                                    var ctrl2 = ctrl as ICsAudioSessionControl2;
                                    var vol = ctrl as ICsSimpleAudioVolume;
                                    if (ctrl2 == null || vol == null) continue;
                                    string instId = "";
                                    ctrl2.GetSessionInstanceIdentifier(out instId);
                                    int idx;
                                    if (!string.IsNullOrEmpty(instId) && byId.TryGetValue(instId, out idx)) {
                                        float targetVol = volumes[idx];
                                        if (targetVol < 0f) targetVol = 0f;
                                        if (targetVol > 1f) targetVol = 1f;
                                        vol.SetMasterVolume(targetVol, ref empty);
                                        vol.SetMute(mutes[idx], ref empty);
                                    }
                                } catch {
                                } finally {
                                    if (ctrl != null && Marshal.IsComObject(ctrl)) Marshal.ReleaseComObject(ctrl);
                                }
                            }
                        } catch {
                        } finally {
                            if (sessEnum != null && Marshal.IsComObject(sessEnum)) Marshal.ReleaseComObject(sessEnum);
                            if (mgrObj != null && Marshal.IsComObject(mgrObj)) Marshal.ReleaseComObject(mgrObj);
                            if (dev != null && Marshal.IsComObject(dev)) Marshal.ReleaseComObject(dev);
                        }
                    }
                } finally {
                    if (col != null && Marshal.IsComObject(col)) Marshal.ReleaseComObject(col);
                    if (enumerator != null && Marshal.IsComObject(enumerator)) Marshal.ReleaseComObject(enumerator);
                }
            }
        }
        "@

        Add-Type -Language CSharp -TypeDefinition $csharp

        if ($Mode -eq "duck") {
            $lvl = [float]::Parse($TargetLevelStr, [System.Globalization.CultureInfo]::InvariantCulture)
            $mute = ($MuteFlag -eq "1")
            $jsonOut = [CloudStreamCoreAudio]::DuckOtherApps($SelfPid, $lvl, $mute)
            Write-Output $jsonOut
        } elseif ($Mode -eq "restore") {
            if ($RestoreJsonPath -and (Test-Path -LiteralPath $RestoreJsonPath)) {
                $raw = Get-Content -LiteralPath $RestoreJsonPath -Raw -Encoding UTF8
                $payload = $raw | ConvertFrom-Json
                $items = @($payload.sessions)
                if ($items.Count -gt 0) {
                    $ids = New-Object string[] $items.Count
                    $pids = New-Object int[] $items.Count
                    $vols = New-Object float[] $items.Count
                    $mutes = New-Object bool[] $items.Count
                    for ($i = 0; $i -lt $items.Count; $i++) {
                        $ids[$i] = [string]$items[$i].sessionId
                        $pids[$i] = [int]$items[$i].pid
                        $vols[$i] = [float]$items[$i].volume
                        $mutes[$i] = [bool]$items[$i].muted
                    }
                    [CloudStreamCoreAudio]::RestoreSessions($ids, $pids, $vols, $mutes)
                }
            }
            Write-Output "ok"
        }
    """.trimIndent()
}
