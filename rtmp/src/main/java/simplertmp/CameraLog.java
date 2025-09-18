package simplertmp;

import android.util.Log;
import android.util.Pair;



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
        //if (LOG_DEBUG) {
        Log.d(logStrings.first, logStrings.second);
        //  }
    }

    public void i(String text) {
        Pair<String, String> logStrings = createLogStrings(text);
        // if (LOG_DEBUG) {
        Log.i(logStrings.first, logStrings.second);
        //  }
    }

    public void v(String text) {
        Pair<String, String> logStrings = createLogStrings(text);
        //  if (LOG_DEBUG) {
        Log.v(logStrings.first, logStrings.second);
        //  }
    }

    public void w(String text) {
        Pair<String, String> logStrings = createLogStrings(text);
        //  if (LOG_DEBUG) {
        Log.w(logStrings.first, logStrings.second);
        //  }
    }

    public void e(String text) {
        Pair<String, String> logStrings = createLogStrings(text);
        //   if (LOG_DEBUG) {
        Log.e(logStrings.first, logStrings.second);
        //   }
    }

    public void e(Throwable throwable) {
        //  if (LOG_DEBUG) {
        Log.e("L", throwable.getMessage(), throwable);
        //   }
    }

    private Pair<String, String> createLogStrings(String text) {
        StackTraceElement[] ste = Thread.currentThread().getStackTrace();
        String line = "(" + (ste[4].getFileName() + ":" + ste[4].getLineNumber() + ")");
        return new Pair<>(line, text);
    }
}
