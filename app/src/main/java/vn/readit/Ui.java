package vn.readit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Programmatic view helpers for the approved dark charcoal and peach interface. */
final class Ui {
    // Approved tokens: charcoal surfaces, warm peach accents.
    static final int BG = 0xff121215, PANEL = 0xff202024, PANEL2 = 0xff242428, MINI = 0xff29272a,
            TEXT = 0xfff5f0ea, MUTED = 0xffb4afb1, PEACH = 0xffffb886, PEACH_INK = 0xff311c10,
            LINE = 0xff333237, SOFT = 0xff412f29, DIM = 0xff626166, RED = 0xffffa9ac,
            GREEN = 0xff9fe0b0;
    // Additional tokens shared by sheets, rows and status surfaces.
    static final int SHEET = 0xff242428, SHEET_SUB = 0xff353439, SHEET_LINE = 0xff3b393f,
            HANDLE = 0xff626166, TRACK = 0xff424146, DANGER_BG = 0xff45272e,
            WARN_BG = 0xff2a2220, WARN_LINE = 0xff604437, PILL_BG = 0xff233830,
            PILL_TEXT = 0xffbcdfc9, ROSE = 0xffffa9ac;
    // Compatibility aliases used by feature dialogs and models.
    static final int GOLD = PEACH, SKY = PEACH;
    static final int THEME_DARK = 0, THEME_AMOLED = 1, THEME_LIGHT = 2, THEME_SEPIA = 3;
    static final int FOCUS_AUTO = 0, FOCUS_RIGHT = 1, FOCUS_PORTRAIT = 2, FOCUS_CENTER = 3;
    // Shared button styles.
    static final int STYLE_PRIMARY = 0, STYLE_SUB = 1, STYLE_DANGER = 2, STYLE_LINK = 3,
            STYLE_SELECTED = 4;

