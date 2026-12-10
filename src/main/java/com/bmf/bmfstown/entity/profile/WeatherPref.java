package com.bmf.bmfstown.entity.profile;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;

import javax.annotation.Nullable;
import java.util.Locale;

/** 自然天气的稳定标识；本地气象、遮蔽和居民的喜恶各自独立。 */
public enum WeatherPref {
    CLEAR("晴天"), RAIN("雨天"), THUNDER("雷暴"), SNOW("雪天");

    private final String zhName;

    WeatherPref(String zhName) {
        this.zhName = zhName;
    }

    public String zhName() {
        return this.zhName;
    }

    public String displayName() {
        return "weather.bmfstown." + name().toLowerCase(Locale.ROOT);
    }

    /** 兼容旧调用；是否拥有喜好以及正负互斥应由统一的抽取器决定。 */
    @Deprecated
    public static WeatherPref randomDisliked(RandomSource random) {
        WeatherPref[] candidates = values();
        return candidates[random.nextInt(candidates.length)];
    }

    /** 旧广场活动的全局天气门槛。不得拿它判定居民实际经历的天气。 */
    @Deprecated
    public static WeatherPref current(ServerLevel level) {
        return level.isThundering() ? THUNDER : level.isRaining() ? RAIN : CLEAR;
    }

    /**
     * 所在地自然气象，独立于屋顶。没有自然天气的维度、降水期间的无降水群系均
     * 不匹配四种天气（不把干旱或无天空误报为晴天）。寒冷群系在雷雨期间看到的
     * 仍然是雪；暖湿地区才按雷暴、雨天区分。温度、高度和降水均走原版群系 API。
     */
    @Nullable
    public static WeatherPref current(ServerLevel level, BlockPos pos) {
        if (!level.dimensionType().hasSkyLight() || level.dimensionType().hasCeiling()) {
            return null;
        }
        if (!level.isRaining()) {
            return CLEAR;
        }
        return switch (level.getBiome(pos).value().getPrecipitationAt(pos)) {
            case NONE -> null;
            case SNOW -> SNOW;
            case RAIN -> level.isThundering() ? THUNDER : RAIN;
        };
    }

    /** 与 Level.isRainingAt 的露天判定一致，但不排除降雪。 */
    public static boolean isExposed(ServerLevel level, BlockPos pos) {
        return level.canSeeSky(pos)
                && level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) <= pos.getY();
    }

    /** 喜好反馈与天气台词入口：遮蔽时没有露天体验，不是另一种天气。 */
    @Nullable
    public static WeatherPref experiencedAt(ServerLevel level, BlockPos pos) {
        return isExposed(level, pos) ? current(level, pos) : null;
    }
}
