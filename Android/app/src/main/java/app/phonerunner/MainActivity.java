package app.phonerunner;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

/** A WebView that loads the hosted page, plus a small bridge (window.RunnerNative) for native chimes. */
public class MainActivity extends Activity {
    static final int MAX_CHIMES = 20;
    private WebView web;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        WebView.setWebContentsDebuggingEnabled(true);   // lets you inspect the page from a laptop via chrome://inspect
        web = new WebView(this);
        web.setBackgroundColor(0xFF141517);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);                   // localStorage
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Bridge(), "RunnerNative");
        setContentView(web);
        web.loadUrl(getString(R.string.start_url));
    }

    @Override
    public void onBackPressed() {
        moveTaskToBack(true);   // keep the app and page alive instead of closing
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("runner", Context.MODE_PRIVATE);
    }

    private void cancelAll() {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        for (int k = 0; k < MAX_CHIMES; k++) {
            Intent in = new Intent(this, AlarmReceiver.class);
            PendingIntent pi = PendingIntent.getBroadcast(this, k, in, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (pi != null) { am.cancel(pi); pi.cancel(); }
        }
    }

    private String scheduleAll(String json) {
        cancelAll();
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            String m = "NOT scheduled: this app is not allowed to set exact alarms";
            Chime.logLine(this, m);
            return m;
        }
        try {
            JSONArray a = new JSONArray(json);
            PendingIntent show = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            long earliest = System.currentTimeMillis() + 300;
            int k = 0;
            for (int i = 0; i < a.length() && k < MAX_CHIMES; i++) {
                JSONObject o = a.getJSONObject(i);
                long t = o.getLong("t");
                if (t < earliest) continue;   // alerts already past are never played
                Intent in = new Intent(this, AlarmReceiver.class).putExtra("n", o.optInt("n", 3)).putExtra("t", t);
                PendingIntent pi = PendingIntent.getBroadcast(this, k, in, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(t, show), pi);
                k++;
            }
            Chime.logLine(this, "scheduled " + k + " chime(s)");
            return "ok: scheduled " + k;
        } catch (Throwable e) {
            String m = "schedule error: " + e;
            Chime.logLine(this, m);
            return m;
        }
    }

    private long lastPlayNow = 0;

    /** Called from the page as window.RunnerNative.xxx(...). These run on a background thread. */
    class Bridge {
        /** json: [{"t": epochMilliseconds, "n": 1 or 3}, ...]. Replaces anything scheduled before. */
        @JavascriptInterface public String schedule(String json) { return scheduleAll(json); }
        @JavascriptInterface public void cancel() { cancelAll(); Chime.logLine(MainActivity.this, "cancelled all"); }
        @JavascriptInterface public void playNow(int n) {
            long t = System.currentTimeMillis();
            if (t - lastPlayNow < 400) { Chime.logLine(MainActivity.this, "ignored a second playNow within 0.4 s"); return; }
            lastPlayNow = t;
            new Thread(() -> Chime.play(MainActivity.this.getApplicationContext(), n)).start();
        }
        /** Opens the system screen where exact alarms can be allowed (only needed if info() says exactOk:false). */
        @JavascriptInterface public void openExactAlarmSettings() {
            runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 31)
                        startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName())));
                } catch (Throwable e) { Chime.logLine(MainActivity.this, "could not open settings: " + e); }
            });
        }
        /** "duck" (default), "pause" or "none": what other audio does while the chime sounds. */
        @JavascriptInterface public void setFocusMode(String m) { prefs().edit().putString("focus", m).apply(); }
        /** "phones" (default), "both" or "media": which audio stream and route the chime uses. */
        @JavascriptInterface public void setRoute(String m) { prefs().edit().putString("route", m).apply(); }
        @JavascriptInterface public String info() {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            AlarmManager alm = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            boolean exactOk = Build.VERSION.SDK_INT < 31 || alm.canScheduleExactAlarms();
            return "{\"android\":" + Build.VERSION.SDK_INT
                    + ",\"exactOk\":" + exactOk
                    + ",\"alarmVolume\":" + am.getStreamVolume(AudioManager.STREAM_ALARM)
                    + ",\"alarmMax\":" + am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                    + ",\"focus\":\"" + prefs().getString("focus", "duck") + "\""
                    + ",\"route\":\"" + prefs().getString("route", "phones") + "\""
                    + ",\"outputs\":\"" + Chime.outputsText(MainActivity.this) + "\"}";
        }
        @JavascriptInterface public String fireLog() { return prefs().getString("firelog", ""); }
        @JavascriptInterface public void clearFireLog() { prefs().edit().remove("firelog").apply(); }
    }
}
