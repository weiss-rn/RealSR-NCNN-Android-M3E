package com.tumuyan.ncnn.realsr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;

public class ProcessingService extends Service {
    private static final String TAG = "ProcessingService";
    private static final String CHANNEL_ID_PROGRESS = "channel_progress";
    private static final String CHANNEL_ID_ALIVE = "channel_service_alive";
    private static final int NOTIFICATION_ID = 1;
    private static final int STOP_PENDING_INTENT_REQUEST_CODE = 2;
    public static final String ACTION_STOP_TASK = "com.tumuyan.ncnn.realsr.ACTION_STOP_TASK";

    private final IBinder binder = new LocalBinder();
    /** 任务注册、回调归属检查与状态变更必须在这把锁内原子完成。 */
    private final Object taskLock = new Object();
    private ImageProcessor imageProcessor;
    private NotificationManager notificationManager;
    private volatile int notifySetting = 2; // 0: Silent, 1: Result Only, 2: Detailed, 3: Detailed (Auto Dismiss)
    private static final long NOTIFICATION_UPDATE_INTERVAL_MS = 500;
    private volatile long lastNotificationUpdateTime = 0;
    private volatile ImageProcessor.ProcessCallback activeCallback;
    private volatile long taskGeneration;
    /** 当前任务代次只用于 UI 门控；正常完成和错误回调允许追加诊断日志。 */
    private volatile long activeGeneration = -1;

    public class LocalBinder extends Binder {
        public ProcessingService getService() {
            return ProcessingService.this;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        imageProcessor = new ImageProcessor();
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        createNotificationChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP_TASK.equals(intent.getAction())) {
            Log.i(TAG, "Received stop action");
            synchronized (taskLock) {
                // 取消与前台清理必须在锁内整体完成，否则可能移除刚注册的新任务的前台状态。
                // cancelCurrentTask() 会同步投递 onCancelled（它同样在这把锁的可重入范围内
                // 清理前台），这里再兜底清理一次，确保没有任务时也移除通知。
                if (imageProcessor != null) {
                    imageProcessor.cancelCurrentTask();
                }
                stopForeground(true);
            }
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (imageProcessor != null) {
            imageProcessor.shutdown();
        }
    }

    private void createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel progressChannel = new NotificationChannel(
                    CHANNEL_ID_PROGRESS,
                    getString(R.string.notification_channel_progress),
                    NotificationManager.IMPORTANCE_LOW);
            progressChannel.setDescription(getString(R.string.notification_channel_progress_desc));

            NotificationChannel aliveChannel = new NotificationChannel(
                    CHANNEL_ID_ALIVE,
                    getString(R.string.notification_channel_alive),
                    NotificationManager.IMPORTANCE_LOW);
            aliveChannel.setDescription(getString(R.string.notification_channel_alive_desc));

