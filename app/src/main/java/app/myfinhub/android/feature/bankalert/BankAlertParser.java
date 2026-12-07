package app.myfinhub.android.feature.bankalert;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local, advisory parser for user-selected bank alert text. A bank name or masked
 * number is not proof of authenticity, and this parser never reads SMS/inbox data.
 * It intentionally rejects ambiguous, non-EUR and authorization/security messages.
 */
public final class BankAlertParser {
    private BankAlertParser() {}

    public enum Kind { PURCHASE, WITHDRAWAL, CREDIT_PURCHASE, INCOMING_TRANSFER }

    public static final class Alert {
        public final Kind kind;
        public final long cents;
        public final LocalDate date;
        public final LocalTime time;
        public final String lastFour;
        public final String merchant;
        public final String country;
        public final String accountHint;

        Alert(Kind kind, long cents, LocalDate date, LocalTime time,
                      String lastFour, String merchant, String country, String accountHint) {
            this.kind = kind;
            this.cents = cents;
            this.date = date;
            this.time = time;
            this.lastFour = lastFour;
            this.merchant = merchant;
            this.country = country;
            this.accountHint = accountHint;
        }
    }

    private static final String AMOUNT = "(?:[0-9]{1,3}(?:[. ][0-9]{3})+,[0-9]{2}|[0-9]{1,3}(?:,[0-9]{3})+\\.[0-9]{2}|[0-9]{1,6}[,.][0-9]{2})";
    private static final String EURO = "(?:EUR|ΕΥΡΩ|€)";
    private static final Pattern EURO_MARKER = Pattern.compile("(?<!\\p{L})" + EURO + "(?!\\p{L})");
    private static final Pattern MONEY = Pattern.compile("(?<![\\p{L}\\p{N}.,+\\p{Pd}−])(?:" + EURO + "\\s*(" + AMOUNT + ")|(" + AMOUNT + ")\\s*" + EURO + ")(?![\\p{N}.,\\p{L}+\\p{Pd}−])");
    private static final Pattern DATE = Pattern.compile("(?<![0-9])(?:(20[0-9]{2})-([0-9]{2})-([0-9]{2})|([0-9]{1,2})[/-]([0-9]{1,2})[/-](20[0-9]{2}|[0-9]{2}))(?![0-9])");
    private static final Pattern TIME = Pattern.compile("(?<![0-9])([0-9]{1,2}):([0-9]{2})(?![0-9:])");
    private static final Pattern CARD = Pattern.compile("(?<![0-9])(?:[*XΧ•]{2,}[ -]*)([0-9]{4})(?![0-9])");
    private static final Pattern BRAND = Pattern.compile("(?<!\\p{L})(?:PIRAEUS|WINBANK|ΠΕΙΡΑΙΩΣ)(?!\\p{L})");
    private static final Pattern PURCHASE = Pattern.compile("(?<!\\p{L})(?:ΑΓΟΡΑ|ΑΓΟΡΑΣ|PURCHASE)(?!\\p{L})");
    private static final Pattern WITHDRAWAL = Pattern.compile("(?<!\\p{L})(?:ΑΝΑΛΗΨΗ|ΑΝΑΛΗΨΗΣ|WITHDRAWAL)(?!\\p{L})");
    private static final Pattern UNSAFE = Pattern.compile("(?<!\\p{L})(?:OTP|EXTRAPIN|PIN|CVV|CVC|PASSWORD|ΚΩΔΙΚΟΣ|ΚΩΔΙΚΟΥ|ΚΩΔΙΚΟ|ΕΓΚΡΙΝΕΤΕ|ΕΓΚΡΙΣΗ|AUTHORIZED|AUTHORIZE|AUTHORIZATION|VERIFY|VERIFICATION|ΑΠΟΡΡΙΨΗ|ΑΠΟΡΡΙΦΘΗΚΕ|DECLINED|FAILED|ΑΠΟΤΥΧΙΑ|ΑΠΟΤΥΧΗΜΕΝΗ|ΑΚΥΡΩΣΗ|ΑΚΥΡΩΘΗΚΕ|REVERSED|REFUND|ΕΠΙΣΤΡΟΦΗ|ΑΝΤΙΛΟΓΙΣΜΟΣ|PENDING|ΕΚΚΡΕΜΕΙ)(?!\\p{L})|HTTPS?://|WWW\\.|(?<![0-9])(?:[0-9][ -]?){12,}(?![0-9])");
    private static final Pattern FOREIGN = Pattern.compile("(?<!\\p{L})(?:USD|GBP|CHF|JPY|CAD|AUD|BGN|PLN|TRY|RON|SEK|NOK|DKK|CZK|HUF|RSD|AED|CNY|INR|RUB)(?!\\p{L})|[$£¥₹₽₺]");
    private static final Pattern MERCHANT = Pattern.compile("(?iu)(?:^|[\\n;])\\s*(?:[ΕΈ]ΜΠΟΡΟΣ|ΚΑΤ[ΑΆ]ΣΤΗΜΑ|MERCHANT|ATM)\\s*[:=]\\s*([^\\n;]{1,90})(?=$|[\\n;])");
    private static final Pattern COUNTRY = Pattern.compile("(?iu)(?:^|[\\n;])\\s*(?:Χ[ΩΏ]ΡΑ|COUNTRY)\\s*[:=]\\s*([A-Z]{2})(?=$|[\\n; ])");

