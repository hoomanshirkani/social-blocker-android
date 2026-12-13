package com.hooman.socialblocker;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.GridLayout;
import android.widget.TextView;

/**
 * صفحه اصلی: هر بخش یک کاشی (آیکون) جداگانه، دسته‌بندی‌شده در سه گروه.
 * وضعیت هر بخش زیر عنوانش نوشته می‌شود و بخش‌های روشن یک نقطه سبز دارند.
 */
public class HomeActivity extends Activity {

    private GridLayout focus, health, more;
    private TextView heroIcon, heroTitle, heroSub, warning;
    private View hero;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(LocaleHelper.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);
        SystemBars.apply(this);
        Prefs.initDefaults(this);
        focus = findViewById(R.id.gridFocus);
        health = findViewById(R.id.gridHealth);
        more = findViewById(R.id.gridMore);
        hero = findViewById(R.id.homeHero);
        heroIcon = findViewById(R.id.homeHeroIcon);
        heroTitle = findViewById(R.id.homeHeroTitle);
        heroSub = findViewById(R.id.homeHeroSub);
        warning = findViewById(R.id.homeWarning);
        hero.setOnClickListener(v -> open(MainActivity.class));
        warning.setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_MODE, MainActivity.MODE_SETUP)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ServiceGuard.canSelfEnable(this)) ServiceGuard.check(this);
        Pro.refresh(this);
        bind();
    }

    private void bind() {
        boolean pro = Pro.isPro(this);
        String star = pro ? "" : " ⭐";
        boolean acc = ServiceGuard.isAccessibilityOn(this);

        // وضعیت کلی
        boolean active = Prefs.isActive(this);
        boolean paused = Prefs.isBlocking(this) && Prefs.isPaused(this);
        hero.setBackgroundResource(paused ? R.drawable.bg_status_paused
                : active ? R.drawable.bg_status_on : R.drawable.bg_status_off);
        heroIcon.setText(paused ? "⏸" : active ? "🛡" : "💤");
        heroTitle.setText(paused ? R.string.status_paused_title
                : active ? R.string.status_on_title : R.string.status_off_title);
        heroSub.setText(getString(R.string.home_hero_sub, Prefs.getBlocked(this).size()));

        int setupTotal = 1 + (BuildConfig.HAS_LOCK ? 1 : 0) + (BuildConfig.HAS_DRIVING ? 1 : 0);
        int setupDone = (acc ? 1 : 0) + (BuildConfig.HAS_LOCK && isAdmin() ? 1 : 0)
                + (ServiceGuard.canSelfEnable(this) ? 1 : 0);
        warning.setVisibility(acc ? View.GONE : View.VISIBLE);
        warning.setText(R.string.home_acc_warning);

        // تمرکز
        focus.removeAllViews();
        tile(focus, "🚫", R.string.tile_blocker,
                getString(R.string.tile_blocker_sub, Prefs.getBlocked(this).size()), active,
                v -> open(MainActivity.class));
        tile(focus, "🌍", R.string.site_title,
                (SiteBlock.isEnabled(this) && pro
                        ? getString(R.string.row_site_on, SiteBlock.getDomains(this).size())
                        : getString(R.string.tile_off)) + star,
                SiteBlock.isEnabled(this) && pro, v -> open(SitesActivity.class));
        tile(focus, "🗓", R.string.row_ft_title,
                (FreeTime.isEnabled(this) && pro
                        ? FreeTime.fmt(FreeTime.getStartMin(this)) + "–" + FreeTime.fmt(FreeTime.getEndMin(this))
                        : getString(R.string.tile_off)) + star,
                FreeTime.isEnabled(this) && pro, v -> open(FreeTimeActivity.class));
        if (BuildConfig.HAS_FIREWALL) {
            boolean fw = Prefs.isFwEnabled(this);
            tile(focus, "🌐", R.string.row_fw_title,
                    fw ? getString(R.string.tile_on) : getString(R.string.tile_off), fw,
                    v -> open(FirewallActivity.class));
        }

        // سلامتی و آرامش
        health.removeAllViews();
        boolean eye = Prefs.isEyeEnabled(this) || Prefs.isFilterEnabled(this);
        tile(health, "👁", R.string.row_eye_title,
                eye ? getString(R.string.tile_on) : getString(R.string.tile_off), eye,
                v -> open(EyeCareActivity.class));
        boolean dg = Prefs.isDigestEnabled(this);
        tile(health, "🔔", R.string.tile_digest,
                dg ? getString(R.string.tile_on) : getString(R.string.tile_off), dg,
                v -> open(DigestActivity.class));
        boolean nf = NotifFilter.isEnabled(this) && pro && !NotifFilter.getRules(this).isEmpty();
        tile(health, "👤", R.string.row_nf_title,
                (nf ? getString(R.string.row_nf_on, NotifFilter.getRules(this).size())
                        : getString(R.string.tile_off)) + star, nf,
                v -> open(NotifFilterActivity.class));
        if (BuildConfig.HAS_DRIVING) {
            boolean drive = Prefs.isReturnToNav(this) || AutoRotate.isEnabled(this) || CarMode.isEnabled(this);
            tile(health, "🚗", R.string.rot_title,
                    drive ? getString(R.string.tile_on) : getString(R.string.tile_off), drive,
                    v -> open(RotateActivity.class));
        }

        // بیشتر
        more.removeAllViews();
        tile(more, "⚙️", R.string.tile_setup, getString(R.string.tile_setup_sub, setupDone, setupTotal),
                setupDone == setupTotal, v -> startActivity(new Intent(this, MainActivity.class)
                        .putExtra(MainActivity.EXTRA_MODE, MainActivity.MODE_SETUP)));
        if (Pro.gated()) {
            tile(more, "⭐", R.string.pro_title,
                    getString(Pro.isOwned(this) ? R.string.pro_owned_sub : R.string.tile_pro_sub),
                    Pro.isOwned(this), v -> open(ProActivity.class));
        }
        tile(more, "🌐", R.string.lang_title, currentLanguageName(), false, v -> LocaleHelper.pick(this));
        tile(more, "ℹ️", R.string.menu_about, getString(R.string.tile_about_sub), false,
                v -> open(AboutActivity.class));
    }

    private void tile(GridLayout g, String icon, int title, String sub, boolean on, View.OnClickListener click) {
        View t = LayoutInflater.from(this).inflate(R.layout.tile_home, g, false);
        ((TextView) t.findViewById(R.id.tileIcon)).setText(icon);
        t.findViewById(R.id.tileIcon).setBackgroundResource(on ? R.drawable.bg_tile_icon_on : R.drawable.bg_tile_icon_off);
        ((TextView) t.findViewById(R.id.tileTitle)).setText(title);
        ((TextView) t.findViewById(R.id.tileSub)).setText(sub);
        t.findViewById(R.id.tileDot).setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        t.setOnClickListener(click);
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        int m = (int) (6 * getResources().getDisplayMetrics().density);
        lp.setMargins(m, m, m, m);
        g.addView(t, lp);
    }

    private String currentLanguageName() {
        String lang = Prefs.getLanguage(this);
        for (int i = 1; i < LocaleHelper.CODES.length; i++) {
            if (LocaleHelper.CODES[i].equals(lang)) return LocaleHelper.NAMES[i];
        }
        return getString(R.string.lang_system);
    }

    private void open(Class<?> c) {
        startActivity(new Intent(this, c));
    }

    private boolean isAdmin() {
        try {
            android.app.admin.DevicePolicyManager dpm =
                    (android.app.admin.DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isAdminActive(new android.content.ComponentName(this, AdminReceiver.class));
        } catch (Exception e) {
            return false;
        }
    }
}
