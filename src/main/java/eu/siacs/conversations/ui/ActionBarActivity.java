package eu.siacs.conversations.ui;

import android.content.Intent;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.appcompat.app.ActionBar;

import eu.siacs.conversations.R;
import eu.siacs.conversations.ui.util.KeypadMode;

public abstract class ActionBarActivity extends BaseActivity {
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        super.onCreateOptionsMenu(menu);
        if (KeypadMode.enabled(this)) {
            menu.add(Menu.NONE, R.id.action_keypad_back, 0, R.string.keypad_back)
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        }
        if (KeypadMode.enabled(this) && !(this instanceof KeypadDialerActivity)) {
            menu.add(Menu.NONE, R.id.action_keypad_dialer, Menu.NONE, R.string.keypad_dialer)
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        }
        return true;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (KeypadMode.enabled(this)) {
            final int key = event.getKeyCode();
            if (key == KeypadMode.backKey(this) && key != KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    onBackPressed();
                }
                return true;
            }
            if (key == KeypadMode.contactsKey(this)) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    StartConversationActivity.launch(this);
                }
                return true;
            }
            if (key == KeypadMode.callKey(this)
                    && !(this instanceof RtpSessionActivity)
                    && !(this instanceof KeypadDialerActivity)) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    startActivity(new Intent(this, KeypadDialerActivity.class));
                }
                return true;
            }
            if (key == KeypadMode.leftKey(this) || key == KeypadMode.rightKey(this)) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    if (key == KeypadMode.rightKey(this)) {
                        openOptionsMenu();
                    } else {
                        // Advance focus without injecting synthetic input events.
                        final View focused = getCurrentFocus();
                        final View next =
                                focused == null
                                        ? getWindow().getDecorView().focusSearch(View.FOCUS_FORWARD)
                                        : focused.focusSearch(View.FOCUS_FORWARD);
                        if (next != null) next.requestFocus();
                    }
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    public static void configureActionBar(ActionBar actionBar) {
        configureActionBar(actionBar, true);
    }

    public static void configureActionBar(ActionBar actionBar, boolean upNavigation) {
        if (actionBar != null) {
            actionBar.setHomeButtonEnabled(upNavigation);
            actionBar.setDisplayHomeAsUpEnabled(upNavigation);
        }
    }

    @Override
    public boolean onOptionsItemSelected(final MenuItem item) {
        if (item.getItemId() == R.id.action_keypad_back) {
            onBackPressed();
            return true;
        }
        if (item.getItemId() == R.id.action_keypad_dialer) {
            startActivity(new Intent(this, KeypadDialerActivity.class));
            return true;
        }
        if (item.getItemId() == android.R.id.home) {
            finish();
        }
        return super.onOptionsItemSelected(item);
    }
}
