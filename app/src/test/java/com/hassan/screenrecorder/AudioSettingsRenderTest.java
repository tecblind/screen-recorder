package com.hassan.screenrecorder;
import static org.junit.Assert.*;
import android.app.*;import android.view.*;import android.widget.*;import android.graphics.*;
import org.junit.*;import org.junit.runner.RunWith;import org.robolectric.*;import org.robolectric.annotation.GraphicsMode;
@RunWith(RobolectricTestRunner.class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AudioSettingsRenderTest {
 private Button find(View v,String prefix){if(v instanceof Button && ((Button)v).getText().toString().startsWith(prefix))return (Button)v;if(v instanceof android.view.ViewGroup){android.view.ViewGroup g=(android.view.ViewGroup)v;for(int i=0;i<g.getChildCount();i++){Button b=find(g.getChildAt(i),prefix);if(b!=null)return b;}}return null;}
 private void render(View v,String name,int h)throws Exception{v.measure(View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));v.layout(0,0,720,h);Bitmap b=Bitmap.createBitmap(720,h,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(b);canvas.drawColor(Color.WHITE);v.draw(canvas);java.io.File f=new java.io.File("build/outputs/ui/"+name);f.getParentFile().mkdirs();try(java.io.FileOutputStream o=new java.io.FileOutputStream(f)){b.compress(Bitmap.CompressFormat.PNG,100,o);}}
 @Test public void sectionAndExplanationsAreVisibleAndChoicesRemainNative()throws Exception{
  SettingsActivity a=Robolectric.buildActivity(SettingsActivity.class).setup().get();View root=a.findViewById(android.R.id.content);
  assertNull(find(root,"مصدر الصوت:"));
  render(root,"settings-c38.png",1500);
  assertFalse(Prefs.micBoost(a));
  Button boost=find(root,"تقوية صوت الميكروفون");assertTrue(boost instanceof CheckBox);boost.performClick();assertTrue(Prefs.micBoost(a));boost.performClick();assertFalse(Prefs.micBoost(a));
  View notification=find(root,"إظهار زر بدء التسجيل");assertNotNull(notification);
  android.widget.ScrollView sc=(android.widget.ScrollView)((android.view.ViewGroup)root).getChildAt(0);
  sc.scrollTo(0,notification.getTop()-200);render(root,"notification-settings-c38.png",1500);
  sc.scrollTo(0,0);
  find(root,"المصدر ونوع الميكروفون").performClick();
  AlertDialog section=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();root=section.getWindow().getDecorView();
  Button source=find(root,"مصدر الصوت:"),mic=find(root,"نوع الميكروفون:");assertNotNull(source);assertNotNull(mic);assertSame(source.getParent(),mic.getParent());
  android.view.ViewGroup group=(android.view.ViewGroup)source.getParent();assertEquals(group.indexOfChild(source)+1,group.indexOfChild(mic));
  assertTrue(group.getChildAt(group.indexOfChild(source)-1).isAccessibilityHeading());
  render(root,"audio-section-c38.png",1500);mic.performClick();AlertDialog d=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
  org.robolectric.shadows.ShadowLooper.idleMainLooper();assertEquals(ListView.CHOICE_MODE_SINGLE,d.getListView().getChoiceMode());assertEquals(4,d.getListView().getAdapter().getCount());
  for(int i=0;i<4;i++){String label=d.getListView().getAdapter().getItem(i).toString();assertTrue(label.startsWith(AudioPipeline.MIC_SOURCE_NAMES[i]+"\n"));assertTrue(label.contains(SettingsActivity.MIC_EXPLANATIONS[i]));}
  render(d.getWindow().getDecorView(),"mic-explanations-c38.png",1500);
 }
 @Test public void notificationButtonUsesExistingConsentActionInsteadOfATile(){
  SettingsActivity a=Robolectric.buildActivity(SettingsActivity.class).setup().get();
  android.app.NotificationManager nm=a.getSystemService(android.app.NotificationManager.class);
  org.robolectric.Shadows.shadowOf(nm).setNotificationsEnabled(true);
  RecorderService.sessionActive=false;
  find(a.findViewById(android.R.id.content),"إظهار زر بدء التسجيل").performClick();
  android.app.Notification n=org.robolectric.Shadows.shadowOf(nm).getNotification(RecorderApp.NOTICE_ID);
  assertNotNull(n);assertEquals("بدء التسجيل",n.actions[0].title.toString());
  android.content.Intent i=org.robolectric.Shadows.shadowOf(n.actions[0].actionIntent).getSavedIntent();
  assertTrue(i.getBooleanExtra(MainActivity.EXTRA_AUTOSTART,false));
  try {a.getPackageManager().getServiceInfo(new android.content.ComponentName(a,RecordingTile.class),0);fail("tile still registered");}catch(android.content.pm.PackageManager.NameNotFoundException expected){}
 }
}
