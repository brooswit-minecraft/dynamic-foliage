package io.github.brooswitminecraft.dynamicfoliage.probe;

import com.launchdarkly.sdk.server.*;
import com.launchdarkly.sdk.server.integrations.FileData;
import com.launchdarkly.sdk.server.interfaces.DataSourceStatusProvider.State;
import io.github.brooswitminecraft.rollout.Gate;
import io.github.brooswitminecraft.rollout.server.ServerRollout;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.neoforged.fml.ModList;
import org.joml.Vector3d;
import java.lang.reflect.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.function.LongSupplier;

/** Test-only real Sable lane witness, SDK receiver is synthetic loopback. */
final class RolloutGroup implements FoliageProbe.Group {
    private int phase,ticks,round,maxSlowed,maxPoints;
    private Lane air,leaf;
    private Field rollout;
    private Class<?> bridge,settings;
    private Object localConfig;
    private Method update,set;
    private Path flagFile;
    private final String[] phases={"off","true","false","local-off"};
    private static final String CONTEXT="00000000-0000-4000-8000-00000000000";
    static void check(boolean b,String message){if(!b)throw new IllegalStateException(message);}
    private void initialize()throws Exception {
        Class<?> drag=Class.forName("io.github.brooswitminecraft.dynamicfoliage.sable.FoliageDrag");
        bridge=Class.forName("io.github.brooswitminecraft.dynamicfoliage.rollout.FoliageRollout");
        settings=Class.forName("io.github.brooswitminecraft.dynamicfoliage.FoliageSettings");
        rollout=drag.getDeclaredField("rollout");rollout.setAccessible(true);
        check(ModList.get().isLoaded("minecraftrolloutprovider")&&ModList.get().isLoaded("sickosobservability"),"provider and observer actual co-install");
        check(Class.forName("io.github.brooswitminecraft.rollout.server.ServerRollout",false,drag.getClassLoader())==ServerRollout.class,"consumer sees exact provider class");
        check(!(Boolean)bridge.getMethod("active").invoke(rollout.get(null)),"no real config, actual default OFF");
        Field field=settings.getDeclaredField("DRAG_ENABLED");field.setAccessible(true);localConfig=field.get(null);
        set=Arrays.stream(localConfig.getClass().getMethods()).filter(m->m.getName().equals("set")&&m.getParameterCount()==1).findFirst().orElseThrow();
        update=settings.getDeclaredMethod("update",boolean.class);update.setAccessible(true);
        FoliageProbe.result("rollout-coinstall","{\"provider\":true,\"observer\":true,\"defaultOff\":true}");
    }
    private void select() throws Exception {
        bridge.getMethod("close").invoke(rollout.get(null));if(flagFile!=null){Files.deleteIfExists(flagFile);flagFile=null;}
        if(round==0){rollout.set(null,bridge.getMethod("offline").invoke(null));return;}
        int variation=round==2?1:0;
        String key="foliage-drag-enabled",metric="foliage-tick-duration-ms";
        Gate gate=new Gate(key,metric,true,1000);
        flagFile=Files.createTempFile("foliage-native-synthetic",".json");
        Files.writeString(flagFile,"{\"flags\":{\""+key+"\":{\"key\":\""+key+"\",\"version\":1,\"on\":true,\"prerequisites\":[],\"targets\":[],\"contextTargets\":[],\"rules\":[],\"fallthrough\":{\"variation\":"+variation+"},\"offVariation\":1,\"variations\":[true,false],\"trackEvents\":true}}}");
        int port=Integer.parseInt(System.getProperty("foliage.rollout.proof.port"));
        String endpoint="http://127.0.0.1:"+port;
        LDClient sdk=new LDClient("sdk-native-synthetic-only",new LDConfig.Builder().diagnosticOptOut(true).logging(Components.noLogging()).startWait(Duration.ofSeconds(2))
            .events(Components.sendEvents().capacity(128).allAttributesPrivate(true))
            .dataSource(FileData.dataSource().filePaths(flagFile))
            .serviceEndpoints(Components.serviceEndpoints().streaming(endpoint).polling(endpoint).events(endpoint)).build());
        check(sdk.getDataSourceStatusProvider().waitFor(State.VALID,Duration.ofSeconds(3)),"synthetic data ready");
        var ctor=ServerRollout.class.getDeclaredConstructor(LDClient.class,String.class,List.class,LongSupplier.class);ctor.setAccessible(true);
        Object provider=ctor.newInstance(sdk,CONTEXT+(round+1),List.of(gate),(LongSupplier)System::nanoTime);
        Method bind=bridge.getDeclaredMethod("bind",Object.class,Object.class,ClassLoader.class,LongSupplier.class);bind.setAccessible(true);
        rollout.set(null,bind.invoke(null,provider,gate,bridge.getClassLoader(),(LongSupplier)System::nanoTime));
        check((Boolean)bridge.getMethod("active").invoke(rollout.get(null)),"actual reflection bridge active");
        if(round==3){set.invoke(localConfig,false);update.invoke(null,false);}
    }
    private void clean()throws Exception {
        bridge.getMethod("close").invoke(rollout.get(null));rollout.set(null,bridge.getMethod("offline").invoke(null));
        if(flagFile!=null)Files.deleteIfExists(flagFile);
        if(round==3){set.invoke(localConfig,true);update.invoke(null,false);}
    }
    private void next(){phase++;ticks=0;}
    private Lane lane(String name,int z){return new Lane(name,new Vector3d(0,108,z),new Vector3d(10,0,0),new Vector3d(),0,new Vector3d(1.5,.75,1),1000);}
    @Override public boolean before(ServerLevel level){
        try{
            ticks++;
            switch(phase){
                case 0 -> {initialize();level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,level.getServer());Ground.keepLoaded(level,-16,-16,47,47);next();}
                case 1 -> {if(Ground.loaded(level,-16,-16,47,47)){Ground.fill(level,3,80,11,24,112,20,Ground.LEAVES);next();}else check(ticks<1200,"test terrain loaded");}
                case 2 -> {
                    if(ticks==40){select();maxSlowed=maxPoints=0;air=lane("air",0);leaf=lane("leaf",16);air.add(level);leaf.add(level);next();}
                }
                case 3 -> {if(air.ready()&&leaf.ready()){air.launch(level);leaf.launch(level);next();}else check(ticks<200,"actual Sable bodies became active");}
                case 4 -> {
                    var m=Inside.describe(level);maxSlowed=Math.max(maxSlowed,m.getOrDefault("slowed",0));maxPoints=Math.max(maxPoints,m.getOrDefault("points",0));
                    if(ticks==30){
                        double a=air.linear().x,l=leaf.linear().x;
                        boolean enabled=round<2;
                        check(a>8&&l>5,"real forward motion");
                        check(enabled?a-l>.3:Math.abs(a-l)<.15,"expected actual leaf drag, not skipped feature latency");
                        check(enabled?maxSlowed>0&&maxPoints>0:maxSlowed==0&&maxPoints==0,"actual overlap/contact work matched flag and local config");
                        FoliageProbe.result("rollout."+phases[round],String.format(Locale.ROOT,"{\"air\":%.4f,\"leaf\":%.4f,\"slowed\":%d,\"points\":%d}",a,l,maxSlowed,maxPoints));
                        air.remove(level);leaf.remove(level);clean();
                        if(++round==phases.length){Ground.release(level,-16,-16,47,47);return true;}
                        phase=2;ticks=0;
                    }
                }
                default -> throw new IllegalStateException("phase");
            }
            return false;
        }catch(Exception failure){throw new IllegalStateException("native rollout probe",failure);}
    }
}
