package com.bmf.bmfstown.entity.domain;

import com.bmf.bmfstown.entity.GrowthReactions;
import com.bmf.bmfstown.leisure.LeisureReactions;
import com.bmf.bmfstown.material.MasonReactions;
import com.bmf.bmfstown.pet.PetReactions;
import com.bmf.bmfstown.preference.PreferenceReactions;
import com.bmf.bmfstown.social.AmbientReactions;
import com.bmf.bmfstown.town.VisitReactions;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 镇民个人反应索引。各业务域在自己的声明中定义具体效果；
 * 这里只负责装配、校验、冻结和查询，运行时由 {@link Events} 执行。
 * 现场成功、跨域影响与历史键由各自的业务入口负责。
 */
public final class EventSpecs {

    private static final Map<EventType, EventSpec> TABLE;

    static {
        Registry registry = new Registry();
        StatusReactions.declare(registry);
        com.bmf.bmfstown.entity.TraitReactions.declare(registry);
        PreferenceReactions.declare(registry);
        AmbientReactions.declare(registry);
        LeisureReactions.declare(registry);
        PetReactions.declare(registry);
        GrowthReactions.declare(registry);
        MasonReactions.declare(registry);
        VisitReactions.declare(registry);
        com.bmf.bmfstown.entity.SmithRepairReactions.declare(registry);
        com.bmf.bmfstown.workmanship.WorkReactions.declare(registry);
        com.bmf.bmfstown.town.TownBuildingHazards.declare(registry);
        com.bmf.bmfstown.entity.RescueReactions.declare(registry);
        TABLE = registry.freeze();
    }

    public static EventType plazaTopic(String memory) {
        String key = "no_sleep".equals(memory) ? "sleepless" : memory;
        for (EventSpec spec : TABLE.values()) {
            if (spec.isPlazaTopic() && Objects.equals(spec.memoryKey(), key)) {
                return spec.type();
            }
        }
        return null;
    }

    private EventSpecs() {
    }

    /** 只在索引装配时提供登记能力，不对外暴露表或保留可变别名。 */
    public static final class Registry {
        private final EnumMap<EventType, EventSpec> entries = new EnumMap<>(EventType.class);
        private boolean frozen;

        private Registry() {}

        public void register(EventSpec spec) {
            if (frozen) throw new IllegalStateException("事件索引已冻结");
            spec.seal();
            if (entries.putIfAbsent(spec.type(), spec) != null) {
                throw new IllegalStateException("EventType 重复声明：" + spec.type());
            }
        }

        private Map<EventType, EventSpec> freeze() {
            for (EventType type : EventType.values()) {
                if (!entries.containsKey(type)) throw new IllegalStateException("EventType 未声明：" + type);
            }
            frozen = true;
            return Collections.unmodifiableMap(entries);
        }
    }

    /** 取声明；未声明的类型直接抛。 */
    public static EventSpec of(EventType type) {
        EventSpec spec = TABLE.get(type);
        if (spec == null) {
            throw new IllegalStateException("EventType 未声明：" + type);
        }
        return spec;
    }

    public static boolean isDeclared(EventType type) {
        return TABLE.containsKey(type);
    }

    /** 已声明类型集合。 */
    public static Set<EventType> declaredTypes() {
        return Collections.unmodifiableSet(TABLE.keySet());
    }
}
