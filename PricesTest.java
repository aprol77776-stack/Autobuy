package nurx.trading;
import java.util.*;
public class PricesTest {
 public static void main(String[] args) {
  check(Prices.price(List.of("§a$ Цена: $49,000","Продавец: Test"))==49000);
  check(Prices.price(List.of("Цена: $29,000"))==29000);
  check(Prices.price(List.of("Товар не актуален","Причина: Продано","Цена: $29,000"))==-1);
  check(Prices.price(List.of("Продавец: 30000"))==-1);
  check(Prices.find(Prices.BALANCE,"$ Монет: 1,783,549")==1783549);
  check(Prices.setting("60k",1,1,1000000)==60000);
  check(Prices.recommendation(List.of(60000L,59000L),1)==58999);
  System.out.println("7 tests OK");
 }
 static void check(boolean b){if(!b)throw new AssertionError();}
}
