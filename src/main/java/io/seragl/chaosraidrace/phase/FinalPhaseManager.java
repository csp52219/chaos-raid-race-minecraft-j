package io.seragl.chaosraidrace.phase;

import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.util.PlayerUtil;
import io.seragl.chaosraidrace.score.ScoreManager;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.*;

/**
 * 最終フェーズ（エンド決戦）を管理するクラス。
 */
public final class FinalPhaseManager {

    private final TeamManager teamManager;
    private final ScoreManager scoreManager;
    private final AnnouncementManager announcements;

    private boolean active = false;
    private boolean dragonDefeated = false;
    private int tickCounter = 0;
    /** エンドラの不在を確認し始めるまでの時間（tick） */
    private static final int DRAGON_CHECK_DELAY = 10 * 20;

    // エンドのチーム別スタート地点
    private static final BlockPos DEFAULT_START = new BlockPos(0, 64, 20);
    /** スタート地点でショップを使える半径 */
    private static final int SHOP_RADIUS = 10;
    private static final Map<String, BlockPos> END_START_POINTS = Map.of(
            "teamA", new BlockPos(20, 64, 0),
            "teamB", new BlockPos(-20, 64, 0),
            "teamC", new BlockPos(0, 64, 20)
    );

    public FinalPhaseManager(TeamManager teamManager, ScoreManager scoreManager, AnnouncementManager announcements) {
        this.teamManager = teamManager;
        this.scoreManager = scoreManager;
        this.announcements = announcements;
    }

    /**
     * 最終フェーズを開始する。
     */
    public void start(MinecraftServer server) {
        active = true;
        tickCounter = 0;
        dragonDefeated = false;

        ServerLevel end = server.getLevel(Level.END);
        if (end == null) {
            ChaosRaidRace.LOGGER.error("エンドディメンションが見つかりません");
            return;
        }

        // エンダーマンを一掃
        end.getEntities(EntityType.ENDERMAN, e -> true).forEach(e -> e.discard());
        ChaosRaidRace.LOGGER.info("エンダーマンを一掃しました");

        // keepInventoryを有効化（最終フェーズ中はアイテムロストなし）
        server.getGameRules().set(GameRules.KEEP_INVENTORY, true, server);
        ChaosRaidRace.LOGGER.info("keepInventoryを有効化しました");

        // プレイヤーをエンドにTPし、矢を補給する
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            // 死亡画面の参加者はリスポーン時に転送する
            if (player.isSpectator() || !player.isAlive()) continue;
            PlayerUtil.teleportSafely(player, end, getStartPoint(player));
            applyRespawnInvincibility(player);
            PlayerUtil.giveArrows(player, CompetitiveConfig.finalPhaseArrows);
        }

        // 演出
        announcements.showFinalPhaseStart(server);

