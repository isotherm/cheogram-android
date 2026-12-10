package eu.siacs.conversations.ui;

import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import eu.siacs.conversations.utils.SignupUtils;

public class ConversationActivity extends AppCompatActivity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final var destination = SignupUtils.getRedirectionIntent(this);
        if (eu.siacs.conversations.ui.util.KeypadMode.enabled(this)
                && destination.getComponent() != null
                && ConversationsActivity.class
                        .getName()
                        .equals(destination.getComponent().getClassName())) {
            destination.setClass(this, KeypadDialerActivity.class);
        }
        startActivity(destination);
        finish();
    }
}
