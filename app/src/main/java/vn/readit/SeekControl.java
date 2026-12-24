package vn.readit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** Circular rewind/forward control with the seconds drawn inside, as in the design. */
final class SeekControl extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Path head = new Path();
    private final int seconds;
    private final boolean forward;
    private final float size;
    private final int color;
    private final float strokeWidth;
    private final float textSize;
    private final Typeface typeface;
    private final String value;
    private float centerX, centerY, radius;
    private float baseline;
    private float headTipX, headTipY, headLeft, headRight, headDrop;

    SeekControl(Context context, int seconds, boolean forward, int color, View.OnClickListener click) {
        super(context);
        this.seconds = Math.abs(seconds);
        this.forward = forward;
        this.color = color;
        this.size = Ui.dp(context, 40);
        this.strokeWidth = Ui.dp(context, 1.9f);
        this.textSize = Ui.dp(context, 10.5f);
        this.typeface = Ui.sans(context, 800);
        this.value = Integer.toString(this.seconds);
        setOnClickListener(click);
        setClickable(true);
        setFocusable(true);
        setContentDescription(Strings.tr(forward ? R.string.skip_forward : R.string.skip_back, this.seconds));
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(Math.round(size), Math.round(size));
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        centerX = width / 2f;
        centerY = height / 2f;
        radius = Ui.dp(getContext(), 15.5f);
        oval.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius);
        float tipAngle = (float) Math.toRadians(42f);
        headTipX = centerX + radius * (float) Math.cos(tipAngle);
        headTipY = centerY + radius * (float) Math.sin(tipAngle);
        headLeft = Ui.dp(getContext(), 5);
        headRight = Ui.dp(getContext(), 3);
        headDrop = Ui.dp(getContext(), 4);
        head.reset();
        head.moveTo(headTipX, headTipY);
        head.lineTo(headTipX - headLeft, headTipY + headDrop);
        head.lineTo(headTipX + headRight, headTipY + headDrop);
        head.close();
        Paint.FontMetrics metrics = paint.getFontMetrics();
        baseline = centerY - (metrics.ascent + metrics.descent) / 2f;
    }

    @Override protected void onDraw(Canvas canvas) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokeWidth);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(color);
        canvas.save();
        if (forward) canvas.scale(-1f, 1f, centerX, centerY);
        float startAngle = 42f;
        float sweepAngle = 276f;
        canvas.drawArc(oval, startAngle, sweepAngle, false, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(head, paint);
        canvas.restore();
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(typeface);
        paint.setTextSize(textSize);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(value, centerX, baseline, paint);
    }
}
