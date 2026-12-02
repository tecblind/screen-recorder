package com.hassan.screenrecorder;
import static org.junit.Assert.*;
import android.app.*;import android.view.*;import android.widget.*;
import org.junit.*;import org.junit.runner.RunWith;import org.robolectric.*;import org.robolectric.shadows.*;
@RunWith(RobolectricTestRunner.class)
public class SourceMenuRegressionTest {
 private Button find(View v,String prefix){if(v instanceof Button && ((Button)v).getText().toString().startsWith(prefix))return (Button)v;if(v instanceof android.view.ViewGroup){android.view.ViewGroup g=(android.view.ViewGroup)v;for(int i=0;i<g.getChildCount();i++){Button b=find(g.getChildAt(i),prefix);if(b!=null)return b;}}return null;}
 @Test public void repeatedOpeningAndRecreationNeverCrossWiresMenus(){
  org.robolectric.android.controller.ActivityController<SettingsActivity> c=Robolectric.buildActivity(SettingsActivity.class).setup();
  for(int k=0;k<20;k++){
   SettingsActivity a=c.get(); View root=a.findViewById(android.R.id.content);
   find(root,"المصدر ونوع الميكروفون").performClick();
   AlertDialog section=ShadowAlertDialog.getLatestAlertDialog();root=section.getWindow().getDecorView();
   find(root,"مصدر الصوت:").performClick();AlertDialog d=ShadowAlertDialog.getLatestAlertDialog();
   assertEquals(3,d.getListView().getAdapter().getCount());assertEquals("مصدر الصوت",org.robolectric.Shadows.shadowOf(d).getTitle().toString());d.dismiss();
   find(root,"نوع الميكروفون:").performClick();d=ShadowAlertDialog.getLatestAlertDialog();
   assertEquals(4,d.getListView().getAdapter().getCount());assertEquals("نوع الميكروفون",org.robolectric.Shadows.shadowOf(d).getTitle().toString());d.dismiss();
   section.dismiss();if(k==9)c.recreate();
  }
  c.pause().stop().destroy();
 }
}