    private static final Pattern CREDIT_WORD = Pattern.compile("(?<!\\p{L})(?:CREDIT|ΠΙΣΤΩΤΙΚΗ|ΠΙΣΤΩΤΙΚΗΣ)(?!\\p{L})");
    private static final Pattern EXACT_CREDIT_CARD = Pattern.compile("ΚΑΡΤΑ:\\s*[0-9]{4,6}[*]{3,}[0-9]{4}");
    private static final String EXACT_AMOUNT = "(?:" + AMOUNT + "|[0-9]{1,6})";
    private static final Pattern CREDIT_AMOUNT = Pattern.compile("ΠΟΣΟ=\\s*(" + EXACT_AMOUNT + ")\\s+EUR");
    private static final Pattern DEBIT_AMOUNT = Pattern.compile("ΠΟΣΟ=\\s*[-−](" + EXACT_AMOUNT + ")\\s+EUR\\s*\\([ΧX][ΡP]\\)");
    private static final String INCOMING_HEADER = "ALERT-ΕΙΣΕΡΧΟΜΕΝΟ ΕΜΒΑΣΜΑ";
    public static final String INCOMING_TRANSFER_DESCRIPTION = "Εισερχόμενο έμβασμα";
    private static final Pattern INCOMING_AMOUNT = Pattern.compile("ΠΟΣΟ=\\s*(" + EXACT_AMOUNT + ")\\s+EUR\\s*\\(Π[ΙI]\\)");
    private static final Pattern BALANCE = Pattern.compile("-?[0-9]{1,9}(?:[.,][0-9]{2})?");
    private static final Pattern EXACT_DATETIME = Pattern.compile("[0-9]{1,2}/[0-9]{1,2}/(?:20[0-9]{2}|[0-9]{2})\\s+[0-9]{1,2}:[0-9]{2}");