    private static final Map<String, Typeface> FONTS = new HashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService COVER_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "readit-cover");
        thread.setDaemon(true);
        return thread;
    });
    private static final LruCache<String, Bitmap> COVER_CACHE = new LruCache<>(
            (int) Math.min(32L * 1024 * 1024, Math.max(4L * 1024 * 1024,
                    Runtime.getRuntime().maxMemory() / 8))) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private Ui() {}

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static int dp(Context context, int value) {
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

    // ------------------------------------------------------------------- typography

    static Typeface font(Context context, boolean serif, int weight) {
        if (!serif) {
            weight = weight >= 700 ? 700 : weight >= 600 ? 600 : weight >= 500 ? 500 : 400;
        }
        String asset;
        if (serif) {
            asset = "fonts/lora.ttf";
        } else if (weight == 700) {
            asset = "fonts/BeVietnamPro-Bold.ttf";
        } else if (weight == 600) {
            asset = "fonts/BeVietnamPro-SemiBold.ttf";
        } else if (weight == 500) {
            asset = "fonts/BeVietnamPro-Medium.ttf";
        } else {
            asset = "fonts/BeVietnamPro-Regular.ttf";
        }
        String key = (serif ? "l:" : "b:") + weight;
        Typeface cached = FONTS.get(key);
        if (cached != null) return cached;
        Typeface built = null;
        try {
            if (serif) {
                Typeface.Builder builder = new Typeface.Builder(context.getAssets(), asset);
                builder.setFontVariationSettings("'wght' " + Math.max(400, Math.min(700, weight)));
                built = builder.build();
            }
        } catch (RuntimeException ignored) {
            // Fall back to the static font instance below.
        }
        if (built == null) {
            try {
                built = Typeface.createFromAsset(context.getAssets(), asset);
            } catch (RuntimeException ignored) {
                built = serif ? Typeface.SERIF : Typeface.SANS_SERIF;
            }
        }
        FONTS.put(key, built);
        return built;
    }

    static Typeface sans(Context context, int weight) {
        return font(context, false, weight);
    }

    static Typeface serifTypeface(Context context, int weight) {
        return font(context, true, weight);
    }

    static TextView sans(Context context, String value, float size, int color) {
        return sans(context, value, size, color, 520);
    }

    static TextView sans(Context context, String value, float size, int color, int weight) {
        TextView view = text(context, value, size, color);
        view.setTypeface(sans(context, weight));
        return view;
    }

    static TextView text(Context context, String value, float size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(sans(context, 520));
        view.setLineSpacing(dp(context, 3), 1.06f);
        view.setIncludeFontPadding(false);
        return view;
    }

    static TextView title(Context context, String value, float size) {
        TextView view = text(context, value, size, TEXT);
        view.setTypeface(sans(context, 800));
        return view;
    }

    static TextView serif(Context context, String value, float size, int color) {
        TextView view = text(context, value, size, color);
        view.setTypeface(serifTypeface(context, 620));
        view.setLineSpacing(dp(context, 4), 1.1f);
        return view;
    }

    static void letterSpacing(TextView view, float pxAtSize) {
        view.setLetterSpacing(pxAtSize / view.getTextSize());
    }

    // ---------------------------------------------------------------------- surfaces

    static GradientDrawable background(Context context, int color, float radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radius));
        return drawable;
    }

    static GradientDrawable gradient(Context context, int top, int bottom, float radius) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, bottom});
        drawable.setCornerRadius(dp(context, radius));
        return drawable;
    }

    static GradientDrawable outlined(Context context, int color, int stroke, float radius) {
        GradientDrawable drawable = background(context, color, radius);
        drawable.setStroke(dp(context, 1), stroke);
        return drawable;
    }

    static RippleDrawable ripple(Context context, int color, float radius) {
        return rippleOn(context, color, radius, 0x33ffffff);
    }

    private static RippleDrawable rippleOn(Context context, int color, float radius, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor),
                background(context, color, radius), background(context, Color.WHITE, radius));
    }

    static RippleDrawable rippleOval(Context context, int color) {
        return new RippleDrawable(ColorStateList.valueOf(0x33ffffff),
                background(context, color, 1000), background(context, Color.WHITE, 1000));
    }

    private static RippleDrawable rippleOvalOn(Context context, int color, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor),
                background(context, color, 1000), background(context, Color.WHITE, 1000));
    }

    static void clickable(View view, Runnable action) {
        view.setClickable(true);
        view.setFocusable(true);
        view.setOnClickListener(v -> action.run());
    }

    // ------------------------------------------------------------------------ buttons

    static TextView button(Context context, String value, int icon, boolean primary, View.OnClickListener click) {
        return button(context, value, icon, primary ? STYLE_PRIMARY : STYLE_SUB, click);
    }

    /** Shared button styles: primary, sub, danger, link and selected. */
    static TextView button(Context context, String value, int icon, int style, View.OnClickListener click) {
        return buildButton(context, value, icon, style, false, click);
    }

    /** Button tuned for the charcoal sheet surface (subtle raised sub buttons). */
    static TextView sheetButton(Context context, String value, int icon, int style, View.OnClickListener click) {
        return buildButton(context, value, icon, style, true, click);
    }

    private static TextView buildButton(Context context, String value, int icon, int style, boolean inSheet,
                                        View.OnClickListener click) {
        int fill;
        int ink;
        int radius;
        int sidePadding;
        switch (style) {
            case STYLE_PRIMARY:
                fill = PEACH; ink = PEACH_INK; radius = 16; sidePadding = 18; break;
            case STYLE_DANGER:
                fill = DANGER_BG; ink = ROSE; radius = 12; sidePadding = 16; break;
            case STYLE_LINK:
                fill = Color.TRANSPARENT; ink = PEACH; radius = 12; sidePadding = 10; break;
            case STYLE_SELECTED:
                fill = SOFT; ink = PEACH; radius = 12; sidePadding = 14; break;
            case STYLE_SUB:
            default:
                fill = inSheet ? SHEET_SUB : PANEL; ink = TEXT; radius = 12; sidePadding = 16; break;
        }
        TextView button = text(context, value == null ? "" : value, 15, ink);
        button.setTypeface(sans(context, style == STYLE_PRIMARY || style == STYLE_DANGER ? 650 : 550));
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(context, 48));
        button.setMinimumHeight(dp(context, 48));
        button.setMinWidth(dp(context, 48));
        button.setMinimumWidth(dp(context, 48));
        button.setSingleLine(false);
        button.setMaxLines(3);
        button.setEllipsize(null);
        button.setLineSpacing(0, 1.12f);
        button.setPadding(dp(context, sidePadding), dp(context, 10), dp(context, sidePadding), dp(context, 10));
        if (icon != 0) {
            Drawable drawable = context.getDrawable(icon).mutate();
            drawable.setTint(ink);
            drawable.setBounds(0, 0, dp(context, 18), dp(context, 18));
            button.setCompoundDrawables(drawable, null, null, null);
            button.setCompoundDrawablePadding(dp(context, 9));
        }
        if (click != null) {
            int rippleColor = style == STYLE_PRIMARY ? 0x55311c10 : 0x33ffffff;
            button.setBackground(rippleOn(context, fill, radius, rippleColor));
            button.setOnClickListener(click);
            button.setClickable(true);
            button.setFocusable(true);
        } else if (style != STYLE_LINK) {
            button.setBackground(background(context, fill, radius));
        }
        return button;
    }

    static ImageButton circleIcon(Context context, int drawable, String description, int color, int background,
                                  int sizeDp, View.OnClickListener click) {
        ImageButton button = new ImageButton(context);
        button.setImageResource(drawable);
        button.setContentDescription(description);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int side = Math.max(48, sizeDp);
        int glyph = Math.max(12, Math.round(sizeDp * 0.46f));
        int pad = Math.max(0, (side - glyph) / 2);
        button.setPadding(dp(context, pad), dp(context, pad), dp(context, pad), dp(context, pad));
        button.setColorFilter(color);
        boolean lightFill = background != 0 && Color.luminance(background) > 0.5f;
        button.setBackground(background == 0
                ? rippleOvalOn(context, Color.TRANSPARENT, 0x33ffffff)
                : rippleOvalOn(context, background, lightFill ? 0x55311c10 : 0x33ffffff));
        if (click != null) button.setOnClickListener(click);
        button.setFocusable(true);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(context, side), dp(context, side)));
        return button;
    }

    static ImageButton icon(Context context, int drawable, String description, int color, int sizeDp,
                            View.OnClickListener click) {
        return circleIcon(context, drawable, description, color, 0, sizeDp, click);
    }

    static TextView pill(Context context, String value, int color, View.OnClickListener click) {
        TextView view = text(context, value, 12, color);
        view.setTypeface(sans(context, 650));
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(context, 9), dp(context, 4), dp(context, 9), dp(context, 5));
        view.setBackground(background(context, PILL_BG, 12));
        view.setMinHeight(dp(context, 24));
        if (click != null) {
            view.setBackground(rippleOn(context, PILL_BG, 12, 0x33ffffff));
            view.setOnClickListener(click);
            view.setFocusable(true);
        }
        return view;
    }

    static EditText field(Context context, String hint, String value) {
        EditText field = new EditText(context);
        field.setHint(hint);
        field.setText(value);
        field.setTextSize(15);
        field.setTextColor(TEXT);
        field.setHintTextColor(MUTED);
        field.setTypeface(sans(context, 500));
        field.setBackground(outlined(context, PANEL, LINE, 12));
        field.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        field.setMinHeight(dp(context, 48));
        return field;
    }

    /** Text field tuned for the lighter charcoal sheet surface. */
    static EditText sheetField(Context context, String hint, String value) {
        EditText field = field(context, hint, value);
        field.setBackground(outlined(context, SHEET_SUB, SHEET_LINE, 12));
        return field;
    }

    static View divider(Context context) {
        View view = new View(context);
        view.setBackgroundColor(LINE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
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
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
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

    /** Radio mark: a filled check when chosen, an empty ring otherwise. */
    static View radio(Context context, boolean checked) {
        ImageView mark = new ImageView(context);
        if (checked) {
            mark.setImageResource(R.drawable.check_circle);
            mark.setColorFilter(PEACH);
        } else {
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setStroke(dp(context, 2), DIM);
            int inset = dp(context, 2);
            mark.setImageDrawable(new android.graphics.drawable.InsetDrawable(ring, inset));
        }
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return mark;
    }

    /** Announces a one-of choice as a radio button with its checked state for TalkBack. */
    static void radioSemantics(View view, boolean checked) {
        view.setSelected(checked);
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.RadioButton");
                info.setCheckable(true);
                info.setChecked(checked);
            }
        });
    }

    static void toast(Context context, String message) {
        snackbar(context, message, null, null);
    }

    private static final String SNACKBAR = "readit-snackbar";
    private static java.lang.ref.WeakReference<AlertDialog> openSheet = new java.lang.ref.WeakReference<>(null);

    /**
     * Short message above the bottom chrome, with an optional action such as Undo. A sheet on top
     * would cover an in-window bar, so messages raised while one is open fall back to a toast.
     */
    static void snackbar(Context context, String message, String action, Runnable click) {
        AlertDialog sheet = openSheet.get();
        if (!(context instanceof Activity) || ((Activity) context).isFinishing()
                || (sheet != null && sheet.isShowing())) {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
            return;
        }
        Activity activity = (Activity) context;
        FrameLayout decor = (FrameLayout) activity.getWindow().getDecorView();
        View old = decor.findViewWithTag(SNACKBAR);
        if (old != null) decor.removeView(old);
        LinearLayout bar = row(activity);
        bar.setTag(SNACKBAR);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(dp(activity, 52));
        bar.setPadding(dp(activity, 16), dp(activity, 6), dp(activity, action == null ? 16 : 6), dp(activity, 6));
        GradientDrawable background = background(activity, 0xff2c2b30, 14);
        background.setStroke(Math.max(1, dp(activity, 1)), LINE);
        bar.setBackground(background);
        bar.setElevation(dp(activity, 8));
        TextView text = text(activity, message, 14, TEXT);
        text.setPadding(0, dp(activity, 8), 0, dp(activity, 8));
        flexible(bar, text);
        Runnable remove = () -> {
            if (bar.getParent() == decor) decor.removeView(bar);
        };
        if (action != null) {
            TextView button = text(activity, action, 14, PEACH);
            button.setTypeface(sans(activity, 750));
            button.setGravity(Gravity.CENTER);
            button.setMinWidth(dp(activity, 48));
            button.setMinHeight(dp(activity, 48));
            button.setPadding(dp(activity, 12), 0, dp(activity, 12), 0);
            button.setBackground(ripple(activity, Color.TRANSPARENT, 12));
            button.setOnClickListener(v -> {
                remove.run();
                if (click != null) click.run();
            });
            bar.addView(button);
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        params.leftMargin = params.rightMargin = dp(activity, 12);
        params.bottomMargin = snackbarMargin(activity);
        // A page rebuilt by the same action is laid out only before the next frame; place the bar then.
        bar.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                bar.getViewTreeObserver().removeOnPreDrawListener(this);
                int margin = snackbarMargin(activity);
                if (margin == params.bottomMargin) return true;
                params.bottomMargin = margin;
                bar.setLayoutParams(params);
                return false;
            }
        });
        bar.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar.setAlpha(0f);
        bar.setTranslationY(dp(activity, 12));
        decor.addView(bar, params);
        bar.animate().alpha(1f).translationY(0).setDuration(160).start();
        bar.postDelayed(remove, action == null ? 3500 : 6000);
    }

    private static int snackbarMargin(Activity activity) {
        int bottom = activity instanceof Reader ? ((Reader) activity).snackbarBottom() : 0;
        return bottom + dp(activity, 10);
    }

    static String time(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        long hours = seconds / 3600, minutes = (seconds % 3600) / 60;
        if (hours > 0) return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds % 60);
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds % 60);
    }

    static String duration(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        long hours = seconds / 3600, minutes = (seconds % 3600) / 60;
        if (hours > 0) return String.format(Locale.ROOT, "%d giờ %d phút", hours, minutes);
        if (minutes > 0) return String.format(Locale.ROOT, "%d phút", minutes);
        return "Chưa đến một phút";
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
        if (Math.abs(value - Math.rint(value)) < 0.001f) return String.format(Locale.ROOT, "%.0f×", value);
        String text = String.format(Locale.ROOT, "%.2f", value);
        while (text.endsWith("0")) text = text.substring(0, text.length() - 1);
        if (text.endsWith(".")) text = text.substring(0, text.length() - 1);
        return text.replace('.', ',') + "×";
    }

    static String percent(int value) {
        return Math.max(0, Math.min(100, value)) + "%";
    }

    static String shortTitle(String title) {
        if (title == null) return "";
        int separator = title.lastIndexOf(" · ");
        if (separator > 0 && separator + 3 < title.length()) return title.substring(separator + 3).trim();
        if (title.startsWith("Slime Reader")) {
            int dash = title.indexOf("Volume");
            if (dash > 0) return title.substring(dash).trim();
        }
        return title;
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
            default: return TEXT;
        }
    }

    static int theme(Context context) {
        return context.getSharedPreferences("ui", 0).getInt("theme", THEME_DARK);
    }

    // ------------------------------------------------------------------------- covers

    static View cover(Context context, Library.BookRow book, int widthDp, int heightDp, float radiusDp) {
        FrameLayout frame = new FrameLayout(context);
        frame.setBackground(background(context, SOFT, radiusDp));
        frame.setClipToOutline(true);
        boolean drawn = false;
        int coverWidth = dp(context, widthDp);
        int coverHeight = dp(context, heightDp);
        if (book != null && book.cover != null && !book.cover.isEmpty()) {
            File file = new File(context.getFilesDir(), book.cover);
            if (file.isFile()) {
                String key = coverKey(file, coverWidth, coverHeight);
                Bitmap cached = COVER_CACHE.get(key);
                if (cached != null) {
                    addCoverImage(frame, cached);
                    drawn = true;
                } else {
                    addFallbackCover(frame, book);
                    loadCover(frame, file, key, coverWidth, coverHeight);
                    drawn = true;
                }
            }
        }
        if (!drawn) {
            addFallbackCover(frame, book);
        }
        frame.setLayoutParams(new LinearLayout.LayoutParams(dp(context, widthDp), dp(context, heightDp)));
        return frame;
    }

    private static String coverKey(File file, int width, int height) {
        return file.getAbsolutePath() + "|" + width + "x" + height + "|" + file.length() + "|"
                + file.lastModified();
    }

    private static void addCoverImage(FrameLayout frame, Bitmap bitmap) {
        ImageView image = new ImageView(frame.getContext());
        image.setImageBitmap(bitmap);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.removeAllViews();
        frame.addView(image, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private static void addFallbackCover(FrameLayout frame, Library.BookRow book) {
        String title = book == null || book.title == null || book.title.trim().isEmpty()
                ? "ReadIt" : book.title.trim();
        String author = book == null || book.author == null ? "" : book.author.trim();
        CoverArt art = new CoverArt(frame.getContext(), title, author);
        frame.addView(art, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.setContentDescription("Bìa sách " + title);
    }

    private static void loadCover(final FrameLayout frame, final File file, final String key,
                                  final int width, final int height) {
        COVER_EXECUTOR.execute(() -> {
            Bitmap bitmap = COVER_CACHE.get(key);
            if (bitmap == null) {
                bitmap = decode(file, width, height);
                if (bitmap != null) COVER_CACHE.put(key, bitmap);
            }
            if (bitmap == null) return;
            final Bitmap loaded = bitmap;
            MAIN.post(() -> {
                Context context = frame.getContext();
                if (context instanceof Activity) {
                    Activity activity = (Activity) context;
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                }
                addCoverImage(frame, loaded);
            });
        });
    }

    /**
     * Procedural missing-artwork cover: layered mountains, moon, castle silhouette and the real
     * book title, following the approved illustration's four dusk palettes.
     */
    private static final class CoverArt extends View {
        private static final int[][] PALETTES = {
                {0xff323441, 0xffd29273, 0xff7c5354, 0xff251f2b, 0xffffe2a6},
                {0xff212d3b, 0xffa8c3c1, 0xff51737d, 0xff132536, 0xfff8e7bd},
                {0xff3e2943, 0xffd491a1, 0xff895873, 0xff2f2137, 0xffffddc6},
                {0xff18343c, 0xffa3b393, 0xff436562, 0xff142d33, 0xffffdc97}
        };
        private final String title;
        private final String author;
        private final int variant;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final LinearGradient skyShader;
        private final android.text.TextPaint authorPaint = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint titlePaint = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final float[] breakWidth = new float[1];
        private String authorLine;
        private android.text.StaticLayout titleLayout;
        private float titleTop;

        CoverArt(Context context, String title, String author) {
            super(context);
            this.title = title;
            this.author = author;
            this.variant = Math.abs((title == null ? "" : title).hashCode()) % 4;
            setContentDescription("Bìa sách " + title);
            int[] palette = PALETTES[variant];
            skyShader = new LinearGradient(0, 0, 0, 230f * 0.67f, new int[]{palette[0], palette[1]},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
            prepareText(context);
        }

        private void prepareText(Context context) {
            Typeface serif = Ui.serifTypeface(context, 620);
            authorPaint.setTypeface(serif);
            authorPaint.setColor(0xfff7eedf);
            authorPaint.setTextSize(7.2f);
            if (author != null && !author.isEmpty()) {
                String upper = author.toUpperCase(Locale.ROOT);
                float size = 7.2f;
                while (size > 4.4f && authorPaint.measureText(upper) > 140f) {
                    size -= 0.4f;
                    authorPaint.setTextSize(size);
                }
                if (authorPaint.measureText(upper) > 140f) {
                    int fits = authorPaint.breakText(upper, true, 136f, breakWidth);
                    upper = upper.substring(0, Math.max(0, fits)) + "…";
                }
                authorLine = upper;
            }
            boolean hasAuthor = authorLine != null && !authorLine.isEmpty();
            titleTop = hasAuthor ? 23f : 30f;
            float maxHeight = hasAuthor ? 60f : 64f;
            String value = title == null || title.isEmpty() ? "ReadIt" : title;
            float[] sizes = {17f, 16f, 15f, 14f, 13f, 12f, 11f, 10f, 9f};
            titlePaint.setTypeface(serif);
            titlePaint.setColor(0xfff7eedf);
            for (int i = 0; i < sizes.length; i++) {
                titlePaint.setTextSize(sizes[i]);
                android.text.StaticLayout layout = android.text.StaticLayout.Builder
                        .obtain(value, 0, value.length(), titlePaint, 140)
                        .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
                        .setIncludePad(false)
                        .setLineSpacing(0f, 1.12f)
                        .setMaxLines(3)
                        .setEllipsize(android.text.TextUtils.TruncateAt.END)
                        .build();
                if ((layout.getLineCount() <= 3 && layout.getHeight() <= maxHeight) || i == sizes.length - 1) {
                    titleLayout = layout;
                    break;
                }
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            int width = getWidth();
            int height = getHeight();
            if (width <= 0 || height <= 0) return;
            int[] palette = PALETTES[variant];
            int mountain = palette[2], ink = palette[3], sun = palette[4];
            float scale = Math.max(width / 160f, height / 230f);
            canvas.save();
            canvas.translate((width - 160f * scale) / 2f, (height - 230f * scale) / 2f);
            canvas.scale(scale, scale);

            paint.setStyle(Paint.Style.FILL);
            paint.setShader(skyShader);
            canvas.drawRect(0, 0, 160, 230, paint);
            paint.setShader(null);

            // Moon / low sun.
            paint.setColor(sun);
            canvas.drawCircle(variant % 2 == 1 ? 55f : 108f, 116f, 30f, paint);

            // Far mountain range.
            paint.setColor(mountain);
            path.reset();
            path.moveTo(0, 103);
            path.lineTo(19, 112);
            path.lineTo(34, 104);
            path.lineTo(58, 132);
            path.lineTo(72, 127);
            path.lineTo(95, 143);
            path.lineTo(118, 129);
            path.lineTo(132, 132);
            path.lineTo(160, 105);
            path.lineTo(160, 230);
            path.lineTo(0, 230);
            path.close();
            canvas.drawPath(path, paint);

            // Mid ridge with translucent blue-ink shadow.
            paint.setColor(ink);
            paint.setAlpha(0x87);
            path.reset();
            path.moveTo(0, 120);
            path.lineTo(34, 140);
            path.lineTo(49, 134);
            path.lineTo(72, 151);
            path.lineTo(114, 156);
            path.lineTo(160, 131);
            path.lineTo(160, 230);
            path.lineTo(0, 230);
            path.close();
            canvas.drawPath(path, paint);
            paint.setAlpha(255);

            // Near hillside.
            paint.setColor(ink);
            path.reset();
            path.moveTo(0, 156);
            path.lineTo(43, 165);
            path.lineTo(85, 180);
            path.lineTo(113, 171);
            path.lineTo(160, 157);
            path.lineTo(160, 230);
            path.lineTo(0, 230);
            path.close();
            canvas.drawPath(path, paint);

            // Pine forest silhouette.
            for (int j = 0; j < 29; j++) {
                float x = (j * 37) % 160;
                float y = 183f + (float) Math.sin(x / 25f) * 9f;
                float h = 6f + (j * 7) % 24;
                path.reset();
                path.moveTo(x, y - h);
                path.lineTo(x - 5, y);
                path.lineTo(x + 5, y);
                path.close();
                canvas.drawPath(path, paint);
            }

            // Castle on the ridge.
            path.reset();
            path.moveTo(47, 171);
            path.lineTo(47, 132);
            path.lineTo(44, 132);
            path.lineTo(53, 111);
            path.lineTo(60, 132);
            path.lineTo(57, 132);
            path.lineTo(57, 143);
            path.lineTo(64, 143);
            path.lineTo(64, 119);
            path.lineTo(61, 119);
            path.lineTo(71, 91);
            path.lineTo(80, 119);
            path.lineTo(77, 119);
            path.lineTo(77, 146);
            path.lineTo(83, 146);
            path.lineTo(83, 130);
            path.lineTo(89, 117);
            path.lineTo(96, 130);
            path.lineTo(96, 168);
            path.close();
            canvas.drawPath(path, paint);

            // Warm lit windows in the keep.
            paint.setColor(sun);
            canvas.drawRect(69, 122, 71, 128, paint);
            canvas.drawRect(73, 136, 75, 142, paint);
            canvas.drawRect(52, 138, 54, 143, paint);
            canvas.drawRect(87, 134, 89, 140, paint);

            // Birds over the valley.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(1.2f);
            paint.setColor(ink);
            path.reset();
            path.moveTo(98, 95);
            path.quadTo(103, 95, 104, 99);
            path.quadTo(106, 95, 111, 94);
            path.moveTo(118, 105);
            path.quadTo(121, 104, 123, 107);
            path.quadTo(124, 104, 128, 104);
            canvas.drawPath(path, paint);

            // Book binding shadow at the spine.
            paint.setStrokeWidth(3f);
            paint.setColor(0x38000000);
            canvas.drawLine(8, 0, 8, 230, paint);

            // Horizon line and small diamond under the castle.
            paint.setStrokeWidth(1f);
            paint.setColor((sun & 0x00ffffff) | 0x99000000);
            canvas.drawLine(39, 207, 121, 207, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(sun);
            path.reset();
            path.moveTo(76, 207);
            path.lineTo(80, 203);
            path.lineTo(84, 207);
            path.lineTo(80, 211);
            path.close();
            canvas.drawPath(path, paint);

            // Real title and author, typeset like the approved cover.
            drawCoverText(canvas);
            canvas.restore();
        }

        private void drawCoverText(Canvas canvas) {
            if (authorLine != null && !authorLine.isEmpty()) {
                canvas.drawText(authorLine, 80f, 16.5f, authorPaint);
            }
            if (titleLayout != null) {
                canvas.save();
                canvas.translate(10f, titleTop);
                titleLayout.draw(canvas);
                canvas.restore();
            }
        }
    }

    static GradientDrawable fallbackGradient(Context context, String title, float radius) {
        int hash = title == null ? 0 : title.hashCode();
        int hue = Math.abs(hash) % 4;
        int top = switch (hue) {
            case 0 -> 0xff3b2d2a;
            case 1 -> 0xff2c3038;
            case 2 -> 0xff332d3b;
            default -> 0xff34302a;
        };
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{top, 0xff171619, 0xff121215});
        drawable.setCornerRadius(dp(context, radius));
        return drawable;
    }

    static String initials(String title) {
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

    static Bitmap decode(File file, int width, int height) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    /** Full-bleed artwork with a legibility shade. Returns a FrameLayout with the image behind. */
    static FrameLayout hero(Context context, File artwork, String title, int heightDp, boolean bottomFade) {
        return hero(context, artwork, title, heightDp, bottomFade, FOCUS_AUTO, 1f, 0.92f);
    }

    /**
     * Full-bleed artwork. Wide art is anchored to its right-hand figure (the mockup's player
     * framing); portrait art is zoomed and cropped below its printed title by default.
     */
    static FrameLayout hero(Context context, File artwork, String title, int heightDp, boolean bottomFade,
                            int focus, float zoom, float alpha) {
        FrameLayout hero = new FrameLayout(context);
        hero.setBackground(fallbackGradient(context, title, 0));
        if (artwork != null && artwork.isFile()) {
            Bitmap bitmap = decode(artwork, context.getResources().getDisplayMetrics().widthPixels,
                    dp(context, heightDp));
            if (bitmap != null) {
                ImageView image = new ImageView(context);
                image.setImageBitmap(bitmap);
                image.setScaleType(ImageView.ScaleType.MATRIX);
                image.setAlpha(alpha);
                int chosen = focus;
                if (chosen == FOCUS_AUTO) {
                    boolean wide = bitmap.getWidth() >= bitmap.getHeight() * 1.12f;
                    chosen = wide ? FOCUS_RIGHT : FOCUS_PORTRAIT;
                }
                final int mode = chosen;
                final float scaleZoom = zoom;
                Runnable apply = () -> applyHeroMatrix(image, bitmap, image.getWidth(), image.getHeight(),
                        mode, scaleZoom);
                image.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                        applyHeroMatrix(image, bitmap, r - l, b - t, mode, scaleZoom));
                image.post(apply);
                hero.addView(image, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
        } else {
            ImageView mark = new ImageView(context);
            mark.setImageResource(R.drawable.waveform);
            mark.setColorFilter(0x18ffb886);
            mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 110));
            params.gravity = Gravity.CENTER;
            params.leftMargin = dp(context, 40);
            params.rightMargin = dp(context, 40);
            hero.addView(mark, params);
        }
        View shade = new View(context);
        shade.setBackground(new ShadeDrawable(bottomFade));
        hero.addView(shade, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Keep printed cover titles/logos from colliding with the status bar and controls.
        View topScrim = new View(context);
        topScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff121215, 0xf2121215, 0xd0121215, 0x00121215}));
        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 150));
        topParams.gravity = Gravity.TOP;
        hero.addView(topScrim, topParams);
        return hero;
    }

    private static void applyHeroMatrix(ImageView view, Bitmap bitmap, int width, int height,
                                        int focus, float zoom) {
        if (bitmap == null || width <= 0 || height <= 0) return;
        float scale;
        float dx;
        float dy;
        boolean wide = bitmap.getWidth() >= bitmap.getHeight() * 1.12f;
        if (focus == FOCUS_RIGHT && wide) {
            scale = Math.max(height / (float) bitmap.getHeight(),
                    width / (float) bitmap.getWidth()) * Math.max(1f, zoom);
            dx = width - bitmap.getWidth() * scale;
            float overflow = bitmap.getHeight() * scale - height;
            dy = -overflow * 0.50f;
        } else {
            scale = Math.max(width / (float) bitmap.getWidth(),
                    height / (float) bitmap.getHeight()) * Math.max(1f, zoom);
            dx = (width - bitmap.getWidth() * scale) / 2f;
            float overflow = bitmap.getHeight() * scale - height;
            float focusY = focus == FOCUS_CENTER ? 0.5f : 0.45f;
            dy = -overflow * focusY;
        }
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate(dx, dy);
        view.setImageMatrix(matrix);
    }

    private static final class ShadeDrawable extends android.graphics.drawable.Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean bottomFade;
        private Shader shader;

        ShadeDrawable(boolean bottomFade) {
            this.bottomFade = bottomFade;
        }

        @Override public void draw(Canvas canvas) {
            int h = getBounds().height();
            if (shader == null) {
                shader = new LinearGradient(0, 0, 0, Math.max(1, h), new int[]{
                        0xf2121215, 0xc0121215, 0x33121215, bottomFade ? 0xdd121215 : 0x66121215,
                        bottomFade ? 0xff121215 : 0xaa121215
                }, new float[]{0f, 0.18f, 0.42f, 0.78f, 1f}, Shader.TileMode.CLAMP);
            }
            paint.setShader(shader);
            canvas.drawRect(getBounds(), paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    // ------------------------------------------------------------------------ meters

    static Meter meter(Context context, int heightDp) {
        return new Meter(context, heightDp);
    }

    /** Thin rounded progress meter drawn with the approved palette. */
    static final class Meter extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int height;
        private float fraction;
        private int trackColor = TRACK, fillColor = PEACH;

        Meter(Context context, int heightDp) {
            super(context);
            height = Math.max(2, dp(context, heightDp));
        }

        void colors(int track, int fill) {
            trackColor = track;
            fillColor = fill;
            invalidate();
        }

        void setFraction(float value) {
            fraction = Math.max(0f, Math.min(1f, value));
            invalidate();
        }

        float fraction() { return fraction; }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec);
            setMeasuredDimension(width, height);
        }

        @Override protected void onDraw(Canvas canvas) {
            float r = height / 2f;
            paint.setColor(trackColor);
            canvas.drawRoundRect(0, 0, getWidth(), height, r, r, paint);
            if (fraction <= 0) return;
            paint.setColor(fillColor);
            float end = Math.max(height, getWidth() * fraction);
            canvas.drawRoundRect(0, 0, end, height, r, r, paint);
        }
    }

    // --------------------------------------------------------------------- dialogs

    /**
     * Shared bottom sheet: rounded charcoal panel, drag handle, title, close button and a
     * content-sized scroll area so long sheets remain reachable at narrow widths.
     */
    static AlertDialog sheet(Activity activity, String title, View content) {
        return sheetInternal(activity, title, content, true, true, false, 0.62f);
    }

    /** Sheet holding text fields; resizes above the keyboard. */
    static AlertDialog formSheet(Activity activity, String title, View content) {
        return sheetInternal(activity, title, content, true, true, true, 0.62f);
    }

    /** Sheet with a light scrim, for controls whose effect shows live on the screen behind. */
    static AlertDialog overlaySheet(Activity activity, String title, View content) {
        return sheetInternal(activity, title, content, true, true, false, 0.12f);
    }

    private static AlertDialog sheetInternal(Activity activity, String title, View content,
                                             boolean cancelable, boolean closeButton, boolean keyboard, float dim) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout root = column(activity);
        root.setBackground(sheetBackground(activity));
        root.setPadding(dp(activity, 21), dp(activity, 10), dp(activity, 21), 0);

        View handle = new View(activity);
        handle.setBackground(background(activity, HANDLE, 8));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(
                dp(activity, 38), dp(activity, 4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(activity, 9);
        root.addView(handle, handleParams);

        LinearLayout header = row(activity);
        header.setMinimumHeight(dp(activity, 48));
        TextView heading = text(activity, title == null ? "" : title, 20, TEXT);
        heading.setTypeface(sans(activity, 700));
        heading.setLineSpacing(0, 1.2f);
        heading.setMaxLines(3);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        headingParams.rightMargin = dp(activity, 6);
        header.addView(heading, headingParams);
        if (closeButton) {
            ImageButton close = icon(activity, R.drawable.close, "Đóng", TEXT, 48,
                    v -> { if (ref[0] != null) ref[0].dismiss(); });
            header.addView(close);
        }
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View body = content == null ? column(activity) : content;
        final View scroll;
        final int extraTop;
        final int extraBottom;
        final int[] bottomInset = {0};
        if (body instanceof ScrollView) {
            ScrollView scrollView = (ScrollView) body;
            scroll = scrollView;
            extraTop = scrollView.getPaddingTop();
            extraBottom = scrollView.getPaddingBottom();
        } else if (body instanceof ListView) {
            scroll = body;
            ((ListView) body).setClipToPadding(false);
            extraTop = 0;
            extraBottom = 0;
        } else {
            final int maxContent = Math.max(dp(activity, 160),
                    (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.88f)
                            - dp(activity, 130));
            ScrollView scrollView = new ScrollView(activity) {
                @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    int cap = maxContent + bottomInset[0];
                    if (View.MeasureSpec.getMode(heightMeasureSpec) != View.MeasureSpec.UNSPECIFIED)
                        cap = Math.min(cap, View.MeasureSpec.getSize(heightMeasureSpec));
                    super.onMeasure(widthMeasureSpec,
                            View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST));
                }
            };
            scrollView.setFillViewport(false);
            scrollView.setVerticalScrollBarEnabled(true);
            scrollView.setScrollbarFadingEnabled(false);
            scrollView.setClipToPadding(false);
            scrollView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            scrollView.addView(body, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            scroll = scrollView;
            extraTop = 0;
            extraBottom = 0;
        }
        final int baseTop = dp(activity, 6);
        final int baseBottom = dp(activity, 24);
        scroll.setPadding(0, extraTop + baseTop, 0, extraBottom + baseBottom);
        int contentHeight = body instanceof ListView ? Math.max(dp(activity, 200),
                Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.72f))
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, contentHeight));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int insetBottom;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                insetBottom = insets.getInsets(android.view.WindowInsets.Type.ime()
                        | android.view.WindowInsets.Type.navigationBars()).bottom;
            } else {
                insetBottom = insets.getSystemWindowInsetBottom();
            }
            int safeBottom = Math.max(0, insetBottom);
            int bottom = extraBottom + baseBottom + safeBottom;
            if (scroll.getPaddingBottom() != bottom || bottomInset[0] != safeBottom) {
                bottomInset[0] = safeBottom;
                scroll.setPadding(0, extraTop + baseTop, 0, bottom);
                scroll.requestLayout();
            }
            return insets;
        });

        AlertDialog dialog = new AlertDialog.Builder(activity).setView(root).create();
        ref[0] = dialog;
        dialog.setCancelable(cancelable);
        dialog.setCanceledOnTouchOutside(cancelable);
        dialog.setOnShowListener(ignored -> {
            android.view.Window window = dialog.getWindow();
            if (window == null) return;
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            android.view.WindowManager.LayoutParams params = window.getAttributes();
            params.gravity = Gravity.BOTTOM;
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            params.dimAmount = dim;
            params.flags |= android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND;
            if (keyboard) {
                window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
            }
            window.setAttributes(params);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            root.requestApplyInsets();
        });
        if (!activity.isFinishing() && !activity.isDestroyed()) {
            dialog.show();
            openSheet = new java.lang.ref.WeakReference<>(dialog);
        }
        return dialog;
    }

    private static GradientDrawable sheetBackground(Context context) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(SHEET);
        float radius = dp(context, 26);
        drawable.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        return drawable;
    }

    private static void addSheetDivider(LinearLayout body, Activity activity) {
        View divider = new View(activity);
        divider.setBackgroundColor(SHEET_LINE);
        body.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 0.5f))));
    }

    static AlertDialog choose(Activity activity, String title, List<String> items, Consumer<Integer> done) {
        return choose(activity, title, items, -1, done);
    }

    static AlertDialog choose(Activity activity, String title, List<String> items, int selected,
                              Consumer<Integer> done) {
        return chooseSections(activity, title, null, null, List.of(items == null ? List.of() : items),
                selected, done);
    }

    /** Menu headed by a quoted excerpt, such as the sentence a long-press landed on. */
    static AlertDialog choose(Activity activity, String title, String quote, List<String> items,
                              Consumer<Integer> done) {
        return chooseSections(activity, title, quote, null, List.of(items), -1, done);
    }

    /**
     * Menu split into labelled groups. {@code done} receives the index across all groups in order,
     * so callers dispatch exactly as with a flat list.
     */
    static AlertDialog chooseSections(Activity activity, String title, String quote, List<String> headers,
                                      List<List<String>> groups, int selected, Consumer<Integer> done) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = column(activity);
        addQuote(activity, body, quote, 4);
        int base = 0;
        for (int g = 0; g < groups.size(); g++) {
            List<String> items = groups.get(g);
            if (headers != null && g < headers.size()) {
                TextView header = text(activity, headers.get(g).toUpperCase(Locale.ROOT), 12, MUTED);
                header.setTypeface(sans(activity, 700));
                header.setLetterSpacing(0.08f);
                header.setPadding(dp(activity, 2), dp(activity, g == 0 ? 4 : 18), 0, dp(activity, 2));
                header.setAccessibilityHeading(true);
                body.addView(header);
            }
            if (items.isEmpty() && groups.size() == 1) {
                TextView empty = text(activity, "Không có mục nào.", 14, MUTED);
                empty.setPadding(0, dp(activity, 8), 0, dp(activity, 8));
                body.addView(empty);
            }
            for (int i = 0; i < items.size(); i++) {
                final int index = base + i;
                boolean active = index == selected;
                String label = items.get(i);
                LinearLayout row = row(activity);
                row.setMinimumHeight(dp(activity, 58));
                row.setPadding(dp(activity, 2), dp(activity, 11), dp(activity, 2), dp(activity, 11));
                row.setBackground(ripple(activity, Color.TRANSPARENT, 12));
                boolean danger = !active && isDestructive(label);
                TextView labelView = text(activity, label == null ? "" : label, 16,
                        active ? PEACH : danger ? ROSE : TEXT);
                labelView.setTypeface(sans(activity, active ? 700 : 520));
                labelView.setLineSpacing(dp(activity, 2), 1.15f);
                flexible(row, labelView);
                if (active) {
                    ImageView check = new ImageView(activity);
                    check.setImageResource(R.drawable.check);
                    check.setColorFilter(PEACH);
                    LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                            dp(activity, 20), dp(activity, 20));
                    checkParams.leftMargin = dp(activity, 8);
                    row.addView(check, checkParams);
                    row.setSelected(true);
                }
                row.setFocusable(true);
                row.setClickable(true);
                row.setOnClickListener(v -> {
                    if (ref[0] != null) ref[0].dismiss();
                    if (done != null) done.accept(index);
                });
                row.setContentDescription(label == null ? "" : label);
                body.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                if (i < items.size() - 1) addSheetDivider(body, activity);
            }
            base += items.size();
        }
        ref[0] = sheet(activity, title, body);
        return ref[0];
    }

    static AlertDialog confirm(Activity activity, String title, String message, String positive,
                               Runnable done) {
        boolean destructive = isDestructive(positive);
        return confirmSheet(activity, title, message, positive, destructive, done);
    }

    static AlertDialog confirmSheet(Activity activity, String title, String message, String positive,
                                    boolean danger, Runnable done) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = column(activity);
        if (message != null && !message.isEmpty()) {
            TextView copy = text(activity, message, 15, MUTED);
            copy.setLineSpacing(dp(activity, 4), 1.2f);
            copy.setPadding(dp(activity, 2), dp(activity, 6), dp(activity, 2), 0);
            body.addView(copy, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayout actions = row(activity);
        actions.setPadding(0, dp(activity, 18), 0, 0);
        TextView cancel = sheetButton(activity, "Hủy", 0, STYLE_SUB, v -> {
            if (ref[0] != null) ref[0].dismiss();
        });
        actions.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView accept = sheetButton(activity, positive == null || positive.isEmpty() ? "Đồng ý" : positive,
                0, danger ? STYLE_DANGER : STYLE_PRIMARY, v -> {
                    if (ref[0] != null) ref[0].dismiss();
                    if (done != null) done.run();
                });
        LinearLayout.LayoutParams acceptParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        acceptParams.leftMargin = dp(activity, 10);
        actions.addView(accept, acceptParams);
        body.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ref[0] = sheet(activity, title, body);
        return ref[0];
    }

    private static boolean isDestructive(String label) {
        if (label == null) return false;
        String value = label.toLowerCase(Locale.ROOT);
        return value.contains("remove") || value.contains("delete") || value.contains("erase")
                || value.contains("xóa") || value.contains("xoá") || value.contains("gỡ");
    }

    static AlertDialog prompt(Activity activity, String title, String hint, String initial, boolean multiline,
                              boolean password, Consumer<String> done) {
        return prompt(activity, title, hint, initial, multiline, password, null, null, done);
    }

    /** Prompt sheet with optional validation that keeps the sheet open and marks the field. */
    static AlertDialog prompt(Activity activity, String title, String hint, String initial, boolean multiline,
                              boolean password, java.util.function.Predicate<String> validator,
                              String invalidMessage, Consumer<String> done) {
        return promptAction(activity, title, hint, initial, multiline, password, "Lưu",
                validator, invalidMessage, done);
    }

    /** Wraps an excerpt in quotation marks unless it is dialogue that already opens with one. */
    static String quoted(String text) {
        String value = text.trim();
        return !value.isEmpty() && "“\"‘'«「".indexOf(value.charAt(0)) >= 0 ? value : "“" + value + "”";
    }

    /** Quoted excerpt shown above a menu or field, so the user sees what the action applies to. */
    private static void addQuote(Activity activity, LinearLayout body, String quote, int maxLines) {
        if (quote == null || quote.trim().isEmpty()) return;
        TextView excerpt = serif(activity, quoted(quote), 15, MUTED);
        excerpt.setTypeface(serifTypeface(activity, 420), Typeface.ITALIC);
        excerpt.setMaxLines(maxLines);
        excerpt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        excerpt.setLineSpacing(dp(activity, 2), 1.15f);
        excerpt.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
        excerpt.setBackground(background(activity, 0xff2a292e, 12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(activity, 10);
        body.addView(excerpt, params);
    }

    /** Prompt sheet with a custom action label and optional validation. */
    static AlertDialog promptAction(Activity activity, String title, String hint, String initial,
                                    boolean multiline, boolean password, String actionLabel,
                                    java.util.function.Predicate<String> validator,
                                    String invalidMessage, Consumer<String> done) {
        return promptQuoted(activity, title, null, hint, initial, multiline, password, actionLabel,
                validator, invalidMessage, done);
    }

    /** Prompt sheet that quotes the text being edited or annotated above the field. */
    static AlertDialog promptQuoted(Activity activity, String title, String quote, String hint, String initial,
                                    boolean multiline, boolean password, String actionLabel,
                                    java.util.function.Predicate<String> validator,
                                    String invalidMessage, Consumer<String> done) {
        final AlertDialog[] ref = new AlertDialog[1];
        final EditText field = sheetField(activity, hint == null ? "" : hint, initial == null ? "" : initial);
        field.setSingleLine(!multiline);
        if (multiline) {
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            field.setMinLines(3);
            field.setMaxLines(9);
            field.setGravity(Gravity.TOP | Gravity.START);
            field.setHorizontallyScrolling(false);
        } else {
            field.setInputType(InputType.TYPE_CLASS_TEXT);
        }
        if (password) {
            field.setSingleLine(true);
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        if (field.getText().length() > 0) field.setSelection(field.getText().length());
        LinearLayout body = column(activity);
        addQuote(activity, body, quote, 6);
        body.addView(field, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout actions = row(activity);
        actions.setPadding(0, dp(activity, 18), 0, 0);
        TextView cancel = sheetButton(activity, "Hủy", 0, STYLE_SUB, v -> {
            if (ref[0] != null) ref[0].dismiss();
        });
        actions.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView accept = sheetButton(activity, actionLabel == null || actionLabel.isEmpty() ? "Lưu" : actionLabel,
                0, STYLE_PRIMARY, v -> {
            String value = field.getText().toString().trim();
            if (validator != null && !validator.test(value)) {
                field.setError(invalidMessage == null || invalidMessage.isEmpty()
                        ? "Giá trị không hợp lệ." : invalidMessage);
                field.requestFocus();
                return;
            }
            if (ref[0] != null) ref[0].dismiss();
            if (done != null) done.accept(value);
        });
        LinearLayout.LayoutParams acceptParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        acceptParams.leftMargin = dp(activity, 10);
        actions.addView(accept, acceptParams);
        body.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ref[0] = sheetInternal(activity, title, body, true, true, true, 0.62f);
        field.requestFocus();
        return ref[0];
    }

    static AlertDialog progress(Activity activity, String title, String message) {
        return progressUi(activity, title, message, null, null).dialog;
    }

    static AlertDialog progress(Activity activity, String title, String message, String cancelLabel,
                                Runnable onCancel) {
        return progressUi(activity, title, message, cancelLabel, onCancel).dialog;
    }

    /** Progress sheet handle whose status text and bar can be updated in place. */
    static final class ProgressUi {
        final AlertDialog dialog;
        final TextView label;
        final android.widget.ProgressBar bar;

        ProgressUi(AlertDialog dialog, TextView label, android.widget.ProgressBar bar) {
            this.dialog = dialog;
            this.label = label;
            this.bar = bar;
        }

        void setProgress(int done, int total, String message) {
            if (message != null) label.setText(message);
            if (total <= 0) {
                if (!bar.isIndeterminate()) bar.setIndeterminate(true);
                return;
            }
            if (bar.isIndeterminate()) {
                bar.setIndeterminate(false);
                bar.setMax(1000);
            }
            int progress = (int) Math.max(0, Math.min(1000, Math.round(done * 1000.0 / total)));
            bar.setProgress(progress);
        }
    }

    static ProgressUi progressUi(Activity activity, String title, String message, String cancelLabel,
                                 Runnable onCancel) {
        final AlertDialog[] ref = new AlertDialog[1];
        LinearLayout body = column(activity);
        TextView label = text(activity, message == null ? "" : message, 14, MUTED);
        label.setLineSpacing(dp(activity, 3), 1.2f);
        label.setPadding(dp(activity, 2), dp(activity, 6), dp(activity, 2), 0);
        body.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        android.widget.ProgressBar bar = new android.widget.ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setIndeterminateTintList(ColorStateList.valueOf(PEACH));
        bar.setProgressTintList(ColorStateList.valueOf(PEACH));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(TRACK));
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 8));
        barParams.topMargin = dp(activity, 18);
        body.addView(bar, barParams);
        if (cancelLabel != null && !cancelLabel.isEmpty()) {
            TextView cancel = sheetButton(activity, cancelLabel, 0, STYLE_SUB, v -> {
                if (onCancel != null) onCancel.run();
                if (ref[0] != null) ref[0].dismiss();
            });
            LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cancelParams.topMargin = dp(activity, 14);
            body.addView(cancel, cancelParams);
        }
        ref[0] = sheetInternal(activity, title, body, false, false, false, 0.62f);
        return new ProgressUi(ref[0], label, bar);
    }

    /** Bottom sheet whose content is a recycling ListView (used for long tables of contents). */
    static AlertDialog listSheet(Activity activity, String title, ListView list) {
        return sheetInternal(activity, title, list, true, true, false, 0.62f);
    }

    static LinearLayout dialogBody(Activity activity) {
        LinearLayout body = column(activity);
        body.setPadding(0, dp(activity, 2), 0, 0);
        return body;
    }

    static void section(LinearLayout parent, String label) {
        Context context = parent.getContext();
        TextView header = text(context, label, 13, PEACH);
        header.setTypeface(sans(context, 700));
        header.setPadding(0, dp(context, 22), 0, dp(context, 6));
        parent.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    static TextView valueRow(LinearLayout parent, String label, String value, View.OnClickListener click) {
        Context context = parent.getContext();
        LinearLayout row = row(context);
        row.setMinimumHeight(dp(context, click == null ? 0 : 48));
        TextView name = text(context, label, 13, MUTED);
        flexible(row, name);
        TextView val = text(context, value == null ? "" : value, 13, TEXT);
        val.setTypeface(sans(context, 600));
        val.setGravity(Gravity.END);
        row.addView(val);
        row.setPadding(dp(context, 2), dp(context, 12), dp(context, 2), dp(context, 12));
        if (click != null) {
            row.setBackground(ripple(context, Color.TRANSPARENT, 10));
            row.setOnClickListener(click);
            row.setFocusable(true);
            row.setClickable(true);
        }
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return val;
    }

    static SeekBar slider(Context context, float min, float max, float value,
                          SeekBar.OnSeekBarChangeListener listener) {
        SeekBar bar = new SeekBar(context);
        bar.setMin(0);
        bar.setMax(100);
        bar.setProgress((int) ((value - min) / (max - min) * 100));
        bar.setProgressTintList(ColorStateList.valueOf(PEACH));
        bar.setThumbTintList(ColorStateList.valueOf(PEACH));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(TRACK));
        bar.setPadding(dp(context, 6), dp(context, 12), dp(context, 6), dp(context, 12));
        bar.setMinimumHeight(dp(context, 48));
        bar.setOnSeekBarChangeListener(listener);
        return bar;
    }

    static String chapterLabel(Library.ChapterRow chapter) {
        String number = Chapters.explicitNumber(chapter.title);
        String title = Reader.chapterDisplay(chapter.title);
        return number == null || Chapters.isSection(chapter.title) ? title : Chapters.pad(number) + "  " + title;
    }
}
