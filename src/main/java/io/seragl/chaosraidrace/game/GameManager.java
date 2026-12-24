package io.seragl.chaosraidrace.game;

import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.base.BaseProtectionManager;
import io.seragl.chaosraidrace.boss.BossManager;
import io.seragl.chaosraidrace.chaos.ChaosRule;
import io.seragl.chaosraidrace.chaos.ChaosRuleManager;
import io.seragl.chaosraidrace.chaos.RuleDraft;
import io.seragl.chaosraidrace.chaos.rules.HappyMobRule;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.disconnect.DisconnectManager;
import io.seragl.chaosraidrace.environment.EnvironmentManager;
import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.mission.MissionManager;
import io.seragl.chaosraidrace.mob.MobSpawnManager;
import io.seragl.chaosraidrace.phase.FinalPhaseManager;
import io.seragl.chaosraidrace.pvp.DogTagManager;
import io.seragl.chaosraidrace.pvp.PvpManager;
import io.seragl.chaosraidrace.raid.VaultRaidManager;
import io.seragl.chaosraidrace.score.ScoreManager;
import io.seragl.chaosraidrace.shop.ShopManager;
import io.seragl.chaosraidrace.supply.SupplyDropManager;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import io.seragl.chaosraidrace.ui.BossBarManager;
import io.seragl.chaosraidrace.ui.ScoreboardDisplay;
import io.seragl.chaosraidrace.ui.VanillaTeamSync;
import io.seragl.chaosraidrace.util.PlayerUtil;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import java.text.NumberFormat;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * ゲーム全体の進行を管理する中央マネージャー。
 * 各サブシステムを統括し、フェーズ遷移・タイマー・イベントを制御する。
 */
public final class GameManager {

    // サブシステム（依存される側から順に生成する）
    private final GameTimer timer = new GameTimer();
    private final TeamManager teamManager = new TeamManager();
    private final ScoreManager scoreManager = new ScoreManager(teamManager);
    private final HighlightLog highlights = new HighlightLog(timer);
    private final AnnouncementManager announcements = new AnnouncementManager();
    private final BossBarManager bossBarManager = new BossBarManager();
    private final ScoreboardDisplay scoreboardDisplay = new ScoreboardDisplay(teamManager);
    private final VanillaTeamSync teamSync = new VanillaTeamSync(teamManager);
    private final BaseProtectionManager baseProtection = new BaseProtectionManager(teamManager);
    private final MissionManager missionManager = new MissionManager(teamManager, scoreManager, announcements);
    private final RuleDraft ruleDraft = new RuleDraft(teamManager, announcements, highlights);
    private final ChaosRuleManager chaosRuleManager = new ChaosRuleManager(timer, ruleDraft, baseProtection,
            player -> missionManager.markFailed(player, "stop_and_die"), new RuleHooks());
    private final BossManager bossManager =
            new BossManager(teamManager, scoreManager, announcements, highlights, baseProtection);
    private final ShopManager shopManager = new ShopManager(teamManager);
    private final EnvironmentManager environmentManager = new EnvironmentManager();
    private final MobSpawnManager mobSpawnManager = new MobSpawnManager(teamManager, baseProtection);
    private final FinalPhaseManager finalPhaseManager = new FinalPhaseManager(teamManager, scoreManager, announcements);
    private final DisconnectManager disconnectManager = new DisconnectManager();
    private final DogTagManager dogTagManager =
            new DogTagManager(teamManager, scoreManager, baseProtection, announcements, highlights);
    private final PvpManager pvpManager =
            new PvpManager(timer, teamManager, scoreManager, announcements, highlights, dogTagManager);
    private final SupplyDropManager supplyDropManager =
            new SupplyDropManager(timer, teamManager, scoreManager, announcements, highlights, baseProtection);
    private final VaultRaidManager vaultRaidManager =
            new VaultRaidManager(timer, teamManager, scoreManager, announcements, highlights);
    private final EndCeremony ceremony =
            new EndCeremony(teamManager, announcements, scoreboardDisplay, highlights);

    /** リスポーン後にどこでも買い物できる時間（tick） */
    private static final int SHOP_GRACE_TICKS = 10 * 20;
    private final Map<UUID, Integer> respawnTicks = new HashMap<>();
    /** リスポーン後の移動を待っているプレイヤー */
    private final Set<UUID> pendingRespawns = new HashSet<>();

