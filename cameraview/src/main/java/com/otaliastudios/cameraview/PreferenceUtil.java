package com.otaliastudios.cameraview;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PreferenceUtil {
    public static final String TAG = PreferenceUtil.class.getName();

    private static final String SHARED_PREFERENCE_NAME = PreferenceUtil.class.getSimpleName();
    private static final String SHARED_PREFERENCE_HISTORY = "pref_history";


    private static PreferenceUtil instance;

    public synchronized static PreferenceUtil getInstance() {
        if (instance == null) {
            instance = new PreferenceUtil();
        }
        return instance;
    }

    public void setSharedPref(Context context, String key, String data) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_NAME,
                Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        if (data == null) {
            CameraLog.getInstance().d(": Data is null, cannot save");
            return;
        }

        Pattern pattern = Pattern.compile("true|false", Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(data);
        if (matcher.matches()) {
           // System.out.println("Given string is a boolean type");
            editor.putBoolean(key, Boolean.parseBoolean(data));
        } else {
           // System.out.println("Given string is not a boolean type");
            editor.putString(key, data);
        }

        editor.apply();
    }

    public void setSharedPrefInt(Context context, String key, int data) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_NAME,
                Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.putInt(key, data);
        editor.apply();
    }

    public void setSharedPrefLong(Context context, String key, long data) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_NAME,
                Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.putLong(key, data);
        editor.apply();
    }

    public String getSharedPref(Context context, String key) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_NAME,
                Context.MODE_PRIVATE);
        return prefs.getString(key, null);
    }

   public String getStringSharedPref(Context context, String key) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_NAME,
                Context.MODE_PRIVATE);
        return prefs.getString(key, "");
    }

    public boolean getBooleanSharedPref(Context context, String key) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_NAME,
                Context.MODE_PRIVATE);
        return prefs.getBoolean(key, false);
    }

    public boolean getBooleanSharedPref(Context context, String key,boolean defaultValue) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_NAME,
                Context.MODE_PRIVATE);
        return prefs.getBoolean(key, defaultValue);
    }

    public int getIntSharedPref(Context context, String key) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_NAME,
                Context.MODE_PRIVATE);
        return prefs.getInt(key, -1);
    }

    public long getLongSharedPref(Context context, String key) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_NAME,
                Context.MODE_PRIVATE);
        return prefs.getLong(key, -1);
    }

    public Set<String> getHashSetSharedPref(Context context, String key) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_HISTORY,
                Context.MODE_PRIVATE);
        return prefs.getStringSet(key, new HashSet<String>());
    }

    public void setHashSetSharedPref(Context context, String key, Set<String> data) {
        SharedPreferences prefs = context.getSharedPreferences(SHARED_PREFERENCE_HISTORY,
                Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.remove(key);
        editor.apply();
        editor.putStringSet(key, data);
        editor.apply();
    }



    public void removeFromSharedPreferences(Context mContext, String key) {
        if (mContext != null) {
            SharedPreferences mSharedPreferences = mContext.getSharedPreferences(SHARED_PREFERENCE_NAME, Context.MODE_PRIVATE);
            if (mSharedPreferences != null)
                mSharedPreferences.edit().remove(key).apply();
        }
    }
}
