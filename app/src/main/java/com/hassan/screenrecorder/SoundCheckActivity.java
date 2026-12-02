package com.hassan.screenrecorder;
import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.widget.*;

/** Real short screen recording, with manual playback judgement, never an audibility claim. */
public final class SoundCheckActivity extends Activity {
    @Override public void onCreate(Bundle b){
        super.onCreate(b); ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(1);
        root.setPadding(24,24,24,24);root.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_RTL);scroll.addView(root);setContentView(scroll);
        root.addView(Ui.label(this,"اختبار الصوت",24));
        root.addView(Ui.label(this,"يسجل الاختبار الشاشة والصوت لمدة 10 ثوانٍ بالمصدر الحالي. تحدث واستخدم TalkBack، ثم شغّل النتيجة وتحقق بنفسك من سماع صوتك والناطق. لا يضمن أندرويد تسجيل صوت TalkBack مباشرة، وقد يلتقطه الميكروفون من مكبر الهاتف مع ضوضاء أو صدى. الاختبار فيديو محفوظ ضمن التسجيلات، وليس تحليلًا لجودة الصوت.",18));
        String uri=getIntent().getStringExtra("uri");
        if(uri!=null){
            Button play=Ui.button(this,"تشغيل الاختبار");play.setOnClickListener(v->{
                Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(uri),"video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try{startActivity(i);}catch(Exception e){Ui.announce(root,"لا يوجد مشغل فيديو متاح");}
            });root.addView(play);
        }
        Button start=Ui.button(this,"بدء اختبار مدته 10 ثوانٍ");start.setOnClickListener(v->{
            if(RecorderService.sessionActive){Ui.announce(root,"أوقف التسجيل الحالي أولًا");return;}
            startActivity(new Intent(this,MainActivity.class).putExtra(MainActivity.EXTRA_AUTOSTART,true).putExtra("sound_check",true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));
        });root.addView(start);
        Button back=Ui.button(this,"رجوع");back.setOnClickListener(v->finish());root.addView(back);
    }
}
