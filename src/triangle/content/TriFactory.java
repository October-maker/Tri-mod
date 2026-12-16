package triangle.content;

import arc.Core;
import arc.graphics.Color;
import mindustry.content.Items;
import mindustry.content.Liquids;
import mindustry.content.Fx;
import mindustry.graphics.Layer;
import mindustry.type.Category;
import mindustry.type.ItemStack;
import mindustry.type.Liquid;
import mindustry.type.LiquidStack;
import mindustry.world.blocks.heat.HeatProducer;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.production.HeatCrafter;
import mindustry.world.draw.DrawBubbles;
import mindustry.world.draw.DrawDefault;
import mindustry.world.draw.DrawBlock;
import mindustry.world.draw.DrawFlame;
import mindustry.world.draw.DrawGlowRegion;
import mindustry.world.draw.DrawLiquidTile;
import mindustry.world.draw.DrawMulti;
import mindustry.world.draw.DrawRegion;
import triangle.black.MRFactory.MultiRecipeFactory;
import triangle.black.MRFactory.Recipe;
import triangle.black.MRFactory.StackedMultiRecipeFactory;

import static mindustry.type.ItemStack.with;

/**
 * 三角模组的工厂方块注册表。
 *
 * <p>普通工厂只在此创建空实例，具体数值与配方由
 * {@code assets/content/blocks/factory/**} 下的同名 JSON 覆盖；
 * 多配方工厂（{@link MultiRecipeFactory}）的配方则在 {@link #load()} 内用 Java 声明。
 * 石油化工线已拆分到 {@link TriOilFactory}，由 {@link #load()} 调用其 {@code load()}；
 * 基础集成电路（芯片）两步产线也在本类内声明。
 */
public class TriFactory {

    // ---- 常规单配方工厂（物品/液体加工） ----
    public static GenericCrafter
            electrolyticCell,oxygenReductionFurnace,IExtractor,IodinationPurificationFurnace,bauxiteElectrolyticCell,VBlastFurnace,VBlastFurnaceBlowing,VacuumAluminothermicGenerator,CoSulfationRoaster,
            FeBlastFurnace,TiRollingMill,SCombustionVessel,AcidReactionKettle,AcidResistantHeater,saltDistillationFurnace,SaltMixingPool,CuElectrolyticRefiningPool,NickelDiaphragmElectrolyzer,CopperConcentrator,CoElectrolyticCell,
            CrThermiteReactionChamber,armoredSinteringFurnace,Condenser;

    // ---- 热量相关工厂（产热 / 耗热） ----
    public static HeatProducer SAbsorptionTower,FeMixingPool;
    public static HeatCrafter GreenVitriolRoastingFurnace,electricArcFurnaceFluidizedBedReactor,SiReductionFurnace,sandRefiningPool;

    // ---- 氮化工线 ----
    public static GenericCrafter NCollector,NCatalyticChamber,NOxidationPlantGroup,NAbsorptionTower,NClMixedPool,ExplosiveMixer;

    // 石油化工线工厂位于 TriOilFactory，由 load() 单独注册。

    // ---- 多配方工厂（配方在 Java 中声明） ----
    public static MultiRecipeFactory BulletFactory,liquidFillingMachine,liquidPourer,WSteelMixingFurnace,WCarbideFurnace,alkalineElectrolyzer;
    public static MultiRecipeFactory boiler;
    // ---- 基础集成电路（芯片）生产线 ----
    public static MultiRecipeFactory waferFabricationPlant,lithographyFab;

