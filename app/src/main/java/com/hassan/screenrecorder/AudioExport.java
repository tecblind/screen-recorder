package com.hassan.screenrecorder;
import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Copies the encoded AAC track, never alters or deletes the source video. */
public final class AudioExport {
    static boolean supported(String mime) { return "audio/mp4a-latm".equals(mime); }
    public static Uri export(Context c, Uri source) throws Exception {
        MediaExtractor ex=new MediaExtractor(); Uri out=null;MediaMuxer mux=null;
        try(ParcelFileDescriptor in=c.getContentResolver().openFileDescriptor(source,"r")) {
            if(in==null)throw new IOException("تعذرت قراءة التسجيل");
            ex.setDataSource(in.getFileDescriptor());int chosen=-1;MediaFormat fmt=null;
            for(int i=0;i<ex.getTrackCount();i++){MediaFormat f=ex.getTrackFormat(i);String m=f.getString(MediaFormat.KEY_MIME);
                if(m!=null&&m.startsWith("audio/")){if(!supported(m))throw new IOException("صيغة الصوت غير مدعومة للتصدير دون تحويل");chosen=i;fmt=f;break;}}
            if(chosen<0)throw new IOException("لا يحتوي التسجيل على مسار صوتي");
            ex.selectTrack(chosen);
            ContentValues cv=new ContentValues();cv.put(MediaStore.Audio.Media.DISPLAY_NAME,"ScreenRecorder-audio-"+System.currentTimeMillis()+".m4a");
            cv.put(MediaStore.Audio.Media.MIME_TYPE,"audio/mp4");cv.put(MediaStore.Audio.Media.RELATIVE_PATH,"Music/Screen Recorder");cv.put(MediaStore.Audio.Media.IS_PENDING,1);
            out=c.getContentResolver().insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,cv);
            if(out==null)throw new IOException("تعذر إنشاء الملف الصوتي");
            long count=0;
            try(ParcelFileDescriptor fd=PostProcessor.openOutRw(c,out)) {
                if(fd==null)throw new IOException("تعذرت كتابة الملف الصوتي");
                mux=new MediaMuxer(fd.getFileDescriptor(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                int track=mux.addTrack(fmt);mux.start();
                int cap=1024*1024;
                if(fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE))cap=Math.max(cap,fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                if(cap>16*1024*1024)throw new IOException("حجم الحزمة الصوتية غير مدعوم");
                ByteBuffer buf=ByteBuffer.allocate(cap); MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();long base=-1;
                while(true){buf.clear();int size=ex.readSampleData(buf,0);if(size<0)break;
                    if(size>cap)throw new IOException("الحزمة الصوتية أكبر من الحد المدعوم");
                    long pts=ex.getSampleTime();if(base<0)base=pts;
                    info.set(0,size,Math.max(0,pts-base),ex.getSampleFlags());mux.writeSampleData(track,buf,info);count++;ex.advance();}
                if(count==0)throw new IOException("المسار الصوتي فارغ");
                mux.stop();mux.release();mux=null;
            }
            cv=new ContentValues();cv.put(MediaStore.Audio.Media.IS_PENDING,0);
            if(c.getContentResolver().update(out,cv,null,null)<1)throw new IOException("تعذر إظهار الملف الصوتي");
            return out;
        }catch(Exception e){
            if(mux!=null)try{mux.release();}catch(Exception ignored){}
            if(out!=null)try{c.getContentResolver().delete(out,null,null);}catch(Exception ignored){}
            throw e;
        }finally{ex.release();}
    }
}
