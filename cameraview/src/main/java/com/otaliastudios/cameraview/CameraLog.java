package com.otaliastudios.cameraview;

import android.util.Log;

import androidx.core.util.Pair;

public class CameraLog {

    private static CameraLog INSTANCE = null;

    private CameraLog() {
    }

    public static CameraLog getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new CameraLog();
        }
        return INSTANCE;
    }

    public void d(String text) {
        Pair<String, String> logStrings = createLogStrings(text);
        // if (BuildConfig.DEBUG) {
        Log.d(logStrings.first, logStrings.second);
        // }
    }

    public void i(String text) {
        Pair<String, String> logStrings = createLogStrings(text);
        //  if (BuildConfig.DEBUG) {
        Log.i(logStrings.first, logStrings.second);
        //   }
    }

    public void v(String text) {
        Pair<String, String> logStrings = createLogStrings(text);
        //    if (BuildConfig.DEBUG) {
        Log.v(logStrings.first, logStrings.second);
        //     }
    }

    public void w(String text) {
        Pair<String, String> logStrings = createLogStrings(text);
        //    if (BuildConfig.DEBUG) {
        Log.w(logStrings.first, logStrings.second);
        //    }
    }

    public void e(String text) {
        Pair<String, String> logStrings = createLogStrings(text);
        //   if (BuildConfig.DEBUG) {
        Log.e(logStrings.first, logStrings.second);
        //   }
    }

    public void e(String TAG, String text) {
        //  if (BuildConfig.DEBUG) {
        Log.e(TAG, text);
        //  }
    }

    public void e(Throwable throwable) {

    }

    private Pair<String, String> createLogStrings(String text) {
        StackTraceElement[] ste = Thread.currentThread().getStackTrace();
        String line = "(" + (ste[4].getFileName() + ":" + ste[4].getLineNumber() + ")");
        return new Pair(line, text);
    }
}
