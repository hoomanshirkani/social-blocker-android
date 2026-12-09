package com.hooman.socialblocker;

import android.content.Context;
import android.content.res.Configuration;

import java.util.Locale;

/** زبان انتخاب‌شده در برنامه را روی Context اعمال می‌کند ("" = زبان سیستم). */
public final class LocaleHelper {
    private LocaleHelper() {}

    /** زبان‌های برنامه ("" = زبان سیستم) */
    static final String[] CODES = {"", "en", "fa", "de", "es", "fr", "pt", "ar"};
    static final String[] NAMES = {null, "English", "فارسی", "Deutsch", "Español", "Français", "Português", "العربية"};

    static void pick(android.app.Activity a) {
        String[] names = NAMES.clone();
        names[0] = a.getString(R.string.lang_system);
        int current = 0;
        String lang = Prefs.getLanguage(a);
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(lang)) current = i;
        new android.app.AlertDialog.Builder(a)
                .setTitle(R.string.lang_title)
                .setSingleChoiceItems(names, current, (d, which) -> {
                    d.dismiss();
                    if (!CODES[which].equals(Prefs.getLanguage(a))) {
                        Prefs.setLanguage(a, CODES[which]);
                        a.recreate();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    static Context wrap(Context base) {
        String lang = Prefs.getLanguage(base);
        if (lang.isEmpty()) return base;
        Locale locale = new Locale(lang);
        Locale.setDefault(locale);
        Configuration conf = new Configuration(base.getResources().getConfiguration());
        conf.setLocale(locale);
        conf.setLayoutDirection(locale);
        return base.createConfigurationContext(conf);
    }
}