    private GamePhase lastPhase = GamePhase.WAITING;

    /** Warden前兆演出用の遅延スポーンカウンター（-1=無効） */
    private int wardenSpawnDelay = -1;

    /**
     * カオスルールの切り替わりをミッションと最下位救済に伝える。
     */
    private final class RuleHooks implements ChaosRuleManager.Listener {
        @Override
        public void onActivated(MinecraftServer server, List<ChaosRule> rules) {
            // 半額券は次のルール切り替えまで
            teamManager.getAllTeams().forEach(GameTeam::deactivateUnderdog);
            missionManager.onRuleChange(rules, server);
        }

        @Override
        public void onNaturalEnd(MinecraftServer server, List<ChaosRule> rules) {
            missionManager.onRuleEnd(server);
        }
    }

    // === アクセサ ===
    public GameTimer getTimer() { return timer; }
    public TeamManager getTeamManager() { return teamManager; }
    public ScoreManager getScoreManager() { return scoreManager; }
    public AnnouncementManager getAnnouncements() { return announcements; }
    public BossBarManager getBossBarManager() { return bossBarManager; }
    public ScoreboardDisplay getScoreboardDisplay() { return scoreboardDisplay; }
    public ChaosRuleManager getChaosRuleManager() { return chaosRuleManager; }
    public BossManager getBossManager() { return bossManager; }
    public ShopManager getShopManager() { return shopManager; }
    public EnvironmentManager getEnvironmentManager() { return environmentManager; }
    public BaseProtectionManager getBaseProtection() { return baseProtection; }
    public MobSpawnManager getMobSpawnManager() { return mobSpawnManager; }
    public MissionManager getMissionManager() { return missionManager; }
    public FinalPhaseManager getFinalPhaseManager() { return finalPhaseManager; }
    public DisconnectManager getDisconnectManager() { return disconnectManager; }
    public HighlightLog getHighlights() { return highlights; }
    public RuleDraft getRuleDraft() { return ruleDraft; }
    public PvpManager getPvpManager() { return pvpManager; }
    public SupplyDropManager getSupplyDropManager() { return supplyDropManager; }
    public VaultRaidManager getVaultRaidManager() { return vaultRaidManager; }

    /**
     * 競技が進行中（結果発表中は含まない）かどうか。
     */
    public boolean isPlaying() {
        return timer.isRunning() && !ceremony.isRunning();
    }

    /**
     * リスポーンしたプレイヤーの移動を予約する。
     * リスポーン処理の最中は接続が古いプレイヤーを指しており、すぐテレポートしても効かないため、
     * 次のtickで実行する。
     */
    public void queueRespawn(ServerPlayer player) {
        if (timer.isRunning()) pendingRespawns.add(player.getUUID());
    }

