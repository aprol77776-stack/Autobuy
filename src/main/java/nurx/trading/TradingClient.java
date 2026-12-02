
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
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import java.util.*;

public final class TradingClient implements ClientModInitializer {
    static Config cfg;
    static TradingClient INSTANCE;
    private KeyBinding gui, analyze, sell, stop;

    private enum State {
        IDLE, OPEN, SCAN, BUY_WAIT, SELECT, SELL_WAIT,
        RELIST_OPEN, RELIST_WAIT, PAY_WAIT, PAY_CONFIRM, PRICE_WAIT
    }

    private State state = State.IDLE;
    private boolean running=false, bought=false, listed=false,
        full=false, payPrompt=false, paySuccess=false;
    private long due, expires, lastPrice=-1, priceExpiry, payBefore;
    private ItemStack quote=ItemStack.EMPTY;
    private int[] before;
    private int purchasedSlot=-1;
    private boolean relistTried=false, confirmSent=false,
        ownOpened=false, stopHeld=false;
    private MinecraftClient mc;
    private long lastScanReport;
    private boolean sellSent;

    private record Lot(int slot, ItemStack stack, long price){}

    @Override
    public void onInitializeClient(){
        INSTANCE=this;
        cfg=Config.load();
        mc=MinecraftClient.getInstance();

        var cat=KeyBinding.Category.create(
            Identifier.of("nurx_trading","main")
        );

        gui=KeyBindingHelper.registerKeyBinding(
            new KeyBinding("key.nurx_trading.gui",
                GLFW.GLFW_KEY_RIGHT_CONTROL,cat)
        );

        analyze=KeyBindingHelper.registerKeyBinding(
            new KeyBinding("key.nurx_trading.analyze",
                GLFW.GLFW_KEY_G,cat)
        );

        sell=KeyBindingHelper.registerKeyBinding(
            new KeyBinding("key.nurx_trading.sell",
                GLFW.GLFW_KEY_H,cat)
        );

        stop=KeyBindingHelper.registerKeyBinding(
            new KeyBinding("key.nurx_trading.stop",
                GLFW.GLFW_KEY_F8,cat)
        );

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientReceiveMessageEvents.GAME.register(
            (message,overlay)->onMessage(message.getString())
        );
    }

    boolean active(){
        return running;
    }

    String status(){
        return state.name();
    }

    void say(String s){
        if(mc.player!=null)
            mc.player.sendMessage(
                Text.literal("§d[NurX] §f"+s),false
            );
    }

    void halt(String why){
        running=false;
        state=State.IDLE;
        before=null;
        purchasedSlot=-1;
        if(!why.isEmpty())say(why);
    }

    void toggle(){
        if(running){
            halt("Автобай остановлен.");
            return;
        }

        if(mc.player==null)return;

        if(cfg.sell<=cfg.buy){
            say("Цена продажи должна быть выше цены покупки.");
            return;
        }

        running=true;
        relistTried=false;
        set(State.OPEN,300,5000);
        say("Автобай включён. F8 — остановка.");
    }

    private void set(State s,long delay,long timeout){
        state=s;
        long n=System.currentTimeMillis();
        due=n+delay;
        expires=n+timeout;
    }

    private void command(String s){
        if(mc.getNetworkHandler()!=null)
            mc.getNetworkHandler().sendChatCommand(s);
    }

    private void closeContainer(){
        if(mc.currentScreen instanceof GenericContainerScreen
            && mc.player!=null)
            mc.player.closeHandledScreen();
    }

    private GenericContainerScreen container(){
        return mc.currentScreen instanceof GenericContainerScreen g
            ? g : null;
    }

    
private long lastTooltipDebug = 0;

private List<String> lines(ItemStack s){
    List<String> result = new ArrayList<>();

    var lore = s.get(DataComponentTypes.LORE);

    if(lore != null){
        for(Text line : lore.lines()){
            result.add(line.getString());
        }
    }

    for(Text line : Screen.getTooltipFromItem(mc,s)){
        String value = line.getString();
        if(!result.contains(value)){
            result.add(value);
        }
    }

    long now = System.currentTimeMillis();

    if(s.isOf(Items.POTION)
        && Prices.price(result) <= 0
        && now - lastTooltipDebug >= 5000){

        lastTooltipDebug = now;
        say("DEBUG PRICE: " + result);
    }

    return result;
}


