package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;

public class SaveSummaryTest {
    @Test public void durations() {
        assertEquals("0 ثانية", SaveSummary.durationText(0));
        assertEquals("5 ثانية", SaveSummary.durationText(4600));
        assertEquals("1 دقيقة", SaveSummary.durationText(60000));
        assertEquals("2 دقيقة و5 ثانية", SaveSummary.durationText(125000));
        assertEquals("61 دقيقة و1 ثانية", SaveSummary.durationText(3661000));
    }
    @Test public void sizes() {
        assertEquals("1 كيلوبايت", SaveSummary.sizeText(10));
        assertEquals("500 كيلوبايت", SaveSummary.sizeText(500 * 1024));
        assertEquals("12.3 ميجابايت", SaveSummary.sizeText((long) (12.3 * 1024 * 1024)));
        assertEquals("250 ميجابايت", SaveSummary.sizeText(250L * 1024 * 1024));
        assertEquals("", SaveSummary.sizeText(-1));
    }
    @Test public void fullTextAndUnknowns() {
        assertEquals("المدة 2 دقيقة و5 ثانية، الحجم 1.0 ميجابايت", SaveSummary.text(125000, 1024 * 1024));
        assertEquals("المدة 5 ثانية", SaveSummary.text(5000, -1));
        assertEquals("", SaveSummary.text(0, 1000));
    }
}
