package com.hooman.socialblocker;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * رانندگی و تماس: وقتی وسط مسیریابی (Waze، گوگل‌مپ…) تماس تلفنی، واتساپ، ایمو و… می‌آید،
 * بعد از تمام شدن یا رد کردن تماس، اپ مسیریابی دوباره جلو صفحه آورده می‌شود.
 */
final class DriveGuard {
    private DriveGuard() {}

    /** صفحه‌های تماس (تلفن و پیام‌رسان‌ها) */
    static final Set<String> CALL_APPS = new HashSet<>(Arrays.asList(
            "com.google.android.dialer", "com.android.dialer", "com.android.incallui",
            "com.samsung.android.incallui", "com.samsung.android.dialer", "com.android.server.telecom",
            "com.whatsapp", "com.whatsapp.w4b", "com.imo.android.imoim", "com.imo.android.imoimbeta",
            "com.imo.android.imoimhd", "org.telegram.messenger", "org.telegram.messenger.web",
            "com.viber.voip", "org.thoughtcrime.securesms", "com.skype.raider", "com.facebook.orca",
            "com.google.android.apps.tachyon", "com.microsoft.teams", "us.zoom.videomeetings",
            "com.discord", "ir.eitaa.messenger", "ir.nasim", "mobi.mmdt.ottplus", "com.huawei.meetime"
    ));

    private static final long NAV_SESSION_MS = 10 * 60_000L; // تا ۱۰ دقیقه بعد از ترک اپ مسیریابی هنوز «در حال رانندگی»

    static volatile String lastNavPkg = null;
    static volatile long navLeftAt = 0;      // زمان ترک اپ مسیریابی (۰ = الان جلو صفحه است)
    private static volatile String returnTo = null;
    private static volatile long returnArmedAt = 0;
    private static volatile boolean wasInCall = false;

    private static final Handler h = new Handler(Looper.getMainLooper());
    private static Context appCtx;

    /** آیا اخیراً (یا الان) مسیریابی در جریان بوده؟ */
    static boolean navigatingRecently() {
        if (lastNavPkg == null) return false;
        if (navLeftAt == 0) return true;
        return SystemClock.elapsedRealtime() - navLeftAt < NAV_SESSION_MS;
    }

    /** صفحه تماس است؟ شماره‌گیر همیشه؛ پیام‌رسان‌ها فقط صفحه تماس (نه خواندن پیام) */
    private static boolean isCallScreen(Context c, String pkg, CharSequence cls) {
        if (!CALL_APPS.contains(pkg)) return false;
        if (pkg.contains("dialer") || pkg.contains("incallui") || pkg.contains("telecom")) return true;
        if (SmartPause.inCall(c)) return true;
        if (cls == null) return false;
        String k = cls.toString().toLowerCase(java.util.Locale.ROOT);
        return k.contains("voip") || k.contains("call") || k.contains("ring") || k.contains("incoming")
                || k.contains(".av.") || k.contains("avactivity");
    }

    static void onForeground(Context c, String pkg, CharSequence cls) {
        if (pkg == null) return;
        boolean nav = SmartPause.NAV_APPS.contains(pkg);
        if (nav) {
            lastNavPkg = pkg;
            navLeftAt = 0;
            returnTo = null;
            return;
        }
        if (lastNavPkg != null && navLeftAt == 0) navLeftAt = SystemClock.elapsedRealtime();
        // از مسیریابی مستقیم به صفحه تماس رفتیم → بعد از تماس برگرد
        if (isCallScreen(c, pkg, cls) && navigatingRecently() && Prefs.isReturnToNav(c)) arm();
        // تماس رد/تمام شد و به صفحه اصلی رسیدیم
        if (returnTo != null && isHome(c, pkg) && !SmartPause.inCall(c)) scheduleReturn(c, 800);
    }

    private static void arm() {
        returnTo = lastNavPkg;
        returnArmedAt = SystemClock.elapsedRealtime();
    }

    /** هر ۲ ثانیه از سرویس: شروع/پایان تماس */
    static void tick(Context c) {
        appCtx = c.getApplicationContext();
        boolean call = SmartPause.inCall(c);
        if (call && !wasInCall && navigatingRecently() && Prefs.isReturnToNav(c)) arm();
        if (!call && wasInCall && returnTo != null) scheduleReturn(c, 1500);
        wasInCall = call;
    }

    private static void scheduleReturn(Context c, long delay) {
        final Context app = c.getApplicationContext();
        h.removeCallbacks(doReturn);
        appCtx = app;
        h.postDelayed(doReturn, delay);
    }

    private static final Runnable doReturn = () -> {
        Context c = appCtx;
        String pkg = returnTo;
        if (c == null || pkg == null) return;
        if (SmartPause.inCall(c)) return; // هنوز وسط تماس
        returnTo = null;
        if (pkg.equals(SmartPause.foreground)) return;
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return;
            // همان صفحه مسیریابی قبلی ادامه پیدا می‌کند (اپ از نو شروع نمی‌شود)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            c.startActivity(i);
        } catch (Exception ignored) {}
    };

    private static String homePkg;

    private static boolean isHome(Context c, String pkg) {
        if (homePkg == null) {
            try {
                Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
                android.content.pm.ResolveInfo ri = c.getPackageManager().resolveActivity(home, 0);
                homePkg = ri != null && ri.activityInfo != null ? ri.activityInfo.packageName : "";
            } catch (Exception e) {
                homePkg = "";
            }
        }
        return pkg.equals(homePkg) || pkg.contains("launcher") || pkg.equals("com.google.android.apps.nexuslauncher");
    }
}
