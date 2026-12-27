package org.telegram.ui;

import android.app.Activity;
import android.content.Intent;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.tgnet.EnterpriseConnection;
import org.telegram.ui.ActionBar.AlertDialog;

/** Storage Access Framework grants access only to a document selected by the employee. */
final class WorkFiles {
    private static final int PICK = 14301, SAVE = 14302;
    private String pending;
    private int parts;
    private long peer;

    void show(ChatActivity parent, long dialog) {
        peer=dialog;
        int account=parent.getCurrentAccount();
        if (!EnterpriseConnection.hasFiles(account)) {
            Toast.makeText(parent.getContext(),"File sharing is unavailable on this server.",Toast.LENGTH_SHORT).show();
            return;
        }
        EnterpriseConnection.work(account, WorkDirectory.request("files","peer",peer),result->{
            if(parent.getParentActivity()==null || dialog!=peer) return;
            JSONArray rows=result==null?null:result.optJSONArray("items");
            if(rows==null) {
                Toast.makeText(parent.getContext(),"Could not load shared files.",Toast.LENGTH_SHORT).show();
                return;
            }
            String[] names=new String[rows.length()+1];
            names[0]="Send a file or image (up to 128 MB)";
            for(int i=0;i<rows.length();i++) names[i+1]=rows.optJSONObject(i).optString("name");
            parent.showDialog(new AlertDialog.Builder(parent.getContext()).setTitle("Shared files")
                .setItems(names,(d,i)->{
                    Intent intent=new Intent(i==0?Intent.ACTION_OPEN_DOCUMENT:Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType(i==0?"*/*":"application/octet-stream");
                    if(i!=0) {
                        JSONObject item=rows.optJSONObject(i-1);
                        pending=item.optString("id");
                        parts=item.optInt("parts");
                        intent.putExtra(Intent.EXTRA_TITLE,item.optString("name"));
                    }
                    parent.startActivityForResult(intent,i==0?PICK:SAVE);
                }).create());
        });
    }

    boolean result(ChatActivity parent,int code,int status,Intent data) {
        if(code!=PICK && code!=SAVE) return false;
        if(status==Activity.RESULT_OK && data!=null && data.getData()!=null && (code==PICK || pending!=null)) {
            Toast.makeText(parent.getContext(),code==PICK?"Uploading file…":"Saving file…",Toast.LENGTH_SHORT).show();
            EnterpriseConnection.transfer(parent.getCurrentAccount(),peer,data.getData(),code==PICK?null:pending,parts,ok->{
                if(parent.getContext()!=null) Toast.makeText(parent.getContext(),
                    ok?(code==PICK?"File sent":"File saved"):"Transfer failed. Check your connection and the 128 MB limit.",
                    Toast.LENGTH_SHORT).show();
            });
        }
        pending=null;
        return true;
    }
}
