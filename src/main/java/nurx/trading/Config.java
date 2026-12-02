package nurx.trading;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import java.nio.file.*;
final class Config {
    long buy=30000,sell=60000,reserve=100000,undercut=1;
    int delay=400;
    boolean relist=true,pay=false;
    String recipient="";
    private static final Path FILE=FabricLoader.getInstance().getConfigDir().resolve("nurx-trading.json");
    private static final Gson GSON=new GsonBuilder().setPrettyPrinting().create();
    static Config load(){try{Config c=GSON.fromJson(Files.readString(FILE),Config.class);if(c!=null){c.validate();return c;}}catch(Exception ignored){}return new Config();}
    void validate(){buy=Math.max(1,buy);sell=Math.max(1,sell);reserve=Math.max(0,reserve);undercut=Math.max(0,undercut);delay=Math.max(300,Math.min(10000,delay));if(recipient==null)recipient="";}
    void save(){validate();try{Files.createDirectories(FILE.getParent());Path tmp=FILE.resolveSibling(FILE.getFileName()+".tmp");Files.writeString(tmp,GSON.toJson(this));Files.move(tmp,FILE,StandardCopyOption.REPLACE_EXISTING);}catch(Exception e){System.err.println("NurX config: "+e);}}
}
