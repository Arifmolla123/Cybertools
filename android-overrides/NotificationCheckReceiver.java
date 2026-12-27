package com.arif.cybertools;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * Background notification check (app closed / in background).
 *
 * An inexact repeating alarm wakes this receiver about every 15 minutes.
 * It reads the public Firebase "notifications" node and
 * "settings/appUpdate" over REST, compares with the last-seen timestamp
 * kept in SharedPreferences, and posts a system notification for anything
 * new. This is periodic checking, not instant push: a new tool or
 * announcement can take up to ~15 minutes (sometimes longer on phones
 * with aggressive battery saving) to appear outside the app.
 */
public class NotificationCheckReceiver extends BroadcastReceiver {

    static final String PREFS = "ct_native_notif";
    private static final String CHANNEL_ID = "cyber_tools";
    private static final String DB_URL =
        "https://admin-panel-1946a-default-rtdb.firebaseio.com/";
    private static final long INTERVAL_MS = 15L * 60L * 1000L;
    private static final long DAY_MS = 86400000L;

    /** (Re)arm the periodic check. Safe to call on every app start. */
    public static void schedule(Context context) {
        try {
            AlarmManager am = (AlarmManager)
                context.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(context, NotificationCheckReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending = PendingIntent.getBroadcast(
                context, 7101, intent, flags);
            // First check ~1 minute after start/boot, then about every
            // 15 minutes. Inexact = no special exact-alarm permission.
            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 60L * 1000L,
                INTERVAL_MS, pending);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onReceive(final Context context, Intent intent) {
        final PendingResult result = goAsync();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    check(context.getApplicationContext());
                } catch (Exception ignored) {
                } finally {
                    try { result.finish(); } catch (Exception ignored) {}
                }
            }
        }).start();
    }

    private static class Item {
        String id, title, message, type, target;
        long createdAt;
    }

    private void check(Context context) {
        SharedPreferences prefs =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean generalOn = prefs.getBoolean("general_enabled", true);
        boolean chatOn = prefs.getBoolean("chat_enabled", true);
        boolean vipActive = prefs.getBoolean("vip_active", false);
        long lastSeen = prefs.getLong("last_seen_ts", 0L);

        // ---- new tool / announcement / offer notifications ----
        String body = httpGet(DB_URL +
            "notifications.json?orderBy=%22createdAt%22&limitToLast=20");
        if (body != null && !"null".equals(body.trim())) {
            try {
                JSONObject root = new JSONObject(body);
                List<Item> items = new ArrayList<>();
                long maxTs = lastSeen;
                Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject o = root.optJSONObject(key);
                    if (o == null) continue;
                    Item it = new Item();
                    it.id = key;
                    it.title = o.optString("title", "");
                    it.message = o.optString("message", "");
                    it.type = o.optString("type", "announcement");
                    it.target = o.optString("target", "all");
                    it.createdAt = o.optLong("createdAt", 0L);
                    if (it.title.isEmpty() || it.createdAt <= 0) continue;
                    items.add(it);
                    if (it.createdAt > maxTs) maxTs = it.createdAt;
                }
                Collections.sort(items, new Comparator<Item>() {
                    @Override public int compare(Item a, Item b) {
                        return Long.compare(a.createdAt, b.createdAt);
                    }
                });
                if (lastSeen == 0L) {
                    // First run ever: baseline only, never flood old news.
                    prefs.edit().putLong("last_seen_ts", maxTs).apply();
                } else {
                    List<Item> fresh = new ArrayList<>();
                    long cutoff = System.currentTimeMillis() - DAY_MS;
                    for (Item it : items) {
                        if (it.createdAt <= lastSeen) continue;
                        if (it.createdAt < cutoff) continue;
                        if ("vip".equals(it.target) && !vipActive) continue;
                        fresh.add(it);
                    }
                    if (!fresh.isEmpty()) {
                        // Chat is governed only by the chat switch and is
                        // a phone notification only; admin/tool/update
                        // items are governed by the general switch.
                        List<Item> visible = new ArrayList<>();
                        for (Item it : fresh) {
                            if ("chat".equals(it.type)) {
                                if (chatOn) visible.add(it);
                            } else if (generalOn) {
                                visible.add(it);
                            }
                        }
                        if (visible.size() <= 3) {
                            for (Item it : visible) {
                                show(context, it.title, it.message, it.type,
                                    (int) (it.createdAt % 100000) + 5000);
                            }
                        } else if (!visible.isEmpty()) {
                            Item newest = visible.get(visible.size() - 1);
                            show(context, "Cyber Tools",
                                visible.size() + " new updates. Latest: " + newest.title,
                                newest.type, 5999);
                        }
                    }
                    // Advance baseline even when notifications are OFF, so
                    // turning them back on later does not flood old news.
                    if (maxTs > lastSeen) {
                        prefs.edit().putLong("last_seen_ts", maxTs).apply();
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // ---- app update available ----
        if (!generalOn) return;
        String updBody = httpGet(DB_URL + "settings/appUpdate.json");
        if (updBody == null || "null".equals(updBody.trim())) return;
        try {
            JSONObject upd = new JSONObject(updBody);
            int latestCode = upd.optInt("latestCode", 0);
            int myCode = prefs.getInt("app_version_code", 100);
            int notifiedCode = prefs.getInt("update_notified_code", 0);
            if (latestCode > myCode && latestCode != notifiedCode) {
                String version = upd.optString("latestVersion", "");
                String msg = upd.optString("message", "");
                if (msg.isEmpty()) {
                    msg = "A new version" + (version.isEmpty() ? "" : " " + version) +
                        " is ready. Open Cyber Tools to update.";
                }
                show(context, "Update Available", msg, "update", 6001);
                prefs.edit().putInt("update_notified_code", latestCode).apply();
            }
        } catch (Exception ignored) {
        }
    }

    private String httpGet(String urlText) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlText);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() != 200) return null;
            BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void show(Context context, String title, String message,
                      String type, int id) {
        try {
            NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Cyber Tools", NotificationManager.IMPORTANCE_HIGH);
                channel.setDescription("New tools, VIP and app updates");
                channel.enableVibration(true);
                channel.setShowBadge(true);
                nm.createNotificationChannel(channel);
            }
            Intent intent = new Intent(context, MainActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if ("chat".equals(type)) {
                intent.putExtra("ct_open_page", "chat.html");
                intent.setData(Uri.parse("cybertools://chat"));
            }
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                piFlags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending = PendingIntent.getActivity(
                context, id, intent, piFlags);
            boolean gold = "vip".equals(type) || "offer".equals(type);
            int icon = context.getApplicationInfo().icon;
            if (icon == 0) icon = android.R.drawable.ic_dialog_info;
            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder = new Notification.Builder(context, CHANNEL_ID);
            } else {
                builder = new Notification.Builder(context);
            }
            builder.setSmallIcon(icon)
                .setContentTitle(title == null || title.isEmpty() ? "Cyber Tools" : title)
                .setContentText(message == null ? "" : message)
                .setStyle(new Notification.BigTextStyle()
                    .bigText(message == null ? "" : message))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .setColor(Color.parseColor(gold ? "#FFD700" : "#00FF41"));
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                builder.setPriority(Notification.PRIORITY_HIGH)
                    .setDefaults(Notification.DEFAULT_ALL);
            }
            nm.notify(id, builder.build());
        } catch (Exception ignored) {
        }
    }
}