    private boolean invis(ItemStack s){
        if(!s.isOf(Items.POTION)||s.getCount()!=1)return false;

        var p=s.get(DataComponentTypes.POTION_CONTENTS);
        if(p==null)return false;

        boolean found=false;

        for(var effect:p.getEffects()){
            if(!effect.getEffectType().equals(
                StatusEffects.INVISIBILITY
            )||effect.getDuration()<=0)return false;

            found=true;
        }

        return found;
    }

    private void scanReport(GenericContainerScreen g,long b){
        long now=System.currentTimeMillis();

        if(now-lastScanReport<5000)return;
        lastScanReport=now;

        int singles=0,matched=0,priced=0,cheap=0,affordable=0;
        long min=Long.MAX_VALUE;

        int n=Math.min(
            45,g.getScreenHandler().getRows()*9-9
        );

        for(int i=0;i<n;i++){
            ItemStack s=g.getScreenHandler().getSlot(i).getStack();

            if(!s.isOf(Items.POTION)||s.getCount()!=1)continue;

            singles++;

            if(!invis(s))continue;
            matched++;

            long p=Prices.price(lines(s));

            if(p<=0)continue;

            priced++;
            min=Math.min(min,p);

            if(p<=cfg.buy){
                cheap++;
                if(p<=b)affordable++;
            }
        }

        say("SCAN: одиночных="+singles
            +", невидимость="+matched
            +", с ценой="+priced
            +", до лимита="+cheap
            +", доступно="+affordable
            +", минимум="+(min==Long.MAX_VALUE?"нет":min)
            +", лимит="+cfg.buy
            +", баланс="+b);
    }

    private boolean same(ItemStack a,ItemStack b){
        if(a.isEmpty()||b.isEmpty()
            ||!a.isOf(b.getItem())
            ||a.getCount()!=b.getCount())return false;

        ItemStack x=a.copy(),y=b.copy();

        x.remove(DataComponentTypes.LORE);
        y.remove(DataComponentTypes.LORE);

        if(!ItemStack.areItemsAndComponentsEqual(x,y))
            return false;

        return intrinsicLore(a).equals(intrinsicLore(b));
    }

    private List<String> intrinsicLore(ItemStack s){
        var lore=s.get(DataComponentTypes.LORE);

        if(lore==null)return List.of();

        List<String> out=new ArrayList<>();

        for(Text line:lore.lines()){
            String t=Prices.clean(line.getString());

            if(t.contains("цена:")
                ||t.contains("продавец:")
                ||t.contains("товар:")
                ||t.contains("нажмите")
                ||t.contains("клик")
                ||t.contains("истекает")
                ||t.contains("осталось")
                ||t.isBlank()
                ||t.matches("[━─—–-]+"))continue;

            out.add(t);
        }

        return out;
    }

    private List<Lot> lots(GenericContainerScreen g){
        List<Lot> result=new ArrayList<>();

        int n=Math.min(
            45,g.getScreenHandler().getRows()*9-9
        );

        for(int i=0;i<n;i++){
            ItemStack s=g.getScreenHandler().getSlot(i).getStack();

            if(s.isEmpty())continue;

            long price=Prices.price(lines(s));

            if(price>0)result.add(new Lot(i,s,price));
        }

        return result;
    }

    private int button(GenericContainerScreen g,String... names){
        int end=g.getScreenHandler().getRows()*9;

        for(int i=Math.max(0,end-9);i<end;i++){
            ItemStack s=g.getScreenHandler().getSlot(i).getStack();

            if(s.isEmpty())continue;

            String t=Prices.clean(s.getName().getString());

            for(String name:names){
                if(t.contains(name))return i;
            }
        }

        return -1;
    }

