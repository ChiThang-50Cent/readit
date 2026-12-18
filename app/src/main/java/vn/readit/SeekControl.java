package vn.readit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Circular rewind/forward control with the seconds drawn inside, as in the design. */
final class SeekControl extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int seconds;
    private final boolean forward;
    private final float size;
    private final int color;

    SeekControl(Context context, int seconds, boolean forward, int color, View.OnClickListener click) {
        super(context);
        this.seconds = Math.abs(seconds);
        this.forward = forward;
        this.color = color;
        this.size = Ui.dp(context, 40);
        setOnClickListener(click);
        setClickable(true);
        setFocusable(true);
        setContentDescription((forward ? "Tiến " : "Lùi ") + this.seconds + " giây");
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(Math.round(size), Math.round(size));
    }

    @Override protected void onDraw(Canvas canvas) {
        float centerX = getWidth() / 2f;
        float centerY = getHeight() / 2f;
        float radius = Ui.dp(getContext(), 15.5f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(getContext(), 1.9f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(color);
        canvas.save();
        if (forward) canvas.scale(-1f, 1f, centerX, centerY);
        RectF oval = new RectF(centerX - radius, centerY - radius, centerX + radius, centerY + radius);
        float startAngle = 42f;
        float sweepAngle = 276f;
        canvas.drawArc(oval, startAngle, sweepAngle, false, paint);
        float endAngle = (float) Math.toRadians(startAngle);
        float tipX = centerX + radius * (float) Math.cos(endAngle);
        float tipY = centerY + radius * (float) Math.sin(endAngle);
        android.graphics.Path head = new android.graphics.Path();
        head.moveTo(tipX, tipY);
        head.lineTo(tipX - Ui.dp(getContext(), 5), tipY + Ui.dp(getContext(), 4));
        head.lineTo(tipX + Ui.dp(getContext(), 3), tipY + Ui.dp(getContext(), 4));
        head.close();
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(head, paint);
        canvas.restore();
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(Ui.sans(getContext(), 800));
        paint.setTextSize(Ui.dp(getContext(), 10.5f));
        paint.setTextAlign(Paint.Align.CENTER);
        String value = Integer.toString(seconds);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baseline = centerY - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(value, centerX, baseline, paint);
    }
}
