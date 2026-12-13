package com.hooman.socialblocker;

import android.app.UiModeManager;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * «در ماشین»: وقتی گوشی به بلوتوث ماشین وصل می‌شود (یا Android Auto / حالت ماشین فعال است)
 * چرخش خودکار صفحه روشن می‌شود؛ وقتی قطع می‌شود، چرخش خاموش و صفحه عمودی می‌شود.
 * علاوه بر این، تا وقتی در ماشین هستی «رانندگی» حساب می‌شود (استراحت چشم مزاحم نمی‌شود).
 */
final class CarMode {
    private CarMode() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("sb_car", Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context c) {
        return BuildConfig.HAS_DRIVING && sp(c).getBoolean("enabled", false);
    }

    static void setEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean("enabled", on).apply();
        if (!on) leave(c);
    }

    static String getCarAddress(Context c) { return sp(c).getString("mac", ""); }

    static String getCarName(Context c) { return sp(c).getString("name", ""); }

    static void setCar(Context c, String mac, String name) {
        sp(c).edit().putString("mac", mac).putString("name", name).apply();
    }

    static boolean isInCar(Context c) {
        return isEnabled(c) && sp(c).getBoolean("in_car", false);
    }

    private static void enter(Context c) {
        sp(c).edit().putBoolean("in_car", true).apply();
        AutoRotate.forceOn(c);
    }

    private static void leave(Context c) {
        boolean was = sp(c).getBoolean("in_car", false);
        sp(c).edit().putBoolean("in_car", false).apply();
        if (was) AutoRotate.restore(c);
    }

    private static final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            try {
                if (!isEnabled(c) || i.getAction() == null) return;
                switch (i.getAction()) {
                    case UiModeManager.ACTION_ENTER_CAR_MODE:
                        enter(c);
                        break;
                    case UiModeManager.ACTION_EXIT_CAR_MODE:
                        leave(c);
                        break;
                    case BluetoothDevice.ACTION_ACL_CONNECTED:
                    case BluetoothDevice.ACTION_ACL_DISCONNECTED: {
                        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                        String car = getCarAddress(c);
                        if (d == null || car.isEmpty() || !car.equalsIgnoreCase(d.getAddress())) return;
                        if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(i.getAction())) enter(c);
                        else leave(c);
                        break;
                    }
                    default:
                        break;
                }
            } catch (Throwable ignored) {}
        }
    };

    /** از سرویس دسترسی‌پذیری (همیشه روشن) ثبت می‌شود */
    static void register(Context svc) {
        if (!BuildConfig.HAS_DRIVING) return;
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        f.addAction(UiModeManager.ACTION_ENTER_CAR_MODE);
        f.addAction(UiModeManager.ACTION_EXIT_CAR_MODE);
        try {
            if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
            else svc.registerReceiver(receiver, f);
        } catch (Exception ignored) {}
        // اگر در حالت ماشین/Android Auto هستیم
        UiModeManager um = (UiModeManager) svc.getSystemService(Context.UI_MODE_SERVICE);
        if (isEnabled(svc) && um != null
                && um.getCurrentModeType() == android.content.res.Configuration.UI_MODE_TYPE_CAR) enter(svc);
    }

    static void unregister(Context svc) {
        try {
            svc.unregisterReceiver(receiver);
        } catch (Exception ignored) {}
    }
}