        ChaosRaidRace.LOGGER.info("最終フェーズを開始しました");
    }

    /**
     * 所属チームのスタート地点を返す。
     */
    private BlockPos getStartPoint(ServerPlayer player) {
        return teamManager.getPlayerTeam(player.getUUID())
                .map(t -> END_START_POINTS.getOrDefault(t.getId(), DEFAULT_START))
                .orElse(DEFAULT_START);
    }

    /**
     * エンドで買い物ができる場所（自チームのスタート地点の近く）にいるかどうか。
     */
    public boolean isNearStartPoint(ServerPlayer player) {
        return active && player.level().dimension() == Level.END
                && getStartPoint(player).distSqr(player.blockPosition()) <= SHOP_RADIUS * SHOP_RADIUS;
    }

    /**
     * エンダードラゴンを召喚する。通常はバニラのドラゴン戦が自動で出すため、
     * 現れなかった場合とGMコマンドでのみ使う。
     */
    public void spawnDragon(MinecraftServer server) {
        ServerLevel end = server.getLevel(Level.END);
        if (end == null) return;

        var dragon = EntityType.ENDER_DRAGON.create(end, EntitySpawnReason.COMMAND);
        if (dragon != null) {
            dragon.setPos(0, 80, 0);
            end.addFreshEntity(dragon);
            ChaosRaidRace.LOGGER.info("エンダードラゴンを召喚しました");
        }
    }

    /**
     * エンドでのリスポーン位置を取得する。
     */
    public BlockPos getSafeRespawnPos(ServerPlayer player) {
        for (BlockPos candidate : GameConfig.END_RESPAWN_CANDIDATES) {
            boolean enemyNearby = false;
            for (ServerPlayer other : player.level().getServer().getPlayerList().getPlayers()) {
                if (other == player || other.level().dimension() != Level.END) continue;
                Optional<GameTeam> otherTeam = teamManager.getPlayerTeam(other.getUUID());
                Optional<GameTeam> playerTeam = teamManager.getPlayerTeam(player.getUUID());
                if (otherTeam.isPresent() && playerTeam.isPresent()
                        && !otherTeam.get().getId().equals(playerTeam.get().getId())) {
                    if (other.blockPosition().distSqr(candidate) < GameConfig.RESPAWN_SAFE_RADIUS * GameConfig.RESPAWN_SAFE_RADIUS) {
                        enemyNearby = true;
                        break;
                    }
                }
            }
            if (!enemyNearby) return candidate;
        }
        return GameConfig.END_RESPAWN_CANDIDATES.getFirst();
    }

    /**
     * リスポーン無敵を付与する。
     */
    public void applyRespawnInvincibility(ServerPlayer player) {
        player.addEffect(new MobEffectInstance(
                MobEffects.RESISTANCE, 60, 255, false, false));
    }

    /**
     * 最終フェーズが有効かどうか。
     */
    public boolean isActive() { return active; }

    /**
     * 毎ティック処理（エンダーマン抑制・エンドからの離脱防止・ガイド表示）。
     */
    public void tick(MinecraftServer server) {
        if (!active) return;
        tickCounter++;
        if (tickCounter == 30 * 20) announcements.showEndGuides(server);
        if (tickCounter % 20 != 0) return;

        ServerLevel end = server.getLevel(Level.END);
        if (end == null) return;
        end.getEntities(EntityType.ENDERMAN, e -> true).forEach(e -> e.discard());

        // 帰還ポータルや再接続でエンドの外に出た参加者を連れ戻す
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.level() != end && PlayerUtil.isCompetitor(player) && player.isAlive()
                    && teamManager.getPlayerTeam(player.getUUID()).isPresent()) {
                PlayerUtil.teleportSafely(player, end, getSafeRespawnPos(player));
                applyRespawnInvincibility(player);
            }
        }

        if (tickCounter >= DRAGON_CHECK_DELAY && !dragonDefeated && end.getDragons().isEmpty()) {
            ChaosRaidRace.LOGGER.info("エンドラが現れていないため召喚します");
            spawnDragon(server);
        }
    }

    /**
     * エンドクリスタルが壊されたときの処理。壊した本人のチームに加点する。
     *
     * @param source 破壊の原因
     */
    public void onCrystalDestroyed(DamageSource source) {
        if (!active || !(source.getEntity() instanceof ServerPlayer player)) return;
        teamManager.getPlayerTeam(player.getUUID()).ifPresent(team -> {
            scoreManager.addScoreRaw(team, GameConfig.CRYSTAL_KILL_TOTAL, GameConfig.CRYSTAL_KILL_WALLET);
            player.sendOverlayMessage(Component.literal(
                    "§e[クリスタル破壊] 累計+" + GameConfig.CRYSTAL_KILL_TOTAL
                            + "pt / 消費+" + GameConfig.CRYSTAL_KILL_WALLET + "pt"));
        });
    }

    /**
     * リスポーンした参加者を安全な場所へ送り、矢を最低本数まで補充する。
     */
    public void onRespawn(ServerPlayer player) {
        ServerLevel end = player.level().getServer().getLevel(Level.END);
        if (end == null) return;
        PlayerUtil.teleportSafely(player, end, getSafeRespawnPos(player));
        applyRespawnInvincibility(player);
        int missing = CompetitiveConfig.endRespawnMinArrows - PlayerUtil.count(player, Items.ARROW);
        if (missing > 0) PlayerUtil.giveArrows(player, missing);
    }

    /**
     * エンドラが討伐されたかどうか。
     */
    public boolean isDragonDefeated() { return dragonDefeated; }

    /**
     * エンドラ討伐を記録する。
     */
    public void setDragonDefeated(boolean defeated) { this.dragonDefeated = defeated; }

    /**
     * リセットする。
     */
    public void reset() {
        active = false;
        dragonDefeated = false;
        tickCounter = 0;
    }

    /**
     * keepInventoryを無効化する（ゲーム終了時に呼び出す）。
     */
    public void disableKeepInventory(MinecraftServer server) {
        server.getGameRules().set(GameRules.KEEP_INVENTORY, false, server);
    }
}
