package nurx.trading;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.scoreboard.*;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import java.util.*;

public final class TradingClient implements ClientModInitializer {
    static Config cfg;
    static TradingClient INSTANCE;
    private KeyBinding gui, analyze, sell, stop;
    private enum State { IDLE, OPEN, SCAN, BUY_WAIT, SELECT, SELL_WAIT, RELIST_OPEN, RELIST_WAIT, PAY_WAIT, PAY_CONFIRM, PRICE_WAIT }
    private State state=State.IDLE;
    private boolean running=false, bought=false, listed=false, full=false, payPrompt=false, paySuccess=false;
    private long due, expires, lastPrice=-1, priceExpiry, payBefore;
    private ItemStack quote=ItemStack.EMPTY;
    private int[] before;
    private int purchasedSlot=-1;
    private long pendingPrice=-1, pendingBalance=-1;
    private int purchases;
    private boolean relistTried=false, confirmSent=false, ownOpened=false, stopHeld=false;
    private MinecraftClient mc;
    private record Lot(int slot, ItemStack stack,long price){}
    @Override public void onInitializeClient(){
        INSTANCE=this;cfg=Config.load();mc=MinecraftClient.getInstance();
        var cat=KeyBinding.Category.create(Identifier.of("nurx_trading","main"));
        gui=KeyBindingHelper.registerKeyBinding(new KeyBinding("key.nurx_trading.gui",GLFW.GLFW_KEY_RIGHT_CONTROL,cat));
        analyze=KeyBindingHelper.registerKeyBinding(new KeyBinding("key.nurx_trading.analyze",GLFW.GLFW_KEY_G,cat));
        sell=KeyBindingHelper.registerKeyBinding(new KeyBinding("key.nurx_trading.sell",GLFW.GLFW_KEY_H,cat));
        stop=KeyBindingHelper.registerKeyBinding(new KeyBinding("key.nurx_trading.stop",GLFW.GLFW_KEY_F8,cat));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientReceiveMessageEvents.GAME.register((message,overlay)->onMessage(message.getString()));
    }
    boolean active(){return running;}
    String status(){return state.name();}
    void say(String s){if(mc.player!=null)mc.player.sendMessage(Text.literal("§d[NurX] §f"+s),false);}
    void halt(String why){running=false;state=State.IDLE;before=null;purchasedSlot=-1; if(!why.isEmpty())say(why);}
    void toggle(){if(running){halt("Автобай остановлен.");return;}if(mc.player==null)return;running=true;purchases=0;relistTried=false;set(State.OPEN,300,5000);say("AutoBuy-only: только покупка, без автопродажи и переводов. F8 — остановка.");}
    private void set(State s,long delay,long timeout){state=s;long n=System.currentTimeMillis();due=n+delay;expires=n+timeout;}
    private void command(String s){if(mc.getNetworkHandler()!=null)mc.getNetworkHandler().sendChatCommand(s);}
    private void closeContainer(){if(mc.currentScreen instanceof GenericContainerScreen && mc.player!=null)mc.player.closeHandledScreen();}
    private GenericContainerScreen container(){return mc.currentScreen instanceof GenericContainerScreen g?g:null;}
    private List<String> lines(ItemStack s){
        Set<String> result=new LinkedHashSet<>();
        var lore=s.get(DataComponentTypes.LORE);
        if(lore!=null)for(Text t:lore.lines())result.add(t.getString());
        for(Text t:Screen.getTooltipFromItem(mc,s))result.add(t.getString());
        return new ArrayList<>(result);
    }
    private void reportUnparsed(GenericContainerScreen g){
        int n=Math.min(45,g.getScreenHandler().getRows()*9-9);
        for(int i=0;i<n;i++){
            ItemStack s=g.getScreenHandler().getSlot(i).getStack();
            if(!invis(s))continue;
            for(String raw:lines(s)){
                if(raw.indexOf('$')<0 && !Prices.clean(raw).contains("цена"))continue;
                String cp=raw.codePoints().mapToObj(c->String.format("%04X",c)).reduce((a,b)->a+" "+b).orElse("");
                say("PRICE RAW: "+raw+" | HEX: "+cp);
                System.out.println("[NurX] PRICE RAW: "+raw+" | HEX: "+cp);
            }
            return;
        }
    }
    private boolean invis(ItemStack s){
        if(!s.isOf(Items.POTION)||s.getCount()!=1)return false;
        var p=s.get(DataComponentTypes.POTION_CONTENTS);
        if(p==null)return false;
        boolean found=false;
        for(var effect:p.getEffects()){
            if(!effect.getEffectType().equals(StatusEffects.INVISIBILITY)||effect.getDuration()<=0)return false;
            found=true;
        }
        return found;
    }
    private long lastScanReport;
    private void scanReport(GenericContainerScreen g,long b){
        long now=System.currentTimeMillis();
        if(now-lastScanReport<5000)return;
        lastScanReport=now;
        int singles=0, matched=0, priced=0, cheap=0, affordable=0;
        long min=Long.MAX_VALUE;
        int n=Math.min(45,g.getScreenHandler().getRows()*9-9);
        for(int i=0;i<n;i++){
            ItemStack s=g.getScreenHandler().getSlot(i).getStack();
            if(!s.isOf(Items.POTION)||s.getCount()!=1)continue;
            singles++;
            if(!invis(s))continue;
            matched++;
            long p=Prices.price(lines(s));
            if(p<=0)continue;
            priced++;min=Math.min(min,p);
            if(p<=cfg.buy){cheap++;if(p<=b)affordable++;}
        }
        say("SCAN: одиночных="+singles+", невидимость="+matched+", с ценой="+priced+", до лимита="+cheap+", доступно="+affordable+", минимум="+(min==Long.MAX_VALUE?"нет":min)+", лимит="+cfg.buy+", баланс="+b);
    }
    private boolean same(ItemStack a,ItemStack b){
        if(a.isEmpty()||b.isEmpty()||!a.isOf(b.getItem())||a.getCount()!=b.getCount())return false;
        // Strip auction metadata ONLY from the lore comparison; retain enchantments, potion, damage and other components.
        ItemStack x=a.copy(),y=b.copy();x.remove(DataComponentTypes.LORE);y.remove(DataComponentTypes.LORE);
        if(!ItemStack.areItemsAndComponentsEqual(x,y))return false;
        return intrinsicLore(a).equals(intrinsicLore(b));
    }
    private List<String> intrinsicLore(ItemStack s){var lore=s.get(DataComponentTypes.LORE);if(lore==null)return List.of();List<String> out=new ArrayList<>();for(Text line:lore.lines()){String t=Prices.clean(line.getString());if(t.contains("цена:")||t.contains("продавец:")||t.contains("товар:")||t.contains("нажмите")||t.contains("клик")||t.contains("истекает")||t.contains("осталось")||t.isBlank()||t.matches("[━─—–-]+"))continue;out.add(t);}return out;}
    private List<Lot> lots(GenericContainerScreen g){List<Lot> result=new ArrayList<>();int n=Math.min(45,g.getScreenHandler().getRows()*9-9);for(int i=0;i<n;i++){ItemStack s=g.getScreenHandler().getSlot(i).getStack();if(s.isEmpty())continue;long price=Prices.price(lines(s));if(price>0)result.add(new Lot(i,s,price));}return result;}
    private int button(GenericContainerScreen g,String... names){int end=g.getScreenHandler().getRows()*9;for(int i=Math.max(0,end-9);i<end;i++){ItemStack s=g.getScreenHandler().getSlot(i).getStack();if(s.isEmpty())continue;String t=Prices.clean(s.getName().getString());for(String name:names)if(t.contains(name))return i;}return -1;}
    private void click(GenericContainerScreen g,int i,SlotActionType type){if(mc.interactionManager!=null&&i>=0)mc.interactionManager.clickSlot(g.getScreenHandler().syncId,i,0,type,mc.player);}
    private long balance(){if(mc.world==null)return -1;var sb=mc.world.getScoreboard();var obj=sb.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);if(obj==null)return -1;for(var entry:sb.getScoreboardEntries(obj)){var team=sb.getScoreHolderTeam(entry.owner());String t=Team.decorateName(team,entry.name()).getString();long b=Prices.find(Prices.BALANCE,t);if(b>=0)return b;}return -1;}
    private boolean emptyInventorySlot(){for(int i=0;i<36;i++)if(mc.player.getInventory().getStack(i).isEmpty())return true;return false;}
    private int[] snapshot(){int[] arr=new int[36];for(int i=0;i<36;i++)arr[i]=mc.player.getInventory().getStack(i).isEmpty()?0:1;return arr;}
    private int findNewPotion(){if(before==null)return -1;for(int i=0;i<36;i++)if(before[i]==0&&invis(mc.player.getInventory().getStack(i)))return i;return -1;}
    private boolean findInvisScreen(GenericContainerScreen g){return Prices.clean(g.getTitle().getString()).contains("невидим")||lots(g).stream().anyMatch(l->invis(l.stack));}
    private void onMessage(String message){String t=Prices.clean(message);if(state==State.BUY_WAIT&&t.contains("успешно купили")&&t.contains("невидим"))bought=true;if(state==State.SELL_WAIT){if(t.contains("выставлен на продажу")&&t.contains("невидим"))listed=true;if(t.contains("нет места")||t.contains("нет свобод")||t.contains("лимит")||t.contains("максимальное количество"))full=true;}
        if(state==State.PAY_WAIT&&(t.contains("подтверд")||t.contains("повторите"))&&t.contains(cfg.recipient.toLowerCase(Locale.ROOT)))payPrompt=true;
        if((state==State.PAY_WAIT||state==State.PAY_CONFIRM)&&(t.contains("перевели")||t.contains("отправили"))&&t.contains(cfg.recipient.toLowerCase(Locale.ROOT)))paySuccess=true;
    }
    private void startAnalysis(){if(running||state!=State.IDLE){say("Останови автобай перед анализом.");return;}if(mc.currentScreen!=null)return;quote=mc.player.getMainHandStack().copy();lastPrice=-1;if(quote.isEmpty()){say("Возьми предмет в руку.");return;}command("ah search");set(State.PRICE_WAIT,700,7000);}
    private void sellQuote(){if(running||state!=State.IDLE||mc.currentScreen!=null)return;if(lastPrice<=0||System.currentTimeMillis()>priceExpiry||!ItemStack.areItemsAndComponentsEqual(quote,mc.player.getMainHandStack())||quote.getCount()!=mc.player.getMainHandStack().getCount()){say("Предмет изменился или цена устарела. Нажми G.");return;}command("ah sell "+lastPrice);lastPrice=-1;}
    private void tick(MinecraftClient c){
        if(c.player==null||c.world==null){if(running||state!=State.IDLE)halt("");return;}
        boolean emergency=GLFW.glfwGetKey(c.getWindow().getHandle(),GLFW.GLFW_KEY_F8)==GLFW.GLFW_PRESS;
        if(emergency&&!stopHeld)halt("Аварийная остановка.");stopHeld=emergency;
        while(stop.wasPressed()){if(running||state!=State.IDLE)halt("Аварийная остановка.");}
        while(gui.wasPressed()){if(c.currentScreen instanceof TradingScreen)c.setScreen(null);else if(c.currentScreen==null)c.setScreen(new TradingScreen(this));}
        while(analyze.wasPressed())startAnalysis();while(sell.wasPressed())sellQuote();
        if(c.currentScreen instanceof TradingScreen)return;
        if(state==State.IDLE)return;
        long now=System.currentTimeMillis();if(now<due)return;
        if(now>expires){halt("Тайм-аут: "+state+". Проверь аукцион вручную.");return;}
        GenericContainerScreen g=container();
        if(c.currentScreen!=null&&g==null){halt("Открыто другое меню. Остановка.");return;}
        switch(state){
            case OPEN -> {
                if(g!=null){halt("Закрой открытое меню перед запуском.");return;}
                if(!emptyInventorySlot()){halt("Нет свободного места в инвентаре.");return;}
                long b=balance();if(b<0){halt("Не удалось прочитать баланс.");return;}

                if(b<1){halt("Недостаточно монет для закупки.");return;}
                command("ah search зелье невидимости");set(State.SCAN,800,12000);
            }
            case SCAN -> {
                if(g==null)return;
                if(!findInvisScreen(g)){if(now+1000>expires)halt("Не распознано окно невидимости.");return;}
                long b=balance();
                if(b<0||!emptyInventorySlot()){halt("Баланс или инвентарь недоступен.");return;}
                List<Lot> page=lots(g);
                Optional<Lot> best=page.stream().filter(l->invis(l.stack)&&l.price<=cfg.buy&&l.price<=b).min(Comparator.comparingLong(Lot::price));
                if(best.isPresent()){
                    Lot lot=best.get();
                    ItemStack current=g.getScreenHandler().getSlot(lot.slot).getStack();
                    long p=Prices.price(lines(current));
                    if(!invis(current)||p!=lot.price||p>cfg.buy||p>b){due=now+cfg.delay;return;}
                    before=snapshot();bought=false;confirmSent=false;pendingPrice=p;pendingBalance=b;
                    say("BUY: слот="+lot.slot+", цена="+p+", ожидаю подтверждение.");
                    set(State.BUY_WAIT,300,7000);
                    click(g,lot.slot,SlotActionType.PICKUP);
                    return;
                }
                scanReport(g,b);
                boolean hasInvis=false;
                int end=Math.min(45,g.getScreenHandler().getRows()*9-9);
                for(int i=0;i<end;i++)if(invis(g.getScreenHandler().getSlot(i).getStack())){hasInvis=true;break;}
                if(hasInvis&&page.stream().noneMatch(l->invis(l.stack))){
                    reportUnparsed(g);
                    halt("Цена не распознана ни у одного зелья. Смотри PRICE RAW.");return;
                }
                if(b<1){halt("Недостаточно монет.");return;}
                int refresh=button(g,"обновить","обновление","refresh");
                if(refresh<0){halt("Кнопка обновления не распознана.");return;}
                click(g,refresh,SlotActionType.PICKUP);set(State.SCAN,cfg.delay,12000);
            }
            case BUY_WAIT -> {
                int p=findNewPotion();
                long bal=balance();
                if(p>=0&&(bought||(bal>=0&&pendingBalance-bal==pendingPrice))){
                    purchases++;
                    say("BUY OK: +1 зелье за "+pendingPrice+". Куплено: "+purchases);
                    closeContainer();before=null;pendingPrice=-1;
                    set(State.OPEN,500,6000);return;
                }
                if(g==null||confirmSent)return;
                int end=g.getScreenHandler().getRows()*9;
                int confirm=-1,cancel=-1,potions=0;
                long checkPrice=-1;
                for(int i=0;i<end;i++){
                    ItemStack s=g.getScreenHandler().getSlot(i).getStack();
                    String name=Prices.clean(s.getName().getString());
                    if(name.equals("купить")||name.equals("подтвердить покупку"))confirm=i;
                    if(name.equals("отмена")||name.equals("отменить"))cancel=i;
                    if(invis(s)){potions++;checkPrice=Prices.price(lines(s));}
                }
                boolean isConfirm=Prices.clean(g.getTitle().getString()).contains("подтвержден")
                    || (end==27&&confirm>=0&&cancel>=0);
                if(!isConfirm)return;
                if(confirm<0||potions!=1||checkPrice!=pendingPrice||checkPrice>cfg.buy||bal<checkPrice){
                    say("CONFIRM: кнопка="+confirm+", зелий="+potions+", цена="+checkPrice+", ожидалась="+pendingPrice);
                    halt("Не удалось безопасно подтвердить покупку.");return;
                }
                say("CONFIRM: цена проверена, покупка.");
                confirmSent=true;click(g,confirm,SlotActionType.PICKUP);due=now+500;
            }
            case SELECT, SELL_WAIT, RELIST_OPEN, RELIST_WAIT, PAY_WAIT, PAY_CONFIRM -> halt("AutoBuy-only: эта функция отключена.");
            case PRICE_WAIT -> {
                if(g==null)return;List<Long> v=lots(g).stream().filter(l->same(quote,l.stack)).map(Lot::price).sorted().toList();
                if(v.isEmpty()){if(now+300<expires){due=now+250;return;}halt("Нет совпадающих лотов. Цена не определена.");return;}
                lastPrice=Prices.recommendation(v,cfg.undercut);priceExpiry=now+60000;
                say(quote.getName().getString()+" ×"+quote.getCount()+" | лотов: "+v.size()+" | min: "+v.getFirst()+" | медиана: "+v.get(v.size()/2));say("Цена продажи: "+lastPrice+". H — выставить (60 секунд).");closeContainer();state=State.IDLE;
            }
            default -> {}
        }
    }
    private boolean sellSent;
}
