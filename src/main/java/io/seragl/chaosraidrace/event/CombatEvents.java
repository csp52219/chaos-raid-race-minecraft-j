package io.seragl.chaosraidrace.event;

import io.seragl.chaosraidrace.boss.BossGuard;
import io.seragl.chaosraidrace.boss.BossManager;
import io.seragl.chaosraidrace.chaos.rules.LowGravityRule;
import io.seragl.chaosraidrace.chaos.rules.PacifistRule;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.game.GameManager;
import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.mob.MobSpawnManager;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * ダメージ・討伐・死亡に関するイベントを登録するクラス。
 */
public final class CombatEvents {

    private final GameManager game;
    private final Random random = new Random();

    /** 不殺の誓いのダメージ反射の無限ループ防止用 */
    private final Set<UUID> reflecting = new HashSet<>();

    public CombatEvents(GameManager game) {
        this.game = game;
    }

    /**
     * イベントを登録する。
     */
    public void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register(this::allowDamage);

        // 生き残ったときの被ダメージ（致命傷は AFTER_DEATH 側で記録する）
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            BossManager bosses = game.getBossManager();
            if (bosses.isCurrentBoss(entity)) {
                bosses.recordDamage(source.getEntity() instanceof ServerPlayer p ? p : null);
            }
        });

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!game.isPlaying()) return;
            if (entity instanceof ServerPlayer victim) {
                onPlayerDeath(victim, source);
            } else if (game.getBossManager().isCurrentBoss(entity)) {
                game.getBossManager().onBossKilled(entity.level().getServer(), findKiller(entity, source));
            }
        });

        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((level, entity, killed, source) -> {
            if (!game.isPlaying() || !(entity instanceof ServerPlayer killer)) return;
            if (killed instanceof ServerPlayer || game.getBossManager().isCurrentBoss(killed)) return;
            if (killed.getType() == EntityType.ENDER_DRAGON) {
                onDragonKilled(level, killer);
            } else {
                onMobKilled(level, killer, killed);
            }
        });
    }

    private boolean allowDamage(LivingEntity entity, DamageSource source, float amount) {
        // 中ボスは地形や環境の事故では傷つかない
        if (game.getBossManager().isCurrentBoss(entity) && BossGuard.isAccident(source)) return false;

        if (source.is(DamageTypes.FALL)
                && game.getChaosRuleManager().getActive(LowGravityRule.class).isPresent()) return false;

        // 不殺の誓い: 与えたダメージを自分にも返す
        if (source.getEntity() instanceof ServerPlayer attacker && attacker != entity
                && game.getChaosRuleManager().getActive(PacifistRule.class).isPresent()
                && reflecting.add(attacker.getUUID())) {
            try {
                attacker.hurtServer(attacker.level(), entity.damageSources().thorns(entity), amount);
            } finally {
                reflecting.remove(attacker.getUUID());
            }
        }
        return true;
    }

    private void onPlayerDeath(ServerPlayer victim, DamageSource source) {
        boolean finalPhase = game.getFinalPhaseManager().isActive();
        game.getScoreManager().applyDeathPenalty(victim, finalPhase);
        game.getMissionManager().markFailed(victim, "pacifist");
        game.getPvpManager().onDeath(victim.level().getServer(), victim, findKiller(victim, source), finalPhase);
    }

    private void onDragonKilled(ServerLevel level, ServerPlayer killer) {
        game.getTeamManager().getPlayerTeam(killer.getUUID()).ifPresent(team -> {
            game.getScoreManager().addScoreRaw(team,
                    GameConfig.ENDER_DRAGON_LAST_HIT_TOTAL, GameConfig.ENDER_DRAGON_LAST_HIT_WALLET);
            game.getAnnouncements().showDragonSlain(level.getServer(), team.getDisplayName());
            game.getHighlights().record(100, killer.getName().getString() + "（" + team.getDisplayName()
                    + "）がエンダードラゴンを討伐");
        });
        game.getFinalPhaseManager().setDragonDefeated(true);
    }

    private void onMobKilled(ServerLevel level, ServerPlayer killer, LivingEntity mob) {
        game.getMobSpawnManager().getMobDefByType(mob.getType()).ifPresent(def -> {
            game.getScoreManager().addMobKillScore(killer, def.totalPt(), def.walletPt());
            game.getHighlights().count(killer, HighlightLog.Stat.MOB_KILL);
            game.getMissionManager().onMobKill(killer, mob, def.category() != MobSpawnManager.MobCategory.COMMON);
        });

        // スケルトン系は矢を確定で落とす
        if (mob instanceof AbstractSkeleton && mob.getType() != EntityType.WITHER_SKELETON) {
            int min = CompetitiveConfig.skeletonArrowMin;
            int max = Math.max(min, CompetitiveConfig.skeletonArrowMax);
            int count = min + random.nextInt(max - min + 1);
            if (count > 0) mob.spawnAtLocation(level, new ItemStack(Items.ARROW, count));
        }
    }

    /**
     * 倒したプレイヤーを返す。奈落に突き落とした場合なども、直前に攻撃した相手の手柄とする。
     */
    private static ServerPlayer findKiller(LivingEntity victim, DamageSource source) {
        if (source.getEntity() instanceof ServerPlayer player) return player;
        return victim.getKillCredit() instanceof ServerPlayer player ? player : null;
    }
}
