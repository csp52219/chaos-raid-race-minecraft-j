package io.seragl.chaosraidrace.util;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * 窒息・落下・水没を避けて、エンティティを置ける座標を探すユーティリティ。
 */
public final class SpawnLocator {

    private SpawnLocator() {}

    /**
     * 木（葉・原木）を無視した地表のY座標を返す。
     *
     * @return 立てるY座標。水面・溶岩・奈落の場合は空
     */
    public static OptionalInt surfaceY(ServerLevel level, int x, int z) {
        level.getChunk(x >> 4, z >> 4);
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, top, z);
        while (pos.getY() >= level.getMinY()) {
            BlockState state = level.getBlockState(pos);
            if (!state.getFluidState().isEmpty()) return OptionalInt.empty();
            if (!isTree(state) && !state.getCollisionShape(level, pos).isEmpty()) {
                return OptionalInt.of(pos.getY() + 1);
            }
            pos.move(Direction.DOWN);
        }
        return OptionalInt.empty();
    }

    /**
     * 指定サイズの体がブロックにも液体にも重ならないかどうか。
     */
    public static boolean isFree(ServerLevel level, Vec3 feet, double width, double height) {
        AABB box = AABB.ofSize(feet.add(0, height / 2.0, 0), width, height, width).deflate(1.0E-3);
        return level.noBlockCollision(null, box) && !level.containsAnyLiquid(box);
    }

    /**
     * 足元全体に、段差2ブロック以内の地面があるかどうか。
     */
    public static boolean hasFooting(ServerLevel level, Vec3 feet, double width) {
        double r = width / 2.0;
        double[][] offsets = {{0, 0}, {r, r}, {r, -r}, {-r, r}, {-r, -r}};
        for (double[] offset : offsets) {
            Vec3 point = feet.add(offset[0], -1.0, offset[1]);
            if (level.noBlockCollision(null, AABB.ofSize(point, 0.1, 1.9, 0.1))) return false;
        }
        return true;
    }

    /**
     * 希望座標の近くで、プレイヤーが安全に立てる位置を上下に探す。
     * 屋内の拠点にも使えるよう、希望の高さに近い順に調べる。
     *
     * @param wanted 希望座標
     * @return 安全な足元座標。見つからない場合は地表、それもなければ希望座標
     */
    public static Vec3 safePlayerPos(ServerLevel level, BlockPos wanted) {
        level.getChunk(wanted.getX() >> 4, wanted.getZ() >> 4);
        for (int distance = 0; distance <= 32; distance++) {
            for (int sign = 1; sign >= -1; sign -= 2) {
                Optional<Vec3> found = standable(level, wanted.above(distance * sign));
                if (found.isPresent()) return found.get();
                if (distance == 0) break;
            }
        }
        OptionalInt surface = surfaceY(level, wanted.getX(), wanted.getZ());
        return Vec3.atBottomCenterOf(surface.isPresent() ? wanted.atY(surface.getAsInt()) : wanted);
    }

    /**
     * 葉・原木かどうか。
     */
    public static boolean isTree(BlockState state) {
        return state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS);
    }

    private static Optional<Vec3> standable(ServerLevel level, BlockPos pos) {
        Vec3 feet = Vec3.atBottomCenterOf(pos);
        boolean ground = !level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty();
        return ground && isFree(level, feet, 0.6, 1.8) ? Optional.of(feet) : Optional.empty();
    }
}
