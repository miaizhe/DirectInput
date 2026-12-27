package com.anland.directinput;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/**
 * Foreground service that keeps the root input helper alive while a configured
 * target app is on screen, and shows a persistent stop action.
 */
public class DirectInputService extends Service {
    private static final String TAG = "DirectInput";
    static final String ACTION_START = "com.anland.directinput.START";
    static final String ACTION_STOP = "com.anland.directinput.STOP";
    static final String EXTRA_TARGET = "target";

    private static final String CHANNEL_ID = "direct_input_state";
    private static final int NOTIFY_ID = 1001;

    private final RootInputSession.Listener sessionListener = new RootInputSession.Listener() {
        @Override
        public void onHelperLine(String line) {
            Log.i(TAG, "helper: " + line);
            if (line.startsWith("READY")) {
                DirectInputController.get(getApplicationContext())
                        .onServiceEvent(activeTarget, "active", line);
            } else if (line.startsWith("ERROR")) {
                DirectInputController.get(getApplicationContext())
                        .onServiceEvent(activeTarget, "error", line);
            }
        }

        @Override
        public void onEnded(String reason) {
            String target = activeTarget;
            activeTarget = null;
            stopSessionInternal(false);
            DirectInputController.get(getApplicationContext())
                    .onServiceEvent(target, "idle", reason);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    };

    private RootInputSession session;
    private String activeTarget;

    private final BroadcastReceiver screenOffReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                Log.i(TAG, "screen off; releasing direct input");
                String target = activeTarget;
                activeTarget = null;
                stopSessionInternal(true);
                DirectInputController.get(getApplicationContext())
                        .onServiceEvent(target, "idle", "screen_off");
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else
            registerReceiver(screenOffReceiver, filter);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            String target = activeTarget;
            activeTarget = null;
            stopSessionInternal(true);
            DirectInputController.get(getApplicationContext())
                    .onServiceEvent(target, "idle", "user_stopped");
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_START.equals(action)) {
            String target = intent.getStringExtra(EXTRA_TARGET);
            if (target == null || target.isEmpty()) {
                stopSelf();
                return START_NOT_STICKY;
            }
            if (target.equals(activeTarget) && session != null && session.isRunning()) {
                return START_NOT_STICKY;
            }
            stopSessionInternal(false);
            activeTarget = target;

            Notification notification = buildNotification(target);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
                startForeground(NOTIFY_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else
                startForeground(NOTIFY_ID, notification);

            Prefs prefs = new Prefs(this);
            if (prefs.rootEnabled()) {
                session = new RootInputSession();
                boolean ok = session.start(this, prefs.blockSystemKeys(),
                        prefs.gamepadMode(), sessionListener);
                if (!ok) {
                    session = null;
                    DirectInputController.get(getApplicationContext())
                            .onServiceEvent(target, "error", "no_root");
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf();
                    return START_NOT_STICKY;
                }
                DirectInputController.get(getApplicationContext())
                        .onServiceEvent(target, "starting", "root");
            } else {
                // LSP-only activation: the system_server hook does the work.
                DirectInputController.get(getApplicationContext())
                        .onServiceEvent(target, "active", "lsp");
            }
        }
        return START_NOT_STICKY;
    }

    private void stopSessionInternal(boolean unusedByIntent) {
        RootInputSession current = session;
        session = null;
        if (current != null)
            current.stop();
    }

    @Override
    public void onDestroy() {
        activeTarget = null;
        try {
            unregisterReceiver(screenOffReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        RootInputSession current = session;
        session = null;
        if (current != null)
            current.stop();
        super.onDestroy();
    }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null)
            return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.notif_title));
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification(String target) {
        PendingIntent content = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, DirectInputService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_direct_input)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text, target))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(content)
                .addAction(0, getString(R.string.notif_stop), stop)
                .build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
