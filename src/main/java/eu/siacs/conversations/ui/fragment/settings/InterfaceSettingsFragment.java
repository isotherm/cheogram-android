package eu.siacs.conversations.ui.fragment.settings;

import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.color.DynamicColors;

import eu.siacs.conversations.AppSettings;
import eu.siacs.conversations.R;
import eu.siacs.conversations.ui.activity.SettingsActivity;
import eu.siacs.conversations.ui.util.KeypadMode;
import eu.siacs.conversations.ui.util.SettingsUtils;
import eu.siacs.conversations.utils.ThemeHelper;

public class InterfaceSettingsFragment extends XmppPreferenceFragment {

    @Override
    public void onCreatePreferences(@Nullable Bundle savedInstanceState, @Nullable String rootKey) {
        setPreferencesFromResource(R.xml.preferences_interface, rootKey);
        setupKeyMapping(KeypadMode.CALL_KEY, KeyEvent.KEYCODE_CALL);
        setupKeyMapping(KeypadMode.END_KEY, KeyEvent.KEYCODE_ENDCALL);
        setupKeyMapping(KeypadMode.LEFT_KEY, KeyEvent.KEYCODE_SOFT_LEFT);
        setupKeyMapping(KeypadMode.RIGHT_KEY, KeyEvent.KEYCODE_SOFT_RIGHT);
        setupKeyMapping(KeypadMode.BACK_KEY, KeyEvent.KEYCODE_BACK);
        setupKeyMapping(KeypadMode.SPEAKER_KEY, -1);
        setupKeyMapping(KeypadMode.CONTACTS_KEY, -1);
        final var themePreference = findPreference("theme");
        final var dynamicColors = findPreference("dynamic_colors");
        if (themePreference == null || dynamicColors == null) {
            throw new IllegalStateException(
                    "The preference resource file did not contain theme or color preferences");
        }
        themePreference.setOnPreferenceChangeListener(
                (preference, newValue) -> {
                    if (newValue instanceof final String theme) {
                        requireSettingsActivity().recreate();
                    }
                    updateCustomVisibility("custom".equals(newValue));
                    return true;
                });
        updateCustomVisibility("Custom".equals(themePreference.getSummary()));
        dynamicColors.setOnPreferenceChangeListener(
                (preference, newValue) -> {
                    requireSettingsActivity().setDynamicColors(Boolean.TRUE.equals(newValue));
                    return true;
                });
    }

    private void setupKeyMapping(String key, int fallback) {
        final var preference = findPreference(key);
        final int assigned = KeypadMode.key(requireContext(), key, fallback);
        preference.setSummary(
                assigned < 0
                        ? getString(R.string.keypad_unassigned)
                        : KeyEvent.keyCodeToString(assigned));
        preference.setOnPreferenceClickListener(
                p -> {
                    final var dialog =
                            new AlertDialog.Builder(requireContext())
                                    .setTitle(p.getTitle())
                                    .setMessage(R.string.keypad_press_key)
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .setNeutralButton(
                                            fallback < 0
                                                    ? R.string.keypad_clear_key
                                                    : R.string.keypad_reset_key,
                                            (d, which) -> {
                                                getPreferenceManager()
                                                        .getSharedPreferences()
                                                        .edit()
                                                        .remove(key)
                                                        .apply();
                                                p.setSummary(
                                                        fallback < 0
                                                                ? getString(
                                                                        R.string.keypad_unassigned)
                                                                : KeyEvent.keyCodeToString(
                                                                        fallback));
                                            })
                                    .create();
                    dialog.setOnKeyListener(
                            (d, code, event) -> {
                                if (code == KeyEvent.KEYCODE_BACK) return false;
                                // Power belongs to the system; mapping it cannot reliably intercept
                                // sleep.
                                if (code == KeyEvent.KEYCODE_POWER
                                        || code == KeyEvent.KEYCODE_SLEEP
                                        || code == KeyEvent.KEYCODE_WAKEUP) return true;
                                if (code == KeyEvent.KEYCODE_ENTER
                                        || code == KeyEvent.KEYCODE_DPAD_CENTER) return false;
                                if (KeypadMode.digit(code) != null
                                        || code == KeyEvent.KEYCODE_UNKNOWN
                                        || code == KeyEvent.KEYCODE_DPAD_UP
                                        || code == KeyEvent.KEYCODE_DPAD_DOWN
                                        || code == KeyEvent.KEYCODE_DPAD_LEFT
                                        || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                                    return true;
                                }
                                if (event.getAction() == KeyEvent.ACTION_UP) {
                                    getPreferenceManager()
                                            .getSharedPreferences()
                                            .edit()
                                            .putInt(key, code)
                                            .apply();
                                    p.setSummary(KeyEvent.keyCodeToString(code));
                                    d.dismiss();
                                }
                                return true;
                            });
                    dialog.show();
                    return true;
                });
    }

