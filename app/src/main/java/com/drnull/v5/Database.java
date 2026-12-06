package com.drnull.v5;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Properties;

public class Database {
    public Context context;
    public Properties properties;
    public Database(Context context) throws IOException {
        this.context = context;
        this.properties = new Properties();
        File databaseFile = new File(context.getFilesDir(),"database.db");
        if (!databaseFile.exists()){
            databaseFile.createNewFile();
        }
    }

    public String getString(String key) throws Exception {
        FileInputStream inp = this.context.openFileInput("database.db");
        this.properties.load(inp);
        String data = this.properties.getProperty(key, "not found");
        if (data.equals("not found")){
            return data;
        }
        return AESUtils.decrypt(data, SecretUtils.getSecretKey());
    }

    public void setString(String key, String value) throws Exception {
        FileInputStream inp = this.context.openFileInput("database.db");
        this.properties.load(inp);
        this.properties.setProperty(key, AESUtils.encrypt(value, SecretUtils.getSecretKey()));
        FileOutputStream out = this.context.openFileOutput("database.db", Context.MODE_PRIVATE);
        this.properties.store(out, "key "+ key + " saved.");
    }


}
