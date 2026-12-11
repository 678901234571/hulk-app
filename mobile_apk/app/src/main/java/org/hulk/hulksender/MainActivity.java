package org.hulk.hulksender;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Movie;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity implements SenderService.StatusListener {

    private static final String PREFS_NAME = "hulk_sender_prefs";
    private static final int REQ_NOTIF_PERM = 101;

    private static final int BG_DARK = 0xFF0B0F14;
    private static final int BG_CARD = 0xDD111822;
    private static final int BG_INPUT = 0xCC131B26;
    private static final int BG_LOG = 0xD40D131C;
    private static final int BORDER_SUBTLE = 0xAA4C3B6E;

    private static final int C_GREEN = SenderService.C_GREEN;
    private static final int C_LIME = SenderService.C_LIME;
    private static final int C_CYAN = SenderService.C_CYAN;
    private static final int C_BLUE = SenderService.C_BLUE;
    private static final int C_GOLD = SenderService.C_GOLD;
    private static final int C_PINK = SenderService.C_PINK;
    private static final int C_PURPLE = 0xFFC084FC;
    private static final int C_ORANGE = SenderService.C_ORANGE;
    private static final int C_RED = SenderService.C_RED;
    private static final int C_MUTED = SenderService.C_MUTED;
    private static final int C_WHITE = SenderService.C_WHITE;

    private EditText tokensInput;
    private EditText channelsInput;
    private EditText messageInput;
    private EditText cooldownInput;
    private EditText countInput;

    private Button startBtn;
    private Button stopBtn;
    private TextView logView;
    private ScrollView logScroll;

    private ImageView bgImageView;
    private AnimatedImageDrawable bgGifDrawable;
    private LinearLayout mainContent;
    private LinearLayout splashOverlay;
    private final List<Animator> splashAnimators = new ArrayList<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout frameRoot = new FrameLayout(this);
        frameRoot.setBackgroundColor(BG_DARK);

        View bgLayer = createAnimatedGifBackground();
        frameRoot.addView(bgLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        View bgScrim = new View(this);
        bgScrim.setBackgroundColor(0x550B0F14);
        frameRoot.addView(bgScrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        mainContent = buildMainContent();
        frameRoot.addView(mainContent, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        splashOverlay = buildSplashOverlay();
        frameRoot.addView(splashOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(frameRoot);
        loadSavedState();

        if (SenderService.getLogSnapshot().length() == 0) {
            SenderService.appendLog(
                    "Ready. Background service enabled — safe to switch apps or lock screen.\n",
                    C_MUTED, false);
        }

        if (SenderService.isRunning()) {
            splashOverlay.setVisibility(View.GONE);
            mainContent.setAlpha(1f);
        } else {
            mainContent.setAlpha(0f);
            startSplashAnimation();
        }

        requestNotificationPermissionIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        SenderService.setListener(this);
        syncLogFromService();
        setRunningUi(SenderService.isRunning());
        startBgAnimation();
    }

    @Override
    protected void onPause() {
        SenderService.setListener(null);
        stopBgAnimation();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        uiHandler.removeCallbacksAndMessages(null);
        stopSplashAnimators();
        stopBgAnimation();
        SenderService.setListener(null);
    }

    @Override
    public void onLogUpdated() {
        runOnUiThread(this::syncLogFromService);
    }

    @Override
    public void onRunningChanged(boolean running) {
        runOnUiThread(() -> setRunningUi(running));
    }

    private void syncLogFromService() {
        logView.setText(SenderService.getLogSnapshot());
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF_PERM);
            }
        }
    }

    private LinearLayout buildMainContent() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0x00000000);
        root.setPadding(dp(14), dp(14), dp(14), dp(12));

        // --- Header with Logo + HULK Title ---
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER);
        headerRow.setPadding(0, 0, 0, dp(4));

        ImageView miniLogo = createRoundedLogoView(dp(10));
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
            SenderService.clearLogs();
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
        overlay.setBackgroundColor(0xCC0B0F14);
        overlay.setPadding(dp(28), dp(28), dp(28), dp(28));
        overlay.setClickable(true);
        overlay.setFocusable(true);

        FrameLayout logoFrame = new FrameLayout(this);
        logoFrame.setTag("logoFrame");
        logoFrame.setBackground(makeRoundedBg(BG_CARD, C_GREEN, dp(28)));
        logoFrame.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams logoFrameLp = new LinearLayout.LayoutParams(dp(138), dp(138));
        logoFrameLp.bottomMargin = dp(20);
        overlay.addView(logoFrame, logoFrameLp);

        ImageView splashLogo = createRoundedLogoView(dp(22));
        logoFrame.addView(splashLogo, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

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

    private ImageView createRoundedLogoView(int radiusPx) {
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

    private void startBgAnimation() {
        if (Build.VERSION.SDK_INT >= 28 && bgGifDrawable != null) {
            bgGifDrawable.start();
        }
    }

    private void stopBgAnimation() {
        if (Build.VERSION.SDK_INT >= 28 && bgGifDrawable != null) {
            bgGifDrawable.stop();
        }
    }

    private View createAnimatedGifBackground() {
        if (Build.VERSION.SDK_INT >= 28) {
            bgImageView = new ImageView(this);
            bgImageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            try {
                ImageDecoder.Source src = ImageDecoder.createSource(getResources(), R.raw.bg_hulk);
                Drawable decoded = ImageDecoder.decodeDrawable(src);
                bgImageView.setImageDrawable(decoded);
                if (decoded instanceof AnimatedImageDrawable) {
                    bgGifDrawable = (AnimatedImageDrawable) decoded;
                    bgGifDrawable.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                    bgGifDrawable.start();
                }
            } catch (Throwable ignored) {
            }
            return bgImageView;
        }
        return new GifMovieView(this, R.raw.bg_hulk);
    }

    @SuppressWarnings("deprecation")
    private static class GifMovieView extends View {
        private final Movie movie;
        private long startTimeMs = 0L;

        GifMovieView(Activity ctx, int rawResId) {
            super(ctx);
            Movie m = null;
            try {
                m = Movie.decodeStream(ctx.getResources().openRawResource(rawResId));
            } catch (Throwable ignored) {
            }
            this.movie = m;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (movie == null || movie.width() <= 0 || movie.height() <= 0) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (startTimeMs == 0L) {
                startTimeMs = now;
            }
            int duration = Math.max(movie.duration(), 1000);
            int relTime = (int) ((now - startTimeMs) % duration);
            movie.setTime(relTime);

            float scale = Math.max((float) getWidth() / movie.width(), (float) getHeight() / movie.height());
            float dx = (getWidth() - movie.width() * scale) / 2f;
            float dy = (getHeight() - movie.height() * scale) / 2f;
            canvas.save();
            canvas.translate(dx, dy);
            canvas.scale(scale, scale);
            movie.draw(canvas, 0f, 0f);
            canvas.restore();
            postInvalidateOnAnimation();
        }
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

    private void setRunningUi(boolean running) {
        startBtn.setEnabled(!running);
        startBtn.setAlpha(running ? 0.5f : 1.0f);
        stopBtn.setEnabled(running);
        stopBtn.setAlpha(running ? 1.0f : 0.5f);
    }

    private void onStartClicked() {
        if (SenderService.isRunning()) {
            return;
        }

        ArrayList<String> tokens = parseTokens(tokensInput.getText().toString());
        if (tokens.isEmpty()) {
            SenderService.appendLog("[Error] ", C_RED, true);
            SenderService.appendLog("Enter at least one Discord token.\n", C_WHITE, false);
            return;
        }

        ArrayList<String> channelIds = parseChannelIds(channelsInput.getText().toString());
        if (channelIds == null || channelIds.isEmpty()) {
            SenderService.appendLog("[Error] ", C_RED, true);
            SenderService.appendLog("Enter valid numeric channel ID(s).\n", C_WHITE, false);
            return;
        }

        String msgText = messageInput.getText().toString().trim();
        if (msgText.isEmpty()) {
            SenderService.appendLog("[Error] ", C_RED, true);
            SenderService.appendLog("Message text cannot be empty.\n", C_WHITE, false);
            return;
        }

        double[] cooldownRange;
        int count;
        try {
            cooldownRange = parseCooldown(cooldownInput.getText().toString());
            count = parseCount(countInput.getText().toString());
        } catch (IllegalArgumentException e) {
            SenderService.appendLog("[Error] ", C_RED, true);
            SenderService.appendLog(e.getMessage() + "\n", C_WHITE, false);
            return;
        }

        saveState();
        setRunningUi(true);

        String countLabel = (count == 0) ? "unlimited" : String.valueOf(count);
        SenderService.appendLog("[Config] ", C_GREEN, true);
        SenderService.appendLog("Tokens: " + tokens.size() + " | ", C_CYAN, false);
        SenderService.appendLog("Channels: " + channelIds.size() + " | ", C_BLUE, false);
        SenderService.appendLog("Cooldown: " + cooldownRange[0] + "-" + cooldownRange[1] + "s | ", C_PINK, false);
        SenderService.appendLog("Count: " + countLabel + "\n", C_GOLD, false);

        Intent svc = new Intent(this, SenderService.class);
        svc.setAction(SenderService.ACTION_START);
        svc.putStringArrayListExtra(SenderService.EXTRA_TOKENS, tokens);
        svc.putStringArrayListExtra(SenderService.EXTRA_CHANNELS, channelIds);
        svc.putExtra(SenderService.EXTRA_MESSAGE, msgText);
        svc.putExtra(SenderService.EXTRA_COOLDOWN_MIN, cooldownRange[0]);
        svc.putExtra(SenderService.EXTRA_COOLDOWN_MAX, cooldownRange[1]);
        svc.putExtra(SenderService.EXTRA_COUNT, count);

        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

    private void onStopClicked() {
        SenderService.requestStop(this);
    }

    private ArrayList<String> parseTokens(String raw) {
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

    private ArrayList<String> parseChannelIds(String raw) {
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