    private void click(
        GenericContainerScreen g,int i,SlotActionType type
    ){
        if(mc.interactionManager!=null&&i>=0){
            mc.interactionManager.clickSlot(
                g.getScreenHandler().syncId,i,0,type,mc.player
            );
        }
    }

    private long balance(){
        if(mc.world==null)return -1;

        var sb=mc.world.getScoreboard();
        var obj=sb.getObjectiveForSlot(
            ScoreboardDisplaySlot.SIDEBAR
        );

        if(obj==null)return -1;

        for(var entry:sb.getScoreboardEntries(obj)){
            var team=sb.getScoreHolderTeam(entry.owner());

            String t=Team.decorateName(
                team,entry.name()
            ).getString();

            long b=Prices.find(Prices.BALANCE,t);

            if(b>=0)return b;
        }

        return -1;
    }

    private boolean emptyInventorySlot(){
        for(int i=0;i<36;i++){
            if(mc.player.getInventory().getStack(i).isEmpty())
                return true;
        }

        return false;
    }

    private int[] snapshot(){
        int[] arr=new int[36];

        for(int i=0;i<36;i++)
            arr[i]=mc.player.getInventory()
                .getStack(i).isEmpty()?0:1;

        return arr;
    }

    private int findNewPotion(){
        if(before==null)return -1;

        for(int i=0;i<36;i++){
            if(before[i]==0&&invis(
                mc.player.getInventory().getStack(i)
            ))return i;
        }

        return -1;
    }

    private boolean findInvisScreen(GenericContainerScreen g){
        return Prices.clean(g.getTitle().getString())
            .contains("невидим")
            ||lots(g).stream().anyMatch(l->invis(l.stack));
    }

    private void onMessage(String message){
        String t=Prices.clean(message);

        if(state==State.BUY_WAIT
            &&t.contains("успешно купили")
            &&t.contains("невидим"))
            bought=true;

        if(state==State.SELL_WAIT){
            if(t.contains("выставлен на продажу")
                &&t.contains("невидим"))
                listed=true;

            if(t.contains("нет места")
                ||t.contains("нет свобод")
                ||t.contains("лимит")
                ||t.contains("максимальное количество"))
                full=true;
        }

        if(state==State.PAY_WAIT
            &&(t.contains("подтверд")||t.contains("повторите"))
            &&t.contains(cfg.recipient.toLowerCase(Locale.ROOT)))
            payPrompt=true;

        if((state==State.PAY_WAIT||state==State.PAY_CONFIRM)
            &&(t.contains("перевели")||t.contains("отправили"))
            &&t.contains(cfg.recipient.toLowerCase(Locale.ROOT)))
            paySuccess=true;
    }

    private void startAnalysis(){
        if(running||state!=State.IDLE){
            say("Останови автобай перед анализом.");
            return;
        }

        if(mc.currentScreen!=null)return;

        quote=mc.player.getMainHandStack().copy();
        lastPrice=-1;

        if(quote.isEmpty()){
            say("Возьми предмет в руку.");
            return;
        }

        command("ah search");
        set(State.PRICE_WAIT,700,7000);
    }

    private void sellQuote(){
        if(running||state!=State.IDLE
            ||mc.currentScreen!=null)return;

        if(lastPrice<=0
            ||System.currentTimeMillis()>priceExpiry
            ||!ItemStack.areItemsAndComponentsEqual(
                quote,mc.player.getMainHandStack()
            )
            ||quote.getCount()!=mc.player.getMainHandStack().getCount()
        ){
            say("Предмет изменился или цена устарела. Нажми G.");
            return;
        }

        command("ah sell "+lastPrice);
        lastPrice=-1;
    }

