package eu.siacs.conversations.ui.activity;

import android.app.Notification;
import android.os.Bundle;
import android.view.KeyEvent;
import android.widget.EditText;
import android.widget.SeekBar;

import androidx.annotation.NonNull;
import androidx.databinding.DataBindingUtil;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.PreferenceFragmentCompat;

import com.google.common.collect.ImmutableSet;

import eu.siacs.conversations.R;
import eu.siacs.conversations.databinding.ActivitySettingsBinding;
import eu.siacs.conversations.ui.Activities;
import eu.siacs.conversations.ui.XmppActivity;
import eu.siacs.conversations.ui.fragment.settings.MainSettingsFragment;
import eu.siacs.conversations.ui.fragment.settings.NotificationsSettingsFragment;
import eu.siacs.conversations.ui.fragment.settings.XmppPreferenceFragment;
import eu.siacs.conversations.ui.util.KeypadMode;

import java.util.Collections;

public class SettingsActivity extends XmppActivity {

    @Override
    protected void refreshUiReal() {}

    @Override
    protected void onBackendConnected() {
        final var fragmentManager = getSupportFragmentManager();
        final var currentFragment = fragmentManager.findFragmentById(R.id.fragment_container);
        if (currentFragment instanceof XmppPreferenceFragment xmppPreferenceFragment) {
            xmppPreferenceFragment.onBackendConnected();
        }
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final ActivitySettingsBinding binding =
                DataBindingUtil.setContentView(this, R.layout.activity_settings);
        setSupportActionBar(binding.materialToolbar);
        Activities.setStatusAndNavigationBarColors(this, binding.getRoot());

        final var intent = getIntent();
        final var categories = intent == null ? Collections.emptySet() : intent.getCategories();
        final PreferenceFragmentCompat preferenceFragment;
        if (ImmutableSet.of(Notification.INTENT_CATEGORY_NOTIFICATION_PREFERENCES)
                .equals(categories)) {
            preferenceFragment = new NotificationsSettingsFragment();
        } else {
            preferenceFragment = new MainSettingsFragment();
        }

        final var fragmentManager = getSupportFragmentManager();
        fragmentManager.registerFragmentLifecycleCallbacks(
                new FragmentManager.FragmentLifecycleCallbacks() {
                    @Override
                    public void onFragmentStarted(
                            @NonNull FragmentManager fm, @NonNull Fragment fragment) {
                        if (!(fragment instanceof DialogFragment dialogFragment)
                                || dialogFragment.getDialog() == null) return;
                        dialogFragment
                                .getDialog()
                                .setOnKeyListener(
                                        (dialog, code, event) -> {
                                            if (!KeypadMode.enabled(SettingsActivity.this))
                                                return false;
                                            final var focus =
                                                    dialogFragment.getDialog().getCurrentFocus();
                                            if (code != KeypadMode.backKey(SettingsActivity.this)
                                                    && !(code == KeyEvent.KEYCODE_DPAD_LEFT
                                                            && !(focus instanceof EditText)))
                                                return false;
                                            if (event.getAction() == KeyEvent.ACTION_UP)
                                                dialog.cancel();
                                            return true;
                                        });
                    }
                },
                true);
        final var currentFragment = fragmentManager.findFragmentById(R.id.fragment_container);
        if (currentFragment == null) {
            fragmentManager
                    .beginTransaction()
                    .replace(R.id.fragment_container, preferenceFragment)
                    .commit();
        }
        binding.materialToolbar.setNavigationOnClickListener(view -> onBackPressed());
    }

    @Override
    public void onBackPressed() {
        if (!getSupportFragmentManager().popBackStackImmediate()) {
            super.onBackPressed();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        final var focused = getCurrentFocus();
        if (KeypadMode.enabled(this)
                && !(focused instanceof EditText)
                && !(focused instanceof SeekBar)) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    onBackPressed();
                }
                return true;
            }
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT) {
                // Enter the selected settings item; leave OK/center's normal behavior intact.
                return super.dispatchKeyEvent(
                        new KeyEvent(
                                event.getDownTime(),
                                event.getEventTime(),
                                event.getAction(),
                                KeyEvent.KEYCODE_DPAD_CENTER,
                                event.getRepeatCount(),
                                event.getMetaState()));
            }
        }
        return super.dispatchKeyEvent(event);
    }
}
