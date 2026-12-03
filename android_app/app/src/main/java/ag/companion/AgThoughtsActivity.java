package ag.companion;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Thoughts: tap, talk, tap again. Keeps the audio and the raw words on the
 * phone, then shows a summary and a cleaned-up copy from the gateway.
 *
 * Layout rule: the recorder panel has a fixed height and nothing in it
 * changes size, so the list never jumps while you talk.
 */
public final class AgThoughtsActivity extends Activity {
    private static final int REQUEST_MIC = 41;
    private static final int LIVE_BOX_DP = 112;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private AgThoughtStore store;
    private TextView statusView;
    private TextView liveView;
    private ScrollView liveScroll;
    private View levelBar;
    private FrameLayout levelTrack;
    private TextView talkButton;
    private LinearLayout listView;
    private MoaStreamingVoiceSessionController voice;
    private AgThoughtStore.AudioWriter audio;
    private AgThoughtStore.Thought current;
    private MediaPlayer player;
    private long recordingStartedAt;
    private volatile float level;
    private boolean transcribing;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (current == null) return;
            if (!transcribing) {
                long seconds = (SystemClock.elapsedRealtime() - recordingStartedAt) / 1000;
                statusView.setText(String.format(Locale.US, "Listening  ·  %d:%02d", seconds / 60, seconds % 60));
            }
            int width = levelTrack.getWidth();
            ViewGroup.LayoutParams params = levelBar.getLayoutParams();
            params.width = Math.max(dp(4), Math.round(width * meterFraction(level)));
            levelBar.setLayoutParams(params);
            main.postDelayed(this, 80);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new AgThoughtStore(getFilesDir());
        setContentView(buildLayout());
        worker.execute(() -> {
            store.recoverAudio();
            main.post(this::render);
            processPending();
        });
    }

    @Override
    protected void onStop() {
        // Android blocks background microphone use, so finish the thought here.
        if (voice != null && voice.isActive() && !transcribing) finishTalking();
        stopPlayback();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(ticker);
        if (voice != null) voice.destroy();
        closeAudio();
        worker.shutdown();
        super.onDestroy();
    }

    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(MoaColors.SURFACE_0);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(24), dp(16), dp(8));
        TextView title = text("Thoughts", 26f, MoaColors.PAPER);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // Ag opens here; the chat, history, and settings are one tap away.
        header.addView(chip("Chat and settings", v -> startActivity(new Intent(this, MainActivity.class))));
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(16), 0, dp(16), dp(16));
        listView = new LinearLayout(this);
        listView.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listView);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View recorder = buildRecorder();
        root.addView(recorder, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // Android 15 draws edge to edge: keep content clear of the status and
        // navigation bars so the Talk button is never under the system bar.
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int[] bars = systemBars(insets);
            view.setPadding(0, bars[0], 0, 0);
            recorder.setPadding(dp(20), dp(14), dp(20), dp(18) + bars[1]);
            return insets;
        });
        return root;
    }

    private View buildRecorder() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(14), dp(20), dp(18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(MoaColors.RAISED);
        bg.setCornerRadii(new float[] {dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
        panel.setBackground(bg);

        statusView = text("Tap Talk and say what is on your mind", 13f, MoaColors.MUTED);
        statusView.setSingleLine(true);
        statusView.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(statusView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(20)));

        liveScroll = new ScrollView(this);
        liveScroll.setVerticalScrollBarEnabled(false);
        liveView = text("", 16f, MoaColors.PAPER);
        liveView.setHint("Your words appear here as you talk.");
        liveView.setHintTextColor(MoaColors.MUTED_DARK);
        liveScroll.addView(liveView);
        LinearLayout.LayoutParams liveParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(LIVE_BOX_DP));
        liveParams.topMargin = dp(8);
        panel.addView(liveScroll, liveParams);

        levelTrack = new FrameLayout(this);
        levelTrack.setBackground(rounded(MoaColors.RAISED_2, dp(2)));
        levelBar = new View(this);
        levelBar.setBackground(rounded(MoaColors.GOLD, dp(2)));
        levelTrack.addView(levelBar, new FrameLayout.LayoutParams(dp(4), dp(4)));
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        trackParams.topMargin = dp(10);
        panel.addView(levelTrack, trackParams);
        levelTrack.setVisibility(View.INVISIBLE);

        talkButton = text("Talk", 18f, MoaColors.INK);
        talkButton.setTypeface(Typeface.DEFAULT_BOLD);
        talkButton.setGravity(Gravity.CENTER);
        talkButton.setOnClickListener(v -> onTalkPressed());
        LinearLayout.LayoutParams talkParams = new LinearLayout.LayoutParams(dp(96), dp(96));
        talkParams.gravity = Gravity.CENTER_HORIZONTAL;
        talkParams.topMargin = dp(14);
        panel.addView(talkButton, talkParams);
        setTalkIdle();
        return panel;
    }

    private void onTalkPressed() {
        if (transcribing) return;
        if (voice != null && voice.isActive()) {
            finishTalking();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQUEST_MIC);
            return;
        }
        startTalking();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == REQUEST_MIC && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            startTalking();
        } else if (code == REQUEST_MIC) {
            statusView.setText("Thoughts needs the microphone to listen.");
        }
    }

    private void startTalking() {
        String token = MoaPrefs.gatewayToken(this);
        if (token.isEmpty()) {
            statusView.setText("Open Ag once to connect it, then come back.");
            return;
        }
        stopPlayback();
        current = store.create(System.currentTimeMillis());
        try {
            audio = store.openAudio(current.id);
        } catch (Exception error) {
            audio = null;
        }
        String sessionId = MoaPrefs.conversationId(this);
        current.sessionId = sessionId;
        saveQuietly(current);
        voice = new MoaStreamingVoiceSessionController(
                MoaPrefs.gatewayUrl(this), token, false, sessionId,
                MoaPrefs.conversationBranchId(this, sessionId), false, new VoiceCallback());
        voice.setTranscriptionOnly(true);
        voice.setSourceSurface("android-thoughts");
        voice.setProfileOverride(AgThoughtProcessor.speakerContextOverride());
        AgThoughtStore.AudioWriter writer = audio;
        voice.setPcmTap(pcm -> {
            if (writer != null) writer.write(pcm);
            level = rms(pcm);
        });
        voice.startSession();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        liveView.setText("");
        recordingStartedAt = SystemClock.elapsedRealtime();
        level = 0f;
        levelTrack.setVisibility(View.VISIBLE);
        setTalkRecording();
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    private void finishTalking() {
        if (voice == null) return;
        transcribing = true;
        statusView.setText("Finishing your words…");
        talkButton.setAlpha(0.5f);
        voice.commitTurn();
    }

    private void onTurnEnded(String turnId, boolean completed) {
        main.removeCallbacks(ticker);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (voice != null) voice.destroy();
        voice = null;
        transcribing = false;
        AgThoughtStore.Thought thought = current;
        current = null;
        long duration = closeAudio();
        levelTrack.setVisibility(View.INVISIBLE);
        setTalkIdle();
        if (thought == null) return;
        if (turnId != null && !turnId.isEmpty()) thought.turnId = turnId;
        thought.durationMs = duration;
        String live = liveView.getText().toString().trim();
        if (thought.raw.isEmpty()) thought.raw = live;
        thought.status = AgThoughtStore.PROCESSING;
        saveQuietly(thought);
        liveView.setText("");
        statusView.setText(completed ? "Saved. Writing the summary…" : "Saved. Recovering your words…");
        render();
        worker.execute(() -> processOne(thought));
    }

    private void processPending() {
        for (AgThoughtStore.Thought thought : store.list()) {
            AgThoughtStore.Thought active = current;
            if (thought.needsWork() && (active == null || !thought.id.equals(active.id))) {
                processOne(thought);
            }
        }
    }

    private void processOne(AgThoughtStore.Thought thought) {
        new AgThoughtProcessor(new Gateway(), MoaOverlayGatewayRequests.deviceId(getContentResolver()))
                .process(thought);
        saveQuietly(thought);
        main.post(() -> {
            if (current == null) {
                statusView.setText(AgThoughtStore.DONE.equals(thought.status)
                        ? "Tap Talk and say what is on your mind" : "Saved. Tap Retry on the thought.");
            }
            render();
        });
    }

    private void render() {
        if (listView == null) return;
        listView.removeAllViews();
        List<AgThoughtStore.Thought> thoughts = store.list();
        int shown = 0;
        for (AgThoughtStore.Thought thought : thoughts) {
            AgThoughtStore.Thought active = current;
            if (active != null && thought.id.equals(active.id)) continue;
            listView.addView(card(thought), matchWidth(shown == 0 ? dp(4) : dp(12)));
            shown++;
        }
        if (shown == 0) {
            TextView empty = text("Your thoughts show up here, newest first.", 15f, MoaColors.MUTED_DARK);
            empty.setPadding(dp(4), dp(24), dp(4), 0);
            listView.addView(empty);
        }
    }

    private View card(AgThoughtStore.Thought t) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(10));
        GradientDrawable bg = rounded(MoaColors.SURFACE_1, dp(18));
        bg.setStroke(1, MoaColors.RAISED_BORDER);
        card.setBackground(bg);

        String when = DateFormat.format("EEE MMM d · h:mm a", t.createdAt)
                + (t.durationMs > 0 ? "  ·  " + formatDuration(t.durationMs) : "");
        card.addView(text(when, 12f, MoaColors.MUTED_DARK));

        if (!t.summary.isEmpty()) {
            TextView summary = text("", 15f, MoaColors.PAPER);
            summary.setText(briefText(t.summary));
            summary.setTextIsSelectable(true);
            card.addView(summary, matchWidth(dp(8)));
        } else if (AgThoughtStore.PROCESSING.equals(t.status)) {
            card.addView(text("Writing the summary…", 14f, MoaColors.GOLD), matchWidth(dp(8)));
        }

        TextView detail = text("", 14f, MoaColors.MUTED);
        detail.setTextIsSelectable(true);
        boolean hasCleaned = !t.cleaned.isEmpty();
        detail.setText(hasCleaned ? t.cleaned : (t.raw.isEmpty() ? "(no words yet)" : t.raw));
        detail.setVisibility(t.summary.isEmpty() ? View.VISIBLE : View.GONE);
        card.addView(detail, matchWidth(dp(8)));

        TextView original = text("What you said\n" + t.raw, 13f, MoaColors.MUTED_DARK);
        original.setTextIsSelectable(true);
        original.setVisibility(View.GONE);
        card.addView(original, matchWidth(dp(8)));

        if (AgThoughtStore.NEEDS_RETRY.equals(t.status) && !t.error.isEmpty()) {
            card.addView(text(t.error, 13f, MoaColors.EMBER), matchWidth(dp(8)));
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(chip("Copy", v -> copy(t)));
        File wav = store.audioFile(t.id);
        if (wav.length() > 44) actions.addView(chip("Play", v -> togglePlay(wav, (TextView) v)));
        if (hasCleaned && !t.summary.isEmpty()) {
            actions.addView(chip("Cleaned up", v -> toggle(detail, (TextView) v, "Cleaned up")));
        }
        if (!t.raw.isEmpty()) actions.addView(chip("Original", v -> toggle(original, (TextView) v, "Original")));
        if (AgThoughtStore.DONE.equals(t.status)) {
            actions.addView(chip("Redo", v -> {
                t.summary = "";
                t.cleaned = "";
                t.status = AgThoughtStore.PROCESSING;
                saveQuietly(t);
                render();
                worker.execute(() -> processOne(t));
            }));
        }
        if (AgThoughtStore.NEEDS_RETRY.equals(t.status)) {
            actions.addView(chip("Retry", v -> {
                t.status = AgThoughtStore.PROCESSING;
                render();
                worker.execute(() -> processOne(t));
            }));
        }
        HorizontalScrollView actionScroll = new HorizontalScrollView(this);
        actionScroll.setHorizontalScrollBarEnabled(false);
        actionScroll.addView(actions);
        card.addView(actionScroll, matchWidth(dp(10)));
        return card;
    }

    /** First line of the brief is the headline; the rest keeps its own lines. */
    static CharSequence briefText(String summary) {
        String value = summary.trim();
        int newline = value.indexOf('\n');
        SpannableStringBuilder out = new SpannableStringBuilder(value);
        int end = newline < 0 ? value.length() : newline;
        out.setSpan(new StyleSpan(Typeface.BOLD), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return out;
    }

    private void toggle(View target, TextView chip, String label) {
        boolean show = target.getVisibility() != View.VISIBLE;
        target.setVisibility(show ? View.VISIBLE : View.GONE);
        chip.setTextColor(show ? MoaColors.GOLD_BRIGHT : MoaColors.PAPER);
        chip.setText(label);
    }

    private void copy(AgThoughtStore.Thought t) {
        StringBuilder text = new StringBuilder();
        if (!t.summary.isEmpty()) text.append(t.summary).append("\n\n");
        text.append(t.cleaned.isEmpty() ? t.raw : t.cleaned);
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Thought", text.toString().trim()));
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
    }

    private void togglePlay(File wav, TextView chip) {
        if (player != null) {
            stopPlayback();
            render();
            return;
        }
        try {
            player = new MediaPlayer();
            player.setDataSource(wav.getAbsolutePath());
            player.setOnCompletionListener(mp -> {
                stopPlayback();
                render();
            });
            player.prepare();
            player.start();
            chip.setText("Stop");
            chip.setTextColor(MoaColors.GOLD_BRIGHT);
        } catch (Exception error) {
            stopPlayback();
            Toast.makeText(this, "Could not play this recording", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopPlayback() {
        if (player == null) return;
        try {
            player.release();
        } catch (Exception ignored) {
        }
        player = null;
    }

    private long closeAudio() {
        AgThoughtStore.AudioWriter writer = audio;
        audio = null;
        return writer == null ? 0 : writer.close();
    }

    private void saveQuietly(AgThoughtStore.Thought thought) {
        try {
            store.save(thought);
        } catch (Exception error) {
            main.post(() -> statusView.setText("Could not save this thought on the phone."));
        }
    }

    private void setTalkIdle() {
        talkButton.setText("Talk");
        talkButton.setAlpha(1f);
        talkButton.setTextColor(MoaColors.INK);
        talkButton.setBackground(circle(MoaColors.GOLD));
    }

    private void setTalkRecording() {
        talkButton.setText("Done");
        talkButton.setAlpha(1f);
        talkButton.setTextColor(MoaColors.INK);
        talkButton.setBackground(circle(MoaColors.EMBER));
    }

    @SuppressWarnings("deprecation")
    private static int[] systemBars(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            return new int[] {bars.top, bars.bottom};
        }
        return new int[] {insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetBottom()};
    }

    static float rms(byte[] pcm) {
        if (pcm == null || pcm.length < 2) return 0f;
        double sum = 0;
        int samples = pcm.length / 2;
        for (int i = 0; i + 1 < pcm.length; i += 2) {
            int sample = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
            sum += (double) sample * sample;
        }
        return (float) (Math.sqrt(sum / samples) / 32768.0);
    }

    /** Maps RMS to 0..1 on a decibel scale: -50 dBFS is empty, 0 dBFS is full. */
    static float meterFraction(float rms) {
        if (rms <= 0f) return 0f;
        double db = 20.0 * Math.log10(rms);
        return (float) Math.max(0.0, Math.min(1.0, (db + 50.0) / 50.0));
    }

    static String formatDuration(long ms) {
        long seconds = Math.max(1, ms / 1000);
        return seconds < 60 ? seconds + "s" : String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    private GradientDrawable circle(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(color);
        return shape;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        return shape;
    }

    private TextView text(String value, float size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(0f, 1.2f);
        return view;
    }

    private TextView chip(String label, View.OnClickListener listener) {
        TextView chip = text(label, 13f, MoaColors.PAPER);
        chip.setSingleLine(true);
        chip.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable bg = rounded(0x00000000, dp(16));
        bg.setStroke(1, MoaColors.COMPOSER_BORDER);
        chip.setBackground(bg);
        chip.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = dp(8);
        chip.setLayoutParams(params);
        return chip;
    }

    private LinearLayout.LayoutParams matchWidth(int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = topMargin;
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private final class Gateway implements AgThoughtProcessor.Gateway {
        private MoaGatewayClient client() {
            return new MoaGatewayClient(MoaPrefs.gatewayUrl(AgThoughtsActivity.this),
                    MoaPrefs.gatewayToken(AgThoughtsActivity.this));
        }

        @Override public JSONObject rewrite(JSONObject body) throws Exception {
            return client().writingStyleRewrite(body);
        }

        @Override public JSONObject chat(JSONObject body) throws Exception {
            return client().chatRaw(body);
        }

        @Override public JSONObject retranscribe(String sessionId, String turnId) throws Exception {
            return client().retranscribe(sessionId, turnId);
        }
    }

    private final class VoiceCallback implements MoaStreamingVoiceSessionController.Callback {
        private String turnId = "";

        @Override public void onSessionStarted(String sessionId, String startedTurnId) {
            turnId = startedTurnId == null ? "" : startedTurnId;
            if (current != null) {
                if (sessionId != null && !sessionId.isEmpty()) current.sessionId = sessionId;
                current.turnId = turnId;
                saveQuietly(current);
            }
        }
        @Override public void onSessionReady(String sessionId) { }
        @Override public void onRecordingStarted() { }
        @Override public void onAudioCaptured() { }
        @Override public void onRecordingStopped() { }
        @Override public void onTranscriptPartial(String id, String text, long sequence) {
            showLive(text);
        }
        @Override public void onTranscriptFinal(String id, String text, long sequence) {
            if (text == null || text.trim().isEmpty()) return;
            showLive(text);
            if (current != null) current.raw = text.trim();
        }
        @Override public void onAssistantText(String id, String text) { }
        @Override public void onAssistantAudioStarted(String id) { }
        @Override public void onAssistantAudioChunk(String id) { }
        @Override public void onAssistantPlaybackProgress(String id, String text, int spokenChars) { }
        @Override public void onAssistantAudioDone(String id) { }
        @Override public void onTurnProgress(String id) { }
        @Override public void onTurnDone(String id, String status, boolean transcriptionOnly,
                boolean ttsSpoke, String replyLanguage, JSONObject terminalEvent) {
            onTurnEnded(id == null || id.isEmpty() ? turnId : id, "completed".equals(status));
        }
        @Override public void onTtsRetryDone(String id, String retryId, String status, int from, String error) { }
        @Override public void onSessionClosed() { }
        @Override public void onError(String message, Throwable error) {
            if (current != null) current.error = message == null ? "" : message;
            onTurnEnded(turnId, false);
        }

        private void showLive(String text) {
            if (text == null || text.trim().isEmpty()) return;
            liveView.setText(text.trim());
            liveScroll.post(() -> liveScroll.fullScroll(View.FOCUS_DOWN));
        }
    }
}
