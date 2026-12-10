package eu.siacs.conversations.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.annotation.NonNull;

import eu.siacs.conversations.R;
import eu.siacs.conversations.entities.Contact;
import eu.siacs.conversations.services.CallIntegrationConnectionService;
import eu.siacs.conversations.services.XmppConnectionService;
import eu.siacs.conversations.services.XmppConnectionService.UpdateRosterReason;
import eu.siacs.conversations.ui.activity.SettingsActivity;
import eu.siacs.conversations.ui.util.KeypadMode;
import eu.siacs.conversations.utils.LocationProvider;
import eu.siacs.conversations.xmpp.Jid;
import eu.siacs.conversations.xmpp.jingle.Media;

import io.michaelrocks.libphonenumber.android.PhoneNumberUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** A small front end to the existing call engine; no Android dialer role is required. */
public class KeypadDialerActivity extends XmppActivity
        implements XmppConnectionService.OnAccountUpdate, XmppConnectionService.OnRosterUpdate {
    private static final int CALL_PERMISSIONS = 701;
    private final List<Contact> gateways = new ArrayList<>();
    private Spinner accounts;
    private EditText number;
    private String selectedGateway;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_keypad_dialer);
        setSupportActionBar(findViewById(R.id.toolbar));
        setTitle(R.string.keypad_dialer);
        accounts = findViewById(R.id.keypad_account);
        number = findViewById(R.id.keypad_number);
        if (KeypadMode.enabled(this)) number.setShowSoftInputOnFocus(false);
        number.requestFocus();
        selectedGateway =
                state == null
                        ? getPreferences().getString("keypad_gateway", null)
                        : state.getString("gateway");
        findViewById(R.id.keypad_call).setOnClickListener(v -> call());
        findViewById(R.id.keypad_delete).setOnClickListener(v -> deleteDigit());
        findViewById(R.id.keypad_chats)
                .setOnClickListener(
                        v -> startActivity(new Intent(this, ConversationsActivity.class)));
    }

    private String gatewayKey(Contact contact) {
        return contact.getAccount().getUuid() + "/" + contact.getAddress().asBareJid();
    }

    @Override
    protected void onBackendConnected() {
        updateGateways();
    }

    @Override
    protected void refreshUiReal() {
        updateGateways();
    }

    @Override
    public void onAccountUpdate() {
        refreshUi();
    }

    @Override
    public void onRosterUpdate(UpdateRosterReason reason, Contact contact) {
        refreshUi();
    }

    private void updateGateways() {
        if (xmppConnectionService == null || accounts == null) return;
        if (!gateways.isEmpty() && accounts.getSelectedItemPosition() >= 0) {
            selectedGateway = gatewayKey(gateways.get(accounts.getSelectedItemPosition()));
        }
        gateways.clear();
        for (final var account : xmppConnectionService.getAccounts()) {
            if (account.isEnabled()) gateways.addAll(account.getGateways("pstn"));
        }
        final List<String> labels = new ArrayList<>();
        for (final var gateway : gateways) {
            labels.add(
                    gateway.getAccount().getJid().asBareJid() + " · " + gateway.getDisplayName());
        }
        if (labels.isEmpty()) labels.add(getString(R.string.keypad_no_gateway));
        final var adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        accounts.setAdapter(adapter);
        for (int i = 0; i < gateways.size(); i++) {
            if (gatewayKey(gateways.get(i)).equals(selectedGateway)) accounts.setSelection(i);
        }
        accounts.setEnabled(!gateways.isEmpty());
    }

    private void call() {
        call(true);
    }

    private void call(boolean requestBluetooth) {
        if (xmppConnectionService == null) return;
        if (gateways.isEmpty()) {
            updateGateways();
            if (gateways.isEmpty()) {
                showMessage(R.string.keypad_no_gateway);
                return;
            }
        }
        if (xmppConnectionService.getJingleConnectionManager().isBusy()) {
            showMessage(R.string.only_one_call_at_a_time);
            return;
        }
        final var gateway = gateways.get(accounts.getSelectedItemPosition());
        getPreferences().edit().putString("keypad_gateway", gatewayKey(gateway)).apply();
        if (!gateway.getAccount().isOnlineAndConnected()) {
            showMessage(R.string.keypad_offline);
            return;
        }
        final String destination;
        try {
            final var util = PhoneNumberUtil.createInstance(this);
            final var parsed =
                    util.parse(number.getText().toString(), LocationProvider.getUserCountry(this));
            if (!util.isValidNumber(parsed)) throw new IllegalArgumentException();
            destination = util.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164);
        } catch (Exception e) {
            showMessage(R.string.keypad_invalid_number);
            return;
        }
        final List<String> missing = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO);
        }
        if (requestBluetooth
                && Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                        != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), CALL_PERMISSIONS);
            return;
        }
        CallIntegrationConnectionService.placeCall(
                xmppConnectionService,
                gateway.getAccount(),
                Jid.ofLocalAndDomain(destination, gateway.getAddress().asBareJid().toString()),
                Set.of(Media.AUDIO));
    }

    @Override
    public void onRequestPermissionsResult(
            int request, @NonNull String[] permissions, @NonNull int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        // Bluetooth is optional for handset audio. Microphone permission is essential.
        if (request == CALL_PERMISSIONS
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED) {
            call(false);
        }
    }

    private void showMessage(int res) {
        Toast.makeText(this, res, Toast.LENGTH_LONG).show();
    }

    private void deleteDigit() {
        final var text = number.getText();
        final int start = Math.max(0, number.getSelectionStart());
        final int end = Math.max(start, number.getSelectionEnd());
        if (end > start) text.delete(start, end);
        else if (start > 0) text.delete(start - 1, start);
        number.requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (KeypadMode.enabled(this)) {
            final int key = event.getKeyCode();
            final int callKey = KeypadMode.callKey(this);
            final int endKey = KeypadMode.endKey(this);
            final String digit = KeypadMode.digit(key);
            if (digit != null
                    || key == callKey
                    || key == endKey
                    || key == KeyEvent.KEYCODE_DEL
                    || key == KeyEvent.KEYCODE_CLEAR) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    if (digit != null) {
                        number.requestFocus();
                        final int start = Math.max(0, number.getSelectionStart());
                        final int end = Math.max(start, number.getSelectionEnd());
                        number.getText().replace(start, end, digit);
                    } else if (key == callKey) call();
                    else if (key == endKey) {
                        if (number.length() > 0) number.setText("");
                        else finish();
                    } else deleteDigit();
                } else if (key == KeyEvent.KEYCODE_0
                        && event.getAction() == KeyEvent.ACTION_DOWN
                        && event.isLongPress()) {
                    final int cursor = number.getSelectionStart();
                    if (cursor > 0 && number.getText().charAt(cursor - 1) == '0') {
                        number.getText().replace(cursor - 1, cursor, "+");
                    }
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        super.onCreateOptionsMenu(menu);
        menu.add(0, 1, 0, R.string.keypad_chats);
        menu.add(0, 2, 1, R.string.action_settings);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == 1) {
            startActivity(new Intent(this, ConversationsActivity.class));
            return true;
        }
        if (item.getItemId() == 2) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        if (!gateways.isEmpty())
            state.putString(
                    "gateway", gatewayKey(gateways.get(accounts.getSelectedItemPosition())));
        super.onSaveInstanceState(state);
    }
}
