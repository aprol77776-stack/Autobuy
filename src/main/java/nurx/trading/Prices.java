package nurx.trading;
import java.util.*;
import java.util.regex.*;
import java.math.BigDecimal;
final class Prices {
  static String clean(String s) {
    return java.text.Normalizer
        .normalize(s, java.text.Normalizer.Form.NFKC)
        .replaceAll("(?i)§[0-9A-FK-OR]", "")
        .replaceAll("[\\p{Cf}\\p{Co}]", "")
        .replaceAll("[\\p{Z}\\s]+", " ")
        .trim()
        .toLowerCase(Locale.ROOT);
}
    static final Pattern PRICE = Pattern.compile("(?:цена|price)\\s*[:：]\\s*\\$?\\s*([0-9][0-9, .]*)(?![0-9])");
    static final Pattern BALANCE = Pattern.compile("(?:монет|баланс|balance)\\s*[:：]\\s*\\$?\\s*([0-9][0-9, .]*)");
    static long number(String s) { try { return Long.parseLong(s.replaceAll("[, .]", "")); } catch(Exception e) { return -1; } }
    static long find(Pattern p,String s) { Matcher m=p.matcher(clean(s)); return m.find()?number(m.group(1)):-1; }
    static long price(List<String> lines) {
        for(String s:lines) { String t=clean(s); if(t.contains("товар не актуален")||t.contains("причина: продано")||t.contains("sold out")) return -1; }
        long found=-1;
        for(String s:lines) { long p=find(PRICE,s); if(p>0) { if(found>0 && found!=p)return -1; found=p; } }
        return found;
    }
    static long recommendation(List<Long> values,long undercut) { if(values.isEmpty())return -1; return Math.max(1,Collections.min(values)-Math.max(0,undercut)); }
    static long setting(String s,long fallback,long min,long max) {
        try { String t=clean(s); long mul=1; if(t.endsWith("kk")){mul=1_000_000;t=t.substring(0,t.length()-2);}else if(t.endsWith("k")){mul=1000;t=t.substring(0,t.length()-1);} long n=new BigDecimal(t.replace(',','.')).multiply(BigDecimal.valueOf(mul)).longValueExact();return n>=min&&n<=max?n:fallback; }catch(Exception e){return fallback;}
    }
}
