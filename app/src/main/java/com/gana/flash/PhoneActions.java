package com.gana.flash;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.telecom.TelecomManager;
import android.telephony.PhoneNumberUtils;
import android.telephony.SmsManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The things Flash can actually do on the phone: call, text, delete call history. */
public class PhoneActions {

    private final Context ctx;
    private final FlashService flash;

    public PhoneActions(Context ctx, FlashService flash) {
        this.ctx = ctx;
        this.flash = flash;
    }

    // ---------- Call ----------

    public void call(String who) {
        if (!has(Manifest.permission.CALL_PHONE, "make calls")) return;
        Contact c = resolve(who);
        if (c == null) return;
        final String number = c.numbers.get(0);
        flash.say("Calling " + c.name, () -> {
            try {
                TelecomManager tm = ctx.getSystemService(TelecomManager.class);
                tm.placeCall(Uri.fromParts("tel", number, null), new Bundle());
            } catch (Exception e) {
                flash.say("Sorry, I couldn't place the call.", null);
            }
        });
    }

    // ---------- Message (SMS) ----------

    public void sendMessage(String who, String text) {
        if (!has(Manifest.permission.SEND_SMS, "send messages")) return;
        final Contact c = resolve(who);
        if (c == null) return;
        flash.askConfirm("Send to " + c.name + ": " + text + ". Yes or no?", () -> {
            try {
                SmsManager sms = Build.VERSION.SDK_INT >= 31
                        ? ctx.getSystemService(SmsManager.class)
                        : SmsManager.getDefault();
                ArrayList<String> parts = sms.divideMessage(text);
                sms.sendMultipartTextMessage(c.numbers.get(0), null, parts, null, null);
                flash.say("Message sent to " + c.name + ".", null);
            } catch (Exception e) {
                flash.say("Sorry, the message failed to send.", null);
            }
        });
    }

    // ---------- Delete call history ----------

    public void deleteCallHistory(String who) {
        if (!has(Manifest.permission.READ_CALL_LOG, "read call history")) return;
        if (!has(Manifest.permission.WRITE_CALL_LOG, "delete call history")) return;
        final Contact c = resolve(who);
        if (c == null) return;

        final List<String> ids = new ArrayList<>();
        ContentResolver cr = ctx.getContentResolver();
        try (Cursor cur = cr.query(CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls._ID, CallLog.Calls.NUMBER}, null, null, null)) {
            if (cur != null) {
                while (cur.moveToNext()) {
                    String num = cur.getString(1);
                    if (num == null) continue;
                    for (String n : c.numbers) {
                        if (PhoneNumberUtils.compare(num, n)) {
                            ids.add(cur.getString(0));
                            break;
                        }
                    }
                }
            }
        } catch (Exception e) {
            flash.say("Sorry, I couldn't read the call history.", null);
            return;
        }

        if (ids.isEmpty()) {
            flash.say("There are no calls with " + c.name + ".", null);
            return;
        }
        int n = ids.size();
        flash.askConfirm("Delete " + n + (n == 1 ? " call" : " calls") + " with " + c.name + "? Yes or no?", () -> {
            try {
                int deleted = cr.delete(CallLog.Calls.CONTENT_URI,
                        CallLog.Calls._ID + " IN (" + String.join(",", ids) + ")", null);
                flash.say("Deleted " + deleted + " calls with " + c.name + ".", null);
            } catch (Exception e) {
                flash.say("Sorry, I couldn't delete the call history.", null);
            }
        });
    }

    // ---------- Contacts ----------

    static class Contact {
        String name;
        long id;
        List<String> numbers = new ArrayList<>();
    }

    /** Finds the best matching contact, or a raw phone number. Speaks an error if none. */
    private Contact resolve(String spoken) {
        String digits = spoken.replaceAll("[^0-9+]", "");
        if (digits.replace("+", "").length() >= 5) {
            Contact c = new Contact();
            c.name = spoken;
            c.numbers.add(digits);
            return c;
        }
        if (!has(Manifest.permission.READ_CONTACTS, "read contacts")) return null;

        String want = spoken.toLowerCase(Locale.ROOT).replaceFirst("^(my |to |the )+", "").trim();
        Contact best = null;
        double bestScore = 0;
        try (Cursor cur = ctx.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER},
                null, null, null)) {
            if (cur == null) return null;
            while (cur.moveToNext()) {
                long id = cur.getLong(0);
                String name = cur.getString(1);
                String number = cur.getString(2);
                if (name == null || number == null) continue;
                if (best != null && best.id == id) {
                    if (!best.numbers.contains(number)) best.numbers.add(number);
                    continue;
                }
                double s = score(want, name.toLowerCase(Locale.ROOT));
                if (s > bestScore) {
                    bestScore = s;
                    best = new Contact();
                    best.id = id;
                    best.name = name;
                    best.numbers.add(number);
                }
            }
        } catch (Exception e) {
            flash.say("Sorry, I couldn't read your contacts.", null);
            return null;
        }
        if (best == null || bestScore < 0.6) {
            flash.say("I couldn't find " + spoken + " in your contacts.", null);
            return null;
        }
        return best;
    }

    private static double score(String want, String name) {
        if (name.equals(want)) return 1.0;
        if (name.startsWith(want + " ")) return 0.95;
        for (String tok : name.split("\\s+")) {
            if (tok.equals(want)) return 0.9;
        }
        if (name.contains(want)) return 0.85;
        double best = similarity(want, name);
        for (String tok : name.split("\\s+")) {
            best = Math.max(best, similarity(want, tok) * 0.95);
        }
        return best;
    }

    private static double similarity(String a, String b) {
        int max = Math.max(a.length(), b.length());
        if (max == 0) return 0;
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return 1.0 - (double) prev[b.length()] / max;
    }

    private boolean has(String permission, String what) {
        if (ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return true;
        flash.say("I don't have permission to " + what + ". Open the Flash app and tap Grant permissions.", null);
        return false;
    }
}
