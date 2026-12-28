package io.github.brooswitminecraft.dynamicfoliage.rollout;

import java.lang.reflect.Method;
import java.util.List;
import java.util.function.DoublePredicate;
import java.util.function.LongSupplier;

/** Optional dedicated-server adapter. Nothing links to the provider when it is absent. */
public final class FoliageRollout implements AutoCloseable {
    static final String FLAG="foliage-drag-enabled";
    static final String METRIC="foliage-tick-duration-ms";
    private static final String PACKAGE="io.github.brooswitminecraft.rollout.";
    private static final Choice FALLBACK=new Choice(true,null);
    record Choice(boolean enabled,DoublePredicate outcome){}
    interface Port extends AutoCloseable {
        Choice sample() throws ReflectiveOperationException;
        @Override void close() throws ReflectiveOperationException;
    }
    private Port port, retired;
    private final LongSupplier nanoTime;
    FoliageRollout(Port port,LongSupplier nanoTime){this.port=port;this.nanoTime=nanoTime;}
    public static FoliageRollout offline(){return new FoliageRollout(null,System::nanoTime);}
    /** Called only at dedicated-server startup; no SDK or key belongs to the gameplay mod. */
    public static FoliageRollout discover(String version){
        try{
            ClassLoader loader=FoliageRollout.class.getClassLoader();
            Class<?> server=Class.forName(PACKAGE+"server.ServerRollout",false,loader);
            Class<?> gateType=Class.forName(PACKAGE+"Gate",false,loader);
            Object gate=gateType.getConstructor(String.class,String.class,boolean.class,double.class)
                    .newInstance(FLAG,METRIC,true,1000.0);
            Object provider=server.getMethod("open",String.class,String.class,List.class)
                    .invoke(null,"dynamicfoliage",version,List.of(gate));
            // OFF returns the provider's SDK-free fallback, so there is no
            // reflection or clock-read cost in the ordinary drag tick.
            if(!server.isInstance(provider))return offline();
            try{return bind(provider,gate,loader,System::nanoTime);}
            catch(ReflectiveOperationException|RuntimeException|LinkageError failure){
                rethrowFatal(failure);
                try{server.getMethod("close").invoke(provider);}catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){rethrowFatal(ignored);}
                return offline();
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError absent){rethrowFatal(absent);return offline();}
    }
    static FoliageRollout bind(Object provider,Object gate,ClassLoader loader,LongSupplier clock)throws ReflectiveOperationException{
        Class<?> type=Class.forName(PACKAGE+"RolloutProvider",false,loader);
        Class<?> gateType=Class.forName(PACKAGE+"Gate",false,loader);
        Class<?> decision=Class.forName(PACKAGE+"Decision",false,loader);
        Method sample=type.getMethod("sample",gateType), enabled=decision.getMethod("enabled"), sampled=decision.getMethod("sampled"),
                record=decision.getMethod("record",double.class), close=type.getMethod("close");
        return new FoliageRollout(new Port(){
            @Override public Choice sample() throws ReflectiveOperationException{
                Object chosen=sample.invoke(provider,gate);
                boolean value=(Boolean)enabled.invoke(chosen);
                return new Choice(value,(Boolean)sampled.invoke(chosen)?duration->{
                    try{return (Boolean)record.invoke(chosen,duration);}
                    catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){rethrowFatal(ignored);return false;}
                }:null);
            }
            @Override public void close() throws ReflectiveOperationException{close.invoke(provider);}
        },clock);
    }
    public boolean active(){return port!=null;}
    /** Called only after local drag config and normal tick checks. Never measure fictional work. */
    public void run(Runnable drag,Runnable idle){
        Choice choice=FALLBACK;
        if(port!=null)try{choice=port.sample();}
        catch(ReflectiveOperationException|RuntimeException|LinkageError incompatible){
            rethrowFatal(incompatible);
            // SDK shutdown could wait on a worker. Retire it now and close
            // during the server lifecycle, never inside a level tick.
            retired=port;port=null;
        }
        long start=choice.outcome()!=null?nanoTime.getAsLong():0L;
        if(choice.enabled())drag.run();else idle.run();
        if(choice.outcome()!=null)choice.outcome().test((nanoTime.getAsLong()-start)/1.0e6);
    }
    @Override public void close(){
        Port old=port!=null?port:retired;port=retired=null;
        if(old!=null)try{old.close();}catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){rethrowFatal(ignored);}
    }
    private static void rethrowFatal(Throwable failure){
        Throwable cause=failure instanceof java.lang.reflect.InvocationTargetException wrapped?wrapped.getCause():failure;
        if(cause instanceof VirtualMachineError fatal)throw fatal;
    }
}
