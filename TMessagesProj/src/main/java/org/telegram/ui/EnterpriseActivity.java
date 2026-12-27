package org.telegram.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

/** Private-server workspace. Never reads or changes Telegram's DCs, login state or address book. */
public final class EnterpriseActivity extends Activity {
    private static final int BLUE = 0xff126fa7, INK = 0xff163043;
    private static final int PICK = 41, SAVE = 42;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();
    private final ArrayList<JSONObject> directory = new ArrayList<>();
    private LinearLayout panel;
    private TextView status;
    private String origin, bearer, download;
    private long me, peer;
    private volatile int screen;
    private int pendingFileScreen;
    private EditText draft;
    private boolean posting, files;
    private JSONObject pending;
    private interface Work { void run() throws Exception; }

    public static void open(Activity parent) {
        if (parent != null) parent.startActivity(new Intent(parent, EnterpriseActivity.class));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        choose();
    }

    @Override protected void onDestroy() {
        screen++;
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (peer != 0) list();
        else if (bearer != null) logout();
        else super.onBackPressed();
    }

    private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density * n); }

    private void page(String title) {
        screen++;
        main.removeCallbacksAndMessages(null);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xfff5f9fc);
        panel.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(dp(18), dp(14)+i.getSystemWindowInsetTop(),dp(18),dp(12)+i.getSystemWindowInsetBottom());
            return i.consumeSystemWindowInsets();
        });
        setContentView(panel);
        TextView heading = text(panel, title, 22);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        status = text(panel, "", 14);
        status.setTextColor(0xff47677d);
    }

    private TextView text(LinearLayout layout,String label,int size) {
        TextView v = new TextView(this);
        v.setTextColor(INK);
        v.setTextSize(size);
        v.setText(label);
        v.setPadding(0,dp(6),0,dp(6));
        layout.addView(v);
        return v;
    }

    private Button action(LinearLayout layout,String title,Runnable task) {
        Button v = new Button(this);
        v.setText(title);
        v.setAllCaps(false);
        v.setTextColor(Color.WHITE);
        v.setMinWidth(0);
        v.setPadding(dp(12),dp(8),dp(12),dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BLUE);
        bg.setCornerRadius(dp(12));
        v.setBackground(bg);
        v.setOnClickListener(view -> task.run());
        boolean row = layout.getOrientation()==LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(row?0:-1,-2,row?1:0);
        lp.setMargins(0,dp(5),dp(4),dp(5));
        layout.addView(v,lp);
        return v;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        panel.addView(layout);
        return layout;
    }

    private LinearLayout scroll(ScrollView view) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        view.addView(layout);
        panel.addView(view,new LinearLayout.LayoutParams(-1,0,1));
        return layout;
    }

    private void ui(int version,Runnable f) {
        main.post(() -> {if (screen==version && !isFinishing()) f.run();});
    }

    private void run(Work work) {
        int version = screen;
        io.execute(() -> {
            if (version!=screen) return;
            try { work.run(); }
            catch (Exception ex) {
                ui(version, () -> {
                    posting=false;
                    status.setText(ex instanceof Notice ? ex.getMessage() : "Connection failed. Check the address, certificate and network.");
                });
            }
        });
    }

    static final class Notice extends IOException {
        Notice(String message) {super(message);}
    }

    static String server(String value) throws Notice {
        try {
            URI url = URI.create(value.trim());
            if ("https".equalsIgnoreCase(url.getScheme()) && url.getHost()!=null &&
                    url.getUserInfo()==null && url.getRawQuery()==null && url.getRawFragment()==null &&
                    url.getPort()!=0 && url.getPort()<=65535 &&
                    ("".equals(url.getRawPath()) || "/".equals(url.getRawPath()))) {
                return "https://" + url.getRawAuthority();
            }
        } catch (IllegalArgumentException ignored) {}
        throw new Notice("Enter an HTTPS origin, for example https://chat.example.org");
    }

    private void choose() {
        peer=0;
        bearer=null;
        page("Custom server");
        status.setText("Use your organization’s server. Official Telegram stays separate.");
        EditText address=new EditText(this);
        address.setHint("https://chat.example.org");
        address.setSingleLine(true);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setText(getPreferences(MODE_PRIVATE).getString("origin",""));
        panel.addView(address);
        text(panel,"Only connect to servers you trust. Your organization can access messages and files. Never enter a Telegram login code here.",15);
        action(panel,"Continue",() -> {
            try {origin=server(address.getText().toString());}
            catch (Notice e) {status.setText(e.getMessage());return;}
            login();
        });
        action(panel,"Back to Telegram",this::finish);
    }

    private static byte[] bytes(InputStream input,int max) throws IOException {
        try (InputStream in=input; ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[16384];
            int n;
            while ((n=in.read(buffer))!=-1) {
                if (out.size()+n>max) throw new Notice("File or response is too large.");
                out.write(buffer,0,n);
            }
            return out.toByteArray();
        }
    }

    private static byte[] http(String url,String auth,byte[] data,String type,boolean poll) throws Exception {
        URI uri=URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)
            throw new Notice("The service must use HTTPS.");
        HttpsURLConnection h=(HttpsURLConnection)uri.toURL().openConnection();
        try {
            h.setInstanceFollowRedirects(false);
            h.setUseCaches(false);
            h.setConnectTimeout(8000);
            h.setReadTimeout(15000);
            if (auth!=null) h.setRequestProperty("Authorization","Bearer "+auth);
            if (data!=null) {
                h.setDoOutput(true);
                h.setFixedLengthStreamingMode(data.length);
                h.setRequestProperty("Content-Type",type);
                try (OutputStream out=h.getOutputStream()) {out.write(data);}
            }
            int code=h.getResponseCode();
            if (poll && code==400) return bytes(h.getErrorStream(),65536);
            if (code==401) throw new Notice("Access denied or session expired. Go back and sign in again.");
            if (code<200 || code>=300) throw new Notice("Request failed (HTTP "+code+").");
            return bytes(h.getInputStream(),8388608);
        } finally {h.disconnect();}
    }

    private static String encode(String s) throws Exception {return URLEncoder.encode(s,"UTF-8");}
    private static JSONObject json(byte[] data) throws Exception {
        return new JSONObject(new String(data,StandardCharsets.UTF_8));
    }
    private JSONObject api(String path,JSONObject post) throws Exception {
        return json(http(origin+"/v1/"+path,bearer,post==null?null:post.toString().getBytes(StandardCharsets.UTF_8),"application/json",false));
    }
    private static JSONObject form(String url,String fields,boolean poll) throws Exception {
        return json(http(url,null,fields.getBytes(StandardCharsets.UTF_8),"application/x-www-form-urlencoded",poll));
    }
    private static String endpoint(JSONObject discovery,String field,String issuer) throws Exception {
        URI u=URI.create(discovery.getString(field));
        if (!"https".equals(u.getScheme()) || !issuer.equals(u.getRawAuthority()) || u.getUserInfo()!=null)
            throw new Notice("The sign-in address does not match the identity provider.");
        return u.toString();
    }

    private void enrolled(int version,JSONObject config,JSONObject device) throws Exception {
        String session=device.getString("api_token");
        long id=device.getLong("user_id");
        ui(version,() -> {
            bearer=session;
            me=id;
            files=config.optBoolean("files");
            getPreferences(MODE_PRIVATE).edit().putString("origin",origin).apply();
            list();
        });
    }

    private void directoryLogin(String selectedOrigin,JSONObject config) {
        page("Directory sign-in");
        final int version=screen;
        status.setText("Only enter your work password if you trust this server.\n"+selectedOrigin);
        EditText name=new EditText(this);
        name.setHint("Username");
        name.setSingleLine(true);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        panel.addView(name);
        EditText password=new EditText(this);
        password.setHint("Work password");
        password.setSingleLine(true);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSaveEnabled(false);
        panel.addView(password);
        Button submit=action(panel,"Sign in",() -> {});
        submit.setOnClickListener(v -> {
            String username=name.getText().toString().trim();
            if(username.isEmpty() || password.length()==0) {
                status.setText("Enter both fields for "+selectedOrigin);
                return;
            }
            final byte[] payload;
            try {
                payload=new JSONObject().put("username",username).put("password",password.getText().toString())
                    .toString().getBytes(StandardCharsets.UTF_8);
            } catch(org.json.JSONException ex) {
                status.setText("Invalid credentials for "+selectedOrigin);
                return;
            }
            password.setText("");
            submit.setEnabled(false);
            run(() -> {
                try {
                    byte[] result=http(selectedOrigin+"/v1/session/ldap",null,payload,"application/json",false);
                    enrolled(version,config,json(result));
                } catch(Notice ex) {
                    ui(version,()->status.setText("Sign-in failed. Check your credentials and server.\n"+selectedOrigin));
                } finally {
                    java.util.Arrays.fill(payload,(byte)0);
                    ui(version,()->submit.setEnabled(true));
                }
            });
        });
        action(panel,"Change server",this::choose);
    }

    private void login() {
        page("Organization sign-in");
        status.setText("Checking "+origin);
        action(panel,"Change server",this::choose);
        int version=screen;
        String selectedOrigin=origin;
        run(() -> {
            JSONObject config=api("config",null);
            if(version!=screen)return;
            String method=config.optString("auth","oidc");
            if ("ldap".equals(method)) {
                ui(version,()->directoryLogin(selectedOrigin,config));
                return;
            }
            if (!"oidc".equals(method)) throw new Notice("Unsupported sign-in method.");
            String issuer=config.getString("issuer");
            String host=URI.create(issuer).getRawAuthority();
            JSONObject discovery=json(http(issuer+"/.well-known/openid-configuration",null,null,null,false));
            if (!issuer.equals(discovery.getString("issuer"))) throw new Notice("Unexpected identity provider.");
            String client="client_id="+encode(config.getString("client_id"));
            JSONObject code=form(endpoint(discovery,"device_authorization_endpoint",host),client+"&scope=openid+tg.chat",false);
            String browser=endpoint(code,"verification_uri",host);
            String tokenUrl=endpoint(discovery,"token_endpoint",host);
            String grant=client+"&grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code&device_code="+encode(code.getString("device_code"));
            ui(version,() -> {
                status.setText("Check both addresses before continuing.\nServer   "+origin+"\nIdentity   "+issuer);
                TextView pin=text(panel,code.optString("user_code"),30);
                pin.setGravity(Gravity.CENTER);
                pin.setTextIsSelectable(true);
                action(panel,"Open sign-in page",() -> {
                    Intent intent=new Intent(Intent.ACTION_VIEW,Uri.parse(browser));
                    try {startActivity(intent);} catch(android.content.ActivityNotFoundException e){status.setText(browser);}
                });
            });
            long until=android.os.SystemClock.elapsedRealtime()+Math.min(900,code.getInt("expires_in"))*1000L;
            int delay=Math.max(1,code.optInt("interval",5));
            while (version==screen && android.os.SystemClock.elapsedRealtime()<until) {
                Thread.sleep(delay*1000L);
                if (screen!=version) return;
                JSONObject token=form(tokenUrl,grant,true);
                if ("authorization_pending".equals(token.optString("error"))) continue;
                if ("slow_down".equals(token.optString("error"))) {delay+=5;continue;}
                if (!token.has("access_token")) break;
                if (screen!=version) return;
                JSONObject device=json(http(selectedOrigin+"/v1/session",token.getString("access_token"),new byte[0],"application/json",false));
                enrolled(version,config,device);
                return;
            }
            throw new Notice("Sign-in expired or was declined. Change server to try again.");
        });
    }

    private void logout() {
        int version=screen;
        run(() -> {
            try {api("logout",new JSONObject());}
            finally {ui(version,()->{bearer=null;finish();});}
        });
    }

    private void list() {
        peer=0;
        page("Workspace");
        status.setText(origin+"  ·  Account "+me);
        LinearLayout controls=row();
        action(controls,"Refresh",this::list);
        action(controls,"Create",this::create);
        action(controls,"Sign out",this::logout);
        action(panel,"Back to Telegram",this::logout);
        LinearLayout entries=scroll(new ScrollView(this));
        directory.clear();
        load(entries,0);
    }

    private void load(LinearLayout entries,int offset) {
        int version=screen;
        run(() -> {
            JSONObject result=api("dialogs?after="+offset,null);
            JSONArray dialogs=result.getJSONArray("dialogs");
            ui(version,() -> {
                for(int n=0;n<dialogs.length();n++) {
                    JSONObject d=dialogs.optJSONObject(n);
                    directory.add(d);
                    int unread=d.optInt("unread");
                    String label=d.optString("title")+"  ·  "+d.optString("kind")+(unread>0?"  ("+unread+")":"");
                    action(entries,label,() -> chat(d));
                }
                if(result.optBoolean("more")) {
                    Button more=action(entries,"More",() -> {});
                    more.setOnClickListener(v -> {entries.removeView(v);load(entries,offset+dialogs.length());});
                } else if (directory.isEmpty()) text(entries,"No other employees have joined yet.",16);
            });
        });
    }

    private void create() {
        ArrayList<Long> ids=new ArrayList<>();
        ArrayList<String> names=new ArrayList<>();
        for (JSONObject d:directory) if(d.optLong("peer")>0) {
            ids.add(d.optLong("peer"));names.add(d.optString("title")+" #"+d.optLong("peer"));
        }
        if (ids.isEmpty()) {status.setText("Load at least one employee to invite.");return;}
        boolean[] checked=new boolean[ids.size()];
        EditText title=new EditText(this);
        title.setHint("Name");
        CheckBox broadcast=new CheckBox(this);
        broadcast.setText("Channel · only I can post");
        LinearLayout options=new LinearLayout(this);
        options.setOrientation(LinearLayout.VERTICAL);
        options.addView(title);options.addView(broadcast);
        new AlertDialog.Builder(this).setTitle("New conversation").setView(options)
            .setMultiChoiceItems(names.toArray(new String[0]),checked,(d,i,on)->checked[i]=on)
            .setNegativeButton("Cancel",null).setPositiveButton("Create",(d,i)->{
                JSONArray members=new JSONArray();
                for(int n=0;n<checked.length;n++) if(checked[n]) members.put(ids.get(n));
                String name=title.getText().toString().trim();
                boolean channel=broadcast.isChecked();
                if(name.isEmpty() || members.length()==0) {status.setText("Enter a name and choose members.");return;}
                int version=screen;
                run(() -> {
                    api("rooms",new JSONObject().put("title",name).put("broadcast",channel).put("members",members));
                    ui(version,this::list);
                });
            }).show();
    }

    private void chat(JSONObject dialog) {
        page(dialog.optString("title"));
        peer=dialog.optLong("peer");
        pending=null; posting=false;
        status.setText(origin);
        action(panel,"All conversations",this::list);
        ScrollView view=new ScrollView(this);
        LinearLayout messages=scroll(view);
        if(dialog.optBoolean("writable")) {
            draft=new EditText(this);
            draft.setHint("Message");
            draft.setMaxLines(4);
            panel.addView(draft);
            LinearLayout actions=row();
            if (files) action(actions,"Attach",() -> {
                pendingFileScreen=screen;
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),PICK);
            });
            action(actions,"Send",() -> send(draft.getText().toString().trim(),null,null));
        }
        refresh(screen,peer,view,messages,0);
    }

    private void refresh(int version,long id,ScrollView view,LinearLayout messages,int last) {
        if (screen!=version) return;
        if (!hasWindowFocus()) {
            main.postDelayed(()->refresh(version,id,view,messages,last),1000);
            return;
        }
        run(() -> {
            JSONObject result=api("chats/"+id,null);
            JSONArray rows=result.getJSONArray("messages");
            int end=rows.length()==0?0:rows.getJSONObject(rows.length()-1).getInt("id");
            ui(version,()->{
                if (!hasWindowFocus()) {
                    main.postDelayed(()->refresh(version,id,view,messages,last),1000);
                    return;
                }
                if (end>last) run(()->api("chats/"+id+"/read",new JSONObject().put("through",end)));
                messages.removeAllViews();
                for(int i=0;i<rows.length();i++){
                    JSONObject m=rows.optJSONObject(i);
                    boolean own=m.optLong("sender")==me;
                    TextView label=text(messages,(own?"You":m.optString("name"))+(own&&m.optBoolean("seen")?"  ·  Read":""),13);
                    label.setTextColor(BLUE);
                    text(messages,m.optString("body"),17).setTextIsSelectable(true);
                    if (!m.isNull("file_id")) action(messages,"Save "+m.optString("filename"),()->{
                        download=m.optString("file_id");
                        pendingFileScreen=screen;
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
                            .putExtra(Intent.EXTRA_TITLE,m.optString("filename")),SAVE);
                    });
                }
                if(end!=last) view.post(()->view.fullScroll(View.FOCUS_DOWN));
                main.postDelayed(()->{if(screen==version) refresh(version,id,view,messages,end);},2000);
            });
        });
    }

    private void send(String text,Uri uri,String name) {
        if(posting || (text.isEmpty() && uri==null)) return;
        posting=true;
        int version=screen;
        long id=peer;
        status.setText("Sending…");
        run(()->{
            String body=text.isEmpty()?name:text;
            if(uri!=null || pending==null || !body.equals(pending.optString("body")) || pending.has("file_id")) {
                JSONObject request=new JSONObject().put("random_id",random.nextLong()).put("body",body);
                if(uri!=null){
                    byte[] content=bytes(getContentResolver().openInputStream(uri),8388608);
                    JSONObject file=json(http(origin+"/v1/files?name="+encode(name),bearer,content,"application/octet-stream",false));
                    request.put("file_id",file.getString("file_id"));
                }
                if(version!=screen) return;
                pending=request;
            }
            api("chats/"+id,pending);
            pending=null;
            ui(version,()->{posting=false;status.setText(origin);if(text.equals(draft.getText().toString().trim()))draft.setText("");});
        });
    }

    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null || pendingFileScreen!=screen) return;
        Uri uri=data.getData();
        if(!"content".equals(uri.getScheme()))return;
        if(request==PICK){
            String name="attachment";
            try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                if(c!=null && c.moveToFirst() && !c.isNull(0)) name=c.getString(0);
            }
            send(draft.getText().toString().trim(),uri,name);
        }else if(request==SAVE){
            String file=download;
            int version=screen;
            run(()->{
                byte[] content=http(origin+"/v1/files/"+file,bearer,null,null,false);
                try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){out.write(content);}
                ui(version,()->status.setText("Saved"));
            });
        }
    }
}
