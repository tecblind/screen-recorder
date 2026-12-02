package com.hassan.screenrecorder;

import java.util.Locale;

/** How the user's own picture is placed on the video frame. Pure and unit-tested. FIT shows the whole
 *  picture (bars where it does not fill), FILL covers the frame and crops. Zoom 1 to 4, offsets are
 *  percent of the frame (-100..100), positive x moves right, positive y moves down. */
public final class PicturePlan {
    public static final double MIN_ZOOM = 1, MAX_ZOOM = 4;

    public static final class Invalid extends IllegalArgumentException {
        public Invalid(String m) { super(m); }
    }

    public final boolean fill;
    public final double zoom, offX, offY, scale, left, top;
    public final int frameW, frameH, imgW, imgH;

    private PicturePlan(boolean fill, double zoom, double offX, double offY, int fw, int fh, int iw, int ih) {
        this.fill = fill; this.zoom = zoom; this.offX = offX; this.offY = offY;
        frameW = fw; frameH = fh; imgW = iw; imgH = ih;
        double base = fill ? Math.max(fw / (double) iw, fh / (double) ih) : Math.min(fw / (double) iw, fh / (double) ih);
        scale = base * zoom;
        double l = (fw - iw * scale) / 2 + offX / 100.0 * fw;
        double t = (fh - ih * scale) / 2 + offY / 100.0 * fh;
        if (fill || iw * scale >= fw) l = Math.min(0, Math.max(fw - iw * scale, l));
        if (fill || ih * scale >= fh) t = Math.min(0, Math.max(fh - ih * scale, t));
        left = l; top = t;
    }

    public static double parse(String text) { return SpeedPlan.parse(text); }

    public static PicturePlan of(boolean fill, double zoom, double offX, double offY, int fw, int fh, int iw, int ih) {
        if (fw <= 0 || fh <= 0) throw new Invalid("مقاس الفيديو غير معروف");
        if (iw <= 0 || ih <= 0) throw new Invalid("مقاس الصورة غير معروف");
        if (!(zoom >= MIN_ZOOM && zoom <= MAX_ZOOM)) throw new Invalid("التكبير من 1 إلى 4");
        if (!(offX >= -100 && offX <= 100) || !(offY >= -100 && offY <= 100)) throw new Invalid("الإزاحة من -100 إلى 100");
        return new PicturePlan(fill, zoom, offX, offY, fw, fh, iw, ih);
    }

    /** Share of the picture that stays visible inside the frame, 0..1. FILL crops, FIT shows all unless zoomed. */
    public double visibleShare() {
        double vw = Math.min(frameW, left + imgW * scale) - Math.max(0, left);
        double vh = Math.min(frameH, top + imgH * scale) - Math.max(0, top);
        if (vw <= 0 || vh <= 0) return 0;
        return Math.min(1, (vw * vh) / (imgW * scale * imgH * scale));
    }

    public String readBack(long durationUs) { return readBack(PictureRange.of("", durationUs)); }

    public String readBack(PictureRange range) {
        return "ستُنشأ نسخة جديدة فيها صورتك بدل صورة الشاشة " + range.describe() + ". "
                + (fill ? "تملأ الصورة الشاشة مع قص الجزء الزائد" : "تظهر الصورة كاملة وقد تحيط بها حواف سوداء")
                + ". التكبير " + String.format(Locale.US, "%.1f", zoom)
                + "، الإزاحة أفقي " + Math.round(offX) + " ورأسي " + Math.round(offY)
                + ". الظاهر من الصورة حوالي " + Math.round(visibleShare() * 100) + " بالمئة. يُنسخ الصوت دون تغيير ويبقى الأصل دون تغيير.";
    }
}
