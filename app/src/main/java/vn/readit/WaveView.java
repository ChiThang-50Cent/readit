package vn.readit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;
import java.util.function.Consumer;

/** Interactive waveform: real cached narration amplitudes, with a draggable playhead. */
final class WaveView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float[] levels = new float[0];
    private float progress;
    private boolean dragging;
    private float dragFraction;
    private Consumer<Float> seek;
    private final float barWidth;
    private final int height;
    private final float railInset, railStroke, progressStroke, minBarHeight, barRange,
            playheadInset, playheadRadius;

    WaveView(Context context) {
        super(context);
        height = Ui.dp(context, 50);
        barWidth = Math.max(Ui.dp(context, 2), 2.7f * context.getResources().getDisplayMetrics().density);
        railInset = Ui.dp(context, 1);
        railStroke = Ui.dp(context, 2);
        progressStroke = Ui.dp(context, 2.5f);
        minBarHeight = Ui.dp(context, 4);
        barRange = Math.max(0, height - Ui.dp(context, 12));
        playheadInset = Ui.dp(context, 4);
        playheadRadius = Ui.dp(context, 2.5f);
        setClickable(true);
        setFocusable(true);
        setContentDescription(Strings.tr(R.string.position_in_chapter));
    }

    void setLevels(float[] values) {
        levels = values == null ? new float[0] : values;
        invalidate();
    }

    void setProgress(float value) {
        progress = clampFraction(value);
        if (!dragging) invalidate();
    }

    void onSeek(Consumer<Float> callback) {
        seek = callback;
    }

    @Override public CharSequence getAccessibilityClassName() {
        return SeekBar.class.getName();
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 100f, progress * 100f));
        if (isEnabled() && seek != null) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
            if (progress > 0f) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            if (progress < 1f) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        }
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId()
                && args != null && args.containsKey(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)) {
            return seekTo(args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) / 100f);
        }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return seekTo(progress + 0.05f);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return seekTo(progress - 0.05f);
        return super.performAccessibilityAction(action, args);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && seekTo(progress + 0.05f)) return true;
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && seekTo(progress - 0.05f)) return true;
        return super.onKeyDown(keyCode, event);
    }

    private boolean seekTo(float fraction) {
        if (!isEnabled() || seek == null || !Float.isFinite(fraction)) return false;
        float target = clampFraction(fraction);
        setProgress(target);
        seek.accept(target);
        return true;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override protected void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        float center = height / 2f;
        float shown = dragging ? dragFraction : progress;

        // Honest continuous rail: always visible, even before any narration is cached.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(railStroke);
        paint.setColor(0xff414045);
        canvas.drawLine(railInset, center, width - railInset, center, paint);
        paint.setStrokeWidth(progressStroke);
        paint.setColor(Ui.PEACH);
        canvas.drawLine(railInset, center, Math.max(railInset, width * shown),
                center, paint);

        // Real cached narration bars only. Missing positions stay empty; no invented samples.
        if (levels.length > 0) {
            float gap = Math.max(1f, (width - levels.length * barWidth) / Math.max(1, levels.length - 1));
            float x = 0f;
            for (int i = 0; i < levels.length; i++) {
                float level = levels[i];
                if (level > 0.015f) {
                    float barHeight = Math.max(minBarHeight, minBarHeight + level * barRange);
                    paint.setColor((i + 0.5f) / levels.length <= shown ? Ui.PEACH : Ui.DIM);
                    canvas.drawLine(x + barWidth / 2f, center - barHeight / 2f,
                            x + barWidth / 2f, center + barHeight / 2f, paint);
                }
                x += barWidth + gap;
            }
        }

        float playhead = width * shown;
        paint.setColor(0xffffffff);
        paint.setStrokeWidth(railStroke);
        canvas.drawLine(playhead, playheadInset, playhead, height - playheadInset, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(playhead, center, playheadRadius, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                dragging = true;
                dragFraction = clamp(event.getX());
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                dragFraction = clamp(event.getX());
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) return false;
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                seekTo(clamp(event.getX()));
                invalidate();
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) return false;
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    private float clamp(float x) {
        return clampFraction(x / Math.max(1, getWidth()));
    }

    private static float clampFraction(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
