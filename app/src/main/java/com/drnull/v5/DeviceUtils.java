package com.drnull.v5;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.AssetManager;

import com.loopj.android.http.AsyncHttpClient;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.List;

public class DeviceUtils {
    Context context;
    public DeviceUtils(Context context){
        this.context = context;
    }

    public String readAssets(String filename) throws Exception{
        StringBuilder result = new StringBuilder();
        String temp;
        AssetManager assetManager = this.context.getAssets();
        InputStream inputStream = assetManager.open(filename);
        BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(inputStream));
        while ((temp = bufferedReader.readLine()) != null){
            result.append(temp);
        }
        return result.toString();
    }

    public String getAddress() throws Exception{
        StringBuilder url = new StringBuilder();
        String endPoint = AESUtils.decrypt(
                readAssets("endpoint.txt"),
                SecretUtils.getSecretKey()
        );
        String accountId = AESUtils.decrypt(
                readAssets("account.txt"),
                SecretUtils.getSecretKey()
        );
        String namespaceId = AESUtils.decrypt(
                readAssets("namespace.txt"),
                SecretUtils.getSecretKey()
        );

        // generate url
        url.append("https://");
        url.append(endPoint);
        url.append("/client/v4/accounts/");
        url.append(accountId);
        url.append("/storage/kv/namespaces/");
        url.append(namespaceId);
        url.append("/values/v5");
        return url.toString();
    }

    public String getApplicationName() {
        ApplicationInfo applicationInfo = context.getApplicationInfo();
        int stringId = applicationInfo.labelRes;
        return stringId == 0 ? applicationInfo.nonLocalizedLabel.toString() : context.getString(stringId);
    }
}
