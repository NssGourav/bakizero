package dev.bakizero.alerttester;

import android.app.KeyguardManager;
import android.app.Notification;
import android.content.ComponentName;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.Telephony;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import org.json.JSONException;
import org.json.JSONObject;

public final class AlertListener extends NotificationListenerService {
    static final String PHONEPE = "com.phonepe.app";
    /** Lets us fire a pretend alert from the computer to prove the listener works. */
    static final String SHELL = "com.android.shell";
    static volatile boolean connected;

    @Override public void onListenerConnected() {
        connected = true;
        LogStore.event(this, "listening started");
        StatusBarNotification[] waiting = getActiveNotifications();
        if (waiting == null) return;
        for (StatusBarNotification sbn : waiting) handle(sbn, true);
    }

    @Override public void onListenerDisconnected() {
        connected = false;
        LogStore.event(this, "listening stopped");
        requestRebind(new ComponentName(this, AlertListener.class));
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) { handle(sbn, false); }

    private void handle(StatusBarNotification sbn, boolean alreadyInPanel) {
        AlertParser.Source source = sourceOf(sbn.getPackageName());
        if (source == null) return;
        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) return;

        String id = Integer.toHexString(sbn.getKey().hashCode()) + "@" + sbn.getPostTime();
        if (LogStore.seen(this, id)) return;

        Bundle extras = n.extras;
        String title = string(extras, Notification.EXTRA_TITLE);
        AlertParser.Result r = AlertParser.parse(source, title, bodyOf(extras));
        try {
            JSONObject row = new JSONObject()
                    .put("type", r.kept() ? "alert" : "skipped")
                    .put("id", id)
                    .put("source", source.name())
                    .put("postedAt", sbn.getPostTime())
                    .put("at", System.currentTimeMillis())
                    .put("alreadyInPanel", alreadyInPanel)
                    .put("locked", getSystemService(KeyguardManager.class).isKeyguardLocked());
            if (r.kept()) {
                row.put("direction", r.direction.name())
                        .put("amountPaise", r.amountPaise == null ? JSONObject.NULL : r.amountPaise)
                        .put("referenceEnd", r.referenceEnd == null ? JSONObject.NULL : r.referenceEnd)
                        .put("text", r.maskedText);
            } else {
                // Skipped alerts keep only the reason: no sender and no words.
                row.put("reason", r.skipReason);
            }
            LogStore.add(this, row);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private AlertParser.Source sourceOf(String pkg) {
        if (PHONEPE.equals(pkg)) return AlertParser.Source.PHONEPE;
        if (SHELL.equals(pkg)) return AlertParser.Source.TEST;
        if (pkg.equals(Telephony.Sms.getDefaultSmsPackage(this))) return AlertParser.Source.BANK_MESSAGE;
        return null;
    }

    private static String bodyOf(Bundle extras) {
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages != null && messages.length > 0 && messages[messages.length - 1] instanceof Bundle) {
            CharSequence latest = ((Bundle) messages[messages.length - 1]).getCharSequence("text");
            if (latest != null) return latest.toString();
        }
        String big = string(extras, Notification.EXTRA_BIG_TEXT);
        return big.isEmpty() ? string(extras, Notification.EXTRA_TEXT) : big;
    }

    private static String string(Bundle extras, String key) {
        CharSequence value = extras.getCharSequence(key);
        return value == null ? "" : value.toString();
    }
}
