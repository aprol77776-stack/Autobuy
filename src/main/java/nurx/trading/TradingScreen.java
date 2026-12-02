package nurx.trading;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import java.util.function.Consumer;
final class TradingScreen extends Screen {
    private final TradingClient mod; private final Config c=TradingClient.cfg;
    private int x,y,w;
    TradingScreen(TradingClient mod){super(Text.literal("NurX Trading"));this.mod=mod;}
    @Override protected void init(){
        w=Math.min(330,width-16);x=(width-w)/2;y=Math.max(5,(height-244)/2);
        button(x+10,y+26,w-20,20,mod.active()?"AutoBuyInvis: ON":"AutoBuyInvis: OFF",b->{mod.toggle();b.setMessage(Text.literal(mod.active()?"AutoBuyInvis: ON":"AutoBuyInvis: OFF"));});
        field(y+52,""+c.buy,s->c.buy=Prices.setting(s,c.buy,1,1_000_000_000));
        field(y+76,""+c.sell,s->c.sell=Prices.setting(s,c.sell,1,1_000_000_000));
        field(y+100,""+c.delay,s->c.delay=(int)Prices.setting(s,c.delay,300,10000));
        field(y+124,""+c.reserve,s->c.reserve=Prices.setting(s,c.reserve,0,1_000_000_000));
        field(y+148,c.recipient,s->c.recipient=s.trim());
        field(y+172,""+c.undercut,s->c.undercut=Prices.setting(s,c.undercut,0,1_000_000));
        int half=(w-24)/2;
        button(x+10,y+196,half,20,"Relist: "+(c.relist?"ON":"OFF"),b->{c.relist=!c.relist;c.save();b.setMessage(Text.literal("Relist: "+(c.relist?"ON":"OFF")));});
        button(x+14+half,y+196,half,20,"AutoPay: "+(c.pay?"ON":"OFF"),b->{c.pay=!c.pay;c.save();b.setMessage(Text.literal("AutoPay: "+(c.pay?"ON":"OFF")));});
        button(x+10,y+220,w-20,18,"Сохранить и закрыть",b->close());
    }
    private void field(int yy,String value,Consumer<String> save){var t=new TextFieldWidget(textRenderer,x+w/2,yy,w/2-10,20,Text.literal("Настройка"));t.setMaxLength(32);t.setText(value);t.setChangedListener(s->{save.accept(s);c.save();});addDrawableChild(t);}
    private void button(int xx,int yy,int ww,int hh,String s,ButtonWidget.PressAction a){addDrawableChild(ButtonWidget.builder(Text.literal(s),a).dimensions(xx,yy,ww,hh).build());}
    @Override public void close(){c.save();if(client!=null)client.setScreen(null);}
    @Override public boolean shouldPause(){return false;}
    @Override public void render(DrawContext ctx,int mx,int my,float delta){
        ctx.fill(0,0,width,height,0x990A0713);ctx.fill(x,y,x+w,y+244,0xDD242132);ctx.fill(x,y,x+w,y+2,0xFFB59CFF);
        ctx.drawTextWithShadow(textRenderer,"NurX Trading  •  1.21.11",x+10,y+10,0xFFE3D6FF);
        String[] labels={"Покупка до","Продажа","Обновление, мс","Резерв монет","Ник получателя","Снижение цены"};for(int i=0;i<labels.length;i++)ctx.drawTextWithShadow(textRenderer,labels[i],x+10,y+58+24*i,0xFFE1DAEB);
        super.render(ctx,mx,my,delta);
    }
}
