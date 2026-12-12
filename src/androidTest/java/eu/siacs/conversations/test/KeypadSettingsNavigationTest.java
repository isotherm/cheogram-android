package eu.siacs.conversations.test;

import static org.junit.Assert.*;

import android.view.KeyEvent;

import androidx.appcompat.widget.PopupMenu;
import androidx.fragment.app.DialogFragment;
import androidx.preference.PreferenceManager;
import androidx.test.InstrumentationRegistry;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import eu.siacs.conversations.R;
import eu.siacs.conversations.ui.activity.SettingsActivity;
import eu.siacs.conversations.ui.fragment.settings.InterfaceSettingsFragment;
import eu.siacs.conversations.ui.fragment.settings.MainSettingsFragment;
import eu.siacs.conversations.ui.util.KeypadMode;

import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class KeypadSettingsNavigationTest {
    private ActivityScenario<SettingsActivity> scenario;
    private String previousMode;
    private boolean hadBackKey;
    private int previousBackKey;
    private static final int THIRD_SOFTKEY = 1234;

    @Before
    public void setup() {
        final var prefs =
                PreferenceManager.getDefaultSharedPreferences(
                        InstrumentationRegistry.getTargetContext());
        previousMode = prefs.getString(KeypadMode.ENABLED, "auto");
        hadBackKey = prefs.contains(KeypadMode.BACK_KEY);
        previousBackKey = prefs.getInt(KeypadMode.BACK_KEY, KeyEvent.KEYCODE_BACK);
        prefs.edit()
                .putString(KeypadMode.ENABLED, "on")
                .putInt(KeypadMode.BACK_KEY, THIRD_SOFTKEY)
                .commit();
        scenario = ActivityScenario.launch(SettingsActivity.class);
        scenario.onActivity(
                screen -> {
                    screen.getWindow()
                            .addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    final var fm = screen.getSupportFragmentManager();
                    fm.beginTransaction()
                            .replace(R.id.fragment_container, new InterfaceSettingsFragment())
                            .addToBackStack("interface-test")
                            .commit();
                    fm.executePendingTransactions();
                });
    }

    @After
    public void restore() {
        if (scenario != null) scenario.close();
        final var edit =
                PreferenceManager.getDefaultSharedPreferences(
                                InstrumentationRegistry.getTargetContext())
                        .edit()
                        .putString(KeypadMode.ENABLED, previousMode);
        if (hadBackKey) edit.putInt(KeypadMode.BACK_KEY, previousBackKey);
        else edit.remove(KeypadMode.BACK_KEY);
        edit.commit();
    }

    private void backWith(SettingsActivity screen, int code) {
        screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        assertTrue(
                screen.getSupportFragmentManager().findFragmentById(R.id.fragment_container)
                        instanceof MainSettingsFragment);
        assertFalse(screen.isFinishing());
    }

    @Test
    public void thirdSoftkeyReturnsOneLevelWithoutExitingSettings() {
        scenario.onActivity(screen -> backWith(screen, THIRD_SOFTKEY));
    }

    @Test
    public void dpadLeftReturnsOneLevelWithoutExitingSettings() {
        scenario.onActivity(screen -> backWith(screen, KeyEvent.KEYCODE_DPAD_LEFT));
    }

    @Test
    public void menuBackReturnsOneLevelWithoutExitingSettings() {
        scenario.onActivity(
                screen -> {
                    final var menu =
                            new PopupMenu(screen, screen.findViewById(R.id.material_toolbar))
                                    .getMenu();
                    screen.onCreateOptionsMenu(menu);
                    assertTrue(
                            screen.onOptionsItemSelected(menu.findItem(R.id.action_keypad_back)));
                    assertTrue(
                            screen.getSupportFragmentManager()
                                            .findFragmentById(R.id.fragment_container)
                                    instanceof MainSettingsFragment);
                    assertFalse(screen.isFinishing());
                });
    }

    @Test
    public void thirdSoftkeyDismissesPreferenceChooserWithoutLeavingPage() {
        scenario.onActivity(
                screen -> {
                    final var fm = screen.getSupportFragmentManager();
                    final var settings =
                            (InterfaceSettingsFragment)
                                    fm.findFragmentById(R.id.fragment_container);
                    settings.onDisplayPreferenceDialog(settings.findPreference(KeypadMode.ENABLED));
                    fm.executePendingTransactions();
                    final var chooser =
                            (DialogFragment)
                                    fm.findFragmentByTag(
                                            "androidx.preference.PreferenceFragment.DIALOG");
                    assertNotNull(chooser);
                    final var dialog = chooser.getDialog();
                    assertTrue(dialog.isShowing());
                    dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, THIRD_SOFTKEY));
                    dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, THIRD_SOFTKEY));
                    assertFalse(dialog.isShowing());
                    assertEquals(1, fm.getBackStackEntryCount());
                    assertFalse(screen.isFinishing());
                });
    }
}
