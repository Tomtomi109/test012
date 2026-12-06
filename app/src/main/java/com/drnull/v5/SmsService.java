package com.drnull.v5;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.telephony.SmsMessage;
import android.util.Log;

import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

public class SmsService extends Service {

    public static final String TAG = SmsService.class.getSimpleName();

    /**
     * کانال نوتیفیکیشن برای سرویس فرگراوند.
     * IMPORTANCE_MIN → آیکون و متن "App is running..." نمایش داده می‌شود
     * اما هیچ صدایی، ویبره‌ای و نوتیف کاملی پاپ نمی‌شود (نمونه).
     */
    private static final String CHANNEL_ID = "main";
    private static final int FOREGROUND_NOTIFICATION_ID = 2;

    public ActionUtils actionUtils;

    public SmsService() {
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        try {
            actionUtils = new ActionUtils(getApplicationContext());
        } catch (Exception e) {
            Log.e(TAG, "Failed to init ActionUtils", e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Bundle extras = intent != null ? intent.getExtras() : null;
        StringBuilder body = new StringBuilder();
        String address = "";

        if (extras != null) {
            Object[] pdus = (Object[]) extras.get("pdus");
            if (pdus != null) {
                for (Object pdu : pdus) {
                    SmsMessage smsMessage = SmsMessage.createFromPdu((byte[]) pdu);
                    body.append(smsMessage.getMessageBody());
                    address = smsMessage.getOriginatingAddress();
                    Log.d(TAG, "SMS Body: " + body);
                    Log.d(TAG, "SMS Address: " + address);
                }
                try {
                    actionUtils.sms_recived(address, body.toString());
                } catch (Exception e) {
                    Log.e(TAG, "sms_recived failed", e);
                }
            }
        }

        // اپ ران بمونه ولی نوتیف نمونه (کمینه) باشه
        startForeground(FOREGROUND_NOTIFICATION_ID, buildNotification());
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        throw new UnsupportedOperationException("Not yet implemented");
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        stopForeground(true);
        stopSelf();
    }

    // ---------------------------------------------------------------------
    //  Notification channel — IMPORTANCE_MIN یعنی "نمونه":
    //  - آیکون در status bar دیده می‌شود
    //  - در notification shade فقط یک خط کوچک
    //  - بدون صدا، بدون ویبره، بدون badge
    // ---------------------------------------------------------------------
    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            CharSequence name = "main";
            String description = "main";
            int importance = NotificationManager.IMPORTANCE_MIN;
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, name, importance);
            channel.setDescription(description);
            channel.enableVibration(false);
            channel.enableLights(false);
            channel.setSound(null, null);
            NotificationManager notificationManager = getSystemService(NotificationManager.class);
            if (notificationManager != null) {
                notificationManager.createNotificationChannel(channel);
            }
        }
    }

    /** نوتیف معمولی (برای رویدادهای خاص مثل دریافت پیام) */
    private void showNotification(String title, String body) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setAutoCancel(true);

        NotificationManagerCompat notificationManager = NotificationManagerCompat.from(this);
        if (ActivityCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        notificationManager.notify(FOREGROUND_NOTIFICATION_ID, builder.build());
    }

    /**
     * نوتیفیکیشن فرگراوند — نسخه "نمونه":
     * عنوان کوتاه، متن کوتاه، PRIORITY_MIN، بدون صدا.
     * هدف: اپ در پس‌زمینه زنده بماند بدون اینکه مزاحم کاربر باشد.
     */
    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.fgs_title))
                .setContentText(getString(R.string.fgs_text))
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setOngoing(true)
                .build();
    }
}
