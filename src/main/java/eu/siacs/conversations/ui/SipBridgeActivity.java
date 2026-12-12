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
    private final java.util.Map<Account,TextView> details=new java.util.LinkedHashMap<>();
    private final Runnable refresh=new Runnable(){public void run(){
        for(var entry:details.entrySet()) {
            String next=description(entry.getKey());
            if(!next.contentEquals(entry.getValue().getText()))entry.getValue().setText(next);
        }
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
    private String description(Account account) {
        if(!SipBridge.enabled(account))return getString(eu.siacs.conversations.R.string.sip_bridge_disabled);
        return getString(eu.siacs.conversations.R.string.sip_bridge_details,SipBridge.HOST,SipBridge.port(account))+"\n"+SipBridge.status(account);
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
            TextView info=row.findViewById(R.id.bridge_details);
            info.setText(description(account));details.put(account,info);
            binding.accounts.addView(row);
            enabled.setOnClickListener(v->{
                if(!xmppConnectionService.setSipBridgeEnabled(account,enabled.isChecked())) {
                    enabled.setChecked(SipBridge.enabled(account));Toast.makeText(this,eu.siacs.conversations.R.string.sip_bridge_save_failed,Toast.LENGTH_LONG).show();
                }
                info.setText(description(account));
            });
        }
    }
    @Override protected void refreshUiReal(){}
    @Override protected void onDestroy(){handler.removeCallbacksAndMessages(null);super.onDestroy();}
}
