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
    private EnterpriseStyle style;
    private String tab;
    private long expiresAt;
    private LinearLayout header;
    private String history;
    private boolean signingOut;
    private final Handler expiry = new Handler(Looper.getMainLooper());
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
        style = new EnterpriseStyle();
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::navigateBack);
        }
        choose();
    }

    @Override protected void onDestroy() {
        screen++;
        main.removeCallbacksAndMessages(null);
        expiry.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        navigateBack();
    }

    private void navigateBack() {
        if (signingOut) return;
        if (bearer == null) {
            if (tab == null) finish();
            else choose();
        } else if (peer != 0 || !"Chats".equals(tab)) list();
        else moveTaskToBack(true);
    }

    @Override protected void onResume() {
        super.onResume();
        if (bearer != null && System.currentTimeMillis() >= expiresAt) expired();
    }

    private void expired() {
        expiry.removeCallbacksAndMessages(null);
        bearer = null;
        choose();
        status.setText("Session expired. Continue to sign in again.");
    }

    private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density * n); }

    private void page(String title) {
        screen++;
        main.removeCallbacksAndMessages(null);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(style.background);
        View focus = getCurrentFocus();
        if (focus != null) ((android.view.inputmethod.InputMethodManager)
                getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(focus.getWindowToken(),0);
        panel.setFocusableInTouchMode(true);
        panel.requestFocus();
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(style.dark ? 0 :
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        getWindow().setStatusBarColor(style.background);
        getWindow().setNavigationBarColor(style.background);
        int inset = bearer == null ? dp(20) : 0;
        panel.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(inset,i.getSystemWindowInsetTop(),inset,i.getSystemWindowInsetBottom());
            return i.consumeSystemWindowInsets();
        });
        if (bearer==null) {
            ScrollView form=new ScrollView(this);
            form.setFillViewport(true);
            form.addView(panel);
            setContentView(form);
        } else setContentView(panel);
        header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(56));
        if (peer != 0 || bearer == null) icon(header,style.back,"Back",this::navigateBack);
        else header.setPadding(dp(20),0,dp(8),0);
        if (peer != 0) avatar(header,peer,title,38);
        TextView heading = text(header, title, 21);
        heading.setSingleLine();
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        status = text(panel, "", 14);
        status.setTextColor(style.muted);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(12),dp(8),dp(12),dp(8));
        status.setVisibility(View.GONE);
        status.addTextChangedListener(new Watcher() {
            public void afterTextChanged(android.text.Editable s) {
                status.setVisibility(s.length()==0 ? View.GONE : View.VISIBLE);
            }
        });
    }

    private abstract static class Watcher implements android.text.TextWatcher {
        public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
        public void onTextChanged(CharSequence s,int start,int before,int count) {}
    }

    private GradientDrawable rounded(int color,int radius) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private void clickable(View v,Runnable task) {
        v.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf((style.accent & 0xffffff)|0x22000000),
            null,new android.graphics.drawable.ColorDrawable(Color.WHITE)));
        v.setOnClickListener(ignored -> task.run());
    }

    private ImageButton icon(LinearLayout parent,int res,String label,Runnable task) {
        ImageButton b=new ImageButton(this);
        b.setImageResource(res);
        b.setContentDescription(label);
        b.setColorFilter(style.accent);
        clickable(b,task);
        parent.addView(b,dp(48),dp(48));
        return b;
    }

    private void avatar(LinearLayout parent,long id,String title,int size) {
        ImageView v=new ImageView(this);
        v.setScaleType(ImageView.ScaleType.FIT_XY);
        v.setImageDrawable(style.avatar(id,title,dp(size*2/5)));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(size),dp(size));
        lp.rightMargin=dp(12);
        parent.addView(v,lp);
    }

    private EditText input(String hint) {
        EditText field=new EditText(this);
        field.setHint(hint);
        field.setHintTextColor(style.muted);
        field.setTextColor(style.text);
        field.setBackgroundTintList(android.content.res.ColorStateList.valueOf(style.accent));
        field.setMinimumHeight(dp(52));
        return field;
    }

    private TextView text(LinearLayout layout,String label,int size) {
        TextView v = new TextView(this);
        v.setTextColor(style.text);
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
        bg.setColor(style.button);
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
        run(work,null);
    }

    private void run(Work work,Runnable reconnect) {
        int version = screen;
        io.execute(() -> {
            if (version!=screen) return;
            try { work.run(); }
            catch (Exception ex) {
                ui(version, () -> {
                    if (ex instanceof SessionExpired) {expired();return;}
                    if (reconnect!=null && !(ex instanceof Notice)) {
                        status.setText("Connecting…");
                        main.postDelayed(()->{if (screen==version) reconnect.run();},5000);
                        return;
                    }
                    posting=false;
                    status.setText(ex instanceof Notice ? ex.getMessage() : "Connection failed. Check the address, certificate and network.");
                });
            }
        });
    }

    static final class SessionExpired extends IOException {}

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
        tab=null;
        directory.clear();
        snapshot=null;
        pending=null;
        draft=null;
        history=null;
        page("Custom server");
        status.setText("Use your organization’s server. Official Telegram stays separate.");
        EditText address=input("https://chat.example.org");
        address.setSingleLine(true);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setText(getPreferences(MODE_PRIVATE).getString("origin",""));
        panel.addView(address);
        text(panel,"Only connect to servers you trust. Your organization can access messages and files. Never enter a Telegram login code here.",15);
        Button next=action(panel,"Continue",() -> {
            try {origin=server(address.getText().toString());}
            catch (Notice e) {status.setText(e.getMessage());return;}
            login();
        });
        done(address,next);
    }

    private void done(EditText field,Button button) {
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setOnEditorActionListener((v,id,event)->button.isEnabled() && button.performClick());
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
            if (code==401 && auth!=null && uri.getPath().equals("/v1/dialogs")) throw new SessionExpired();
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
        long until=device.getLong("expires_at")*1000L;
        ui(version,() -> {
            bearer=session;
            expiresAt=until;
            expiry.postDelayed(this::expired,Math.max(0,until-System.currentTimeMillis()));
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
        EditText name=input("Username");
        name.setSingleLine(true);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        panel.addView(name);
        EditText password=input("Work password");
        password.setSingleLine(true);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSaveEnabled(false);
        panel.addView(password);
        Button submit=action(panel,"Sign in",() -> {});
        done(password,submit);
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
            status.setText("Signing in…");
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
        option(panel,"Change server",this::choose).setGravity(Gravity.CENTER);
    }

    private void login() {
        tab="Login";
        page("Organization sign-in");
        status.setText("Checking "+origin);
        option(panel,"Change server",this::choose).setGravity(Gravity.CENTER);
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
        if (signingOut) return;
        signingOut=true;
        expiry.removeCallbacksAndMessages(null);
        page("Signing out…");
        int version=screen;
        run(() -> {
            try {api("logout",new JSONObject());}
            finally {ui(version,()->{bearer=null;finish();});}
        });
    }

    private void list() {
        home("Chats");
    }

    private void home(String selected) {
        peer=0;
        tab=selected;
        draft=null;
        history=null;
        page(tab);
        boolean chats="Chats".equals(tab);
        boolean settings="Settings".equals(tab);
        ScrollView view=new ScrollView(this);
        LinearLayout entries=scroll(view);
        if (settings) {
            LinearLayout account=new LinearLayout(this);
            account.setGravity(Gravity.CENTER_VERTICAL);
            account.setPadding(dp(16),dp(16),dp(16),dp(20));
            entries.addView(account);
            avatar(account,me,"Account",56);
            LinearLayout details=new LinearLayout(this);
            details.setOrientation(LinearLayout.VERTICAL);
            account.addView(details);
            text(details,Uri.parse(origin).getHost(),18).setTypeface(Typeface.DEFAULT_BOLD);
            text(details,"Account "+me,14).setTextColor(style.muted);
            option(entries,"Sign out",()->new AlertDialog.Builder(this).setTitle("Sign out?")
                .setMessage("Disconnect from "+origin+" on this device?")
                .setNegativeButton("Cancel",null).setPositiveButton("Sign out",(d,i)->logout()).show())
                .setTextColor(0xffe05252);
        } else {
            EditText search=input("Search");
            search.setVisibility(View.GONE);
            search.setSingleLine();
            panel.addView(search,2);
            icon(header,style.search,"Search",()->{
                if (search.getVisibility()==View.VISIBLE) {
                    search.setText("");
                    search.setVisibility(View.GONE);
                    keyboard(search,false);
                } else {
                    search.setVisibility(View.VISIBLE);
                    keyboard(search,true);
                }
            });
            search.addTextChangedListener(new Watcher() {
                public void afterTextChanged(android.text.Editable s) {
                    render(entries,search);
                    view.scrollTo(0,0);
                }
            });
            if (chats) {
                FrameLayout layer=new FrameLayout(this);
                panel.removeView(view);
                panel.addView(layer,new LinearLayout.LayoutParams(-1,0,1));
                layer.addView(view,new FrameLayout.LayoutParams(-1,-1));
                view.setClipToPadding(false);
                view.setPadding(0,0,0,dp(80));
                ImageButton pencil=new ImageButton(this);
                pencil.setImageResource(style.compose);
                pencil.setColorFilter(Color.WHITE);
                pencil.setContentDescription("New message");
                pencil.setElevation(dp(4));
                pencil.setBackground(rounded(style.button,28));
                pencil.setOnClickListener(v->home("Contacts"));
                FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(56),dp(56),Gravity.BOTTOM|Gravity.END);
                lp.setMargins(dp(16),dp(16),dp(16),dp(16));
                layer.addView(pencil,lp);
            }
            snapshot=null;
            more=false;
            status.setText("Loading…");
            load(entries,search,0);
        }
        View divider=new View(this);
        divider.setBackgroundColor(style.divider);
        panel.addView(divider,-1,1);
        LinearLayout tabs=row();
        nav(tabs,"Chats",style.chats);
        nav(tabs,"Contacts",style.contacts);
        nav(tabs,"Settings",style.settings);
    }

    private void keyboard(EditText field,boolean show) {
        android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)
            getSystemService(INPUT_METHOD_SERVICE);
        if (show) {
            field.requestFocus();
            keyboard.showSoftInput(field,0);
        } else keyboard.hideSoftInputFromWindow(field.getWindowToken(),0);
    }

    private void nav(LinearLayout tabs,String label,int res) {
        TextView item=text(tabs,label,12);
        item.setLayoutParams(new LinearLayout.LayoutParams(0,dp(62),1));
        item.setGravity(Gravity.CENTER);
        item.setSelected(label.equals(tab));
        int color=item.isSelected()?style.accent:style.muted;
        android.graphics.drawable.Drawable drawable=getResources().getDrawable(res).mutate();
        drawable.setTint(color);
        drawable.setBounds(0,0,dp(25),dp(25));
        item.setCompoundDrawables(null,drawable,null,null);
        item.setCompoundDrawablePadding(dp(2));
        item.setTextColor(color);
        clickable(item,()->home(label));
    }

    private TextView option(LinearLayout entries,String label,Runnable task) {
        TextView item=text(entries,label,16);
        item.setTextColor(style.accent);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(20),0,dp(20),0);
        item.setMinimumHeight(dp(52));
        clickable(item,task);
        return item;
    }

    private String time(long seconds,boolean date) {
        if (seconds<=0) return "";
        long millis=seconds*1000L;
        java.text.DateFormat fmt=date && !android.text.format.DateUtils.isToday(millis)
            ? android.text.format.DateFormat.getDateFormat(this)
            : android.text.format.DateFormat.getTimeFormat(this);
        return fmt.format(new java.util.Date(millis));
    }

    private void render(LinearLayout entries,EditText search) {
        String query=search.getText().toString();
        entries.removeAllViews();
        boolean contacts="Contacts".equals(tab);
        if (contacts && query.isEmpty() && !directory.isEmpty()) {
            TextView group=option(entries,"New group or channel",this::create);
            android.graphics.drawable.Drawable image=getResources().getDrawable(style.group).mutate();
            image.setTint(style.accent);
            group.setCompoundDrawablesWithIntrinsicBounds(image,null,null,null);
            group.setCompoundDrawablePadding(dp(18));
        }
        int shown=0;
        for(JSONObject d:directory) {
            long id=d.optLong("peer");
            String title=d.optString("title");
            if (contacts && id<0 || !contacts && id>0 && d.optInt("last")==0 && query.isEmpty()) continue;
            if (!title.toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT))) continue;
            shown++;
            LinearLayout line=new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(12),dp(9),dp(14),dp(9));
            entries.addView(line);
            clickable(line,()->chat(d));
            avatar(line,id,title,52);
            LinearLayout info=new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            line.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView name=text(info,title,17);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setPadding(0,0,0,dp(3));
            name.setSingleLine();
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            String preview=contacts?"Send a message":d.isNull("preview")?d.optString("kind"):
                (d.optLong("sender")==me?"You: ":"")+d.optString("preview");
            TextView body=text(info,preview,15);
            body.setTextColor(style.muted);
            body.setPadding(0,0,0,0);
            body.setSingleLine();
            body.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (!contacts) {
                LinearLayout meta=new LinearLayout(this);
                meta.setOrientation(LinearLayout.VERTICAL);
                meta.setGravity(Gravity.END);
                line.addView(meta);
                text(meta,time(d.optLong("sent_at"),true),12).setTextColor(style.muted);
                if (d.optInt("unread")>0) {
                    TextView badge=text(meta,d.optString("unread"),13);
                    badge.setBackground(rounded(style.button,12));
                    badge.setTextColor(Color.WHITE);
                    badge.setGravity(Gravity.CENTER);
                    badge.setMinWidth(dp(22));
                    badge.setPadding(dp(6),dp(2),dp(6),dp(2));
                }
            }
            View rule=new View(this);
            rule.setBackgroundColor(style.divider);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,1);
            lp.leftMargin=dp(76);
            entries.addView(rule,lp);
        }
        if (more) option(entries,"Load more",()->{
            if (!more) return;
            more=false;
            load(entries,search,directory.size());
        });
        if (shown==0) {
            TextView empty=text(entries,!query.isEmpty()?"No results":contacts?"No contacts yet":"No chats yet",21);
            empty.setGravity(Gravity.CENTER);
            empty.setTypeface(Typeface.DEFAULT_BOLD);
            empty.setPadding(dp(20),dp(90),dp(20),dp(6));
            if (query.isEmpty()) {
                TextView hint=text(entries,contacts?"Colleagues appear here after they sign in to "+Uri.parse(origin).getHost()+".":"Choose a contact to start a conversation.",15);
                hint.setGravity(Gravity.CENTER);
                hint.setPadding(dp(32),dp(4),dp(32),dp(10));
                hint.setTextColor(style.muted);
                if (!contacts) option(entries,"Start messaging",()->home("Contacts")).setGravity(Gravity.CENTER);
            }
        }
    }

    private boolean more;
    private String snapshot;
    private void load(LinearLayout entries,EditText search,int offset) {
        int version=screen;
        if (offset==0 && !hasWindowFocus() && snapshot!=null) {
            main.postDelayed(()->load(entries,search,0),2000);
            return;
        }
        run(() -> {
            JSONObject result=api("dialogs?after="+offset,null);
            JSONArray dialogs=result.getJSONArray("dialogs");
            ui(version,() -> {
                status.setText("");
                more=result.optBoolean("more");
                if (!more && offset==0) {
                    main.postDelayed(()->load(entries,search,0),8000);
                    String next=dialogs.toString();
                    if (next.equals(snapshot)) return;
                    snapshot=next;
                }
                if(offset==0) directory.clear();
                for(int n=0;n<dialogs.length();n++) directory.add(dialogs.optJSONObject(n));
                render(entries,search);
            });
        },()->load(entries,search,offset));
    }

    private void create() {
        ArrayList<Long> ids=new ArrayList<>();
        ArrayList<String> names=new ArrayList<>();
        for (JSONObject d:directory) if(d.optLong("peer")>0) {
            ids.add(d.optLong("peer"));names.add(d.optString("title")+" #"+d.optLong("peer"));
        }
        if (ids.isEmpty()) {status.setText("A colleague must sign in before you can create a group.");return;}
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
        peer=dialog.optLong("peer");
        page(dialog.optString("title"));
        history=null;
        pending=null; posting=false;
        ScrollView view=new ScrollView(this);
        LinearLayout messages=scroll(view);
        view.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            style.dark ? new int[]{0xff172532,0xff14202b} : new int[]{0xffcedfcd,0xffdce9d2,0xffbacec8}));
        messages.setPadding(dp(9),dp(8),dp(9),dp(8));
        if(dialog.optBoolean("writable")) {
            LinearLayout actions=row();
            actions.setGravity(Gravity.CENTER_VERTICAL);
            draft=input("Message");
            draft.setMaxLines(4);
            draft.setBackground(null);
            draft.setPadding(dp(14),dp(8),dp(4),dp(8));
            actions.addView(draft,new LinearLayout.LayoutParams(0,-2,1));
            if (files) icon(actions,style.attach,"Attach",() -> {
                pendingFileScreen=screen;
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),PICK);
            }).setColorFilter(style.muted);
            icon(actions,style.send,"Send",() -> send(draft.getText().toString().trim(),null,null));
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
                if ("Connecting…".contentEquals(status.getText())) status.setText("");
                if (end>last) run(()->api("chats/"+id+"/read",new JSONObject().put("through",end)));
                main.postDelayed(()->refresh(version,id,view,messages,end),2000);
                String snapshot=rows.toString();
                if(snapshot.equals(history)) return;
                boolean bottom=history==null || !view.canScrollVertically(1);
                history=snapshot;
                messages.removeAllViews();
                for(int i=0;i<rows.length();i++){
                    JSONObject m=rows.optJSONObject(i);
                    boolean own=m.optLong("sender")==me;
                    LinearLayout bubble=new LinearLayout(this);
                    bubble.setOrientation(LinearLayout.VERTICAL);
                    bubble.setBackground(rounded(own?style.outgoing:style.incoming,16));
                    bubble.setPadding(dp(12),dp(7),dp(12),dp(5));
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
                    lp.setMargins(own?dp(48):0,dp(2),own?0:dp(48),dp(2));
                    lp.gravity=own?Gravity.RIGHT:Gravity.LEFT;
                    messages.addView(bubble,lp);
                    if(!own && id<0) text(bubble,m.optString("name"),14).setTextColor(style.accent);
                    TextView body=text(bubble,m.optString("body"),16);
                    body.setPadding(0,0,0,0);
                    int fg=own?style.outText:style.inText;
                    body.setTextColor(fg);
                    body.setTextIsSelectable(true);
                    String ticks=own?(m.optBoolean("seen")?"  ✓✓":"  ✓"):"";
                    TextView stamp=text(bubble,time(m.optLong("sent_at"),false)+ticks,12);
                    stamp.setGravity(Gravity.RIGHT);
                    stamp.setPadding(0,dp(2),0,0);
                    stamp.setTextColor((fg&0xffffff)|0x99000000);
                    if (!m.isNull("file_id")) action(bubble,"Save "+m.optString("filename"),()->{
                        download=m.optString("file_id");
                        pendingFileScreen=screen;
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
                            .putExtra(Intent.EXTRA_TITLE,m.optString("filename")),SAVE);
                    });
                }
                if(bottom && end!=last) view.post(()->view.fullScroll(View.FOCUS_DOWN));
            });
        },()->refresh(version,id,view,messages,last));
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
            ui(version,()->{posting=false;status.setText("");if(text.equals(draft.getText().toString().trim()))draft.setText("");});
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
