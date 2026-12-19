package triangle.black.Subfloor;

/** 矿脉/液体地面上的底置物流管变体：容量更小，但允许上方钻头开采、泵抽取。 */
public class SubfloorResourceDuct extends SubfloorDuct{
    public SubfloorResourceDuct(String name){
        super(name);
        health = 140;
        itemCapacity = SubfloorRules.resourceItemCap;
        liquidCapacity = SubfloorRules.resourceLiquidCap;
    }
}