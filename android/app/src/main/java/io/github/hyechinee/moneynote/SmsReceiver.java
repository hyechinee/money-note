package io.github.hyechinee.moneynote;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import java.util.LinkedHashMap;
import java.util.Map;

/** 문자 받기: 허용 목록의 발신번호(+ 포함 단어)에 맞는 문자만 원문을 남깁니다. */
public class SmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;
        SmsMessage[] msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (msgs == null) return;
        Map<String, StringBuilder> body = new LinkedHashMap<>();
        Map<String, Long> when = new LinkedHashMap<>();
        for (SmsMessage m : msgs) {
            if (m == null) continue;
            String from = m.getDisplayOriginatingAddress();
            if (from == null) continue;
            StringBuilder b = body.get(from);
            if (b == null) { b = new StringBuilder(); body.put(from, b); when.put(from, m.getTimestampMillis()); }
            b.append(m.getDisplayMessageBody());
        }
        boolean any = false;
        for (Map.Entry<String, StringBuilder> e : body.entrySet()) {
            String from = Store.norm("sms", e.getKey()), text = e.getValue().toString().trim();
            if (from.isEmpty() || text.isEmpty() || !Store.accept(c, "sms", from, text)) continue;
            Long at = when.get(e.getKey());
            any |= Store.enqueue(c, "sms", from, text, at == null || at <= 0 ? System.currentTimeMillis() : at);
        }
        if (any) {
            Sender.kick(c);
            MainActivity.ping();
        }
    }
}
