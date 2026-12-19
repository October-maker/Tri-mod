package triangle.black.Subfloor;

import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.Vars;
import mindustry.type.Liquid;
import mindustry.world.modules.LiquidModule;

/**
 * 支持多液种同池、按液种独立限容的共享液体模块。
 * 每个液种的上限均由所属连通分量实时设置到 {@link #capPerType}。
 */
public class SharedLiquidModule extends LiquidModule{
    private float[] amounts = new float[Math.max(1, Vars.content == null ? 1 : Vars.content.liquids().size)];
    public float capPerType;

    private void ensure(int id){
        if(id >= amounts.length){
            float[] next = new float[Math.max(id + 1, amounts.length * 2)];
            System.arraycopy(amounts, 0, next, 0, amounts.length);
            amounts = next;
        }
    }

    public float capacity(){
        return capPerType;
    }

    @Override
    public float get(Liquid liquid){
        if(liquid == null) return 0f;
        int id = liquid.id;
        return id >= 0 && id < amounts.length ? amounts[id] : 0f;
    }

    @Override
    public void set(Liquid liquid, float amount){
        if(liquid == null) return;
        ensure(liquid.id);
        amounts[liquid.id] = Math.max(0f, Math.min(amount, capPerType));
    }

    @Override
    public void add(Liquid liquid, float amount){
        if(liquid == null || amount <= 0f || capPerType <= 0f) return;
        ensure(liquid.id);
        amounts[liquid.id] = Math.max(0f, Math.min(capPerType, amounts[liquid.id] + amount));
    }

    @Override
    public void remove(Liquid liquid, float amount){
        if(liquid == null) return;
        ensure(liquid.id);
        amounts[liquid.id] = Math.max(0f, amounts[liquid.id] - amount);
    }

    @Override
    public void handleFlow(Liquid liquid, float amount){
        add(liquid, amount);
    }

    @Override
    public void clear(){
        for(int i = 0; i < amounts.length; i++) amounts[i] = 0f;
    }

    @Override
    public Liquid current(){
        for(int i = 0; i < amounts.length; i++){
            if(amounts[i] > 0.0001f) return Vars.content.liquid(i);
        }
        return null;
    }

    @Override
    public float currentAmount(){
        Liquid cur = current();
        return cur == null ? 0f : get(cur);
    }

    @Override
    public void reset(Liquid liquid, float amount){
        clear();
        set(liquid, amount);
    }

    @Override
    public void each(LiquidModule.LiquidConsumer cons){
        int n = Math.min(amounts.length, Vars.content.liquids().size);
        for(int i = 0; i < n; i++){
            if(amounts[i] > 0.0001f) cons.accept(Vars.content.liquid(i), amounts[i]);
        }
    }

    @Override
    public float sum(LiquidModule.LiquidCalculator calc){
        float total = 0f;
        int n = Math.min(amounts.length, Vars.content.liquids().size);
        for(int i = 0; i < n; i++){
            if(amounts[i] > 0.0001f) total += calc.get(Vars.content.liquid(i), amounts[i]);
        }
        return total;
    }

    @Override
    public void checkArrayCapacity(int size){
        ensure(size - 1);
    }

    @Override
    public void updateFlow(){
    }

    @Override
    public void stopFlow(){
    }

    @Override
    public float getFlowRate(Liquid liquid){
        return 0f;
    }

    @Override
    public boolean hasFlowLiquid(Liquid liquid){
        return false;
    }

    @Override
    public void write(Writes write){
        int count = 0;
        int n = Math.min(amounts.length, Vars.content.liquids().size);
        for(int i = 0; i < n; i++) if(amounts[i] > 0.0001f) count++;
        write.s(count);
        for(int i = 0; i < n; i++){
            if(amounts[i] > 0.0001f){
                write.s(i);
                write.f(amounts[i]);
            }
        }
    }

    @Override
    public void read(Reads read, boolean legacy){
        clear();
        int count = read.s() & 0xFFFF;
        for(int i = 0; i < count; i++){
            int id = read.s() & 0xFFFF;
            float amount = read.f();
            ensure(id);
            amounts[id] = Math.max(0f, Math.min(amount, capPerType));
        }
    }

    @Override
    public void read(Reads read){
        read(read, false);
    }
}