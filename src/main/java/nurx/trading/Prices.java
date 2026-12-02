package nurx.trading;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

final class Prices {
    static String clean(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC)
            .replaceAll("(?i)§[0-9A-FK-ORX]", "")
            .replaceAll("[\\p{Cf}\\p{Co}]", "")
            .replaceAll("[\\p{Z}\\s]+", " ")
            .strip().toLowerCase(Locale.ROOT);
    }

    private static final String INTEGER = "(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,3}(?: [0-9]{3})+|[0-9]{1,3}(?:\\.[0-9]{3})+)";
    static final Pattern PRICE = Pattern.compile("(?:ц[еe][нh][аa]|price)\\s*[:：]\\s*[\\p{Sc}\\p{So}]?\\s*(" + INTEGER + ")$");
    static final Pattern BALANCE = Pattern.compile("(?:монет|баланс|balance)\\s*[:：]\\s*\\$?\\s*([0-9][0-9, .]*)");
    // Fallback for stylized price labels: an isolated metadata line with a
    // label and a currency-prefixed integer, never a seller name or duration.
    private static final Pattern AUCTION_PRICE = Pattern.compile("^\\$\\s*[^0-9:$]{1,24}:\\s*\\$\\s*(" + INTEGER + ")$");

    static long number(String s) {
        try { return Long.parseLong(s.replaceAll("[, .]", "")); }
        catch (Exception e) { return -1; }
    }
    static long find(Pattern p, String s) {
        Matcher m = p.matcher(clean(s));
        return m.find() ? number(m.group(1)) : -1;
    }
    static long price(List<String> lines) {
        List<String> normalized = lines.stream().map(Prices::clean).toList();
        boolean auction = false, seller = false;
        for (String t : normalized) {
            if (t.contains("товар не актуален") || t.contains("причина: продано")
                    || t.contains("sold out") || t.contains("лот продан")) return -1;
            auction |= t.contains("чтобы купить") || t.contains("click to buy");
            seller |= t.contains("продавец") || t.contains("seller");
        }
        long found = -1;
        for (String t : normalized) {
            long p = find(PRICE, t);
            if (p <= 0 && auction && seller && !t.contains("продавец")
                    && !t.contains("seller") && !t.contains("истекает")
                    && !t.contains("баланс") && !t.contains("монет")) {
                p = find(AUCTION_PRICE, t);
            }
            if (p > 0) {
                if (found > 0 && found != p) return -1;
                found = p;
            }
        }
        return found;
    }
    static long recommendation(List<Long> values, long undercut) {
        if (values.isEmpty()) return -1;
        return Math.max(1, Collections.min(values) - Math.max(0, undercut));
    }
    static long setting(String s, long fallback, long min, long max) {
        try {
            String t = clean(s); long mul = 1;
            if (t.endsWith("kk")) { mul = 1_000_000; t = t.substring(0, t.length()-2); }
            else if (t.endsWith("k")) { mul = 1000; t = t.substring(0, t.length()-1); }
            long n = new BigDecimal(t.replace(',', '.')).multiply(BigDecimal.valueOf(mul)).longValueExact();
            return n >= min && n <= max ? n : fallback;
        } catch (Exception e) { return fallback; }
    }
}
