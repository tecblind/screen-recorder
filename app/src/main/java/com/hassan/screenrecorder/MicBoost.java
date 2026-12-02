package com.hassan.screenrecorder;

/** Optional microphone-only 2x boost, with 5ms in-chunk peak lookahead and 100ms release.
 * No samples are held, dropped, inserted or re-timed. At chunk boundaries the immediate
 * attack still guarantees the ceiling, but no prediction beyond that chunk is claimed. */
final class MicBoost {
    static final int CEILING = 29204; // about -1 dBFS, PCM peak only (not a true-peak guarantee)
    private final int look;
    private final double release;
    private double limiterGain = 1;
    MicBoost(int sampleRate) {
        look = Math.max(1, sampleRate / 200);
        release = 1 - Math.exp(-1.0 / (sampleRate * 0.1));
    }
    short[] process(short[] pcm, int manualPercent) {
        short[] out = new short[pcm.length];
        double multiplier = Math.max(50, Math.min(200, manualPercent)) / 100.0 * 2;
        // Monotonic deque gives a sliding future-peak envelope in linear time.
        int[] deque = new int[pcm.length]; int head=0,tail=0,next=0;
        for(int i=0;i<pcm.length;i++) {
            int end=Math.min(pcm.length,i+look);
            while(next<end){int peak=Math.abs((int)pcm[next]);while(tail>head && Math.abs((int)pcm[deque[tail-1]])<=peak)tail--;deque[tail++]=next++;}
            while(head<tail && deque[head]<i)head++;
            double peak=head<tail?Math.abs((int)pcm[deque[head]])*multiplier:0;
            double target=peak>CEILING?CEILING/peak:1;
            if(target<limiterGain)limiterGain=target;
            else limiterGain+=(target-limiterGain)*release;
            double value=pcm[i]*multiplier*limiterGain;
            out[i]=(short)Math.round(Math.max(-CEILING,Math.min(CEILING,value)));
        }
        return out;
    }
}
