package app.phonerunner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.Locale;

/** Fires when an alarm set by MainActivity goes off, even if the page is paused, frozen or the screen is off. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        final int n = intent.getIntExtra("n", 3);
        final long due = intent.getLongExtra("t", 0);
        final Context app = context.getApplicationContext();
        final PendingResult pr = goAsync();   // lets the sound play on a background thread (a few seconds at most)
        new Thread(() -> {
            try {
                double late = due > 0 ? (System.currentTimeMillis() - due) / 1000.0 : 0;
                Chime.logLine(app, String.format(Locale.US, "alarm fired, n=%d, %.1f s after its time", n, late));
                Chime.play(app, n);
            } finally {
                pr.finish();
            }
        }).start();
    }
}
