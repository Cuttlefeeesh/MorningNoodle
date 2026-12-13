package app.phonerunner;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.PowerManager;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Same chimes as the page (single note, or soft lead-in plus three notes), played on the ALARM audio stream. */
final class Chime {
    private static final int RATE = 44100;
    private static final float MASTER = 2f;   // overall loudness; the alarm volume slider still applies on top

    private static void tone(float[] b, double f, double start, double dur, double vol) {
        int s0 = (int) (start * RATE), len = (int) (dur * RATE);
        for (int i = 0; i < len && s0 + i < b.length; i++) {
            double t = (double) i / RATE;
            double g = t < 0.05 ? 0.0001 * Math.pow(vol / 0.0001, t / 0.05)
                                : vol * Math.pow(0.0001 / vol, (t - 0.05) / (dur - 0.05));
            b[s0 + i] += (float) (g * Math.sin(2 * Math.PI * f * t));
        }
    }

    private static final Object LOCK = new Object();

    /** One chime at a time: a second call waits for the first to finish instead of overlapping it. */
    static void play(Context c, int n) {
        synchronized (LOCK) { playLocked(c, n); }
    }

    private static void playLocked(Context c, int n) {
        logLine(c, "play start, n=" + n);
        String focusNote = "no focus request";
        PowerManager.WakeLock wl = null;
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        AudioFocusRequest fr = null;
        AudioTrack at = null;
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "phonerunner:chime");
            wl.acquire(10000);

            double total = n == 1 ? 0.6 : 1.85;
            float[] mix = new float[(int) (total * RATE)];
            if (n == 1) {
                tone(mix, 659.25, 0, 0.5, 0.2);
            } else {
                tone(mix, 330, 0, 0.55, 0.07);
                double[] fs = {659.25, 783.99, 987.77};
                for (int i = 0; i < 3; i++) tone(mix, fs[i], 0.6 + i * 0.28, 0.5, 0.25);
            }
            short[] pcm = new short[mix.length];
            for (int i = 0; i < mix.length; i++) {
                pcm[i] = (short) Math.max(-32767, Math.min(32767, mix[i] * MASTER * 32767));
            }

            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();

            String mode = c.getSharedPreferences("runner", Context.MODE_PRIVATE).getString("focus", "duck");
            if (!mode.equals("none")) {
                fr = new AudioFocusRequest.Builder(mode.equals("pause")
                        ? AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                        : AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs).build();
                int r = am.requestAudioFocus(fr);
                focusNote = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ? "focus granted"
                        : r == AudioManager.AUDIOFOCUS_REQUEST_DELAYED ? "focus delayed" : "focus REFUSED";
                if (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) Thread.sleep(150);   // give the other app a moment to react
            }

            at = new AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.length * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();
            at.write(pcm, 0, pcm.length);
            at.play();
            Thread.sleep((long) (total * 1000) + 150);
            logLine(c, "play done, n=" + n + ", mode " + mode + ", " + focusNote);
        } catch (Throwable e) {
            logLine(c, "chime error: " + e);
        } finally {
            try { if (at != null) { at.stop(); at.release(); } } catch (Throwable ignored) {}
            try { if (fr != null) am.abandonAudioFocusRequest(fr); } catch (Throwable ignored) {}
            try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) {}
        }
    }

    /** Keeps the last 30 lines in saved settings so the page can show them (see RunnerNative.fireLog). */
    static synchronized void logLine(Context c, String s) {
        SharedPreferences p = c.getSharedPreferences("runner", Context.MODE_PRIVATE);
        String[] old = p.getString("firelog", "").split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = Math.max(0, old.length - 29); i < old.length; i++) if (!old[i].isEmpty()) sb.append(old[i]).append('\n');
        sb.append(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date())).append("  ").append(s);
        p.edit().putString("firelog", sb.toString()).apply();
    }

    private Chime() {}
}
