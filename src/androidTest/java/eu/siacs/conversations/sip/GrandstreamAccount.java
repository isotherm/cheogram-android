package eu.siacs.conversations.sip;

import android.content.Context;
import android.os.*;
import java.io.*;
import java.util.*;

/** Public vendor API used reflectively so ordinary keypad phones need no vendor SDK. */
public final class GrandstreamAccount {
    private static final String API="com.gs.account.api.BaseAccountApi";
    private static boolean initialized;
    public static synchronized void initialize(Context context)throws Exception {
        if(initialized)return;
        Object builder=Class.forName("com.gs.common.client.ApiClient").getField("builder").get(null);
        builder.getClass().getMethod("setContext",Context.class).invoke(builder,context.getApplicationContext());
        builder.getClass().getMethod("addApi",String.class).invoke(builder,Class.forName(API).getField("API").get(null));
        builder.getClass().getMethod("build").invoke(builder);initialized=true;
    }
    private static Object get(Object o,String method)throws Exception{return o.getClass().getMethod(method).invoke(o);}
    private static void set(Object o,String method,Class<?> type,Object value)throws Exception{o.getClass().getMethod(method,type).invoke(o,value);}
    private static File backup(Context context){return new File(context.getFilesDir(),"sip-bridge-account.parcel");}
    public static String status() throws Exception {
        List<?> accounts=(List<?>)Class.forName(API).getMethod("getAllSipAccounts").invoke(null);
        StringBuilder status=new StringBuilder();
        for(Object a:accounts)status.append("Account ").append(((Integer)get(a,"getAccountId"))+1).append(": ").append(Boolean.TRUE.equals(get(a,"isRegistered"))?"registered":"unregistered").append("\n");
        return status.toString();
    }
    public static String configure(Context context)throws Exception {
        if(backup(context).exists())return "Saved account retained. Bridge account already configured.";
        List<?> accounts=(List<?>)Class.forName(API).getMethod("getAllSipAccounts").invoke(null);
        Object spare=null;
        for(Object a:accounts) {
            // Never use slot 0, even when it happens to be disconnected.
            if(((Integer)get(a,"getAccountId"))==0)continue;
            if(!(Boolean)get(a,"isRegistered") && (!(Boolean)get(a,"isActivated") || ((String)get(a,"getSipServer")).isEmpty())){spare=a;break;}
        }
        if(spare==null)throw new IllegalStateException("No unused SIP account");
        Parcel p=Parcel.obtain();
        try {p.writeParcelable((Parcelable)spare,0);try(FileOutputStream out=new FileOutputStream(backup(context))){out.write(p.marshall());out.getFD().sync();}}finally{p.recycle();}
        Object copy=get(spare,"clone");
        set(copy,"setAccountName",String.class,"XMPP bridge");
        set(copy,"setSipServer",String.class,"127.0.0.2:25060");
        set(copy,"setAccountServerName",String.class,"127.0.0.2");
        set(copy,"setOutboundProxy",String.class,"");
        set(copy,"setSipUserId",String.class,"xmpp-bridge");
        set(copy,"setSipAuthId",String.class,"xmpp-bridge");
        String secret=UUID.randomUUID().toString();
        android.preference.PreferenceManager.getDefaultSharedPreferences(context).edit().putString("sip_bridge_secret",secret).commit();
        set(copy,"setSipAuthPassword",String.class,secret);
        set(copy,"setActivated",boolean.class,true);
        if(!Boolean.TRUE.equals(Class.forName(API).getMethod("updateSipAccount",copy.getClass()).invoke(null,copy)))throw new IllegalStateException("Vendor rejected update; saved account retained");
        return "Account "+(((Integer)get(copy,"getAccountId"))+1)+" configured as XMPP bridge. Select it in the stock dialer.";
    }
    public static String restore(Context context)throws Exception {
        File file=backup(context);if(!file.exists())return "No saved account to restore.";
        byte[] data=new byte[(int)file.length()];try(DataInputStream input=new DataInputStream(new FileInputStream(file))){input.readFully(data);}
        Parcel p=Parcel.obtain();
        try {
            p.unmarshall(data,0,data.length);p.setDataPosition(0);Object original=p.readParcelable(context.getClassLoader());
            Object current=Class.forName(API).getMethod("getSipAccountById",int.class).invoke(null,get(original,"getAccountId"));
            if(!"xmpp-bridge".equals(get(current,"getSipUserId")))throw new IllegalStateException("Account changed outside bridge; saved backup retained");
            if(!Boolean.TRUE.equals(Class.forName(API).getMethod("updateSipAccount",original.getClass()).invoke(null,original)))throw new IllegalStateException("Restore failed");
            Object actual=Class.forName(API).getMethod("getSipAccountById",int.class).invoke(null,get(original,"getAccountId"));
            for(String field:new String[]{"getSipServer","getOutboundProxy","getSipUserId","getSipAuthId","getSipAuthPassword","isActivated","getAccountName","getAccountServerName"})
                if(!Objects.equals(get(original,field),get(actual,field)))throw new IllegalStateException("Restore not yet verified; backup retained");
            if(!file.delete())throw new IOException("Could not remove verified backup");
            return "Original spare account restored and verified.";
        } finally{p.recycle();Arrays.fill(data,(byte)0);}
    }
}
