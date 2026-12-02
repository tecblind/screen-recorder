package com.hassan.screenrecorder;
import static org.junit.Assert.*;import org.junit.Test;
public class MicBoostTest {
 @Test public void quietVoiceDoublesWithoutChangingSampleCount(){short[] x=new short[2048];java.util.Arrays.fill(x,(short)1000);short[] y=new MicBoost(44100).process(x,100);assertEquals(x.length,y.length);for(short v:y)assertEquals(2000,v);assertEquals(1000,x[0]);}
 @Test public void extremePeaksNeverWrapOrExceedCeiling(){MicBoost b=new MicBoost(44100);short[] x={Short.MIN_VALUE,Short.MAX_VALUE,-20000,20000,0};short[] y=b.process(x,200);for(short v:y)assertTrue(Math.abs((int)v)<=MicBoost.CEILING);assertTrue(y[0]<0);assertTrue(y[1]>0);assertEquals(0,y[4]);}
 @Test public void lookaheadReducesGainBeforePeakAndReleaseIsSlow(){MicBoost b=new MicBoost(44100);short[] x=new short[2048];java.util.Arrays.fill(x,(short)1000);x[300]=30000;short[] y=b.process(x,100);assertTrue(y[200]<2000);assertTrue(y[300]<=MicBoost.CEILING);assertTrue(y[301]<1500);assertTrue(y[2047]>y[301]);}
 @Test public void arbitraryTailsAreNotLostAndSilenceStaysSilent(){MicBoost b=new MicBoost(44100);int total=0;for(int n:new int[]{2048,2048,17,1}){short[] y=b.process(new short[n],100);total+=y.length;for(short v:y)assertEquals(0,v);}assertEquals(4114,total);}
 @Test public void peakEnvelopeDoesNotDependOnSignalPolarity(){short[] x=new short[2048],neg=new short[2048];for(int i=0;i<x.length;i++){x[i]=(short)(20000*Math.sin(i*.04));neg[i]=(short)-x[i];}short[] a=new MicBoost(44100).process(x,100),b=new MicBoost(44100).process(neg,100);for(int i=0;i<a.length;i++)assertEquals(a[i],-b[i],1);}
}
