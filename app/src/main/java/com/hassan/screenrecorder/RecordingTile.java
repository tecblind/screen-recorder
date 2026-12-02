package com.hassan.screenrecorder;
import android.service.quicksettings.*;
import android.content.Intent;
import android.app.PendingIntent;
public final class RecordingTile extends TileService {
    @Override public void onStartListening(){super.onStartListening();Tile t=getQsTile();if(t!=null){t.setLabel(RecorderService.sessionActive?"إيقاف وحفظ التسجيل":"بدء التسجيل");t.setState(RecorderService.sessionActive?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);t.updateTile();}}
    @Override public void onClick(){
        super.onClick();
        if(RecorderService.sessionActive){startService(new Intent(this,RecorderService.class).setAction(RecorderService.ACTION_STOP));return;}
        Intent i=new Intent(this,MainActivity.class).putExtra(MainActivity.EXTRA_AUTOSTART,true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if(android.os.Build.VERSION.SDK_INT>=34)startActivityAndCollapse(PendingIntent.getActivity(this,4505,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(i);
    }
}
