package com.hooman.socialblocker;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * با AccessibilityService می‌فهمیم کدام اپ جلوی صفحه است.
 * - اپ مسدود + بدون سهمیه روزانه → فوراً بسته می‌شود.
 * - اپ مسدود + سهمیه روزانه → تا تمام شدن سهمیه باز است؛ زمان فقط وقتی
 *   اپ روی صفحه است و صفحه روشن است شمرده می‌شود.
 * - صفحه‌های Settings / نصب‌کننده که نام این برنامه را نشان دهند → بسته می‌شوند.
 */
public class BlockerService extends AccessibilityService {

    static final int REASON_BLOCKED = 0;
    static final int REASON_SETTINGS = 1;
    static final int REASON_LIMIT = 2;
    static final int REASON_UNINSTALL = 3;
    static final int REASON_SITE = 4;

    private static final Set<String> GUARDED = new HashSet<>(Arrays.asList(
            "com.android.settings",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.samsung.android.packageinstaller",
            "com.samsung.accessibility",
            "com.miui.securitycenter",
            "com.coloros.safecenter",
            "com.huawei.systemmanager"
    ));

    /** این‌ها پنجره‌ی «اپ» نیستند (نوار اعلان، کیبورد)؛ جلسه را قطع نمی‌کنند. */
    private final Set<String> ignored = new HashSet<>(Arrays.asList("com.android.systemui"));

    /** نمونه در حال اجرا (برای اطلاع‌رسانی تغییر تنظیمات مراقبت از چشم) */
    static volatile BlockerService instance = null;
    private EyeCare eyeCare;

