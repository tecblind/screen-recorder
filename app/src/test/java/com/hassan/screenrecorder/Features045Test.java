package com.hassan.screenrecorder;
import static org.junit.Assert.*;
import android.app.*;
import android.content.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class Features045Test {
    @Before public void reset(){RecorderService.sessionActive=false;RecorderService.listener=null;MainActivity.endInflight();OpState.resetForTest();
        Context c=RuntimeEnvironment.getApplication();for(String p:new String[]{"settings","recordings","trash"})c.getSharedPreferences(p,0).edit().clear().commit();}
    @After public void after(){RecorderService.sessionActive=false;RecorderService.listener=null;}
    private static Button find(View v,String prefix){if(v instanceof Button&&((Button)v).getText().toString().startsWith(prefix))return (Button)v;
        if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){Button b=find(((ViewGroup)v).getChildAt(i),prefix);if(b!=null)return b;}return null;}
    private static void render(Activity a,String name,int height)throws Exception{
        View root=((ViewGroup)a.findViewById(android.R.id.content)).getChildAt(0);
        root.measure(View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.AT_MOST));
        int h=Math.max(1,root.getMeasuredHeight());root.layout(0,0,720,h);
        android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(720,h,android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c=new android.graphics.Canvas(b);c.drawColor(0xffffffff);root.draw(c);
        File dir=new File("build/outputs/ui");dir.mkdirs();try(FileOutputStream o=new FileOutputStream(new File(dir,name))){b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,o);}
    }
    private static RecordingStore.Entry entry(Context c,int id){RecordingStore.Entry e=new RecordingStore.Entry();e.uri="content://media/external/video/media/"+id;e.createdMs=1795680000000L;e.durationMs=12000;RecordingStore.add(c,e);return e;}
    @Test public void trashMoveRestoreAndPersistenceNeverRemovesRegistry(){Context c=RuntimeEnvironment.getApplication();RecordingStore.Entry e=entry(c,1);
        assertTrue(TrashStore.move(c,e.uri));assertTrue(TrashStore.contains(c,e.uri));assertEquals(0,RecordingStore.list(c).size());assertEquals(1,RecordingStore.all(c).size());
        assertFalse(TrashStore.move(c,"content://foreign/x"));assertTrue(TrashStore.restore(c,e.uri));assertEquals(1,RecordingStore.list(c).size());}
    @Test public void chooserMoveIsSingleConfirmationAndNoPermanentDelete()throws Exception{
        Context c=RuntimeEnvironment.getApplication();RecordingStore.Entry e=entry(c,2);
        Activity a=Robolectric.buildActivity(RecordingActivity.class,new Intent().putExtra("uri",e.uri)).setup().get();
        find(a.findViewById(android.R.id.content),"حذف").performClick();
        AlertDialog d=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();assertNotNull(d);
        assertFalse(TrashStore.contains(c,e.uri));d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("entries="+RecordingStore.all(c).size()+" busy="+OpState.busy()+" prefs="+c.getSharedPreferences("trash",0).getAll(),TrashStore.contains(c,e.uri));assertEquals(1,RecordingStore.all(c).size());
        Activity trash=Robolectric.buildActivity(TrashActivity.class).setup().get();render(trash,"trash-045.png",1800);
        find(trash.findViewById(android.R.id.content),"استعادة").performClick();assertFalse(TrashStore.contains(c,e.uri));
    }
    @Test public void fpsAndTonesDefaultsAndSettings()throws Exception{
        Context c=RuntimeEnvironment.getApplication();assertEquals(30,Prefs.frameRate(c));assertTrue(Prefs.tones(c));
        SettingsActivity a=Robolectric.buildActivity(SettingsActivity.class).setup().get();View r=a.findViewById(android.R.id.content);
        find(r,"عدد الإطارات:").performClick();AlertDialog d=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        assertEquals(5,d.getListView().getAdapter().getCount());d.getListView().performItemClick(null,0,0);assertEquals(0,Prefs.frameRate(c));
        assertNotNull(find(r,"اختبار الصوت"));assertNotNull(find(r,"إظهار زر بدء التسجيل"));assertNotNull(find(r,"حفظ الصوت فقط"));
        render(a,"settings-045.png",8000);
    }
    @Test public void soundCheckRequestsTheRealConsentRouteAndExplainsLimit()throws Exception{
        SoundCheckActivity a=Robolectric.buildActivity(SoundCheckActivity.class).setup().get();render(a,"sound-check-045.png",1600);
        find(a.findViewById(android.R.id.content),"بدء اختبار").performClick();Intent i=Shadows.shadowOf(a).getNextStartedActivity();
        assertTrue(i.getBooleanExtra("sound_check",false));assertTrue(i.getBooleanExtra(MainActivity.EXTRA_AUTOSTART,false));
    }
    @Test public void lastShareHiddenUntilRealSavedUriAndRemovedWhenTrashed(){
        Context c=RuntimeEnvironment.getApplication();RecordingStore.Entry e=entry(c,3);
        MainActivity a=Robolectric.buildActivity(MainActivity.class).setup().get();Button b=find(a.findViewById(android.R.id.content),"مشاركة آخر");assertEquals(View.GONE,b.getVisibility());
        c.getSharedPreferences("settings",0).edit().putString("last_saved_uri",e.uri).commit();
        a.onState(RecorderService.STATE_STOPPED,"تم حفظ التسجيل");assertEquals(View.VISIBLE,b.getVisibility());
        TrashStore.move(c,e.uri);a.onState(RecorderService.STATE_STOPPED,"نُقل إلى السلة");assertEquals(View.GONE,b.getVisibility());
    }
    @Test public void savedNotificationShareTargetsTheExactFile() throws Exception {
        RecorderService service=Robolectric.buildService(RecorderService.class).create().get();
        java.lang.reflect.Field field=RecorderService.class.getDeclaredField("outputUri");field.setAccessible(true);
        field.set(service,android.net.Uri.parse("content://media/external/video/media/4505"));
        java.lang.reflect.Method post=RecorderService.class.getDeclaredMethod("postResultNotification",String.class);post.setAccessible(true);
        post.invoke(service,"تم حفظ التسجيل");
        Notification n=Shadows.shadowOf((NotificationManager)service.getSystemService(Context.NOTIFICATION_SERVICE)).getNotification(2);
        assertEquals(1,n.actions.length);assertEquals("مشاركة",n.actions[0].title.toString());
        Intent dest=Shadows.shadowOf(n.actions[0].actionIntent).getSavedIntent();
        assertEquals("content://media/external/video/media/4505",dest.getStringExtra("share_saved_uri"));
    }
    @Test public void soundCheckPlaybackIsPresentAfterSave() throws Exception {
        Activity a=Robolectric.buildActivity(SoundCheckActivity.class,new Intent().putExtra("uri","content://media/external/video/media/4505")).setup().get();
        render(a,"sound-playback-045.png",1600);
        find(a.findViewById(android.R.id.content),"تشغيل الاختبار").performClick();
        Intent i=Shadows.shadowOf(a).getNextStartedActivity();assertEquals(Intent.ACTION_VIEW,i.getAction());assertEquals("video/mp4",i.getType());
    }
    @Test public void audioExportRejectsNonAAC(){assertTrue(AudioExport.supported("audio/mp4a-latm"));assertFalse(AudioExport.supported("audio/opus"));}
    @Test public void backgroundNotificationHasStartAndExpiresIfProcessStops(){
        RecorderApp app=(RecorderApp)RuntimeEnvironment.getApplication();
        MainActivity a=Robolectric.buildActivity(MainActivity.class).setup().get();
        app.onActivityStopped(a);Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
        NotificationManager nm=(NotificationManager)a.getSystemService(Context.NOTIFICATION_SERVICE);
        Notification n=Shadows.shadowOf(nm).getNotification(RecorderApp.NOTICE_ID);assertNotNull(n);assertEquals("بدء التسجيل",n.actions[0].title.toString());assertEquals(60000,n.getTimeoutAfter());
        app.onActivityStarted(a);assertNull(Shadows.shadowOf(nm).getNotification(RecorderApp.NOTICE_ID));
        RecorderApp.close(a);
    }
}
