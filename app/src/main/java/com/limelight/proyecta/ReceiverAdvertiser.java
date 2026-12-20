package com.limelight.proyecta;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import com.limelight.LimeLog;

/**
 * Announces this receiver on the local network over mDNS/DNS-SD so that sender
 * PCs can list it without typing an IP address.
 *
 * Service type: _proyecta._tcp
 * TXT records:  id (stable receiver id), v (protocol version), api (control port)
 */
public class ReceiverAdvertiser {
    public static final String SERVICE_TYPE = "_proyecta._tcp";
    public static final String PROTOCOL_VERSION = "1";

    private final NsdManager nsdManager;
    private NsdManager.RegistrationListener listener;

    /** What happened to the last registration, for the diagnostics screen. */
    public enum Status { STOPPED, REGISTERING, REGISTERED, FAILED }
    private volatile Status status = Status.STOPPED;
    private volatile String registeredName;

    public Status getStatus() {
        return status;
    }

    public String getRegisteredName() {
        return registeredName;
    }

    public ReceiverAdvertiser(Context context) {
        nsdManager = (NsdManager) context.getApplicationContext().getSystemService(Context.NSD_SERVICE);
    }

    public synchronized void start(String name, String receiverId, int port) {
        stop();

        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(name);
        info.setServiceType(SERVICE_TYPE);
        info.setPort(port);
        info.setAttribute("id", receiverId);
        info.setAttribute("v", PROTOCOL_VERSION);
        info.setAttribute("api", Integer.toString(port));

        listener = new NsdManager.RegistrationListener() {
            @Override
            public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
                LimeLog.warning("mDNS registration failed: " + errorCode);
                status = Status.FAILED;
                DiagnosticsLog.event("mDNS: registro fallido (código " + errorCode + ")");
            }

            @Override
            public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
                LimeLog.warning("mDNS unregistration failed: " + errorCode);
            }

            @Override
            public void onServiceRegistered(NsdServiceInfo serviceInfo) {
                LimeLog.info("mDNS registered as " + serviceInfo.getServiceName());
                registeredName = serviceInfo.getServiceName();
                status = Status.REGISTERED;
            }

            @Override
            public void onServiceUnregistered(NsdServiceInfo serviceInfo) {
                LimeLog.info("mDNS unregistered");
            }
        };

        status = Status.REGISTERING;
        try {
            nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (RuntimeException e) {
            LimeLog.warning("mDNS registration threw: " + e.getMessage());
            listener = null;
            status = Status.FAILED;
            DiagnosticsLog.event("mDNS: " + e.getMessage());
        }
    }

    public synchronized void stop() {
        if (listener != null) {
            try {
                nsdManager.unregisterService(listener);
            } catch (RuntimeException ignored) {
                // Listener was never registered successfully
            }
            listener = null;
        }
        status = Status.STOPPED;
        registeredName = null;
    }
}
