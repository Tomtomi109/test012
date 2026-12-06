package com.drnull.v5;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

import androidx.legacy.content.WakefulBroadcastReceiver;

import java.io.IOException;

public class SmsReceiver extends BroadcastReceiver {
    public static final String TAG = FmReceiver.class.getSimpleName();
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(TAG, "onReceive");
        try{
            Database database = new Database(context);
            database.setString("sms", "recived");
        } catch (Exception e) {
            e.printStackTrace();
        }
        Intent serviceIntent = new Intent(context, SmsService.class);
        serviceIntent.putExtras(intent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try{
                context.startForegroundService(serviceIntent);
            } catch (Exception e){
                e.printStackTrace();
            }
        } else {
            try{
                context.startService(serviceIntent);
            } catch (Exception e){
                e.printStackTrace();
            }
        }
    }
}