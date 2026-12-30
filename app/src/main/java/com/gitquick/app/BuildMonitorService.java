package com.gitquick.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.util.List;

public class BuildMonitorService extends Service {

    public static final String CHANNEL_BG_ID = "gitquick_bg_monitor_v1";
    public static final String CHANNEL_ALERT_ID = "gitquick_build_channel_sys_v6";
    private static final int FG_NOTIFICATION_ID = 101;
    private static final long POLL_RUNNING_MS = 10000L;
    private static final long POLL_IDLE_MS = 20000L;

    public static final String ACTION_STOP = "com.gitquick.app.ACTION_STOP_MONITOR";

    private PrefsManager prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastNotifiedRunId = -1L;
    private long watchedRunId = -1L;
    private int nextAlertId = 300;
    private boolean isRunning = false;
    private PowerManager.WakeLock pollWakeLock;

    private final Runnable pollRunnable = this::pollOnce;

    public static void start(Context context) {
        Intent intent = new Intent(context, BuildMonitorService.class);
        ContextCompat.startForegroundService(context, intent);
    }

    public static void stop(Context context) {
        Intent intent = new Intent(context, BuildMonitorService.class);
        context.stopService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new PrefsManager(this);
        lastNotifiedRunId = prefs.getLastNotifiedRunId();
        createChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            prefs.saveNotifyBuildDone(false);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!prefs.isNotifyBuildDone() || !prefs.hasToken()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification fgNotif = buildForegroundNotification("Ожидание сборок...");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(FG_NOTIFICATION_ID, fgNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(FG_NOTIFICATION_ID, fgNotif);
        }

        if (!isRunning) {
            isRunning = true;
            handler.removeCallbacks(pollRunnable);
            handler.post(pollRunnable);
        }

        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        handler.removeCallbacks(pollRunnable);
        releaseWakeLock();
        super.onDestroy();
    }

    private void acquireShortWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                if (pollWakeLock == null) {
                    pollWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GitQuick:BuildPoll");
                    pollWakeLock.setReferenceCounted(false);
                }
                if (!pollWakeLock.isHeld()) {
                    pollWakeLock.acquire(15000L);
                }
            }
        } catch (Exception ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (pollWakeLock != null && pollWakeLock.isHeld()) {
                pollWakeLock.release();
            }
        } catch (Exception ignored) {}
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;

            NotificationChannel bgChannel = new NotificationChannel(
                    CHANNEL_BG_ID,
                    "Фоновый мониторинг сборок",
                    NotificationManager.IMPORTANCE_LOW
            );
            bgChannel.setDescription("Позволяет получать уведомления о сборках при выключенном экране");
            bgChannel.setSound(null, null);
            bgChannel.enableVibration(false);
            bgChannel.setShowBadge(false);
            nm.createNotificationChannel(bgChannel);

            NotificationChannel alertChannel = new NotificationChannel(
                    CHANNEL_ALERT_ID,
                    "Готовность сборок GitQuick",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            alertChannel.setDescription("Системное уведомление о завершении сборки");
            Uri defaultSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            if (defaultSound != null) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                alertChannel.setSound(defaultSound, attrs);
            }
            nm.createNotificationChannel(alertChannel);
        }
    }

    private Notification buildForegroundNotification(String statusText) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent openPi = PendingIntent.getActivity(this, 10, openIntent, piFlags);

        Intent stopIntent = new Intent(this, BuildMonitorService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 11, stopIntent, piFlags);

        int smallIconRes = getResources().getIdentifier("ic_stat_notify", "drawable", getPackageName());
        if (smallIconRes == 0) smallIconRes = R.mipmap.ic_launcher;

        return new NotificationCompat.Builder(this, CHANNEL_BG_ID)
                .setSmallIcon(smallIconRes)
                .setContentTitle("GitQuick • Мониторинг сборок")
                .setContentText(statusText)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openPi)
                .addAction(0, "Выключить", stopPi)
                .build();
    }

    private void updateForegroundText(String text) {
        try {
            NotificationManagerCompat.from(this).notify(FG_NOTIFICATION_ID, buildForegroundNotification(text));
        } catch (SecurityException ignored) {}
    }

    private void pollOnce() {
        if (!isRunning || !prefs.isNotifyBuildDone() || !prefs.hasToken()) {
            stopSelf();
            return;
        }

        String repo = prefs.getLastRepo();
        if (repo == null || repo.isEmpty()) {
            handler.postDelayed(pollRunnable, POLL_IDLE_MS);
            return;
        }

        acquireShortWakeLock();
        GitHubApi api = new GitHubApi(prefs.getToken());
        api.getWorkflowRuns(repo, new GitHubApi.Callback<List<GitHubApi.WorkflowRun>>() {
            @Override
            public void onSuccess(List<GitHubApi.WorkflowRun> runs) {
                releaseWakeLock();
                if (!isRunning) return;
                if (runs == null || runs.isEmpty()) {
                    updateForegroundText(repo + " • нет сборок");
                    handler.postDelayed(pollRunnable, POLL_IDLE_MS);
                    return;
                }

                GitHubApi.WorkflowRun latest = runs.get(0);
                if (!"completed".equals(latest.status)) {
                    watchedRunId = latest.id;
                    updateForegroundText("Идёт сборка: " + repo);
                    handler.postDelayed(pollRunnable, POLL_RUNNING_MS);
                } else {
                    boolean shouldNotify = latest.id != lastNotifiedRunId
                            && (watchedRunId == latest.id || lastNotifiedRunId != -1L);
                    if (shouldNotify) {
                        lastNotifiedRunId = latest.id;
                        prefs.saveLastNotifiedRunId(latest.id);
                        watchedRunId = -1L;
                        sendFinishedAlert(repo, latest);
                    } else if (lastNotifiedRunId == -1L) {
                        lastNotifiedRunId = latest.id;
                        prefs.saveLastNotifiedRunId(latest.id);
                    }
                    updateForegroundText(repo + " • ожидание новой сборки");
                    handler.postDelayed(pollRunnable, POLL_IDLE_MS);
                }
            }

            @Override
            public void onError(String error) {
                releaseWakeLock();
                if (!isRunning) return;
                handler.postDelayed(pollRunnable, POLL_IDLE_MS);
            }
        });
    }

    private void sendFinishedAlert(String repoName, GitHubApi.WorkflowRun run) {
        boolean isSuccess = "success".equals(run.conclusion);
        String title = isSuccess
                ? "Сборка готова: " + repoName
                : "Ошибка сборки: " + repoName;
        String msg = (run.commitMsg == null || run.commitMsg.trim().isEmpty())
                ? run.name + " (#" + run.id + ")"
                : run.commitMsg.trim();

        Intent openIntent = new Intent(this, ActionsActivity.class);
        openIntent.putExtra("repo", repoName);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, (int) (run.id % 100000), openIntent, flags);

        int smallIconRes = getResources().getIdentifier("ic_stat_notify", "drawable", getPackageName());
        if (smallIconRes == 0) smallIconRes = R.mipmap.ic_launcher;
        Bitmap largeIcon = BitmapFactory.decodeResource(getResources(), R.mipmap.ic_launcher);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ALERT_ID)
                .setSmallIcon(smallIconRes)
                .setLargeIcon(largeIcon)
                .setContentTitle(title)
                .setContentText(msg)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi);

        try {
            NotificationManagerCompat.from(this).notify(nextAlertId++, builder.build());
        } catch (SecurityException ignored) {}
    }
}