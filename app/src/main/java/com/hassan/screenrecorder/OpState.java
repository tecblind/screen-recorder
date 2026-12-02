package com.hassan.screenrecorder;

import java.util.function.Consumer;

/**
 * Process-wide single-operation gate for the long actions (cleanup delete, silence cut,
 * denoise). Lives in the process, not in an Activity, so a rotation or a re-opened screen
 * can neither start a second operation nor lose the result. One operation at a time:
 * cleanup never runs while a processing job holds a recording, and vice versa.
 */
public final class OpState {
    private OpState() { }

    private static String running;       // null when idle: "cleanup" or "process"
    private static final java.util.Set<String> targets = new java.util.HashSet<>();   // recordings processing jobs read
    private static int count;                // running jobs of the current kind (more than 1 only when parallel is allowed)
    private static String lastMessage = "";
    private static String tag = "";      // which screen action the current/last text belongs to
    private static Consumer<String> listener;

    /** @return true when the caller now owns the gate. */
    public static synchronized boolean begin(String kind, String uri, String actionTag) {
        return begin(kind, uri, actionTag, false);
    }

    /** allowParallel lets a second "process" job start while another "process" job runs. */
    public static synchronized boolean begin(String kind, String uri, String actionTag, boolean allowParallel) {
        if (running != null) {
            if (!(allowParallel && "process".equals(running) && "process".equals(kind))) return false;
            count++;
            if (uri != null) targets.add(uri);
            tag = actionTag == null ? "" : actionTag;
            return true;
        }
        running = kind;
        count = 1;
        targets.clear();
        if (uri != null) targets.add(uri);
        tag = actionTag == null ? "" : actionTag;
        lastMessage = "";
        return true;
    }

    public static synchronized boolean begin(String kind, String uri) { return begin(kind, uri, kind); }

    public static synchronized void end(String finalMessage) {
        if (--count <= 0) {
            count = 0;
            running = null;
            targets.clear();
        }
        post(finalMessage);
    }

    public static synchronized boolean busy() { return running != null; }

    public static synchronized boolean processing(String uri) {
        return "process".equals(running) && uri != null && targets.contains(uri);
    }

    /** Progress or result text; kept so a screen that appears later can still show it. */
    public static synchronized void post(String msg) {
        if (msg == null) return;
        lastMessage = msg;
        if (listener != null) listener.accept(msg);
    }

    public static synchronized String last() { return lastMessage; }

    /** Text only if it belongs to this action; another action's old result is never shown. */
    public static synchronized String lastFor(String actionTag) { return actionTag != null && actionTag.equals(tag) ? lastMessage : ""; }

    public static synchronized boolean isTag(String actionTag) { return actionTag != null && actionTag.equals(tag); }

    public static synchronized void listen(Consumer<String> l) { listener = l; }

    public static synchronized void unlisten(Consumer<String> l) { if (listener == l) listener = null; }

    static synchronized void resetForTest() { running = null; targets.clear(); count = 0; lastMessage = ""; tag = ""; listener = null; }
}
