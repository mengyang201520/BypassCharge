package com.bypasscharge.core;

import android.content.Context;
import android.content.SharedPreferences;

/** 配置存储。 */
public final class Prefs {
    private static final String NAME = "bypass_prefs";

    private static final String KEY_AUTO = "auto";
    private static final String KEY_THRESHOLD = "threshold";
    private static final String KEY_OVERLAY = "overlay";
    private static final String KEY_GAMES = "games";
    private static final String KEY_OV_X = "ov_x";
    private static final String KEY_OV_Y = "ov_y";

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean auto(Context c) {
        return sp(c).getBoolean(KEY_AUTO, true);
    }

    public static void setAuto(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_AUTO, v).apply();
    }

    /** 生效电量阈值，默认 60% */
    public static int threshold(Context c) {
        return sp(c).getInt(KEY_THRESHOLD, 60);
    }

    public static void setThreshold(Context c, int v) {
        sp(c).edit().putInt(KEY_THRESHOLD, v).apply();
    }

    public static boolean overlay(Context c) {
        return sp(c).getBoolean(KEY_OVERLAY, true);
    }

    public static void setOverlay(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_OVERLAY, v).apply();
    }

    /** 额外加入"游戏"判定的包名，逗号分隔 */
    public static String games(Context c) {
        return sp(c).getString(KEY_GAMES, "");
    }

    public static void setGames(Context c, String v) {
        sp(c).edit().putString(KEY_GAMES, v == null ? "" : v).apply();
    }

    public static int ovX(Context c) {
        return sp(c).getInt(KEY_OV_X, 24);
    }

    public static int ovY(Context c) {
        return sp(c).getInt(KEY_OV_Y, 320);
    }

    public static void setOvPos(Context c, int x, int y) {
        sp(c).edit().putInt(KEY_OV_X, x).putInt(KEY_OV_Y, y).apply();
    }
}