    // Copy/share may collapse the verified line boundaries. Only manual paste
    // accepts these anchored equivalents; automatic SMS remains line-strict.
    private static final String MANUAL_DATE_TIME = "([0-9]{1,2}/[0-9]{1,2}/(?:20[0-9]{2}|[0-9]{2})\\s+[0-9]{1,2}:[0-9]{2})";
    private static final Pattern MANUAL_CREDIT = Pattern.compile(
            "(?iu)ALERT\\s*-\\s*ΠΙΣΤΩΤΙΚ[ΗΉ]\\s+Κ[ΑΆ]ΡΤΑ\\s+ΑΓΟΡ[ΑΆ]\\s+" + MANUAL_DATE_TIME
            + "\\s+Κ[ΑΆ]ΡΤΑ\\s*:\\s*([0-9]{4,6}[*]{3,}[0-9]{4})"
            + "\\s+ΠΟΣ[ΟΌ]\\s*=\\s*(" + EXACT_AMOUNT + ")\\s+EUR"
            + "\\s+ΑΠ[ΟΌ]\\s*:\\s*(.{1,90}?)\\s+Χ[ΩΏ]ΡΑ\\s*:\\s*(.{1,32})");
    private static final Pattern MANUAL_DEBIT = Pattern.compile(
            "(?iu)ALERT\\s*-\\s*ΑΓΟΡ[ΑΆ]\\s+ΜΕ\\s+Κ[ΑΆ]ΡΤΑ\\s+" + MANUAL_DATE_TIME
            + "\\s+ΛΟΓ\\s*/\\s*ΜΟΣ\\s*:\\s*(.{1,60}?)"
            + "\\s+ΠΟΣ[ΟΌ]\\s*=\\s*[-−](" + EXACT_AMOUNT + ")\\s+EUR\\s*\\([ΧX][ΡP]\\)"
            + "\\s+ΛΟΓ\\.\\s*ΥΠΟΛ\\s*=\\s*(-?[0-9]{1,9}(?:[.,][0-9]{2})?)"
            + "\\s+ΔΙΑΘ\\.\\s*ΥΠΟΛ\\s*=\\s*(-?[0-9]{1,9}(?:[.,][0-9]{2})?)\\s+(.{1,90})");
    private static final Pattern MANUAL_INCOMING_HEADER = Pattern.compile(
            "(?iu)ALERT\\s*-\\s*ΕΙΣΕΡΧ[ΟΌ]ΜΕΝΟ\\s+ΕΜΒΑΣΜΑ(?:\\s|$)");
    private static final Pattern MANUAL_INCOMING = Pattern.compile(
            "(?iu)ALERT\\s*-\\s*ΕΙΣΕΡΧ[ΟΌ]ΜΕΝΟ\\s+ΕΜΒΑΣΜΑ\\s+" + MANUAL_DATE_TIME
            + "\\s+ΛΟΓ\\s*/\\s*ΜΟΣ\\s*:\\s*(.{1,60}?)"
            + "\\s+ΠΟΣ[ΟΌ]\\s*=\\s*(" + EXACT_AMOUNT + ")\\s+EUR\\s*\\(Π[ΙI]\\)"
            + "\\s+ΛΟΓ\\.\\s*ΥΠΟΛ\\s*=\\s*(-?[0-9]{1,9}(?:[.,][0-9]{2})?)"
            + "\\s+ΔΙΑΘ\\.\\s*ΥΠΟΛ\\s*=\\s*(-?[0-9]{1,9}(?:[.,][0-9]{2})?)");
    private static final Pattern MANUAL_FIELD = Pattern.compile(
            "(?iu)ALERT\\s*-|Κ[ΑΆ]ΡΤΑ\\s*:|ΠΟΣ[ΟΌ]\\s*=|ΑΠ[ΟΌ]\\s*:|Χ[ΩΏ]ΡΑ\\s*:|ΛΟΓ\\s*/\\s*ΜΟΣ\\s*:|(?:ΛΟΓ|ΔΙΑΘ)\\.\\s*ΥΠΟΛ\\s*=");

    private static boolean ambiguousCopiedValue(String value) {
        String folded = fold(value);
        return MANUAL_FIELD.matcher(value).find() || EURO_MARKER.matcher(folded).find()
                || DATE.matcher(folded).find() || TIME.matcher(folded).find();
    }

    // Android uses ICU regex, which rejects the JDK inline (?U) flag. Spell
    // out Unicode whitespace so both runtimes collapse the same characters.
    private static final Pattern COPIED_WHITESPACE = Pattern.compile("[\\p{Z}\\s\\u0085]+");

    private static Alert manualStructured(String text) {
        String flat = COPIED_WHITESPACE.matcher(text).replaceAll(" ").trim();
        Matcher incoming = MANUAL_INCOMING.matcher(flat);
        if (incoming.matches()) {
            if (ambiguousCopiedValue(incoming.group(2))) return null;
            return incomingTransfer(INCOMING_HEADER + "\n" + incoming.group(1)
                    + "\nΛΟΓ/ΜΟΣ: " + incoming.group(2) + "\nΠΟΣΟ=" + incoming.group(3)
                    + " EUR (ΠΙ)\nΛΟΓ.ΥΠΟΛ=" + incoming.group(4) + "\nΔΙΑΘ.ΥΠΟΛ=" + incoming.group(5));
        }
        Matcher credit = MANUAL_CREDIT.matcher(flat);
        if (credit.matches()) {
            if (ambiguousCopiedValue(credit.group(4)) || ambiguousCopiedValue(credit.group(5))) return null;
            return structured("ALERT-ΠΙΣΤΩΤΙΚΗ ΚΑΡΤΑ\nΑΓΟΡΑ " + credit.group(1)
                    + "\nΚΑΡΤΑ: " + credit.group(2) + "\nΠΟΣΟ=" + credit.group(3)
                    + " EUR\nΑΠΟ: " + credit.group(4) + "\nΧΩΡΑ: " + credit.group(5), true);
        }
        Matcher debit = MANUAL_DEBIT.matcher(flat);
        if (debit.matches()) {
            if (ambiguousCopiedValue(debit.group(2)) || ambiguousCopiedValue(debit.group(6))) return null;
            return structured("ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ\n" + debit.group(1)
                    + "\nΛΟΓ/ΜΟΣ: " + debit.group(2) + "\nΠΟΣΟ=-" + debit.group(3)
                    + " EUR (ΧΡ)\nΛΟΓ.ΥΠΟΛ=" + debit.group(4) + "\nΔΙΑΘ.ΥΠΟΛ=" + debit.group(5)
                    + "\n" + debit.group(6), false);
        }
        return null;
    }

