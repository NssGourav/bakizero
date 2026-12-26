package dev.bakizero.alerttester;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() { render(); handler.postDelayed(this, 1000); }
    };
    private TextView status;
    private TextView log;
    private Button access;
    private Button paid;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad, pad, pad);
        status = text(18);
        access = button("Turn on notification access", this::openAccess);
        paid = button("My friend just paid", () -> { LogStore.event(this, "friend paid"); render(); });
        log = text(15);
        log.setPadding(0, pad, 0, pad);
        log.setTextIsSelectable(true);
        column.addView(status);
        column.addView(access);
        column.addView(paid);
        column.addView(log);
        column.addView(button("Clear results", () -> { LogStore.clear(this); render(); }));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        setContentView(scroll);
    }

    @Override protected void onResume() { super.onResume(); tick.run(); }
    @Override protected void onPause() { handler.removeCallbacks(tick); super.onPause(); }

    private ComponentName listener() { return new ComponentName(this, AlertListener.class); }

    private void openAccess() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener().flattenToString()));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        }
    }

    private void render() {
        boolean allowed = getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(listener());
        status.setText(!allowed ? "Notification access is off."
                : AlertListener.connected ? "Listening for PhonePe and bank messages."
                : "Access is on. Waiting for Android to connect.");
        access.setText(allowed ? "Notification access settings" : "Turn on notification access");
        paid.setEnabled(allowed);

        SimpleDateFormat time = new SimpleDateFormat("h:mm:ss a", Locale.ENGLISH);
        StringBuilder out = new StringBuilder();
        List<JSONObject> rows = LogStore.all(this);
        for (int i = rows.size() - 1; i >= 0; i--) {
            JSONObject row = rows.get(i);
            out.append(time.format(new Date(row.optLong("at")))).append("  ");
            switch (row.optString("type")) {
                case "event":
                    out.append(row.optString("name"));
                    break;
                case "skipped":
                    out.append("Ignored: ").append(row.optString("reason"));
                    break;
                default:
                    out.append(label(row.optString("source"))).append(", ")
                            .append(direction(row.optString("direction"))).append(", ")
                            .append(amount(row)).append("\n").append(row.optString("text"));
            }
            out.append("\n\n");
        }
        String next = out.length() == 0 ? "No alerts yet." : out.toString().trim();
        if (!next.contentEquals(log.getText())) log.setText(next);
    }

    private static String label(String source) {
        return source.equals("PHONEPE") ? "PhonePe" : source.equals("TEST") ? "Test alert" : "Bank message";
    }

    private static String direction(String d) {
        return d.equals("CREDIT") ? "money in" : d.equals("DEBIT") ? "money out" : "direction unclear";
    }

    private static String amount(JSONObject row) {
        if (row.isNull("amountPaise")) return "no amount";
        long p = row.optLong("amountPaise");
        return p % 100 == 0 ? "₹" + p / 100 : String.format(Locale.ENGLISH, "₹%d.%02d", p / 100, p % 100);
    }

    private TextView text(int sp) {
        TextView v = new TextView(this);
        v.setTextSize(sp);
        return v;
    }

    private Button button(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        return b;
    }
}