    /** از صفحه تنظیمات چشم صدا زده می‌شود. */
    static void eyeSettingsChanged() {
        BlockerService s = instance;
        if (s != null && s.eyeCare != null) s.eyeCare.settingsChanged();
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastGuardCheck = 0;
    /** آخرین صفحه‌ی نصب‌کننده (Install… یا Uninstall…) برای تشخیص آپدیت از حذف */
    private String installerScreen = null;
    private long lastBlock = 0;
    private long lastSiteCheck = 0;
    private String lastFwToastPkg = null;
    private long lastFwToast = 0;

    // جلسه استفاده فعلی از یک اپ مسدود (در حالت سهمیه)
    private String sessionPkg = null;
    private long sessionStart = 0;
    private final Runnable limitCheck = this::onLimitTimer;

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                endSession();
                if (eyeCare != null) eyeCare.onScreenOff();
                PasswordDialog.lock(); // با خاموش شدن صفحه، باز بودن قفل تمام می‌شود
            } else {
                if (eyeCare != null) eyeCare.onScreenOn();
                // باز شدن قفل: اپ جلوی صفحه را دوباره بررسی کن
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null && root.getPackageName() != null) {
                    handle(root.getPackageName().toString(), true);
                }
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            connect();
        } catch (Throwable t) {
            android.util.Log.e("SocialBlocker", "service connect failed", t);
        }
        ServiceGuard.cancelWarning(this);
    }

    private final android.os.Handler driveHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable driveTick = new Runnable() {
        @Override
        public void run() {
            try {
                DriveGuard.tick(BlockerService.this);
            } catch (Throwable ignored) {}
            driveHandler.postDelayed(this, 2000);
        }
    };

    private void connect() {
        driveHandler.removeCallbacks(driveTick);
        driveHandler.postDelayed(driveTick, 2000);
        CarMode.register(this);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            for (InputMethodInfo info : imm.getEnabledInputMethodList()) ignored.add(info.getPackageName());
        }
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(screenReceiver, f);

        instance = this;
        eyeCare = new EyeCare(this);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm == null || pm.isInteractive()) eyeCare.onScreenOn();
        eyeCare.updateFilter();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // هر خطای غیرمنتظره گرفته می‌شود: کرش سرویس باعث می‌شود اندروید آن را خاموش کند
        try {
            onEvent(event);
        } catch (Throwable t) {
            android.util.Log.e("SocialBlocker", "accessibility event failed", t);
        }
    }

    private void onEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        boolean windowChanged = event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        String pkg = event.getPackageName().toString();
        if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            SmartPause.onTyping(); // فقط زمان؛ متن خوانده نمی‌شود
            return;
        }
        if (windowChanged && !ignored.contains(pkg)) {
            SmartPause.onForeground(pkg);
            DriveGuard.onForeground(this, pkg, event.getClassName());
            AutoRotate.onForeground(this, pkg);
            FirewallVpnService.foregroundChanged(pkg);
        }
        if (EyeCare.isBreakLocked()) {
            enforceBreak(pkg, event.getClassName(), windowChanged);
            return;
        }
        if (windowChanged && !ignored.contains(pkg)) {
            CharSequence cls = event.getClassName();
            if (!isInstaller(pkg)) {
                installerScreen = null; // از نصب‌کننده خارج شدیم
            } else if (cls != null && cls.toString().contains("Install")) {
                installerScreen = cls.toString(); // دیالوگ‌های عمومی (AlertDialog) مقدار قبلی را نگه می‌دارند
            }
        }
        handle(pkg, windowChanged);
    }

    private void handle(String pkg, boolean windowChanged) {
        if (ignored.contains(pkg)) return;

        if (pkg.equals(getPackageName())) {
            if (windowChanged) endSession();
            return;
        }
        if (!Prefs.isActive(this)) { // خاموش یا متوقف موقت: چیزی شمرده نمی‌شود
            endSession();
            return;
        }

        // ۰) «زمان آزاد» روزهای هفته (Pro): همه چیز آزاد، زمانی هم شمرده نمی‌شود
        if (FreeTime.isNow(this)) {
            endSession();
            return;
        }

        // ۱) اپ مسدود
        if (Prefs.isBlocked(this, pkg)) {
            long allowance = Prefs.getAllowanceMs(this);
            if (allowance <= 0) {
                endSession();
                block(pkg, REASON_BLOCKED);
                return;
            }
            long remaining = allowance - usedNow();
            if (remaining <= 0) {
                endSession();
                block(pkg, REASON_LIMIT);
                return;
            }
            if (!pkg.equals(sessionPkg)) {
                endSession();
                startSession(pkg, remaining);
                Context lc = LocaleHelper.wrap(this);
                Toast.makeText(this, lc.getString(R.string.limit_toast, MainActivity.fmt(remaining)),
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }

        // ۲) اپ دیگری جلوی صفحه آمد → جلسه تمام
        if (windowChanged) {
            endSession();
            if (!isGuarded(pkg)) maybeFirewallNotice(pkg);
        }

        // ۲.۵) سایت مسدود در مرورگر (Pro)
        if (SiteBlock.isBrowser(pkg) && SiteBlock.isEnabled(this) && Pro.isPro(this)) {
            long now = SystemClock.uptimeMillis();
            if (windowChanged || now - lastSiteCheck > 300) {
                lastSiteCheck = now;
                String host = SiteBlock.readHost(getRootInActiveWindow(), pkg);
                if (host != null && SiteBlock.isBlockedHost(this, host)) {
                    performGlobalAction(GLOBAL_ACTION_BACK); // از صفحه سایت خارج شو
                    block(pkg, REASON_SITE, host);
                }
            }
            return;
        }

        // ۳) محافظت از تنظیمات
        if (Prefs.isProtect(this) && isGuarded(pkg)) {
            // نصب/آپدیت آزاد است؛ فقط صفحه‌ی حذف (Uninstall…) بسته می‌شود
            if (isInstaller(pkg) && isInstallNotUninstall(installerScreen)) return;
            long now = SystemClock.uptimeMillis();
            if (!windowChanged && now - lastGuardCheck < 400) return; // throttle
            lastGuardCheck = now;
            if (screenMentionsThisApp()) block(pkg, isInstaller(pkg) ? REASON_UNINSTALL : REASON_SETTINGS);
        }
    }

    // ------------------------------------------------------------------ strict eye break

    private long lastBreakBounce = 0;

    /** در استراحت سخت‌گیرانه هر صفحه دیگری (Home، اپ‌ها، تنظیمات، Recents) به صفحه استراحت برمی‌گردد. */
    private void enforceBreak(String pkg, CharSequence cls, boolean windowChanged) {
        if (!windowChanged) return;
        if (inCall()) return; // تماس تلفنی همیشه آزاد است
        // مسیریابی / ماشین: استراحت همان لحظه تمام می‌شود (ایمنی رانندگی)
        if (Prefs.isEyeSmart(this) && (SmartPause.NAV_APPS.contains(pkg) || SmartPause.driving(this))) {
            EyeCare.unlockBreak();
            return;
        }
        if (pkg.equals(getPackageName()) && cls != null && cls.toString().endsWith("BreakActivity")) return;
        if (pkg.equals("com.android.systemui")) { // نوار اعلان / Recents
            performGlobalAction(GLOBAL_ACTION_BACK);
            return;
        }
        if (ignored.contains(pkg)) return; // کیبورد
        long now = SystemClock.uptimeMillis();
        if (now - lastBreakBounce < 400) return;
        lastBreakBounce = now;
        Intent i = new Intent(this, BreakActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra(BreakActivity.EXTRA_RESUME, true);
        i.putExtra(BreakActivity.EXTRA_SECONDS, EyeCare.lockRemainingSec());
        i.putExtra(BreakActivity.EXTRA_STRICT, true);
        try {
            startActivity(i);
        } catch (Exception e) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }
    }

    private boolean inCall() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return false;
        int m = am.getMode();
        return m == AudioManager.MODE_RINGTONE || m == AudioManager.MODE_IN_CALL
                || m == AudioManager.MODE_IN_COMMUNICATION;
    }

    // ------------------------------------------------------------------ usage sessions

    private long usedNow() {
        long live = sessionPkg != null ? SystemClock.elapsedRealtime() - sessionStart : 0;
        return Prefs.getUsedToday(this) + live;
    }

    private void startSession(String pkg, long remaining) {
        sessionPkg = pkg;
        sessionStart = SystemClock.elapsedRealtime();
        handler.removeCallbacks(limitCheck);
        handler.postDelayed(limitCheck, Math.max(1000, remaining));
    }

    private void endSession() {
        handler.removeCallbacks(limitCheck);
        if (sessionPkg == null) return;
        Prefs.addUsage(this, SystemClock.elapsedRealtime() - sessionStart);
        sessionPkg = null;
    }

    /** وقتی سهمیه در حین استفاده تمام شود. */
    private void onLimitTimer() {
        String pkg = sessionPkg;
        if (pkg == null) return;
        endSession();
        long remaining = Prefs.getAllowanceMs(this) - Prefs.getUsedToday(this);
        if (!Prefs.isActive(this)) return;
        if (remaining <= 0) block(pkg, REASON_LIMIT);
        else startSession(pkg, remaining); // سهمیه در این فاصله تغییر کرده
    }

    // ------------------------------------------------------------------ helpers

    /** وقتی اینترنت یک اپ با فایروال قطع است، یک پیام کوتاه نشان بده (حداکثر هر ۱۵ ثانیه). */
    private void maybeFirewallNotice(String pkg) {
        if (!Prefs.isFwEnabled(this) || !FirewallVpnService.running) return;
        // این اپ‌ها با باز شدن اینترنت می‌گیرند؛ پیام «قطع است» گمراه‌کننده است
        int rule = Prefs.getFwRule(this, pkg);
        if (rule == Prefs.FW_IN_USE || (rule == Prefs.FW_FREE && FirewallVpnService.inUseAllActive)) return;
        if (rule == Prefs.FW_PERIODIC && FirewallVpnService.periodicInUse) return;
        if (pkg.equals(lastFwToastPkg) && SystemClock.uptimeMillis() - lastFwToast < 15_000) return;
        Context lc = LocaleHelper.wrap(this);
        String msg = null;
        if (FirewallVpnService.allBlocked && !FirewallVpnService.inUseAllActive
                && FirewallVpnService.isAppBlockedNow(pkg)) {
            msg = lc.getString(R.string.fw_toast_sched,
                    MainActivity.fmt(FirewallVpnService.nextChangeAt - System.currentTimeMillis()));
        } else if (FirewallVpnService.isAppBlockedNow(pkg)) {
            String name = pkg;
            try {
                name = getPackageManager().getApplicationLabel(
                        getPackageManager().getApplicationInfo(pkg, 0)).toString();
            } catch (Exception ignoredEx) {}
            msg = lc.getString(R.string.fw_toast_app, name);
        }
        if (msg == null) return;
        lastFwToastPkg = pkg;
        lastFwToast = SystemClock.uptimeMillis();
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private static boolean isInstaller(String pkg) {
        return pkg.contains("packageinstaller");
    }

    private static boolean isInstallNotUninstall(String cls) {
        return cls != null && !cls.contains("Uninstall") && cls.contains("Install");
    }

    private static boolean isGuarded(String pkg) {
        return GUARDED.contains(pkg) || pkg.contains("settings") || pkg.contains("packageinstaller");
    }

    private boolean screenMentionsThisApp() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        List<AccessibilityNodeInfo> hits =
                root.findAccessibilityNodeInfosByText(getString(R.string.app_name));
        return hits != null && !hits.isEmpty();
    }

    private void block(String pkg, int reason) {
        block(pkg, reason, null);
    }

    private void block(String pkg, int reason, String host) {
        // صفحه توضیح مستقیم روی همان صفحه باز می‌شود (بدون پریدن ناگهانی به Home)
        long now = SystemClock.uptimeMillis();
        if (now - lastBlock < 800) return; // صفحه را پشت‌سرهم باز نکن
        lastBlock = now;

        Intent i = new Intent(this, BlockedActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        i.putExtra(BlockedActivity.EXTRA_PKG, pkg);
        i.putExtra(BlockedActivity.EXTRA_REASON, reason);
        if (host != null) i.putExtra(BlockedActivity.EXTRA_HOST, host);
        try {
            startActivity(i);
        } catch (Exception ignoredEx) {
            // اگر سیستم اجازه نداد، حداقل به Home برگرد
            performGlobalAction(GLOBAL_ACTION_HOME);
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        driveHandler.removeCallbacks(driveTick);
        CarMode.unregister(this);
        if (eyeCare != null) eyeCare.destroy();
        eyeCare = null;
        instance = null;
        endSession();
        try { unregisterReceiver(screenReceiver); } catch (Exception ignoredEx) {}
        super.onDestroy();
    }
}
