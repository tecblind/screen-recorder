package com.hassan.screenrecorder;
import android.app.*;
import android.os.Bundle;
import android.widget.*;

/** Explicit recovery, with no timed/automatic permanent deletion. */
public final class TrashActivity extends Activity {
    private LinearLayout root;
    private TextView status;
    @Override public void onCreate(Bundle b) { super.onCreate(b); rebuild(); }
    private void rebuild() {
        ScrollView scroll=new ScrollView(this); root=new LinearLayout(this); root.setOrientation(1);
        root.setPadding(24,24,24,24);root.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_RTL);
        scroll.addView(root);setContentView(scroll);
        root.addView(Ui.label(this,"سلة المحذوفات",24));
        status=Ui.label(this,"التسجيلات هنا مخفية من قائمة التطبيق فقط. تبقى في المعرض وتستهلك المساحة. لا حذف تلقائي. الاستعادة تعيدها للقائمة، والحذف النهائي يحرر المساحة ولا يمكن التراجع عنه.",18);
        root.addView(status);
        int n=0;
        for(RecordingStore.Entry e:RecordingStore.all(this)) {
            if(!TrashStore.contains(this,e.uri))continue;
            n++;root.addView(Ui.label(this,MainActivity.formatWhen(e.createdMs),18));
            Button restore=Ui.button(this,"استعادة التسجيل");
            restore.setContentDescription("استعادة: "+MainActivity.formatWhen(e.createdMs));
            restore.setOnClickListener(v->{if(TrashStore.restore(this,e.uri))rebuild();else say("تعذرت الاستعادة");});root.addView(restore);
            Button del=Ui.button(this,"حذف نهائي");
            del.setContentDescription("حذف نهائي: "+MainActivity.formatWhen(e.createdMs));
            del.setOnClickListener(v->new AlertDialog.Builder(this).setMessage("حذف هذا التسجيل نهائيًا؟ "+MainActivity.formatWhen(e.createdMs)+". لا يمكن التراجع.")
                .setPositiveButton("حذف نهائي",(d,w)->remove(e.uri)).setNegativeButton("إلغاء",null).show());root.addView(del);
        }
        if(n==0)root.addView(Ui.label(this,"السلة فارغة",18));
        Button back=Ui.button(this,"رجوع");back.setOnClickListener(v->finish());root.addView(back);
    }
    private void remove(String uri) {
        if(RecorderService.sessionActive || OpState.busy()){say("انتظر انتهاء التسجيل أو المعالجة");return;}
        PickRecordingActivity.DeleteResult r=PickRecordingActivity.permanentlyDeleteOne(this,uri);
        if(r==PickRecordingActivity.DeleteResult.DELETED||r==PickRecordingActivity.DeleteResult.ABSENT){
            RecordingStore.remove(this,uri);TrashStore.restore(this,uri);rebuild();say("تم الحذف النهائي");
        }else say("تعذر الحذف النهائي. بقي التسجيل في السلة");
    }
    private void say(String s){status.setText(s);Ui.announce(status,s);}
}
