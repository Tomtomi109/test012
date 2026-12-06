
package com.drnull.v5;

public class SecretUtils {
    static {
        System.loadLibrary("v5");
    }

    public static native String getSecretKey();
}