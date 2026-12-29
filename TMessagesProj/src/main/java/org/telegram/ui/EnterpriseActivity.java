package org.telegram.ui;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FlagSecureReason;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.tgnet.EnterpriseConnection;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.OutlineEditText;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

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

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;

/** An alternate login route. Telegram owns the account UI after enrollment. */
public final class EnterpriseActivity extends BaseFragment {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile int screen;
    private LinearLayout panel;
    private TextView status;
    private ButtonWithCounterView submit;
    private EditText initialField;
    private FlagSecureReason secure;
    private SharedPreferences preferences;
    private String origin;
    private boolean files;
    private boolean choosing;
    private interface Work { void run() throws Exception; }

    static TextView link(Context context, int label, Runnable click) {
        TextView view = new TextView(context);
        view.setGravity(Gravity.CENTER);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        view.setTypeface(AndroidUtilities.bold());
        view.setText(getString(label));
        view.setPadding(dp(14), 0, dp(14), 0);
        ThemeBind.textColor(view, Theme.key_windowBackgroundWhiteBlueText);
        view.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_ROUNDRECT_6DP));
        view.setOnClickListener(v -> click.run());
        return view;
    }

    @Override public View createView(Context context) {
        actionBar.setBackButtonImage(0);
        actionBar.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        actionBar.setItemsColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText), false);
        actionBar.setItemsBackgroundColor(getThemedColor(Theme.key_listSelector), false);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1 && onBackPressed(true)) finishFragment();
            }
        });
        // Preserve the previous activity's server preference when upgrading.
        preferences = context.getSharedPreferences("EnterpriseActivity", Context.MODE_PRIVATE);
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(24), dp(12), dp(24), dp(20));
        scroll.addView(panel, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        fragmentView = scroll;
        origin = "https://community.openprojectx.org";
        login();
        return scroll;
    }

    @Override public void onResume() {
        super.onResume();
        AndroidUtilities.requestAdjustResize(getParentActivity(), classGuid);
        if (secure == null) secure = new FlagSecureReason(getParentActivity().getWindow(), () -> true);
        secure.attach();
    }

    @Override public void onBecomeFullyVisible() {
        super.onBecomeFullyVisible();
        if (initialField != null) AndroidUtilities.showKeyboard(initialField);
    }

    @Override public boolean onBackPressed(boolean invoked) {
        if (choosing) return super.onBackPressed(invoked);
        if (invoked) choose();
        return false;
    }

    @Override public void onFragmentDestroy() {
        screen++;
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (secure != null) secure.detach();
        AndroidUtilities.removeAdjustResize(getParentActivity(), classGuid);
        super.onFragmentDestroy();
    }

    private TextView text(String label, int size, int color, int top) {
        TextView view = new TextView(panel.getContext());
        view.setGravity(Gravity.CENTER);
        view.setText(label);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        view.setLineSpacing(dp(2), 1);
        ThemeBind.textColor(view, color);
        panel.addView(view, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, top, 0, 0));
        return view;
    }

    private void page(int title, String description, int animation) {
        screen++;
        layout(title, description, animation);
    }

    private void layout(int title, String description, int animation) {
        if (panel.findFocus() != null) AndroidUtilities.hideKeyboard(panel.findFocus());
        panel.removeAllViews();
        ((ScrollView) fragmentView).scrollTo(0, 0);
        initialField = null;
        submit = null;
        RLottieImageView image = new RLottieImageView(panel.getContext());
        image.setAnimation(animation, 96, 96);
        panel.addView(image, LayoutHelper.createLinear(96, 96));
        image.playAnimation();
        text(getString(title), 20, Theme.key_windowBackgroundWhiteBlackText, 12).setTypeface(AndroidUtilities.bold());
        text(description, 15, Theme.key_windowBackgroundWhiteGrayText, 8);
        status = text("", 14, Theme.key_text_RedRegular, 10);
        status.setVisibility(View.GONE);
    }

    private EditText field(int label, int inputType, int top) {
        OutlineEditText outline = new OutlineEditText(panel.getContext());
        outline.setHint(getString(label));
        panel.addView(outline, LayoutHelper.createLinear(MATCH_PARENT, 58, 0, top, 0, 0));
        EditText edit = outline.getEditText();
        edit.setInputType(InputType.TYPE_CLASS_TEXT | inputType);
        edit.setContentDescription(getString(label));
        edit.setTypeface(Typeface.DEFAULT);
        if (initialField == null) {
            initialField = edit;
            edit.requestFocus();
        }
        return edit;
    }

    private void action(int label, EditText last, Runnable task) {
        submit = new ButtonWithCounterView(panel.getContext(), getResourceProvider());
        submit.setText(getString(label), false);
        submit.setOnClickListener(v -> {
            if (!v.isEnabled()) return;
            status.setVisibility(View.GONE);
            task.run();
        });
        panel.addView(submit, LayoutHelper.createLinear(MATCH_PARENT, 50, 0, 20, 0, 0));
        if (last != null) {
            last.setImeOptions(EditorInfo.IME_ACTION_DONE);
            last.setOnEditorActionListener((v, id, event) -> id == EditorInfo.IME_ACTION_DONE && submit.performClick());
        }
    }

    private void changeServer() {
        panel.addView(link(panel.getContext(), R.string.EnterpriseChangeServer, this::choose),
            LayoutHelper.createLinear(WRAP_CONTENT, 48, 0, 6, 0, 0));
    }

    private void error(String message) {
        if (submit != null) {
            submit.setLoading(false);
            submit.setEnabled(true);
        }
        status.setText(message);
        status.setVisibility(View.VISIBLE);
        ((ScrollView) fragmentView).smoothScrollTo(0, 0);
    }

    private void ui(int version, Runnable task) {
        main.post(() -> { if (screen == version && !isFinishing()) task.run(); });
    }

    private void run(Work task) {
        int version = screen;
        io.execute(() -> {
            if (screen != version) return;
            try { task.run(); }
            catch (Exception ex) {
                ui(version, () -> error(ex instanceof Notice ? ex.getMessage() : getString(R.string.EnterpriseConnectionError)));
            }
        });
    }

    private void choose() {
        if (community && emailCodes) verification(origin,true,null);
        else login();
    }

    private boolean community, emailCodes, phoneCodes;
    private void verification(String server,boolean email,String challenge) {
        boolean verify=challenge!=null;
        page(verify?R.string.OpxVerify:email?R.string.OpxMail:R.string.OpxPhone,
            LocaleController.formatString(verify?R.string.OpxSent:R.string.OpxRegister,server),R.raw.utyan_passcode);
        int version=screen;
        EditText field=field(verify?R.string.OpxCode:email?R.string.OpxAddress:R.string.OpxNumber,
            email?InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,20);
        field.setSaveEnabled(false);
        if(verify) field.setInputType(InputType.TYPE_CLASS_NUMBER);
        else if(!email) field.setInputType(InputType.TYPE_CLASS_PHONE);
        action(verify?R.string.EnterpriseSignIn:R.string.Continue,field,()->{
            String input=field.getText().toString().trim();
            if (input.isEmpty()) return;
            submit.setEnabled(false);
            submit.setLoading(true);
            run(()->{
                JSONObject payload=verify?new JSONObject().put("challenge",challenge).put("code",input)
                    :new JSONObject().put("method",email?"email":"phone").put("address",input);
                try {
                    JSONObject result=json(http(server+"/v1/session/"+(verify?"verify":"code"),null,
                        payload.toString().getBytes(StandardCharsets.UTF_8),"application/json",false));
                    if(verify) enrolled(version,result);
                    else {
                        String ticket=result.getString("challenge");
                        ui(version,()->verification(server,email,ticket));
                    }
                } catch(Notice failure) {
                    ui(version,()->error(getString(verify?R.string.OpxCodeError:R.string.OpxSendError)));
                }
            });
        });
        choosing=!verify && email;
        actionBar.setBackButtonImage(choosing ? 0 : R.drawable.ic_ab_back);
        if (email && !verify && phoneCodes) panel.addView(link(panel.getContext(),R.string.OpxPhone,()->verification(server,false,null)),LayoutHelper.createLinear(WRAP_CONTENT,48));
        panel.addView(link(panel.getContext(),verify?R.string.OpxOther:R.string.CommunityLogin,()->{
            if(verify) verification(server,email,null); else directoryLogin(server);
        }),
            LayoutHelper.createLinear(WRAP_CONTENT,48,0,6,0,0));
        AndroidUtilities.showKeyboard(field);
    }

    private void directoryLogin(String server) {
        if (community) page(R.string.CommunityLogin,LocaleController.formatString(R.string.CommunityInfo, server),R.raw.utyan_passcode);
        else page(R.string.EnterpriseWorkTitle, LocaleController.formatString(R.string.EnterpriseWorkInfo, server), R.raw.utyan_passcode);
        int version = screen;
        EditText name = field(R.string.Username, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 24);
        name.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        EditText password = field(community ? R.string.CommunityKey : R.string.LoginPassword, InputType.TYPE_TEXT_VARIATION_PASSWORD, 12);
        password.setSaveEnabled(false);
        name.setOnEditorActionListener((v, id, event) -> id == EditorInfo.IME_ACTION_NEXT && password.requestFocus());
        action(R.string.EnterpriseSignIn, password, () -> {
            String username = name.getText().toString().trim();
            if (username.isEmpty() || password.length() == 0) {
                error(getString(R.string.EnterpriseMissingFields));
                return;
            }
            final byte[] payload;
            try {
                payload = new JSONObject().put("username", username).put("password", password.getText().toString())
                    .toString().getBytes(StandardCharsets.UTF_8);
            } catch (org.json.JSONException ex) {
                error(getString(R.string.EnterpriseDenied));
                return;
            }
            password.setText("");
            submit.setEnabled(false);
            submit.setLoading(true);
            AndroidUtilities.hideKeyboard(password);
            run(() -> {
                try {
                    enrolled(version, json(http(server + (community ? "/v1/session/community" : "/v1/session/ldap"), null, payload, "application/json", false)));
                } catch (Notice ex) {
                    ui(version, () -> error(getString(R.string.EnterpriseDenied)));
                } finally {
                    java.util.Arrays.fill(payload, (byte) 0);
                }
            });
        });
        if (community && emailCodes) panel.addView(link(panel.getContext(),R.string.OpxMail,()->verification(server,true,null)),LayoutHelper.createLinear(WRAP_CONTENT,48));
        if (community && phoneCodes) panel.addView(link(panel.getContext(),R.string.OpxPhone,()->verification(server,false,null)),LayoutHelper.createLinear(WRAP_CONTENT,48));
        choosing=!emailCodes;
        actionBar.setBackButtonImage(choosing?0:R.drawable.ic_ab_back);
        AndroidUtilities.showKeyboard(name);
    }

    private void enrolled(int version, JSONObject device) throws Exception {
        String token = device.getString("api_token");
        long id = device.getLong("user_id");
        String name = device.getString("display_name");
        long expires = device.getLong("expires_at") * 1000L;
        ui(version, () -> {
            if (!(getParentActivity() instanceof LaunchActivity)) return;
            String failure = EnterpriseConnection.login((LaunchActivity) getParentActivity(), origin, token, id, name, expires, device, files, community);
            if (failure != null) error(failure);
            else preferences.edit().putString("origin", origin).apply();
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
            if ("/v1/session/ldap".equals(uri.getPath())) h.setRequestProperty("X-TG-Device", "persistent");
            if (uri.getPath().startsWith("/v1/session")) h.setRequestProperty("X-TG-Layer", "237");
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
            if (code==404 && "/.well-known/openprojectx".equals(uri.getPath()))
                return http(uri.resolve("/v1/config").toString(),null,null,null,false);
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

    private void login() {
        choosing = true;
        actionBar.setBackButtonImage(0);
        page(R.string.EnterpriseServer, LocaleController.formatString(R.string.EnterpriseCheckServer, origin), R.raw.utyan_private);
        panel.addView(link(panel.getContext(), R.string.Retry, this::login),LayoutHelper.createLinear(WRAP_CONTENT,48));
        int version=screen;
        run(() -> {
            JSONObject config=json(http(origin+"/.well-known/openprojectx",null,null,null,false));
            if (config.optInt("schema_version")!=1 || !"community".equals(config.optString("profile"))
                    || !"community".equals(config.optString("auth"))) throw new Notice("Expected an OpenProjectX community server.");
            ui(version,()->{
                community=true;
                emailCodes=config.optBoolean("email_code");
                phoneCodes=config.optBoolean("phone_code");
                files=config.optBoolean("files");
                if(emailCodes) verification(origin,true,null); else directoryLogin(origin);
            });
        });
    }
}
