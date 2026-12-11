package org.hulk.hulksender;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {

    private static final String DISCORD_API_BASE = "https://discord.com/api/v10";
    private static final String PREFS_NAME = "hulk_sender_prefs";

    private static final int BG_DARK = 0xFF0B0F14;
    private static final int BG_CARD = 0xFF111822;
    private static final int BG_INPUT = 0xFF161E29;
    private static final int BG_LOG = 0xFF0F151D;
    private static final int BORDER_SUBTLE = 0xFF283548;

    private static final int C_GREEN = 0xFF4ADE80;
    private static final int C_LIME = 0xFFA3E635;
    private static final int C_CYAN = 0xFF22D3EE;
    private static final int C_BLUE = 0xFF38BDF8;
    private static final int C_GOLD = 0xFFFACC15;
    private static final int C_PINK = 0xFFF472B6;
    private static final int C_PURPLE = 0xFFC084FC;
    private static final int C_ORANGE = 0xFFFB923C;
    private static final int C_RED = 0xFFEF4444;
    private static final int C_MUTED = 0xFF94A3B8;
    private static final int C_WHITE = 0xFFF8FAFC;

    private EditText tokensInput;
    private EditText channelsInput;
    private EditText messageInput;
    private EditText cooldownInput;
    private EditText countInput;

    private Button startBtn;
    private Button stopBtn;
    private TextView logView;
    private ScrollView logScroll;

    private LinearLayout mainContent;
    private LinearLayout splashOverlay;
    private final List<Animator> splashAnimators = new ArrayList<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private final SpannableStringBuilder logBuffer = new SpannableStringBuilder();
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private final Object stopLock = new Object();
    private Thread masterThread;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout frameRoot = new FrameLayout(this);
        frameRoot.setBackgroundColor(BG_DARK);

        mainContent = buildMainContent();
        mainContent.setAlpha(0f);
        frameRoot.addView(mainContent, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        splashOverlay = buildSplashOverlay();
        frameRoot.addView(splashOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(frameRoot);
        loadSavedState();
        appendColored("Ready. Fill in the fields above and tap START.\n", C_MUTED, false);
        startSplashAnimation();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        uiHandler.removeCallbacksAndMessages(null);
        stopSplashAnimators();
    }

    private LinearLayout buildMainContent() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG_DARK);
        root.setPadding(dp(14), dp(14), dp(14), dp(12));

        // --- Header with Logo + HULK Title ---
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER);
        headerRow.setPadding(0, 0, 0, dp(4));

        ImageView miniLogo = createRoundedLogoView(dp(38), dp(10));
        LinearLayout.LayoutParams miniLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        miniLp.rightMargin = dp(10);
        headerRow.addView(miniLogo, miniLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setGravity(Gravity.CENTER_VERTICAL);

        TextView hulkBanner = new TextView(this);
        hulkBanner.setText("H U L K");
        hulkBanner.setTextColor(C_GREEN);
        hulkBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        hulkBanner.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        titleCol.addView(hulkBanner);

        TextView subtitleView = new TextView(this);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        subtitleView.setTypeface(Typeface.DEFAULT_BOLD);
        subtitleView.setText(buildRainbowSubtitle());
        titleCol.addView(subtitleView);

        headerRow.addView(titleCol);
        root.addView(headerRow);

        View divider = new View(this);
        GradientDrawable divGrad = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{C_GREEN, C_CYAN, C_GOLD, C_PINK});
        divider.setBackground(divGrad);
        LinearLayout.LayoutParams divParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(2));
        divParams.topMargin = dp(4);
        divParams.bottomMargin = dp(8);
        root.addView(divider, divParams);

        // --- Scrollable Inputs ---
        ScrollView formScroll = new ScrollView(this);
        LinearLayout.LayoutParams formParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.15f);
        formScroll.setLayoutParams(formParams);

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);

        tokensInput = addField(form, "Discord Tokens (one per line)", C_CYAN,
                "Paste token(s) here...", true, dp(74));
        channelsInput = addField(form, "Channel IDs (comma or space separated)", C_BLUE,
                "e.g. 1496825695081336942, 1462871779679801385", false, dp(44));
        messageInput = addField(form, "Message Text", C_GOLD,
                "Enter message or <:emoji:id>...", true, dp(64));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(2), 0, dp(4));

        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        colParams.rightMargin = dp(6);
        leftCol.setLayoutParams(colParams);
        cooldownInput = addField(leftCol, "Cooldown (sec)", C_PINK, "5 or 5-10", false, dp(44));

        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rightParams.leftMargin = dp(6);
        rightCol.setLayoutParams(rightParams);
        countInput = addField(rightCol, "Count / Bot (0=inf)", C_LIME, "2", false, dp(44));
        countInput.setInputType(InputType.TYPE_CLASS_NUMBER);

        row.addView(leftCol);
        row.addView(rightCol);
        form.addView(row);

        formScroll.addView(form);
        root.addView(formScroll);

        // --- Buttons ---
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnRowParams.topMargin = dp(8);
        btnRowParams.bottomMargin = dp(8);
        btnRow.setLayoutParams(btnRowParams);

        startBtn = makeButton("START", 0xFF22C55E, 0xFF052E16, 1.0f);
        startBtn.setOnClickListener(v -> {
            animateButtonTap(v);
            onStartClicked();
        });

        stopBtn = makeButton("STOP", C_RED, C_WHITE, 1.0f);
        stopBtn.setEnabled(false);
        stopBtn.setAlpha(0.5f);
        stopBtn.setOnClickListener(v -> {
            animateButtonTap(v);
            onStopClicked();
        });

        Button clearBtn = makeButton("CLEAR", 0xFF334155, C_WHITE, 0.7f);
        clearBtn.setOnClickListener(v -> {
            animateButtonTap(v);
            clearLogs();
        });

        addWithMargin(btnRow, startBtn, dp(4));
        addWithMargin(btnRow, stopBtn, dp(4));
        btnRow.addView(clearBtn);
        root.addView(btnRow);

        // --- Live Log Console ---
        logScroll = new ScrollView(this);
        LinearLayout.LayoutParams logScrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.95f);
        logScroll.setLayoutParams(logScrollParams);
        logScroll.setBackground(makeRoundedBg(BG_LOG, BORDER_SUBTLE, dp(8)));
        logScroll.setPadding(dp(10), dp(8), dp(10), dp(8));

        logView = new TextView(this);
        logView.setTextColor(C_WHITE);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        logView.setTypeface(Typeface.MONOSPACE);
        logScroll.addView(logView);
        root.addView(logScroll);

        return root;
    }

    private LinearLayout buildSplashOverlay() {
        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setGravity(Gravity.CENTER);
        overlay.setBackgroundColor(BG_DARK);
        overlay.setPadding(dp(28), dp(28), dp(28), dp(28));
        overlay.setClickable(true);
        overlay.setFocusable(true);

        // Glowing logo container
        FrameLayout logoFrame = new FrameLayout(this);
        logoFrame.setTag("logoFrame");
        logoFrame.setBackground(makeRoundedBg(BG_CARD, C_GREEN, dp(28)));
        logoFrame.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams logoFrameLp = new LinearLayout.LayoutParams(dp(138), dp(138));
        logoFrameLp.bottomMargin = dp(20);
        overlay.addView(logoFrame, logoFrameLp);

        ImageView splashLogo = createRoundedLogoView(dp(126), dp(22));
        logoFrame.addView(splashLogo, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Big green HULK title
        TextView splashTitle = new TextView(this);
        splashTitle.setTag("splashTitle");
        splashTitle.setText("H U L K");
        splashTitle.setTextColor(C_GREEN);
        splashTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 42);
        splashTitle.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        splashTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = dp(10);
        overlay.addView(splashTitle, titleLp);

        // DEV BY HULK animated pill badge
        TextView devBadge = new TextView(this);
        devBadge.setTag("devBadge");
        devBadge.setText(buildDevByHulkText());
        devBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        devBadge.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        devBadge.setGravity(Gravity.CENTER);
        devBadge.setPadding(dp(20), dp(10), dp(20), dp(10));
        devBadge.setBackground(makeRoundedBg(BG_CARD, C_CYAN, dp(24)));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeLp.bottomMargin = dp(28);
        overlay.addView(devBadge, badgeLp);

        // Animated progress bar track
        int trackWidth = dp(230);
        FrameLayout track = new FrameLayout(this);
        track.setTag("progressTrack");
        track.setBackground(makeRoundedBg(BG_INPUT, BORDER_SUBTLE, dp(6)));
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(trackWidth, dp(10));
        trackLp.bottomMargin = dp(10);
        overlay.addView(track, trackLp);

        View progressFill = new View(this);
        progressFill.setTag("progressFill");
        GradientDrawable fillGrad = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{C_GREEN, C_CYAN, C_GOLD, C_PINK});
        fillGrad.setCornerRadius(dp(6));
        progressFill.setBackground(fillGrad);
        track.addView(progressFill, new FrameLayout.LayoutParams(1, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView statusText = new TextView(this);
        statusText.setTag("splashStatus");
        statusText.setText("Loading HULK Engine...");
        statusText.setTextColor(C_MUTED);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusText.setTypeface(Typeface.MONOSPACE);
        overlay.addView(statusText);

        return overlay;
    }

    private ImageView createRoundedLogoView(int sizePx, int radiusPx) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.hulk_logo);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setClipToOutline(true);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        return iv;
    }

    private CharSequence buildDevByHulkText() {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        String[] parts = {"★  ", "DEV ", "BY ", "HULK", "  ★"};
        int[] cols = {C_GOLD, C_CYAN, C_PINK, C_GREEN, C_GOLD};
        for (int i = 0; i < parts.length; i++) {
            int start = sb.length();
            sb.append(parts[i]);
            sb.setSpan(new ForegroundColorSpan(cols[i]), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    private void startSplashAnimation() {
        View logoFrame = splashOverlay.findViewWithTag("logoFrame");
        View splashTitle = splashOverlay.findViewWithTag("splashTitle");
        View devBadge = splashOverlay.findViewWithTag("devBadge");
        View progressFill = splashOverlay.findViewWithTag("progressFill");
        TextView splashStatus = splashOverlay.findViewWithTag("splashStatus");

        logoFrame.setAlpha(0f);
        logoFrame.setScaleX(0.45f);
        logoFrame.setScaleY(0.45f);
        splashTitle.setAlpha(0f);
        splashTitle.setTranslationY(dp(24));
        devBadge.setAlpha(0f);
        devBadge.setTranslationY(dp(20));

        AnimatorSet logoEnter = new AnimatorSet();
        logoEnter.playTogether(
                ObjectAnimator.ofFloat(logoFrame, "alpha", 0f, 1f),
                ObjectAnimator.ofFloat(logoFrame, "scaleX", 0.45f, 1f),
                ObjectAnimator.ofFloat(logoFrame, "scaleY", 0.45f, 1f)
        );
        logoEnter.setDuration(650);
        logoEnter.setInterpolator(new OvershootInterpolator(1.5f));
        logoEnter.start();
        splashAnimators.add(logoEnter);

        // Subtle continuous pulse on the logo
        ObjectAnimator pulseX = ObjectAnimator.ofFloat(logoFrame, "scaleX", 1f, 1.06f);
        pulseX.setDuration(700);
        pulseX.setStartDelay(650);
        pulseX.setRepeatCount(ValueAnimator.INFINITE);
        pulseX.setRepeatMode(ValueAnimator.REVERSE);
        ObjectAnimator pulseY = ObjectAnimator.ofFloat(logoFrame, "scaleY", 1f, 1.06f);
        pulseY.setDuration(700);
        pulseY.setStartDelay(650);
        pulseY.setRepeatCount(ValueAnimator.INFINITE);
        pulseY.setRepeatMode(ValueAnimator.REVERSE);
        pulseX.start();
        pulseY.start();
        splashAnimators.add(pulseX);
        splashAnimators.add(pulseY);

        // Title entrance
        AnimatorSet titleEnter = new AnimatorSet();
        titleEnter.playTogether(
                ObjectAnimator.ofFloat(splashTitle, "alpha", 0f, 1f),
                ObjectAnimator.ofFloat(splashTitle, "translationY", dp(24), 0f)
        );
        titleEnter.setStartDelay(180);
        titleEnter.setDuration(500);
        titleEnter.setInterpolator(new AccelerateDecelerateInterpolator());
        titleEnter.start();
        splashAnimators.add(titleEnter);

        // DEV BY HULK badge entrance + border color shimmer
        AnimatorSet badgeEnter = new AnimatorSet();
        badgeEnter.playTogether(
                ObjectAnimator.ofFloat(devBadge, "alpha", 0f, 1f),
                ObjectAnimator.ofFloat(devBadge, "translationY", dp(20), 0f)
        );
        badgeEnter.setStartDelay(320);
        badgeEnter.setDuration(500);
        badgeEnter.setInterpolator(new OvershootInterpolator(1.2f));
        badgeEnter.start();
        splashAnimators.add(badgeEnter);

        ValueAnimator borderCycle = ValueAnimator.ofObject(
                new ArgbEvaluator(), C_GREEN, C_CYAN, C_GOLD, C_PINK, C_GREEN);
        borderCycle.setDuration(1800);
        borderCycle.setRepeatCount(ValueAnimator.INFINITE);
        borderCycle.addUpdateListener(anim -> {
            int col = (int) anim.getAnimatedValue();
            if (devBadge.getBackground() instanceof GradientDrawable) {
                ((GradientDrawable) devBadge.getBackground()).setStroke(dp(1), col);
            }
            if (logoFrame.getBackground() instanceof GradientDrawable) {
                ((GradientDrawable) logoFrame.getBackground()).setStroke(dp(2), col);
            }
        });
        borderCycle.start();
        splashAnimators.add(borderCycle);

        // Progress bar fill animation
        int fullTrackPx = dp(230);
        ValueAnimator barAnim = ValueAnimator.ofInt(dp(12), fullTrackPx);
        barAnim.setStartDelay(250);
        barAnim.setDuration(1650);
        barAnim.setInterpolator(new AccelerateDecelerateInterpolator());
        barAnim.addUpdateListener(anim -> {
            int w = (int) anim.getAnimatedValue();
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) progressFill.getLayoutParams();
            lp.width = w;
            progressFill.setLayoutParams(lp);
        });
        barAnim.start();
        splashAnimators.add(barAnim);

        uiHandler.postDelayed(() -> splashStatus.setText("Connecting Modules..."), 750);
        uiHandler.postDelayed(() -> {
            splashStatus.setText("Ready!");
            splashStatus.setTextColor(C_GREEN);
        }, 1550);

        uiHandler.postDelayed(this::dismissSplash, 2050);
    }

    private void dismissSplash() {
        if (splashOverlay.getVisibility() != View.VISIBLE) {
            return;
        }
        AnimatorSet out = new AnimatorSet();
        out.playTogether(
                ObjectAnimator.ofFloat(splashOverlay, "alpha", 1f, 0f),
                ObjectAnimator.ofFloat(splashOverlay, "scaleX", 1f, 1.06f),
                ObjectAnimator.ofFloat(splashOverlay, "scaleY", 1f, 1.06f),
                ObjectAnimator.ofFloat(mainContent, "alpha", 0f, 1f)
        );
        out.setDuration(400);
        out.setInterpolator(new AccelerateDecelerateInterpolator());
        out.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                stopSplashAnimators();
                splashOverlay.setVisibility(View.GONE);
            }
        });
        out.start();
    }

    private void stopSplashAnimators() {
        for (Animator anim : splashAnimators) {
            anim.cancel();
        }
        splashAnimators.clear();
    }

    private void animateButtonTap(View v) {
        v.animate().cancel();
        v.setScaleX(0.95f);
        v.setScaleY(0.95f);
        v.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(140)
                .setInterpolator(new OvershootInterpolator(2f))
                .start();
    }

    private CharSequence buildRainbowSubtitle() {
        String[] parts = {
                "* ", "H", "U", "L", "K", " ", "M", "U", "L", "T", "I", "-",
                "S", "E", "N", "D", "E", "R", " *"
        };
        int[] colors = {
                C_RED, C_GOLD, C_GREEN, C_CYAN, C_PURPLE, C_WHITE,
                C_BLUE, C_LIME, C_GOLD, C_PINK, C_CYAN, C_ORANGE,
                C_GREEN, C_CYAN, C_GOLD, C_PURPLE, C_BLUE, C_GREEN, C_RED
        };
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (int i = 0; i < parts.length; i++) {
            int start = sb.length();
            sb.append(parts[i]);
            sb.setSpan(new ForegroundColorSpan(colors[i % colors.length]), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    private EditText addField(LinearLayout parent, String labelText, int labelColor,
                              String hint, boolean multiline, int heightPx) {
        TextView lbl = new TextView(this);
        lbl.setText(labelText);
        lbl.setTextColor(labelColor);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setPadding(dp(2), dp(4), 0, dp(3));
        parent.addView(lbl);

        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(0xFF64748B);
        et.setTextColor(C_WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        et.setBackground(makeRoundedBg(BG_INPUT, BORDER_SUBTLE, dp(8)));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        if (multiline) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            et.setGravity(Gravity.TOP | Gravity.START);
        } else {
            et.setInputType(InputType.TYPE_CLASS_TEXT);
            et.setSingleLine(true);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, heightPx);
        lp.bottomMargin = dp(4);
        et.setLayoutParams(lp);
        parent.addView(et);
        return et;
    }

    private Button makeButton(String text, int bgColor, int textColor, float weight) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextColor(textColor);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        btn.setBackground(makeRoundedBg(bgColor, bgColor, dp(8)));
        btn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), weight));
        return btn;
    }

    private void addWithMargin(LinearLayout row, View child, int rightMargin) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
        lp.rightMargin = rightMargin;
        child.setLayoutParams(lp);
        row.addView(child);
    }

    private GradientDrawable makeRoundedBg(int fillColor, int strokeColor, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setStroke(dp(1), strokeColor);
        gd.setCornerRadius(radiusPx);
        return gd;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private void loadSavedState() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        tokensInput.setText(prefs.getString("tokens", ""));
        channelsInput.setText(prefs.getString("channels", ""));
        messageInput.setText(prefs.getString("message", ""));
        cooldownInput.setText(prefs.getString("cooldown", "5"));
        countInput.setText(prefs.getString("count", "2"));
    }

    private void saveState() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString("tokens", tokensInput.getText().toString())
                .putString("channels", channelsInput.getText().toString())
                .putString("message", messageInput.getText().toString())
                .putString("cooldown", cooldownInput.getText().toString())
                .putString("count", countInput.getText().toString())
                .apply();
    }

    private void clearLogs() {
        logBuffer.clear();
        logView.setText("");
    }

    private void appendColored(String text, int color, boolean bold) {
        runOnUiThread(() -> {
            int start = logBuffer.length();
            logBuffer.append(text);
            logBuffer.setSpan(new ForegroundColorSpan(color), start, logBuffer.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (bold) {
                logBuffer.setSpan(new StyleSpan(Typeface.BOLD), start, logBuffer.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (logBuffer.length() > 14000) {
                logBuffer.delete(0, logBuffer.length() - 10000);
            }
            logView.setText(logBuffer);
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void setRunningUi(boolean running) {
        runOnUiThread(() -> {
            startBtn.setEnabled(!running);
            startBtn.setAlpha(running ? 0.5f : 1.0f);
            stopBtn.setEnabled(running);
            stopBtn.setAlpha(running ? 1.0f : 0.5f);
        });
    }

    private void onStartClicked() {
        if (masterThread != null && masterThread.isAlive()) {
            return;
        }

        List<String> tokens = parseTokens(tokensInput.getText().toString());
        if (tokens.isEmpty()) {
            appendColored("[Error] ", C_RED, true);
            appendColored("Enter at least one Discord token.\n", C_WHITE, false);
            return;
        }

        List<String> channelIds = parseChannelIds(channelsInput.getText().toString());
        if (channelIds == null || channelIds.isEmpty()) {
            appendColored("[Error] ", C_RED, true);
            appendColored("Enter valid numeric channel ID(s).\n", C_WHITE, false);
            return;
        }

        String msgText = messageInput.getText().toString().trim();
        if (msgText.isEmpty()) {
            appendColored("[Error] ", C_RED, true);
            appendColored("Message text cannot be empty.\n", C_WHITE, false);
            return;
        }

        double[] cooldownRange;
        int count;
        try {
            cooldownRange = parseCooldown(cooldownInput.getText().toString());
            count = parseCount(countInput.getText().toString());
        } catch (IllegalArgumentException e) {
            appendColored("[Error] ", C_RED, true);
            appendColored(e.getMessage() + "\n", C_WHITE, false);
            return;
        }

        saveState();
        stopRequested.set(false);
        setRunningUi(true);

        String countLabel = (count == 0) ? "unlimited" : String.valueOf(count);
        appendColored("[Config] ", C_GREEN, true);
        appendColored("Tokens: " + tokens.size() + " | ", C_CYAN, false);
        appendColored("Channels: " + channelIds.size() + " | ", C_BLUE, false);
        appendColored("Cooldown: " + cooldownRange[0] + "-" + cooldownRange[1] + "s | ", C_PINK, false);
        appendColored("Count: " + countLabel + "\n", C_GOLD, false);

        masterThread = new Thread(() -> runAllTokens(
                tokens, channelIds, msgText, cooldownRange[0], cooldownRange[1], count));
        masterThread.start();
    }

    private void onStopClicked() {
        stopRequested.set(true);
        synchronized (stopLock) {
            stopLock.notifyAll();
        }
        appendColored("[Stop] ", C_ORANGE, true);
        appendColored("Stopping workers...\n", C_WHITE, false);
    }

    private boolean waitWithStop(long millis) {
        if (millis <= 0) {
            return stopRequested.get();
        }
        long deadline = System.currentTimeMillis() + millis;
        synchronized (stopLock) {
            while (!stopRequested.get()) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    break;
                }
                try {
                    stopLock.wait(remaining);
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }
        return stopRequested.get();
    }

    private void runAllTokens(List<String> tokens, List<String> channelIds, String msgText,
                              double cMin, double cMax, int msgCount) {
        Random rng = new Random();
        List<Thread> workers = new ArrayList<>();
        try {
            for (int i = 0; i < tokens.size(); i++) {
                if (stopRequested.get()) {
                    break;
                }
                if (i > 0) {
                    long staggerMs = 2000L + (long) (rng.nextDouble() * 3000L);
                    if (waitWithStop(staggerMs)) {
                        break;
                    }
                }
                final int idx = i;
                final String tok = tokens.get(i);
                Thread t = new Thread(() -> runSingleToken(
                        tok, idx, channelIds, msgText, cMin, cMax, msgCount));
                workers.add(t);
                t.start();
            }

            for (Thread t : workers) {
                try {
                    t.join();
                } catch (InterruptedException ignored) {
                }
            }
        } catch (Throwable t) {
            appendColored("[Crash Guard] " + t.getMessage() + "\n", C_RED, true);
        }

        appendColored("\n==========================\n", C_CYAN, true);
        appendColored("   ★  ", C_GOLD, true);
        appendColored("DEV ", C_BLUE, true);
        appendColored("BY ", C_PINK, true);
        appendColored("HULK", C_GREEN, true);
        appendColored("  ★\n", C_GOLD, true);
        appendColored("==========================\n", C_CYAN, true);
        setRunningUi(false);
    }

    private void runSingleToken(String token, int index, List<String> channelIds,
                                String msgText, double cMin, double cMax, int msgCount) {
        Random rng = new Random();
        HttpResult me;
        try {
            me = httpJson("GET", DISCORD_API_BASE + "/users/@me", token, null);
        } catch (Exception e) {
            appendColored("[Login Error] ", C_RED, true);
            appendColored("Token Index " + index + " network error: " + e.getMessage() + "\n", C_WHITE, false);
            return;
        }

        if (me.status == 401) {
            appendColored("[Login Error] ", C_RED, true);
            appendColored("Token Index " + index + " is invalid.\n", C_WHITE, false);
            return;
        }
        if (me.status != 200) {
            appendColored("[Login Error] ", C_RED, true);
            appendColored("Token Index " + index + " failed (HTTP " + me.status + ").\n", C_WHITE, false);
            return;
        }

        String username = "Bot-" + index;
        try {
            if (me.body != null && me.body.has("username")) {
                username = me.body.getString("username");
            }
        } catch (Exception ignored) {
        }

        appendColored("[" + username + "] ", C_GREEN, true);
        appendColored("Logged in successfully. (Index: " + index + ")\n", C_LIME, false);

        int sent = 0;
        int channelIdx = 0;
        int consecutiveFailures = 0;
        String limitLabel = (msgCount == 0) ? "unlimited" : String.valueOf(msgCount);
        String preview = msgText.length() > 28 ? msgText.substring(0, 28) : msgText;

        while (!stopRequested.get() && (msgCount == 0 || sent < msgCount)) {
            String cid = channelIds.get(channelIdx % channelIds.size());
            channelIdx++;

            try {
                JSONObject payload = new JSONObject();
                payload.put("content", msgText);
                HttpResult res = httpJson(
                        "POST", DISCORD_API_BASE + "/channels/" + cid + "/messages", token, payload.toString());

                if (res.status == 200 || res.status == 201) {
                    sent++;
                    consecutiveFailures = 0;
                    appendColored("[" + username + "] ", C_CYAN, false);
                    appendColored("Sent (" + sent + "/" + limitLabel + ") ", C_GREEN, false);
                    appendColored("to ", C_MUTED, false);
                    appendColored(cid, C_GOLD, false);
                    appendColored(": " + preview + "\n", C_WHITE, false);
                } else if (res.status == 429) {
                    consecutiveFailures++;
                    double retryAfter = 5.0;
                    if (res.body != null && res.body.has("retry_after")) {
                        retryAfter = res.body.optDouble("retry_after", 5.0);
                    }
                    appendColored("[" + username + "] ", C_GOLD, false);
                    appendColored(String.format("Rate limited in %s. Waiting %.1fs...\n", cid, retryAfter), C_WHITE, false);
                    if (waitWithStop((long) (retryAfter * 1000.0))) {
                        break;
                    }
                    continue;
                } else {
                    consecutiveFailures++;
                    appendColored("[" + username + "] ", C_RED, false);
                    appendColored("Send error in " + cid + ": HTTP " + res.status + "\n", C_WHITE, false);
                }
            } catch (Exception e) {
                consecutiveFailures++;
                appendColored("[" + username + "] ", C_RED, false);
                appendColored("Network error in " + cid + ": " + e.getMessage() + "\n", C_WHITE, false);
            }

            if (msgCount > 0 && sent >= msgCount) {
                break;
            }

            if (consecutiveFailures >= channelIds.size()) {
                appendColored("[" + username + "] ", C_GOLD, false);
                appendColored("All target channels failed; pausing 30s...\n", C_WHITE, false);
                consecutiveFailures = 0;
                if (waitWithStop(30000L)) {
                    break;
                }
                continue;
            }

            double delaySec = (cMin == cMax) ? cMin : cMin + rng.nextDouble() * (cMax - cMin);
            if (delaySec > 0 && waitWithStop((long) (delaySec * 1000.0))) {
                break;
            }
        }

        appendColored("[" + username + "] Finished sending " + sent + " message(s).\n", C_GREEN, true);
    }

    private static class HttpResult {
        final int status;
        final JSONObject body;

        HttpResult(int status, JSONObject body) {
            this.status = status;
            this.body = body;
        }
    }

    private HttpResult httpJson(String method, String urlStr, String token, String jsonBody) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Authorization", token);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36");

            if (jsonBody != null) {
                conn.setDoOutput(true);
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                }
            }
            JSONObject obj = null;
            String raw = sb.toString().trim();
            if (raw.startsWith("{")) {
                try {
                    obj = new JSONObject(raw);
                } catch (Exception ignored) {
                }
            }
            return new HttpResult(code, obj);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private List<String> parseTokens(String raw) {
        Set<String> set = new LinkedHashSet<>();
        String normalized = raw.replace(",", "\n");
        for (String line : normalized.split("\\r?\\n")) {
            String t = line.trim();
            if (!t.isEmpty()) {
                set.add(t);
            }
        }
        return new ArrayList<>(set);
    }

    private List<String> parseChannelIds(String raw) {
        Set<String> set = new LinkedHashSet<>();
        for (String item : raw.replace(",", " ").trim().split("\\s+")) {
            if (item.isEmpty()) {
                continue;
            }
            for (int i = 0; i < item.length(); i++) {
                if (!Character.isDigit(item.charAt(i))) {
                    return null;
                }
            }
            set.add(item);
        }
        return new ArrayList<>(set);
    }

    private double[] parseCooldown(String raw) {
        String s = raw.trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("Cooldown cannot be empty.");
        }
        try {
            if (s.contains("-")) {
                String[] parts = s.split("-", 2);
                double min = Double.parseDouble(parts[0].trim());
                double max = Double.parseDouble(parts[1].trim());
                if (min < 0 || max < 0 || min > max) {
                    throw new IllegalArgumentException("Invalid cooldown range (e.g. 5-10).");
                }
                return new double[]{min, max};
            }
            double val = Double.parseDouble(s);
            if (val < 0) {
                throw new IllegalArgumentException("Cooldown must be >= 0.");
            }
            return new double[]{val, val};
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Enter cooldown as a number (e.g. 5) or range (e.g. 5-10).");
        }
    }

    private int parseCount(String raw) {
        String s = raw.trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("Count cannot be empty.");
        }
        try {
            int val = Integer.parseInt(s);
            if (val < 0) {
                throw new IllegalArgumentException("Count must be >= 0.");
            }
            return val;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Count must be a whole number >= 0.");
        }
    }
}
