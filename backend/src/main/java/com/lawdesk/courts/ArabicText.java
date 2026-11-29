package com.lawdesk.courts;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Normalises Arabic for searching only (never for storing): alef forms to bare alef, alef maqsura to ya, ta marbuta to
 * ha, diacritics and tatweel removed, Arabic-Indic digits to ASCII, case and spacing folded. The stored wording is not
 * changed; a source typo such as "الأولي" is still found by "الأولى".
 */
public final class ArabicText {

    private static final Pattern MARKS = Pattern.compile("[\\u064B-\\u065F\\u0670\\u0640]");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private ArabicText() {
    }

    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String s = MARKS.matcher(text).replaceAll("");
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case 'أ', 'إ', 'آ', 'ٱ' -> out.append('ا');
                case 'ى' -> out.append('ي');
                case 'ة' -> out.append('ه');
                case 'ؤ' -> out.append('و');
                case 'ئ' -> out.append('ي');
                default -> {
                    if (c >= '٠' && c <= '٩') {
                        out.append((char) ('0' + (c - '٠')));
                    } else if (c >= '۰' && c <= '۹') {
                        out.append((char) ('0' + (c - '۰')));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return SPACES.matcher(out.toString().toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
    }
}