    private static String fold(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toUpperCase(Locale.ROOT);
    }

    private static long cents(String token) {
        int point = Math.max(token.lastIndexOf(','), token.lastIndexOf('.'));
        String decimal = point < 0 ? token : token.substring(0, point).replaceAll("[., ]", "") + "." + token.substring(point + 1);
        long cents = new BigDecimal(decimal).movePointRight(2).longValueExact();
        if (cents < 1 || cents > 99_999_999) throw new IllegalArgumentException("Invalid amount");
        return cents;
    }

    private static LocalDate date(Matcher dates) {
        if (dates.group(1) != null) return LocalDate.of(Integer.parseInt(dates.group(1)), Integer.parseInt(dates.group(2)), Integer.parseInt(dates.group(3)));
        int year = Integer.parseInt(dates.group(6));
        return LocalDate.of(year < 100 ? 2000 + year : year, Integer.parseInt(dates.group(5)), Integer.parseInt(dates.group(4)));
    }

    private static String valueAfter(String line, String prefix) {
        return fold(line).startsWith(prefix) ? line.substring(line.indexOf(':') + 1).trim() : "";
    }

    private static boolean safeMerchant(String value) {
        return !value.isEmpty() && value.length() <= 90 && value.codePoints().anyMatch(Character::isLetter)
                && !CARD.matcher(fold(value)).find() && !UNSAFE.matcher(fold(value)).find();
    }

    /** Exact line shapes supplied by the owner, with no sender-name inference. */
    private static Alert structured(String text, boolean credit) {
        String[] lines = java.util.Arrays.stream(text.trim().split("\\R")).map(String::trim).filter(line -> !line.isEmpty()).toArray(String[]::new);
        if (lines.length != (credit ? 6 : 7)) return null;
        for (int i = 0; i < lines.length; i++) lines[i] = lines[i].trim();
        String datetime = fold(lines[1]);
        if (credit) {
            if (!datetime.startsWith("ΑΓΟΡΑ ")) return null;
            datetime = datetime.substring("ΑΓΟΡΑ ".length()).trim();
        }
        if (!EXACT_DATETIME.matcher(datetime).matches()) return null;
        Matcher dates = DATE.matcher(datetime), times = TIME.matcher(datetime);
        if (!dates.find() || !times.find()) return null;
        Matcher amount = (credit ? CREDIT_AMOUNT : DEBIT_AMOUNT).matcher(fold(lines[3]));
        if (!amount.matches()) return null;
        String merchant, lastFour = "", country = "", hint = "";
        if (credit) {
            String mask = fold(lines[2]);
            if (!EXACT_CREDIT_CARD.matcher(mask).matches()) return null;
            lastFour = mask.substring(mask.length() - 4);
            merchant = valueAfter(lines[4], "ΑΠΟ:");
            country = fold(valueAfter(lines[5], "ΧΩΡΑ:"));
            if (!country.matches("[A-ZΑ-Ω][A-ZΑ-Ω -]{0,31}")) return null;
            if (country.equals("ΕΛΛΑΔΑ")) country = "GR";
        } else {
            hint = valueAfter(lines[2], "ΛΟΓ/ΜΟΣ:");
            if (hint.isEmpty() || hint.length() > 60 || !fold(lines[4]).startsWith("ΛΟΓ.ΥΠΟΛ=") || !fold(lines[5]).startsWith("ΔΙΑΘ.ΥΠΟΛ=")) return null;
            if (!BALANCE.matcher(lines[4].substring(lines[4].indexOf('=') + 1).trim()).matches()
                    || !BALANCE.matcher(lines[5].substring(lines[5].indexOf('=') + 1).trim()).matches()) return null;
            merchant = lines[6];
        }
        if (!safeMerchant(merchant)) return null;
        return new Alert(credit ? Kind.CREDIT_PURCHASE : Kind.PURCHASE, cents(amount.group(1)), date(dates),
                LocalTime.of(Integer.parseInt(times.group(1)), Integer.parseInt(times.group(2))), lastFour, merchant, country, hint);
    }

