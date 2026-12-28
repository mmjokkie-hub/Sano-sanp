package com.xyron.game.main;

import android.app.Activity;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.ViewGroup;
import com.xyron.game.BuildConfig;
import java.lang.reflect.Method;

final class SampCefBridge {
    private static volatile Class<?> sSampCefClass;
    private static volatile boolean sLookupAttempted;

    private SampCefBridge() {
    }

    private static Class<?> resolve() {
        if (!BuildConfig.ENABLE_SAMP_CEF) {
            return null;
        }
        if (sSampCefClass != null) {
            return sSampCefClass;
        }
        if (sLookupAttempted) {
            return null;
        }
        sLookupAttempted = true;
        try {
            sSampCefClass = Class.forName("com.sampcef.SampCef");
        } catch (Throwable ignored) {
            sSampCefClass = null;
        }
        return sSampCefClass;
    }

    static void attach(Activity activity, ViewGroup container) {
        Class<?> cls = resolve();
        if (cls == null) {
            return;
        }
        try {
            Method m = cls.getMethod("attach", Activity.class, ViewGroup.class);
            m.invoke(null, activity, container);
        } catch (Throwable ignored) {
        }
    }

    static void onResume() {
        Class<?> cls = resolve();
        if (cls == null) {
            return;
        }
        try {
            cls.getMethod("onResume").invoke(null);
        } catch (Throwable ignored) {
        }
    }

    static void onPause() {
        Class<?> cls = resolve();
        if (cls == null) {
            return;
        }
        try {
            cls.getMethod("onPause").invoke(null);
        } catch (Throwable ignored) {
        }
    }

    static void detach() {
        Class<?> cls = resolve();
        if (cls == null) {
            return;
        }
        try {
            cls.getMethod("detach").invoke(null);
        } catch (Throwable ignored) {
        }
    }

    static boolean dispatchKeyEvent(KeyEvent event) {
        Class<?> cls = resolve();
        if (cls == null) {
            return false;
        }
        try {
            Object res = cls.getMethod("dispatchKeyEvent", KeyEvent.class).invoke(null, event);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean onBackPressed() {
        Class<?> cls = resolve();
        if (cls == null) {
            return false;
        }
        try {
            Object res = cls.getMethod("onBackPressed").invoke(null);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        Class<?> cls = resolve();
        if (cls == null) {
            return false;
        }
        try {
            Object res = cls.getMethod("onActivityResult", int.class, int.class, Intent.class)
                .invoke(null, requestCode, resultCode, data);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
