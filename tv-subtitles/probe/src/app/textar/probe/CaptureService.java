package app.textar.probe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Captures what other apps are playing and reports, every two seconds,
 * whether any sound came through. Apps that block capture deliver silence.
 */
public class CaptureService extends Service {
    private static final int RATE = 16000;
    private static final int HEARD_LEVEL = 40;       // RMS of 16-bit samples; blocked capture is 0
    private static final long MAX_RUN_MS = 10 * 60 * 1000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private MediaProjection projection;
    private AudioRecord record;
    private TextView overlay;
    private int toastCountdown;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("probe", "Subtitle Test",
                NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "probe")
                .setContentTitle("Subtitle Test is listening")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

        if (intent == null || running) return START_NOT_STICKY;
        try {
            MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
            projection = m.getMediaProjection(intent.getIntExtra("code", 0),
                    (Intent) intent.getParcelableExtra("data"));
            projection.registerCallback(new StopCallback(), ui);
            AudioPlaybackCaptureConfiguration cfg =
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();
            record = new AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(RATE * 2)
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build();
            record.startRecording();
        } catch (Exception e) {
            fail("Could not start capturing: " + e);
            return START_NOT_STICKY;
        }
        running = true;
        showOverlay();
        new Thread(this::loop, "capture").start();
        return START_NOT_STICKY;
    }

    /** Ends the capture loop when the system revokes screen capture. */
    private final class StopCallback extends MediaProjection.Callback {
        @Override
        public void onStop() {
            running = false;
        }
    }

    private void loop() {
        short[] buf = new short[RATE / 10];
        long end = System.currentTimeMillis() + MAX_RUN_MS;
        SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.US);
        SharedPreferences prefs = getSharedPreferences("probe", MODE_PRIVATE);
        StringBuilder log = new StringBuilder();
        int total = 0, heard = 0, peak = 0;
        double sum = 0;
        long count = 0;
        long windowEnd = System.currentTimeMillis() + 2000;

        while (running && System.currentTimeMillis() < end) {
            int got = record.read(buf, 0, buf.length);
            if (got < 0) {
                fail("Reading audio failed with code " + got);
                break;
            }
            for (int i = 0; i < got; i++) sum += (double) buf[i] * buf[i];
            count += got;
            if (System.currentTimeMillis() < windowEnd) continue;

            int level = count == 0 ? 0 : (int) Math.sqrt(sum / count);
            boolean ok = level >= HEARD_LEVEL;
            total++;
            if (ok) heard++;
            peak = Math.max(peak, level);
            log.insert(0, clock.format(new Date()) + "  " + (ok ? "SOUND  " : "silent ") + level + "\n");
            if (log.length() > 6000) log.setLength(6000);
            prefs.edit().putInt("total", total).putInt("heard", heard).putInt("peak", peak)
                    .putString("log", log.toString()).apply();
            report(ok, level, heard, total);
            sum = 0;
            count = 0;
            windowEnd = System.currentTimeMillis() + 2000;
        }
        running = false;
        ui.post(this::stopSelf);
    }

    private void report(boolean ok, int level, int heard, int total) {
        String msg = "Subtitle Test: " + (ok ? "HEARING SOUND" : "silence")
                + "  (level " + level + ", heard " + heard + "/" + total + ")";
        ui.post(() -> {
            if (overlay != null) {
                overlay.setText(msg);
                overlay.setBackgroundColor(ok ? Color.argb(220, 0, 110, 40) : Color.argb(220, 150, 30, 30));
            } else if (toastCountdown-- <= 0) {
                toastCountdown = 2;   // pop-ups queue up, so only show one every six seconds
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showOverlay() {
        if (!Settings.canDrawOverlays(this)) return;
        try {
            TextView t = new TextView(this);
            t.setText("Subtitle Test: listening…");
            t.setTextSize(22);
            t.setTextColor(Color.WHITE);
            t.setPadding(30, 14, 30, 14);
            t.setBackgroundColor(Color.argb(220, 60, 60, 60));
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = 40;
            getSystemService(WindowManager.class).addView(t, lp);
            overlay = t;
        } catch (Exception e) {
            overlay = null;
        }
    }

    private void fail(String why) {
        getSharedPreferences("probe", MODE_PRIVATE).edit().putString("error", why).apply();
        ui.post(() -> Toast.makeText(this, "Subtitle Test: " + why, Toast.LENGTH_LONG).show());
        running = false;
        ui.post(this::stopSelf);
    }

    @Override
    public void onDestroy() {
        running = false;
        if (overlay != null) {
            try {
                getSystemService(WindowManager.class).removeView(overlay);
            } catch (Exception ignored) {
            }
            overlay = null;
        }
        // Let the reader thread leave read() before the recorder goes away.
        final AudioRecord r = record;
        final MediaProjection p = projection;
        record = null;
        projection = null;
        new Thread(() -> {
            try {
                Thread.sleep(300);
                if (r != null) {
                    r.stop();
                    r.release();
                }
                if (p != null) p.stop();
            } catch (Exception ignored) {
            }
        }).start();
        super.onDestroy();
    }
}
