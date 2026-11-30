package app.textar.probe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** One screen: start/stop the audio-capture test and show what it found. */
public class MainActivity extends Activity {
    private static final int REQ_AUDIO = 1;
    private static final int REQ_PROJECTION = 2;
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(80, 50, 80, 50);
        col.setGravity(Gravity.START);

        TextView title = new TextView(this);
        title.setText("Subtitle Test");
        title.setTextSize(30);
        col.addView(title);

        TextView help = new TextView(this);
        help.setText("1. Press Start and accept the two prompts.\n"
                + "2. Press Home, open the app you want to test and play a programme.\n"
                + "3. Watch the message at the top of the screen for a minute.\n"
                + "4. Come back here to read the result. The test stops by itself after 10 minutes.");
        help.setTextSize(18);
        help.setPadding(0, 20, 0, 20);
        col.addView(help);

        LinearLayout row = new LinearLayout(this);
        Button start = new Button(this);
        start.setText("Start test");
        start.setOnClickListener(v -> begin());
        row.addView(start);
        Button stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> {
            stopService(new Intent(this, CaptureService.class));
            refresh();
        });
        row.addView(stop);
        Button overlay = new Button(this);
        overlay.setText("Allow on-screen text");
        overlay.setOnClickListener(v -> askOverlay());
        row.addView(overlay);
        Button clear = new Button(this);
        clear.setText("Clear result");
        clear.setOnClickListener(v -> {
            prefs().edit().clear().apply();
            refresh();
        });
        row.addView(clear);
        col.addView(row);

        status = new TextView(this);
        status.setTextSize(18);
        status.setPadding(0, 30, 0, 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(status);
        col.addView(scroll);

        setContentView(col);
        start.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("probe", MODE_PRIVATE);
    }

    private void refresh() {
        SharedPreferences p = prefs();
        StringBuilder s = new StringBuilder();
        s.append("On-screen text allowed: ")
                .append(Settings.canDrawOverlays(this) ? "YES" : "NO (messages will show as small pop-ups instead)")
                .append("\n\n");
        int total = p.getInt("total", 0);
        int heard = p.getInt("heard", 0);
        if (p.contains("error")) {
            s.append("Problem: ").append(p.getString("error", "")).append("\n\n");
        }
        if (total == 0) {
            s.append("No result yet.");
        } else {
            s.append("Result: sound was heard in ").append(heard).append(" of ").append(total)
                    .append(" two-second samples. Loudest level: ").append(p.getInt("peak", 0)).append(".\n\n");
            s.append(p.getString("log", ""));
        }
        status.setText(s);
    }

    private void askOverlay() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            status.setText("This TV has no settings screen for that permission. "
                    + "It can still be granted from a phone later; the test works without it.");
        }
    }

    private void begin() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        try {
            MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
            startActivityForResult(m.createScreenCaptureIntent(), REQ_PROJECTION);
        } catch (Exception e) {
            prefs().edit().putString("error", "This TV has no screen-capture prompt: " + e).apply();
            refresh();
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == REQ_AUDIO && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            begin();
        } else {
            prefs().edit().putString("error", "The audio permission was refused.").apply();
            refresh();
        }
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        if (req != REQ_PROJECTION) return;
        if (result != RESULT_OK || data == null) {
            prefs().edit().putString("error", "The screen-capture prompt was refused.").apply();
            refresh();
            return;
        }
        prefs().edit().clear().apply();
        Intent i = new Intent(this, CaptureService.class);
        i.putExtra("code", result);
        i.putExtra("data", data);
        startForegroundService(i);
        status.setText("Test running. Press Home, open the app to test and play a programme.");
    }
}