    private void tick(MinecraftClient c){

        if(c.player==null||c.world==null){
            if(running||state!=State.IDLE)halt("");
            return;
        }

        boolean emergency=GLFW.glfwGetKey(
            c.getWindow().getHandle(),
            GLFW.GLFW_KEY_F8
        )==GLFW.GLFW_PRESS;

        if(emergency&&!stopHeld)
            halt("Аварийная остановка.");

        stopHeld=emergency;

        while(stop.wasPressed()){
            if(running||state!=State.IDLE)
                halt("Аварийная остановка.");
        }

        while(gui.wasPressed()){
            if(c.currentScreen instanceof TradingScreen)
                c.setScreen(null);
            else if(c.currentScreen==null)
                c.setScreen(new TradingScreen(this));
        }

        while(analyze.wasPressed())startAnalysis();
        while(sell.wasPressed())sellQuote();

        if(c.currentScreen instanceof TradingScreen)return;
        if(state==State.IDLE)return;

        long now=System.currentTimeMillis();

        if(now<due)return;

        if(now>expires){
            halt("Тайм-аут: "+state+". Проверь аукцион вручную.");
            return;
        }

        GenericContainerScreen g=container();

        if(c.currentScreen!=null&&g==null){
            halt("Открыто другое меню. Остановка.");
            return;
        }

        switch(state){

            case OPEN -> {
                if(g!=null){
                    halt("Закрой открытое меню перед запуском.");
                    return;
                }

                if(!emptyInventorySlot()){
                    halt("Нет свободного места в инвентаре.");
                    return;
                }

                long b=balance();

                if(b<0){
                    halt("Не удалось прочитать баланс.");
                    return;
                }

                if(cfg.pay
                    &&cfg.recipient.matches("[A-Za-z0-9_]{3,16}")
                    &&b>=1_000_000
                    &&b-1_000_000>=cfg.reserve
                ){
                    payBefore=b;
                    payPrompt=false;
                    paySuccess=false;

                    command("pay "+cfg.recipient+" 1kk");
                    set(State.PAY_WAIT,500,5000);
                    return;
                }

                if(b<1){
                    halt("Недостаточно монет для закупки.");
                    return;
                }

                command("ah search зелье невидимости");
                set(State.SCAN,800,12000);
            }

            case SCAN -> {
                if(g==null)return;

                if(!findInvisScreen(g)){
                    if(now+1000>expires)
                        halt("Не распознано окно невидимости.");
                    return;
                }

                long b=balance();

                if(b<0||!emptyInventorySlot()){
                    halt("Баланс или инвентарь недоступен.");
                    return;
                }

                Optional<Lot> best=lots(g).stream()
                    .filter(l->invis(l.stack)
                        &&l.price<=cfg.buy
                        &&l.price<=b)
                    .min(Comparator.comparingLong(Lot::price));

                if(best.isPresent()){
                    before=snapshot();
                    bought=false;
                    confirmSent=false;

                    click(g,best.get().slot,SlotActionType.PICKUP);

                    set(State.BUY_WAIT,300,7000);
                }else{
                    scanReport(g,b);

                    int refresh=button(
                        g,"обновить","обновление","refresh"
                    );

                    if(refresh<0){
                        halt("Кнопка обновления не распознана.");
                        return;
                    }

                    click(g,refresh,SlotActionType.PICKUP);
                    set(State.SCAN,cfg.delay,12000);
                }
            }

            case BUY_WAIT -> {
                if(g!=null&&Prices.clean(g.getTitle().getString())
                    .contains("подтвержден")
                ){
                    if(confirmSent)return;

                    int confirm=-1;
                    int end=g.getScreenHandler().getRows()*9;
                    boolean verified=false;

                    for(int i=0;i<end;i++){
                        ItemStack s=g.getScreenHandler()
                            .getSlot(i).getStack();

                        if(invis(s)){
                            long p=Prices.price(lines(s));

                            if(p>0&&p<=cfg.buy)
                                verified=true;
                        }

                        if(Prices.clean(s.getName().getString())
                            .contains("купить"))
                            confirm=i;
                    }

                    if(!verified||confirm<0){
                        halt("Не удалось проверить цену в подтверждении. Купи вручную.");
                        return;
                    }

                    confirmSent=true;

                    click(g,confirm,SlotActionType.PICKUP);
                    due=now+1000;
                    return;
                }

                if(bought){
                    int p=findNewPotion();

                    if(p<0)return;

                    purchasedSlot=p;
                    closeContainer();
                    set(State.SELECT,350,4000);
                }
            }

            case SELECT -> {
                if(g!=null)return;

                var inv=c.player.getInventory();

                if(purchasedSlot<0
                    ||!invis(inv.getStack(purchasedSlot))){
                    halt("Купленное зелье не найдено.");
                    return;
                }

                if(purchasedSlot>=9){
                    int h=-1;

                    for(int i=0;i<9;i++){
                        if(inv.getStack(i).isEmpty()){
                            h=i;
                            break;
                        }
                    }

                    if(h<0){
                        halt("Освободи слот хотбара.");
                        return;
                    }

                    c.interactionManager.clickSlot(
                        c.player.playerScreenHandler.syncId,
                        purchasedSlot,h,
                        SlotActionType.SWAP,c.player
                    );

                    purchasedSlot=h;
                    due=now+350;
                    return;
                }

                inv.setSelectedSlot(purchasedSlot);

                listed=false;
                full=false;
                sellSent=false;

                set(State.SELL_WAIT,400,6000);
            }

            case SELL_WAIT -> {
                if(!sellSent){
                    if(c.currentScreen!=null
                        ||c.player.getInventory().getSelectedSlot()
                            !=purchasedSlot
                        ||!invis(c.player.getMainHandStack())
                    ){
                        halt("Предмет в руке изменился.");
                        return;
                    }

                    command("ah sell "+cfg.sell);

                    sellSent=true;
                    due=now+350;
                    return;
                }

                if(listed){
                    say("Зелье выставлено за "+cfg.sell+".");
                    relistTried=false;

                    closeContainer();
                    set(State.OPEN,400,6000);

                }else if(full){

                    if(!cfg.relist||relistTried){
                        halt("Аукцион заполнен. Купленное зелье осталось в инвентаре.");
                        return;
                    }

                    relistTried=true;
                    ownOpened=false;

                    closeContainer();
                    command("ah");

                    set(State.RELIST_OPEN,600,5000);
                }
            }

            case RELIST_OPEN -> {
                if(g==null)return;

                int i=button(g,"перевыстав","relist");

                if(i>=0){
                    click(g,i,SlotActionType.PICKUP);
                    set(State.RELIST_WAIT,800,5000);
                    return;
                }

                int own=button(g,
                    "мои товары","мои лоты",
                    "ваши товары","ваши лоты"
                );

                if(own>=0&&!ownOpened){
                    ownOpened=true;
                    click(g,own,SlotActionType.PICKUP);
                    due=now+800;
                }else{
                    halt("Кнопка перевыставления не найдена.");
                }
            }

            case RELIST_WAIT -> {
                closeContainer();
                set(State.SELECT,400,5000);
            }

            case PAY_WAIT -> {
                long b=balance();

                if(paySuccess&&b>=0&&b<=payBefore-1_000_000){
                    set(State.OPEN,500,5000);
                    return;
                }

                if(payPrompt&&b==payBefore){
                    command("pay "+cfg.recipient+" 1kk");
                    set(State.PAY_CONFIRM,500,5000);
                }
            }

            case PAY_CONFIRM -> {
                long b=balance();

                if(paySuccess&&b>=0&&b<=payBefore-1_000_000)
                    set(State.OPEN,500,5000);
            }

            case PRICE_WAIT -> {
                if(g==null)return;

                List<Long> v=lots(g).stream()
                    .filter(l->same(quote,l.stack))
                    .map(Lot::price)
                    .sorted()
                    .toList();

                if(v.isEmpty()){
                    if(now+300<expires){
                        due=now+250;
                        return;
                    }

                    halt("Нет совпадающих лотов. Цена не определена.");
                    return;
                }

                lastPrice=Prices.recommendation(v,cfg.undercut);
                priceExpiry=now+60000;

                say(quote.getName().getString()
                    +" ×"+quote.getCount()
                    +" | лотов: "+v.size()
                    +" | min: "+v.getFirst()
                    +" | медиана: "+v.get(v.size()/2));

                say("Цена продажи: "+lastPrice
                    +". H — выставить (60 секунд).");

                closeContainer();
                state=State.IDLE;
            }

            default -> {}
        }
    }
}
