package com.hassan.screenrecorder;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;

/** Plays the sound of one saved recording so the user can listen to a processed result. Sound only, no picture.
 *  One player at a time; starting another stops the first. */
final class ResultPreview {
    private ResultPreview() { }

    private static MediaPlayer player;
    private static String playingUri;

    static synchronized boolean play(Context c, String uri, Runnable onStopped) {
        stop();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            mp.setDataSource(c.getApplicationContext(), Uri.parse(uri));
            mp.setOnPreparedListener(MediaPlayer::start);
            mp.setOnCompletionListener(m -> { stopIf(m); if (onStopped != null) onStopped.run(); });
            mp.setOnErrorListener((m, w, e) -> { stopIf(m); if (onStopped != null) onStopped.run(); return true; });
            player = mp;
            playingUri = uri;
            mp.prepareAsync();
            return true;
        } catch (Exception e) {
            stop();
            return false;
        }
    }

    private static synchronized void stopIf(MediaPlayer m) {
        if (player == m) stop();
        else { try { m.release(); } catch (Exception ignored) { } }
    }

    static synchronized void stop() {
        if (player != null) {
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        playingUri = null;
    }

    static synchronized boolean isPlaying(String uri) { return player != null && uri != null && uri.equals(playingUri); }
}
