package com.hassan.screenrecorder;
import static org.junit.Assert.*;
import org.junit.Test;
import java.util.*;
public class MixerDeliveryTest {
 @Test public void offPhaseReaderDeliveredAfterGraceDoesNotLoseTheRestOfEachWindow() {
  int n=2048,sr=44100; long base=1000000;
  Queue<PacedMixer.Chunk> a=new java.util.concurrent.ConcurrentLinkedQueue<>(),b=new java.util.concurrent.ConcurrentLinkedQueue<>();
  List<short[]> out=new ArrayList<>();long[] now={base};
  PacedMixer m=new PacedMixer(a,b,n,sr,()->now[0],(pcm,pts)->out.add(pcm));
  short[] silent=new short[n],voice=new short[n];Arrays.fill(voice,(short)1000);
  // system anchors grid; microphone lags 20ms. Its first chunk exists but the next
  // arrives after the mixer's old 12ms grace, leaving only the 20ms carry at first.
  a.add(new PacedMixer.Chunk(base,silent));b.add(new PacedMixer.Chunk(base+20000,voice));
  now[0]=base+70000;m.pumpOnce();assertEquals(1,out.size());
  a.add(new PacedMixer.Chunk(base+46439,silent));
  now[0]=base+106000;m.pumpOnce();
  assertEquals("must await the off-phase chunk instead of padding its missing end",1,out.size());
  b.add(new PacedMixer.Chunk(base+66439,voice));now[0]=base+114000;m.pumpOnce();
  assertEquals(2,out.size());
  for(short sample:out.get(1)) assertEquals("continuous mic at half mix gain",500,sample);
 }
 @Test public void flushIncludesCarryEvenAfterBothQueuesAreEmpty() {
  Queue<PacedMixer.Chunk> a=new ArrayDeque<>(),b=new ArrayDeque<>();List<short[]> out=new ArrayList<>();
  a.add(new PacedMixer.Chunk(1000000,new short[2048]));short[] d=new short[2048];Arrays.fill(d,(short)1000);
  b.add(new PacedMixer.Chunk(1020000,d));
  PacedMixer m=new PacedMixer(a,b,2048,44100,()->2000000,(pcm,pts)->out.add(pcm));m.flush();
  assertEquals(2,out.size());assertEquals(1000,out.get(1)[0]);
 }
 @Test public void deadSourceWaitRemainsBounded() {
  Queue<PacedMixer.Chunk> a=new ArrayDeque<>(),b=new ArrayDeque<>();List<short[]> out=new ArrayList<>();long[] now={2000000};
  short[] d=new short[2048];Arrays.fill(d,(short)1000);a.add(new PacedMixer.Chunk(1000000,d));
  PacedMixer m=new PacedMixer(a,b,2048,44100,()->now[0],(pcm,pts)->out.add(pcm));m.pumpOnce();assertEquals(1,out.size());
 }
 @Test public void captureChannelLayoutCannotChangeAfterConstruction() throws Exception {
  Class<?> c=Class.forName("com.hassan.screenrecorder.AudioPipeline$PcmSource");
  assertTrue(java.lang.reflect.Modifier.isFinal(c.getDeclaredField("stereo").getModifiers()));
  java.lang.reflect.Constructor<?> ctor=c.getDeclaredConstructor(boolean.class);ctor.setAccessible(true);
  java.lang.reflect.Field f=c.getDeclaredField("stereo");f.setAccessible(true);
  assertTrue(f.getBoolean(ctor.newInstance(true)));assertFalse(f.getBoolean(ctor.newInstance(false)));
 }
}
