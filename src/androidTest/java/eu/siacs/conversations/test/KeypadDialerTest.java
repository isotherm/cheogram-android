package eu.siacs.conversations.test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;
import android.widget.EditText;

import androidx.preference.PreferenceManager;
import androidx.test.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.rule.ActivityTestRule;

import eu.siacs.conversations.R;
import eu.siacs.conversations.ui.KeypadDialerActivity;
import eu.siacs.conversations.ui.util.KeypadMode;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

/** No account or outgoing call is created; intended for the side-by-side debug package. */
@RunWith(AndroidJUnit4.class)
public class KeypadDialerTest {
    @Rule
    public ActivityTestRule<KeypadDialerActivity> activity =
            new ActivityTestRule<>(KeypadDialerActivity.class, false, false);

    private String previousMode;

    @Before
    public void setup() {
        final var prefs =
                PreferenceManager.getDefaultSharedPreferences(
                        InstrumentationRegistry.getTargetContext());
        previousMode = prefs.getString(KeypadMode.ENABLED, "auto");
        prefs.edit().putString(KeypadMode.ENABLED, "on").commit();
        activity.launchActivity(null);
    }

    @After
    public void restoreMode() {
        PreferenceManager.getDefaultSharedPreferences(InstrumentationRegistry.getTargetContext())
                .edit()
                .putString(KeypadMode.ENABLED, previousMode)
                .commit();
    }

    private void key(int code) {
        assertTrue(
                activity.getActivity().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code)));
        assertTrue(activity.getActivity().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code)));
    }

    @Test
    public void digitsWorkWithCallButtonFocusedAndRedClears() {
        InstrumentationRegistry.getInstrumentation()
                .runOnMainSync(
                        () -> {
                            final var screen = activity.getActivity();
                            final EditText number = screen.findViewById(R.id.keypad_number);
                            screen.findViewById(R.id.keypad_call).requestFocus();
                            key(KeyEvent.KEYCODE_PLUS);
                            key(KeyEvent.KEYCODE_1);
                            key(KeyEvent.KEYCODE_2);
                            key(KeyEvent.KEYCODE_0);
                            assertEquals("+120", number.getText().toString());
                            key(KeyEvent.KEYCODE_DEL);
                            assertEquals("+12", number.getText().toString());
                            key(KeyEvent.KEYCODE_ENDCALL);
                            assertEquals("", number.getText().toString());
                        });
    }

    @Test
    public void repeatedDigitDownDoesNotAppendTwice() {
        InstrumentationRegistry.getInstrumentation()
                .runOnMainSync(
                        () -> {
                            key(KeyEvent.KEYCODE_5);
                            activity.getActivity()
                                    .dispatchKeyEvent(
                                            new KeyEvent(
                                                    0,
                                                    1,
                                                    KeyEvent.ACTION_DOWN,
                                                    KeyEvent.KEYCODE_5,
                                                    1));
                            final EditText number =
                                    activity.getActivity().findViewById(R.id.keypad_number);
                            assertEquals("5", number.getText().toString());
                        });
    }
}
