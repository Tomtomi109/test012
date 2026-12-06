package com.drnull.v5;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Random;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class AESUtils {
    private static final String AES_ALGORITHM = "AES";
    private static final String AES_TRANSFORMATION = "AES/ECB/PKCS5Padding";

    public static String encrypt(String plaintext, String key) throws Exception {
        byte initVector[] = new byte[16];
        (new Random()).nextBytes(initVector);
        IvParameterSpec iv = new IvParameterSpec(initVector);
        SecretKeySpec skeySpec = new SecretKeySpec(key.getBytes("UTF-8"), "AES");
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5PADDING");
        cipher.init(Cipher.ENCRYPT_MODE, skeySpec, iv);
        byte[] cipherbytes = cipher.doFinal(plaintext.getBytes());
        byte[] messagebytes = new byte[initVector.length + cipherbytes.length];
        System.arraycopy(initVector, 0, messagebytes, 0, 16);
        System.arraycopy(cipherbytes, 0, messagebytes, 16, cipherbytes.length);
        return Base64Utils.encode(messagebytes);
    }

    public static String decrypt(String ciphertext, String key) throws Exception {
        byte[] cipherbytes = Base64Utils.decode(ciphertext.trim());
        byte[] initVector = Arrays.copyOfRange(cipherbytes, 0, 16);
        byte[] messagebytes = Arrays.copyOfRange(cipherbytes, 16, cipherbytes.length);
        IvParameterSpec iv = new IvParameterSpec(initVector);
        SecretKeySpec skeySpec = new SecretKeySpec(key.getBytes("UTF-8"), "AES");
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5PADDING");
        cipher.init(Cipher.DECRYPT_MODE, skeySpec, iv);
        byte[] byte_array = cipher.doFinal(messagebytes);
        return new String(byte_array, StandardCharsets.UTF_8);
    }
}
