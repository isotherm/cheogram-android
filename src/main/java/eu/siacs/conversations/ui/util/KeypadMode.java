package eu.siacs.conversations.ui.util;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.view.KeyEvent;

import androidx.preference.PreferenceManager;

/** Optional physical-key navigation; deliberately independent of manufacturer/model. */
public final class KeypadMode {
    public static final String ENABLED = "keypad_calling_mode";
    public static final String WAKE_INCOMING = "keypad_wake_incoming";
    public static final String SLEEP_ENDS_CALL = "keypad_sleep_ends_call";
    public static final String CALL_KEY = "keypad_call_key";
    public static final String END_KEY = "keypad_end_key";
    public static final String LEFT_KEY = "keypad_left_key";
    public static final String RIGHT_KEY = "keypad_right_key";
    public static final String BACK_KEY = "keypad_back_key";
    public static final String SPEAKER_KEY = "keypad_speaker_key";
    public static final String CONTACTS_KEY = "keypad_contacts_key";

    private KeypadMode() {}

    public static int key(Context context, String preference, int fallback) {
        return PreferenceManager.getDefaultSharedPreferences(context).getInt(preference, fallback);
    }

    public static int callKey(Context context) {
        return key(context, CALL_KEY, KeyEvent.KEYCODE_CALL);
    }

    public static int endKey(Context context) {
        return key(context, END_KEY, KeyEvent.KEYCODE_ENDCALL);
    }

    public static int leftKey(Context context) {
        return key(context, LEFT_KEY, KeyEvent.KEYCODE_SOFT_LEFT);
    }

    public static int rightKey(Context context) {
        return key(context, RIGHT_KEY, KeyEvent.KEYCODE_SOFT_RIGHT);
    }

    public static int backKey(Context context) {
        return key(context, BACK_KEY, KeyEvent.KEYCODE_BACK);
    }

    public static int speakerKey(Context context) {
        return key(context, SPEAKER_KEY, -1);
    }

    public static int contactsKey(Context context) {
        return key(context, CONTACTS_KEY, -1);
    }

    public static boolean enabled(Context context) {
        final String mode =
                PreferenceManager.getDefaultSharedPreferences(context).getString(ENABLED, "auto");
        if ("on".equals(mode)) return true;
        if ("off".equals(mode)) return false;
        final Configuration configuration = context.getResources().getConfiguration();
        return !context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
                || configuration.touchscreen == Configuration.TOUCHSCREEN_NOTOUCH
                || configuration.keyboard == Configuration.KEYBOARD_12KEY;
    }

    /** Returns a telephone character, not the device's locale-dependent text/IME mapping. */
    public static String digit(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return Integer.toString(keyCode - KeyEvent.KEYCODE_0);
        }
        if (keyCode == KeyEvent.KEYCODE_STAR) return "*";
        if (keyCode == KeyEvent.KEYCODE_POUND) return "#";
        if (keyCode == KeyEvent.KEYCODE_PLUS) return "+";
        return null;
    }
}
