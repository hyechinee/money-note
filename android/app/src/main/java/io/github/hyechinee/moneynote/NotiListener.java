package io.github.hyechinee.moneynote;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** 알림 읽기: 허용 목록에 있는 앱의 알림만 원문을 남깁니다. 나머지는 앱 이름(패키지)과 시각만 ‘최근 알림 온 앱’에 기록. */
public class NotiListener extends NotificationListenerService {

    @Override
    public void onListenerConnected() {
        Sender.kick(this);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            handle(sbn);
        } catch (Exception ignored) {}
    }

    private void handle(StatusBarNotification sbn) {
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.equals(getPackageName())) return;
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        Store.noteApp(this, pkg);
        if (!Store.hasRule(this, "app", pkg)) return;

        Bundle e = n.extras;
        CharSequence title = e.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = e.getCharSequence(Notification.EXTRA_TEXT);
        CharSequence big = e.getCharSequence(Notification.EXTRA_BIG_TEXT);
        CharSequence[] lines = e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        String body = big != null && big.length() >= (text == null ? 0 : text.length()) ? big.toString() : text == null ? "" : text.toString();
        if (body.trim().isEmpty() && lines != null) {
            StringBuilder b = new StringBuilder();
            for (CharSequence l : lines) if (l != null) b.append(l).append('\n');
            body = b.toString();
        }
        String full = ((title == null ? "" : title + "\n") + body).trim();
        if (full.isEmpty() || !Store.accept(this, "app", pkg, full)) return;

        long at = sbn.getPostTime() > 0 ? sbn.getPostTime() : System.currentTimeMillis();
        if (Store.enqueue(this, "push", pkg, full, at)) {
            Sender.kick(this);
            MainActivity.ping();
        }
    }
}
