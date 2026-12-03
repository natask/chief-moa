package ag.companion;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Thoughts: tap, talk, tap again. Keeps the audio and the raw words on the
 * phone, then shows a cleaned-up copy and a summary from the gateway.
 */
public final class AgThoughtsActivity extends Activity {
    private static final int REQUEST_MIC = 41;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private AgThoughtStore store;
    private TextView statusView;
    private TextView liveView;
    private Button talkButton;
    private LinearLayout listView;
    private MoaStreamingVoiceSessionController voice;
    private AgThoughtStore.AudioWriter audio;
    private AgThoughtStore.Thought current;
    private MediaPlayer player;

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
        if (voice != null && voice.isActive()) finishTalking();
        stopPlayback();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (voice != null) voice.destroy();
        closeAudio();
        worker.shutdown();
        super.onDestroy();
    }

    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(MoaColors.SURFACE_0);
        root.setPadding(dp(20), dp(28), dp(20), dp(12));

        TextView title = text("Thoughts", 26f, MoaColors.PAPER);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("Tap, say what is on your mind, tap again.", 14f, MoaColors.MUTED));

        talkButton = new Button(this);
        talkButton.setAllCaps(false);
        talkButton.setTextSize(18f);
        talkButton.setTextColor(MoaColors.INK);
        talkButton.setOnClickListener(v -> onTalkPressed());
        LinearLayout.LayoutParams talkParams = new LinearLayout.LayoutParams(dp(168), dp(168));
        talkParams.gravity = Gravity.CENTER_HORIZONTAL;
        talkParams.topMargin = dp(24);
        root.addView(talkButton, talkParams);
        setTalkIdle();

        statusView = text("", 14f, MoaColors.MUTED);
        statusView.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(statusView, matchWidth(dp(12)));
        liveView = text("", 16f, MoaColors.PAPER);
        liveView.setTextIsSelectable(true);
        root.addView(liveView, matchWidth(dp(8)));

        ScrollView scroll = new ScrollView(this);
        listView = new LinearLayout(this);
        listView.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private void onTalkPressed() {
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
            setStatus("Thoughts needs the microphone to listen.");
        }
    }

    private void startTalking() {
        String token = MoaPrefs.gatewayToken(this);
        if (token.isEmpty()) {
            setStatus("Open Ag once to connect it to your gateway, then come back.");
            return;
        }
        stopPlayback();
        current = store.create(System.currentTimeMillis());
        try {
            audio = store.openAudio(current.id);
        } catch (Exception error) {
            audio = null;
            setStatus("Could not save audio locally. The gateway still keeps a copy.");
        }
        String sessionId = MoaPrefs.conversationId(this);
        current.sessionId = sessionId;
        saveQuietly(current);
        voice = new MoaStreamingVoiceSessionController(
                MoaPrefs.gatewayUrl(this), token, false, sessionId,
                MoaPrefs.conversationBranchId(this, sessionId), false, new VoiceCallback());
        voice.setTranscriptionOnly(true);
        voice.setSourceSurface("android-thoughts");
        AgThoughtStore.AudioWriter writer = audio;
        if (writer != null) voice.setPcmTap(writer::write);
        voice.startSession();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        liveView.setText("");
        setTalkRecording();
        setStatus("Listening…");
        render();
    }

    private void finishTalking() {
        if (voice == null) return;
        talkButton.setEnabled(false);
        setStatus("Transcribing…");
        voice.commitTurn();
    }

    private void onTurnEnded(String turnId, boolean completed) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (voice != null) voice.destroy();
        voice = null;
        AgThoughtStore.Thought thought = current;
        current = null;
        long duration = closeAudio();
        setTalkIdle();
        if (thought == null) return;
        if (turnId != null && !turnId.isEmpty()) thought.turnId = turnId;
        thought.durationMs = duration;
        String live = liveView.getText().toString().trim();
        if (thought.raw.isEmpty()) thought.raw = live;
        thought.status = AgThoughtStore.PROCESSING;
        saveQuietly(thought);
        setStatus(completed ? "Cleaning up and summarizing…" : "Saved. Recovering the words…");
        render();
        worker.execute(() -> processOne(thought));
    }

    private void processPending() {
        for (AgThoughtStore.Thought thought : store.list()) {
            if (thought.needsWork() && (current == null || !thought.id.equals(current.id))) {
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
                setStatus(AgThoughtStore.DONE.equals(thought.status) ? "" : thought.error);
                liveView.setText("");
            }
            render();
        });
    }

    private void render() {
        if (listView == null) return;
        listView.removeAllViews();
        List<AgThoughtStore.Thought> thoughts = store.list();
        for (AgThoughtStore.Thought thought : thoughts) {
            if (current != null && thought.id.equals(current.id)) continue;
            listView.addView(card(thought), matchWidth(dp(14)));
        }
    }

    private View card(AgThoughtStore.Thought t) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(MoaColors.RAISED);
        bg.setCornerRadius(dp(16));
        bg.setStroke(1, MoaColors.RAISED_BORDER);
        card.setBackground(bg);

        String when = DateFormat.format("EEE MMM d, h:mm a", t.createdAt)
                + (t.durationMs > 0 ? "  ·  " + (t.durationMs / 1000) + "s" : "");
        card.addView(text(when, 12f, MoaColors.MUTED_DARK));
        if (!t.summary.isEmpty()) {
            TextView summary = text(t.summary, 16f, MoaColors.GOLD_BRIGHT);
            summary.setTextIsSelectable(true);
            card.addView(summary, matchWidth(dp(6)));
        }
        if (!t.cleaned.isEmpty()) {
            card.addView(text("Cleaned up", 12f, MoaColors.MUTED), matchWidth(dp(10)));
            TextView cleaned = text(t.cleaned, 15f, MoaColors.PAPER);
            cleaned.setTextIsSelectable(true);
            card.addView(cleaned);
        }
        TextView raw = text("What you said\n" + (t.raw.isEmpty() ? "(no words yet)" : t.raw), 14f, MoaColors.MUTED);
        raw.setTextIsSelectable(true);
        raw.setVisibility(t.cleaned.isEmpty() ? View.VISIBLE : View.GONE);
        card.addView(raw, matchWidth(dp(10)));
        if (!AgThoughtStore.DONE.equals(t.status)) {
            String note = AgThoughtStore.PROCESSING.equals(t.status) ? "Working on it…" : t.error;
            if (note != null && !note.isEmpty()) card.addView(text(note, 13f, MoaColors.EMBER), matchWidth(dp(8)));
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(small("Copy", v -> copy(t)));
        File wav = store.audioFile(t.id);
        if (wav.length() > 44) actions.addView(small("Play", v -> play(wav)));
        if (!t.cleaned.isEmpty()) {
            actions.addView(small("Original", v ->
                    raw.setVisibility(raw.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE)));
        }
        if (AgThoughtStore.NEEDS_RETRY.equals(t.status)) {
            actions.addView(small("Retry", v -> {
                t.status = AgThoughtStore.PROCESSING;
                render();
                worker.execute(() -> processOne(t));
            }));
        }
        card.addView(actions, matchWidth(dp(8)));
        return card;
    }

    private void copy(AgThoughtStore.Thought t) {
        StringBuilder text = new StringBuilder();
        if (!t.summary.isEmpty()) text.append(t.summary).append("\n\n");
        text.append(t.cleaned.isEmpty() ? t.raw : t.cleaned);
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Thought", text.toString().trim()));
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
    }

    private void play(File wav) {
        stopPlayback();
        try {
            player = new MediaPlayer();
            player.setDataSource(wav.getAbsolutePath());
            player.setOnCompletionListener(mp -> stopPlayback());
            player.prepare();
            player.start();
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
            main.post(() -> setStatus("Could not save this thought on the phone."));
        }
    }

    private void setTalkIdle() {
        talkButton.setText("Talk");
        talkButton.setEnabled(true);
        talkButton.setBackground(circle(MoaColors.GOLD));
    }

    private void setTalkRecording() {
        talkButton.setText("Done");
        talkButton.setEnabled(true);
        talkButton.setBackground(circle(MoaColors.EMBER));
    }

    private GradientDrawable circle(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(color);
        return shape;
    }

    private void setStatus(String value) {
        if (statusView != null) statusView.setText(value == null ? "" : value);
    }

    private TextView text(String value, float size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(0f, 1.15f);
        return view;
    }

    private Button small(String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(13f);
        button.setOnClickListener(listener);
        return button;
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
        @Override public void onSessionReady(String sessionId) { setStatus("Listening…"); }
        @Override public void onRecordingStarted() { }
        @Override public void onAudioCaptured() { }
        @Override public void onRecordingStopped() { setStatus("Transcribing…"); }
        @Override public void onTranscriptPartial(String id, String text, long sequence) {
            if (text != null && !text.trim().isEmpty()) liveView.setText(text.trim());
        }
        @Override public void onTranscriptFinal(String id, String text, long sequence) {
            if (text == null || text.trim().isEmpty()) return;
            liveView.setText(text.trim());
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
    }
}
