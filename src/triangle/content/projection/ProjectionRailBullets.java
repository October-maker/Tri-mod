package triangle.content.projection;

import arc.graphics.Color;
import arc.math.Interp;
import mindustry.content.Fx;
import mindustry.entities.Effect;
import mindustry.entities.bullet.BasicBulletType;
import mindustry.entities.bullet.BulletType;
import mindustry.entities.bullet.LaserBulletType;
import mindustry.entities.effect.MultiEffect;
import mindustry.entities.effect.ParticleEffect;
import mindustry.entities.effect.WaveEffect;
import mindustry.gen.Sounds;

/**
 * 投影轨道的弹药链（原 {@code 投影轨道.json} 的 shootType）。
 *
 * <p>结构：主弹 → 3 个散射碎片（小三角）→ 追踪弹（空白）→ 激光；
 * 主弹另有 {@code intervalBullet} 激光（625 伤害），其碎片继续走同一条追踪链。
 * 数值全部照抄原 JSON，只把贴图 region 前缀从 {@code 三角三边技术-} 改为 {@code triangle-}。
 *
 * <p>音效说明：v160 的 {@code Sounds} 没有 {@code lasercharge2}/{@code cannon}/{@code plasmaboom}
 * 同名字段，这里用同名音效的近似项替代（{@code chargeLancer}/{@code explosionArtillery}/
 * {@code explosionPlasmaSmall}）。
 */
public class ProjectionRailBullets{

    private ProjectionRailBullets(){}

    public static BulletType build(){
        BasicBulletType main = new BasicBulletType();
        main.damage = 14600f;
        main.splashDamage = 6800f;
        main.splashDamageRadius = 85f;
        main.ammoMultiplier = 1f;
        main.sprite = "triangle-向量";
        main.frontColor = Color.valueOf("FFFFFF");
        main.width = 30f;
        main.height = 30f;
        main.hitSize = 30f;
        main.pierce = true;
        main.pierceArmor = true;
        main.collideTerrain = false;
        main.absorbable = false;
        main.hittable = false;
        main.reflectable = false;
        main.despawnEffect = Fx.bigShockwave;
        main.speed = 60f;
        main.lifetime = 60f;

        // 尾迹（原 JSON 的 trail*）
        main.trailLength = 0;
        main.trailWidth = 0f;
        main.trailColor = Color.valueOf("FFFFFF00");
        main.trailInterval = 1000f;
        main.trailChance = 1f;
        ParticleEffect trail = new ParticleEffect();
        trail.particles = 3;
        trail.baseLength = 0f;
        trail.length = 0f;
        trail.lifetime = 15f;
        trail.sizeTo = 0f;
        trail.sizeFrom = 5f;
        trail.lightOpacity = 0f;
        trail.colorTo = Color.valueOf("FFFFFF");
        trail.colorFrom = Color.valueOf("FFFFFF");
        trail.region = "triangle-小三角";
        main.trailEffect = trail;

        // 间隔弹：两发 625 激光
        main.intervalBullets = 2;
        main.intervalAngle = 180f;
        main.intervalSpread = 300f;
        main.intervalRandomSpread = 0f;
        main.bulletInterval = 5f;
        main.intervalBullet = laser625();

        // 主弹命中：24 线粒子 + 冲击波
        main.hitSound = Sounds.explosionPlasmaSmall;
        main.hitEffect = new MultiEffect(hitParticles(), hitWave());

        // 充能效果：两圈小三角粒子
        main.chargeEffect = new MultiEffect(chargeParticle(-25f), chargeParticle(-22f));

        // 主弹 3 个散射碎片
        main.fragBullets = 3;
        main.fragRandomSpread = 360f;
        main.fragBullet = fragMain();
        return main;
    }

    /** 主弹碎片：小三角 → 追踪 → 激光 8075。 */
    private static BasicBulletType fragMain(){
        BasicBulletType b = new BasicBulletType();
        b.collides = false;
        b.hittable = false;
        b.speed = 20f;
        b.damage = 0f;
        b.width = 5f;
        b.height = 5f;
        b.sprite = "triangle-小三角";
        b.fragRandomSpread = 360f;
        b.fragBullets = 1;
        b.lifetime = 30f;
        b.drag = 0.15f;

        ParticleEffect p = new ParticleEffect();
        p.particles = 8;
        p.sizeFrom = 8f;
        p.sizeTo = 1f;
        p.length = 45f;
        p.baseLength = -45f;
        p.lifetime = 30f;
        p.colorFrom = Color.valueOf("FFFFFF30");
        p.colorTo = Color.valueOf("FFFFFF");
        p.sizeInterp = Interp.pow3In;
        p.region = "triangle-小三角";

        WaveEffect w = new WaveEffect();
        w.colorFrom = Color.valueOf("FFFFFF30");
        w.colorTo = Color.valueOf("FFFFFFAA");
        w.lightColor = Color.valueOf("FFFFFF70");
        w.sizeFrom = 70f;
        w.sizeTo = 0f;
        w.lightScl = 1.2f;
        w.lightOpacity = 0.8f;
        w.sides = -1;
        w.rotation = -1f;
        w.strokeFrom = 10f;
        w.strokeTo = 1.2f;
        w.lifetime = 30f;
        w.interp = Interp.pow4Out;

        b.hitEffect = new MultiEffect(p, w);
        b.fragBullet = homingEnd();
        return b;
    }

