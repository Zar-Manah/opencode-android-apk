package com.opencode.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/** OpenCode: Internal receiver for scheduled local personal-assistant reminders & interactive actions. */
public class ReminderReceiver extends BroadcastReceiver {

    private static final String TAG = "OpenCodeReminder";
    static final String ACTION_FIRE = "com.opencode.android.REMINDER_FIRE";
    static final String ACTION_DONE = "com.opencode.android.REMINDER_DONE";
    static final String ACTION_SNOOZE = "com.opencode.android.REMINDER_SNOOZE";
    static final String EXTRA_ID = "rem_id";
    static final String EXTRA_TITLE = "rem_title";
    static final String EXTRA_NOTE = "rem_note";
    static final String EXTRA_NOTIF_ID = "rem_notif_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        String id = intent.getStringExtra(EXTRA_ID);
        String title = intent.getStringExtra(EXTRA_TITLE);
        String note = intent.getStringExtra(EXTRA_NOTE);
        int notifId = intent.getIntExtra(EXTRA_NOTIF_ID, id != null ? Math.abs(id.hashCode()) : 9100);

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);

        if (ACTION_DONE.equals(action)) {
            if (nm != null) nm.cancel(notifId);
            if (id != null && !id.isEmpty()) {
                DeviceBridgeService.markReminderDone(context, id);
            }
            return;
        }

        if (ACTION_SNOOZE.equals(action)) {
            if (nm != null) nm.cancel(notifId);
            if (id != null && !id.isEmpty()) {
                DeviceBridgeService.snoozeReminder(context, id, 600);
            }
            return;
        }

        // ACTION_FIRE
        try {
            if (id != null && !id.isEmpty()) {
                DeviceBridgeService.markReminderDelivered(context, id);
            }
            postReminderNotification(context, nm, notifId, id, title, note);
        } catch (Exception e) {
            Log.e(TAG, "Failed to fire reminder", e);
        }
    }

    private static void postReminderNotification(
            Context ctx, NotificationManager nm, int notifId, String id, String title, String note) {
        if (nm == null) return;
        String ch = "reminders";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel chan = new NotificationChannel(
                ch, ctx.getString(R.string.rem_channel_name), NotificationManager.IMPORTANCE_HIGH);
            chan.enableVibration(true);
            nm.createNotificationChannel(chan);
        }

        int pFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        Intent openIntent = new Intent(ctx, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (title != null) openIntent.putExtra("reminder_title", title);
        PendingIntent openPi = PendingIntent.getActivity(ctx, notifId & 0x7FFF, openIntent, pFlags);

        String displayTitle = (title != null && !title.trim().isEmpty())
            ? title.trim() : ctx.getString(R.string.rem_default_title);
        String displayBody = (note != null && !note.trim().isEmpty())
            ? note.trim() : ctx.getString(R.string.rem_default_body);

        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            ? new Notification.Builder(ctx, ch)
            : new Notification.Builder(ctx);

        b.setContentTitle(displayTitle)
            .setContentText(displayBody)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .setPriority(Notification.PRIORITY_HIGH);

        if (id != null && !id.isEmpty()) {
            Intent doneIntent = new Intent(ctx, ReminderReceiver.class)
                .setAction(ACTION_DONE)
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_NOTIF_ID, notifId);
            PendingIntent donePi = PendingIntent.getBroadcast(
                ctx, (notifId & 0x3FFF) + 10000, doneIntent, pFlags);

            Intent snoozeIntent = new Intent(ctx, ReminderReceiver.class)
                .setAction(ACTION_SNOOZE)
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_NOTIF_ID, notifId);
            PendingIntent snoozePi = PendingIntent.getBroadcast(
                ctx, (notifId & 0x3FFF) + 20000, snoozeIntent, pFlags);

            b.addAction(new Notification.Action.Builder(
                null, ctx.getString(R.string.rem_action_done), donePi).build());
            b.addAction(new Notification.Action.Builder(
                null, ctx.getString(R.string.rem_action_snooze), snoozePi).build());
        }

        nm.notify(notifId, b.build());
    }
}
