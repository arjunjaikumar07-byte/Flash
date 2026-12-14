package com.gana.flash;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Every voice command Flash understands lives here.
 * To add a new command: add a pattern below and a branch in run().
 */
public class Commands {

    /** Words that wake Flash up (speech recognisers often mishear "flash"). */
    public static final Pattern WAKE = Pattern.compile("\\b(flash|flesh|plash|flask)\\b");

    public static final String[] YES = {"yes", "yeah", "yep", "yup", "ok", "okay", "sure", "confirm", "do it", "go ahead", "haan", "ha", "aama", "aamam", "seri", "sari"};
    public static final String[] NO = {"no", "nope", "cancel", "stop", "don't", "dont", "venda", "illa", "nahi", "wait"};

    private static final Pattern STOP = Pattern.compile("^(stop|stop listening|go to sleep|sleep|shut down|turn off|bye)( flash)?$");
    private static final Pattern DELETE_HISTORY_1 = Pattern.compile("^(?:delete|clear|remove|erase) (?:all )?(?:the )?(?:call history|call log|call logs|call records|calls|call) (?:of |for |from |with |to )?(.+)$");
    private static final Pattern DELETE_HISTORY_2 = Pattern.compile("^(?:delete|clear|remove|erase) (.+?)(?:'s| s)? call (?:history|log|logs|records)$");
    private static final Pattern MESSAGE_WITH_TEXT = Pattern.compile("^(?:send )?(?:a )?(?:message|text|sms|msg|whatsapp) (?:to )?(.+?) (?:saying|that|say|says) (.+)$");
    private static final Pattern MESSAGE_NAME_ONLY = Pattern.compile("^(?:send )?(?:a )?(?:message|text|sms|msg) (?:to )?(.+)$");
    private static final Pattern CALL = Pattern.compile("^(?:call|dial|phone|ring)(?: up)? (?:to )?(.+?)(?: now| please)?$");

    private final FlashService flash;
    private final PhoneActions phone;

    public Commands(FlashService flash) {
        this.flash = flash;
        this.phone = new PhoneActions(flash, flash);
    }

    public static String clean(String raw) {
        String t = raw.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}' ]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return t.replaceFirst("^((please|hey|ok|okay|flash) )+", "");
    }

    public void run(String raw) {
        String t = clean(raw);
        Matcher m;

        if (STOP.matcher(t).matches()) {
            flash.say("Okay, Flash is going to sleep.", flash::stopSelf);
            return;
        }
        if ((m = DELETE_HISTORY_2.matcher(t)).matches() || (m = DELETE_HISTORY_1.matcher(t)).matches()) {
            phone.deleteCallHistory(m.group(1));
            return;
        }
        if ((m = MESSAGE_WITH_TEXT.matcher(t)).matches()) {
            phone.sendMessage(m.group(1), m.group(2));
            return;
        }
        if ((m = MESSAGE_NAME_ONLY.matcher(t)).matches()) {
            final String who = m.group(1);
            flash.askForText("What should I say to " + who + "?", text -> phone.sendMessage(who, text));
            return;
        }
        if ((m = CALL.matcher(t)).matches()) {
            phone.call(m.group(1));
            return;
        }
        flash.say("Sorry, I didn't get that. Say call, message, or delete call history.", null);
    }

    public static boolean matchesAny(String text, String[] words) {
        String t = " " + clean(text) + " ";
        for (String w : words) {
            if (t.contains(" " + w + " ")) return true;
        }
        return false;
    }
}