            notificationManager.createNotificationChannel(progressChannel);
            notificationManager.createNotificationChannel(aliveChannel);
        }
    }

    /**
     * @return 本次任务的代次。Activity 应把它保存到局部变量，并在每个已排队的 UI
     *         Runnable 中通过 {@link #isCurrentTask(long)} 再次校验身份。
     */
    public long startTask(String command, String workingDir, int notifySetting,
            long[] tokenOut, ImageProcessor.ProcessCallback callback) {
        synchronized (taskLock) {
            final long myGeneration = ++taskGeneration;
            if (tokenOut != null && tokenOut.length > 0) {
                tokenOut[0] = myGeneration;
            }
            ImageProcessor.ProcessCallback wrapper = createWrapper(myGeneration, callback);
            activeCallback = wrapper;
            activeGeneration = myGeneration;
            this.notifySetting = notifySetting;
            this.lastNotificationUpdateTime = 0;
            startForeground(NOTIFICATION_ID,
                    createNotification(getString(R.string.notification_processing)));
            // 注册与提交必须在同一把锁内完成：否则旧任务可能在新任务注册之后才调用
            // executeCommand，从而静默取消新任务（表现为新任务零回调、前台不退出）。
            // executeCommand 内部不会回调到 taskLock，锁顺序 taskLock -> ImageProcessor.lock
            // 始终一致，不会死锁。
            imageProcessor.executeCommand(command, workingDir, wrapper);
            return myGeneration;
        }
    }

    /** 供 Activity 在 UI Runnable 执行时校验任务身份（终止回调仍可运行）。 */
    public boolean isCurrentTask(long generation) {
        return generation == taskGeneration;
    }

    /**
     * 供已排队的进度 Runnable 在执行时校验：一旦本任务进入终止流程即返回 false，
     * 避免取消后旧的百分比重新写回 UI。
     */
    public boolean isActiveTask(long generation) {
        return generation == activeGeneration && generation >= 0;
    }

    private ImageProcessor.ProcessCallback createWrapper(
            final long generation, final ImageProcessor.ProcessCallback target) {
        return new ImageProcessor.ProcessCallback() {
            @Override
            public void onProgress(String line) {
                synchronized (taskLock) {
                    if (!isCurrent(generation)) return;
                    updateNotification(line);
                }
                if (target != null) target.onProgress(line);
            }

            @Override
            public void onCompleted(String result, boolean success) {
                synchronized (taskLock) {
                    if (!isCurrent(generation)) return;
                    forceUpdateNotification(success ?
                            getString(R.string.done) :
                            getString(R.string.notification_fail));
                    boolean removeNotification = (notifySetting == 0 || notifySetting == 3);
                    stopForeground(removeNotification);
                    activeCallback = null;
                    activeGeneration = -1;
                }
                if (target != null) target.onCompleted(result, success);
            }

            @Override
            public void onError(String error) {
                synchronized (taskLock) {
                    if (!isCurrent(generation)) return;
                    forceUpdateNotification(getString(R.string.notification_fail));
                    boolean removeNotification = (notifySetting == 0 || notifySetting == 3);
                    stopForeground(removeNotification);
                    activeCallback = null;
                    activeGeneration = -1;
                }
                if (target != null) target.onError(error);
            }

            @Override
            public void onCancelled() {
                synchronized (taskLock) {
                    if (!isCurrent(generation)) return;
                    // 取消必须可靠地清理前台通知，否则通知会一直常驻。
                    forceUpdateNotification(getString(R.string.notification_cancelled));
                    stopForeground(true);
                    activeCallback = null;
                    activeGeneration = -1;
                }
                if (target != null) target.onCancelled();
            }

            private boolean isCurrent(long gen) {
                return activeCallback == this && gen == taskGeneration;
            }
        };
    }

    public void cancelTask() {
        if (imageProcessor != null) {
            imageProcessor.cancelCurrentTask();
        }
    }

    private void updateNotification(String text) {
        if (notifySetting != 2 && notifySetting != 3) return;
        if (!ProgressLogHelper.isProgressLine(text)) return;

        long now = System.currentTimeMillis();
        if (now - lastNotificationUpdateTime < NOTIFICATION_UPDATE_INTERVAL_MS) return;
        lastNotificationUpdateTime = now;

        notificationManager.notify(NOTIFICATION_ID, createNotification(text));
    }

    private void forceUpdateNotification(String text) {
        if (notifySetting == 0) return;
        lastNotificationUpdateTime = System.currentTimeMillis();
        notificationManager.notify(NOTIFICATION_ID, createNotification(text));
    }

    private PendingIntent createStopPendingIntent() {
        Intent intent = new Intent(this, ProcessingService.class);
        intent.setAction(ACTION_STOP_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getService(this, STOP_PENDING_INTENT_REQUEST_CODE, intent, flags);
    }

    private Notification createNotification(String text) {
        String channelId = (notifySetting == 2 || notifySetting == 3) ? CHANNEL_ID_PROGRESS : CHANNEL_ID_ALIVE;
        String title = getString(R.string.app_name);

        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0));

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, channelId)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pendingIntent)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(R.mipmap.ic_launcher, getString(R.string.notification_action_cancel),
                        createStopPendingIntent());

        return builder.build();
    }
}
