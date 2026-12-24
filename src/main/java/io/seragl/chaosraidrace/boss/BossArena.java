package io.seragl.chaosraidrace.boss;

import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.util.SpawnLocator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.OptionalInt;

/**
 * 中ボスの出現場所を決めるクラス。
 * 体の大きさに見合う平地を中央付近から探し、なければ中央を整地する。
 */
public final class BossArena {

    /** 平地を探す最大半径 */
    private static final int SEARCH_RADIUS = 24;
    /** 自動整地の半径 */
    private static final int CLEAR_RADIUS = 7;
    /** 整地する高さ */
    private static final int CLEAR_HEIGHT = 12;
    /** 強制ロードするチャンク半径 */
    private static final int CHUNK_RADIUS = 3;

    private BossArena() {}

    /**
     * ボスの出現座標を返す。
     *
     * @param width  ボスの幅
     * @param height ボスの高さ
     */
    public static Vec3 findSpawn(ServerLevel level, double width, double height) {
        int cx = CompetitiveConfig.arenaCenterX;
        int cz = CompetitiveConfig.arenaCenterZ;
        // 動き出してすぐ木に挟まらないよう、体より少し広い空間を求める
        double roomWidth = width + 2.0;
        double roomHeight = height + 1.0;

        for (int radius = 0; radius <= SEARCH_RADIUS; radius += 3) {
            int steps = radius == 0 ? 1 : 12;
            for (int i = 0; i < steps; i++) {
                double angle = Math.PI * 2 * i / steps;
                int x = cx + (int) Math.round(Math.cos(angle) * radius);
                int z = cz + (int) Math.round(Math.sin(angle) * radius);
                OptionalInt y = SpawnLocator.surfaceY(level, x, z);
                if (y.isEmpty()) continue;
                Vec3 feet = new Vec3(x + 0.5, y.getAsInt(), z + 0.5);
                if (SpawnLocator.isFree(level, feet, roomWidth, roomHeight)
                        && SpawnLocator.hasFooting(level, feet, width)) {
                    return feet;
                }
            }
        }

        if (CompetitiveConfig.bossClearTerrain) {
            ChaosRaidRace.LOGGER.info("中央に平地がないため、ボス用に整地します");
            return build(level, CLEAR_RADIUS);
        }
        return new Vec3(cx + 0.5, SpawnLocator.surfaceY(level, cx, cz).orElse(level.getSeaLevel() + 1), cz + 0.5);
    }

    /**
     * 中央に円形のアリーナを作る。
     *
     * @param radius 半径
     * @return アリーナ中央の足元座標
     */
    public static Vec3 build(ServerLevel level, int radius) {
        int cx = CompetitiveConfig.arenaCenterX;
        int cz = CompetitiveConfig.arenaCenterZ;
        int floor = SpawnLocator.surfaceY(level, cx, cz).orElse(level.getSeaLevel() + 1);
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                BlockPos base = new BlockPos(cx + dx, floor - 1, cz + dz);
                replace(level, base, Blocks.STONE_BRICKS.defaultBlockState());
                for (int dy = 1; dy <= CLEAR_HEIGHT; dy++) {
                    replace(level, base.above(dy), Blocks.AIR.defaultBlockState());
                }
            }
        }
        return new Vec3(cx + 0.5, floor, cz + 0.5);
    }

    /**
     * 中央付近のチャンクを強制ロードする。
     * 近くに誰もいないときにボスが消えたり止まったりするのを防ぐ。
     */
    public static void setLoaded(ServerLevel level, boolean loaded) {
        int cx = CompetitiveConfig.arenaCenterX >> 4;
        int cz = CompetitiveConfig.arenaCenterZ >> 4;
        for (int dx = -CHUNK_RADIUS; dx <= CHUNK_RADIUS; dx++) {
            for (int dz = -CHUNK_RADIUS; dz <= CHUNK_RADIUS; dz++) {
                level.setChunkForced(cx + dx, cz + dz, loaded);
            }
        }
    }

    private static void replace(ServerLevel level, BlockPos pos, BlockState state) {
        BlockState current = level.getBlockState(pos);
        // チェスト等の中身と岩盤は壊さない
        if (current.equals(state) || current.hasBlockEntity() || current.is(Blocks.BEDROCK)) return;
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
    }
}
