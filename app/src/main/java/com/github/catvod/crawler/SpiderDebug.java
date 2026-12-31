package com.github.catvod.crawler;

import android.util.Log;

/**
 * CatVod / TVBox 爬虫日志契约。
 */
public class SpiderDebug {

    private static final String TAG = "TVBox-Spider";

    public static void log(String msg) {
        if (msg != null) {
            Log.d(TAG, msg);
        }
    }

    public static void log(Throwable e) {
        if (e != null) {
            Log.w(TAG, e.getMessage() != null ? e.getMessage() : e.toString(), e);
        }
    }
}
