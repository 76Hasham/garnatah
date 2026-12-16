package site.garnatah.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/** Photo view: pinch / double-tap to zoom, drag to pan, swipe left/right (when not zoomed) to change photo. */
public class ZoomImageView extends ImageView {
    public interface Listener { void onSwipe(boolean next); void onTap(); }

    private final Matrix base = new Matrix(), user = new Matrix(), draw = new Matrix();
    private final ScaleGestureDetector scaler;
    private final GestureDetector gestures;
    private Listener listener;
    private float scale = 1f;
    private static final float MAX = 6f;

    public ZoomImageView(Context c) {
        super(c);
        setScaleType(ScaleType.MATRIX);
        scaler = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float f = Math.max(1f / scale, Math.min(MAX / scale, d.getScaleFactor()));
                scale *= f;
                user.postScale(f, f, d.getFocusX(), d.getFocusY());
                clamp();
                return true;
            }
        });
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { if (listener != null) listener.onTap(); return true; }
            @Override public boolean onDoubleTap(MotionEvent e) {
                float target = scale > 1.05f ? 1f : 2.5f;
                animateTo(target, e.getX(), e.getY());
                return true;
            }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (scale <= 1.01f) return false;
                user.postTranslate(-dx, -dy);
                clamp();
                return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (scale > 1.01f || a == null || listener == null) return false;
                if (Math.abs(vx) > Math.abs(vy) * 1.5f && Math.abs(b.getX() - a.getX()) > getWidth() / 8f) {
                    listener.onSwipe(vx < 0);
                    return true;
                }
                return false;
            }
        });
    }

    public void setListener(Listener l) { listener = l; }
    public boolean zoomed() { return scale > 1.01f; }

    @Override
    public void setImageDrawable(Drawable d) {
        super.setImageDrawable(d);
        reset();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        reset();
    }

    public void reset() {
        Drawable d = getDrawable();
        user.reset();
        scale = 1f;
        if (d == null || getWidth() == 0 || d.getIntrinsicWidth() <= 0) { apply(); return; }
        RectF src = new RectF(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
        RectF dst = new RectF(0, 0, getWidth(), getHeight());
        base.setRectToRect(src, dst, Matrix.ScaleToFit.CENTER);
        apply();
    }

    private void apply() {
        draw.set(base);
        draw.postConcat(user);
        setImageMatrix(draw);
    }

    /** Keeps the photo filling the screen edge-to-edge when zoomed (no empty gaps). */
    private void clamp() {
        Drawable d = getDrawable();
        if (d == null) { apply(); return; }
        draw.set(base);
        draw.postConcat(user);
        RectF r = new RectF(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
        draw.mapRect(r);
        float dx = 0, dy = 0, w = getWidth(), h = getHeight();
        if (r.width() <= w) dx = (w - r.width()) / 2f - r.left;
        else if (r.left > 0) dx = -r.left;
        else if (r.right < w) dx = w - r.right;
        if (r.height() <= h) dy = (h - r.height()) / 2f - r.top;
        else if (r.top > 0) dy = -r.top;
        else if (r.bottom < h) dy = h - r.bottom;
        user.postTranslate(dx, dy);
        apply();
    }

    private void animateTo(float target, float fx, float fy) {
        ValueAnimator a = ValueAnimator.ofFloat(scale, target);
        a.setDuration(220);
        a.addUpdateListener(v -> {
            float s = (float) v.getAnimatedValue();
            float f = s / scale;
            scale = s;
            user.postScale(f, f, fx, fy);
            clamp();
        });
        a.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaler.onTouchEvent(e);
        if (!scaler.isInProgress()) gestures.onTouchEvent(e);
        if (zoomed()) getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }
}
