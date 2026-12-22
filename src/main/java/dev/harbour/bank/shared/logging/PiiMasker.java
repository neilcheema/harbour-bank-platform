package dev.harbour.bank.shared.logging;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hides personal data in log text. Logs are copied to many places (files, search tools, support
 * tickets) that are not protected like the database, so personal data must not get into them.
 *
 * <p>Masking is a safety net, not a licence to log personal data: the first rule is not to put it in
 * a log message at all. The net catches what slips through (a validation message echoing an email, a
 * library logging a request).
 *
 * <ul>
 *   <li>email addresses: {@code alice@example.com} becomes {@code a***@example.com}
 *   <li>account numbers: {@code HB-1000000042} becomes {@code HB-******0042} (last four kept so support can
 *       still tell two accounts apart)
 *   <li>JWTs (bearer tokens): replaced entirely with {@code [JWT]}, since a leaked token is a leaked login
 * </ul>
 */
public final class PiiMasker {

    private static final Pattern JWT =
            Pattern.compile("eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]*");
    private static final Pattern EMAIL =
            Pattern.compile("([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})");
    private static final Pattern ACCOUNT_NUMBER = Pattern.compile("\\bHB-(\\d{6})(\\d{4})\\b");

    private PiiMasker() {}

    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = JWT.matcher(text).replaceAll("[JWT]");
        result = EMAIL.matcher(result).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + "***@" + m.group(2)));
        result = ACCOUNT_NUMBER.matcher(result).replaceAll(m -> "HB-******" + m.group(2));
        return result;
    }
}
