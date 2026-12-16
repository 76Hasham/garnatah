package site.garnatah.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** The Nasrid motto in KFGQPC Uthman Taha Naskh: gold gradient, soft glow, slow shine (as on the website). */
public class GoldText extends View {
    private final String text;
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG), glow2 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private LinearGradient shader;
    private float shift;
    private ValueAnimator anim;

    public GoldText(Context c, String text, float sizeSp) {
        super(c);
        this.text = text;
        setLayerType(LAYER_TYPE_SOFTWARE, null);          // blur glow needs software drawing
        Typeface tf = Typeface.SERIF;
        try { tf = c.getResources().getFont(R.font.uthman_taha_naskh); } catch (Exception ignored) {}
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp, c.getResources().getDisplayMetrics());
        for (Paint p : new Paint[]{glow, glow2, gold}) {
            p.setTypeface(tf);
            p.setTextSize(px);
            p.setTextAlign(Paint.Align.CENTER);
        }
        glow.setColor(0x8CFFC85A);
        glow.setMaskFilter(new BlurMaskFilter(px * 0.30f, BlurMaskFilter.Blur.NORMAL));
        glow2.setColor(0x66E6AA32);
        glow2.setMaskFilter(new BlurMaskFilter(px * 0.75f, BlurMaskFilter.Blur.NORMAL));
        setContentDescription("wa-lā ghāliba illā-llāh: There is no victor but God");
    }

    @Override
    protected void onMeasure(int w, int h) {
        Paint.FontMetrics fm = gold.getFontMetrics();
        int pad = (int) (gold.getTextSize() * 0.8f);
        int width = (int) gold.measureText(text) + pad * 2;
        int height = (int) (fm.descent - fm.ascent + gold.getTextSize() * 1.2f);
        setMeasuredDimension(resolveSize(width, w), resolveSize(height, h));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float tw = gold.measureText(text);
        shader = new LinearGradient(0, 0, tw * 2.5f, 0,
                new int[]{0xFF8A6420, 0xFFD4A63A, 0xFFFFF3C4, 0xFFF2C95C, 0xFFB8862B, 0xFF8A6420},
                new float[]{0f, .22f, .45f, .55f, .78f, 1f}, Shader.TileMode.MIRROR);
        gold.setShader(shader);
    }

    @Override
    protected void onDraw(Canvas c) {
        Paint.FontMetrics fm = gold.getFontMetrics();
        float x = getWidth() / 2f;
        float y = getHeight() / 2f - (fm.ascent + fm.descent) / 2f;
        c.drawText(text, x, y, glow2);
        c.drawText(text, x, y, glow);
        if (shader != null) {
            float tw = gold.measureText(text);
            m.setTranslate(x - tw / 2f - shift * tw * 1.5f, 0);
            shader.setLocalMatrix(m);
        }
        c.drawText(text, x, y, gold);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(3500);
        anim.setRepeatMode(ValueAnimator.REVERSE);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> { shift = (float) a.getAnimatedValue(); invalidate(); });
        if (ValueAnimator.areAnimatorsEnabled()) anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (anim != null) anim.cancel();
    }
}