    /** 创建全部工厂方块并声明多配方工厂的配方（由 {@code triangle.loadContent()} 调用）。 */
    public static void load(){
        oxygenReductionFurnace = new GenericCrafter("oxygenReductionFurnace");
        electrolyticCell = new GenericCrafter("electrolyticCell");
        IExtractor = new GenericCrafter("IExtractor");
        IodinationPurificationFurnace = new GenericCrafter("IodinationPurificationFurnace");
        bauxiteElectrolyticCell = new GenericCrafter("bauxiteElectrolyticCell");
        VBlastFurnace = new GenericCrafter("VBlastFurnace");
        VBlastFurnaceBlowing = new GenericCrafter("VBlastFurnaceBlowing");
        VacuumAluminothermicGenerator = new GenericCrafter("VacuumAluminothermicGenerator");
        FeBlastFurnace = new GenericCrafter("FeBlastFurnace");
        TiRollingMill = new GenericCrafter("TiRollingMill");
        SCombustionVessel = new GenericCrafter("SCombustionVessel");
        SAbsorptionTower = new HeatProducer("SAbsorptionTower");
        FeMixingPool = new HeatProducer("FeMixingPool");
        GreenVitriolRoastingFurnace = new HeatCrafter("GreenVitriolRoastingFurnace");
        AcidReactionKettle = new GenericCrafter("AcidReactionKettle");
        AcidResistantHeater = new GenericCrafter("AcidResistantHeater");
        electricArcFurnaceFluidizedBedReactor = new HeatCrafter("electricArcFurnaceFluidizedBedReactor");
        SiReductionFurnace = new HeatCrafter("SiReductionFurnace");

        // 氮化工线
        NCollector = new GenericCrafter("NCollector");
        NCatalyticChamber = new GenericCrafter("NCatalyticChamber");
        NOxidationPlantGroup = new GenericCrafter("NOxidationPlantGroup");
        NAbsorptionTower = new GenericCrafter("NAbsorptionTower");
        NClMixedPool = new GenericCrafter("NClMixedPool");
        ExplosiveMixer = new GenericCrafter("ExplosiveMixer");

        CuElectrolyticRefiningPool = new GenericCrafter("CuElectrolyticRefiningPool");
        SaltMixingPool = new GenericCrafter("SaltMixingPool");
        saltDistillationFurnace = new GenericCrafter("saltDistillationFurnace");
        sandRefiningPool = new HeatCrafter("sandRefiningPool");
        NickelDiaphragmElectrolyzer = new GenericCrafter("NickelDiaphragmElectrolyzer");
        CoSulfationRoaster = new GenericCrafter("CoSulfationRoaster");
        CopperConcentrator = new GenericCrafter("CopperConcentrator");
        CoElectrolyticCell = new GenericCrafter("CoElectrolyticCell");
        CrThermiteReactionChamber = new GenericCrafter("CrThermiteReactionChamber");
        armoredSinteringFurnace = new GenericCrafter("armoredSinteringFurnace");
        Condenser = new GenericCrafter("Condenser");

        // ---- 多配方工厂 ----
        // 碱电解池：原先由 alkalineElectrolyzer.json（单配方 GenericCrafter）定义，
        // 现转为 MRF，方块数值与配方全部在 Java 中声明（同名 JSON 已删除）。
        // 配方顺序即面板显示顺序：①原盐水电解 ②高效电解水。
        alkalineElectrolyzer = new MultiRecipeFactory("alkalineElectrolyzer"){{
            size = 4;
            health = 120;
            itemCapacity = 40;
            liquidCapacity = 120;
            rotate = true;
            squareSprite = true;
            buildCostMultiplier = 0.8f;
            researchCostMultiplier = 0.75f;
            // 两路液体输出方向（与原 JSON 的 "liquidOutputDirections":[1,3] 一致）
            liquidOutputDirections = new int[]{1, 3};
            updateEffect = Fx.none;
            requirements(Category.crafting, with(
                    TriItems.Cu, 35,
                    TriItems.TiAlloy, 45,
                    TriItems.FeSteel, 45,
                    TriItems.Ni, 12,
                    TriItems.Ti, 10
            ));
            drawer = new DrawMulti(
                    new DrawRegion(){{ suffix = "-bottom"; }},
                    new DrawLiquidTile(){{
                        padding = 4f;
                        drawLiquid = TriLiquids.salineWater;
                    }},
                    new DrawLiquidTile(){{
                        padding = 4f;
                        drawLiquid = Liquids.water;
                    }},
                    new DrawBubbles(Color.valueOf("FFFFFF")){{
                        sides = 10;
                        recurrence = 6f;
                        spread = 4f;
                        radius = 1.5f;
                        amount = 10;
                    }},
                    new DrawRegion()
            );
            recipes.add(new Recipe(){{
                inputLiquid.add(new LiquidStack(TriLiquids.salineWater, 0.6f));
                outputLiquid.add(new LiquidStack(TriLiquids.Cl, 0.3f));
                outputLiquid.add(new LiquidStack(Liquids.hydrogen, 0.4f));
                outputItem.add(new ItemStack(TriItems.NaOH, 10));
                craftTime = 60f;
                powerUse = 4f;
            }});
            recipes.add(new Recipe(){{
                inputLiquid.add(new LiquidStack(Liquids.water, 3.0f));
                outputLiquid.add(new LiquidStack(Liquids.ozone, 1.5f));
                outputLiquid.add(new LiquidStack(Liquids.hydrogen, 1.0f));
                craftTime = 60f;
                powerUse = 12.4f;
            }});
        }};
        WCarbideFurnace = new MultiRecipeFactory("WCarbideFurnace"){{
            size = 3;
            health = 120;
            itemCapacity = 40;
            squareSprite = true;
            drawArrow = false;
            researchCostMultiplier = 0.75f;
            buildCostMultiplier = 0.8f;
            drawer = new DrawMulti(
                    new DrawDefault(),
                    glow("FFFFFF99"),
                    new DrawFlame()
            );
            updateEffect = Fx.none;
            requirements(Category.crafting, with(
                    TriItems.Cu, 15,
                    Items.graphite, 35,
                    TriItems.FeSteel, 15,
                    TriItems.MonocrystallineSi, 18
            ));
            recipes.add(new Recipe(){{
                inputItem.add(new ItemStack(Items.tungsten, 6));
                inputItem.add(new ItemStack(Items.coal, 3));
                outputItem.add(new ItemStack(TriItems.WC, 10));
                craftTime = 60f;
                powerUse = 4f;
            }});
            // 使用原版碳化物作为中间产物，避免与模组 WC 的命名/定义争议。
            recipes.add(new Recipe(){{
                inputItem.add(new ItemStack(Items.tungsten, 6));
                inputItem.add(new ItemStack(Items.coal, 3));
                outputItem.add(new ItemStack(Items.carbide, 5));
                craftTime = 60f;
                powerUse = 4f;
            }});
        }};
        WSteelMixingFurnace = new MultiRecipeFactory("WSteelMixingFurnace"){{
            size = 5;
            health = 120;
            itemCapacity = 40;
            squareSprite = true;
            drawArrow = false;
            researchCostMultiplier = 0.75f;
            buildCostMultiplier = 0.8f;
            drawer = new DrawMulti(
                    new DrawDefault(),
                    glow("FFFFFF99"),
                    new DrawFlame()
            );
            updateEffect = Fx.none;
            requirements(Category.crafting, with(
                    TriItems.Cu, 20,
                    TriItems.TiAlloy, 45,
                    TriItems.FeSteel, 25,
                    TriItems.MonocrystallineSi, 18
            ));
            recipes.add(new Recipe(){{
                inputItem.add(new ItemStack(TriItems.WC, 10));
                inputItem.add(new ItemStack(TriItems.Co, 4));
                outputItem.add(new ItemStack(TriItems.WSteel, 10));
                craftTime = 60f;
                powerUse = 4f;
            }});
            // 使用原版碳化物作为中间产物，避免与模组 WC 的命名/定义争议。
            recipes.add(new Recipe(){{
                inputItem.add(new ItemStack(Items.carbide, 5));
                inputItem.add(new ItemStack(TriItems.Co, 4));
                outputItem.add(new ItemStack(TriItems.WSteel, 10));
                craftTime = 60f;
                powerUse = 4f;
            }});
        }};
        // 弹药加工厂
        BulletFactory = new MultiRecipeFactory("BulletFactory"){{
            size = 4;
            health = 20;
            itemCapacity = 20;
            liquidCapacity = 20;
            stackLimit = 3;
            rotate = false;
            drawArrow = false;//是否显示箭头
            requirements(Category.crafting, with(TriItems.Cu,10,TriItems.TiAlloy,30,TriItems.FeSteel,20,TriItems.MonocrystallineSi,10));
            drawer = new DrawMulti(new DrawDefault(), new DrawFlame(Color.valueOf("E58760")));
            recipes.add(
                    // 说明：powerUse 单位为“每 tick（1/60 秒）”，每秒消耗 = powerUse × 60（如 20f/60f = 20/秒）
                    // 破甲弹 LHEAT：铜 + 钢 + TNT
                    new Recipe() {{
                        inputItem.add(new ItemStack(TriItems.Cu, 2));
                        inputItem.add(new ItemStack(TriItems.FeSteel,1));
                        inputItem.add(new ItemStack(TriItems.TNT,1));
                        outputItem.add(new ItemStack(TriItems.LHEAT, 4));
                        craftTime = 15f;
                        powerUse = 20f/60f;
                    }},
                    // 铝热剂：铝土矿 + 钢 + 氧化铁
                    new Recipe() {{
                        inputItem.add(new ItemStack(TriItems.bauxite, 1));
                        inputItem.add(new ItemStack(TriItems.FeSteel,1));
                        inputItem.add(new ItemStack(TriItems.Fe2O3,3));
                        outputItem.add(new ItemStack(TriItems.thermite, 6));
                        craftTime = 10f;
                        powerUse = 10f/60f;
                    }},
                    // 钨芯弹：钨钢 + 镍（需研究）
                    new Recipe() {{
                        inputItem.add(new ItemStack(TriItems.WSteel,2));
                        inputItem.add(new ItemStack(TriItems.Ni,1));
                        outputItem.add(new ItemStack(TriItems.WBullet,3));
                        craftTime = 60f;
                        powerUse = 1f;
                        requiresResearch = true;
                        unlockCondition = Recipe.tech(TriItems.WSteel);
                        unlockConditionText = Core.bundle.get("tri.recipe.unlock.manufactureWSteel");
                    }},
                    // 碎甲弹 LHESH：聚乙烯 + 钢 + TNT
                    new Recipe() {{
                        inputItem.add(new ItemStack(TriItems.PE,2));
                        inputItem.add(new ItemStack(TriItems.FeSteel,4));
                        inputItem.add(new ItemStack(TriItems.TNT,6));
                        outputItem.add(new ItemStack(TriItems.LHESH,4));
                        craftTime = 30f;
                        powerUse = 30f/60f;
                    }}
            );
            recipes.add(
                    // 碎甲弹 BHE：钢 + TNT（需研究）
                    new Recipe() {{
                        inputItem.add(new ItemStack(TriItems.FeSteel,5));
                        inputItem.add(new ItemStack(TriItems.TNT,12));
                        outputItem.add(new ItemStack(TriItems.BHE,1));
                        craftTime = 60f;
                        powerUse = 120f/60f;
                        requiresResearch = true;
                    }},
                    // 破甲弹 BHEAT：铜 + 钢 + TNT
                    new Recipe() {{
                        inputItem.add(new ItemStack(TriItems.Cu, 5));
                        inputItem.add(new ItemStack(TriItems.FeSteel,4));
                        inputItem.add(new ItemStack(TriItems.TNT,6));
                        outputItem.add(new ItemStack(TriItems.BHEAT, 1));
                        craftTime = 90f;
                        powerUse = 220f/60f;
                        requiresResearch = true;
                    }},
                    // 碎甲弹 LHESH：聚乙烯 + 钢 + TNT
                    new Recipe() {{
                        inputItem.add(new ItemStack(TriItems.PE,4));
                        inputItem.add(new ItemStack(TriItems.FeSteel,4));
                        inputItem.add(new ItemStack(TriItems.TNT,6));
                        outputItem.add(new ItemStack(TriItems.BHESH,1));
                        craftTime = 90f;
                        powerUse = 180f/60f;
                        requiresResearch = true;
                    }}
            );
        }};
        // 液体装罐器：水/卤水 + 玻璃 → 对应桶装物品
        liquidFillingMachine = new MultiRecipeFactory("liquidFillingMachine"){{
            size = 3;
            health = 50;
            itemCapacity = 40;
            liquidCapacity = 120;
            stackLimit = 5;
            rotate = false;
            drawArrow = false;
            verticalStackPanels = true;
            requirements(Category.crafting, with(TriItems.Cu,10,TriItems.TiAlloy,10,TriItems.FeSteel,20,Items.metaglass,10));
            drawer = new DrawMulti(
                    new DrawDefault(),
                    new DrawGlowRegion(){{
                        suffix = "-glow";
                        color = Color.valueOf("FFFFFF99");
                        layer = Layer.blockAdditive;
                    }}
            );
            recipes.add(
                    new Recipe() {{
                        inputItem.add(new ItemStack(Items.metaglass, 2));
                        inputLiquid.add(new LiquidStack(Liquids.water, 1));
                        outputItem.add(new ItemStack(TriItems.barrel, 5));
                        craftTime = 60f;
                        powerUse = 12f/60f;
                    }}, // water
                new Recipe() {{
                    inputItem.add(new ItemStack(Items.metaglass, 2));
                    inputLiquid.add(new LiquidStack(TriLiquids.salineWater, 1));
                    outputItem.add(new ItemStack(TriItems.saltwaterBucket, 5));
                    craftTime = 60f;
                    powerUse = 12f/60f;
                }}
            );
        }};
        // 液体排倒器：桶装物品 → 对应液体，与装罐器互为逆过程
        liquidPourer = new MultiRecipeFactory("liquidPourer"){{
            size = 3;
            health = 50;
            itemCapacity = 40;
            liquidCapacity = 120;
            stackLimit = 5;
            rotate = false;
            drawArrow = false;
            verticalStackPanels = true;
            requirements(Category.crafting, with(TriItems.Cu,10,TriItems.TiAlloy,10,TriItems.FeSteel,15,Items.metaglass,15));
            drawer = new DrawMulti(
                    new DrawDefault(),
                    new DrawGlowRegion(){{
                        suffix = "-glow";
                        color = Color.valueOf("FFFFFF99");
                        layer = Layer.blockAdditive;
                    }}
            );
            recipes.add(
                    new Recipe() {{
                        inputItem.add(new ItemStack(TriItems.barrel, 5));
                        outputLiquid.add(new LiquidStack(Liquids.water, 1));
                        craftTime = 60f;
                        powerUse = 7f/60f;
                    }}, // water
                    new Recipe() {{
                        inputItem.add(new ItemStack(TriItems.saltwaterBucket, 5));
                        outputLiquid.add(new LiquidStack(TriLiquids.salineWater, 1));
                        craftTime = 60f;
                        powerUse = 7f/60f;
                    }}
            );
        }};
        // 锅炉：燃烧油品加热水生成蒸汽；最后一条为需要外部热量的纯水蒸发配方。
        // 热量需求 heatRequirement 单位与 HeatCrafter 一致，recipeMaxEfficiency 为超供热的效率上限。
        boiler = new MultiRecipeFactory("boiler"){{
            size = 5;
            health = 67;
            itemCapacity = 50;
            rotate = false;
            drawArrow = false;
            liquidCapacity = 320;
            requirements(Category.crafting , with(TriItems.TiAlloy,125,TriItems.FeSteel,105,TriItems.Cu,60,TriItems.MonocrystallineSi,30));
            drawer = new DrawMulti(
                    new DrawDefault(),
                    new DrawFlame()
            );
            recipes.add(
                    new Recipe() {{
                        inputLiquid.add(new LiquidStack(TriLiquids.oilGasoline,0.45f));
                        inputLiquid.add(new LiquidStack(Liquids.water,5.18f));
                        outputLiquid.add(new LiquidStack(TriLiquids.steam,5.18f));
                        craftTime = 60f;
                        powerUse = 105f/60f;
                    }},
                    new Recipe() {{
                        inputLiquid.add(new LiquidStack(TriLiquids.oilKerosene,0.36f));
                        inputLiquid.add(new LiquidStack(Liquids.water,4.15f));
                        outputLiquid.add(new LiquidStack(TriLiquids.steam,4.15f));
                        craftTime = 60f;
                        powerUse = 105f/60f;
                    }},
                    new Recipe() {{
                        inputLiquid.add(new LiquidStack(TriLiquids.oilDiesel,0.4f));
                        inputLiquid.add(new LiquidStack(Liquids.water,4.92f));
                        outputLiquid.add(new LiquidStack(TriLiquids.steam,4.92f));
                        craftTime = 60f;
                        powerUse = 105f/60f;
                    }},
                    new Recipe() {{
                        inputLiquid.add(new LiquidStack(TriLiquids.oilHeavy,0.5f));
                        inputLiquid.add(new LiquidStack(Liquids.water,5.38f));
                        outputLiquid.add(new LiquidStack(TriLiquids.steam,5.38f));
                        craftTime = 60f;
                        powerUse = 105f/60f;
                    }}
            );
            recipes.add(
                    new Recipe() {{
                        inputLiquid.add(new LiquidStack(Liquids.water,5.0f));
                        outputLiquid.add(new LiquidStack(TriLiquids.steam,5.0f));
                        craftTime = 60f;
                        powerUse = 105f/60f;
                        heatRequirement = 50f;
                        heatEnabled = true;
                        recipeMaxEfficiency = 2f;
                        //heatOutput = 3;
                    }}
//                    new Recipe() {{
//                        inputLiquid.add(new LiquidStack(Liquids.oil,5.0f));
//                        outputLiquid.add(new LiquidStack(TriLiquids.steam,5.0f));
//                        heatRequirement = 20f;
//                        heatEnabled = true;
//                        heatOutput = 5;
//                    }}
            );
        }};
        // ---- 已停用的旧方案（保留作配方数值参考，未注册进游戏） ----
        // 原“综合加工厂”草案：把碘化提纯、铝电解、钒渣冶炼等工序合并到一台 7×7 工厂中。
        // 因数值与工序耦合过强、维护困难而停用，后续若恢复可参考下方配方。
//        ComprehensiveProcessingFactory = new MultiRecipeFactory("ComprehensiveProcessingFactory"){{
//            size = 7;
//            health = 30;
//            itemCapacity = 850;
//            liquidCapacity = 500;
//            requirements(Category.crafting, with(TriItems.Cu,50,TriItems.TiAlloy,80,TriItems.FeSteel,30,TriItems.Ni,45,TriItems.chip4004,25));
//            recipes.add(
//                    new Recipe() {{
//                        inputItem.add(new ItemStack(Items.titanium, 15));
//                        outputItem.add(new ItemStack(TriItems.Ti, 13));
//                        craftTime = 60;
//                        powerUse = 320;
//                    }},//IodinationPurificationFurnace
//                    new Recipe() {{
//                        inputItem.add(new ItemStack(TriItems.bauxite, 20));
//                        outputItem.add(new ItemStack(TriItems.Al, 12));
//                        outputLiquid.add(new LiquidStack(Liquids.ozone, 0.8f));
//                        craftTime = 60;
//                        powerUse = 480;
//                    }},//bauxiteElectrolyticCell
//                    new Recipe() {{
//                        inputItem.add(new ItemStack(TriItems.VTiFe, 15));
//                        inputItem.add(new ItemStack(Items.coal, 8));
//                        outputLiquid.add(new LiquidStack(TriLiquids.VBearingHotMetal, 1.2f));
//                        outputItem.add(new ItemStack(Items.scrap, 1));
//                        craftTime = 60;
//                        powerUse = 60;
//                    }},//VBlastFurnace
//                    new Recipe() {{
//                        inputLiquid.add(new LiquidStack(TriLiquids.VBearingHotMetal, 1.2f));
//                        inputItem.add(new ItemStack(Items.coal, 3));
//                        outputItem.add(new ItemStack(TriItems.V2O5, 12));
//                        outputItem.add(new ItemStack(TriItems.FeSteel, 14));
//                        craftTime = 60;
//                        powerUse = 192;
//                    }}//VBlastFurnaceBlowing
//            );
//            recipes.add(
//                    new Recipe() {{
//                        inputItem.add(new ItemStack(TriItems.Al, 16));
//                        inputItem.add(new ItemStack(TriItems.V2O5, 12));
//                        outputItem.add(new ItemStack(TriItems.V, 8));
//                        outputItem.add(new ItemStack(TriItems.bauxite, 20));
//                        craftTime = 60;
//                        powerUse = 192;
//                    }},//VacuumAluminothermicGenerator
//                    new Recipe() {{
//                        inputItem.add(new ItemStack(TriItems.Ti, 10));
//                        inputItem.add(new ItemStack(TriItems.Al, 6));
//                        inputItem.add(new ItemStack(TriItems.V, 4));
//                        outputItem.add(new ItemStack(TriItems.TiAlloy, 18));
//                        craftTime = 60;
//                        powerUse = 105;
//                    }}//TiRollingMill
//            );
//        }};
        // ---- 可堆叠变体：基础工厂仍只有一层，覆盖放置时替换为 2.stackLimit 层变体 ----
        BulletFactory.stackable = true;
        BulletFactory.stackUpgrade(3, with(
                TriItems.Al, 120,
                TriItems.TiAlloy, 150
        ));
        liquidFillingMachine.stackable = true;
        liquidFillingMachine.stackUpgrade(5, with(
                TriItems.Al, 90,
                TriItems.TiAlloy, 80
        ));
        liquidPourer.stackable = true;
        liquidPourer.stackUpgrade(5, with(
                TriItems.Al, 90,
                TriItems.TiAlloy, 80
        ));
        StackedMultiRecipeFactory.registerVariants(BulletFactory);
        StackedMultiRecipeFactory.registerVariants(liquidFillingMachine);
        StackedMultiRecipeFactory.registerVariants(liquidPourer);

        // ① 晶圆制备厂（3×3）：3 秒一批，1 根硅棒 → 12 片晶圆（0.333 棒/s、4 片/s）。
        waferFabricationPlant = new MultiRecipeFactory("waferFabricationPlant"){{
            size = 3;
            health = 160;
            itemCapacity = 80;
            liquidCapacity = 60;
            squareSprite = true;
            buildCostMultiplier = 0.8f;
            researchCost = with(
                    TriItems.Cu, 450,
                    TriItems.TiAlloy, 250,
                    TriItems.FeSteel, 150
            );
            requirements(Category.crafting, with(
                    TriItems.Cu, 55,
                    TriItems.TiAlloy, 40,
                    TriItems.FeSteel, 25
            ));
            drawer = new DrawMulti(
                    new DrawDefault(),
                    glow("FFFFFF66")
            );
            updateEffect = Fx.none;
            recipes.add(new Recipe(){{
                inputItem.add(new ItemStack(TriItems.MonocrystallineSi, 1));
                // 液体按每秒流量计：水 0.4/s、硫酸 0.05/s
                inputLiquid.add(new LiquidStack(Liquids.water, 0.4f));
                inputLiquid.add(new LiquidStack(TriLiquids.H2SO4, 0.05f));
                outputItem.add(new ItemStack(TriItems.wafer, 12));
                craftTime = 180f;
                powerUse = 6f;
            }});
        }};

        // ② 光刻集成厂（5×5）：3 秒一批，4 片晶圆 → 6 颗芯片（1.333 片/s、2 颗/s），整链决速步。
        lithographyFab = new MultiRecipeFactory("lithographyFab"){{
            size = 5;
            health = 320;
            itemCapacity = 60;
            liquidCapacity = 80;
            stackLimit = 3;
            squareSprite = true;
            buildCostMultiplier = 0.8f;
            researchCost = with(
                    TriItems.Cu, 100,
                    TriItems.TiAlloy, 100,
                    TriItems.FeSteel, 350
            );
            requirements(Category.crafting, with(
                    TriItems.Cu, 95,
                    TriItems.TiAlloy, 80,
                    TriItems.FeSteel, 45
            ));
            drawer = new DrawMulti(
                    new DrawDefault(),
                    glow("FFFFFF66")
            );
            updateEffect = Fx.none;
            recipes.add(new Recipe(){{
                inputItem.add(new ItemStack(TriItems.wafer, 4));
                inputItem.add(new ItemStack(TriItems.PE, 4));
                inputItem.add(new ItemStack(TriItems.Cu, 6));
                // 液体按每秒流量计：氯气 0.0667/s、硫酸 0.0333/s
                inputLiquid.add(new LiquidStack(TriLiquids.Cl, 0.0667f));
                inputLiquid.add(new LiquidStack(TriLiquids.H2SO4, 0.0333f));
                outputItem.add(new ItemStack(TriItems.chip4004, 6));
                craftTime = 180f;
                powerUse = 18f;
            }});
        }};

        // ② 的 3 级堆叠：一次研究解锁 1 → 3 层；研究费同样不含芯片。
        lithographyFab.stackable = true;
        lithographyFab.stackUpgrade(3, with(
                TriItems.Cu, 250,
                TriItems.TiAlloy, 130,
                TriItems.FeSteel, 210,
                TriItems.Al, 120
        ));
        StackedMultiRecipeFactory.registerVariants(lithographyFab);

        TriOilFactory.load();
    }

    static DrawBlock glow(String hex){
        return new DrawGlowRegion(){{
            color = Color.valueOf(hex);
            layer = Layer.blockAdditive;
            suffix = "-glow";
            glowIntensity = 0.3f;
        }};
    }

    static DrawBlock baseGlow(String color){
        return new DrawMulti(
            new DrawRegion(){{ suffix = "-base"; }},
            glow(color)
        );
    }
}