    protected void updateCustomVisibility(boolean custom) {
        custom = custom && (Build.VERSION.SDK_INT >= 30);

        final var dark = requireSettingsActivity().isDark();
        final var sharedPreferences = getPreferenceManager().getSharedPreferences();
        findPreference("custom_theme_automatic").setVisible(custom);
        findPreference("custom_theme_dark")
                .setVisible(
                        custom && !sharedPreferences.getBoolean("custom_theme_automatic", true));
        findPreference("custom_theme_color_match").setVisible(custom);

        findPreference("custom_theme_primary").setVisible(custom && !dark);
        findPreference("custom_theme_primary_dark").setVisible(custom && !dark);
        findPreference("custom_theme_accent").setVisible(custom && !dark);
        findPreference("custom_theme_background_primary").setVisible(custom && !dark);

        findPreference("custom_dark_theme_primary").setVisible(custom && dark);
        findPreference("custom_dark_theme_primary_dark").setVisible(custom && dark);
        findPreference("custom_dark_theme_accent").setVisible(custom && dark);
        findPreference("custom_dark_theme_background_primary").setVisible(custom && dark);

        findPreference("dynamic_colors")
                .setVisible(DynamicColors.isDynamicColorAvailable() && !custom);
    }

    @Override
    protected void onSharedPreferenceChanged(@NonNull String key) {
        super.onSharedPreferenceChanged(key);
        if (key.equals("call_audio_source")) {
            android.widget.Toast.makeText(requireContext(), R.string.call_audio_source_next_call,
                    android.widget.Toast.LENGTH_LONG).show();
        }
        if (key.equals(AppSettings.ALLOW_SCREENSHOTS)) {
            SettingsUtils.applyScreenshotSetting(requireActivity());
        }

        if (
            key.equals("custom_theme_automatic") ||
            key.equals("custom_theme_dark") ||
            key.equals("custom_theme_color_match") ||
            key.equals("custom_theme_primary") ||
            key.equals("custom_theme_primary_dark") ||
            key.equals("custom_theme_accent") ||
            key.equals("custom_theme_background_primary") ||
            key.equals("custom_dark_theme_primary") ||
            key.equals("custom_dark_theme_primary_dark") ||
            key.equals("custom_dark_theme_accent") ||
            key.equals("custom_dark_theme_background_primary"))
        {
            ThemeHelper.applyCustomColors(requireService());
            new Thread(() -> runOnUiThread(() -> requireActivity().recreate())).start();
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        requireActivity().setTitle(R.string.pref_title_interface);
    }

    public SettingsActivity requireSettingsActivity() {
        final var activity = requireActivity();
        if (activity instanceof SettingsActivity settingsActivity) {
            return settingsActivity;
        }
        throw new IllegalStateException(
                String.format(
                        "%s is not %s",
                        activity.getClass().getName(), SettingsActivity.class.getName()));
    }
}
