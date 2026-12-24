package io.seragl.chaosraidrace.chaos.rules;

import io.seragl.chaosraidrace.chaos.ChaosRule;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 「お豆腐建築ハンター」ルール。
 * ブロックを1つ壊すと隣接する同種ブロックが連鎖崩壊する。
 * 実際の処理はBlockBreakイベントリスナーから呼び出される。
 */
public final class ChainBreakRule implements ChaosRule {

    private static final int MAX_CHAIN = 32;

    private boolean active = false;

    @Override
    public String getId() { return "chain_break"; }

    @Override
    public String getName() { return "お豆腐建築ハンター"; }

    @Override
    public String getTitleText() { return "§6§l連鎖破壊"; }

    @Override
    public String getSubtitleText() { return "§fブロックを1つ壊すと隣接する同種も連鎖崩壊！"; }

    @Override
    public void activate(MinecraftServer server) { active = true; }

    @Override
    public void tick(MinecraftServer server) { /* イベントリスナーで処理 */ }

    @Override
    public void deactivate(MinecraftServer server) { active = false; }

    /**
     * 連鎖破壊が有効かどうか。
     */
    public boolean isActive() { return active; }

    /**
     * 連鎖破壊を実行する。起点のブロックは既に壊れているため、隣接ブロックから探索する。
     *
     * @param level     対象ワールド
     * @param pos       起点座標
     * @param block     対象ブロック種
     * @param player    破壊したプレイヤー。適正ツールでない場合はドロップしない
     * @param breakable 壊してよい座標かどうか（拠点保護用）
     * @return 連鎖で壊したブロック数
     */
    public int performChainBreak(ServerLevel level, BlockPos pos, Block block,
                                 ServerPlayer player, Predicate<BlockPos> breakable) {
        if (!active) return 0;

        Queue<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        queue.add(pos);
        visited.add(pos);
        int count = 0;

        while (!queue.isEmpty()) {
            BlockPos current = queue.poll();
            for (Direction direction : Direction.values()) {
                BlockPos next = current.relative(direction);
                if (count >= MAX_CHAIN) return count;
                if (!visited.add(next)) continue;
                BlockState state = level.getBlockState(next);
                if (state.getBlock() != block || !breakable.test(next)) continue;
                level.destroyBlock(next, player.hasCorrectToolForDrops(state), player);
                queue.add(next);
                count++;
            }
        }
        return count;
    }
}
