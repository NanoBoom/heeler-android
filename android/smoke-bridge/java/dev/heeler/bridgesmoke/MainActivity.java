package dev.heeler.bridgesmoke;

import android.app.Activity;
import android.os.Bundle;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import dev.heeler.android.core.HeelerCore;
import dev.heeler.android.core.HeelerListener;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Drives libheelerandroid.so through BRIDGE.md on a device: adds the test host
 * (localhost:2222 through adb reverse), opens its shell and types into it, and
 * sends a message with non-BMP characters to the stand-in Claude Code. Reports
 * to logcat under BridgeSmoke; android/scripts/smoke-bridge.sh reads it.
 */
public final class MainActivity extends Activity implements HeelerListener {
    private static final String TAG = "BridgeSmoke";
    private static final String MESSAGE = "héllo 🌏 from the phone";

    private int nextId = 1;
    private String hostId;
    private boolean chatRequested;
    private boolean terminalRequested;
    private boolean typed;
    private boolean sent;
    private int terminal = -1;
    private int chat = -1;
    private boolean sendRequested;
    private final StringBuilder printed = new StringBuilder();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            JSONObject config = new JSONObject()
                    .put("protocol", 1)
                    .put("filesDir", getFilesDir().getPath())
                    .put("cacheDir", getCacheDir().getPath())
                    .put("secretKey", Base64.encodeToString(key, Base64.NO_WRAP));
            Log.i(TAG, "start returned " + HeelerCore.start(config.toString(), this));
        } catch (JSONException e) {
            Log.i(TAG, "FAIL " + e);
        }
    }

    private void send(String command, JSONObject arguments) throws JSONException {
        arguments.put("cmd", command).put("id", nextId++);
        HeelerCore.send(arguments.toString());
    }

    @Override
    public void onEvent(String json) {
        if (Looper.myLooper() != Looper.getMainLooper()) Log.i(TAG, "FAIL an event arrived off the main thread");
        Log.i(TAG, "event " + (json.length() > 160 ? json.substring(0, 160) : json));
        try {
            handle(new JSONObject(json));
        } catch (JSONException e) {
            Log.i(TAG, "FAIL " + e + " in " + json);
        }
    }

    private void handle(JSONObject event) throws JSONException {
        switch (event.getString("type")) {
            case "ready":
                Log.i(TAG, "ready, protocol " + event.getInt("protocol") + ", key " + event.getString("devicePublicKey").substring(0, 11));
                send("onboarding.start", new JSONObject().put("address", "localhost").put("port", 2222)
                        .put("username", "heeler").put("auth", "password").put("password", "heeler-pass"));
                break;
            case "fatal":
                Log.i(TAG, "FAIL fatal " + event);
                break;
            case "onboarding":
                String step = event.getString("step");
                if (step.equals("trust")) {
                    Log.i(TAG, "trust " + event.getJSONObject("fingerprint").getString("display"));
                    send("onboarding.trust", new JSONObject().put("accept", true));
                } else if (step.equals("servers")) {
                    send("onboarding.finish", new JSONObject());
                } else if (step.equals("failed")) {
                    Log.i(TAG, "FAIL onboarding " + event);
                } else if (step.equals("saved")) {
                    hostId = event.getString("hostId");
                    Log.i(TAG, "saved host " + hostId);
                }
                break;
            case "hosts":
                JSONArray hosts = event.getJSONArray("hosts");
                for (int i = 0; i < hosts.length(); i++) {
                    Log.i(TAG, "host status " + hosts.getJSONObject(i).getJSONObject("status").getString("state"));
                }
                break;
            case "console":
                console(event);
                break;
            case "reply":
                if (!event.getBoolean("ok")) {
                    Log.i(TAG, "FAIL reply " + event);
                    break;
                }
                JSONObject result = event.getJSONObject("result");
                if (result.has("chat")) {
                    chat = result.getInt("chat");
                } else if (result.has("terminal")) {
                    terminal = result.getInt("terminal");
                }
                break;
            case "terminal":
                if (event.getInt("terminal") == terminal && event.getString("status").equals("live") && !typed) {
                    typed = true;
                    HeelerCore.terminalInput(terminal, "echo smoke-$((6*7))\r".getBytes(StandardCharsets.UTF_8));
                }
                break;
            case "chat":
                if (event.getInt("chat") == chat && event.getString("phase").equals("following") && !sendRequested) {
                    sendRequested = true;
                    Log.i(TAG, "chat following, " + event.getJSONArray("messages").length() + " messages");
                    send("chat.send", new JSONObject().put("chat", chat).put("text", MESSAGE));
                }
                JSONArray messages = event.getJSONArray("messages");
                for (int i = 0; i < messages.length(); i++) {
                    JSONObject message = messages.getJSONObject(i);
                    if (!sent && message.getString("role").equals("assistant") && message.getString("text").contains(MESSAGE)) {
                        sent = true;
                        Log.i(TAG, "PASS chat: " + message.getString("text"));
                    }
                }
                break;
            default:
                break;
        }
    }

    private void console(JSONObject event) throws JSONException {
        if (hostId == null) return;
        JSONArray hosts = event.getJSONArray("hosts");
        for (int i = 0; i < hosts.length(); i++) {
            JSONObject host = hosts.getJSONObject(i);
            JSONArray agents = host.getJSONArray("agents");
            for (int j = 0; j < agents.length() && !chatRequested; j++) {
                JSONObject agent = agents.getJSONObject(j);
                if (agent.getBoolean("chat")) {
                    chatRequested = true;
                    Log.i(TAG, "agent " + agent.getString("kind") + " " + agent.getString("status"));
                    send("chat.open", new JSONObject().put("hostId", hostId).put("paneId", agent.getString("paneId")));
                }
            }
            JSONArray terminals = host.getJSONArray("terminals");
            if (terminals.length() > 0 && !terminalRequested) {
                terminalRequested = true;
                send("terminal.open", new JSONObject().put("hostId", hostId)
                        .put("paneId", terminals.getJSONObject(0).getString("paneId")).put("columns", 80).put("rows", 24));
            }
        }
    }

    @Override
    public void onTerminalOutput(int number, byte[] bytes) {
        if (Looper.myLooper() != Looper.getMainLooper()) Log.i(TAG, "FAIL output arrived off the main thread");
        printed.append(new String(bytes, StandardCharsets.UTF_8));
        if (printed.indexOf("smoke-42") >= 0) {
            Log.i(TAG, "PASS terminal: smoke-42");
            printed.setLength(0);
        }
    }
}
