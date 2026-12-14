package vn.readit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Programmatic view helpers shared by every screen. */
final class Ui {
    static final int BG = 0xff0d1422, PANEL = 0xff1a2438, PANEL2 = 0xff24314c, TEXT = 0xfff4f2fb,
            MUTED = 0xffaab6cf, SKY = 0xffb9c9ff, GOLD = 0xffffcf9a, LINE = 0xff33415f,
            RED = 0xffff9b9b, GREEN = 0xff9fe0b0;
    static final int THEME_DARK = 0, THEME_AMOLED = 1, THEME_LIGHT = 2, THEME_SEPIA = 3;

    private Ui() {}

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    static LinearLayout row(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    static TextView text(Context context, String value, float size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(dp(context, 3), 1.05f);
        return view;
    }

    static TextView title(Context context, String value, float size) {
        TextView view = text(context, value, size, TEXT);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    static TextView serif(Context context, String value, float size, int color) {
        TextView view = text(context, value, size, color);
        view.setTypeface(Typeface.SERIF);
        return view;
    }

    static TextView button(Context context, String value, int icon, boolean primary, View.OnClickListener click) {
        int ink = primary ? BG : SKY;
        TextView button = text(context, value, 15, ink);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(context, 48));
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10));
        if (icon != 0) {
            android.graphics.drawable.Drawable drawable = context.getDrawable(icon).mutate();
            drawable.setTint(ink);
            drawable.setBounds(0, 0, dp(context, 18), dp(context, 18));
            button.setCompoundDrawables(drawable, null, null, null);
            button.setCompoundDrawablePadding(dp(context, 8));
        }
        button.setBackground(ripple(context, primary ? GOLD : PANEL, primary ? 14 : 14));
        button.setOnClickListener(click);
        button.setFocusable(true);
        return button;
    }

    static TextView pill(Context context, String value, int color, View.OnClickListener click) {
        TextView view = text(context, value, 13, color);
        view.setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6));
        view.setBackground(background(context, PANEL2, 20));
        view.setOnClickListener(click);
        return view;
    }

    static GradientDrawable background(Context context, int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radius));
        return drawable;
    }

    static GradientDrawable outlined(Context context, int color, int stroke, int radius) {
        GradientDrawable drawable = background(context, color, radius);
        drawable.setStroke(dp(context, 1), stroke);
        return drawable;
    }

    static RippleDrawable ripple(Context context, int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x44ffffff),
                background(context, color, radius), background(context, Color.WHITE, radius));
    }

    static ImageButton icon(Context context, int drawable, String description, int color, int sizeDp,
                            View.OnClickListener click) {
        ImageButton button = new ImageButton(context);
        button.setImageResource(drawable);
        button.setContentDescription(description);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));
        button.setColorFilter(color);
        button.setBackground(ripple(context, Color.TRANSPARENT, 28));
        button.setOnClickListener(click);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp)));
        return button;
    }

    static EditText field(Context context, String hint, String value) {
        EditText field = new EditText(context);
        field.setHint(hint);
        field.setText(value);
        field.setTextSize(15);
        field.setTextColor(TEXT);
        field.setHintTextColor(MUTED);
        field.setBackground(outlined(context, PANEL, LINE, 12));
        field.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        field.setMinHeight(dp(context, 48));
        return field;
    }

    static View divider(Context context) {
        View view = new View(context);
        view.setBackgroundColor(LINE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        params.topMargin = dp(context, 12);
        params.bottomMargin = dp(context, 12);
        view.setLayoutParams(params);
        return view;
    }

    static void add(LinearLayout parent, View child, int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(parent.getContext(), topMarginDp);
        parent.addView(child, params);
    }

    static void add(LinearLayout parent, View child, int widthDp, int heightDp, int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(parent.getContext(), widthDp),
                dp(parent.getContext(), heightDp));
        params.topMargin = dp(parent.getContext(), topMarginDp);
        parent.addView(child, params);
    }

    static void flexible(LinearLayout parent, View child) {
        parent.addView(child, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    static ScrollView scroll(Context context, View content) {
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.addView(content);
        return scroll;
    }

    static View spacer(Context context, int heightDp) {
        Space space = new Space(context);
        space.setLayoutParams(new LinearLayout.LayoutParams(1, dp(context, heightDp)));
        return space;
    }

    static View flexibleSpace(Context context) {
        Space space = new Space(context);
        space.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        return space;
    }

    static void toast(Context context, String message) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show();
    }

    static String time(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        long hours = seconds / 3600, minutes = (seconds % 3600) / 60;
        if (hours > 0) return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds % 60);
        return String.format(Locale.ROOT, "%d:%02d", minutes, seconds % 60);
    }

    static String size(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.2f GB", bytes / 1073741824.0);
        if (bytes >= 1024L * 1024) return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        return String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0);
    }

    static String money(double value) {
        return String.format(Locale.ROOT, "$%.4f", value);
    }

    static String speed(float value) {
        if (Math.abs(value - Math.rint(value)) < 0.001f) return (int) Math.rint(value) + "×";
        String text = String.format(Locale.ROOT, "%.2f", value);
        while (text.endsWith("0")) text = text.substring(0, text.length() - 1);
        if (text.endsWith(".")) text = text.substring(0, text.length() - 1);
        return text + "×";
    }

    static int themeBackground(Context context) {
        switch (theme(context)) {
            case THEME_AMOLED: return 0xff000000;
            case THEME_LIGHT: return 0xfff7f2e7;
            case THEME_SEPIA: return 0xfff0e2c6;
            default: return BG;
        }
    }

    static int themeText(Context context) {
        switch (theme(context)) {
            case THEME_LIGHT:
            case THEME_SEPIA: return 0xff201d18;
            default: return 0xfff2f0fa;
        }
    }

    static int theme(Context context) {
        return context.getSharedPreferences("ui", 0).getInt("theme", THEME_DARK);
    }

    // ---------------------------------------------------------------------- covers

    static View cover(Context context, Library.BookRow book, int widthDp, int heightDp, int radiusDp) {
        FrameLayout frame = new FrameLayout(context);
        frame.setBackground(background(context, PANEL2, radiusDp));
        frame.setClipToOutline(true);
        if (book.cover != null && !book.cover.isEmpty()) {
            File file = new File(context.getFilesDir(), book.cover);
            if (file.isFile()) {
                Bitmap bitmap = decode(file, dp(context, widthDp), dp(context, heightDp));
                if (bitmap != null) {
                    ImageView image = new ImageView(context);
                    image.setImageBitmap(bitmap);
                    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    frame.addView(image, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
            }
        }
        if (frame.getChildCount() == 0) {
            TextView initials = text(context, initials(book.title), Math.max(20, widthDp / 3f), GOLD);
            initials.setTypeface(Typeface.create("serif", Typeface.BOLD));
            initials.setGravity(Gravity.CENTER);
            frame.addView(initials, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(context, widthDp), dp(context, heightDp));
        frame.setLayoutParams(params);
        return frame;
    }

    private static String initials(String title) {
        if (title == null || title.trim().isEmpty()) return "?";
        String[] words = title.trim().split("\\s+");
        StringBuilder initials = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) continue;
            char first = word.charAt(0);
            if (Character.isLetterOrDigit(first)) initials.append(Character.toUpperCase(first));
            if (initials.length() == 2) break;
        }
        return initials.length() == 0 ? "?" : initials.toString();
    }

    private static Bitmap decode(File file, int width, int height) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    // --------------------------------------------------------------------- dialogs

    static AlertDialog prompt(Activity activity, String title, String hint, String initial, boolean multiline,
                              boolean password, Consumer<String> done) {
        EditText field = field(activity, hint, initial == null ? "" : initial);
        field.setSingleLine(!multiline);
        if (multiline) {
            field.setMinLines(3);
            field.setMaxLines(8);
            field.setGravity(Gravity.TOP | Gravity.START);
        }
        if (password) field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout wrap = column(activity);
        wrap.setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 4));
        wrap.addView(field, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title).setView(wrap)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String value = field.getText().toString().trim();
                    dialog.dismiss();
                    done.accept(value);
                }));
        dialog.show();
        return dialog;
    }

    static AlertDialog choose(Activity activity, String title, List<String> items, Consumer<Integer> done) {
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title)
                .setItems(items.toArray(new String[0]), (d, which) -> done.accept(which))
                .setNegativeButton("Cancel", null).create();
        dialog.show();
        return dialog;
    }

    static AlertDialog confirm(Activity activity, String title, String message, String positive,
                               Runnable done) {
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title).setMessage(message)
                .setPositiveButton(positive, (d, w) -> done.run())
                .setNegativeButton("Cancel", null).create();
        dialog.show();
        return dialog;
    }

    static AlertDialog progress(Activity activity, String title, String message) {
        LinearLayout body = column(activity);
        body.setPadding(dp(activity, 24), dp(activity, 16), dp(activity, 24), dp(activity, 12));
        TextView label = text(activity, message, 14, MUTED);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setProgressTintList(ColorStateList.valueOf(GOLD));
        body.addView(label);
        body.addView(bar);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title).setView(body)
                .setCancelable(false).create();
        dialog.show();
        return dialog;
    }

    static LinearLayout dialogBody(Activity activity) {
        LinearLayout body = column(activity);
        body.setPadding(dp(activity, 22), dp(activity, 8), dp(activity, 22), dp(activity, 4));
        return body;
    }

    static void section(LinearLayout parent, String label) {
        TextView header = text(parent.getContext(), label, 14, MUTED);
        header.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        add(parent, header, 22);
    }

    static TextView valueRow(LinearLayout parent, String label, String value, View.OnClickListener click) {
        LinearLayout row = row(parent.getContext());
        TextView name = text(parent.getContext(), label, 15, TEXT);
        flexible(row, name);
        TextView val = text(parent.getContext(), value, 14, MUTED);
        val.setGravity(Gravity.END);
        row.addView(val);
        if (click != null) {
            row.setBackground(ripple(parent.getContext(), Color.TRANSPARENT, 10));
            row.setPadding(dp(parent.getContext(), 2), dp(parent.getContext(), 10),
                    dp(parent.getContext(), 2), dp(parent.getContext(), 10));
            row.setOnClickListener(click);
        } else {
            row.setPadding(dp(parent.getContext(), 2), dp(parent.getContext(), 10),
                    dp(parent.getContext(), 2), dp(parent.getContext(), 10));
        }
        add(parent, row, 0);
        return val;
    }

    static SeekBar slider(Context context, float min, float max, float value, SeekBar.OnSeekBarChangeListener listener) {
        SeekBar bar = new SeekBar(context);
        bar.setMin(0);
        bar.setMax(100);
        bar.setProgress((int) ((value - min) / (max - min) * 100));
        bar.setProgressTintList(ColorStateList.valueOf(GOLD));
        bar.setThumbTintList(ColorStateList.valueOf(GOLD));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        bar.setOnSeekBarChangeListener(listener);
        return bar;
    }

    static String chapterLabel(Library.ChapterRow chapter) {
        return chapter.index + 1 + ". " + chapter.title;
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