    /** The observed incoming credit has no counterparty field. Account hints and
     * balances are never interpreted as an income category, payer or amount. */
    private static Alert incomingTransfer(String text) {
        String[] lines = java.util.Arrays.stream(text.trim().split("\\R")).map(String::trim)
                .filter(line -> !line.isEmpty()).toArray(String[]::new);
        if (lines.length != 6 || !fold(lines[0]).equals(INCOMING_HEADER)) return null;
        String datetime = fold(lines[1]);
        if (!EXACT_DATETIME.matcher(datetime).matches()) return null;
        Matcher dates = DATE.matcher(datetime), times = TIME.matcher(datetime);
        Matcher amount = INCOMING_AMOUNT.matcher(fold(lines[3]));
        if (!dates.find() || !times.find() || !amount.matches()) return null;
        String hint = valueAfter(lines[2], "ΛΟΓ/ΜΟΣ:");
        if (hint.length() > 60 || !safeMerchant(hint) || ambiguousCopiedValue(hint)) return null;
        if (!fold(lines[4]).startsWith("ΛΟΓ.ΥΠΟΛ=") || !fold(lines[5]).startsWith("ΔΙΑΘ.ΥΠΟΛ=")
                || !BALANCE.matcher(lines[4].substring(lines[4].indexOf('=') + 1).trim()).matches()
                || !BALANCE.matcher(lines[5].substring(lines[5].indexOf('=') + 1).trim()).matches()) return null;
        return new Alert(Kind.INCOMING_TRANSFER, cents(amount.group(1)), date(dates),
                LocalTime.of(Integer.parseInt(times.group(1)), Integer.parseInt(times.group(2))),
                "", INCOMING_TRANSFER_DESCRIPTION, "", hint);
    }

    /** Automatic pickup accepts only the observed exact Piraeus transaction layouts. */
    public static Alert parseIncomingPiraeus(String raw) {
        if (raw == null || raw.length() > 1500) return null;
        // Use the same compatibility normalization as the strict parser; otherwise
        // full-width punctuation/nonbreaking spaces reach manual parsing but never automatic pickup.
        String header = fold(Normalizer.normalize(raw, Normalizer.Form.NFKC).trim().split("\\R", 2)[0].trim());
        if (!header.equals("ALERT-ΠΙΣΤΩΤΙΚΗ ΚΑΡΤΑ") && !header.equals("ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ") && !header.equals(INCOMING_HEADER)) return null;
        return parse(raw, false);
    }