    /**
     * 予約されたリスポーン後の処理を行う。
     */
    private void processRespawns(MinecraftServer server) {
        if (pendingRespawns.isEmpty()) return;
        for (UUID id : List.copyOf(pendingRespawns)) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null || !player.isAlive()) continue;
            respawnTicks.put(id, timer.getElapsedTicks());
            if (finalPhaseManager.isActive()) {
                finalPhaseManager.onRespawn(player);
            } else if (player.getRespawnConfig() == null) {
                // ベッド未設定なら自拠点に戻す
                teamManager.getPlayerTeam(id)
                        .flatMap(team -> baseProtection.getTeamSpawnPoint(team.getId()))
                        .ifPresent(pos -> PlayerUtil.teleportSafely(player, server.overworld(), pos));
            }
        }
        pendingRespawns.clear();
        environmentManager.applyNightVision(server);
    }

    /**
     * ショップを使える場所・状況かどうか。
     * 自拠点内、エンドの自チームのスタート地点付近、リスポーン直後に使える。
     */
    public boolean canUseShop(ServerPlayer player) {
        if (player.level().dimension() == Level.OVERWORLD && baseProtection.isPlayerInOwnBase(player)) return true;
        if (finalPhaseManager.isNearStartPoint(player)) return true;
        Integer respawned = respawnTicks.get(player.getUUID());
        return respawned != null && timer.getElapsedTicks() - respawned <= SHOP_GRACE_TICKS;
    }

    /**
     * ゲームを開始する。チーム編成は維持し、未所属の参加者だけ自動で振り分ける。
     *
     * @return 既に進行中で開始できなかった場合false
     */
    public boolean startGame(MinecraftServer server) {
        if (timer.isRunning()) return false;
        ChaosRaidRace.LOGGER.info("=== カオス・レイド・レース ゲーム開始 ===");

        resetGame(server);
        teamManager.autoAssign(server);
        teamSync.sync(server);
        environmentManager.setupGameEnvironment(server);
        scoreboardDisplay.setGlitchMode(false);
        scoreboardDisplay.initialize(server);

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            bossBarManager.addPlayer(player);
            if (player.isSpectator()) continue;
            player.getInventory().clearContent();
            distributeInitialItems(player);
            teamManager.getPlayerTeam(player.getUUID())
                    .map(t -> GameConfig.TEAM_BASE_CENTERS.get(t.getId()))
                    .ifPresent(base -> PlayerUtil.teleportSafely(player, server.overworld(), base));
        }
        bossBarManager.show();

        mobSpawnManager.enable();
        chaosRuleManager.start();
        timer.start();
        lastPhase = GamePhase.PREPARATION;
        announcements.showGameStart(server);
        return true;
    }

    /**
     * 毎ティックの処理。
     */
    public void tick(MinecraftServer server) {
        if (!timer.isRunning()) return;
        processRespawns(server);
        if (timer.isPaused()) return;

        if (ceremony.isRunning()) {
            if (ceremony.tick(server)) {
                timer.reset();
                ChaosRaidRace.LOGGER.info("ゲーム終了セレモニーが完了しました");
            } else if (timer.isSecondBoundary()) {
                scoreboardDisplay.update(server, timer.formatTime());
            }
            timer.tick();
            return;
        }

        timer.tick();
        GamePhase currentPhase = timer.getCurrentPhase();
        if (currentPhase == GamePhase.ENDED) {
            endGame(server);
            return;
        }
        if (currentPhase != lastPhase) {
            onPhaseChange(server, lastPhase, currentPhase);
            lastPhase = currentPhase;
        }

        // 各サブシステムのtick
        environmentManager.tick(server);
        chaosRuleManager.tick(server);
        scoreManager.setHappyMobActive(chaosRuleManager.getActive(HappyMobRule.class).isPresent());
        bossManager.tick(server);
        mobSpawnManager.tick(server);
        missionManager.checkCompletion(server);
        finalPhaseManager.tick(server);

        if (timer.isSecondBoundary()) {
            tickSecond(server, currentPhase);
        }
        tickSchedule(server);
    }

    /**
     * 毎秒の処理。
     */
    private void tickSecond(MinecraftServer server, GamePhase phase) {
        pvpManager.tick(server);
        if (phase != GamePhase.FINAL) {
            dogTagManager.tick(server);
            supplyDropManager.tick(server);
            vaultRaidManager.tick(server);
        }
        if (timer.getElapsedSeconds() % 5 == 0) teamSync.sync(server);
        updateUI(server);
    }

    /**
     * 決まった時刻に起きるイベントの処理。
     */
    private void tickSchedule(MinecraftServer server) {
        checkBossSpawn(server);
        checkWardenPreSpawn(server);
        if (wardenSpawnDelay > 0 && --wardenSpawnDelay == 0) {
            bossManager.spawnBoss(server, 2);
            wardenSpawnDelay = -1;
        }

        if (timer.justReachedMinute(CompetitiveConfig.midReportMinute)) {
            showMidScoreReport(server);
        }
        if (timer.justReachedMinute(CompetitiveConfig.lateMultiplierMinute)) {
            scoreManager.setLateGameMultiplier(true);
            announcements.broadcast(server, "§6§l全討伐Pt " + GameConfig.LOOT_MULTIPLIER_LATE_GAME
                    + "倍！ラストスパート！");
        }
        int finalStart = GameConfig.FINAL_PHASE_START_MINUTES * 60;
        if (timer.justReachedSecond(finalStart - 120)) {
            announcements.broadcast(server, "§c§l【最終フェーズまで 2:00】装備を整えろ！ ドッグタグは今のうちに拠点へ！");
        }
        if (timer.justReachedSecond(finalStart - 30)) {
            announcements.broadcast(server, "§4§l【警告】30秒後、エンドへ強制転送されます！");
        }
    }

    /**
     * GMがフェーズを強制移行した後に呼ぶ。
     */
    public void onTimeJump() {
        chaosRuleManager.resync();
        vaultRaidManager.reset();
        scoreManager.setLateGameMultiplier(timer.getElapsedMinutes() >= CompetitiveConfig.lateMultiplierMinute);
    }

    /**
     * フェーズ遷移時の処理。
     */
    private void onPhaseChange(MinecraftServer server, GamePhase from, GamePhase to) {
        ChaosRaidRace.LOGGER.info("フェーズ遷移: {} → {}", from.getDisplayName(), to.getDisplayName());

        switch (to) {
            case EARLY -> {
                // 準備フェーズ終了 → PvP解禁
                environmentManager.setPvpEnabled(server, true);
                announcements.broadcast(server, "§e§lPvP解禁！カオスルール開始！");
            }
            case MIDDLE -> {
                announcements.broadcast(server, "§6§l後半戦突入！ルール2枚同時発動解禁！");
            }
            case LATE -> {
                announcements.broadcast(server, "§c§l終盤戦！最終フェーズに向けて備えろ！");
            }
            case FINAL -> {
                // オーバーワールドの要素を片付ける
                environmentManager.setPvpEnabled(server, true);
                chaosRuleManager.stopAll(server, true);
                bossManager.killCurrentBoss();
                wardenSpawnDelay = -1;
                mobSpawnManager.disable();
                mobSpawnManager.discardAll();
                vaultRaidManager.reset();
                supplyDropManager.reset(server);
                dogTagManager.expireAll(server);
                // 最終フェーズ開始
                finalPhaseManager.start(server);
                // スコアバグ演出ON
                scoreboardDisplay.setGlitchMode(true);
            }
            case ENDED -> {
                // endGame で処理
            }
            default -> {}
        }
    }

    /**
     * ゲームを終了し、結果発表を始める。
     */
    public void endGame(MinecraftServer server) {
        if (!isPlaying()) return;
        ChaosRaidRace.LOGGER.info("=== カオス・レイド・レース ゲーム終了 ===");
        stopSubsystems(server, true);
        environmentManager.setPvpEnabled(server, false);
        lastPhase = GamePhase.ENDED;
        ceremony.start(server);
    }

    /**
     * 進行中の要素をすべて止める。
     */
    private void stopSubsystems(MinecraftServer server, boolean natural) {
        chaosRuleManager.stopAll(server, natural);
        missionManager.reset();
        mobSpawnManager.disable();
        mobSpawnManager.discardAll();
        bossManager.killCurrentBoss();
        supplyDropManager.reset(server);
        vaultRaidManager.reset();
        if (finalPhaseManager.isActive()) finalPhaseManager.disableKeepInventory(server);
        finalPhaseManager.reset();
        wardenSpawnDelay = -1;
    }

    /**
     * ゲームを一時停止する。
     */
    public void pauseGame() {
        timer.pause();
    }

    /**
     * ゲームを再開する。
     */
    public void resumeGame() {
        timer.resume();
    }

    /**
     * チーム編成を残して、進行とスコアをリセットする。
     */
    public void resetGame(MinecraftServer server) {
        stopSubsystems(server, false);
        ceremony.cancel();
        timer.reset();
        teamManager.resetScores();
        scoreManager.reset();
        pvpManager.reset();
        respawnTicks.clear();
        pendingRespawns.clear();
        highlights.reset();
        disconnectManager.reset();
        scoreboardDisplay.setGlitchMode(false);
        scoreboardDisplay.remove(server);
        teamSync.remove(server);
        bossBarManager.reset();
        lastPhase = GamePhase.WAITING;
        ChaosRaidRace.LOGGER.info("ゲームをリセットしました");
    }

    /**
     * 中ボス出現チェック。
     */
    private void checkBossSpawn(MinecraftServer server) {
        for (int i = 0; i < GameConfig.BOSS_SPAWN_MINUTES.length; i++) {
            if (timer.justReachedMinute(GameConfig.BOSS_SPAWN_MINUTES[i])) {
                if (i == 2) {
                    // Warden（第3弾）は前兆演出後に遅延スポーン
                    // 全員に暗闇3秒付与
                    for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                        player.addEffect(new MobEffectInstance(
                                MobEffects.DARKNESS, 60, 0, false, false));
                    }
                    // 3秒後（60tick）にスポーン
                    wardenSpawnDelay = 60;
                } else {
                    bossManager.spawnBoss(server, i);
                }
            }
        }
    }

    /**
     * Warden前兆演出チェック（T-5:00, T-3:00）。
     */
    private void checkWardenPreSpawn(MinecraftServer server) {
        if (GameConfig.BOSS_SPAWN_MINUTES.length < 3) return;
        int warden = GameConfig.BOSS_SPAWN_MINUTES[2];
        // T-5:00: 警告チャット
        if (timer.justReachedMinute(warden - 5)) {
            announcements.broadcast(server, "§4§l【最終警告】地の底から何かが来る...");
        }
        // T-3:00: 地鳴りSE
        if (timer.justReachedMinute(warden - 3)) {
            announcements.broadcast(server, "§4§l地面が揺れている...");
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                player.connection.send(new ClientboundSoundPacket(
                        Holder.direct(SoundEvents.WARDEN_AMBIENT), SoundSource.HOSTILE,
                        player.getX(), player.getY(), player.getZ(),
                        1.0f, 0.5f, 0L));
            }
        }
    }

    /**
     * 中間スコア発表。
     */
    private void showMidScoreReport(MinecraftServer server) {
        List<GameTeam> ranked = teamManager.getTeamsRanked();
        StringBuilder sb = new StringBuilder("§6=== 中間スコア発表（" + timer.getElapsedMinutes() + "分経過）===\n");
        for (int i = 0; i < ranked.size(); i++) {
            GameTeam t = ranked.get(i);
            sb.append(i + 1).append("位 ").append(t.getColor())
                    .append(t.getDisplayName()).append("§f: ")
                    .append(NumberFormat.getInstance().format(t.getTotalScore())).append(" pt");
            if (t == teamManager.getLowestScoreTeam().orElse(null)) {
                sb.append("  ← 最下位チームに救済発動");
            }
            sb.append("\n");
        }
        sb.append("§6================================");

        announcements.showMidScoreReport(server, sb.toString());

        // 最下位救済
        teamManager.getLowestScoreTeam().ifPresent(lowest -> {
            lowest.activateUnderdog(GameConfig.UNDERDOG_USE_LIMIT);
            announcements.broadcast(server, "§a[最下位救済] " + lowest.getDisplayName()
                    + "にショップ半額券を付与！（トーテム・強化系のみ / " + GameConfig.UNDERDOG_USE_LIMIT
                    + "回まで / 次のルールまで）");
        });
    }

    /**
     * UI更新（毎秒）。
     */
    private void updateUI(MinecraftServer server) {
        GamePhase phase = timer.getCurrentPhase();
        float progress = (float) timer.getElapsedSeconds() / (GameConfig.TOTAL_MINUTES * 60.0f);

        // BossBar更新
        if (bossManager.isBossActive()) {
            bossBarManager.showBossBar(bossManager.getCurrentBossName(), bossManager.getBossHealthPercent());
        } else {
            bossBarManager.updateMainBar(phase, timer.formatTime(), timer.formatRemainingTime(), progress);
        }

        // ルールBar更新
        String next = chaosRuleManager.getNextRuleNames();
        if (phase == GamePhase.FINAL || next.isEmpty()) {
            bossBarManager.updateRuleBar(chaosRuleManager.getActiveRules(), chaosRuleManager.getSecondsUntilChange());
        } else {
            bossBarManager.showPreview(next, chaosRuleManager.getSecondsUntilChange());
        }

        // サイドバー更新
        scoreboardDisplay.update(server, timer.formatTime());
    }

    /**
     * 初期アイテムを配布する。
     */
    private void distributeInitialItems(ServerPlayer player) {
        player.getInventory().add(new ItemStack(Items.IRON_SWORD));
        player.getInventory().add(new ItemStack(Items.BOW));
        PlayerUtil.giveArrows(player, CompetitiveConfig.initialArrows);
        player.getInventory().add(new ItemStack(Items.IRON_HELMET));
        player.getInventory().add(new ItemStack(Items.IRON_CHESTPLATE));
        player.getInventory().add(new ItemStack(Items.IRON_LEGGINGS));
        player.getInventory().add(new ItemStack(Items.IRON_BOOTS));
        player.getInventory().add(new ItemStack(Items.COOKED_BEEF, 16));
        player.getInventory().add(new ItemStack(Items.TORCH, 32));
    }
}
