package triangle.content.projection;

import arc.Events;
import arc.struct.ObjectMap;
import arc.util.Log;
import mindustry.Vars;
import mindustry.ctype.ContentType;
import mindustry.ctype.MappableContent;
import mindustry.game.EventType.ClientLoadEvent;

import java.lang.reflect.Field;

/**
 * 投影模组内容的总入口。
 *
 * <p>注册顺序：物品 → 单位 → 建筑 → 炮塔。所有内容都在 Java 里创建，
 * 不依赖 assets/content 下的 JSON，方便以后直接改代码。
 *
 * <p>额外的 {@link #addLegacyNames()} 会把原模组名（{@code 三角三边技术-*}）
 * 注册成别名，让 {@code testland.msav} 里的旧内容名仍能解析到本模组。
 */
public class ProjectionContent{

    private ProjectionContent(){}

    public static void load(){
        ProjectionItems.load();
        ProjectionUnits.load();
        ProjectionBlocks.load();
        ProjectionRail.register();
        // 旧地图（testland.msav）仍按原模组名引用内容，这里补别名
        addLegacyNames();
        Log.info("[TriProjection] base=@ rail=@ pane=@ item=@ unit=@",
            ProjectionBlocks.base == null ? "null" : ProjectionBlocks.base.name,
            ProjectionRail.rail == null ? "null" : ProjectionRail.rail.name,
            ProjectionBlocks.pane == null ? "null" : ProjectionBlocks.pane.name,
            ProjectionItems.projectionMatrix == null ? "null" : ProjectionItems.projectionMatrix.name,
            ProjectionUnits.effectors == null ? "null" : ProjectionUnits.effectors.name);
        // ContentLoader.init() 可能重建名称表，客户端加载完成后再补一次
        Events.on(ClientLoadEvent.class, e -> addLegacyNames());
    }

    /** 注册时调用：把原模组的内容名别名进 ContentLoader 的名称表。 */
    public static void addLegacyNames(){
        alias(ContentType.item, "三角三边技术-投影基质", ProjectionItems.projectionMatrix);
        alias(ContentType.unit, "三角三边技术-effectors", ProjectionUnits.effectors);
        alias(ContentType.block, "三角三边技术-base", ProjectionBlocks.base);
        alias(ContentType.block, "三角三边技术-pane", ProjectionBlocks.pane);
        alias(ContentType.block, "三角三边技术-投影轨道", ProjectionRail.rail);
    }

    @SuppressWarnings("unchecked")
    private static void alias(ContentType type, String legacyName, MappableContent content){
        if(content == null) return;
        try{
            Field field = Class.forName("mindustry.core.ContentLoader").getDeclaredField("contentNameMap");
            field.setAccessible(true);
            Object[] maps = (Object[])field.get(Vars.content);
            ObjectMap<String, MappableContent> map = (ObjectMap<String, MappableContent>)maps[type.ordinal()];
            map.put(legacyName, content);
        }catch(Throwable ignored){
            // 反射失败只影响旧地图的方块解析，不影响内容本身
        }
    }
}