    private static boolean adjacentNumericFragment(String text, int index, int step) {
        while (index >= 0 && index < text.length()) {
            char c = text.charAt(index);
            if (c == '\n' || c == '\r') return false;
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) {
                return Character.isDigit(c) || c == '+' || c == '−'
                        || Character.getType(c) == Character.DASH_PUNCTUATION;
            }
            index += step;
        }
        return false;
    }

    /** Reject sensitive/security content without keeping it around for retries. */
    public static boolean canRetainRejectedText(String raw) {
        if (raw == null || raw.length() > 1500) return false;
        String text = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        String[] lines = java.util.Arrays.stream(text.trim().split("\\R")).map(String::trim)
                .filter(line -> !line.isEmpty()).toArray(String[]::new);
        return lines.length == 6 && fold(lines[0]).equals(INCOMING_HEADER)
                && EXACT_DATETIME.matcher(fold(lines[1])).matches()
                && fold(lines[2]).startsWith("ΛΟΓ/ΜΟΣ:") && fold(lines[3]).startsWith("ΠΟΣΟ=")
                && fold(lines[4]).startsWith("ΛΟΓ.ΥΠΟΛ=") && fold(lines[5]).startsWith("ΔΙΑΘ.ΥΠΟΛ=")
                && BALANCE.matcher(lines[4].substring(lines[4].indexOf('=') + 1).trim()).matches()
                && BALANCE.matcher(lines[5].substring(lines[5].indexOf('=') + 1).trim()).matches()
                && !text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t'
                || Character.getType(c) == Character.FORMAT)
                && !UNSAFE.matcher(fold(text)).find();
    }

    public static Alert parse(String raw) {
        return parse(raw, true);
    }

    private static Alert parse(String raw, boolean allowManualLayout) {
        if (raw == null || raw.trim().isEmpty() || raw.length() > 1500) return null;
        String text = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        if (text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t'
                || Character.getType(c) == Character.FORMAT)) return null;
        String folded = fold(text);
        if (UNSAFE.matcher(folded).find() || FOREIGN.matcher(folded).find()) return null;
        String header = fold(text.trim().split("\\R", 2)[0].trim());
        try {
            if (header.equals(INCOMING_HEADER)) {
                Alert exact = incomingTransfer(text);
                return exact != null || !allowManualLayout ? exact : manualStructured(text);
            }
            if (header.equals("ALERT-ΠΙΣΤΩΤΙΚΗ ΚΑΡΤΑ") || header.equals("ALERT-ΑΓΟΡΑ ΜΕ ΚΑΡΤΑ")) {
                Alert exact = structured(text, header.equals("ALERT-ΠΙΣΤΩΤΙΚΗ ΚΑΡΤΑ"));
                return exact != null || !allowManualLayout ? exact : manualStructured(text);
            }
            if (!allowManualLayout) return null;
            Alert copied = manualStructured(text);
            if (copied != null) return copied;
            // Do not reinterpret a malformed copied incoming credit as a generic purchase.
            if (MANUAL_INCOMING_HEADER.matcher(COPIED_WHITESPACE.matcher(text).replaceAll(" ").trim()).lookingAt()) return null;
        } catch (RuntimeException malformed) { return null; }
        if (!BRAND.matcher(folded).find() || CREDIT_WORD.matcher(folded).find()) return null;
        boolean purchase = PURCHASE.matcher(folded).find();
        boolean withdrawal = WITHDRAWAL.matcher(folded).find();
        if (purchase == withdrawal) return null;
        try {
            // Known date/time/card tokens are not monetary digits. Keep other
            // numeric fragments intact so a malformed price cannot match its suffix.
            String monetaryText = CARD.matcher(TIME.matcher(DATE.matcher(folded)
                    .replaceAll(";")).replaceAll(";")).replaceAll(";");
            Matcher currencies = EURO_MARKER.matcher(monetaryText);
            if (!currencies.find() || currencies.find()) return null;
            Matcher money = MONEY.matcher(monetaryText);
            if (!money.find() || adjacentNumericFragment(monetaryText, money.start() - 1, -1)
                    || adjacentNumericFragment(monetaryText, money.end(), 1)) return null;
            String token = money.group(1) != null ? money.group(1) : money.group(2);
            if (money.find()) return null; // no balance/fee or multi-transaction guessing
            long cents = cents(token);
            Matcher card = CARD.matcher(folded);
            if (!card.find()) return null;
            String lastFour = card.group(1);
            if (card.find()) return null;
            Matcher dates = DATE.matcher(folded);
            if (!dates.find()) return null;
            LocalDate date = date(dates);
            if (dates.find()) return null;
            Matcher times = TIME.matcher(folded);
            LocalTime time = times.find() ? LocalTime.of(Integer.parseInt(times.group(1)), Integer.parseInt(times.group(2))) : null;
            if (time != null && times.find()) return null;
            Matcher merchantMatcher = MERCHANT.matcher(text);
            String merchant = merchantMatcher.find() ? merchantMatcher.group(1).trim() : "";
            // Extract only an explicitly labelled descriptor, never the full raw message.
            if (merchant.length() > 90 || CARD.matcher(merchant.toUpperCase(Locale.ROOT)).find() || !merchant.isEmpty() && merchant.codePoints().noneMatch(Character::isLetter)) merchant = "";
            if (merchantMatcher.find()) return null;
            Matcher countries = COUNTRY.matcher(text);
            String country = countries.find() ? countries.group(1).toUpperCase(Locale.ROOT) : "";
            if (!country.isEmpty() && countries.find()) return null;
            return new Alert(purchase ? Kind.PURCHASE : Kind.WITHDRAWAL, cents, date, time, lastFour, merchant, country, "");
        } catch (RuntimeException malformed) {
            return null;
        }
    }
}
