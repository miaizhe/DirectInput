package com.anland.directinput;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns one root helper process (libinputdirect.so).
 *
 * <p>Safety mirrors Anland's input_grab design:
 * <ul>
 *   <li>closing the stdin pipe makes the helper see EOF and release its
 *       EVIOCGRAB immediately — the kernel also closes the fd if this process
 *       is killed;</li>
 *   <li>a heartbeat byte is written once a second while the process lives, and
 *       the helper releases everything after 6 s of silence;</li>
 *   <li>the helper also watches the emergency VolUp+VolDown chord itself;</li>
 *   <li>a random session token lets a delayed stop kill only this session.</li>
 * </ul>
 */
final class RootInputSession {
    private static final String TAG = "DirectInput";
    private static final long HEARTBEAT_MS = 1000;

    interface Listener {
        /** Protocol lines from helper: READY n / DEV ... / ERROR ... / BYE ... */
        void onHelperLine(String line);
        /** Fired exactly once when the session ends. */
        void onEnded(String reason);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean finished = new AtomicBoolean(false);

    private final Object writeLock = new Object();
    private Process process;
    private OutputStream helperIn;
    private volatile boolean stopping;
    private Thread reader;
    private Thread heartbeat;
    private String token;
    private Listener listener;

    boolean start(Context context, boolean filterSystemKeys, boolean gamepadMode,
                  boolean allowOverlay, Listener listener) {
        if (process != null)
            return true;
        this.listener = listener;
        String helper = context.getApplicationInfo().nativeLibraryDir + "/libinputdirect.so";
        token = Long.toHexString(SystemClock.elapsedRealtimeNanos())
                + Integer.toHexString(System.identityHashCode(this));
        StringBuilder cmd = new StringBuilder();
        cmd.append(Su.quote(helper))
                .append(" dinput_token=").append(token);
        if (filterSystemKeys)
            cmd.append(" --filter-system");
        if (gamepadMode) {
            cmd.append(" --gamepad");
            cmd.append(" --mapping ").append(Su.quote(Prefs.MAPPING_PATH));
        }
        if (allowOverlay)
            cmd.append(" --overlay");

        try {
            process = new ProcessBuilder("su", "-c", cmd.toString())
                    .redirectErrorStream(true)
                    .start();
        } catch (IOException e) {
            Log.w(TAG, "su unavailable: " + e);
            process = null;
            return false;
        }

        final Process p = process;
        helperIn = p.getOutputStream();
        reader = new Thread(() -> readLoop(p), "direct-input-helper-out");
        reader.setDaemon(true);
        reader.start();

        heartbeat = new Thread(() -> heartbeatLoop(p), "direct-input-heartbeat");
        heartbeat.setDaemon(true);
        heartbeat.start();
        return true;
    }

    private boolean sendLine(String line) {
        synchronized (writeLock) {
            if (helperIn == null || stopping || process == null || !process.isAlive())
                return false;
            try {
                helperIn.write((line + "\n").getBytes(StandardCharsets.US_ASCII));
                helperIn.flush();
                return true;
            } catch (IOException e) {
                return false;
            }
        }
    }

    /** Overlay button: action ID from MappingStore (1..20), pressed or released. */
    void sendOverlayAction(int action, boolean pressed) {
        sendLine("O " + action + " " + (pressed ? 1 : 0));
    }

    /** Overlay analog sticks, values in [-32768, 32767]; 0 returns to center. */
    void sendOverlaySticks(int lx, int ly, int rx, int ry) {
        sendLine("S " + lx + " " + ly + " " + rx + " " + ry);
    }

    private void readLoop(Process p) {
        String reason = "peer_gone";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("BYE")) {
                    reason = line;
                }
                if (!stopping) {
                    final String l = line;
                    main.post(() -> {
                        if (listener != null && !stopping)
                            listener.onHelperLine(l);
                    });
                }
            }
        } catch (IOException e) {
            reason = "io:" + e.getMessage();
        }
        try {
            p.waitFor(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (stopping)
            reason = "stopped";
        finish(reason);
    }

    private void heartbeatLoop(Process p) {
        while (!stopping && p.isAlive()) {
            try {
                Thread.sleep(HEARTBEAT_MS);
            } catch (InterruptedException e) {
                return;
            }
            if (stopping || !p.isAlive())
                return;
            if (!sendLine("H"))
                return;
        }
    }

    private void finish(String reason) {
        if (!finished.compareAndSet(false, true))
            return;
        final Listener l = listener;
        main.post(() -> {
            if (l != null)
                l.onEnded(reason);
        });
    }

    /** Ask the helper to exit and wait; a last-resort kill catches a wedged su. */
    void stop() {
        if (process == null)
            return;
        stopping = true;
        final Process p = process;
        synchronized (writeLock) {
            try {
                if (helperIn != null)
                    helperIn.close();
            } catch (IOException ignored) {
            }
            helperIn = null;
        }
        Thread cleanup = new Thread(() -> {
            try {
                if (!p.waitFor(1200, TimeUnit.MILLISECONDS)) {
                    p.destroy();
                    if (!p.waitFor(800, TimeUnit.MILLISECONDS))
                        p.destroyForcibly();
                }
            } catch (InterruptedException e) {
                p.destroyForcibly();
            }
            if (p.isAlive()) {
                String pattern = "[d]input_token=" + token;
                Su.run("pkill -f " + Su.quote(pattern), 1500);
            }
        }, "direct-input-stop");
        cleanup.setDaemon(true);
        cleanup.start();
        finish("stopped");
    }

    boolean isRunning() {
        return process != null && process.isAlive() && !stopping;
    }
}
