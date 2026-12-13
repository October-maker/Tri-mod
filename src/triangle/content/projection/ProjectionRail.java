package triangle.content.projection;

import arc.graphics.Color;
import mindustry.Vars;
import mindustry.entities.UnitSorts;
import mindustry.game.Team;
import mindustry.gen.Sounds;
import mindustry.type.Category;
import mindustry.type.ItemStack;
import mindustry.world.Tile;
import mindustry.world.blocks.defense.turrets.PowerTurret;
import mindustry.world.draw.DrawGlowRegion;
import mindustry.world.draw.DrawMulti;
import triangle.black.TriDebugMode;

/**
 * 投影轨道：5×5 的蓄力激光炮塔。
 *
 * <p>行为来自投影模组的 {@code scripts/blocks/投影轨道.js}：
 * 可配置（开/关），同队最多 8 座；未受控时若仍处于开启状态会自动关闭，
 * 避免放置后一直蓄力。
 */
public class ProjectionRail extends PowerTurret{

    /** 同队最多可放置的数量。 */
    public static final int MAX_PER_TEAM = 8;

    /** 单例。 */
    public static ProjectionRail rail;

    /** 由 {@link ProjectionContent#load()} 调用（不能叫 load，会与 Block.load 冲突）。 */
    public static void register(){
        rail = new ProjectionRail("投影轨道");
    }

    public ProjectionRail(String name){
        super(name);

        size = 5;
        health = 1700;
        range = 3200f;
        reload = 15f;
        rotateSpeed = 12f;
        shootWarmupSpeed = 0.165f;
        minWarmup = 0.99f;
        warmupMaintainTime = 240f;
        cooldownTime = 120f;
        heatColor = Color.valueOf("FF4040");

        shootSound = Sounds.shootLaser;
        chargeSound = Sounds.chargeLancer;
        shake = 1f;
        moveWhileCharging = true;
        unitSort = UnitSorts.strongest;

        hasShadow = false;
        customShadow = false;
        buildCostMultiplier = 0f;
        squareSprite = false;
        accurateDelay = false;
        recoil = 0f;
        recoilTime = 12f;
        shootY = 0f;
        inaccuracy = 0f;

        targetAir = true;
        targetGround = true;
        shoot.firstShotDelay = 15f;

        configurable = true;
        buildType = ProjectionRailBuild::new;

        requirements(Category.turret, ItemStack.with(ProjectionItems.projectionMatrix, 190));
        alwaysUnlocked = true;
        buildVisibility = TriDebugMode.contentVisibility();
        hideDatabase = !TriDebugMode.enabled();

        shootType = ProjectionRailBullets.build();
        shootEffect = ProjectionRailBullets.shootEffect();
        smokeEffect = ProjectionRailBullets.smokeEffect();

        drawer = new DrawMulti(
            glow("-glow", "FFFFFF99", 10f),
            glow("-glow2", "FFFFFF99", 15f),
            glow("-glow3", "FFFFFF", 60f),
            ProjectionRailParts.build()
        );
    }

    private static DrawGlowRegion glow(String suffix, String color, float layer){
        DrawGlowRegion g = new DrawGlowRegion(suffix);
        g.color = Color.valueOf(color);
        g.layer = layer;
        g.glowIntensity = 0f;
        return g;
    }

    @Override
    public boolean canPlaceOn(Tile tile, Team team, int rotation){
        return ProjectionBlocks.countRails(team, this) < MAX_PER_TEAM;
    }

    /** 带 open 开关的炮塔实体。 */
    public class ProjectionRailBuild extends PowerTurretBuild{
        /** 是否处于开启（蓄力）状态；由配置按钮切换。 */
        public boolean open = false;

        @Override
        public void updateTile(){
            super.updateTile();
            // 未受控时自动收起，避免空放蓄力
            if(!isControlled() && open){
                configure(false);
            }
        }

        @Override
        public void configure(Object value){
            if(value instanceof Boolean){
                open = (Boolean)value;
            }
        }
    }
}