    /** 追踪弹（空白）→ 激光 8075；末尾弹的命中效果是冲击波 + 粒子。 */
    private static BasicBulletType homingEnd(){
        BasicBulletType b = new BasicBulletType();
        b.collides = false;
        b.hittable = false;
        b.speed = 0.1f;
        b.damage = 0f;
        b.width = 5f;
        b.height = 5f;
        b.sprite = "triangle-空白";
        b.fragRandomSpread = 0f;
        b.fragBullets = 1;
        b.lifetime = 30f;
        b.homingDelay = 1f;
        b.homingRange = 400f;
        b.homingPower = 360f;

        WaveEffect w = new WaveEffect();
        w.colorFrom = Color.valueOf("FFFFFF");
        w.colorTo = Color.valueOf("FFFFFF10");
        w.lightColor = Color.valueOf("FFFFFF70");
        w.sizeFrom = 0f;
        w.sizeTo = 70f;
        w.lightScl = 1.2f;
        w.lightOpacity = 0.8f;
        w.sides = -1;
        w.rotation = -1f;
        w.strokeFrom = 10f;
        w.strokeTo = 1.2f;
        w.lifetime = 15f;

        ParticleEffect p = new ParticleEffect();
        p.particles = 8;
        p.sizeFrom = 6f;
        p.sizeTo = 1f;
        p.length = 15f;
        p.baseLength = 35f;
        p.lifetime = 30f;
        p.colorFrom = Color.valueOf("FFFFFFAA");
        p.colorTo = Color.valueOf("FFFFFF20");
        p.sizeInterp = Interp.pow3Out;
        p.region = "triangle-小三角";
        p.interp = Interp.pow5In;

        b.hitEffect = new MultiEffect(w, p);
        b.fragBullet = laser8075();
        return b;
    }

    /** 间隔弹用的 625 激光，带一发 40 速空白碎片。 */
    private static LaserBulletType laser625(){
        LaserBulletType l = new LaserBulletType();
        l.sideAngle = 175f;
        l.sideWidth = 1f;
        l.sideLength = 80f;
        l.lifetime = 20f;
        l.damage = 625f;
        l.drawSize = 400f;
        l.length = 85f;
        l.pierce = true;
        l.pierceArmor = true;
        l.fragRandomSpread = 0f;
        l.fragBullets = 1;
        l.fragBullet = frag40();
        return l;
    }

    /** 40 速碎片 → 追踪 30 → 425 激光。 */
    private static BasicBulletType frag40(){
        BasicBulletType b = new BasicBulletType();
        b.collides = false;
        b.hittable = false;
        b.speed = 40f;
        b.damage = 0f;
        b.width = 3f;
        b.height = 3f;
        b.sprite = "triangle-空白";
        b.fragRandomSpread = 360f;
        b.fragBullets = 1;
        b.lifetime = 5f;
        b.drag = 0.15f;

        ParticleEffect p = new ParticleEffect();
        p.particles = 3;
        p.sizeFrom = 5f;
        p.sizeTo = 1f;
        p.length = 30f;
        p.baseLength = -30f;
        p.lifetime = 30f;
        p.colorFrom = Color.valueOf("FFFFFF30");
        p.colorTo = Color.valueOf("FFFFFF");
        p.sizeInterp = Interp.pow3In;
        p.region = "triangle-小三角";

        b.hitEffect = p;
        b.fragBullet = homing425();
        return b;
    }

    /** 追踪弹 → 425 激光。 */
    private static BasicBulletType homing425(){
        BasicBulletType b = new BasicBulletType();
        b.collides = false;
        b.hittable = false;
        b.speed = 0.1f;
        b.damage = 0f;
        b.width = 5f;
        b.height = 5f;
        b.sprite = "triangle-空白";
        b.fragRandomSpread = 0f;
        b.fragBullets = 1;
        b.lifetime = 30f;
        b.homingDelay = 1f;
        b.homingRange = 400f;
        b.homingPower = 360f;

        ParticleEffect p = new ParticleEffect();
        p.particles = 4;
        p.sizeFrom = 3f;
        p.sizeTo = 1f;
        p.length = 15f;
        p.baseLength = 25f;
        p.lifetime = 30f;
        p.colorFrom = Color.valueOf("FFFFFFAA");
        p.colorTo = Color.valueOf("FFFFFF20");
        p.sizeInterp = Interp.pow3Out;
        p.region = "triangle-小三角";
        p.interp = Interp.pow5In;

        b.hitEffect = p;
        b.fragBullet = laser425();
        return b;
    }

