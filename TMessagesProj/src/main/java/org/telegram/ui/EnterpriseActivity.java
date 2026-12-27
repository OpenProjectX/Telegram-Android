package org.telegram.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

/** Server selection and enterprise sign-in only. LaunchActivity owns all post-login UI. */
public final class EnterpriseActivity extends Activity {
    private EnterpriseStyle style;
    private String tab;
    private LinearLayout header;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private LinearLayout panel;
    private TextView status;
    private String origin;
    private volatile int screen;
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
        io.shutdownNow();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        navigateBack();
    }

    private void navigateBack() {
        if (tab == null) finish();
        else choose();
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
        int inset = dp(20);
        panel.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(inset,i.getSystemWindowInsetTop(),inset,i.getSystemWindowInsetBottom());
            return i.consumeSystemWindowInsets();
        });
        ScrollView form=new ScrollView(this);
        form.setFillViewport(true);
        form.addView(panel);
        setContentView(form);
        header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(56));
        icon(header,style.back,"Back",this::navigateBack);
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
        tab=null;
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
            if (code==401) throw new Notice("Access denied or session expired. Go back and sign in again.");
            if (code<200 || code>=300) throw new Notice("Request failed (HTTP "+code+").");
            return bytes(h.getInputStream(),8388608);
        } finally {h.disconnect();}
    }

    private static String encode(String s) throws Exception {return URLEncoder.encode(s,"UTF-8");}
    private static JSONObject json(byte[] data) throws Exception {
        return new JSONObject(new String(data,StandardCharsets.UTF_8));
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

    private void enrolled(int version,JSONObject device) throws Exception {
        String session=device.getString("api_token");
        long id=device.getLong("user_id");
        String name=device.getString("display_name");
        long expires=device.getLong("expires_at")*1000L;
        ui(version,()->{
            LaunchActivity parent=LaunchActivity.instance;
            if (parent==null || parent.isFinishing()) {finish();return;}
            String error=org.telegram.tgnet.EnterpriseConnection.login(parent,origin,session,id,name,expires);
            if (error!=null) {status.setText(error);return;}
            getPreferences(MODE_PRIVATE).edit().putString("origin",origin).apply();
            finish();
        });
    }

    private void directoryLogin(String selectedOrigin) {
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
                    enrolled(version,json(result));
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
            JSONObject config=json(http(selectedOrigin+"/v1/config",null,null,null,false));
            if(version!=screen)return;
            String method=config.optString("auth","oidc");
            if ("ldap".equals(method)) {
                ui(version,()->directoryLogin(selectedOrigin));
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
                enrolled(version,device);
                return;
            }
            throw new Notice("Sign-in expired or was declined. Change server to try again.");
        });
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

}
