package vn.readit;

import static vn.readit.Strings.tr;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.function.Consumer;

/** Small peach switch matching the Sound mix sheet. */
final class MixSwitch extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean checked = true;
    private String label;
    private Consumer<Boolean> listener;

    MixSwitch(Context context) {
        super(context);
        label = tr(R.string.common_lower_music);
        setClickable(true);
        setFocusable(true);
        setChecked(checked);
    }

    void setLabel(String value) {
        label = value;
        setChecked(checked);
    }

    void setChecked(boolean value) {
        checked = value;
        setContentDescription(label);
        if (android.os.Build.VERSION.SDK_INT >= 30) setStateDescription(tr(checked ? R.string.on : R.string.off));
        invalidate();
    }

    boolean isChecked() { return checked; }

    void listener(Consumer<Boolean> value) {
        listener = value;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(resolveSize(Ui.dp(getContext(), 43), widthMeasureSpec),
                resolveSize(Ui.dp(getContext(), 25), heightMeasureSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        float width = Math.min(getWidth(), Ui.dp(getContext(), 43));
        float height = Math.min(getHeight(), Ui.dp(getContext(), 25));
        float left = (getWidth() - width) / 2f;
        float top = (getHeight() - height) / 2f;
        paint.setColor(checked ? Ui.PEACH : Ui.LINE);
        canvas.drawRoundRect(left, top, left + width, top + height, height / 2f, height / 2f, paint);
        float radius = Math.max(0f, height / 2f - Ui.dp(getContext(), 4));
        float cx = left + (checked ? width - height / 2f : height / 2f);
        paint.setColor(checked ? Ui.PEACH_INK : Ui.MUTED);
        canvas.drawCircle(cx, top + height / 2f, radius, paint);
    }

    @Override public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(android.widget.Switch.class.getName());
        info.setCheckable(true);
        info.setChecked(checked);
    }

    @Override public boolean performClick() {
        if (!isEnabled()) return false;
        setChecked(!checked);
        super.performClick();
        if (listener != null) listener.accept(checked);
        return true;
    }
}