    private static LaserBulletType laser425(){
        LaserBulletType l = new LaserBulletType();
        l.sideAngle = 165f;
        l.sideWidth = 2f;
        l.sideLength = 40f;
        l.lifetime = 20f;
        l.damage = 425f;
        l.drawSize = 100f;
        l.length = 100f;
        l.pierce = true;
        l.pierceArmor = true;
        return l;
    }

    private static LaserBulletType laser8075(){
        LaserBulletType l = new LaserBulletType();
        l.sideAngle = 165f;
        l.sideWidth = 2f;
        l.sideLength = 40f;
        l.lifetime = 20f;
        l.damage = 8075f;
        l.drawSize = 300f;
        l.length = 800f;
        l.pierce = true;
        l.pierceArmor = true;
        return l;
    }

    /** 主弹命中粒子：24 条放射线。 */
    private static ParticleEffect hitParticles(){
        ParticleEffect p = new ParticleEffect();
        p.lifetime = 20f;
        p.cone = 360f;
        p.particles = 24;
        p.line = true;
        p.baseLength = 8f;
        p.length = 10f;
        p.sizeFrom = 20f;
        p.sizeTo = 150f;
        p.strokeFrom = 8f;
        p.strokeTo = 6f;
        p.lenFrom = 7f;
        p.lenTo = 50f;
        p.colorFrom = Color.valueOf("FFFFFF");
        p.colorTo = Color.valueOf("FFFFFFA0");
        p.interp = Interp.pow5Out;
        return p;
    }

    private static WaveEffect hitWave(){
        WaveEffect w = new WaveEffect();
        w.colorFrom = Color.valueOf("FFFFFF");
        w.colorTo = Color.valueOf("FFFFFF50");
        w.lightColor = Color.valueOf("FFFFFF70");
        w.sizeFrom = 0f;
        w.sizeTo = 70f;
        w.lightScl = 1.2f;
        w.lightOpacity = 0.8f;
        w.sides = -1;
        w.rotation = -1f;
        w.strokeFrom = 10f;
        w.strokeTo = 1.2f;
        w.lifetime = 15f;
        w.interp = Interp.pow5Out;
        return w;
    }

    private static ParticleEffect chargeParticle(float baseLength){
        ParticleEffect p = new ParticleEffect();
        p.particles = 6;
        p.sizeFrom = 2f;
        p.sizeTo = 1f;
        p.length = 25f;
        p.baseLength = baseLength;
        p.lifetime = 15f;
        p.colorFrom = Color.valueOf("FFFFFFAA");
        p.colorTo = Color.valueOf("FFFFFF30");
        p.sizeInterp = Interp.pow3In;
        p.region = "triangle-小三角";
        return p;
    }

    /** 炮塔射击口效果（Turret.shootEffect）。 */
    public static Effect shootEffect(){
        ParticleEffect a = new ParticleEffect();
        a.particles = 7;
        a.sizeFrom = 3f;
        a.sizeTo = 1f;
        a.interp = Interp.pow5Out;
        a.sizeInterp = Interp.pow5In;
        a.length = 33f;
        a.baseLength = 0f;
        a.lifetime = 20f;
        a.colorFrom = Color.valueOf("FFFFFF");
        a.colorTo = Color.valueOf("FFFFFFAA");
        a.cone = 15f;
        a.region = "triangle-小三角";

        ParticleEffect b = new ParticleEffect();
        b.particles = 12;
        b.sizeFrom = 3f;
        b.sizeTo = 4f;
        b.length = 0f;
        b.baseLength = 35f;
        b.lifetime = 15f;
        b.colorFrom = Color.valueOf("FFFFFFAA");
        b.colorTo = Color.valueOf("FFFFFF30");
        b.sizeInterp = Interp.pow5In;
        b.region = "triangle-小三角";

        return new MultiEffect(a, b);
    }

    /** 炮塔烟雾/枪口烟气（Turret.smokeEffect）。 */
    public static Effect smokeEffect(){
        ParticleEffect p = new ParticleEffect();
        p.particles = 7;
        p.sizeFrom = 3f;
        p.sizeTo = 2f;
        p.interp = Interp.pow5Out;
        p.sizeInterp = Interp.pow5In;
        p.length = 33f;
        p.baseLength = 0f;
        p.lifetime = 20f;
        p.colorFrom = Color.valueOf("FFFFFF");
        p.colorTo = Color.valueOf("FFFFFFAA");
        p.cone = 15f;
        p.region = "triangle-小三角";
        return p;
    }
}
