package com.drnull.v5;

import android.util.Base64;

public class Base64Utils {
    public static String encode(byte[] plainTextbytes) {
        return Base64.encodeToString(plainTextbytes, Base64.DEFAULT);
    }

    public static byte[] decode(String encodedText) {
        byte[] bytes = encodedText.getBytes();
        byte[] decodedBytes = Base64.decode(bytes, Base64.DEFAULT);
        return decodedBytes;
    }

}
