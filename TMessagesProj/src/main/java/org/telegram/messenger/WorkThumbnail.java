package org.telegram.messenger;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;
import android.view.View;
import org.telegram.tgnet.EnterpriseConnection;
import java.lang.ref.WeakReference;

/** An inline preview is looked up by the authenticated viewer's peer and message ID.
 * Message text never supplies a URL or an object key. */
public final class WorkThumbnail extends ReplacementSpan {
    private final int size;
    private WeakReference<View> host;
    private WeakReference<Bitmap> image;
    private long retry;
    private static final android.util.LruCache<WorkThumbnail,Bitmap> cache =
        new android.util.LruCache<WorkThumbnail,Bitmap>(8*1024*1024) {
            @Override protected int sizeOf(WorkThumbnail span, Bitmap b) { return b.getAllocationByteCount(); }
        };

    private WorkThumbnail(int width) {
        size=Math.min(AndroidUtilities.dp(160),Math.max(AndroidUtilities.dp(60),width));
    }

    public static CharSequence format(MessageObject m,CharSequence text) {
        if(!EnterpriseConnection.hasFiles(m.currentAccount) || m.getId()<=0 ||
                text==null || !text.toString().startsWith("🖼 ")) return text;
        SpannableStringBuilder s=new SpannableStringBuilder(text);
        for(ReplacementSpan span:s.getSpans(0,2,ReplacementSpan.class)) s.removeSpan(span);
        s.replace(2,3,"\n");
        s.setSpan(new WorkThumbnail(m.getMaxMessageTextWidth()),0,2,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    public static void bind(MessageObject m,View cell) {
        if(m==null || !(m.messageText instanceof Spanned) || m.messageText.length()<2 ||
                m.messageText.charAt(0)!='\ud83d') return;
        for(WorkThumbnail span:((Spanned)m.messageText).getSpans(0,2,WorkThumbnail.class)) {
            span.host=new WeakReference<>(cell);
            if(cache.get(span)!=null || span.retry>android.os.SystemClock.elapsedRealtime()) continue;
            span.retry=android.os.SystemClock.elapsedRealtime()+30000;
            EnterpriseConnection.preview(m.currentAccount,m.getDialogId(),m.getId(),b->{
                cache.put(span,b);
                span.image=new WeakReference<>(b);
                View v=span.host.get();
                if(v!=null) v.invalidate();
            });
        }
    }

    public static void clear() { cache.evictAll(); }

    @Override public int getSize(Paint paint,CharSequence text,int start,int end,Paint.FontMetricsInt fm) {
        if(fm!=null) { fm.top=fm.ascent=-size; fm.descent=fm.bottom=0; }
        return size;
    }

    @Override public void draw(Canvas canvas,CharSequence text,int start,int end,float x,int top,int y,int bottom,Paint paint) {
        Bitmap bitmap=image==null?null:image.get();
        if(bitmap==null) {
            canvas.drawText("🖼",x,y,paint);
            return;
        }
        float scale=(float)size/Math.max(bitmap.getWidth(),bitmap.getHeight());
        float w=scale*bitmap.getWidth(),h=scale*bitmap.getHeight();
        float left=x+(size-w)/2,upper=y-size+(size-h)/2;
        canvas.drawBitmap(bitmap,null,new RectF(left,upper,left+w,upper+h),new Paint(Paint.FILTER_BITMAP_FLAG));
    }
}
