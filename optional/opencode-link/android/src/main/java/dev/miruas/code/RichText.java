package dev.miruas.code;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Display common OpenCode Markdown inline without running HTML, loading images or opening URLs. */
final class RichText {
    private static final Pattern INLINE = Pattern.compile("\\*\\*([^*\\n]+)\\*\\*|`([^`\\n]+)`");
    private static final int FLAGS = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;

    static CharSequence format(String source, int code, int tint) {
        var result = new SpannableStringBuilder();
        boolean block = false;
        int lines = 0;
        for (String value : source.split("\n", -1)) {
            if (value.trim().startsWith("```")) { block = !block; continue; }
            if (lines++ > 0) result.append('\n');
            int begin = result.length();
            if (block) {
                result.append(value);
                mono(result, begin, code, tint);
                continue;
            }
            int level = 0;
            while (level < value.length() && level < 6 && value.charAt(level) == '#') level++;
            boolean heading = level > 0 && value.length() > level && value.charAt(level) == ' ';
            if (heading) value = value.substring(level+1);
            if (value.startsWith("- ") || value.startsWith("* ")) value = "•  " + value.substring(2);
            Matcher tokens = INLINE.matcher(value);
            int previous = 0;
            while (tokens.find()) {
                result.append(value, previous, tokens.start());
                int start = result.length();
                if (tokens.group(1) != null) {
                    result.append(tokens.group(1));
                    result.setSpan(new StyleSpan(Typeface.BOLD), start, result.length(), FLAGS);
                } else {
                    result.append(tokens.group(2));
                    mono(result, start, code, tint);
                }
                previous = tokens.end();
            }
            result.append(value, previous, value.length());
            if (heading && result.length() > begin) {
                result.setSpan(new StyleSpan(Typeface.BOLD), begin, result.length(), FLAGS);
                result.setSpan(new RelativeSizeSpan(level == 1 ? 1.18f : 1.09f), begin, result.length(), FLAGS);
            }
        }
        return result;
    }

    private static void mono(SpannableStringBuilder text, int from, int code, int tint) {
        int to = text.length();
        if (to <= from) return;
        text.setSpan(new TypefaceSpan("monospace"), from, to, FLAGS);
        text.setSpan(new RelativeSizeSpan(.91f), from, to, FLAGS);
        text.setSpan(new BackgroundColorSpan(code), from, to, FLAGS);
        text.setSpan(new ForegroundColorSpan(tint), from, to, FLAGS);
    }
}
