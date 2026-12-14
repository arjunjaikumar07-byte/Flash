package com.gana.flash;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;

/**
 * Runs in the background, listens for "Flash", then hands the command to {@link Commands}.
 * Modes: WAKE (waiting for "Flash"), COMMAND (heard "Flash", waiting for the command),
 * CONFIRM (waiting for yes/no), DICTATE (waiting for free text, e.g. a message body).
 */
public class FlashService extends Service implements RecognitionListener, TextToSpeech.OnInitListener {

    public static final String ACTION_STOP = "com.gana.flash.STOP";
    public static final String ACTION_TEXT = "com.gana.flash.TEXT";
    public static final String ACTION_STATUS = "com.gana.flash.STATUS";
    public static final String EXTRA_TEXT = "text";
    public static final String PREFS = "flash";
    public static final String PREF_QUIET = "quiet";

    private static final String CHANNEL = "flash";
    private static final int NOTIF_ID = 1;

    public static volatile boolean running = false;
    public static volatile String lastStatus = "Flash is off";

    public interface TextCallback { void onText(String text); }

    private enum Mode { WAKE, COMMAND, CONFIRM, DICTATE }

    private final Handler h = new Handler(Looper.getMainLooper());
    private Mode mode = Mode.WAKE;
    private int attempts = 0;
    private int errorStreak = 0;
    private Runnable pendingConfirm;
    private TextCallback pendingText;
    private String pendingPrompt;

    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean speaking = false;
    private Runnable afterSpeak;
    private boolean useDefaultLanguage = false;
    private AudioManager audio;
    private boolean mutedByUs = false;
    private Commands commands;

    private final Runnable listenRunnable = this::startListening;

    // ---------- Service lifecycle ----------

