package eu.siacs.conversations.ui;

import android.os.*;
import android.widget.*;
import androidx.databinding.DataBindingUtil;
import com.google.android.material.materialswitch.MaterialSwitch;
import eu.siacs.conversations.R;
import eu.siacs.conversations.databinding.ActivitySipBridgeBinding;
import eu.siacs.conversations.entities.Account;
import eu.siacs.conversations.sip.SipBridge;

/** Generic account preferences. Provisioning the external SIP dialer is left to its owner. */
public class SipBridgeActivity extends XmppActivity {
    public static final String ACCOUNT_UUID="bridge_account_uuid";
    private ActivitySipBridgeBinding binding;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final java.util.Map<Account,android.view.View> details=new java.util.LinkedHashMap<>();
    private final Runnable refresh=new Runnable(){public void run(){
        for(var entry:details.entrySet())updateRow(entry.getKey(),entry.getValue());
        handler.postDelayed(this,2000);
    }};
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding=DataBindingUtil.setContentView(this,R.layout.activity_sip_bridge);
        Activities.setStatusAndNavigationBarColors(this,binding.getRoot());
        setSupportActionBar(binding.toolbar);
        configureActionBar(getSupportActionBar());
        handler.post(refresh);
    }
    private void updateRow(Account account,android.view.View row) {
        final boolean enabled=SipBridge.enabled(account);
        row.findViewById(R.id.bridge_endpoint_row).setVisibility(enabled?android.view.View.VISIBLE:android.view.View.GONE);
        TextView endpoint=row.findViewById(R.id.bridge_endpoint);
        String address=getString(R.string.sip_bridge_details,SipBridge.HOST,SipBridge.port(account));
        if(!address.contentEquals(endpoint.getText()))endpoint.setText(address);
        TextView info=row.findViewById(R.id.bridge_details);
        String status=enabled?SipBridge.status(account):getString(R.string.sip_bridge_disabled);
        if(!status.contentEquals(info.getText()))info.setText(status);
    }
    @Override protected void onBackendConnected(){render();}
    private void render(){
        binding.accounts.removeAllViews();details.clear();
        String selected=getIntent().getStringExtra(ACCOUNT_UUID);
        for(Account account:xmppConnectionService.getAccounts()) {
            if(selected!=null&&!selected.equals(account.getUuid()))continue;
            android.view.View row=getLayoutInflater().inflate(R.layout.item_sip_bridge_account,binding.accounts,false);
            TextView title=row.findViewById(R.id.account_name);
            title.setText(account.getJid().asBareJid().toString());
            MaterialSwitch enabled=row.findViewById(R.id.bridge_enabled);
            enabled.setChecked(SipBridge.enabled(account));
            details.put(account,row);
            updateRow(account,row);
            row.findViewById(R.id.bridge_copy).setOnClickListener(v->{
                if(SipBridge.enabled(account)&&SipBridge.port(account)>0
                        &&copyTextToClipboard(SipBridge.HOST+":"+SipBridge.port(account),R.string.sip_bridge_title)
                        &&android.os.Build.VERSION.SDK_INT<33) {
                    Toast.makeText(this,R.string.sip_bridge_copied,Toast.LENGTH_SHORT).show();
                }
            });
            binding.accounts.addView(row);
            enabled.setOnClickListener(v->{
                if(!xmppConnectionService.setSipBridgeEnabled(account,enabled.isChecked())) {
                    enabled.setChecked(SipBridge.enabled(account));Toast.makeText(this,eu.siacs.conversations.R.string.sip_bridge_save_failed,Toast.LENGTH_LONG).show();
                }
                updateRow(account,row);
            });
        }
    }
    @Override protected void refreshUiReal(){}
    @Override protected void onDestroy(){handler.removeCallbacksAndMessages(null);super.onDestroy();}
}
