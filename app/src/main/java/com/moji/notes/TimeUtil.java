package com.moji.notes;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 时间格式化 */
public class TimeUtil {
    public static String fmt(long ts) {
        if (ts <= 0) { return ""; }
        long now = System.currentTimeMillis();
        long diff = now - ts;
        if (diff < 60 * 1000L) { return "刚刚"; }
        if (diff < 60 * 60 * 1000L) { return (diff / (60 * 1000L)) + " 分钟前"; }
        if (diff < 24 * 60 * 60 * 1000L) { return (diff / (60 * 60 * 1000L)) + " 小时前"; }
        Date d = new Date(ts);
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        return f.format(d);
    }

    public static String fmtFull(long ts) {
        if (ts <= 0) { return ""; }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(ts));
    }

    public static String nowFull() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date());
    }
}
