package io.seragl.chaosraidrace.boss;

import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.base.BaseProtectionManager;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.util.SpawnLocator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 中ボスが事故で死んだり動けなくなったりしないよう見張るクラス。
 */
public final class BossGuard {

    /** この時間（tick）埋まったままなら救出する */
    private static final int STUCK_LIMIT_TICKS = 60;

    private final BaseProtectionManager baseProtection;
    private int stuckTicks = 0;

    public BossGuard(BaseProtectionManager baseProtection) {
        this.baseProtection = baseProtection;
    }

    /**
     * 新しいボスの監視を始める。
     */
    public void start() {
        stuckTicks = 0;
    }

    /**
     * 地形や環境による事故ダメージかどうか。ボスはこれらを受けない。
     */
    public static boolean isAccident(DamageSource source) {
        return source.is(DamageTypes.IN_WALL) || source.is(DamageTypes.FALL)
                || source.is(DamageTypes.DROWN) || source.is(DamageTypes.CRAMMING)
                || source.is(DamageTypes.LAVA) || source.is(DamageTypes.HOT_FLOOR)
                || source.is(DamageTypes.CACTUS) || source.is(DamageTypes.SWEET_BERRY_BUSH)
                || source.is(DamageTypes.FALLING_BLOCK) || source.is(DamageTypes.FALLING_STALACTITE)
                || source.is(DamageTypes.STALAGMITE) || source.is(DamageTypes.FREEZE)
                || source.is(DamageTypes.OUTSIDE_BORDER) || source.is(DamageTypes.FELL_OUT_OF_WORLD);
    }

    /**
     * 毎ティックの監視処理。
     */
    public void tick(ServerLevel level, Mob boss) {
        // ウォーデンは放置されると地中へ帰って消えるため、帰還までの時間を延ばし続ける
        if (boss instanceof Warden && boss.tickCount % 20 == 0) {
            keepWarden(boss);
        }
        if (boss.tickCount % 5 == 0) {
            trampleTrees(level, boss);
        }

        boolean stuck = boss.isInWall() || boss.isUnderWater();
        stuckTicks = stuck ? stuckTicks + 1 : 0;
        if (stuckTicks >= STUCK_LIMIT_TICKS || isTooFar(boss)) {
            returnToArena(level, boss);
        }
    }

    /**
     * ウォーデンが地中へ帰らないようにする。
     */
    public static void keepWarden(Mob boss) {
        boss.getBrain().setMemoryWithExpiry(MemoryModuleType.DIG_COOLDOWN, Unit.INSTANCE, 1200L);
    }

    private static boolean isTooFar(Mob boss) {
        double dx = boss.getX() - CompetitiveConfig.arenaCenterX;
        double dz = boss.getZ() - CompetitiveConfig.arenaCenterZ;
        int leash = CompetitiveConfig.bossLeashRadius;
        return dx * dx + dz * dz > leash * leash || boss.getY() < boss.level().getMinY();
    }

    private void returnToArena(ServerLevel level, Mob boss) {
        Vec3 pos = BossArena.findSpawn(level, boss.getBbWidth(), boss.getBbHeight());
        boss.getNavigation().stop();
        boss.setDeltaMovement(Vec3.ZERO);
        boss.teleportTo(pos.x, pos.y, pos.z);
        boss.resetFallDistance();
        stuckTicks = 0;
        ChaosRaidRace.LOGGER.info("中ボスを中央へ戻しました");
    }

    /**
     * 体に触れている葉と原木をなぎ倒す。mobGriefing が無効でも進めるようにするための処理。
     */
    private void trampleTrees(ServerLevel level, Mob boss) {
        AABB box = boss.getBoundingBox().inflate(0.8, 0.0, 0.8);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(box.getMinPosition()),
                BlockPos.containing(box.getMaxPosition()))) {
            if (SpawnLocator.isTree(level.getBlockState(pos)) && !baseProtection.isInsideAnyBase(pos)) {
                level.destroyBlock(pos, false, boss);
            }
        }
    }
}
