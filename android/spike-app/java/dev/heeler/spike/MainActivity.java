package dev.heeler.spike;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

/** Throwaway: calls Heeler's Swift SSH layer through JNI and shows the result. */
public class MainActivity extends Activity {
    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("heelerjni");
    }

    private static native int attachMainQueue();

    private static native String runSmoke(String host, int port, String user, String password, String socket, String httpURL);

    private String extra(String name, String fallback) {
        String value = getIntent().getStringExtra(name);
        return value != null ? value : fallback;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView view = new TextView(this);
        view.setTextSize(16);
        view.setPadding(40, 120, 40, 40);
        view.setText("Heeler SSH via Swift + JNI\nrunning…");
        setContentView(view);
        // Without this, @MainActor work never runs; "looper" = "off" shows that.
        if (!"off".equals(extra("looper", "on"))) {
            Log.i("HeelerSpike", "attachMainQueue: " + attachMainQueue());
        }
        String host = extra("host", "localhost");
        int port = Integer.parseInt(extra("port", "2222"));
        String user = extra("user", "heeler");
        String password = extra("password", "smoke-pass");
        String socket = extra("socket", "/tmp/herdr-mock.sock");
        String httpURL = extra("http", "http://127.0.0.1:8088/heeler-http-check.txt");
        new Thread(() -> {
            String report;
            try {
                report = runSmoke(host, port, user, password, socket, httpURL);
            } catch (Throwable error) {
                report = "FAIL: " + error;
            }
            Log.i("HeelerSpike", report);
            String text = report;
            runOnUiThread(() -> view.setText("Heeler SSH via Swift + JNI\n\n" + text));
        }).start();
    }
}
