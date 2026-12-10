package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.commands.FillBiomeCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 同一真实主世界内改变气象、群系、高度和屋顶，不依赖天气模拟返回值。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LocalWeatherTests {
    private LocalWeatherTests() {}

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 120)
    public static void localWeatherTracksActualPrecipitation(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos near = h.absolutePos(new BlockPos(1, 2, 1));
        // 使用已加载测试区块内同一列，远离结构及其自然地表。
        int x = (near.getX() & ~15) + 8;
        int z = (near.getZ() & ~15) + 8;
        BlockPos column = new BlockPos(x, 168, z);
        BlockPos low = new BlockPos(x, 64, z);
        BlockPos high = new BlockPos(x, 253, z);
        BlockPos roof = column.above(2);
        BlockState oldRoof = level.getBlockState(roof);
        float oldRain = level.getRainLevel(1f);
        // getThunderLevel 本身乘 rainLevel；临时读出未相乘的值，再恢复，期间不推进 tick。
        level.setRainLevel(1f);
        float oldThunder = level.getThunderLevel(1f);
        level.setRainLevel(oldRain);
        // 同步执行并恢复：不把一次测试的天气或群系留给其他用例。
        Map<BlockPos, Holder<Biome>> originals = new HashMap<>();
        LevelChunk chunk = level.getChunkAt(column);
        try {
            fill(h, column, Biomes.PLAINS, originals);
            level.setRainLevel(0f);
            level.setThunderLevel(0f);
            expect(h, level, column, WeatherPref.CLEAR, "露天晴朗");
            level.setRainLevel(1f);
            expect(h, level, column, WeatherPref.RAIN, "平原雨");
            h.assertTrue(level.isRainingAt(column), "平原此时确实正在降雨");
            level.setThunderLevel(1f);
            expect(h, level, column, WeatherPref.THUNDER, "暖区雷暴不被雨覆盖");
            level.setBlockAndUpdate(roof, Blocks.GLASS.defaultBlockState());
            h.assertTrue(!WeatherPref.isExposed(level, column), "玻璃屋顶应遮挡降水");
            h.assertTrue(WeatherPref.current(level, column) == WeatherPref.THUNDER, "遮蔽不改变本地气象");
            h.assertTrue(WeatherPref.experiencedAt(level, column) == null, "屋檐下不得误触晴或雨");
            level.setBlockAndUpdate(roof, oldRoof);
            fill(h, column, Biomes.SNOWY_PLAINS, originals);
            expect(h, level, column, WeatherPref.SNOW, "雪原的雷暴降水是雪");
            level.setThunderLevel(0f);
            expect(h, level, column, WeatherPref.SNOW, "雪原的普通降水是雪");
            h.assertTrue(!level.isRainingAt(column), "原版 isRainingAt 不含下雪，不能单独用它判雪");
            fill(h, column, Biomes.DESERT, originals);
            expect(h, level, column, null, "雨周期的沙漠无降水，不冒充晴或雨");
            level.setThunderLevel(1f);
            expect(h, level, column, null, "雷雨周期的沙漠也不误报雷暴");
            level.setThunderLevel(0f);
            level.setRainLevel(0f);
            expect(h, level, column, WeatherPref.CLEAR, "晴朗周期的沙漠");
            level.setRainLevel(1f);
            fill(h, low, Biomes.WINDSWEPT_HILLS, originals);
            fill(h, high, Biomes.WINDSWEPT_HILLS, originals);
            expect(h, level, low, WeatherPref.RAIN, "同一群系低处暖而降雨");
            expect(h, level, high, WeatherPref.SNOW, "同一群系高处冷而降雪");
            ServerLevel nether = level.getServer().getLevel(Level.NETHER);
            h.assertTrue(nether != null && WeatherPref.current(nether, nether.getSharedSpawnPos()) == null,
                    "无天气维度不应被当成晴天");
        } finally {
            level.setRainLevel(oldRain);
            level.setThunderLevel(oldThunder);
            level.setBlockAndUpdate(roof, oldRoof);
            chunk.fillBiomesFromNoise((qx, qy, qz, sampler) -> {
                Holder<Biome> old = originals.get(new BlockPos(qx, qy, qz));
                return old != null ? old : chunk.getNoiseBiome(qx, qy, qz);
            }, level.getChunkSource().randomState().sampler());
            chunk.setUnsaved(true);
            level.getChunkSource().chunkMap.resendBiomesForChunks(List.of(chunk));
        }
        h.succeed();
    }

    /** 变化的 quart 全在同一区块，每个 cell 仅保留第一次修改前的值。 */
    private static void fill(GameTestHelper h, BlockPos p, ResourceKey<Biome> biome,
                             Map<BlockPos, Holder<Biome>> originals) {
        ServerLevel level = h.getLevel();
        BlockPos min = p.offset(-6, -6, -6), max = p.offset(6, 6, 6);
        var chunk = level.getChunkAt(p);
        for (int x = QuartPos.fromBlock(min.getX()); x <= QuartPos.fromBlock(max.getX()); x++) {
            for (int y = QuartPos.fromBlock(min.getY()); y <= QuartPos.fromBlock(max.getY()); y++) {
                for (int z = QuartPos.fromBlock(min.getZ()); z <= QuartPos.fromBlock(max.getZ()); z++) {
                    originals.putIfAbsent(new BlockPos(x, y, z), chunk.getNoiseBiome(x, y, z));
                }
            }
        }
        var result = FillBiomeCommand.fill(level, min, max, level.registryAccess()
                .registryOrThrow(Registries.BIOME).getHolderOrThrow(biome));
        h.assertTrue(result.left().isPresent() && level.getBiome(p).is(biome), "真实测试群系设置失败 " + biome);
    }

    private static void expect(GameTestHelper h, ServerLevel level, BlockPos p,
                               WeatherPref wanted, String label) {
        WeatherPref actual = WeatherPref.experiencedAt(level, p);
        BmfTown.LOGGER.info("[PreferenceWeatherQA] {} biome={} y={} precipitation={} sky={} thunder={} actual={}",
                label, level.getBiome(p).unwrapKey().orElseThrow().location(), p.getY(),
                level.getBiome(p).value().getPrecipitationAt(p), WeatherPref.isExposed(level, p),
                level.isThundering(), actual);
        h.assertTrue(actual == wanted, label + " expected=" + wanted + " actual=" + actual
                + " biome=" + level.getBiome(p).unwrapKey() + " pos=" + p);
    }
}