    @Override
    public void onCreate() {
        super.onCreate();
        audio = getSystemService(AudioManager.class);
        createChannel();
        Notification n = buildNotification("Say \"Flash\" and a command");
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIF_ID, n);
        }
        running = true;
        commands = new Commands(this);
        tts = new TextToSpeech(this, this);
        status("Listening for \"Flash\"…");
        listenSoon(500);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_TEXT.equals(intent.getAction())) {
            String text = intent.getStringExtra(EXTRA_TEXT);
            if (text != null && !text.trim().isEmpty()) {
                status("Typed: " + text);
                handleHeard(single(text), true);
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        h.removeCallbacksAndMessages(null);
        destroyRecognizer();
        if (tts != null) tts.shutdown();
        unmute();
        status("Flash is off");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    // ---------- Public helpers used by Commands / PhoneActions ----------

    /** Speak, then run {@code after} (may be null), then keep listening. */
    public void say(String text, Runnable after) {
        status(text);
        afterSpeak = after;
        if (!ttsReady) {
            runAfterSpeak();
            return;
        }
        h.removeCallbacks(listenRunnable);
        stopRecognizer();
        unmute();
        speaking = true;
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "flash" + System.nanoTime());
    }

    /** Ask a yes/no question; run {@code onYes} only if the answer is yes. */
    public void askConfirm(String question, Runnable onYes) {
        pendingConfirm = onYes;
        pendingPrompt = question;
        mode = Mode.CONFIRM;
        attempts = 0;
        say(question, null);
    }

    /** Ask for free text (like the body of a message). */
    public void askForText(String question, TextCallback cb) {
        pendingText = cb;
        pendingPrompt = question;
        mode = Mode.DICTATE;
        attempts = 0;
        say(question, null);
    }

    // ---------- Text to speech ----------

    @Override
    public void onInit(int result) {
        if (result != TextToSpeech.SUCCESS) return;
        int r = tts.setLanguage(new Locale("en", "IN"));
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.getDefault());
        }
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { h.post(FlashService.this::onSpeakDone); }
            @Override public void onError(String id) { h.post(FlashService.this::onSpeakDone); }
        });
        ttsReady = true;
    }

    private void onSpeakDone() {
        speaking = false;
        runAfterSpeak();
    }

    private void runAfterSpeak() {
        Runnable r = afterSpeak;
        afterSpeak = null;
        if (r != null) r.run();
        if (running) listenSoon(300);
    }

    // ---------- Speech recognition ----------

    private void listenSoon(long delayMs) {
        h.removeCallbacks(listenRunnable);
        h.postDelayed(listenRunnable, delayMs);
    }

    private void startListening() {
        if (!running || speaking) return;
        int am = audio.getMode();
        if (am == AudioManager.MODE_IN_CALL || am == AudioManager.MODE_IN_COMMUNICATION) {
            status("On a call — Flash is paused");
            listenSoon(3000);
            return;
        }
        if (recognizer == null) {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                status("Speech recognition isn't available. Install or enable the Google app.");
                listenSoon(10000);
                return;
            }
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(this);
        }
        if (getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_QUIET, true)) mute();

        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        if (!useDefaultLanguage) i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        try {
            recognizer.startListening(i);
        } catch (Exception e) {
            destroyRecognizer();
            listenSoon(1000);
        }
    }

    @Override public void onReadyForSpeech(Bundle params) { }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onRmsChanged(float rmsdB) { }
    @Override public void onBufferReceived(byte[] buffer) { }
    @Override public void onEndOfSpeech() { }
    @Override public void onPartialResults(Bundle partialResults) { }
    @Override public void onEvent(int eventType, Bundle params) { }

    @Override
    public void onError(int error) {
        if (!running) return;
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            status("Microphone permission missing. Open Flash and tap Grant permissions.");
            stopSelf();
            return;
        }
        if (error == 12 || error == 13) useDefaultLanguage = true; // language not supported/available
        boolean silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        if (!silence) {
            errorStreak++;
            destroyRecognizer();
        }
        if (mode != Mode.WAKE && silence) {
            attempts++;
            if (attempts >= 2) {
                resetMode();
                say("Okay, never mind.", null);
                return;
            }
            if (mode != Mode.COMMAND && pendingPrompt != null) {
                say(pendingPrompt, null);
                return;
            }
        }
        listenSoon(silence ? 200 : Math.min(500L * errorStreak, 5000L));
    }

    @Override
    public void onResults(Bundle results) {
        errorStreak = 0;
        ArrayList<String> heard = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (heard == null || heard.isEmpty()) {
            listenSoon(200);
            return;
        }
        handleHeard(heard, false);
    }

    /** typed = true means it came from the test box, so no wake word is needed. */
    private void handleHeard(ArrayList<String> heard, boolean typed) {
        String first = heard.get(0);
        switch (mode) {
            case CONFIRM: {
                boolean yes = false, no = false;
                for (String s : heard) {
                    if (Commands.matchesAny(s, Commands.NO)) { no = true; break; }
                    if (Commands.matchesAny(s, Commands.YES)) { yes = true; break; }
                }
                if (yes) {
                    Runnable r = pendingConfirm;
                    resetMode();
                    if (r != null) r.run();
                } else if (no) {
                    resetMode();
                    say("Okay, cancelled.", null);
                } else if (++attempts >= 2) {
                    resetMode();
                    say("Okay, cancelled.", null);
                } else {
                    say("Please say yes or no.", null);
                }
                return;
            }
            case DICTATE: {
                TextCallback cb = pendingText;
                resetMode();
                if (cb != null) cb.onText(first);
                return;
            }
            case COMMAND: {
                resetMode();
                commands.run(first);
                return;
            }
            case WAKE:
            default: {
                if (typed) {
                    commands.run(first);
                    return;
                }
                for (String s : heard) {
                    String lower = s.toLowerCase(Locale.ROOT);
                    Matcher m = Commands.WAKE.matcher(lower);
                    if (m.find()) {
                        String rest = lower.substring(m.end()).replaceAll("^[\\s,.!?]+", "").trim();
                        if (rest.isEmpty()) {
                            mode = Mode.COMMAND;
                            attempts = 0;
                            say("Yes?", null);
                        } else {
                            commands.run(rest);
                        }
                        return;
                    }
                }
                listenSoon(200);
            }
        }
    }

    private void resetMode() {
        mode = Mode.WAKE;
        attempts = 0;
        pendingConfirm = null;
        pendingText = null;
        pendingPrompt = null;
    }

    private void stopRecognizer() {
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (Exception ignored) { }
        }
    }

    private void destroyRecognizer() {
        if (recognizer != null) {
            try { recognizer.destroy(); } catch (Exception ignored) { }
            recognizer = null;
        }
    }

    private static ArrayList<String> single(String s) {
        ArrayList<String> l = new ArrayList<>();
        l.add(s);
        return l;
    }

    // ---------- Beep muting ----------

    private void mute() {
        if (mutedByUs) return;
        try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
            mutedByUs = true;
        } catch (Exception ignored) { }
    }

    private void unmute() {
        if (!mutedByUs) return;
        try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
        } catch (Exception ignored) { }
        mutedByUs = false;
    }

    // ---------- Notification & status ----------

    private void status(String text) {
        lastStatus = text;
        Intent i = new Intent(ACTION_STATUS).setPackage(getPackageName()).putExtra(EXTRA_TEXT, text);
        sendBroadcast(i);
        if (running) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.notify(NOTIF_ID, buildNotification(text));
        }
    }

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Flash listening", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private Notification buildNotification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, FlashService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_flash)
                .setContentTitle("Flash is on")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_flash), "Stop", stop).build())
                .build();
    }
}
