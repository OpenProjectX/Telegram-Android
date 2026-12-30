package org.telegram.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.tgnet.EnterpriseConnection;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.TreeSet;
import java.util.function.Consumer;

/** The picker and the People tab use the same server-side work directory. */
public final class WorkDirectory extends UniversalFragment {
    private final boolean tab;
    private boolean creating, more, busy, failed, space;
    private boolean personal() { return EnterpriseConnection.community(currentAccount); }
    private boolean teams() { return EnterpriseConnection.supportsTeams(currentAccount); }
    private WorkDirectory createWorkspace() { creating=space=true; return this; }
    private int version;
    private String query = "", department = "";
    private final LinkedHashSet<Long> selected = new LinkedHashSet<>();
    private final ArrayList<JSONObject> people = new ArrayList<>(), groups = new ArrayList<>(), hits = new ArrayList<>();
    private final Runnable refresh = () -> load(false);

    public WorkDirectory(boolean tab) { this.tab = tab; }
    public WorkDirectory createGroup() { creating = true; return this; }
    @Override protected CharSequence getTitle() { return tab && !personal() ? "Home" : space ? "New workspace" : creating ? "New group" : personal() ? "Contacts" : "People"; }

    @Override public View createView(Context context) {
        View view = super.createView(context);
        if (tab) {
            actionBar.setBackButtonImage(0);
            listView.setClipToPadding(false);
            listView.setPadding(0,AndroidUtilities.statusBarHeight + org.telegram.ui.ActionBar.ActionBar.getCurrentActionBarHeight(),0,AndroidUtilities.dp(112));
        }
        actionBar.createMenu().addItem(10,R.drawable.outline_header_search)
            .setIsSearchField(true).setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                @Override public void onTextChanged(EditText input) {
                    version++;
                    query = input.getText().toString().trim();
                    AndroidUtilities.cancelRunOnUIThread(refresh);
                    AndroidUtilities.runOnUIThread(refresh,250);
                }
            }).setSearchFieldHint(personal()?"Exact username or message":"Name, work email or message");
        return view;
    }

    @Override public void onResume() { super.onResume(); load(false); }
    @Override public void onFragmentDestroy() {
        version++;
        AndroidUtilities.cancelRunOnUIThread(refresh);
        super.onFragmentDestroy();
    }

    static JSONObject request(String op, Object... args) {
        try {
            JSONObject json = new JSONObject().put("op",op);
            for (int i=0;i<args.length;i+=2) json.put((String)args[i],args[i+1]);
            return json;
        } catch (org.json.JSONException e) { throw new IllegalArgumentException(e); }
    }

    private void call(JSONObject request, Consumer<JSONObject> accept) {
        int generation = version;
        EnterpriseConnection.work(currentAccount, request, data -> {
            if (generation != version || isFinishing() || listView == null) return;
            if (data == null) { failed = true; busy = false; }
            else accept.accept(data);
            listView.adapter.update(true);
        });
    }

    private void add(ArrayList<JSONObject> target, JSONObject data) {
        JSONArray rows = data.optJSONArray("items");
        if (rows != null) for (int i=0;i<rows.length();i++) {
            JSONObject item=rows.optJSONObject(i);
            if (item != null) target.add(item);
        }
    }

    private void load(boolean next) {
        if (listView == null) return;
        version++;
        failed=false;
        busy=true;
        if (!next) {
            people.clear(); groups.clear(); hits.clear();
            if (!creating && department.isEmpty()) {
                if (query.isEmpty()) call(request("groups"), data -> add(groups,data));
                else call(request("search","q",query), data -> add(hits,data));
            }
        }
        long last = people.isEmpty()?0:people.get(people.size()-1).optLong("id");
        call(request("people","q",query,"after",last,"department",department),data -> {
            busy=false;
            add(people,data);
            more=data.optBoolean("more");
        });
        listView.adapter.update(false);
    }

    @Override protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (failed) items.add(UItem.asButton(-1,"Could not load. Tap to retry"));
        if (query.isEmpty()) {
            if (EnterpriseConnection.canCreateGroups(currentAccount)) items.add(UItem.asButton(-2,R.drawable.outline_groups_24,creating ? (space?"Create workspace (":"Create group (")+selected.size()+")" : "New group"));
            if (!creating) {
                if (EnterpriseConnection.hasApps(currentAccount)) items.add(UItem.asButton(-10,"Applications"));
                items.add(UItem.asButton(-5,"Accounts",android.net.Uri.parse(EnterpriseConnection.serverFor(currentAccount)==null?"":EnterpriseConnection.serverFor(currentAccount)).getAuthority()));
                if (teams()) {
                    items.add(UItem.asButton(-6,"Threads"));
                    items.add(UItem.asButton(-7,"Activity"));
                    items.add(UItem.asButton(-9,"Browse channels"));
                    if (EnterpriseConnection.canCreateGroups(currentAccount)) items.add(UItem.asButton(-8,"New workspace"));
                }
            }
            if (!personal()) items.add(UItem.asButton(-3,R.drawable.msg_contacts,"Departments",department.isEmpty()?"All":department));
        }
        if (!groups.isEmpty()) items.add(UItem.asHeader(teams()?"Workspaces and groups":"Groups"));
        for (int i=0;i<groups.size();i++) {
            JSONObject g=groups.get(i);
            String label=g.optString("title");
            if (g.optBoolean("space")) {
                if (g.isNull("parent")) label="▣  "+label;
                else {
                    for(JSONObject parent:groups) if(parent.optLong("peer")==g.optLong("parent")) {
                        label=parent.optString("title")+"  /  #"+label;
                        break;
                    }
                }
            }
            items.add(UItem.asButton(-100-i,label,g.optInt("unread")>0?g.optString("unread"):""));
        }
        items.add(UItem.asHeader(personal()?"Contacts":"People"));
        for (int i=0;i<people.size();i++) {
            JSONObject person=people.get(i);
            String label=person.optString("name");
            String detail=person.optString("department");
            if (!person.optString("handle").isEmpty()) detail+="  @"+person.optString("handle");
            if (creating) items.add(UItem.asUserGroupCheckbox(i+1,label,detail).setChecked(selected.contains(person.optLong("id"))));
            else {
                TLRPC.TL_user colleague = new TLRPC.TL_user();
                colleague.id = person.optLong("id");
                colleague.first_name = label;
                colleague.flags = 3;
                UItem row = UItem.asProfileCell(colleague).setId(i+1);
                row.subtext = detail.trim().isEmpty() ? "Colleague" : detail.trim();
                items.add(row);
            }
        }
        if (busy) items.add(UItem.asShadow("Loading…"));
        else if (more) items.add(UItem.asButton(-4,"Show more"));
        else if (people.isEmpty() && !failed) items.add(UItem.asShadow(personal()?"Search by exact username. Long press to manage contacts.":"No colleagues found"));
        if (!hits.isEmpty()) items.add(UItem.asHeader("Messages"));
        for (int i=0;i<hits.size();i++) {
            JSONObject h=hits.get(i);
            items.add(UItem.asButton(-1000-i,h.optString("name"),h.optString("body")));
        }
    }

    private void departments() {
        call(request("departments"), data -> {
            TreeSet<String> paths = new TreeSet<>();
            JSONArray rows = data.optJSONArray("items");
            if (rows==null) return;
            for (int i=0;i<rows.length();i++) {
                String full=rows.optString(i);
                paths.add(full);
                for(int j=0;j<full.length();j++) if (full.charAt(j)=='/' && j>0) paths.add(full.substring(0,j));
            }
            ArrayList<String> values=new ArrayList<>(paths);
            values.add(0,"All departments");
            showDialog(new AlertDialog.Builder(getContext()).setTitle("Departments")
                .setItems(values.toArray(new String[0]),(d,index)->{
                    department=index==0?"":values.get(index);
                    load(false);
                }).create());
        });
    }

    private void nameGroup() {
        if (selected.isEmpty()) {
            showDialog(new AlertDialog.Builder(getContext()).setMessage("Choose at least one colleague.").setPositiveButton("OK",null).create());
            return;
        }
        EditText title=new EditText(getContext());
        title.setSingleLine(true);
        title.setHint(space?"Workspace name":"Group name");
        title.setTextColor(getThemedColor(org.telegram.ui.ActionBar.Theme.key_dialogTextBlack));
        showDialog(new AlertDialog.Builder(getContext()).setTitle(space?"New workspace":"New group").setView(title)
            .setPositiveButton("Create",(d,which)->{
                String name=title.getText().toString().trim();
                if (!name.isEmpty()) call(request(space?"new_space":"create","title",name,"members",new JSONArray(selected)),
                    result -> open(result.optLong("peer"),name,0,result.optInt("participants",selected.size()+1)));
            }).setNegativeButton("Cancel",null).create());
    }

    private void open(long peer,String name,int message) {
        open(peer,name,message,0);
    }

    private void open(long peer,String name,int message,int count) {
        if (peer==0) return;
        Bundle args=new Bundle();
        if (peer<0) {
            TLRPC.TL_chat chat=new TLRPC.TL_chat();
            chat.id=-peer; chat.title=name; chat.photo=new TLRPC.TL_chatPhotoEmpty(); chat.version=1;
            chat.participants_count=count;
            // A missing rights object means read-only for a modern Telegram group.
            chat.flags |= 1 << 18;
            chat.default_banned_rights = new TLRPC.TL_chatBannedRights();
            chat.default_banned_rights.change_info = true;
            chat.default_banned_rights.invite_users = true;
            chat.default_banned_rights.pin_messages = true;
            getMessagesController().putChat(chat,false);
            args.putLong("chat_id",-peer);
        } else {
            if (getMessagesController().getUser(peer)==null) {
                TLRPC.TL_user user=new TLRPC.TL_user();
                user.flags=3; user.id=peer; user.first_name=name; user.contact=true;
                getMessagesController().putUser(user,false);
            }
            args.putLong("user_id",peer);
        }
        if (message>0) args.putInt("message_id",message);
        presentFragment(new ChatActivity(args),!tab);
    }

    @Override protected void onClick(UItem item,View view,int position,float x,float y) {
        int id=item.id;
        if ((id<=-1000 && -1000-id>=hits.size()) || (id<=-100 && id>-1000 && -100-id>=groups.size())) return;
        if (id==-1) load(false);
        else if (id==-2) {
            if (creating) nameGroup(); else presentFragment(new WorkDirectory(false).createGroup());
        } else if (id==-3) departments();
        else if (id==-4) load(true);
        else if (id==-5) accounts();
        else if (id==-10) presentFragment(new Applications());
        else if (id==-9) activity("browse",0,0);
        else if (id==-6) activity("threads",0,0);
        else if (id==-7) activity("mentions",0,0);
        else if (id==-8) presentFragment(new WorkDirectory(false).createWorkspace());
        else if (id<=-1000) {
            JSONObject hit=hits.get(-1000-id);
            open(hit.optLong("peer"),hit.optString("name"),hit.optInt("id"));
        } else if (id<=-100) {
            JSONObject g=groups.get(-100-id);
            open(g.optLong("peer"),g.optString("title"),0,g.optInt("participants"));
        } else if (id>0 && id<=people.size()) {
            JSONObject p=people.get(id-1);
            long uid=p.optLong("id");
            if (creating) {
                if (!selected.add(uid)) selected.remove(uid);
                listView.adapter.update(true);
            } else open(uid,p.optString("name"),0);
        }
    }

    private void accounts() {
        ArrayList<String> names=new ArrayList<>();
        ArrayList<Integer> slots=new ArrayList<>();
        for(int i=0;i<org.telegram.messenger.UserConfig.MAX_ACCOUNT_DEFAULT_COUNT;i++) {
            String server=EnterpriseConnection.serverFor(i);
            if(server==null) continue;
            slots.add(i);
            names.add((i==currentAccount?"✓  ":"")+org.telegram.messenger.UserConfig.getInstance(i).getCurrentUser().first_name+"  ·  "+android.net.Uri.parse(server).getAuthority());
        }
        if(slots.size()<org.telegram.messenger.UserConfig.MAX_ACCOUNT_DEFAULT_COUNT) names.add("Add account");
        names.add("Notification diagnostics");
        showDialog(new AlertDialog.Builder(getContext()).setTitle("Accounts").setItems(names.toArray(new String[0]),(d,i)->{
            if(i<slots.size()) ((LaunchActivity)getParentActivity()).switchToAccount(slots.get(i),true);
            else if(i<names.size()-1) presentFragment(new EnterpriseActivity());
            else call(request("diagnostics"),v -> showDialog(new AlertDialog.Builder(getContext()).setTitle("Notifications")
                .setMessage("Notifications enabled: "+androidx.core.app.NotificationManagerCompat.from(getContext()).areNotificationsEnabled()+"\nRegistered provider: "+v.optString("provider")+"\nDelivery pending: "+v.optBoolean("pending")+"\nAttempts: "+v.optInt("attempts")+"\nLast ntfy receipt: "+(v.isNull("last_wake")?"None":java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(v.optLong("last_wake")*1000L))))
                .setPositiveButton("OK",null).create()));
        }).create());
    }

    private void activity(String op,long peer,int root) {
        presentFragment(new TeamPage(op,peer,root,"",false,false));
    }

    /** Only actions granted by the server are offered. Recheck every action server-side. */
    public static final class Applications extends UniversalFragment {
        private final ArrayList<JSONObject> rows = new ArrayList<>();
        private int generation;
        private boolean busy, failed, register, more;
        private long cursor;

        @Override protected CharSequence getTitle() { return "Applications"; }
        @Override public void onResume() { super.onResume(); if (!busy) load("list",0,""); }
        @Override public void onFragmentDestroy() { generation++; super.onFragmentDestroy(); }

        private void load(String action, long bot, String value) {
            if (busy || listView == null) return;
            busy = true;
            int version = ++generation;
            JSONObject query = request("apps","action",action,"bot",bot,"value",value);
            EnterpriseConnection.work(currentAccount,query,result -> {
                if (version != generation || isFinishing() || listView == null) return;
                busy = false;
                failed = result == null;
                if (!failed) {
                    if (result.has("token")) {
                        EditText secret = new EditText(getContext());
                        secret.setText(result.optString("token"));
                        secret.setSingleLine(true);
                        secret.setTextColor(getThemedColor(org.telegram.ui.ActionBar.Theme.key_dialogTextBlack));
                        secret.setKeyListener(null);
                        secret.setTextIsSelectable(true);
                        AlertDialog dialog = new AlertDialog.Builder(getContext()).setTitle("Save your bot token")
                            .setMessage("Shown once. Anyone with this token can control the bot. Store it securely.")
                            .setView(secret).setPositiveButton("Done",null).create();
                        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                        showDialog(dialog);
                    }
                    if (!action.equals("list")) {
                        load("list",0,"");
                        if (action.equals("install") && result.optBoolean("installed")) openChat(bot,result.optString("name"));
                        return;
                    }
                    if (bot == 0) rows.clear();
                    register = result.optBoolean("register");
                    more = result.optBoolean("more");
                    JSONArray items = result.optJSONArray("items");
                    if (items != null) for (int i=0;i<items.length();i++) {
                        JSONObject row = items.optJSONObject(i);
                        rows.add(row);
                        cursor = row.optLong("id");
                    }
                }
                listView.adapter.update(true);
            });
        }

        @Override protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
            return false;
        }

        private void openChat(long id,String name) {
            TLRPC.TL_user bot = new TLRPC.TL_user();
            bot.id=id; bot.first_name=name; bot.flags=3 | (1<<14); bot.bot=true; bot.bot_info_version=1;
            getMessagesController().putUser(bot,false);
            Bundle args=new Bundle();
            args.putLong("user_id",id);
            presentFragment(new ChatActivity(args));
        }

        @Override protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
            if (failed) items.add(UItem.asButton(-1,"Request failed. Refresh applications"));
            if (register) items.add(UItem.asButton(-2,"Register a bot"));
            for (int i=0;i<rows.size();i++) {
                JSONObject row=rows.get(i);
                items.add(UItem.asButton(i+1,row.optString("name"),row.optString("status")));
            }
            if (more) items.add(UItem.asButton(-3,"Load more"));
            if (rows.isEmpty() && !failed) items.add(UItem.asShadow(busy?"Loading…":"No applications available"));
        }

        @Override protected void onClick(UItem item, View view, int position, float x, float y) {
            if (busy) return;
            if (item.id == -1 || item.id == -3) { load("list",item.id == -3 ? cursor : 0,""); return; }
            if (item.id == -2) {
                EditText input = new EditText(getContext());
                input.setHint("Example: buildbot");
                input.setSingleLine(true);
                input.setTextColor(getThemedColor(org.telegram.ui.ActionBar.Theme.key_dialogTextBlack));
                showDialog(new AlertDialog.Builder(getContext()).setTitle("Register a bot")
                    .setMessage("Use 5–32 letters, numbers or underscores. Start with a letter and end with bot.")
                    .setView(input).setPositiveButton("Register",(d,w)->load("register",0,input.getText().toString().trim()))
                    .setNegativeButton("Cancel",null).create());
                return;
            }
            if (item.id < 1 || item.id > rows.size()) return;
            JSONObject row = rows.get(item.id-1);
            long id=row.optLong("id");
            String name=row.optString("name");
            if (row.has("requester")) {
                showDialog(new AlertDialog.Builder(getContext()).setTitle("Access request")
                    .setMessage(row.optString("requester")+" requests access to "+name)
                    .setPositiveButton("Approve",(d,w)->load("approve",id,row.optString("user")))
                    .setNegativeButton("Reject",(d,w)->load("reject",id,row.optString("user"))).create());
                return;
            }
            if (row.optBoolean("pending") && !row.optBoolean("owner")) {
                showDialog(new AlertDialog.Builder(getContext()).setTitle(name)
                    .setMessage("Your request is waiting for administrator approval.")
                    .setPositiveButton("OK",null).create());
                return;
            }
            ArrayList<String> labels=new ArrayList<>(), actions=new ArrayList<>();
            if (row.optBoolean("installed")) {
                labels.add("Open chat"); actions.add("open");
                labels.add("Stop bot"); actions.add("stop");
            } else if (!row.optBoolean("pending")) {
                labels.add(row.optBoolean("approval")?"Request access":"Start bot"); actions.add("install");
            }
            if (row.optBoolean("owner")) { labels.add("Replace API token"); actions.add("rotate"); }
            showDialog(new AlertDialog.Builder(getContext()).setTitle(name)
                .setItems(labels.toArray(new String[0]),(d,i)-> {
                    String action=actions.get(i);
                    if (action.equals("open")) { openChat(id,name); return; }
                    String info=action.equals("rotate")?"The previous token and webhook will stop working.":
                        action.equals("stop")?"Stop messages and notifications from this bot?":
                        "This service will receive your account ID, name and messages you send to it. "+row.optString("scopes");
                    showDialog(new AlertDialog.Builder(getContext()).setTitle(labels.get(i)).setMessage(info)
                        .setPositiveButton("Continue",(dialog,w)->load(action,id,"")).setNegativeButton("Cancel",null).create());
                }).setNegativeButton("Close",null).create());
        }
    }

    public static final class TeamPage extends UniversalFragment {
        private final String page,title;
        private final long peer;
        private final int root;
        private final boolean admin,workspace;
        private boolean failed,following,busy;
        private int generation;
        private final ArrayList<JSONObject> rows=new ArrayList<>();

        TeamPage(String page,long peer,int root,String title,boolean admin,boolean workspace) {
            this.page=page; this.peer=peer; this.root=root; this.title=title;
            this.admin=admin; this.workspace=workspace;
        }
        @Override protected CharSequence getTitle() {
            switch(page) {
                case "thread": return "Thread";
                case "threads": return "Threads";
                case "mentions": return "Activity";
                case "browse": return "Browse channels";
                case "invite": return "Add member";
                default: return title;
            }
        }
        @Override public void onResume() { super.onResume(); reload(); }
        @Override public void onFragmentDestroy() { generation++; super.onFragmentDestroy(); }

        private void send(String action,long user,String text,Runnable done) {
            if(busy || listView==null)return;
            busy=true; failed=false;
            int version=++generation;
            JSONObject q=request("team","action",action,"peer",peer,"root",root,"user",user,"q",text);
            EnterpriseConnection.work(currentAccount,q,result->{
                if(version!=generation || isFinishing() || listView==null)return;
                busy=false;
                if(result==null)failed=true;
                else if(done!=null){ done.run(); return; }
                else {
                    following=result.optBoolean("following");
                    rows.clear();
                    JSONArray items=result.optJSONArray("items");
                    if(items!=null)for(int i=0;i<items.length();i++)if(items.optJSONObject(i)!=null)rows.add(items.optJSONObject(i));
                }
                listView.adapter.update(true);
            });
        }
        private void reload(){ send(page,0,"",null); }
        private void prompt(String action,String hint) {
            EditText input=new EditText(getContext());
            input.setHint(hint);
            input.setTextColor(getThemedColor(org.telegram.ui.ActionBar.Theme.key_dialogTextBlack));
            showDialog(new AlertDialog.Builder(getContext()).setTitle(hint).setView(input)
                .setPositiveButton(action.equals("reply")?"Send":"Create",(d,w)->{
                    String text=input.getText().toString().trim();
                    if(!text.isEmpty())send(action,action.equals("reply")?org.telegram.messenger.Utilities.random.nextLong():0,text,
                        action.equals("reply")?this::reload:()->finishFragment());
                }).setNegativeButton("Cancel",null).create());
        }
        @Override protected void fillItems(ArrayList<UItem> items,UniversalAdapter adapter){
            if(failed)items.add(UItem.asButton(-1,"Request failed. Tap to refresh"));
            if(page.equals("members")){
                if(admin)items.add(UItem.asButton(-2,R.drawable.msg_contacts,"Add member"));
                if(admin && workspace)items.add(UItem.asButton(-3,"New channel"));
                items.add(UItem.asHeader("Members"));
            }else if(page.equals("thread")){
                items.add(UItem.asButton(-4,following?"Unfollow thread":"Follow thread"));
                items.add(UItem.asButton(-5,"Reply"));
            }
            for(int i=0;i<rows.size();i++){
                JSONObject r=rows.get(i);
                String detail=r.optString("body",r.optString("role",""));
                if(r.optInt("unread")>0)detail=r.optInt("unread")+" unread · "+detail;
                items.add(UItem.asButton(i+1,r.optString("name"),detail));
            }
            if(rows.isEmpty()&&!failed)items.add(UItem.asShadow(busy?"Loading…":"No items yet"));
        }
        @Override protected void onClick(UItem item,View view,int position,float x,float y){
            int id=item.id;
            if(id==-1)reload();
            else if(id==-2)presentFragment(new TeamPage("invite",peer,0,title,false,false));
            else if(id==-3)showDialog(new AlertDialog.Builder(getContext()).setTitle("Channel visibility").setItems(
                new String[]{"Private · invite only","Organization · anyone can join"},(d,i)->prompt(i==0?"private":"public","Channel name")).create());
            else if(id==-4)send(following?"unfollow":"follow",0,"",this::reload);
            else if(id==-5)prompt("reply","Reply");
            else if(id>0 && id<=rows.size()){
                JSONObject row=rows.get(id-1);
                long user=row.optLong("id");
                String name=row.optString("name");
                if(page.equals("members")){
                    if(!admin || "owner".equals(row.optString("role")))return;
                    boolean manager="manager".equals(row.optString("role"));
                    showDialog(new AlertDialog.Builder(getContext()).setTitle(name).setItems(
                        new String[]{manager?"Remove manager rights":"Make manager","Remove member"},
                        (d,i)->send(i==1?"remove":manager?"demote":"promote",user,"",this::reload)).create());
                }else if(page.equals("invite"))send("add",user,"",()->finishFragment());
                else if(page.equals("browse"))showDialog(new AlertDialog.Builder(getContext()).setTitle(name)
                    .setPositiveButton("Join",(d,w)->send("join",row.optLong("peer"),"",this::reload)).setNegativeButton("Cancel",null).create());
                else if(page.equals("thread")){
                    Bundle args=new Bundle(); args.putLong("chat_id",-peer); args.putInt("message_id",(int)user);
                    presentFragment(new ChatActivity(args));
                }else presentFragment(new TeamPage("thread",row.optLong("peer"),row.optInt("root"),name,false,false));
            }
        }
        @Override protected boolean onLongClick(UItem item,View view,int position,float x,float y){return false;}
    }

    @Override protected boolean onLongClick(UItem item,View view,int position,float x,float y) {
        if (item.id<=-100 && item.id>-1000 && -100-item.id<groups.size()) {
            JSONObject g=groups.get(-100-item.id);
            presentFragment(new TeamPage("members",g.optLong("peer"),0,g.optString("title"),
                g.optBoolean("owner")||g.optBoolean("manager"),g.optBoolean("space")&&g.isNull("parent")));
            return true;
        }
        if (item.id<=0 || item.id>people.size()) return false;
        JSONObject p=people.get(item.id-1);
        if(personal()){
            showDialog(new AlertDialog.Builder(getContext()).setTitle(p.optString("name"))
                .setItems(new String[]{"Add contact","Remove contact"},(d,index)->call(request("contact","user",p.optLong("id"),"remove",index==1),ok->load(false))).create());
            return true;
        }
        StringBuilder info=new StringBuilder();
        for(String key:new String[]{"title","department","email","handle"}) {
            String value=p.optString(key);
            if(!value.isEmpty()) info.append(value).append('\n');
        }
        showDialog(new AlertDialog.Builder(getContext()).setTitle(p.optString("name")).setMessage(info.toString().trim())
            .setPositiveButton("Message",(d,w)->open(p.optLong("id"),p.optString("name"),0)).setNegativeButton("Close",null).create());
        return true;
    }
}
