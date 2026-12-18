package vn.readit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/** Peach slider used by the Sound mix sheet (0–100). */
final class PeachSlider extends View {
    interface Listener {
        void onChanged(int value);
        void onDone(int value);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float trackHeight, thumbRadius;
    private int value = 50;
    private Listener listener;
    private String label = "Âm lượng";

    PeachSlider(Context context) {
        super(context);
        trackHeight = Ui.dp(context, 6);
        thumbRadius = Ui.dp(context, 8.5f);
        setFocusable(true);
        setClickable(true);
    }

    void setLabel(String text) {
        label = text;
        updateDescription();
    }

    void setValue(int percent) {
        value = Math.max(0, Math.min(100, percent));
        invalidate();
        updateDescription();
    }

    int value() { return value; }

    void listener(Listener value) {
        listener = value;
    }

    private void updateDescription() {
        setContentDescription(label + " " + value + " percent");
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec);
        setMeasuredDimension(width, Ui.dp(getContext(), 26));
    }

    @Override protected void onDraw(Canvas canvas) {
        float left = thumbRadius;
        float right = getWidth() - thumbRadius;
        float center = getHeight() / 2f;
        float radius = trackHeight / 2f;
        paint.setColor(Ui.LINE);
        canvas.drawRoundRect(new RectF(left, center - radius, right, center + radius), radius, radius, paint);
        float x = left + (right - left) * value / 100f;
        paint.setColor(Ui.PEACH);
        canvas.drawRoundRect(new RectF(left, center - radius, Math.max(left + trackHeight, x), center + radius),
                radius, radius, paint);
        paint.setColor(Ui.PEACH);
        canvas.drawCircle(x, center, thumbRadius, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                setFromX(event.getX());
                return true;
            case MotionEvent.ACTION_UP:
                setFromX(event.getX());
                if (listener != null) listener.onDone(value);
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (listener != null) listener.onDone(value);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void setFromX(float x) {
        float left = thumbRadius;
        float right = getWidth() - thumbRadius;
        int next = Math.round(Math.max(0f, Math.min(1f, (x - left) / Math.max(1f, right - left))) * 100);
        if (next == value) return;
        value = next;
        invalidate();
        updateDescription();
        if (listener != null) listener.onChanged(value);
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }
}
