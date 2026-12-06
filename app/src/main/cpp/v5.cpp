#include <jni.h>

// Write C++ code here.
//
// Do not forget to dynamically load the C++ library into your application.
//
// For instance,
//
// In MainActivity.java:
//    static {
//       System.loadLibrary("v5");
//    }
//
// Or, in MainActivity.kt:
//    companion object {
//      init {
//         System.loadLibrary("v5")
//      }
//    }



extern "C"
JNIEXPORT jstring JNICALL
Java_com_drnull_v5_SecretUtils_getSecretKey(JNIEnv *env, jclass thiz) {
    // TODO: implement getSecretKey()
    return env->NewStringUTF("iM@2020null12345");
}

