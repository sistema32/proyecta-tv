package com.limelight.proyecta;

import android.content.Context;
import android.os.Build;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import com.limelight.LimeLog;

import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Enumeration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Finds Proyecta TVs: the ones announcing themselves on the network (mDNS, _proyecta._tcp),
 * and any address given directly (a remembered TV, a room code, a QR code). Every TV is asked
 * for /api/v1/info before it is reported, so only TVs that answer show up as available.
 */
final class TvFinder {

    interface Listener {
        /** On the main thread: a TV answered. */
        void onTv(String id, String name, String address, int port, JSONObject info);

        /** On the main thread: nothing answered at that address. */
        void onNoAnswer(String address, int port);
    }

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final ArrayDeque<NsdServiceInfo> toResolve = new ArrayDeque<>();
    private NsdManager nsd;
    private NsdManager.DiscoveryListener discovery;
    private WifiManager.MulticastLock multicastLock;
    private boolean resolving;

    TvFinder(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        if (discovery != null) {
            return;
        }
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        // Some phones drop multicast answers while on Wi-Fi power saving. Up to Android 13 the lock
        // helps; from Android 14 NsdManager takes care of it, and the permission is only declared
        // up to 13 (see the manifest), so asking for the lock there throws.
        if (wifi != null && Build.VERSION.SDK_INT < 34) {
            try {
                multicastLock = wifi.createMulticastLock("proyecta-find");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            } catch (SecurityException e) {
                LimeLog.warning("No multicast lock: " + e.getMessage());
                multicastLock = null;
            }
        }
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) {
            return;
        }
        discovery = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                LimeLog.warning("TV discovery failed: " + errorCode);
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {}

            @Override
            public void onDiscoveryStarted(String serviceType) {}

            @Override
            public void onDiscoveryStopped(String serviceType) {}

            @Override
            public void onServiceFound(NsdServiceInfo service) {
                main.post(() -> {
                    toResolve.add(service);
                    resolveNext();
                });
            }

            @Override
            public void onServiceLost(NsdServiceInfo service) {}
        };
        try {
            nsd.discoverServices(ReceiverAdvertiser.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (RuntimeException e) {
            LimeLog.warning("TV discovery could not start: " + e.getMessage());
            discovery = null;
        }
    }

    void stop() {
        if (nsd != null && discovery != null) {
            try {
                nsd.stopServiceDiscovery(discovery);
            } catch (RuntimeException ignored) {}
        }
        discovery = null;
        toResolve.clear();
        if (multicastLock != null && multicastLock.isHeld()) {
            multicastLock.release();
        }
    }

    void shutdown() {
        stop();
        pool.shutdownNow();
    }

    /** Before Android 14, only one service can be resolved at a time. Main thread. */
    private void resolveNext() {
        if (resolving || toResolve.isEmpty() || nsd == null) {
            return;
        }
        resolving = true;
        NsdServiceInfo service = toResolve.poll();
        try {
            nsd.resolveService(service, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                    main.post(() -> {
                        resolving = false;
                        resolveNext();
                    });
                }

                @Override
                public void onServiceResolved(NsdServiceInfo info) {
                    InetAddress host = info.getHost();
                    if (host instanceof Inet4Address) {
                        probe(host.getHostAddress(), info.getPort(), false);
                    }
                    main.post(() -> {
                        resolving = false;
                        resolveNext();
                    });
                }
            });
        } catch (RuntimeException e) {
            resolving = false;
        }
    }

    /** Asks a TV at this address for its state; reports it, or reports no answer if quiet is false. */
    void probe(final String address, final int port, final boolean reportNoAnswer) {
        if (pool.isShutdown()) {
            return;
        }
        pool.execute(() -> {
            ProyectaClient.Answer a = new ProyectaClient(address, port).info(2500);
            JSONObject info = a.body;
            if (a.ok() && info.has("id")) {
                main.post(() -> listener.onTv(info.optString("id", ""), info.optString("name", address),
                        address, port, info));
            } else if (reportNoAnswer) {
                main.post(() -> listener.onNoAnswer(address, port));
            }
        });
    }

    /** This device's IPv4 address on the local network (Wi-Fi first), or null. */
    static String localIpv4() {
        String fallback = null;
        try {
            Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            if (all == null) {
                return null;
            }
            for (NetworkInterface nif : Collections.list(all)) {
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                for (InetAddress a : Collections.list(nif.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        if (nif.getName().startsWith("wlan")) {
                            return a.getHostAddress();
                        }
                        if (fallback == null) {
                            fallback = a.getHostAddress();
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // No network
        }
        return fallback;
    }
}
